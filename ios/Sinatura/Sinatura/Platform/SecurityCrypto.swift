import Foundation
import Security
import SinaturaCore

/// Signature checks and certificate trust with the Security framework.
struct SecurityCrypto: SignatureCrypto {
    func verify(signature: Data, message: Data, signatureAlgorithmOID: String, digestAlgorithmOID: String,
                certificate: X509Certificate) -> Bool? {
        guard let cert = SecCertificateCreateWithData(nil, certificate.der as CFData),
              let key = SecCertificateCopyKey(cert) else { return nil }
        let digest = Self.digestOf[signatureAlgorithmOID] ?? digestAlgorithmOID
        let alg: SecKeyAlgorithm
        switch (certificate.isRSA, digest) {
        case (true, Hash.sha1OID): alg = .rsaSignatureMessagePKCS1v15SHA1
        case (true, Hash.sha256OID): alg = .rsaSignatureMessagePKCS1v15SHA256
        case (true, Hash.sha384OID): alg = .rsaSignatureMessagePKCS1v15SHA384
        case (true, Hash.sha512OID): alg = .rsaSignatureMessagePKCS1v15SHA512
        case (false, Hash.sha1OID): alg = .ecdsaSignatureMessageX962SHA1
        case (false, Hash.sha256OID): alg = .ecdsaSignatureMessageX962SHA256
        case (false, Hash.sha384OID): alg = .ecdsaSignatureMessageX962SHA384
        case (false, Hash.sha512OID): alg = .ecdsaSignatureMessageX962SHA512
        default: return nil
        }
        if signatureAlgorithmOID == "1.2.840.113549.1.1.10" { return nil } // RSASSA-PSS: not supported here
        return SecKeyVerifySignature(key, alg, message as CFData, signature as CFData, nil)
    }

    private static let digestOf: [String: String] = [
        "1.2.840.113549.1.1.5": Hash.sha1OID, "1.2.840.113549.1.1.11": Hash.sha256OID,
        "1.2.840.113549.1.1.12": Hash.sha384OID, "1.2.840.113549.1.1.13": Hash.sha512OID,
        "1.2.840.10045.4.1": Hash.sha1OID, "1.2.840.10045.4.3.2": Hash.sha256OID,
        "1.2.840.10045.4.3.3": Hash.sha384OID, "1.2.840.10045.4.3.4": Hash.sha512OID,
    ]

    /// Whether the chain leads to a root trusted by this device (offline, at `date`).
    /// Certificates imported by the user into the app are not roots, so only system and
    /// user-installed (Settings) roots count.
    static func isTrusted(_ chain: [X509Certificate], at date: Date?) -> Bool {
        let certs = chain.compactMap { SecCertificateCreateWithData(nil, $0.der as CFData) }
        guard !certs.isEmpty else { return false }
        var trust: SecTrust?
        guard SecTrustCreateWithCertificates(certs as CFArray, SecPolicyCreateBasicX509(), &trust) == errSecSuccess,
              let trust else { return false }
        SecTrustSetNetworkFetchAllowed(trust, false)
        if let date { SecTrustSetVerifyDate(trust, date as CFDate) }
        return SecTrustEvaluateWithError(trust, nil)
    }
}
