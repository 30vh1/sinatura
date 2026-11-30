import Foundation
@testable import SinaturaCore

/// Test helpers that stand in for the iOS Security framework and for network services,
/// using the openssl command-line tool.
enum Shell {
    @discardableResult
    static func run(_ args: [String], stdin: Data? = nil) throws -> Data {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/usr/bin/env")
        p.arguments = args
        let out = Pipe(); p.standardOutput = out
        p.standardError = Pipe()
        if let stdin {
            let inp = Pipe(); p.standardInput = inp
            try p.run(); inp.fileHandleForWriting.write(stdin); try inp.fileHandleForWriting.close()
        } else { try p.run() }
        let data = out.fileHandleForReading.readDataToEndOfFile()
        p.waitUntilExit()
        guard p.terminationStatus == 0 else {
            throw NSError(domain: "Shell", code: Int(p.terminationStatus), userInfo: [NSLocalizedDescriptionKey: args.joined(separator: " ")])
        }
        return data
    }

    static func tempFile(_ data: Data, _ name: String = UUID().uuidString) throws -> String {
        let path = TestPKI.dir + "/tmp-" + name
        try data.write(to: URL(fileURLWithPath: path)); return path
    }
}

enum TestPKI {
    static let fixtures = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("Fixtures")
    static let dir: String = {
        let d = NSTemporaryDirectory() + "sinatura-test-pki"
        _ = try? Shell.run(["sh", fixtures.appendingPathComponent("make_pki.sh").path, d])
        return d
    }()

    static func der(_ name: String) -> Data { try! Data(contentsOf: URL(fileURLWithPath: "\(dir)/\(name).der")) }
    static var root: Data { der("root") }

    static func fixture(_ name: String) -> Data { try! Data(contentsOf: fixtures.appendingPathComponent(name)) }
}

/// Signs with a key file through openssl (on iOS this is SecKeyCreateSignature).
struct OpenSSLSigner: RawSigner {
    let keyName: String
    var certificateChain: [Data] { [TestPKI.der(keyName), TestPKI.root] }

    func sign(_ message: Data) throws -> Data {
        let m = try Shell.tempFile(message)
        defer { try? FileManager.default.removeItem(atPath: m) }
        return try Shell.run(["openssl", "dgst", "-sha256", "-sign", "\(TestPKI.dir)/\(keyName).key", m])
    }
}

/// A local TSA backed by `openssl ts -reply`.
struct OpenSSLTimestampSource: TimestampSource {
    func timestamp(sha256Imprint: Data) async throws -> Data {
        var nonce = Data((0..<8).map { _ in UInt8.random(in: 0...255) }); nonce[0] &= 0x7f
        let q = try Shell.tempFile(RFC3161.request(sha256Imprint: sha256Imprint, nonce: nonce))
        defer { try? FileManager.default.removeItem(atPath: q) }
        let d = TestPKI.dir
        let resp = try Shell.run(["sh", "-c", "cd \(d) && openssl ts -reply -config ca.cnf -queryfile \(q) -signer tsa.pem -inkey tsa.key -chain root.pem 2>/dev/null"])
        return try RFC3161.token(fromResponse: resp, sha256Imprint: sha256Imprint, nonce: nonce)
    }
}

/// Answers every certificate with a freshly issued, empty CRL from the test root; no OCSP.
final class FixedRevocationSource: RevocationSource {
    private var cached: Data?
    func ocsp(cert: X509Certificate, issuer: X509Certificate) async -> Data? { nil }
    func crl(cert: X509Certificate) async -> Data? {
        guard !cert.crlURLs.isEmpty else { return nil }
        if let cached { return cached }
        // Validators want revocation data issued after the signature; CRL times have 1 s resolution.
        try? await Task.sleep(nanoseconds: 1_100_000_000)
        cached = try? Shell.run(["sh", "-c", "cd \(TestPKI.dir) && openssl ca -gencrl -config ca.cnf -keyfile root.key -cert root.pem 2>/dev/null | openssl crl -outform der"])
        return cached
    }
}

/// Verifies signatures with openssl (on iOS this is SecKeyVerifySignature).
struct OpenSSLCrypto: SignatureCrypto {
    func verify(signature: Data, message: Data, signatureAlgorithmOID: String, digestAlgorithmOID: String,
                certificate: X509Certificate) -> Bool? {
        guard digestAlgorithmOID == Hash.sha256OID else { return nil }
        do {
            let c = try Shell.tempFile(certificate.der), m = try Shell.tempFile(message), s = try Shell.tempFile(signature)
            defer { [c, m, s].forEach { try? FileManager.default.removeItem(atPath: $0) } }
            let pub = try Shell.run(["openssl", "x509", "-inform", "der", "-in", c, "-pubkey", "-noout"])
            let p = try Shell.tempFile(pub); defer { try? FileManager.default.removeItem(atPath: p) }
            _ = try Shell.run(["openssl", "dgst", "-sha256", "-verify", p, "-signature", s, m])
            return true
        } catch { return false }
    }
}
