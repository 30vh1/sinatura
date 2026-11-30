package app.pdfsigner

import app.pdfsigner.core.verify.TrustAnchor
import app.pdfsigner.core.verify.TrustSource
import java.security.KeyStore
import java.security.cert.X509Certificate

/**
 * The certificates this device trusts: Android's system CA store plus CA certificates the user
 * installed (Settings > Security > Install a certificate > CA certificate). Disabled system CAs are
 * left out by Android itself.
 */
object DeviceTrust {
    @Volatile private var cached: List<TrustAnchor>? = null

    fun anchors(): List<TrustAnchor> = cached ?: load().also { cached = it }

    private fun load(): List<TrustAnchor> = runCatching {
        val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        store.aliases().toList().mapNotNull { alias ->
            val cert = store.getCertificate(alias) as? X509Certificate ?: return@mapNotNull null
            TrustAnchor(cert, if (alias.startsWith("user:")) TrustSource.USER else TrustSource.SYSTEM)
        }
    }.getOrDefault(emptyList())
}
