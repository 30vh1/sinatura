import Foundation

/// Adds visible PAdES signatures to PDFs as incremental updates, so earlier signatures stay valid.
public struct PDFSigner {
    public init() {}

    /// Signs `pdf`. With a timestamp source the result is PAdES B-T; with a revocation source too,
    /// validation data and a document timestamp are added (B-LT and B-LTA).
    public func sign(
        pdf: Data,
        request: SignatureRequest,
        signer: RawSigner,
        timestampSource: TimestampSource? = nil,
        revocationSource: RevocationSource? = nil,
        signingTime: Date = Date()
    ) async throws -> Data {
        let signed = try await signOnly(pdf: pdf, request: request, signer: signer, timestampSource: timestampSource, signingTime: signingTime)
        guard let revocationSource else { return signed }
        let ltv = LTVEnabler(revocationSource: revocationSource)
        let withDSS = try await ltv.addValidationData(signed).pdf
        guard let timestampSource else { return withDSS }
        return try await ltv.addDocumentTimestamp(withDSS, timestampSource: timestampSource)
    }

    func signOnly(pdf: Data, request: SignatureRequest, signer: RawSigner,
                  timestampSource: TimestampSource?, signingTime: Date) async throws -> Data {
        guard let certDER = signer.certificateChain.first else { throw SigningError.emptyChain }
        let cert = try X509Certificate(der: certDER)
        guard cert.isRSA || cert.isEC else { throw SigningError.unsupportedKey }

        // A damaged file would make Acrobat reject every signature appended to it (see PDFStructure).
        let input = PDFStructure.prepareForSigning(pdf)
        let file = try PDFFile(input.pdf, rebuildXref: input.rebuild)
        let pages = file.pages
        guard pages.indices.contains(request.pageIndex) else { throw PDFError.pageOutOfRange(request.pageIndex, pages.count) }
        try Self.checkCertificationAllowsSigning(file)
        let page = pages[request.pageIndex]
        let name = cert.displayName

        var sig = PDFDict([("Type", .name("Sig")), ("Filter", .name("Adobe.PPKLite")),
                           ("SubFilter", .name("ETSI.CAdES.detached")), ("Name", .text(name)),
                           ("M", .string(Data(Self.pdfDate(signingTime).utf8)))])
        if let r = request.reason, !r.isEmpty { sig["Reason"] = .text(r) }
        if let l = request.location, !l.isEmpty { sig["Location"] = .text(l) }
        if let c = request.contactInfo, !c.isEmpty { sig["ContactInfo"] = .text(c) }

        let reserved = 8192 + signer.certificateChain.reduce(0) { $0 + $1.count } + (timestampSource != nil ? 24_576 : 0)
        let text = AppearanceText(signerName: name, signingTime: signingTime, reason: request.reason, location: request.location,
                                  label: request.stampLabel, locale: request.locale, timeZone: request.timeZone,
                                  accentColor: request.accentColor)
        let prepared = try SignatureField.prepare(file: file, page: page, sigEntries: sig, contentsSize: reserved,
                                                  rect: request.rect, appearance: text)
        let cms = try await CMSBuilder(signer: signer)
            .sign(contentDigest: Hash.sha256(prepared.signedBytes), timestampSource: timestampSource)
        return try prepared.fill(cms)
    }

    static func checkCertificationAllowsSigning(_ file: PDFFile) throws {
        guard let perms = file.resolve(file.catalog?["Perms"]).dict,
              let docMDP = file.resolve(perms["DocMDP"]).dict,
              let refs = file.resolve(docMDP["Reference"]).array else { return }
        for r in refs {
            guard let d = file.resolve(r).dict, d["TransformMethod"]?.name == "DocMDP" else { continue }
            let p = file.resolve(file.resolve(d["TransformParams"]).dict?["P"]).int ?? 2
            if p == 1 { throw PDFError.certifiedNoChanges }
        }
    }

    /// PDF date string: D:YYYYMMDDHHmmSS+HH'mm'
    static func pdfDate(_ d: Date, timeZone: TimeZone = .current) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = timeZone
        f.dateFormat = "yyyyMMddHHmmss"
        let off = timeZone.secondsFromGMT(for: d)
        let sign = off < 0 ? "-" : "+"
        return "D:" + f.string(from: d) + String(format: "%@%02d'%02d'", sign, abs(off) / 3600, (abs(off) % 3600) / 60)
    }
}

/// Adds a signature field + widget + signature dictionary with a placeholder for /Contents,
/// writes the incremental update, and later patches the CMS into the placeholder.
struct SignatureField {
    let pdf: Data
    let byteRange: [Int]
    let contentsStart: Int // offset of the hex digits (after "<")
    let contentsSize: Int  // bytes available for the CMS

    var signedBytes: Data {
        var d = Data(pdf[byteRange[0]..<(byteRange[0] + byteRange[1])])
        d.append(pdf[byteRange[2]..<(byteRange[2] + byteRange[3])])
        return d
    }

    func fill(_ cms: Data) throws -> Data {
        guard cms.count <= contentsSize else { throw SigningError.signatureTooLarge }
        var out = pdf
        let hex = Array(cms.hex.utf8)
        out.replaceSubrange(contentsStart..<(contentsStart + hex.count), with: hex)
        return out
    }

