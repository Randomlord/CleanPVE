package dev.pocketpve.core.api

import dev.pocketpve.core.model.ClusterInfo
import dev.pocketpve.core.model.ClusterSnapshot
import dev.pocketpve.core.model.DeviceLine
import dev.pocketpve.core.model.Guest
import dev.pocketpve.core.model.GuestConfig
import dev.pocketpve.core.model.GuestKind
import dev.pocketpve.core.model.NodeInfo
import dev.pocketpve.core.model.NodeStatus
import dev.pocketpve.core.model.ProxyTicket
import dev.pocketpve.core.model.RrdPoint
import dev.pocketpve.core.model.SnapshotInfo
import dev.pocketpve.core.model.StorageInfo
import dev.pocketpve.core.model.TaskInfo
import dev.pocketpve.core.model.TaskState
import dev.pocketpve.core.model.parseTags
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal val ApiJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

data class ClusterMeta(
    val name: String?,
    val quorate: Boolean?,
    val expectedNodes: Int?,
    val online: Map<String, Boolean>,
    val ips: Map<String, String>,
    val local: Set<String>,
)

sealed interface LoginResult {
    data class Success(
        val username: String,
        val ticket: String,
        val csrf: String,
        val clusterName: String?,
    ) : LoginResult

    data class NeedTfa(val username: String, val challenge: String) : LoginResult

    data class Failed(val message: String) : LoginResult
}

fun apiMessage(body: String, fallback: String): String {
    val trimmed = body.trim()
    if (trimmed.isEmpty()) return fallback.ifBlank { "Request failed" }
    return try {
        val root = ApiJson.parseToJsonElement(trimmed) as? JsonObject
            ?: return fallback.ifBlank { trimmed.take(240) }
        val message = root.opt("message")?.content?.trim()?.trim('\n')
        val errors = root["errors"] as? JsonObject
        val detail = errors?.entries?.joinToString("; ") { (key, value) ->
            val text = (value as? JsonPrimitive)?.contentOrNull ?: value.toString()
            "$key: $text"
        }
        listOfNotNull(message?.takeIf { it.isNotBlank() }, detail?.takeIf { it.isNotBlank() })
            .joinToString(" ")
            .ifBlank { fallback.ifBlank { "Request failed" } }
    } catch (_: Exception) {
        fallback.ifBlank { trimmed.take(240) }
    }
}

fun parseLogin(body: String): LoginResult {
    val root = try {
        ApiJson.parseToJsonElement(body) as? JsonObject
    } catch (_: Exception) {
        null
    } ?: return LoginResult.Failed("Unexpected login response")
    val message = root.opt("message")?.content?.trim()
    val data = root["data"] as? JsonObject
        ?: return LoginResult.Failed(message?.takeIf { it.isNotBlank() } ?: "Authentication failed")
    val needTfa = data["NeedTFA"]?.let { element ->
        (element as? JsonPrimitive)?.boolFlex() == true
    } ?: false
    val ticket = data.opt("ticket")?.content
    val csrf = data.opt("CSRFPreventionToken")?.content
    val user = data.opt("username")?.content ?: ""
    val cluster = data.opt("clustername")?.content
    if (needTfa) {
        if (ticket.isNullOrBlank()) {
            return LoginResult.Failed("The server asked for a second factor but did not return a challenge.")
        }
        return LoginResult.NeedTfa(user, ticket)
    }
    if (ticket.isNullOrBlank() || csrf.isNullOrBlank()) {
        return LoginResult.Failed(message?.takeIf { it.isNotBlank() } ?: "No ticket returned")
    }
    return LoginResult.Success(user, ticket, csrf, cluster)
}

fun parseClusterStatus(array: JsonArray): ClusterMeta {
    var name: String? = null
    var quorate: Boolean? = null
    var expected: Int? = null
    val online = linkedMapOf<String, Boolean>()
    val ips = linkedMapOf<String, String>()
    val local = linkedSetOf<String>()
    for (element in array) {
        val obj = element as? JsonObject ?: continue
        when (obj.opt("type")?.content) {
            "cluster" -> {
                name = obj.opt("name")?.content ?: name
                quorate = obj.opt("quorate")?.boolFlex()
                expected = obj.opt("nodes")?.intOrNullFlex()
            }
            "node" -> {
                val node = obj.opt("name")?.content ?: obj.opt("node")?.content ?: continue
                online[node] = obj.opt("online")?.boolFlex() ?: false
                obj.opt("ip")?.content?.let { ips[node] = it }
                if (obj.opt("local")?.boolFlex() == true) local += node
            }
        }
    }
    return ClusterMeta(name, quorate, expected, online, ips, local)
}

