import Foundation

public enum OID {
    public static let data = "1.2.840.113549.1.7.1"
    public static let signedData = "1.2.840.113549.1.7.2"
    public static let contentType = "1.2.840.113549.1.9.3"
    public static let messageDigest = "1.2.840.113549.1.9.4"
    public static let signingTime = "1.2.840.113549.1.9.5"
    public static let signingCertificateV2 = "1.2.840.113549.1.9.16.2.47"
    public static let signatureTimeStampToken = "1.2.840.113549.1.9.16.2.14"
    public static let tstInfo = "1.2.840.113549.1.9.16.1.4"
    public static let rsaEncryption = "1.2.840.113549.1.1.1"
    public static let sha256WithRSA = "1.2.840.113549.1.1.11"
    public static let ecdsaWithSHA256 = "1.2.840.10045.4.3.2"
}

/// A private key that never leaves its store: the platform signs, the core only builds structures.
public protocol RawSigner {
    /// DER certificates, signer first, then its issuers.
    var certificateChain: [Data] { get }
    /// Signs `message` with SHA-256 (RSA PKCS#1 v1.5 or ECDSA, DER-encoded signature).
    func sign(_ message: Data) throws -> Data
}

public enum SigningError: Error, LocalizedError {
    case unsupportedKey
    case emptyChain
    case signatureTooLarge
    case timestamp(String)

    public var errorDescription: String? {
        switch self {
        case .unsupportedKey: return "Only RSA and EC keys are supported."
        case .emptyChain: return "The certificate chain is empty."
        case .signatureTooLarge: return "The signature does not fit in the space reserved for it."
        case .timestamp(let why): return "Timestamp failed: \(why)"
        }
    }
}

/// Builds a detached CAdES signature (CMS SignedData) for PAdES baseline profiles:
/// signed attributes content-type, message-digest and signing-certificate-v2 (no signing-time),
/// plus an optional RFC 3161 signature timestamp as an unsigned attribute (B-T).
public struct CMSBuilder {
    let signer: RawSigner

    public init(signer: RawSigner) { self.signer = signer }

    public func sign(contentDigest: Data, timestampSource: TimestampSource?) async throws -> Data {
        guard let first = signer.certificateChain.first else { throw SigningError.emptyChain }
        let cert = try X509Certificate(der: first)
        let sigAlg: Data
        if cert.isRSA { sigAlg = DER.sequence([DER.oid(OID.sha256WithRSA), DER.null]) }
        else if cert.isEC { sigAlg = DER.sequence([DER.oid(OID.ecdsaWithSHA256)]) }
        else { throw SigningError.unsupportedKey }
        let sha256 = DER.sequence([DER.oid(Hash.sha256OID)])

        let essCertID = DER.sequence([
            DER.octetString(Hash.sha256(cert.der)), // hashAlgorithm omitted: SHA-256 is the default
            DER.sequence([DER.sequence([DER.context(4, cert.issuer)]), DER.integer(unsigned: cert.serial)]),
        ])
        let attrs = [
            attribute(OID.contentType, DER.oid(OID.data)),
            attribute(OID.messageDigest, DER.octetString(contentDigest)),
            attribute(OID.signingCertificateV2, DER.sequence([DER.sequence([essCertID])])),
        ]
        let signedAttrs = DER.set(attrs) // signature input uses the SET OF tag
        let signature = try signer.sign(signedAttrs)

        var signerInfo = [
            DER.integer(1),
            DER.sequence([cert.issuer, DER.integer(unsigned: cert.serial)]),
            sha256,
            DER.tlv(0xa0, signedAttrs.dropTag()),
            sigAlg,
            DER.octetString(signature),
        ]
        if let tsa = timestampSource {
            let token = try await tsa.timestamp(sha256Imprint: Hash.sha256(signature))
            signerInfo.append(DER.tlv(0xa1, attribute(OID.signatureTimeStampToken, token)))
        }

        let signedData = DER.sequence([
            DER.integer(1),
            DER.set([sha256]),
            DER.sequence([DER.oid(OID.data)]),
            DER.tlv(0xa0, signer.certificateChain.reduce(Data(), +)),
            DER.set([DER.sequence(signerInfo)]),
        ])
        return DER.sequence([DER.oid(OID.signedData), DER.context(0, signedData)])
    }

