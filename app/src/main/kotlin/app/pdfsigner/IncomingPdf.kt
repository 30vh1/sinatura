package app.pdfsigner

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.IntentCompat

/** PDFs handed to the app by other apps ("Open with" or "Share"). */
object IncomingPdf {

    /** The PDF an [Intent.ACTION_VIEW] or [Intent.ACTION_SEND] carries, or null for any other launch. */
    fun from(intent: Intent?): Uri? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND ->
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        else -> null
    }

    /**
     * Whether the app may write back to [uri]. Files picked with the system picker are writable;
     * a PDF opened or shared from another app is usually read-only, so "Overwrite" would fail.
     */
    fun canOverwrite(context: Context, uri: Uri): Boolean =
        uri.scheme == ContentResolver.SCHEME_CONTENT &&
            context.checkCallingOrSelfUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
}
