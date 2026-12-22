package dev.pocketpve.core.api

import dev.pocketpve.core.model.ClusterSnapshot
import dev.pocketpve.core.model.Guest
import dev.pocketpve.core.model.GuestConfig
import dev.pocketpve.core.model.NodeStatus
import dev.pocketpve.core.model.ProxyTicket
import dev.pocketpve.core.model.PveVersion
import dev.pocketpve.core.model.RrdPoint
import dev.pocketpve.core.model.SnapshotInfo
import dev.pocketpve.core.model.StorageInfo
import dev.pocketpve.core.model.TaskInfo
import dev.pocketpve.core.model.TaskState
import dev.pocketpve.core.model.parseConfigIps
import dev.pocketpve.core.model.parseLxcInterfaceIps
import dev.pocketpve.core.model.parseQemuAgentIps
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ProxmoxException(val code: Int, message: String) : IOException(message)

sealed interface ProxmoxAuth {
    data object None : ProxmoxAuth

    data class Token(val id: String, val secret: String) : ProxmoxAuth

    data class Ticket(val ticket: String, val csrf: String, val username: String) : ProxmoxAuth
}

class AuthInterceptor(
    private val auth: AtomicReference<ProxmoxAuth>,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val builder = request.newBuilder()
        when (val current = auth.get()) {
            is ProxmoxAuth.Token -> builder.header("Authorization", "PVEAPIToken=${current.id}=${current.secret}")
            is ProxmoxAuth.Ticket -> {
                builder.header("Cookie", "PVEAuthCookie=${current.ticket}")
                if (request.method != "GET" && request.method != "HEAD") {
                    builder.header("CSRFPreventionToken", current.csrf)
                }
            }
            ProxmoxAuth.None -> Unit
        }
        return chain.proceed(builder.build())
    }
}