    private func attribute(_ oid: String, _ value: Data) -> Data {
        DER.sequence([DER.oid(oid), DER.set([value])])
    }
}

extension Data {
    /// Content octets of a single TLV (drops tag and length).
    func dropTag() -> Data { (try? DER.parse(self).content) ?? Data() }
}

// MARK: - Parsing

/// A parsed CMS SignedData with one signer, as found in a PDF signature.
public struct ParsedCMS {
    public let digestAlgorithmOID: String
    public let signatureAlgorithmOID: String
    public let certificates: [X509Certificate]
    public let signerCertificate: X509Certificate?
    /// The signed attributes re-tagged as SET OF (the bytes that were signed), if present.
    public let signedAttributes: Data?
    public let messageDigest: Data?
    public let signingTime: Date?
    public let signature: Data
    /// Encapsulated content (only for adbe.pkcs7.sha1 or timestamp tokens).
    public let encapsulatedContent: Data?
    public let eContentType: String?
    /// RFC 3161 token from the unsigned attributes.
    public let timestampToken: Data?

    public init(der: Data) throws {
        let ci = try DER.parse(der)
        guard ci.child(0)?.oidString == OID.signedData, let sd = ci.child(1)?.child(0) else { throw X509Error.malformed }
        var parts = sd.children
        guard parts.count >= 4 else { throw X509Error.malformed }
        digestAlgorithmOID = parts[1].child(0)?.child(0)?.oidString ?? Hash.sha256OID
        let encap = parts[2]
        eContentType = encap.child(0)?.oidString
        encapsulatedContent = encap.child(1)?.child(0)?.content
        parts.removeFirst(3)
        var certs = [X509Certificate]()
        if let c = parts.first(where: { $0.tag == 0xa0 }) {
            certs = c.children.filter { $0.tag == 0x30 }.compactMap { try? X509Certificate(der: $0.raw) }
        }
        certificates = certs
        guard let si = parts.last(where: { $0.tag == 0x31 })?.child(0) else { throw X509Error.malformed }
        var f = si.children
        guard f.count >= 5 else { throw X509Error.malformed }
        let sid = f[1]
        if sid.tag == 0x30, let iss = sid.child(0)?.raw, let ser = sid.child(1)?.content {
            signerCertificate = certs.first { $0.issuer == iss && $0.serial == ser }
        } else if sid.tag == 0x80 {
            let ski = sid.content
            signerCertificate = certs.first { c in
                c.extensions["2.5.29.14"].flatMap { try? DER.parse($0).content } == ski
            }
        } else { signerCertificate = nil }
        f.removeFirst(3)
        var sa: Data? = nil, md: Data? = nil, st: Date? = nil
        if f.first?.tag == 0xa0 {
            let a = f.removeFirst()
            sa = DER.tlv(0x31, a.content)
            for attr in a.children {
                let oid = attr.child(0)?.oidString
                let value = attr.child(1)?.child(0)
                if oid == OID.messageDigest { md = value?.content }
                if oid == OID.signingTime, let v = value { st = DER.time(v) }
            }
        }
        signedAttributes = sa; messageDigest = md; signingTime = st
        guard f.count >= 2 else { throw X509Error.malformed }
        signatureAlgorithmOID = f[0].child(0)?.oidString ?? ""
        signature = f[1].content
        var tst: Data? = nil
        if f.count >= 3, f[2].tag == 0xa1 {
            for attr in f[2].children where attr.child(0)?.oidString == OID.signatureTimeStampToken {
                tst = attr.child(1)?.child(0)?.raw
            }
        }
        timestampToken = tst
    }
}

/// The TSTInfo of an RFC 3161 token.
public struct TimestampInfo {
    public let token: ParsedCMS
    public let hashAlgorithmOID: String
    public let messageImprint: Data
    public let genTime: Date
    public let nonce: Data?

    public init(token der: Data) throws {
        token = try ParsedCMS(der: der)
        guard token.eContentType == OID.tstInfo, let c = token.encapsulatedContent else { throw X509Error.malformed }
        let info = try DER.parse(c).children
        guard info.count >= 5, let mi = info[2].children.last, let t = DER.time(info[4]) else { throw X509Error.malformed }
        hashAlgorithmOID = info[2].child(0)?.child(0)?.oidString ?? ""
        messageImprint = mi.content
        genTime = t
        nonce = info.dropFirst(5).first { $0.tag == 0x02 }?.content
    }
}
