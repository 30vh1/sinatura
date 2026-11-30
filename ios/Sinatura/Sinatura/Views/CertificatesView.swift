import SwiftUI
import UniformTypeIdentifiers

/// Lists imported certificates; pick one for signing, import a .p12/.pfx, or delete.
struct CertificatesView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var importing = false
    @State private var toDelete: StoredIdentity?

    var body: some View {
        NavigationStack {
            List {
                if model.identities.isEmpty {
                    ContentUnavailableView(L("no_certificates_title"), systemImage: "person.text.rectangle",
                                           description: Text(L("no_certificates_body")))
                } else {
                    Section {
                        ForEach(model.identities) { id in
                            Button {
                                model.selectedIdentityID = id.id
                                dismiss()
                            } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(id.name).font(.headline).foregroundStyle(.primary)
                                        Text(L("cert_details_fmt", id.issuer, id.validUntil.formatted(.dateTime.day().month().year().locale(appLocale))))
                                            .font(.caption).foregroundStyle(id.isExpired ? Brand.red : .secondary)
                                    }
                                    Spacer()
                                    if id.id == model.selectedIdentityID {
                                        Image(systemName: "checkmark.circle.fill").foregroundStyle(Brand.blue)
                                    }
                                }
                            }
                            .swipeActions {
                                Button(L("delete"), role: .destructive) { toDelete = id }
                            }
                        }
                    } footer: {
                        Text(L("certificates_footer"))
                    }
                }
            }
            .navigationTitle(L("certificates"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("done")) { dismiss() } }
                ToolbarItem(placement: .primaryAction) {
                    Button { importing = true } label: { Label(L("import_certificate"), systemImage: "plus") }
                }
            }
            .safeAreaInset(edge: .bottom) {
                if model.identities.isEmpty {
                    Button { importing = true } label: {
                        Label(L("import_certificate"), systemImage: "square.and.arrow.down").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(PrimaryButtonStyle())
                    .padding()
                }
            }
            .fileImporter(isPresented: $importing, allowedContentTypes: [.pkcs12, UTType(filenameExtension: "pfx") ?? .data]) { result in
                if case .success(let url) = result { model.handle(url: url) }
            }
            .sheet(item: $model.pendingImport) { PasswordSheet(pending: $0).environmentObject(model) }
            .confirmationDialog(L("delete_certificate_title"), isPresented: Binding(get: { toDelete != nil }, set: { if !$0 { toDelete = nil } }),
                                titleVisibility: .visible) {
                Button(L("delete"), role: .destructive) { if let d = toDelete { model.delete(d) } }
            } message: {
                Text(L("delete_certificate_body_fmt", toDelete?.name ?? ""))
            }
        }
    }
}

/// Asks for the password of a .p12/.pfx file and imports it into the keychain.
struct PasswordSheet: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let pending: PendingImport
    @State private var password = ""
    @State private var error: String?
    @FocusState private var focused: Bool

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    SecureField(L("password"), text: $password)
                        .textContentType(.password)
                        .focused($focused)
                        .submitLabel(.done)
                        .onSubmit(importNow)
                } header: {
                    Text(L("cert_password_prompt_fmt", pending.fileName))
                } footer: {
                    if let error { Text(error).foregroundStyle(Brand.red) } else { Text(L("cert_password_footer")) }
                }
            }
            .navigationTitle(L("import_certificate_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("cancel")) { model.pendingImport = nil; dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) { Button(L("import"), action: importNow) }
            }
            .onAppear { focused = true }
        }
        .presentationDetents([.medium])
    }

    private func importNow() {
        if let e = model.importPending(password: password) { error = e } else { dismiss() }
    }
}
