import Foundation
import Security
import SinaturaCore

/// A certificate with its private key, imported from a .p12/.pfx file into this app's keychain.
/// iOS does not let apps use certificates installed in Settings, so users import them here once.
struct StoredIdentity: Identifiable, Hashable {
    /// SHA-256 of the signer certificate.
    let id: Data
    let certificate: X509Certificate
    let chain: [Data]
    let persistentRef: Data

    var name: String { certificate.displayName }
    var issuer: String { certificate.issuerName.commonName ?? certificate.issuerName.description }
    var validUntil: Date { certificate.notAfter }
    var isExpired: Bool { certificate.notAfter < Date() }

    static func == (a: StoredIdentity, b: StoredIdentity) -> Bool { a.id == b.id }
    func hash(into h: inout Hasher) { h.combine(id) }
}

enum CertificateStoreError: LocalizedError {
    case wrongPassword
    case noIdentity
    case unsupportedKey
    case keychain(OSStatus)

    var errorDescription: String? {
        switch self {
        case .wrongPassword: return L("wrong_password")
        case .noIdentity: return L("no_identity_in_file")
        case .unsupportedKey: return L("unsupported_key")
        case .keychain(let s): return L("keychain_error_fmt", Int(s))
        }
    }
}

enum CertificateStore {
    private static let label = "Sinatura signing identity"

    /// Imports the first identity of a PKCS#12 file. Returns the stored identity.
    static func importPKCS12(_ data: Data, password: String) throws -> StoredIdentity {
        var items: CFArray?
        let status = SecPKCS12Import(data as CFData, [kSecImportExportPassphrase as String: password] as CFDictionary, &items)
        if status == errSecAuthFailed || status == errSecPkcs12VerifyFailure { throw CertificateStoreError.wrongPassword }
        guard status == errSecSuccess, let list = items as? [[String: Any]],
              let entry = list.first(where: { $0[kSecImportItemIdentity as String] != nil }),
              let identityRef = entry[kSecImportItemIdentity as String] else {
            throw status == errSecSuccess ? CertificateStoreError.noIdentity : CertificateStoreError.keychain(status)
        }
        let identity = identityRef as! SecIdentity
        var certRef: SecCertificate?
        SecIdentityCopyCertificate(identity, &certRef)
        guard let certRef else { throw CertificateStoreError.noIdentity }
        let leaf = SecCertificateCopyData(certRef) as Data
        let cert = try X509Certificate(der: leaf)
        guard cert.isRSA || cert.isEC else { throw CertificateStoreError.unsupportedKey }
        let extra = (entry[kSecImportItemCertChain as String] as? [SecCertificate] ?? []).map { SecCertificateCopyData($0) as Data }
        var chain = [leaf]
        for c in extra where !chain.contains(c) { chain.append(c) }

        let add: [String: Any] = [
            kSecValueRef as String: identity,
            kSecAttrLabel as String: label,
            kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
            kSecReturnPersistentRef as String: true,
        ]
        var result: CFTypeRef?
        var st = SecItemAdd(add as CFDictionary, &result)
        let id = Hash.sha256(leaf)
        if st == errSecDuplicateItem, let existing = all().first(where: { $0.id == id }) {
            result = existing.persistentRef as CFData
            st = errSecSuccess
        }
        guard st == errSecSuccess, let ref = result as? Data else { throw CertificateStoreError.keychain(st) }
        saveChain(chain, id: id)
        return StoredIdentity(id: id, certificate: cert, chain: chain, persistentRef: ref)
    }

    static func all() -> [StoredIdentity] {
        let q: [String: Any] = [
            kSecClass as String: kSecClassIdentity,
            kSecReturnRef as String: true,
            kSecReturnPersistentRef as String: true,
            kSecMatchLimit as String: kSecMatchLimitAll,
        ]
        var result: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &result) == errSecSuccess, let rows = result as? [[String: Any]] else { return [] }
        return rows.compactMap { row -> StoredIdentity? in
            guard let ref = row[kSecValuePersistentRef as String] as? Data, let any = row[kSecValueRef as String] else { return nil }
            let identity = any as! SecIdentity
            var certRef: SecCertificate?
            SecIdentityCopyCertificate(identity, &certRef)
            guard let certRef else { return nil }
            let leaf = SecCertificateCopyData(certRef) as Data
            guard let cert = try? X509Certificate(der: leaf) else { return nil }
            let id = Hash.sha256(leaf)
            return StoredIdentity(id: id, certificate: cert, chain: loadChain(id: id) ?? [leaf], persistentRef: ref)
        }.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }

    static func delete(_ identity: StoredIdentity) {
        SecItemDelete([kSecClass as String: kSecClassIdentity, kSecValuePersistentRef as String: identity.persistentRef] as CFDictionary)
        try? FileManager.default.removeItem(at: chainURL(id: identity.id))
    }

    static func signer(for stored: StoredIdentity) throws -> KeychainSigner {
        let q: [String: Any] = [kSecClass as String: kSecClassIdentity, kSecValuePersistentRef as String: stored.persistentRef,
                                kSecReturnRef as String: true]
        var result: CFTypeRef?
        let st = SecItemCopyMatching(q as CFDictionary, &result)
        guard st == errSecSuccess, let any = result else { throw CertificateStoreError.keychain(st) }
        var key: SecKey?
        let ks = SecIdentityCopyPrivateKey(any as! SecIdentity, &key)
        guard ks == errSecSuccess, let key else { throw CertificateStoreError.keychain(ks) }
        return KeychainSigner(key: key, isEC: stored.certificate.isEC, certificateChain: stored.chain)
    }

    // Certificate chains are public data; they are kept next to the app's files.
    private static func chainURL(id: Data) -> URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("chains")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent(id.map { String(format: "%02x", $0) }.joined() + ".plist")
    }

    private static func saveChain(_ chain: [Data], id: Data) {
        if let d = try? PropertyListSerialization.data(fromPropertyList: chain, format: .binary, options: 0) {
            try? d.write(to: chainURL(id: id), options: .atomic)
        }
    }

    private static func loadChain(id: Data) -> [Data]? {
        guard let d = try? Data(contentsOf: chainURL(id: id)) else { return nil }
        return try? PropertyListSerialization.propertyList(from: d, format: nil) as? [Data]
    }
}

/// Signs through the Security framework; the private key never leaves the keychain.
struct KeychainSigner: RawSigner {
    let key: SecKey
    let isEC: Bool
    let certificateChain: [Data]

    func sign(_ message: Data) throws -> Data {
        let alg: SecKeyAlgorithm = isEC ? .ecdsaSignatureMessageX962SHA256 : .rsaSignatureMessagePKCS1v15SHA256
        var error: Unmanaged<CFError>?
        guard let sig = SecKeyCreateSignature(key, alg, message as CFData, &error) else {
            throw (error?.takeRetainedValue() as Error?) ?? CertificateStoreError.keychain(errSecParam)
        }
        return sig as Data
    }
}
