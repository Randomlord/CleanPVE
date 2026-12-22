package dev.pocketpve.core.monitor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

object UptimeChecker {
    private val strict = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val loose: OkHttpClient by lazy {
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<TrustManager>(trust), SecureRandom())
        strict.newBuilder()
            .sslSocketFactory(context.socketFactory, trust)
            .hostnameVerifier { _, _ -> true }
            .build()
    }

    suspend fun check(monitor: ServiceMonitor, now: Long = System.currentTimeMillis()): CheckSample = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        try {
            if (monitor.kind == "tcp") checkTcp(monitor, started, now) else checkHttp(monitor, started, now)
        } catch (error: Exception) {
            CheckSample(now, false, elapsed(started), error.message ?: "Check failed")
        }
    }

    private fun checkHttp(monitor: ServiceMonitor, started: Long, now: Long): CheckSample {
        val client = if (monitor.insecureTls) loose else strict
        val request = Request.Builder().url(monitor.target).get().header("User-Agent", "PocketPVE-Monitor/1.1").build()
        client.newCall(request).execute().use { response ->
            val ok = if (monitor.expectedStatus > 0) {
                response.code == monitor.expectedStatus
            } else {
                response.code in 200..399
            }
            return CheckSample(now, ok, elapsed(started), "HTTP ${response.code}")
        }
    }

    private fun checkTcp(monitor: ServiceMonitor, started: Long, now: Long): CheckSample {
        val target = monitor.target.removePrefix("tcp://")
        val host = target.substringBeforeLast(':')
        val port = target.substringAfterLast(':').toInt()
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), 4_000)
        }
        return CheckSample(now, true, elapsed(started), "TCP $host:$port open")
    }

    private fun elapsed(started: Long): Long = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L)
}

object DockerProbe {
    suspend fun fetch(url: String, token: String): List<DockerContainer> = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext emptyList()
        val builder = Request.Builder().url(url).get().header("Accept", "application/json")
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
            .newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) error("Docker endpoint returned HTTP ${response.code}")
                parseDocker(response.body?.string().orEmpty())
            }
    }
}

object Webhooks {
    fun request(kind: String, url: String, alert: AlertRecord, recovered: Boolean): okhttp3.Request? {
        if (url.isBlank() || kind == "none" || kind.isBlank()) return null
        val title = if (recovered) "Recovered: ${alert.title}" else alert.title
        val body = alert.detail
        return when (kind) {
            "ntfy" -> okhttp3.Request.Builder()
                .url(url)
                .header("Title", title)
                .header("Priority", if (alert.severity == "critical" && !recovered) "high" else "default")
                .post("$title\n$body".toRequestBody(null))
                .build()
            "discord" -> jsonPost(url, """{"content":${jsonString("$title\n$body")}}""")
            else -> jsonPost(
                url,
                """{"title":${jsonString(title)},"body":${jsonString(body)},"severity":${jsonString(alert.severity)},"alertId":${jsonString(alert.id)},"recovered":$recovered}""",
            )
        }
    }

    private fun jsonPost(url: String, json: String): okhttp3.Request =
        okhttp3.Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .post(json.toRequestBody("application/json".toMediaType()))
            .build()

    fun jsonString(value: String): String = buildString {
        append('"')
        value.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(ch)
            }
        }
        append('"')
    }
}
