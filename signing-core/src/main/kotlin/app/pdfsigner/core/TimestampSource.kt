package app.pdfsigner.core

import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.tsp.TSPException
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampResponse
import org.bouncycastle.tsp.TimeStampToken
import java.io.IOException
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom

/** Produces an RFC 3161 timestamp token over a SHA-256 message imprint. */
fun interface TimestampSource {
    fun timestamp(sha256Imprint: ByteArray): TimeStampToken
}

/** Talks to an RFC 3161 Time Stamping Authority over HTTP(S). Only the hash is sent, never the document. */
class HttpTimestampSource(
    private val url: String,
    private val timeoutMillis: Int = 15_000,
) : TimestampSource {
    override fun timestamp(sha256Imprint: ByteArray): TimeStampToken {
        val nonce = BigInteger(64, SecureRandom())
        val request = TimeStampRequestGenerator().apply { setCertReq(true) }
            .generate(NISTObjectIdentifiers.id_sha256, sha256Imprint, nonce)
        val body = request.encoded

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = timeoutMillis
            readTimeout = timeoutMillis
            setRequestProperty("Content-Type", "application/timestamp-query")
            setRequestProperty("Content-Length", body.size.toString())
        }
        try {
            conn.outputStream.use { it.write(body) }
            if (conn.responseCode != 200) throw IOException("TSA returned HTTP ${conn.responseCode}")
            val response = TimeStampResponse(conn.inputStream.use { it.readBytes() })
            try {
                response.validate(request)
            } catch (e: TSPException) {
                throw IOException("Invalid TSA response: ${e.message}", e)
            }
            return response.timeStampToken ?: throw IOException("TSA refused: ${response.statusString}")
        } finally {
            conn.disconnect()
        }
    }
}