class ProxmoxClient(
    raw: OkHttpClient,
    val base: HttpUrl,
    val auth: AtomicReference<ProxmoxAuth>,
) {
    val http: OkHttpClient = raw.newBuilder().addInterceptor(AuthInterceptor(auth)).build()
    val ssl: OkHttpClient = raw

    suspend fun version(): PveVersion {
        val obj = call("GET", "version").asObject()
        return PveVersion(
            version = obj.opt("version")?.content ?: "",
            release = obj.opt("release")?.content ?: "",
            repoId = obj.opt("repoid")?.content ?: "",
        )
    }

    suspend fun clusterSnapshot(): ClusterSnapshot {
        val resources = call("GET", "cluster/resources").asArray()
        val status = try {
            call("GET", "cluster/status").asArray()
        } catch (error: ProxmoxException) {
            if (error.code == 401 || error.code == 403) throw error
            JsonArray(emptyList())
        }
        return parseCluster(resources, status)
    }

    suspend fun nodeStatus(node: String): NodeStatus = parseNodeStatus(call("GET", "nodes/$node/status").asObject())

    suspend fun nodeStorage(node: String): List<StorageInfo> =
        parseNodeStorage(node, call("GET", "nodes/$node/storage").asArray())

    suspend fun nodeRrd(node: String, timeframe: String): List<RrdPoint> =
        parseRrd(call("GET", "nodes/$node/rrddata", query = rrdQuery(timeframe)).asArray())

    suspend fun guestStatus(node: String, kind: String, vmid: Int): Guest =
        parseGuestStatus(kind, node, vmid, call("GET", "nodes/$node/$kind/$vmid/status/current").asObject())

    suspend fun guestConfig(node: String, kind: String, vmid: Int): GuestConfig =
        parseGuestConfig(kind, call("GET", "nodes/$node/$kind/$vmid/config").asObject())

    suspend fun guestIps(node: String, kind: String, vmid: Int): List<String> {
        val found = linkedSetOf<String>()
        if (kind == "lxc") {
            runCatching { parseLxcInterfaceIps(lxcInterfaces(node, vmid)) }.getOrDefault(emptyList()).let { found += it }
        } else if (kind == "qemu") {
            runCatching { parseQemuAgentIps(qemuAgentNetwork(node, vmid)) }.getOrDefault(emptyList()).let { found += it }
        }
        if (found.isEmpty()) {
            runCatching { parseConfigIps(guestConfig(node, kind, vmid).nics) }.getOrDefault(emptyList()).let { found += it }
        }
        return found.toList()
    }

    suspend fun guestRrd(node: String, kind: String, vmid: Int, timeframe: String): List<RrdPoint> =
        parseRrd(call("GET", "nodes/$node/$kind/$vmid/rrddata", query = rrdQuery(timeframe)).asArray())

    suspend fun snapshots(node: String, kind: String, vmid: Int): List<SnapshotInfo> =
        parseSnapshots(call("GET", "nodes/$node/$kind/$vmid/snapshot").asArray())

    suspend fun clusterTasks(limit: Int = 50): List<TaskInfo> =
        parseClusterTasks(call("GET", "cluster/tasks").asArray()).let { tasks ->
            if (limit <= 0) tasks else tasks.take(limit)
        }

    suspend fun nodeTasks(node: String, limit: Int = 40): List<TaskInfo> =
        parseClusterTasks(
            call(
                "GET",
                "nodes/$node/tasks",
                query = mapOf("limit" to limit.toString(), "source" to "all"),
            ).asArray(),
        )

    suspend fun taskStatus(node: String, upid: String): TaskState =
        parseTaskStatus(call("GET", "nodes/$node/tasks/$upid/status").asObject())

    suspend fun taskLog(node: String, upid: String, limit: Int = 200): String =
        parseTaskLog(
            call(
                "GET",
                "nodes/$node/tasks/$upid/log",
                query = mapOf("limit" to limit.toString(), "start" to "0"),
            ).asArray(),
        )

    suspend fun guestAction(
        node: String,
        kind: String,
        vmid: Int,
        action: String,
        form: Map<String, String> = emptyMap(),
    ): String = call("POST", "nodes/$node/$kind/$vmid/status/$action", form = form).asText()

    suspend fun backupGuest(
        node: String,
        vmid: Int,
        storage: String,
        mode: String = "snapshot",
        compress: String = "zstd",
    ): String = call(
        "POST",
        "nodes/$node/vzdump",
        form = mapOf(
            "vmid" to vmid.toString(),
            "storage" to storage,
            "mode" to mode,
            "compress" to compress,
        ),
    ).asText()

    suspend fun lxcInterfaces(node: String, vmid: Int): kotlinx.serialization.json.JsonArray =
        call("GET", "nodes/$node/lxc/$vmid/interfaces").asArray()

    suspend fun qemuAgentNetwork(node: String, vmid: Int): JsonElement =
        call("GET", "nodes/$node/qemu/$vmid/agent/network-get-interfaces")

    suspend fun createSnapshot(
        node: String,
        kind: String,
        vmid: Int,
        name: String,
        description: String,
        vmstate: Boolean,
    ): String {
        val form = buildMap {
            put("snapname", name)
            if (description.isNotBlank()) put("description", description)
            if (vmstate) put("vmstate", "1")
        }
        return call("POST", "nodes/$node/$kind/$vmid/snapshot", form = form).asText()
    }

    suspend fun deleteSnapshot(node: String, kind: String, vmid: Int, name: String): String =
        call("DELETE", "nodes/$node/$kind/$vmid/snapshot/$name").asText()

    suspend fun rollbackSnapshot(node: String, kind: String, vmid: Int, name: String): String =
        call("POST", "nodes/$node/$kind/$vmid/snapshot/$name/rollback").asText()

    suspend fun nodePower(node: String, command: String): String =
        call("POST", "nodes/$node/status", form = mapOf("command" to command)).asText()

    suspend fun vncProxy(node: String, vmid: Int): ProxyTicket =
        parseProxy(call("POST", "nodes/$node/qemu/$vmid/vncproxy", form = mapOf("websocket" to "1")).asObject())

    suspend fun termProxy(node: String, kind: String, vmid: Int): ProxyTicket {
        val path = if (kind == "node") "nodes/$node/termproxy" else "nodes/$node/$kind/$vmid/termproxy"
        return parseProxy(call("POST", path).asObject())
    }

    suspend fun login(
        username: String,
        password: String,
        otp: String? = null,
        challenge: String? = null,
    ): LoginResult {
        val form = FormBody.Builder()
            .add("username", username)
            .add("password", password)
        if (!challenge.isNullOrBlank()) {
            form.add("tfa-challenge", challenge)
        } else if (!otp.isNullOrBlank()) {
            form.add("otp", otp)
        }
        val request = Request.Builder()
            .url(endpoint("access/ticket"))
            .post(form.build())
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .build()
        execute(http, request).use { response ->
            val text = response.body?.string().orEmpty()
            if (response.code == 401) return LoginResult.Failed(apiMessage(text, "authentication failure"))
            if (!response.isSuccessful) throw ProxmoxException(response.code, apiMessage(text, response.message))
            return parseLogin(text)
        }
    }

    suspend fun disks(node: String): kotlinx.serialization.json.JsonArray =
        call("GET", "nodes/$node/disks/list").asArray()

    suspend fun smart(node: String, disk: String): kotlinx.serialization.json.JsonObject =
        call("GET", "nodes/$node/disks/smart", query = mapOf("disk" to disk)).asObject()

    suspend fun zfsPools(node: String): kotlinx.serialization.json.JsonArray =
        call("GET", "nodes/$node/disks/zfs").asArray()

    suspend fun backupJobs(): kotlinx.serialization.json.JsonArray =
        call("GET", "cluster/backup").asArray()

    suspend fun storageContent(node: String, storage: String, content: String): kotlinx.serialization.json.JsonArray =
        call("GET", "nodes/$node/storage/$storage/content", query = mapOf("content" to content)).asArray()

    fun consoleRequest(node: String, kind: String, vmid: Int, proxy: ProxyTicket, authOverride: ProxmoxAuth? = null): Request {
        val path = if (kind == "node") "nodes/$node/vncwebsocket" else "nodes/$node/$kind/$vmid/vncwebsocket"
        val url = endpoint(path, mapOf("port" to proxy.port, "vncticket" to proxy.ticket))
        val ws = url.toString().replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        val builder = Request.Builder().url(ws)
        when (val current = authOverride ?: auth.get()) {
            is ProxmoxAuth.Token -> builder.header("Authorization", "PVEAPIToken=${current.id}=${current.secret}")
            is ProxmoxAuth.Ticket -> builder.header("Cookie", "PVEAuthCookie=${current.ticket}")
            ProxmoxAuth.None -> Unit
        }
        return builder.build()
    }

    private suspend fun call(
        method: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        form: Map<String, String>? = null,
    ): JsonElement {
        val builder = Request.Builder()
            .url(endpoint(path, query))
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            "POST", "PUT" -> {
                val body = FormBody.Builder().apply {
                    form.orEmpty().forEach { (key, value) -> add(key, value) }
                }.build()
                builder.method(method, body)
            }
            else -> error("Unsupported method $method")
        }
        execute(http, builder.build()).use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw ProxmoxException(response.code, apiMessage(text, response.message))
            }
            if (text.isBlank()) return JsonNull
            val root = ApiJson.parseToJsonElement(text) as? JsonObject
                ?: throw ProxmoxException(response.code, "Unexpected response")
            return root["data"] ?: JsonNull
        }
    }

    private fun endpoint(path: String, query: Map<String, String> = emptyMap()): HttpUrl {
        val builder = base.newBuilder()
        path.split('/').filter { it.isNotEmpty() }.forEach { builder.addPathSegment(it) }
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build()
    }

    private fun rrdQuery(timeframe: String) = mapOf("timeframe" to timeframe, "cf" to "AVERAGE")

    private fun JsonElement.asObject(): JsonObject = this as? JsonObject
        ?: throw ProxmoxException(200, "Unexpected response")

    private fun JsonElement.asArray(): JsonArray = when (this) {
        is JsonArray -> this
        is JsonNull -> JsonArray(emptyList())
        else -> throw ProxmoxException(200, "Unexpected response")
    }

    private fun JsonElement.asText(): String = when (this) {
        is JsonPrimitive -> content
        is JsonNull -> ""
        else -> toString().trim('"')
    }

    companion object {
        const val USER_AGENT = "CleanPVE/1.0"

        internal suspend fun execute(client: OkHttpClient, request: Request): Response =
            suspendCancellableCoroutine { continuation ->
                val call = client.newCall(request)
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        continuation.resume(response)
                    }
                })
                continuation.invokeOnCancellation { call.cancel() }
            }
    }
}
