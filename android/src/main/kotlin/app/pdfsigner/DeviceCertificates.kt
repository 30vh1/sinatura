package app.pdfsigner

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.security.KeyChain
import app.pdfsigner.core.SigningIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Access to certificates installed on the device (Settings > Security > Encryption & credentials >
 * Install a certificate, or pushed by a work profile / MDM). Android shows its own picker, and the
 * user grants this app access per certificate. The private key never leaves the system keystore.
 */
object DeviceCertificates {

    /** Shows the system certificate picker. Returns the chosen alias, or null if the user cancelled. */
    suspend fun choose(activity: Activity, previousAlias: String?): String? =
        suspendCancellableCoroutine { cont ->
            KeyChain.choosePrivateKeyAlias(
                activity,
                { alias -> if (cont.isActive) cont.resume(alias) },
                arrayOf("RSA", "EC"),
                null, null, -1,
                previousAlias,
            )
        }

    /** System installer for a PKCS#12 file (.p12/.pfx) holding a private key and its certificates. */
    fun installIntent(pkcs12: ByteArray, name: String): Intent =
        KeyChain.createInstallIntent().apply {
            putExtra(KeyChain.EXTRA_PKCS12, pkcs12)
            putExtra(KeyChain.EXTRA_NAME, name)
        }

    /** Loads key and chain for an alias. Must not run on the main thread. */
    suspend fun load(context: Context, alias: String): SigningIdentity = withContext(Dispatchers.IO) {
        val key = KeyChain.getPrivateKey(context, alias)
            ?: error("No access to the private key for \"$alias\"")
        val chain = KeyChain.getCertificateChain(context, alias)
            ?: error("No certificate chain for \"$alias\"")
        SigningIdentity(key, chain.toList())
    }
}