fun parseCluster(resources: JsonArray, status: JsonArray): ClusterSnapshot {
    val meta = parseClusterStatus(status)
    val nodes = mutableListOf<NodeInfo>()
    val guests = mutableListOf<Guest>()
    val storage = mutableListOf<StorageInfo>()
    for (element in resources) {
        val obj = element as? JsonObject ?: continue
        when (obj.opt("type")?.content) {
            "node" -> {
                val name = obj.opt("node")?.content ?: continue
                val online = meta.online[name] ?: (obj.opt("status")?.content == "online")
                nodes += NodeInfo(
                    name = name,
                    online = online,
                    cpu = obj.opt("cpu")?.doubleOrNullFlex() ?: 0.0,
                    maxCpu = obj.opt("maxcpu")?.intOrNullFlex() ?: 0,
                    mem = obj.opt("mem")?.longOrNullFlex() ?: 0L,
                    maxMem = obj.opt("maxmem")?.longOrNullFlex() ?: 0L,
                    disk = obj.opt("disk")?.longOrNullFlex() ?: 0L,
                    maxDisk = obj.opt("maxdisk")?.longOrNullFlex() ?: 0L,
                    uptime = obj.opt("uptime")?.longOrNullFlex() ?: 0L,
                    ip = meta.ips[name],
                    local = name in meta.local,
                )
            }
            "qemu", "lxc" -> {
                val kind = GuestKind.fromApi(obj.opt("type")?.content) ?: continue
                val node = obj.opt("node")?.content ?: continue
                val vmid = obj.opt("vmid")?.intOrNullFlex() ?: continue
                guests += guestFrom(kind, node, vmid, obj)
            }
            "storage" -> {
                val node = obj.opt("node")?.content ?: continue
                val name = obj.opt("storage")?.content ?: continue
                storage += StorageInfo(
                    name = name,
                    node = node,
                    plugin = obj.opt("plugintype")?.content ?: obj.opt("plugin")?.content,
                    content = obj.opt("content")?.content,
                    used = obj.opt("disk")?.longOrNullFlex() ?: 0L,
                    total = obj.opt("maxdisk")?.longOrNullFlex() ?: 0L,
                    shared = obj.opt("shared")?.boolFlex() ?: false,
                    active = (obj.opt("status")?.content ?: "available") == "available",
                )
            }
        }
    }
    val known = nodes.map { it.name }.toSet()
    for ((name, online) in meta.online) {
        if (name !in known) {
            nodes += NodeInfo(name, online, 0.0, 0, 0, 0, 0, 0, 0, meta.ips[name], name in meta.local)
        }
    }
    return ClusterSnapshot(
        info = ClusterInfo(meta.name, meta.quorate, meta.expectedNodes),
        nodes = nodes.sortedBy { it.name },
        guests = guests.sortedWith(compareBy({ it.vmid }, { it.node })),
        storage = storage.sortedWith(compareBy({ it.node }, { it.name })),
    )
}

fun parseGuestStatus(kind: String, node: String, vmid: Int, obj: JsonObject): Guest {
    val guestKind = GuestKind.fromApi(kind) ?: GuestKind.QEMU
    return guestFrom(guestKind, node, vmid, obj)
}

private fun guestFrom(kind: GuestKind, node: String, vmid: Int, obj: JsonObject): Guest {
    return Guest(
        kind = kind,
        node = node,
        vmid = vmid,
        name = obj.opt("name")?.content ?: "",
        status = obj.opt("status")?.content ?: obj.opt("qmpstatus")?.content ?: "unknown",
        cpu = obj.opt("cpu")?.doubleOrNullFlex() ?: 0.0,
        maxCpu = obj.opt("cpus")?.intOrNullFlex() ?: obj.opt("maxcpu")?.intOrNullFlex() ?: 0,
        mem = obj.opt("mem")?.longOrNullFlex() ?: 0L,
        maxMem = obj.opt("maxmem")?.longOrNullFlex() ?: 0L,
        disk = obj.opt("disk")?.longOrNullFlex() ?: 0L,
        maxDisk = obj.opt("maxdisk")?.longOrNullFlex() ?: 0L,
        uptime = obj.opt("uptime")?.longOrNullFlex() ?: 0L,
        tags = parseTags(obj.opt("tags")?.content),
        template = obj.opt("template")?.boolFlex() ?: false,
        lock = obj.opt("lock")?.content,
        pool = obj.opt("pool")?.content,
    )
}

