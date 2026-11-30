import SwiftUI

@main
struct SinaturaApp: App {
    @StateObject private var model = AppModel()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(model)
                .onOpenURL { model.handle(url: $0) }
                .tint(Brand.blue)
        }
    }
}

struct RootView: View {
    @EnvironmentObject var model: AppModel
    @State private var importing = false
    @State private var importForVerification = false

    var body: some View {
        Group {
            switch model.screen {
            case .welcome: WelcomeView(openPDF: { open(verify: false) }, checkPDF: { open(verify: true) })
            case .workspace: WorkspaceView()
            case .signed: SignedView()
            case .verification: VerificationView(checkAnother: { open(verify: true) })
            }
        }
        .animation(.snappy, value: model.screen)
        .fileImporter(isPresented: $importing, allowedContentTypes: [.pdf]) { result in
            if case .success(let url) = result { model.handle(url: url, forVerification: importForVerification) }
        }
        .sheet(item: $model.pendingImport) { PasswordSheet(pending: $0).environmentObject(model) }
        .sheet(isPresented: $model.showCertificates) { CertificatesView().environmentObject(model) }
        .alert(L("error_title"), isPresented: Binding(get: { model.errorMessage != nil }, set: { if !$0 { model.errorMessage = nil } })) {
            Button(L("ok"), role: .cancel) {}
        } message: { Text(model.errorMessage ?? "") }
        .overlay(alignment: .bottom) { ToastView() }
        .environment(\.openPDF, { open(verify: false) })
    }

    private func open(verify: Bool) {
        importForVerification = verify
        importing = true
    }
}

private struct OpenPDFKey: EnvironmentKey { static let defaultValue: () -> Void = {} }
extension EnvironmentValues {
    /// Shows the PDF picker (for signing).
    var openPDF: () -> Void {
        get { self[OpenPDFKey.self] }
        set { self[OpenPDFKey.self] = newValue }
    }
}

struct ToastView: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        if let text = model.toast {
            Text(text)
                .font(.subheadline.weight(.medium))
                .padding(.horizontal, 16).padding(.vertical, 10)
                .background(.thinMaterial, in: Capsule())
                .padding(.bottom, 24)
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .task(id: text) {
                    try? await Task.sleep(for: .seconds(2.5))
                    withAnimation { model.toast = nil }
                }
        }
    }
}
