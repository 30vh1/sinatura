import SwiftUI
import PDFKit
import QuickLook

struct SignedView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.openPDF) private var openPDF
    @State private var exporting = false
    @State private var confirmOverwrite = false
    @State private var shareURL: URL?
    /// Set to show the signed PDF full screen in Quick Look (which also offers "Open in…").
    @State private var quickLookURL: URL?
    @State private var preview: PDFKit.PDFDocument?

    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                VStack(spacing: 10) {
                    Image(systemName: "checkmark.seal.fill")
                        .font(.system(size: 56))
                        .foregroundStyle(.white, Brand.green)
                        .symbolEffect(.bounce, value: model.signedData?.count)
                    Text(L("signed_title")).font(.title.bold())
                    if let name = model.selectedIdentity?.name {
                        Text(L("signed_by_fmt", name)).foregroundStyle(.secondary)
                    }
                }
                .padding(.top, 24)

                if let page = preview?.page(at: model.pageIndex) {
                    let box = page.bounds(for: .cropBox)
                    let sideways = page.rotation % 180 != 0
                    PageImage(page: page)
                        .aspectRatio(sideways ? box.height / box.width : box.width / box.height, contentMode: .fit)
                        .clipShape(RoundedRectangle(cornerRadius: 4))
                        .shadow(color: .black.opacity(0.12), radius: 10, y: 4)
                        .frame(maxHeight: 380)
                }

                VStack(spacing: 12) {
                    if let url = shareURL {
                        ShareLink(item: url) {
                            Label(L("share"), systemImage: "square.and.arrow.up").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(PrimaryButtonStyle())
                        Button { quickLookURL = url } label: {
                            Label(L("open_signed"), systemImage: "doc.text.magnifyingglass").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(SecondaryButtonStyle())
                    }
                    Button { exporting = true } label: {
                        Label(L("save_as"), systemImage: "square.and.arrow.down").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(SecondaryButtonStyle())
                    if model.document?.url != nil {
                        Button { confirmOverwrite = true } label: {
                            Label(L("overwrite"), systemImage: "arrow.triangle.2.circlepath.doc.on.clipboard").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(SecondaryButtonStyle())
                    } else {
                        Text(L("read_only_hint_ios")).font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
                    }
                }

                VStack(spacing: 4) {
                    Button(L("view_signatures")) { model.verifyCurrent() }
                    Button(L("sign_again")) { model.signAgain() }
                    Button(L("open_another"), action: openPDF)
                }
                .font(.subheadline.weight(.semibold))
                .buttonStyle(.borderless)
                .padding(.bottom, 24)
            }
            .padding(.horizontal, 20)
            .frame(maxWidth: 560)
            .frame(maxWidth: .infinity)
        }
        .background(Color(.systemGroupedBackground))
        .overlay(alignment: .topLeading) {
            Button { model.closeDocument() } label: { Image(systemName: "xmark").font(.headline).padding() }
                .accessibilityLabel(L("close_document"))
        }
        .task(id: model.signedData) {
            shareURL = model.signedTempURL()
            preview = model.signedData.flatMap { PDFKit.PDFDocument(data: $0) }
        }
        .quickLookPreview($quickLookURL)
        .fileExporter(isPresented: $exporting, document: model.signedData.map { PDFFileDocument(data: $0) }, contentType: .pdf,
                      defaultFilename: model.signedFileName) { result in
            switch result {
            case .success(let url): model.toast = L("status_saved", url.lastPathComponent)
            case .failure(let e): model.errorMessage = L("status_save_failed", e.localizedDescription)
            }
        }
        .confirmationDialog(L("overwrite_confirm_title"), isPresented: $confirmOverwrite, titleVisibility: .visible) {
            Button(L("overwrite"), role: .destructive) { model.overwriteOriginal() }
        } message: {
            Text(L("overwrite_confirm_body"))
        }
    }
}