private val diskKey = Regex("^(scsi|sata|ide|virtio|efidisk|tpmstate|rootfs|mp|unused)(\\d+)?$")
private val nicKey = Regex("^net\\d+$")
private val pciKey = Regex("^hostpci\\d+$")
private val usbKey = Regex("^usb\\d+$")
private val serialKey = Regex("^serial\\d+$")

fun parseGuestConfig(kind: String, obj: JsonObject): GuestConfig {
    val disks = mutableListOf<DeviceLine>()
    val nics = mutableListOf<DeviceLine>()
    val pci = mutableListOf<DeviceLine>()
    val usb = mutableListOf<DeviceLine>()
    val serial = mutableListOf<DeviceLine>()
    for ((key, value) in obj) {
        val text = (value as? JsonPrimitive)?.contentOrNull ?: continue
        when {
            diskKey.matches(key) -> disks += DeviceLine(key, text, "disk")
            nicKey.matches(key) -> nics += DeviceLine(key, text, "nic")
            pciKey.matches(key) -> pci += DeviceLine(key, text, "pci")
            usbKey.matches(key) -> usb += DeviceLine(key, text, "usb")
            serialKey.matches(key) -> serial += DeviceLine(key, text, "serial")
        }
    }
    fun order(key: String) = key.filter { it.isDigit() }.toIntOrNull() ?: 0
    disks.sortBy { order(it.key) }
    nics.sortBy { order(it.key) }
    return GuestConfig(
        name = obj.opt("name")?.content ?: obj.opt("hostname")?.content,
        cores = obj.opt("cores")?.intOrNullFlex(),
        sockets = obj.opt("sockets")?.intOrNullFlex(),
        memoryMb = obj.opt("memory")?.longOrNullFlex(),
        swapMb = obj.opt("swap")?.longOrNullFlex(),
        cpu = obj.opt("cpu")?.content,
        ostype = obj.opt("ostype")?.content,
        bios = obj.opt("bios")?.content,
        machine = obj.opt("machine")?.content,
        vga = obj.opt("vga")?.content,
        agent = obj.opt("agent")?.content,
        onboot = obj.opt("onboot")?.boolFlex() ?: false,
        unprivileged = if (kind == "lxc") obj.opt("unprivileged")?.boolFlex() else null,
        tags = parseTags(obj.opt("tags")?.content),
        description = obj.opt("description")?.content,
        boot = obj.opt("boot")?.content,
        disks = disks,
        nics = nics,
        passthrough = pci + usb,
        serial = serial,
    )
}

fun parseSnapshots(array: JsonArray): List<SnapshotInfo> = array.mapNotNull { element ->
    val obj = element as? JsonObject ?: return@mapNotNull null
    val name = obj.opt("name")?.content ?: return@mapNotNull null
    SnapshotInfo(
        name = name,
        description = obj.opt("description")?.content,
        snapTime = obj.opt("snaptime")?.longOrNullFlex(),
        parent = obj.opt("parent")?.content,
        vmstate = obj.opt("vmstate")?.boolFlex() ?: false,
        current = name == "current",
    )
}

fun parseRrd(array: JsonArray): List<RrdPoint> = array.mapNotNull { element ->
    val obj = element as? JsonObject ?: return@mapNotNull null
    val time = obj.opt("time")?.longOrNullFlex() ?: return@mapNotNull null
    val point = RrdPoint(
        time = time,
        cpu = obj.opt("cpu")?.doubleOrNullFlex(),
        maxCpu = obj.opt("maxcpu")?.doubleOrNullFlex(),
        mem = obj.opt("mem")?.doubleOrNullFlex(),
        maxMem = obj.opt("maxmem")?.doubleOrNullFlex(),
        netIn = obj.opt("netin")?.doubleOrNullFlex(),
        netOut = obj.opt("netout")?.doubleOrNullFlex(),
        diskRead = obj.opt("diskread")?.doubleOrNullFlex(),
        diskWrite = obj.opt("diskwrite")?.doubleOrNullFlex(),
        memUsed = obj.opt("memused")?.doubleOrNullFlex(),
        memTotal = obj.opt("memtotal")?.doubleOrNullFlex(),
        load = obj.opt("loadavg")?.doubleOrNullFlex(),
        rootUsed = obj.opt("rootused")?.doubleOrNullFlex(),
        rootTotal = obj.opt("roottotal")?.doubleOrNullFlex(),
    )
    val hasSample = listOf(point.cpu, point.mem, point.netIn, point.netOut, point.diskRead, point.diskWrite, point.memUsed, point.load)
        .any { it != null }
    if (hasSample) point else null
}

