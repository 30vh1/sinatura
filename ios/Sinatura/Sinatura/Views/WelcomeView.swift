import SwiftUI

struct WelcomeView: View {
    @EnvironmentObject var model: AppModel
    let openPDF: () -> Void
    let checkPDF: () -> Void
    @State private var showAbout = false

    var body: some View {
        ScrollView {
            VStack(spacing: 28) {
                VStack(spacing: 16) {
                    AppMark(size: 84)
                    Text(L("welcome_title"))
                        .font(.largeTitle.bold())
                        .multilineTextAlignment(.center)
                    Text(L("welcome_subtitle"))
                        .font(.body)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
                .padding(.top, 40)

                VStack(alignment: .leading, spacing: 18) {
                    Feature(icon: "key.fill", tint: Brand.blue, title: L("feature_keys_title"), text: L("feature_keys_body_ios"))
                    Feature(icon: "checkmark.seal.fill", tint: Brand.green, title: L("feature_valid_title"), text: L("feature_valid_body"))
                    Feature(icon: "square.and.arrow.up.fill", tint: Brand.indigo, title: L("feature_share_title"), text: L("feature_share_body"))
                }
                .padding(20)
                .background(.background.secondary, in: RoundedRectangle(cornerRadius: 22, style: .continuous))

                VStack(spacing: 12) {
                    Button(action: openPDF) {
                        Label(L("open_pdf"), systemImage: "doc.fill").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(PrimaryButtonStyle())
                    Button(action: checkPDF) {
                        Label(L("check_signatures"), systemImage: "checkmark.shield").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(SecondaryButtonStyle())
                    Button { model.showCertificates = true } label: {
                        Label(model.identities.isEmpty ? L("import_certificate") : L("certificates"), systemImage: "person.text.rectangle")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(SecondaryButtonStyle())
                }
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 32)
            .frame(maxWidth: 560)
            .frame(maxWidth: .infinity)
        }
        .background(Color(.systemGroupedBackground))
        .overlay(alignment: .topTrailing) {
            Button { showAbout = true } label: { Image(systemName: "info.circle").font(.title3) }
                .padding()
                .accessibilityLabel(L("about"))
        }
        .sheet(isPresented: $showAbout) { AboutView() }
    }
}

private struct Feature: View {
    let icon: String, tint: Color, title: String, text: String

    var body: some View {
        HStack(alignment: .top, spacing: 14) {
            Image(systemName: icon)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(tint)
                .frame(width: 40, height: 40)
                .background(tint.opacity(0.12), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            VStack(alignment: .leading, spacing: 3) {
                Text(title).font(.headline)
                Text(text).font(.subheadline).foregroundStyle(.secondary)
            }
        }
    }
}

/// The app icon drawn in SwiftUI: a document with a signature and a green seal.
struct AppMark: View {
    var size: CGFloat

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: size * 0.23, style: .continuous).fill(Brand.gradient)
            Image(systemName: "signature")
                .font(.system(size: size * 0.42, weight: .semibold))
                .foregroundStyle(.white)
            Image(systemName: "checkmark.seal.fill")
                .font(.system(size: size * 0.26))
                .foregroundStyle(.white, Brand.green)
                .offset(x: size * 0.26, y: size * 0.24)
        }
        .frame(width: size, height: size)
        .shadow(color: Brand.indigo.opacity(0.3), radius: 12, y: 6)
        .accessibilityHidden(true)
    }
}

struct PrimaryButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .padding(.vertical, 15)
            .foregroundStyle(.white)
            .background(enabled ? AnyShapeStyle(Brand.gradient) : AnyShapeStyle(Color.gray.opacity(0.4)),
                        in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .opacity(configuration.isPressed ? 0.85 : 1)
            .scaleEffect(configuration.isPressed ? 0.98 : 1)
    }
}

struct SecondaryButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .padding(.vertical, 14)
            .foregroundStyle(Brand.blue)
            .background(Brand.blue.opacity(configuration.isPressed ? 0.18 : 0.1),
                        in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}
