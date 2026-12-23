package app.pdfsigner.desktop

import app.pdfsigner.core.verify.TrustAnchor
import app.pdfsigner.core.verify.TrustSource
import app.pdfsigner.platform.Os
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/**
 * The certificate authorities this computer trusts: the system's own store, plus the Mozilla list
 * that ships with Java (the system stores on Windows only fill up as sites are visited).
 */
object DesktopTrust {
    private val cached: List<TrustAnchor> by lazy(::load)

    fun anchors(): List<TrustAnchor> = cached

    private fun load(): List<TrustAnchor> {
        val user = if (Os.current == Os.MAC) keyStore("KeychainStore") else emptyList()
        val system = bundled() + when (Os.current) {
            Os.MAC -> keyStore("KeychainStore-ROOT")
            Os.WINDOWS -> keyStore("Windows-ROOT")
            Os.LINUX -> linuxBundle()
        }
        val seen = HashSet<X509Certificate>()
        return system.filter(seen::add).map { TrustAnchor(it, TrustSource.SYSTEM) } +
            user.filter(seen::add).map { TrustAnchor(it, TrustSource.USER) }
    }

    /** Only entries marked as trusted, so the user's own signing certificates don't count. */
    private fun keyStore(type: String): List<X509Certificate> = runCatching {
        trusted(KeyStore.getInstance(type).apply { load(null, null) })
    }.getOrDefault(emptyList())

    private fun bundled(): List<X509Certificate> = runCatching {
        val file = File(System.getProperty("java.home"), "lib/security/cacerts")
        trusted(KeyStore.getInstance(file, null as CharArray?))
    }.getOrDefault(emptyList())

    private fun trusted(store: KeyStore) =
        store.aliases().toList().filter(store::isCertificateEntry).mapNotNull { store.getCertificate(it) as? X509Certificate }

    private fun linuxBundle(): List<X509Certificate> {
        val file = listOf(
            "/etc/ssl/certs/ca-certificates.crt", // Debian, Ubuntu, Arch
            "/etc/pki/ca-trust/extracted/pem/tls-ca-bundle.pem", // Fedora, RHEL
            "/etc/ssl/ca-bundle.pem", // openSUSE
        ).map(::File).firstOrNull { it.isFile } ?: return emptyList()
        return runCatching {
            file.inputStream().buffered().use { CertificateFactory.getInstance("X.509").generateCertificates(it) }.filterIsInstance<X509Certificate>()
        }.getOrDefault(emptyList())
    }
}
