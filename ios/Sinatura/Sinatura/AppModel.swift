import SwiftUI
import PDFKit
import UniformTypeIdentifiers
import SinaturaCore

/// Looks up a string in Localizable.xcstrings and fills in %1$@ / %1$ld style arguments.
func L(_ key: String, _ args: CVarArg...) -> String {
    let format = NSLocalizedString(key, comment: "")
    return args.isEmpty ? format : String(format: format, locale: appLocale, arguments: args)
}

/// The language the app is shown in (en, es or gl), used for dates on the stamp too.
var appLocale: Locale { Locale(identifier: Bundle.main.preferredLocalizations.first ?? "en") }

enum Brand {
    static let blue = Color(rgb: 0x2F5BEA)
    static let indigo = Color(rgb: 0x4F2FD6)
    static let green = Color(rgb: 0x10B981)
    static let amber = Color(rgb: 0xD97706)
    static let red = Color(rgb: 0xDC2626)
    static let gradient = LinearGradient(colors: [Color(rgb: 0x3B6BFF), indigo], startPoint: .topLeading, endPoint: .bottomTrailing)
    static let accents: [UInt32] = [0x2563EB, 0x4F46E5, 0x7C3AED, 0x0891B2, 0x059669, 0xD97706, 0xDC2626, 0x334155]
}

extension Color {
    init(rgb: UInt32) {
        self.init(red: Double((rgb >> 16) & 0xff) / 255, green: Double((rgb >> 8) & 0xff) / 255, blue: Double(rgb & 0xff) / 255)
    }
}

/// An open PDF.
struct OpenedDocument {
    var data: Data
    /// File name without extension.
    var name: String
    /// Original location, when the file can be written back (overwrite).
    var url: URL?
    var pdf: PDFKit.PDFDocument
    var geometries: [PageGeometry]

    init(data: Data, name: String, url: URL?) throws {
        guard let pdf = PDFKit.PDFDocument(data: data), pdf.pageCount > 0 else { throw PDFError.notAPDF }
        if pdf.isLocked || pdf.isEncrypted { throw PDFError.encrypted }
        let file = try PDFFile(data)
        self.data = data; self.name = name; self.url = url; self.pdf = pdf
        self.geometries = file.pages.map(\.geometry)
    }
}

struct PendingImport: Identifiable {
    let id = UUID()
    let data: Data
    let fileName: String
}

@MainActor
final class AppModel: ObservableObject {
    enum Screen { case welcome, workspace, signed, verification }

    @Published var screen: Screen = .welcome
    @Published var document: OpenedDocument? = nil
    @Published var signedData: Data? = nil
    @Published var identities: [StoredIdentity] = []
    @Published var selectedIdentityID: Data? = nil { didSet { defaults.set(selectedIdentityID, forKey: "identity") } }
    @Published var pageIndex = 0
    /// Signature box as fractions of the displayed page, origin top-left.
    @Published var box = CGRect(x: 0.52, y: 0.82, width: 0.42, height: 0.1)
    @Published var accent: UInt32 { didSet { defaults.set(Int(accent), forKey: "accent") } }
    @Published var useTimestamp: Bool { didSet { defaults.set(useTimestamp, forKey: "timestamp") } }
    @Published var useLTV: Bool { didSet { defaults.set(useLTV, forKey: "ltv") } }
    @Published var busy = false
    @Published var errorMessage: String? = nil
    @Published var toast: String? = nil
    @Published var verification: VerificationState? = nil
    @Published var pendingImport: PendingImport? = nil
    @Published var showCertificates = false

    private let defaults = UserDefaults.standard
    static let tsaURL = URL(string: "http://timestamp.digicert.com")!

    init() {
        let d = UserDefaults.standard
        accent = d.object(forKey: "accent").map { UInt32(($0 as? Int) ?? 0x2563EB) } ?? Brand.accents[0]
        useTimestamp = d.object(forKey: "timestamp") as? Bool ?? true
        useLTV = d.object(forKey: "ltv") as? Bool ?? false
        selectedIdentityID = d.data(forKey: "identity")
        reloadIdentities()
    }

    var selectedIdentity: StoredIdentity? { identities.first { $0.id == selectedIdentityID } }

    func reloadIdentities() {
        identities = CertificateStore.all()
        if selectedIdentity == nil { selectedIdentityID = identities.first(where: { !$0.isExpired })?.id ?? identities.first?.id }
    }

    // MARK: Opening files

    /// Handles a file from the document picker, "Open in" or Share: PDFs open, .p12/.pfx start an import.
    func handle(url: URL, forVerification: Bool = false) {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let ext = url.pathExtension.lowercased()
        do {
            let data = try Data(contentsOf: url)
            if ext == "p12" || ext == "pfx" {
                pendingImport = PendingImport(data: data, fileName: url.lastPathComponent)
                return
            }
            let name = url.deletingPathExtension().lastPathComponent
            // Copies handed over in the Inbox folder can't be written back meaningfully.
            let writable = !url.path.contains("/Inbox/") && FileManager.default.isWritableFile(atPath: url.path)
            if forVerification {
                verify(data: data, name: name)
                return
            }
            document = try OpenedDocument(data: data, name: name, url: writable ? url : nil)
            signedData = nil
            pageIndex = max(0, (document?.pdf.pageCount ?? 1) - 1) // last page is where signatures usually go
            resetBox()
            screen = .workspace
        } catch {
            errorMessage = L("status_open_failed", error.localizedDescription)
        }
    }

