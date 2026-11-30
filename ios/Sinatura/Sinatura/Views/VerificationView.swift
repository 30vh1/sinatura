import SwiftUI
import SinaturaCore

struct VerificationView: View {
    @EnvironmentObject var model: AppModel
    let checkAnother: () -> Void

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    switch model.verification?.outcome {
                    case nil:
                        ProgressView(L("verify_checking")).padding(.top, 80)
                    case .unreadable?:
                        Summary(status: .invalid, text: L("verify_summary_unreadable"))
                    case .checked(let checks, _)?:
                        if checks.isEmpty {
                            Summary(status: nil, text: L("verify_summary_none"))
                        } else {
                            let invalid = checks.contains { $0.status == .invalid }
                            let valid = checks.allSatisfy { $0.status == .valid }
                            Summary(status: invalid ? .invalid : (valid ? .valid : .unknown),
                                    text: invalid ? L("verify_summary_invalid") : (valid ? L("verify_summary_valid") : L("verify_summary_unknown")),
                                    detail: !invalid && !valid ? L("verify_unknown_hint") : nil)
                            ForEach(checks) { SignatureCard(check: $0) }
                        }
                    }
                    Text(L("verify_footer")).font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
                    VStack(spacing: 12) {
                        if model.verification?.outcome != nil, model.signedData == nil {
                            Button { model.signVerifiedDocument() } label: {
                                Label(L("sign_this_document"), systemImage: "signature").frame(maxWidth: .infinity)
                            }
                            .buttonStyle(PrimaryButtonStyle())
                        }
                        Button(action: checkAnother) {
                            Label(L("check_another_pdf"), systemImage: "doc.viewfinder").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(SecondaryButtonStyle())
                    }
                }
                .padding(16)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle(model.verification?.fileName ?? L("verify_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button { model.leaveVerification() } label: { Label(L("back"), systemImage: "chevron.left") }
                }
            }
        }
    }
}

private extension SignatureCheck.Status {
    var color: Color {
        switch self {
        case .valid: return Brand.green
        case .invalid: return Brand.red
        case .unknown: return Brand.amber
        }
    }
    var icon: String {
        switch self {
        case .valid: return "checkmark.seal.fill"
        case .invalid: return "xmark.octagon.fill"
        case .unknown: return "exclamationmark.triangle.fill"
        }
    }
    var label: String {
        switch self {
        case .valid: return L("status_valid")
        case .invalid: return L("status_invalid")
        case .unknown: return L("status_unknown")
        }
    }
}

private struct Summary: View {
    let status: SignatureCheck.Status?
    let text: String
    var detail: String? = nil

    var body: some View {
        let color = status?.color ?? .secondary
        VStack(spacing: 10) {
            Image(systemName: status?.icon ?? "doc.questionmark")
                .font(.system(size: 44)).foregroundStyle(color)
            Text(text).font(.title3.bold()).multilineTextAlignment(.center)
            if let detail { Text(detail).font(.subheadline).foregroundStyle(.secondary).multilineTextAlignment(.center) }
        }
        .padding(20)
        .frame(maxWidth: .infinity)
        .background(color.opacity(0.1), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }
}

private struct SignatureCard: View {
    let check: SignatureCheck
    @State private var showDetails = false

    var body: some View {
        let r = check.report
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(r.isDocumentTimestamp ? L("kind_doc_timestamp") : r.signerName).font(.headline)
                    if let t = r.timestampTime, !r.isDocumentTimestamp {
                        Text(L("signed_at_proven_fmt", format(t))).font(.caption).foregroundStyle(.secondary)
                    } else if let t = r.claimedTime {
                        Text(L("signed_at_claimed_fmt", format(t))).font(.caption).foregroundStyle(.secondary)
                    } else if let t = r.timestampTime {
                        Text(L("timestamped_at_fmt", format(t))).font(.caption).foregroundStyle(.secondary)
                    }
                    if let reason = r.reason, !reason.isEmpty { Text(L("reason_fmt", reason)).font(.caption).foregroundStyle(.secondary) }
                    if let loc = r.location, !loc.isEmpty { Text(L("location_fmt", loc)).font(.caption).foregroundStyle(.secondary) }
                }
                Spacer()
                Label(check.status.label, systemImage: check.status.icon)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(check.status.color)
                    .padding(.horizontal, 10).padding(.vertical, 5)
                    .background(check.status.color.opacity(0.12), in: Capsule())
            }
            VStack(alignment: .leading, spacing: 8) {
                ForEach(check.findings, id: \.self) { f in
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: icon(f.level)).foregroundStyle(color(f.level)).frame(width: 18)
                        Text(f.text).font(.subheadline)
                    }
                }
            }
            if !r.chain.isEmpty {
                DisclosureGroup(isExpanded: $showDetails) {
                    VStack(alignment: .leading, spacing: 10) {
                        ForEach(Array(r.chain.enumerated()), id: \.offset) { _, c in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(c.displayName).font(.subheadline.weight(.semibold))
                                Text(L("cert_issued_by_fmt", c.issuerName.commonName ?? c.issuerName.description)).font(.caption)
                                Text(L("cert_validity_fmt", format(c.notBefore, time: false), format(c.notAfter, time: false))).font(.caption)
                            }
                            .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.top, 6)
                    .frame(maxWidth: .infinity, alignment: .leading)
                } label: {
                    Text(showDetails ? L("hide_cert_details") : L("show_cert_details")).font(.subheadline.weight(.semibold))
                }
            }
        }
        .card()
    }

    private func format(_ d: Date, time: Bool = true) -> String {
        time ? d.formatted(.dateTime.day().month(.abbreviated).year().hour().minute().locale(appLocale))
             : d.formatted(.dateTime.day().month(.abbreviated).year().locale(appLocale))
    }

    private func icon(_ l: SignatureCheck.Level) -> String {
        switch l {
        case .ok: return "checkmark.circle.fill"
        case .warning: return "exclamationmark.triangle.fill"
        case .error: return "xmark.circle.fill"
        case .info: return "info.circle.fill"
        }
    }

    private func color(_ l: SignatureCheck.Level) -> Color {
        switch l {
        case .ok: return Brand.green
        case .warning: return Brand.amber
        case .error: return Brand.red
        case .info: return .secondary
        }
    }
}
