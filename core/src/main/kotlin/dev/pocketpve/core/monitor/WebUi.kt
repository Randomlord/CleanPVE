package dev.pocketpve.core.monitor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class WebUiApp(
    val name: String,
    val port: Int,
    val path: String = "/",
    val https: Boolean = false,
)

data class DiscoveredWebUi(
    val name: String,
    val url: String,
    val port: Int,
    val up: Boolean,
    val custom: Boolean = false,
)

val WEB_UI_CATALOG = listOf(
    WebUiApp("Emby", 8096),
    WebUiApp("Sonarr", 8989),
    WebUiApp("Radarr", 7878),
    WebUiApp("Prowlarr", 9696),
    WebUiApp("Seerr", 5055),
    WebUiApp("Deluge", 8112),
    WebUiApp("multipackarr", 8787),
    WebUiApp("Home Assistant", 8123),
    WebUiApp("AMP", 8080),
    WebUiApp("Vault Finance", 3000),
    WebUiApp("Pi-hole", 80, "/admin"),
    WebUiApp("Portainer", 9000),
    WebUiApp("Portainer", 9443, "/", https = true),
    WebUiApp("Plex", 32400, "/web"),
    WebUiApp("Jellyfin", 8096),
    WebUiApp("qBittorrent", 8080),
    WebUiApp("TubeHaus", 8080),
)

object WebUiProbe {
    private val cache = ConcurrentHashMap<String, Pair<Long, List<DiscoveredWebUi>>>()
    private const val TTL_MS = 45_000L

    private val http = OkHttpClient.Builder()
        .connectTimeout(700, TimeUnit.MILLISECONDS)
        .readTimeout(900, TimeUnit.MILLISECONDS)
        .callTimeout(1200, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .build()

    suspend fun discover(ip: String, extra: List<DiscoveredWebUi> = emptyList()): List<DiscoveredWebUi> {
        val cached = cache[ip]
        val now = System.currentTimeMillis()
        val probed = if (cached != null && now - cached.first < TTL_MS) {
            cached.second
        } else {
            val found = probeCatalog(ip)
            cache[ip] = now to found
            found
        }
        val extras = extra.filter { it.url.isNotBlank() }
        return (probed + extras).distinctBy { it.url }
    }

    fun remember(ip: String, items: List<DiscoveredWebUi>) {
        cache[ip] = System.currentTimeMillis() to items
    }

    fun cached(ip: String): List<DiscoveredWebUi>? = cache[ip]?.second

    private suspend fun probeCatalog(ip: String): List<DiscoveredWebUi> = coroutineScope {
        WEB_UI_CATALOG.map { app ->
            async(Dispatchers.IO) { probeOne(ip, app) }
        }.awaitAll().filterNotNull().distinctBy { it.port }
    }

    private fun probeOne(ip: String, app: WebUiApp): DiscoveredWebUi? {
        if (!tcpOpen(ip, app.port)) return null
        val scheme = if (app.https) "https" else "http"
        val url = "$scheme://$ip:${app.port}${app.path}"
        val up = httpAlive(url) || (!app.https && httpAlive("https://$ip:${app.port}${app.path}")) || true
        return DiscoveredWebUi(app.name, url, app.port, up)
    }

    private fun tcpOpen(ip: String, port: Int): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(ip, port), 350)
        }
        true
    } catch (_: Exception) {
        false
    }

    private fun httpAlive(url: String): Boolean = try {
        val request = Request.Builder().url(url).get().header("User-Agent", "CleanPVE-WebUI/0.2").build()
        http.newCall(request).execute().use { it.code in 200..499 }
    } catch (_: Exception) {
        false
    }

    suspend fun checkUrl(url: String): Boolean = withContext(Dispatchers.IO) { httpAlive(url) }
}

fun mergeWebUis(
    discovered: List<DiscoveredWebUi>,
    custom: List<DiscoveredWebUi>,
    hidden: Set<String>,
): List<DiscoveredWebUi> =
    (discovered + custom)
        .filter { it.url !in hidden }
        .distinctBy { it.url }
