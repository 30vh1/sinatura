package app.pdfsigner.desktop

import app.pdfsigner.core.SigningIdentity
import app.pdfsigner.platform.Os
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Security
import java.security.UnrecoverableKeyException
import java.security.cert.X509Certificate
import java.util.Date

enum class CertificateSource { MAC_KEYCHAIN, WINDOWS, BROWSER, FILE }

/** A certificate the user can sign with. The private key is only fetched when they pick it. */
class CertificateEntry(
    val source: CertificateSource,
    val certificate: X509Certificate,
    /** Name of the file or browser profile it comes from, when that helps to tell entries apart. */
    val origin: String? = null,
    private val open: () -> SigningIdentity,
) {
    val expired: Boolean get() = certificate.notAfter.before(Date())

    /** May make the system ask the user for permission or a PIN. Not for the UI thread. */
    fun load(): SigningIdentity = open()
}

class WrongPasswordException : Exception()

/**
 * Certificates installed on the computer:
 *  - macOS: the login keychain;
 *  - Windows: the personal certificate store, which also shows smart cards such as the DNIe;
 *  - Linux: there is no system store, so the ones installed in Chrome/Chromium and Firefox.
 * Certificate files (.p12/.pfx) work everywhere.
 */
object Certificates {

    fun installed(): List<CertificateEntry> = when (Os.current) {
        Os.MAC -> system("KeychainStore", CertificateSource.MAC_KEYCHAIN)
        Os.WINDOWS -> system("Windows-MY", CertificateSource.WINDOWS)
        Os.LINUX -> NssStores.entries()
    }.sortedWith(compareBy({ it.expired }, { it.certificate.subjectX500Principal.name }))

    private fun system(type: String, source: CertificateSource): List<CertificateEntry> {
        val store = KeyStore.getInstance(type).apply { load(null, null) }
        // The keychain only hands a key over when some password is given; it is not checked, and
        // macOS asks the user itself.
        return entries(store, "sinatura".toCharArray(), source)
    }

    /** Opens a .p12/.pfx file. Throws [WrongPasswordException] when the password doesn't fit. */
    fun fromFile(file: File, password: CharArray): List<CertificateEntry> {
        val store = KeyStore.getInstance("PKCS12")
        try {
            file.inputStream().use { store.load(it, password) }
        } catch (e: IOException) {
            if (e.cause is UnrecoverableKeyException) throw WrongPasswordException() else throw e
        }
        return entries(store, password, CertificateSource.FILE, file.name).sortedBy { it.expired }
    }

    internal fun entries(store: KeyStore, password: CharArray?, source: CertificateSource, origin: String? = null): List<CertificateEntry> =
        store.aliases().toList().filter { runCatching { store.isKeyEntry(it) }.getOrDefault(false) }.mapNotNull { alias ->
            val cert = store.getCertificate(alias) as? X509Certificate ?: return@mapNotNull null
            CertificateEntry(source, cert, origin) {
                val key = store.getKey(alias, password) as? PrivateKey ?: throw IOException("The private key is not available")
                val chain = store.getCertificateChain(alias)?.filterIsInstance<X509Certificate>().orEmpty()
                SigningIdentity(key, chain.ifEmpty { listOf(cert) })
            }
        }
}

/**
 * Certificate databases of Chrome/Chromium (~/.pki/nssdb) and Firefox profiles, read through the
 * NSS library installed on the system and Java's PKCS#11 support. Opened read-only.
 */
internal object NssStores {

    private val home get() = File(System.getProperty("user.home"))

    /** Stays loaded: NSS can open a database only once per process. */
    private val opened = HashMap<File, KeyStore>()

    @Synchronized
    fun entries(): List<CertificateEntry> {
        val library = libraryDir() ?: return emptyList()
        val seen = HashSet<X509Certificate>()
        return databases().flatMap { (dir, origin) ->
            runCatching {
                val store = opened.getOrPut(dir) { open(dir, library) }
                Certificates.entries(store, null, CertificateSource.BROWSER, origin)
            }.getOrDefault(emptyList())
        }.filter { seen.add(it.certificate) }
    }

    private fun databases(): List<Pair<File, String>> {
        val firefox = listOf(".mozilla/firefox", "snap/firefox/common/.mozilla/firefox", ".var/app/org.mozilla.firefox/.mozilla/firefox", ".config/mozilla/firefox")
            .flatMap { home.resolve(it).listFiles().orEmpty().toList() }.map { it to "Firefox" }
        val chrome = listOf(".pki/nssdb", "snap/chromium/current/.pki/nssdb", ".local/share/pki/nssdb").map { home.resolve(it) to "Chrome" }
        return (chrome + firefox).filter { (dir, _) -> dir.resolve("cert9.db").isFile && dir.resolve("key4.db").isFile }
    }

    private fun libraryDir(): File? {
        val arch = if (System.getProperty("os.arch") == "aarch64") "aarch64-linux-gnu" else "x86_64-linux-gnu"
        return listOf("/usr/lib/$arch/nss", "/usr/lib/$arch", "/usr/lib64/nss", "/usr/lib64", "/usr/lib", "/lib/$arch")
            .map(::File).firstOrNull { it.resolve(SOFTOKEN).exists() }
    }

    private fun open(dir: File, libraryDir: File): KeyStore {
        // One loaded copy of NSS serves one database, so every further one gets its own copy.
        val library = if (opened.isEmpty()) libraryDir.resolve(SOFTOKEN) else copyOf(libraryDir).resolve(SOFTOKEN)
        val path = dir.path.replace("'", "\\'")
        val config = """
            --name = Sinatura${opened.size}
            library = "${library.path}"
            slot = 2
            attributes = compatibility
            allowSingleThreadedModules = true
            showInfo = false
            nssArgs = "configdir='sql:$path' certPrefix='' keyPrefix='' secmod='' flags=readOnly"
        """.trimIndent()
        val provider = Security.getProvider("SunPKCS11").configure(config)
        // Signing looks the key's provider up by itself, so it has to be registered.
        Security.addProvider(provider)
        return KeyStore.getInstance("PKCS11", provider).apply { load(null, null) }
    }

    private fun copyOf(libraryDir: File): File {
        val copy = kotlin.io.path.createTempDirectory("sinatura-nss").toFile()
        libraryDir.listFiles { f -> f.name.startsWith("libsoftokn3") || f.name.startsWith("libfreebl") }.orEmpty().forEach { it.copyTo(copy.resolve(it.name)) }
        copy.deleteRecursivelyOnExit()
        return copy
    }

    private fun File.deleteRecursivelyOnExit() { deleteOnExit(); listFiles().orEmpty().forEach { it.deleteOnExit() } }

    private const val SOFTOKEN = "libsoftokn3.so"
}
