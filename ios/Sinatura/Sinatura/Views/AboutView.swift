import SwiftUI

struct AboutView: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack(spacing: 16) {
                        AppMark(size: 56)
                        VStack(alignment: .leading) {
                            Text("Sinatura").font(.title2.bold())
                            Text("\(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "") · Aiazo")
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 6)
                }
                Section { Text(L("about_body")) }
                Section { Text(L("about_privacy")) }
                Section(L("about_licenses")) {
                    Text(L("about_licenses_ios"))
                }
            }
            .navigationTitle(L("about"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("ok")) { dismiss() } } }
        }
    }
}
