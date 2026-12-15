import XCTest
@testable import SinaturaCore

final class PrimitivesTests: XCTestCase {
    func testSHA256() {
        XCTAssertEqual(SHA256.hash(Data("abc".utf8)).hex, "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD")
        XCTAssertEqual(SHA256.hash(Data(repeating: 0x61, count: 1_000)).hex,
                       "41EDECE42D63E8D9BF515A9BA6932E1C20CBC9F5A5D134645ADB5DB1B9737EA3")
    }

    func testSHA1() {
        XCTAssertEqual(SHA1.hash(Data("abc".utf8)).hex, "A9993E364706816ABA3E25717850C26C9CD0D89D")
    }

    func testDERRoundTrip() throws {
        let enc = DER.sequence([DER.integer(300), DER.oid("1.2.840.113549.1.9.16.2.47"), DER.octetString(Data(count: 200))])
        let n = try DER.parse(enc)
        XCTAssertEqual(n.child(0)?.intValue, 300)
        XCTAssertEqual(n.child(1)?.oidString, "1.2.840.113549.1.9.16.2.47")
        XCTAssertEqual(n.child(2)?.content.count, 200)
    }

    func testCertificateParsing() throws {
        let c = try X509Certificate(der: TestPKI.der("signer-rsa"))
        XCTAssertEqual(c.displayName, "Uxía Fernández")
        XCTAssertEqual(c.subjectName.organization, "Aiazo")
        XCTAssertTrue(c.isRSA)
        XCTAssertEqual(c.crlURLs, ["http://crl.sinatura.test/root.crl"])
        XCTAssertTrue(c.isIssued(by: try X509Certificate(der: TestPKI.root)))
        XCTAssertTrue(try X509Certificate(der: TestPKI.der("signer-ec")).isEC)
    }

    func testPDFDates() {
        let d = Date(timeIntervalSince1970: 1_764_500_000)
        let s = PDFSigner.pdfDate(d, timeZone: TimeZone(secondsFromGMT: 3600)!)
        XCTAssertTrue(s.hasSuffix("+01'00'"), s)
        XCTAssertEqual(PDFVerifier.parsePDFDate(s), d)
    }

    func testWinAnsi() {
        XCTAssertEqual(StandardFont.winAnsi("Uxía · €"), [0x55, 0x78, 0xED, 0x61, 0x20, 0xB7, 0x20, 0x80])
        XCTAssertEqual(StandardFont.winAnsi("日"), [UInt8(ascii: "?")])
    }

    func testPageGeometry() {
        let g = PageGeometry(cropX: 0, cropY: 0, cropWidth: 600, cropHeight: 800, rotation: 90)
        XCTAssertEqual(g.displayWidth, 800)
        XCTAssertEqual(g.toPDFRect(left: 0, top: 0, width: 0.5, height: 0.25), PDFRect(x: 0, y: 0, width: 150, height: 400))
        let u = PageGeometry(cropX: 10, cropY: 20, cropWidth: 600, cropHeight: 800, rotation: 0)
        XCTAssertEqual(u.toPDFRect(left: 0.5, top: 0.5, width: 0.1, height: 0.1), PDFRect(x: 310, y: 340, width: 60, height: 80))
    }
}

final class ParserTests: XCTestCase {
    func testClassicXref() throws {
        let f = try PDFFile(TestPKI.fixture("classic.pdf"))
        XCTAssertEqual(f.pages.count, 2)
        XCTAssertEqual(f.pages[0].rotation, 0)
        XCTAssertFalse(f.usesXrefStream)
    }

    func testXrefStreamAndObjectStreams() throws {
        let f = try PDFFile(TestPKI.fixture("xrefstream.pdf"))
        XCTAssertTrue(f.usesXrefStream)
        XCTAssertEqual(f.pages.count, 1)
        XCTAssertEqual(f.pages[0].mediaBox, [0, 0, 595, 842]) // inherited from /Pages
    }

    func testRotatedPage() throws {
        let f = try PDFFile(TestPKI.fixture("rotated.pdf"))
        XCTAssertEqual(f.pages.map(\.rotation), [90, 90])
    }

    func testDamagedXrefIsRebuilt() throws {
        var d = TestPKI.fixture("classic.pdf")
        let s = String(decoding: d, as: UTF8.self)
        let r = s.range(of: "startxref")!
        let off = s.distance(from: s.startIndex, to: r.upperBound)
        d.replaceSubrange((off + 1)..<(off + 4), with: Array("999".utf8)) // corrupt the offset
        let f = try PDFFile(d)
        XCTAssertEqual(f.pages.count, 2)
    }

    func testRejectsNonPDF() {
        XCTAssertThrowsError(try PDFFile(Data("hello".utf8)))
    }
}

final class SigningTests: XCTestCase {
    static let outDir: String = {
        let d = ProcessInfo.processInfo.environment["SINATURA_OUT"] ?? NSTemporaryDirectory() + "sinatura-out"
        try? FileManager.default.createDirectory(atPath: d, withIntermediateDirectories: true)
        try? TestPKI.root.write(to: URL(fileURLWithPath: d + "/root.der")) // trust anchor for external validators
        return d
    }()

