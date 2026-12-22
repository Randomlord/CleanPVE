package dev.pocketpve.core.tls

import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertPathValidator
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.PKIXParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedTrustManager
import java.net.Socket

class UnpinnedCertificateException(
    val fingerprint: String,
    val subject: String,
) : CertificateException("Certificate is not pinned ($fingerprint)")

object Fingerprints {
    fun sha256(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return digest.joinToString(":") { byte -> "%02X".format(byte) }
    }

    fun normalize(raw: String): String {
        var text = raw.trim().uppercase()
        val marker = "FINGERPRINT="
        val markerAt = text.indexOf(marker)
        if (markerAt >= 0) text = text.substring(markerAt + marker.length).trim()
        text = text.replace(" ", "")
        val hex = text.filter { it.isDigit() || it in 'A'..'F' }
        if (hex.length == 64) return hex.chunked(2).joinToString(":")
        return text
    }
}

object Pem {
    fun parse(text: String): List<X509Certificate> {
        val factory = CertificateFactory.getInstance("X.509")
        val generated = factory.generateCertificates(ByteArrayInputStream(text.toByteArray(Charsets.US_ASCII)))
        return generated.map { it as X509Certificate }
    }
}

fun chainTrustedBy(chain: Array<out X509Certificate>, cas: List<X509Certificate>): Boolean {
    if (chain.isEmpty() || cas.isEmpty()) return false
    val anchors = cas.map { TrustAnchor(it, null) }.toSet()
    val factory = CertificateFactory.getInstance("X.509")
    val candidates = buildList {
        add(chain.toList())
        if (chain.size > 1) add(chain.dropLast(1))
    }
    for (certs in candidates) {
        if (certs.isEmpty()) continue
        try {
            val path = factory.generateCertPath(certs)
            val params = PKIXParameters(anchors)
            params.isRevocationEnabled = false
            CertPathValidator.getInstance("PKIX").validate(path, params)
            return true
        } catch (_: Exception) {
            // Try the next chain shape. A leaf-only path is enough when the CA is the trust anchor.
        }
    }
    return false
}

class PinningTrustManager(
    pins: Set<String>,
    private val customCas: List<X509Certificate>,
) : X509ExtendedTrustManager() {
    private val pins: Set<String> = pins.map { Fingerprints.normalize(it) }.filter { it.length == 95 }.toSet()

    @Volatile var observedFingerprint: String? = null
        private set

    @Volatile var observedSubject: String? = null
        private set

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        if (chain.isEmpty()) throw CertificateException("empty certificate chain")
        val leaf = chain[0]
        val fingerprint = Fingerprints.sha256(leaf)
        val subject = leaf.subjectX500Principal.name
        observedFingerprint = fingerprint
        observedSubject = subject
        if (fingerprint in pins) return
        if (chainTrustedBy(chain, customCas)) return
        throw UnpinnedCertificateException(fingerprint, subject)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) {
        checkServerTrusted(chain, authType)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) {
        checkServerTrusted(chain, authType)
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) = Unit

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) = Unit

    override fun getAcceptedIssuers(): Array<X509Certificate> = customCas.toTypedArray()
}

fun findUnpinned(error: Throwable): UnpinnedCertificateException? {
    var current: Throwable? = error
    while (current != null) {
        if (current is UnpinnedCertificateException) return current
        current = current.cause
    }
    return null
}

fun subjectLabel(distinguishedName: String): String {
    val commonName = distinguishedName.split(",")
        .map { it.trim() }
        .firstOrNull { it.startsWith("CN=") }
        ?.removePrefix("CN=")
    return commonName?.ifBlank { distinguishedName } ?: distinguishedName
}

/**
 * Trusts a server only when its leaf SHA-256 is pinned or the chain validates against an
 * imported CA. Hostname checks are skipped after that, because a default Proxmox certificate
 * is issued to the node name and phones usually connect by IP.
 */
fun pinnedClient(fingerprint: String?, caPem: String?): OkHttpClient {
    val cas = caPem?.takeIf { it.isNotBlank() }?.let { Pem.parse(it) }.orEmpty()
    val pins = fingerprint?.takeIf { it.isNotBlank() }?.let { setOf(it) }.orEmpty()
    val trust = PinningTrustManager(pins, cas)
    val context = SSLContext.getInstance("TLS")
    context.init(null, arrayOf<TrustManager>(trust), SecureRandom())
    return OkHttpClient.Builder()
        .sslSocketFactory(context.socketFactory, trust)
        .hostnameVerifier { _, _ -> true }
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .writeTimeout(40, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
}