    static func prepare(file: PDFFile, page: PDFFile.Page, sigEntries: PDFDict, contentsSize: Int,
                        rect: PDFRect?, appearance: AppearanceText?) throws -> SignatureField {
        let up = IncrementalUpdate(file)
        let sigRef = up.allocate()
        let widgetRef = up.allocate()

        // Signature dictionary, written by hand so the placeholders have fixed widths.
        var sigBody = Data("<<".utf8)
        for (k, v) in sigEntries.entries {
            PDFWriter.writeName(k, to: &sigBody); sigBody.append(0x20); PDFWriter.write(v, to: &sigBody)
        }
        let byteRangePlaceholder = "/ByteRange [0 0000000000 0000000000 0000000000]"
        sigBody.append(contentsOf: Array(byteRangePlaceholder.utf8))
        sigBody.append(contentsOf: Array("/Contents <".utf8))
        sigBody.append(Data(repeating: UInt8(ascii: "0"), count: contentsSize * 2))
        sigBody.append(contentsOf: Array(">>>".utf8))
        up.setRaw(sigRef, sigBody)

        // Unique field name.
        let catalogRef = file.rootRef!
        var catalog = up.current(catalogRef).dict ?? PDFDict()
        let acroFormRef = catalog["AcroForm"]?.ref
        var acroForm = acroFormRef.map { up.current($0).dict ?? PDFDict() } ?? (catalog["AcroForm"]?.dict ?? PDFDict())
        let fieldsRef = acroForm["Fields"]?.ref
        var fields = fieldsRef.map { up.current($0).array ?? [] } ?? (acroForm["Fields"]?.array ?? [])
        let existingNames = Set(fields.compactMap { file.resolve($0).dict?["T"]?.text })
        var n = 1
        while existingNames.contains("Signature\(n)") { n += 1 }

        var widget = PDFDict([("Type", .name("Annot")), ("Subtype", .name("Widget")), ("FT", .name("Sig")),
                              ("T", .text("Signature\(n)")), ("V", .ref(sigRef)), ("F", .int(132)), ("P", .ref(page.ref))])
        if let r = rect, let text = appearance {
            widget["Rect"] = .array([r.x, r.y, r.x + r.width, r.y + r.height].map { .real($0) })
            // Draw upright relative to how the page is displayed.
            let sideways = page.rotation == 90 || page.rotation == 270
            let (bw, bh) = sideways ? (r.height, r.width) : (r.width, r.height)
            var form = PDFDict([("Type", .name("XObject")), ("Subtype", .name("Form")), ("FormType", .int(1)),
                                ("BBox", .array([.int(0), .int(0), .real(bw), .real(bh)])),
                                ("Resources", .dict(PDFDict([("Font", .dict(PDFDict([
                                    (StandardFont.regular.resourceName, StandardFont.regular.dictionary),
                                    (StandardFont.bold.resourceName, StandardFont.bold.dictionary)])))])))])
            let m: [Double]? = switch page.rotation {
            case 90: [0, 1, -1, 0, r.width, 0]
            case 180: [-1, 0, 0, -1, r.width, r.height]
            case 270: [0, -1, 1, 0, 0, r.height]
            default: nil
            }
            if let m { form["Matrix"] = .array(m.map { .real($0) }) }
            let apRef = up.add(.stream(form, SignatureAppearance.contentStream(text, width: bw, height: bh)))
            widget["AP"] = .dict(PDFDict([("N", .ref(apRef))]))
        } else {
            widget["Rect"] = .array([.int(0), .int(0), .int(0), .int(0)])
        }
        up.set(widgetRef, .dict(widget))

        // Page /Annots.
        var pageDict = up.current(page.ref).dict ?? page.dict
        if let annotsRef = pageDict["Annots"]?.ref {
            var a = up.current(annotsRef).array ?? []
            a.append(.ref(widgetRef)); up.set(annotsRef, .array(a))
        } else {
            var a = pageDict["Annots"]?.array ?? []
            a.append(.ref(widgetRef)); pageDict["Annots"] = .array(a)
            up.set(page.ref, .dict(pageDict))
        }

        // AcroForm /Fields and /SigFlags.
        fields.append(.ref(widgetRef))
        if let fr = fieldsRef { up.set(fr, .array(fields)) } else { acroForm["Fields"] = .array(fields) }
        acroForm["SigFlags"] = .int(3)
        if let ar = acroFormRef {
            up.set(ar, .dict(acroForm))
        } else {
            catalog["AcroForm"] = .dict(acroForm)
            up.set(catalogRef, .dict(catalog))
        }

        // Write, then patch the ByteRange.
        let (built, offsets) = up.build()
        var out = built
        let sigOffset = offsets[sigRef.number]!
        let bytes = [UInt8](out)
        guard let brPos = find(Array(byteRangePlaceholder.utf8), in: bytes, from: sigOffset),
              let lt = find(Array("/Contents <".utf8), in: bytes, from: brPos) else {
            throw PDFError.malformed("placeholder not found")
        }
        let a = lt + "/Contents ".utf8.count            // offset of "<"
        let b = a + 2 + contentsSize * 2                 // just after ">"
        let ranges = [0, a, b, out.count - b]
        var br = "/ByteRange [0 \(a) \(b) \(out.count - b)]"
        br += String(repeating: " ", count: byteRangePlaceholder.count - br.count)
        out.replaceSubrange(brPos..<(brPos + byteRangePlaceholder.utf8.count), with: Array(br.utf8))
        return SignatureField(pdf: out, byteRange: ranges, contentsStart: a + 1, contentsSize: contentsSize)
    }

    static func find(_ needle: [UInt8], in hay: [UInt8], from: Int) -> Int? {
        guard needle.count <= hay.count else { return nil }
        var i = from
        while i <= hay.count - needle.count {
            if hay[i] == needle[0] && Array(hay[i..<(i + needle.count)]) == needle { return i }
            i += 1
        }
        return nil
    }
}
