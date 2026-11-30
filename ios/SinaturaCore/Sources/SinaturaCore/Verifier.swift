import Foundation

/// Public-key operations the verifier needs from the platform (Security.framework on iOS).
public protocol SignatureCrypto {
    /// Checks `signature` over `message`. Returns nil when the algorithm is not supported.
    func verify(signature: Data, message: Data, signatureAlgorithmOID: String, digestAlgorithmOID: String,
                certificate: X509Certificate) -> Bool?
}

/// What the verifier found out about one signature or document timestamp.
public struct SignatureReport {
    public enum Integrity { case intact, altered, unknown }

    public let fieldName: String
    public let isDocumentTimestamp: Bool
    public let subFilter: String
    public let signerName: String
    public let signerCertificate: X509Certificate?
    /// Signer first, then the issuers found in the signature and the DSS.
    public let chain: [X509Certificate]
    /// Signing time claimed by the signer (/M or the signing-time attribute).
    public let claimedTime: Date?
    /// Time from a trusted timestamp (signature timestamp or document timestamp).
    public let timestampTime: Date?
    public let timestampValid: Bool?
    /// Name of the time-stamping authority, and its certificate chain (for trust evaluation).
    public let timestampAuthority: String?
    public let timestampChain: [X509Certificate]
    public let reason: String?
    public let location: String?
    public let digestAlgorithm: String
    /// The signed byte ranges hash to the value in the signature.
    public let digestMatches: Bool
    /// The cryptographic signature checks out with the signer's public key (nil: not supported).
    public let signatureValid: Bool?
    /// The signature covers the file up to its end (no later revisions).
    public let coversWholeDocument: Bool
    /// A later revision changed page content (not just added annotations, signatures or validation data).
    public let pagesChangedAfterSigning: Bool
    /// Certificate validity at the trusted (or claimed) signing time.
    public let certificateValidAtSigningTime: Bool?

    public var integrity: Integrity {
        if !digestMatches || signatureValid == false || pagesChangedAfterSigning { return .altered }
        return signatureValid == true ? .intact : .unknown
    }
}

public struct VerificationResult {
    public let signatures: [SignatureReport]
    /// The document has a DSS with revocation data (long-term validation material).
    public let hasValidationData: Bool
}

public struct PDFVerifier {
    let crypto: SignatureCrypto

    public init(crypto: SignatureCrypto) { self.crypto = crypto }

    public func verify(_ pdf: Data) throws -> VerificationResult {
        let file = try PDFFile(pdf)
        let catalog = file.catalog ?? PDFDict()
        let dss = file.resolve(catalog["DSS"]).dict
        let dssCerts = (file.resolve(dss?["Certs"]).array ?? []).compactMap { r -> X509Certificate? in
            if case .stream(_, let d) = file.resolve(r) { return try? X509Certificate(der: d) }; return nil
        }
        let hasRevocation = !(file.resolve(dss?["OCSPs"]).array ?? []).isEmpty || !(file.resolve(dss?["CRLs"]).array ?? []).isEmpty
        let reports = SignatureFinder.signatures(in: file).map { report($0, pdf: pdf, extraCerts: dssCerts) }
        return VerificationResult(signatures: reports, hasValidationData: hasRevocation)
    }