    func save(_ d: Data, _ name: String) { try? d.write(to: URL(fileURLWithPath: "\(Self.outDir)/\(name)")) }

    func request(page: Int = 0, file: PDFFile? = nil) -> SignatureRequest {
        var rect = PDFRect(x: 320, y: 60, width: 220, height: 70)
        if let g = file?.pages[page].geometry { rect = g.toPDFRect(left: 0.55, top: 0.85, width: 0.38, height: 0.09) }
        return SignatureRequest(pageIndex: page, rect: rect, reason: "Aprobado", location: "Aiazo",
                                stampLabel: "Firmado digitalmente", locale: Locale(identifier: "es_ES"),
                                timeZone: TimeZone(identifier: "Europe/Madrid")!, accentColor: 0x0F766E)
    }

    func verify(_ pdf: Data) throws -> VerificationResult { try PDFVerifier(crypto: OpenSSLCrypto()).verify(pdf) }

    func testSignClassicRSAWithTimestamp() async throws {
        let src = TestPKI.fixture("classic.pdf")
        let out = try await PDFSigner().sign(pdf: src, request: request(), signer: OpenSSLSigner(keyName: "signer-rsa"),
                                             timestampSource: OpenSSLTimestampSource())
        save(out, "ios-rsa-t.pdf")
        XCTAssertEqual(out.prefix(src.count), src, "original bytes must be untouched")
        let r = try verify(out)
        XCTAssertEqual(r.signatures.count, 1)
        let s = r.signatures[0]
        XCTAssertEqual(s.signerName, "Uxía Fernández")
        XCTAssertTrue(s.digestMatches)
        XCTAssertEqual(s.signatureValid, true)
        XCTAssertEqual(s.timestampValid, true)
        XCTAssertNotNil(s.timestampTime)
        XCTAssertTrue(s.coversWholeDocument)
        XCTAssertEqual(s.integrity, .intact)
        XCTAssertEqual(s.reason, "Aprobado")
        XCTAssertEqual(s.chain.count, 2)
        XCTAssertEqual(s.certificateValidAtSigningTime, true)
        // Other readers see the new structure too.
        let f = try PDFFile(out)
        XCTAssertEqual(f.pages.count, 2)
        XCTAssertEqual(f.resolve(f.catalog?["AcroForm"]).dict?["SigFlags"]?.int, 3)
    }

    func testSignXrefStreamPDFWithEC() async throws {
        let out = try await PDFSigner().sign(pdf: TestPKI.fixture("xrefstream.pdf"), request: request(),
                                             signer: OpenSSLSigner(keyName: "signer-ec"))
        save(out, "ios-ec-b.pdf")
        let f = try PDFFile(out)
        XCTAssertTrue(f.usesXrefStream, "update keeps the original's xref style")
        let s = try verify(out).signatures[0]
        XCTAssertEqual(s.integrity, .intact)
        XCTAssertEqual(s.signerName, "EC Test Signer")
        XCTAssertNil(s.timestampTime)
    }

    func testSignRotatedPage() async throws {
        let src = TestPKI.fixture("rotated.pdf")
        let file = try PDFFile(src)
        let out = try await PDFSigner().sign(pdf: src, request: request(page: 1, file: file),
                                             signer: OpenSSLSigner(keyName: "signer-rsa"))
        save(out, "ios-rotated.pdf")
        XCTAssertEqual(try verify(out).signatures.first?.integrity, .intact)
        let signed = try PDFFile(out)
        let annots = signed.resolve(signed.pages[1].dict["Annots"]).array ?? []
        let widget = signed.resolve(annots.last).dict
        let ap = signed.resolve(signed.resolve(widget?["AP"]).dict?["N"]).dict
        XCTAssertNotNil(ap?["Matrix"], "appearance is rotated to stay upright")
    }

    func testSecondSignatureKeepsFirstValid() async throws {
        let once = try await PDFSigner().sign(pdf: TestPKI.fixture("classic.pdf"), request: request(),
                                              signer: OpenSSLSigner(keyName: "signer-rsa"))
        var second = request(); second.rect.y += 90
        let twice = try await PDFSigner().sign(pdf: once, request: second, signer: OpenSSLSigner(keyName: "signer-ec"))
        save(twice, "ios-two-signatures.pdf")
        let r = try verify(twice)
        XCTAssertEqual(r.signatures.count, 2)
        XCTAssertFalse(r.signatures[0].coversWholeDocument)
        XCTAssertFalse(r.signatures[0].pagesChangedAfterSigning)
        XCTAssertEqual(r.signatures[0].integrity, .intact)
        XCTAssertEqual(r.signatures[1].integrity, .intact)
        let names = try PDFFile(twice).resolve(try PDFFile(twice).catalog?["AcroForm"]).dict?["Fields"]?.array?.count
        XCTAssertEqual(names, 2)
    }

