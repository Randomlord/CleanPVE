package dev.pocketpve.core.monitor

import dev.pocketpve.core.api.doubleOrNullFlex
import dev.pocketpve.core.api.intOrNullFlex
import dev.pocketpve.core.api.longOrNullFlex
import dev.pocketpve.core.api.opt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

fun parseDisks(node: String, array: JsonArray): List<DiskInfo> = array.mapNotNull { element ->
    val obj = element as? JsonObject ?: return@mapNotNull null
    val path = obj.opt("devpath")?.content ?: obj.opt("dev")?.content ?: return@mapNotNull null
    DiskInfo(
        node = node,
        devPath = path,
        model = obj.opt("model")?.content,
        serial = obj.opt("serial")?.content,
        size = obj.opt("size")?.longOrNullFlex() ?: 0L,
        health = obj.opt("health")?.content,
        wearout = obj.opt("wearout")?.intOrNullFlex()?.takeIf { it in 0..100 },
        type = obj.opt("type")?.content,
    )
}

fun parseSmart(node: String, disk: String, obj: JsonObject): SmartReport {
    val attributes = (obj["attributes"] as? JsonArray).orEmpty().mapNotNull { element ->
        val attr = element as? JsonObject ?: return@mapNotNull null
        val raw = attr.opt("raw")?.content ?: attr.opt("rawValue")?.content ?: ""
        SmartAttribute(
            id = attr.opt("id")?.intOrNullFlex() ?: return@mapNotNull null,
            name = attr.opt("name")?.content ?: "",
            raw = raw,
            count = rawCount(raw),
        )
    }
    return SmartReport(
        node = node,
        disk = disk,
        health = obj.opt("health")?.content,
        attributes = attributes,
        text = obj.opt("text")?.content,
    )
}

fun rawCount(raw: String?): Long? {
    if (raw.isNullOrBlank()) return null
    val match = Regex("""-?\d+""").find(raw.trim()) ?: return null
    return match.value.toLongOrNull()
}

fun parseZfs(node: String, array: JsonArray): List<ZfsPool> = array.mapNotNull { element ->
    val obj = element as? JsonObject ?: return@mapNotNull null
    val name = obj.opt("name")?.content ?: return@mapNotNull null
    ZfsPool(
        node = node,
        name = name,
        health = obj.opt("health")?.content ?: "UNKNOWN",
        size = obj.opt("size")?.longOrNullFlex() ?: 0L,
        alloc = obj.opt("alloc")?.longOrNullFlex() ?: obj.opt("used")?.longOrNullFlex() ?: 0L,
        free = obj.opt("free")?.longOrNullFlex() ?: 0L,
    )
}

fun parseBackupJobs(array: JsonArray): List<BackupJob> = array.mapNotNull { element ->
    val obj = element as? JsonObject ?: return@mapNotNull null
    val id = obj.opt("id")?.content ?: return@mapNotNull null
    val vmids = obj.opt("vmid")?.content.orEmpty()
        .split(',', ';', ' ')
        .mapNotNull { it.trim().toIntOrNull() }
    BackupJob(
        id = id,
        storage = obj.opt("storage")?.content,
        schedule = obj.opt("schedule")?.content ?: obj.opt("starttime")?.content,
        enabled = obj.opt("enabled")?.let { it.content != "0" } ?: true,
        vmids = vmids,
        all = obj.opt("all")?.content == "1",
    )
}

private val vzdumpId = Regex("""vzdump-(?:qemu|lxc|openvz)-(\d+)-""")

fun parseBackups(node: String, storage: String, array: JsonArray): List<BackupItem> = array.mapNotNull { element ->
    val obj = element as? JsonObject ?: return@mapNotNull null
    val volid = obj.opt("volid")?.content ?: return@mapNotNull null
    val vmid = obj.opt("vmid")?.intOrNullFlex()
        ?: vzdumpId.find(volid)?.groupValues?.getOrNull(1)?.toIntOrNull()
    BackupItem(
        volid = volid,
        vmid = vmid,
        ctime = obj.opt("ctime")?.longOrNullFlex() ?: 0L,
        size = obj.opt("size")?.longOrNullFlex() ?: 0L,
        storage = storage,
        node = node,
    )
}

fun latestBackupByGuest(backups: List<BackupItem>): Map<Int, BackupItem> {
    val latest = linkedMapOf<Int, BackupItem>()
    for (item in backups) {
        val vmid = item.vmid ?: continue
        val current = latest[vmid]
        if (current == null || item.ctime > current.ctime) latest[vmid] = item
    }
    return latest
}

fun backupAgeDays(latest: BackupItem?, nowSeconds: Long): Double? {
    if (latest == null || latest.ctime <= 0L) return null
    return (nowSeconds - latest.ctime).coerceAtLeast(0L) / 86_400.0
}

fun parseDocker(body: String): List<DockerContainer> {
    val root = kotlinx.serialization.json.Json.parseToJsonElement(body)
    val array = when (root) {
        is JsonArray -> root
        is JsonObject -> (root["containers"] as? JsonArray) ?: (root["data"] as? JsonArray) ?: JsonArray(emptyList())
        else -> JsonArray(emptyList())
    }
    return array.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val name = obj.opt("name")?.content
            ?: (obj["Names"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.content }?.trimStart('/')
            ?: obj.opt("Names")?.content?.trimStart('/')
            ?: return@mapNotNull null
        val state = obj.opt("state")?.content ?: obj.opt("State")?.content ?: ""
        val status = obj.opt("status")?.content ?: obj.opt("Status")?.content ?: state
        val health = obj.opt("health")?.content
            ?: Regex("""\((healthy|unhealthy|starting)\)""").find(status)?.groupValues?.getOrNull(1)
        DockerContainer(name, state, status, health)
    }
}

fun percent(used: Long, total: Long): Double {
    if (total <= 0L) return 0.0
    return used.toDouble() / total.toDouble() * 100.0
}