fun parseNodeStatus(obj: JsonObject): NodeStatus {
    val memory = obj["memory"] as? JsonObject
    val swap = obj["swap"] as? JsonObject
    val root = obj["rootfs"] as? JsonObject
    val cpuInfo = obj["cpuinfo"] as? JsonObject
    val load = (obj["loadavg"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
    return NodeStatus(
        cpu = obj.opt("cpu")?.doubleOrNullFlex() ?: 0.0,
        cpuCount = cpuInfo?.opt("cpus")?.intOrNullFlex() ?: 0,
        cpuModel = cpuInfo?.opt("model")?.content,
        memoryUsed = memory?.opt("used")?.longOrNullFlex() ?: 0L,
        memoryTotal = memory?.opt("total")?.longOrNullFlex() ?: 0L,
        swapUsed = swap?.opt("used")?.longOrNullFlex() ?: 0L,
        swapTotal = swap?.opt("total")?.longOrNullFlex() ?: 0L,
        rootUsed = root?.opt("used")?.longOrNullFlex() ?: 0L,
        rootTotal = root?.opt("total")?.longOrNullFlex() ?: 0L,
        uptime = obj.opt("uptime")?.longOrNullFlex() ?: 0L,
        load = load,
        pveVersion = obj.opt("pveversion")?.content,
        kernel = obj.opt("kversion")?.content,
        ioWait = obj.opt("wait")?.doubleOrNullFlex(),
    )
}

fun parseNodeStorage(node: String, array: JsonArray): List<StorageInfo> = array.mapNotNull { element ->
    val obj = element as? JsonObject ?: return@mapNotNull null
    val name = obj.opt("storage")?.content ?: return@mapNotNull null
    StorageInfo(
        name = name,
        node = node,
        plugin = obj.opt("type")?.content ?: obj.opt("plugintype")?.content,
        content = obj.opt("content")?.content,
        used = obj.opt("used")?.longOrNullFlex() ?: obj.opt("disk")?.longOrNullFlex() ?: 0L,
        total = obj.opt("total")?.longOrNullFlex() ?: obj.opt("maxdisk")?.longOrNullFlex() ?: 0L,
        shared = obj.opt("shared")?.boolFlex() ?: false,
        active = obj.opt("active")?.boolFlex() ?: ((obj.opt("status")?.content ?: "available") == "available"),
    )
}

fun parseClusterTasks(array: JsonArray): List<TaskInfo> = array.mapNotNull { element ->
    val obj = element as? JsonObject ?: return@mapNotNull null
    val upid = obj.opt("upid")?.content ?: return@mapNotNull null
    TaskInfo(
        upid = upid,
        node = obj.opt("node")?.content ?: upid.split(":").getOrNull(1).orEmpty(),
        type = obj.opt("type")?.content ?: "",
        id = obj.opt("id")?.content,
        user = obj.opt("user")?.content,
        status = obj.opt("status")?.content,
        startTime = obj.opt("starttime")?.longOrNullFlex(),
        endTime = obj.opt("endtime")?.longOrNullFlex(),
        exitStatus = obj.opt("exitstatus")?.content,
    )
}.sortedByDescending { it.startTime ?: 0L }

fun parseTaskStatus(obj: JsonObject): TaskState = TaskState(
    status = obj.opt("status")?.content ?: "",
    exitStatus = obj.opt("exitstatus")?.content,
    type = obj.opt("type")?.content,
    id = obj.opt("id")?.content,
    user = obj.opt("user")?.content,
)

fun parseTaskLog(array: JsonArray): String = buildString {
    for (element in array) {
        val line = (element as? JsonObject)?.opt("t")?.content ?: continue
        if (isNotEmpty()) append('\n')
        append(line)
    }
}

fun parseProxy(obj: JsonObject): ProxyTicket {
    val port = obj.opt("port")?.content ?: error("Proxmox did not return a console port")
    val ticket = obj.opt("ticket")?.content ?: error("Proxmox did not return a console ticket")
    val user = obj.opt("user")?.content ?: ""
    return ProxyTicket(port, ticket, user)
}