    func testLongTermValidation() async throws {
        let out = try await PDFSigner().sign(pdf: TestPKI.fixture("classic.pdf"), request: request(),
                                             signer: OpenSSLSigner(keyName: "signer-rsa"),
                                             timestampSource: OpenSSLTimestampSource(),
                                             revocationSource: FixedRevocationSource())
        save(out, "ios-rsa-lta.pdf")
        let r = try verify(out)
        XCTAssertTrue(r.hasValidationData)
        XCTAssertEqual(r.signatures.count, 2)
        XCTAssertEqual(r.signatures[0].integrity, .intact)
        XCTAssertFalse(r.signatures[0].pagesChangedAfterSigning)
        XCTAssertTrue(r.signatures[1].isDocumentTimestamp)
        XCTAssertEqual(r.signatures[1].timestampValid, true)
        XCTAssertTrue(r.signatures[1].coversWholeDocument)
        let f = try PDFFile(out)
        let dss = f.resolve(f.catalog?["DSS"]).dict
        XCTAssertEqual(f.resolve(dss?["Certs"]).array?.count, 3) // signer, root, TSA
        XCTAssertEqual(f.resolve(dss?["CRLs"]).array?.count, 1)
    }

    func testTamperingIsDetected() async throws {
        var out = try await PDFSigner().sign(pdf: TestPKI.fixture("classic.pdf"), request: request(),
                                             signer: OpenSSLSigner(keyName: "signer-rsa"))
        let s = String(decoding: out, as: UTF8.self)
        let r = s.range(of: "595.2756")! // first page's MediaBox
        let i = s.utf8.distance(from: s.startIndex, to: r.lowerBound)
        out[i + 7] = UInt8(ascii: "7")
        XCTAssertEqual(try verify(out).signatures[0].integrity, .altered)
    }

    func testPageOutOfRange() async {
        var req = request(); req.pageIndex = 7
        do {
            _ = try await PDFSigner().sign(pdf: TestPKI.fixture("classic.pdf"), request: req, signer: OpenSSLSigner(keyName: "signer-rsa"))
            XCTFail("expected an error")
        } catch { XCTAssertEqual(error as? PDFError, .pageOutOfRange(7, 2)) }
    }

    // Web exports such as dompdf can come with whitespace before "%PDF-" and the end of the file cut
    // off. Acrobat repairs such files its own way and then rejected every signature appended to them.
    static let junk = Data("\r\n    \n    \n\n\n\n\n\n".utf8)

    func testSoundFilesAreLeftAlone() {
        for name in ["classic.pdf", "xrefstream.pdf", "rotated.pdf"] {
            let d = TestPKI.fixture(name)
            XCTAssertTrue(PDFStructure.isSound([UInt8](d)), name)
            XCTAssertFalse(PDFStructure.prepareForSigning(d).rebuild, name)
        }
    }

    func testWhitespaceBeforeHeaderAndTruncatedEnd() async throws {
        let src = TestPKI.fixture("classic.pdf")
        let damaged = Self.junk + src.prefix(src.count - Self.junk.count) // the shape of the file that failed
        XCTAssertFalse(PDFStructure.isSound([UInt8](damaged)))
        let out = try await PDFSigner().sign(pdf: damaged, request: request(), signer: OpenSSLSigner(keyName: "signer-rsa"),
                                             timestampSource: OpenSSLTimestampSource(),
                                             revocationSource: FixedRevocationSource())
        save(out, "ios-damaged-lta.pdf")
        XCTAssertTrue(PDFStructure.isSound([UInt8](out)), "signed file must be structurally sound")
        let r = try verify(out)
        XCTAssertEqual(r.signatures.count, 2)
        XCTAssertEqual(r.signatures[0].integrity, .intact)
        XCTAssertEqual(r.signatures[0].signatureValid, true)
        XCTAssertTrue(r.signatures[1].coversWholeDocument)
        XCTAssertEqual(try PDFFile(out).pages.count, 2)
    }

    func testDamagedXrefStreamFileIsRepaired() async throws {
        let damaged = Self.junk + TestPKI.fixture("xrefstream.pdf")
        let out = try await PDFSigner().sign(pdf: damaged, request: request(), signer: OpenSSLSigner(keyName: "signer-ec"))
        save(out, "ios-damaged-xrefstream.pdf")
        XCTAssertTrue(PDFStructure.isSound([UInt8](out)))
        XCTAssertEqual(try verify(out).signatures.first?.integrity, .intact)
    }

    func testSignedFilesAreNeverRewritten() async throws {
        let signed = try await PDFSigner().sign(pdf: TestPKI.fixture("classic.pdf"), request: request(), signer: OpenSSLSigner(keyName: "signer-rsa"))
        let damaged = Self.junk + signed
        XCTAssertEqual(PDFStructure.prepareForSigning(damaged).pdf, damaged)
        XCTAssertFalse(PDFStructure.prepareForSigning(damaged).rebuild)
    }
}
