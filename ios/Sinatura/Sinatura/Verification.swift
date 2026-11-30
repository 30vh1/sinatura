import Foundation
import SinaturaCore

struct VerificationState: Identifiable {
    let id = UUID()
    let fileName: String
    let data: Data
    var outcome: VerificationOutcome? = nil
}

enum VerificationOutcome {
    case unreadable
    case checked([SignatureCheck], hasValidationData: Bool)
}

/// One signature as presented to the user: an overall status and a list of findings.
struct SignatureCheck: Identifiable {
    enum Status { case valid, invalid, unknown }
    enum Level { case ok, warning, error, info }
    struct Finding: Hashable { let level: Level; let text: String }

    let id = UUID()
    let report: SignatureReport
    let status: Status
    let findings: [Finding]
    let trustedRoot: Bool
}

enum Verification {
    /// Runs off the main thread: parsing, hashing and trust evaluation.
    static func check(_ data: Data) -> VerificationOutcome {
        guard let result = try? PDFVerifier(crypto: SecurityCrypto()).verify(data) else { return .unreadable }
        let checks = result.signatures.map { build($0, hasLTV: result.hasValidationData) }
        return .checked(checks, hasValidationData: result.hasValidationData)
    }

    private static func build(_ r: SignatureReport, hasLTV: Bool) -> SignatureCheck {
        var f = [SignatureCheck.Finding]()
        func add(_ l: SignatureCheck.Level, _ t: String) { f.append(.init(level: l, text: t)) }

        // Integrity
        if !r.digestMatches { add(.error, L("chk_altered")) }
        else if r.signatureValid == false { add(.error, L("chk_bad_signature")) }
        else if r.signatureValid == nil { add(.warning, L("chk_unsupported")) }
        else if r.pagesChangedAfterSigning { add(.error, L("chk_later_content")) }
        else if r.coversWholeDocument { add(.ok, L("chk_unchanged")) }
        else { add(.ok, L("chk_later_signatures")) }

        // Signer certificate
        let when = r.timestampTime ?? r.claimedTime ?? Date()
        var trusted = false
        if !r.isDocumentTimestamp {
            trusted = SecurityCrypto.isTrusted(r.chain, at: when)
            let issuer = r.chain.dropFirst().first?.displayName
                ?? r.signerCertificate.map { $0.issuerName.commonName ?? $0.issuerName.description } ?? "?"
            if trusted { add(.ok, L("chk_trusted_fmt", issuer)) }
            else if let last = r.chain.last, !last.isSelfIssued { add(.warning, L("chk_incomplete")) }
            else { add(.warning, L("chk_untrusted_fmt", r.chain.last?.displayName ?? issuer)) }
            if let c = r.signerCertificate, r.certificateValidAtSigningTime == false {
                if when < c.notBefore { add(.error, L("chk_not_yet_valid")) }
                else if r.timestampTime != nil { add(.error, L("chk_expired_at_signing")) }
                else { add(.warning, L("chk_expired_no_timestamp")) }
            }
        }

        // Timestamp
        var tsaTrusted = true
        if r.timestampTime == nil {
            if !r.isDocumentTimestamp { add(.info, L("chk_no_timestamp")) }
        } else if r.timestampValid == false {
            add(.error, L("chk_timestamp_invalid"))
        } else {
            tsaTrusted = SecurityCrypto.isTrusted(r.timestampChain, at: r.timestampTime)
            let name = r.timestampAuthority ?? "?"
            add(tsaTrusted ? .ok : .warning, L(tsaTrusted ? "chk_timestamp_fmt" : "chk_timestamp_untrusted_fmt", name))
        }
        if r.isDocumentTimestamp { trusted = tsaTrusted && r.timestampValid == true }

        add(hasLTV ? .ok : .info, L(hasLTV ? "chk_ltv" : "chk_revocation_not_checked"))

        let status: SignatureCheck.Status
        if f.contains(where: { $0.level == .error }) { status = .invalid }
        else if trusted && tsaTrusted && r.signatureValid == true { status = .valid }
        else { status = .unknown }
        return SignatureCheck(report: r, status: status, findings: f, trustedRoot: trusted)
    }
}