    func resetBox() {
        guard let g = document?.geometries[pageIndex] else { return }
        let w = 0.42
        // Keep the stamp about 3.2 : 1 in page points.
        let h = min(0.3, w * g.displayWidth / 3.2 / g.displayHeight)
        box = CGRect(x: 1 - w - 0.05, y: 1 - h - 0.06, width: w, height: h)
    }

    func closeDocument() {
        document = nil; signedData = nil; screen = .welcome
    }

    // MARK: Certificates

    func importPending(password: String) -> String? {
        guard let p = pendingImport else { return nil }
        do {
            let id = try CertificateStore.importPKCS12(p.data, password: password)
            pendingImport = nil
            reloadIdentities()
            selectedIdentityID = id.id
            toast = L("imported_fmt", id.name)
            return nil
        } catch {
            return error.localizedDescription
        }
    }

    func delete(_ identity: StoredIdentity) {
        CertificateStore.delete(identity)
        if selectedIdentityID == identity.id { selectedIdentityID = nil }
        reloadIdentities()
    }

    // MARK: Signing

    func sign() async {
        guard let doc = document, let identity = selectedIdentity else { return }
        busy = true
        defer { busy = false }
        do {
            let rect = doc.geometries[pageIndex].toPDFRect(left: box.minX, top: box.minY, width: box.width, height: box.height)
            let request = SignatureRequest(pageIndex: pageIndex, rect: rect, stampLabel: L("stamp_label"),
                                           locale: appLocale, timeZone: .current, accentColor: accent)
            let signer = try CertificateStore.signer(for: identity)
            let tsa: TimestampSource? = useTimestamp ? HTTPTimestampSource(url: Self.tsaURL) : nil
            let revocation: RevocationSource? = useLTV ? HTTPRevocationSource() : nil
            let input = doc.data
            let out = try await Task.detached(priority: .userInitiated) {
                try await PDFSigner().sign(pdf: input, request: request, signer: signer,
                                           timestampSource: tsa, revocationSource: revocation)
            }.value
            signedData = out
            screen = .signed
        } catch {
            errorMessage = L("status_sign_failed", error.localizedDescription)
        }
    }

    /// Continue with the signed file as the new document (to add another signature).
    func signAgain() {
        guard let out = signedData, let doc = document,
              let next = try? OpenedDocument(data: out, name: doc.name, url: doc.url) else { return }
        document = next
        signedData = nil
        screen = .workspace
    }

    var signedFileName: String { (document?.name ?? "document") + L("signed_file_suffix") }

    /// The signed file in a temporary folder, for sharing.
    func signedTempURL() -> URL? {
        guard let data = signedData else { return nil }
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("share", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let url = dir.appendingPathComponent(signedFileName + ".pdf")
        do { try data.write(to: url, options: .atomic); return url } catch { return nil }
    }

    func overwriteOriginal() {
        guard let data = signedData, let url = document?.url else { return }
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        do {
            try data.write(to: url, options: .atomic)
            toast = L("status_saved", url.lastPathComponent)
        } catch {
            errorMessage = L("status_save_failed", error.localizedDescription)
        }
    }

    // MARK: Verification

    func verify(data: Data, name: String) {
        let state = VerificationState(fileName: name, data: data)
        verification = state
        screen = .verification
        Task {
            let outcome = await Task.detached(priority: .userInitiated) { Verification.check(data) }.value
            if verification?.id == state.id { verification?.outcome = outcome }
        }
    }

    func verifyCurrent() {
        guard let data = signedData ?? document?.data else { return }
        verify(data: data, name: document?.name ?? "")
    }

    /// From the verification screen: open the checked file for signing.
    func signVerifiedDocument() {
        guard let v = verification, let doc = try? OpenedDocument(data: v.data, name: v.fileName, url: nil) else { return }
        document = doc
        signedData = nil
        pageIndex = doc.pdf.pageCount - 1
        resetBox()
        screen = .workspace
    }

    func leaveVerification() {
        screen = signedData != nil ? .signed : (document != nil ? .workspace : .welcome)
    }
}

/// Wraps a PDF for the "Save as" exporter.
struct PDFFileDocument: FileDocument {
    static var readableContentTypes: [UTType] { [.pdf] }
    var data: Data
    init(data: Data) { self.data = data }
    init(configuration: ReadConfiguration) throws { data = configuration.file.regularFileContents ?? Data() }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper { FileWrapper(regularFileWithContents: data) }
}