    private func report(_ sig: FoundSignature, pdf: Data, extraCerts: [X509Certificate]) -> SignatureReport {
        let br = sig.byteRange
        let inRange = br[0] == 0 && br[1] >= 0 && br[2] >= br[1] && br[3] >= 0 && br[2] + br[3] <= pdf.count
        var signed = Data()
        if inRange {
            signed.append(pdf[br[0]..<(br[0] + br[1])])
            signed.append(pdf[br[2]..<(br[2] + br[3])])
        }
        let end = inRange ? br[2] + br[3] : 0
        let covers = inRange && end >= pdf.count - 2 // tolerate a trailing EOL
        let isDocTS = sig.subFilter == "ETSI.RFC3161" || sig.dict["Type"]?.name == "DocTimeStamp"
        let changed = inRange && !covers && pagesChanged(original: Data(pdf[0..<end]), current: pdf)

        guard inRange, let cms = try? ParsedCMS(der: sig.contents) else {
            return SignatureReport(fieldName: sig.fieldName, isDocumentTimestamp: isDocTS, subFilter: sig.subFilter,
                                   signerName: sig.dict["Name"]?.text ?? "?", signerCertificate: nil, chain: [],
                                   claimedTime: nil, timestampTime: nil, timestampValid: nil, timestampAuthority: nil,
                                   timestampChain: [], reason: nil, location: nil,
                                   digestAlgorithm: "?", digestMatches: false, signatureValid: false,
                                   coversWholeDocument: covers, pagesChangedAfterSigning: changed,
                                   certificateValidAtSigningTime: nil)
        }

        var digestMatches = false
        var timestampTime: Date? = nil, timestampValid: Bool? = nil
        var tsaToken: ParsedCMS? = nil
        if isDocTS, let info = try? TimestampInfo(token: sig.contents) {
            digestMatches = Hash.digest(signed, oid: info.hashAlgorithmOID) == info.messageImprint
            timestampTime = info.genTime
            tsaToken = info.token
        } else if sig.subFilter == "adbe.pkcs7.sha1", let e = cms.encapsulatedContent {
            digestMatches = Hash.sha1(signed) == e
                && (cms.messageDigest == nil || Hash.digest(e, oid: cms.digestAlgorithmOID) == cms.messageDigest)
        } else if let md = cms.messageDigest {
            digestMatches = Hash.digest(signed, oid: cms.digestAlgorithmOID) == md
        } else {
            digestMatches = true // no signed attributes: the signature itself covers the content
        }

        var sigValid: Bool? = nil
        if let cert = cms.signerCertificate {
            let message = cms.signedAttributes ?? (cms.encapsulatedContent ?? signed)
            sigValid = crypto.verify(signature: cms.signature, message: message, signatureAlgorithmOID: cms.signatureAlgorithmOID,
                                     digestAlgorithmOID: cms.digestAlgorithmOID, certificate: cert)
        } else { sigValid = false }
        if isDocTS { timestampValid = digestMatches && sigValid != false }

        if !isDocTS, let t = cms.timestampToken, let info = try? TimestampInfo(token: t) {
            timestampTime = info.genTime
            tsaToken = info.token
            let imprintOK = Hash.digest(cms.signature, oid: info.hashAlgorithmOID) == info.messageImprint
            var tokenOK: Bool? = nil
            if let tc = info.token.signerCertificate, let sa = info.token.signedAttributes,
               let e = info.token.encapsulatedContent,
               Hash.digest(e, oid: info.token.digestAlgorithmOID) == info.token.messageDigest {
                tokenOK = crypto.verify(signature: info.token.signature, message: sa,
                                        signatureAlgorithmOID: info.token.signatureAlgorithmOID,
                                        digestAlgorithmOID: info.token.digestAlgorithmOID, certificate: tc)
            } else { tokenOK = false }
            timestampValid = imprintOK && tokenOK != false
        }

        func chainOf(_ leaf: X509Certificate?, _ pool: [X509Certificate]) -> [X509Certificate] {
            var chain = [X509Certificate](); var current = leaf
            while let c = current, !chain.contains(c), chain.count < 10 {
                chain.append(c)
                current = c.isSelfIssued ? nil : pool.first { c.isIssued(by: $0) && $0 != c }
            }
            return chain
        }
        let tsaChain = chainOf(tsaToken?.signerCertificate, (tsaToken?.certificates ?? []) + extraCerts)
        let claimed = sig.dict["M"]?.text.flatMap(Self.parsePDFDate) ?? cms.signingTime
        let chain = chainOf(cms.signerCertificate, cms.certificates + extraCerts)
        let when = timestampTime ?? claimed
        let certOK = cms.signerCertificate.flatMap { c in when.map { $0 >= c.notBefore && $0 <= c.notAfter } }
        let name = isDocTS ? (cms.signerCertificate?.displayName ?? "Timestamp")
            : (cms.signerCertificate?.displayName ?? sig.dict["Name"]?.text ?? "?")

        return SignatureReport(fieldName: sig.fieldName, isDocumentTimestamp: isDocTS, subFilter: sig.subFilter,
                               signerName: name, signerCertificate: cms.signerCertificate, chain: chain,
                               claimedTime: isDocTS ? nil : claimed, timestampTime: timestampTime, timestampValid: timestampValid,
                               timestampAuthority: tsaChain.first?.displayName, timestampChain: tsaChain,
                               reason: sig.dict["Reason"]?.text, location: sig.dict["Location"]?.text,
                               digestAlgorithm: Hash.name(oid: isDocTS ? ((try? TimestampInfo(token: sig.contents))?.hashAlgorithmOID ?? "") : cms.digestAlgorithmOID),
                               digestMatches: digestMatches, signatureValid: sigValid, coversWholeDocument: covers,
                               pagesChangedAfterSigning: changed, certificateValidAtSigningTime: certOK)
    }

