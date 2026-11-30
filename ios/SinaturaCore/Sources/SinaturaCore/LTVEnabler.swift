import Foundation

/// Makes signatures long-term verifiable: stores certificates, OCSP responses and CRLs in the
/// document security store (DSS, PAdES B-LT), and adds a document timestamp (B-LTA).
public struct LTVEnabler {
    public struct Result {
        public let pdf: Data
        /// Certificates for which no OCSP response or CRL could be fetched.
        public let missingRevocation: Int
    }

    let revocationSource: RevocationSource

    public init(revocationSource: RevocationSource) { self.revocationSource = revocationSource }

    public func addValidationData(_ pdf: Data) async throws -> Result {
        let file = try PDFFile(pdf)
        var pool = [X509Certificate]()
        func add(_ c: X509Certificate) { if !pool.contains(c) { pool.append(c) } }

        for sig in SignatureFinder.signatures(in: file) {
            guard let cms = try? ParsedCMS(der: sig.contents) else { continue }
            cms.certificates.forEach(add)
            if let t = cms.timestampToken, let tst = try? ParsedCMS(der: t) { tst.certificates.forEach(add) }
        }
        let catalog = file.catalog ?? PDFDict()
        let dss = file.resolve(catalog["DSS"]).dict ?? PDFDict()
        for r in file.resolve(dss["Certs"]).array ?? [] {
            if case .stream(_, let d) = file.resolve(r), let c = try? X509Certificate(der: d) { add(c) }
        }

        // Complete chains through the CA issuers URL where an issuer is missing.
        var i = 0
        while i < pool.count {
            let c = pool[i]; i += 1
            guard !c.isSelfIssued, !pool.contains(where: { c.isIssued(by: $0) }) else { continue }
            for s in c.caIssuersURLs {
                guard let url = URL(string: s), let d = try? await HTTP.get(url, timeout: 15) else { continue }
                // Either a single DER certificate or a degenerate PKCS#7 bundle.
                if let ic = try? X509Certificate(der: d) { add(ic) }
                else if let p7 = try? ParsedCMS(der: d) { p7.certificates.forEach(add) }
                break
            }
        }

        var ocsps = [Data](), crls = [Data](), missing = 0
        for c in pool where !c.isSelfIssued {
            let issuer = pool.first { c.isIssued(by: $0) }
            if let issuer, let o = await revocationSource.ocsp(cert: c, issuer: issuer) { ocsps.append(o); continue }
            if let crl = await revocationSource.crl(cert: c) {
                if !crls.contains(crl) { crls.append(crl) }
                continue
            }
            missing += 1
        }

        let up = IncrementalUpdate(file)
        func streams(_ key: String, _ items: [Data]) -> PDFObject {
            var refs = file.resolve(dss[key]).array ?? []
            for d in items { refs.append(.ref(up.add(.stream(PDFDict(), d)))) }
            return .array(refs)
        }
        let existingCerts = Set((file.resolve(dss["Certs"]).array ?? []).compactMap { r -> Data? in
            if case .stream(_, let d) = file.resolve(r) { return d }; return nil
        })
        var newDSS = dss
        newDSS["Certs"] = streams("Certs", pool.map(\.der).filter { !existingCerts.contains($0) })
        if !ocsps.isEmpty || dss["OCSPs"] != nil { newDSS["OCSPs"] = streams("OCSPs", ocsps) }
        if !crls.isEmpty || dss["CRLs"] != nil { newDSS["CRLs"] = streams("CRLs", crls) }
        var newCatalog = catalog
        newCatalog["DSS"] = .ref(up.add(.dict(newDSS)))
        up.set(file.rootRef!, .dict(newCatalog))
        return Result(pdf: up.build().0, missingRevocation: missing)
    }

    /// Adds an RFC 3161 document timestamp covering the whole file, including the DSS.
    public func addDocumentTimestamp(_ pdf: Data, timestampSource: TimestampSource) async throws -> Data {
        let file = try PDFFile(pdf)
        guard let page = file.pages.first else { throw PDFError.malformed("no pages") }
        let sig = PDFDict([("Type", .name("DocTimeStamp")), ("Filter", .name("Adobe.PPKLite")),
                           ("SubFilter", .name("ETSI.RFC3161"))])
        let prepared = try SignatureField.prepare(file: file, page: page, sigEntries: sig, contentsSize: 24_576,
                                                  rect: nil, appearance: nil)
        let token = try await timestampSource.timestamp(sha256Imprint: Hash.sha256(prepared.signedBytes))
        return try prepared.fill(token)
    }
}

/// A signature found in a PDF's AcroForm.
public struct FoundSignature {
    public let fieldName: String
    public let dict: PDFDict
    public let contents: Data
    public let byteRange: [Int]
    public let subFilter: String
}

enum SignatureFinder {
    static func signatures(in file: PDFFile) -> [FoundSignature] {
        var out = [FoundSignature]()
        var seen = Set<Int>()
        func walk(_ obj: PDFObject, parentName: String?) {
            if let r = obj.ref { guard !seen.contains(r.number) else { return }; seen.insert(r.number) }
            guard let d = file.resolve(obj).dict else { return }
            let partial = d["T"]?.text
            let name = [parentName, partial].compactMap { $0 }.joined(separator: ".")
            let ft = d["FT"]?.name
            if (ft == "Sig" || d["V"] != nil), let v = file.resolve(d["V"]).dict,
               let contents = file.resolve(v["Contents"]).stringData,
               let br = file.resolve(v["ByteRange"]).array?.compactMap({ file.resolve($0).int }), br.count == 4 {
                out.append(FoundSignature(fieldName: name.isEmpty ? "Signature" : name, dict: v, contents: trimmed(contents),
                                          byteRange: br, subFilter: v["SubFilter"]?.name ?? ""))
            }
            for kid in file.resolve(d["Kids"]).array ?? [] { walk(kid, parentName: name.isEmpty ? nil : name) }
        }
        for f in file.resolve(file.catalog?["AcroForm"]).dict.flatMap({ file.resolve($0["Fields"]).array }) ?? [] {
            walk(f, parentName: nil)
        }
        return out.sorted { $0.byteRange[1] < $1.byteRange[1] }
    }

    /// The CMS is zero-padded to the reserved size; keep only the first DER object.
    static func trimmed(_ d: Data) -> Data { (try? DER.parse(d).raw) ?? d }
}
