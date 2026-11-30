import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Produces an RFC 3161 timestamp token (a DER ContentInfo) over a SHA-256 message imprint.
public protocol TimestampSource {
    func timestamp(sha256Imprint: Data) async throws -> Data
}

/// Builds RFC 3161 requests and checks responses; transport-independent.
public enum RFC3161 {
    public static func request(sha256Imprint: Data, nonce: Data) -> Data {
        DER.sequence([
            DER.integer(1),
            DER.sequence([DER.sequence([DER.oid(Hash.sha256OID)]), DER.octetString(sha256Imprint)]),
            DER.integer(unsigned: nonce),
            DER.bool(true),
        ])
    }

    /// Returns the token from a TimeStampResp after checking status, imprint and nonce.
    public static func token(fromResponse resp: Data, sha256Imprint: Data, nonce: Data) throws -> Data {
        let r = try DER.parse(resp).children
        guard let status = r.first?.child(0)?.intValue else { throw SigningError.timestamp("unreadable response") }
        guard status == 0 || status == 1, r.count >= 2 else { throw SigningError.timestamp("the server refused (status \(status))") }
        let token = r[1].raw
        let info = try TimestampInfo(token: token)
        guard info.messageImprint == sha256Imprint else { throw SigningError.timestamp("wrong message imprint") }
        if let n = info.nonce, DER.integer(unsigned: n) != DER.integer(unsigned: nonce) {
            throw SigningError.timestamp("nonce mismatch")
        }
        return token
    }
}

/// Talks to a Time Stamping Authority over HTTP(S). Only the hash is sent, never the document.
public struct HTTPTimestampSource: TimestampSource {
    public let url: URL
    public var timeout: TimeInterval = 15

    public init(url: URL) { self.url = url }

    public func timestamp(sha256Imprint: Data) async throws -> Data {
        var nonce = Data((0..<8).map { _ in UInt8.random(in: 0...255) }); nonce[0] &= 0x7f
        let body = RFC3161.request(sha256Imprint: sha256Imprint, nonce: nonce)
        let resp = try await HTTP.post(url, contentType: "application/timestamp-query", body: body, timeout: timeout)
        return try RFC3161.token(fromResponse: resp, sha256Imprint: sha256Imprint, nonce: nonce)
    }
}

enum HTTP {
    static func post(_ url: URL, contentType: String, body: Data, timeout: TimeInterval) async throws -> Data {
        var req = URLRequest(url: url, timeoutInterval: timeout)
        req.httpMethod = "POST"
        req.setValue(contentType, forHTTPHeaderField: "Content-Type")
        req.httpBody = body
        return try await send(req)
    }

    static func get(_ url: URL, timeout: TimeInterval) async throws -> Data {
        try await send(URLRequest(url: url, timeoutInterval: timeout))
    }

    private static func send(_ req: URLRequest) async throws -> Data {
        try await withCheckedThrowingContinuation { cont in
            URLSession.shared.dataTask(with: req) { data, response, error in
                if let error { cont.resume(throwing: error); return }
                let code = (response as? HTTPURLResponse)?.statusCode ?? 0
                guard code == 200, let data else {
                    cont.resume(throwing: SigningError.timestamp("HTTP \(code) from \(req.url?.host ?? "server")")); return
                }
                cont.resume(returning: data)
            }.resume()
        }
    }
}

// MARK: - Revocation

/// Supplies revocation evidence for a certificate as DER, or nil when none is available.
public protocol RevocationSource {
    /// A full DER OCSPResponse for `cert`, from `issuer`'s responder.
    func ocsp(cert: X509Certificate, issuer: X509Certificate) async -> Data?
    /// A DER CRL covering `cert`.
    func crl(cert: X509Certificate) async -> Data?
}

public enum OCSP {
    /// OCSPRequest with a SHA-1 CertID (the form every responder accepts).
    public static func request(cert: X509Certificate, issuer: X509Certificate) -> Data {
        let certID = DER.sequence([
            DER.sequence([DER.oid(Hash.sha1OID), DER.null]),
            DER.octetString(Hash.sha1(issuer.subject)),
            DER.octetString(Hash.sha1(issuer.publicKeyBits)),
            DER.integer(unsigned: cert.serial),
        ])
        return DER.sequence([DER.sequence([DER.sequence([DER.sequence([certID])])])])
    }

    /// True when the OCSPResponse has responseStatus successful(0).
    public static func isSuccessful(_ resp: Data) -> Bool {
        guard let n = try? DER.parse(resp), let s = n.child(0), s.tag == 0x0a else { return false }
        return s.content == Data([0])
    }
}

/// Fetches OCSP responses and CRLs from the URLs in the certificates (AIA and CRL distribution points).
/// Responses are signed by the CA, so plain HTTP is fine and is what most CAs publish.
public struct HTTPRevocationSource: RevocationSource {
    public var timeout: TimeInterval = 15
    public init() {}

    public func ocsp(cert: X509Certificate, issuer: X509Certificate) async -> Data? {
        guard let s = cert.ocspURLs.first, let url = URL(string: s) else { return nil }
        let body = OCSP.request(cert: cert, issuer: issuer)
        guard let resp = try? await HTTP.post(url, contentType: "application/ocsp-request", body: body, timeout: timeout),
              OCSP.isSuccessful(resp) else { return nil }
        return resp
    }

    public func crl(cert: X509Certificate) async -> Data? {
        for s in cert.crlURLs {
            if let url = URL(string: s), let d = try? await HTTP.get(url, timeout: timeout) { return d }
        }
        return nil
    }
}