    /// Compares the signed revision with the current file: page count, page content and resources.
    func pagesChanged(original: Data, current: Data) -> Bool {
        guard let a = try? PDFFile(original), let b = try? PDFFile(current) else { return true }
        let pa = a.pages, pb = b.pages
        guard pa.count == pb.count else { return true }
        for (x, y) in zip(pa, pb) {
            for key in ["Contents", "Resources", "MediaBox", "CropBox", "Rotate"] {
                if fingerprint(a, x.dict[key]) != fingerprint(b, y.dict[key]) { return true }
            }
        }
        return false
    }

    /// Serialized object with references resolved one level deep (enough to spot replaced content).
    private func fingerprint(_ f: PDFFile, _ o: PDFObject?) -> Data {
        func expand(_ o: PDFObject, depth: Int) -> PDFObject {
            switch o {
            case .ref(let r) where depth > 0: return expand(f.object(r), depth: depth - 1)
            case .array(let a): return .array(a.map { expand($0, depth: depth) })
            case .dict(let d): return .dict(PDFDict(d.entries.map { ($0.0, expand($0.1, depth: depth)) }))
            case .stream(let d, let data): return .stream(PDFDict(d.entries.map { ($0.0, expand($0.1, depth: depth)) }), data)
            default: return o
            }
        }
        return PDFWriter.serialize(expand(o ?? .null, depth: 2))
    }

    /// Parses "D:YYYYMMDDHHmmSS+HH'mm'" (any trailing part may be missing).
    static func parsePDFDate(_ s: String) -> Date? {
        var t = s.hasPrefix("D:") ? String(s.dropFirst(2)) : s
        t = t.replacingOccurrences(of: "'", with: "")
        let digits = String(t.prefix { $0.isNumber })
        guard digits.count >= 4 else { return nil }
        var comps = DateComponents()
        func part(_ from: Int, _ len: Int) -> Int? {
            guard digits.count >= from + len else { return nil }
            let st = digits.index(digits.startIndex, offsetBy: from)
            return Int(digits[st..<digits.index(st, offsetBy: len)])
        }
        comps.year = part(0, 4); comps.month = part(4, 2) ?? 1; comps.day = part(6, 2) ?? 1
        comps.hour = part(8, 2) ?? 0; comps.minute = part(10, 2) ?? 0; comps.second = part(12, 2) ?? 0
        var tz = TimeZone(identifier: "UTC")!
        let rest = t.dropFirst(digits.count)
        if let sign = rest.first, sign == "+" || sign == "-" {
            let off = rest.dropFirst()
            let hh = Int(off.prefix(2)) ?? 0, mm = Int(off.dropFirst(2).prefix(2)) ?? 0
            tz = TimeZone(secondsFromGMT: (sign == "-" ? -1 : 1) * (hh * 3600 + mm * 60)) ?? tz
        }
        var cal = Calendar(identifier: .gregorian); cal.timeZone = tz
        return cal.date(from: comps)
    }
}
