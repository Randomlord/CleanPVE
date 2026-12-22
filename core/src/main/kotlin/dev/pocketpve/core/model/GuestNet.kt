package dev.pocketpve.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val ipv4 = Regex("""\b(\d{1,3}(?:\.\d{1,3}){3})\b""")

fun parseConfigIps(nics: List<DeviceLine>): List<String> {
    val found = linkedSetOf<String>()
    nics.forEach { nic ->
        nic.value.split(',').forEach { part ->
            val key = part.substringBefore('=').trim().lowercase()
            val value = part.substringAfter('=', "").trim()
            if (key == "ip" || key == "ip6") {
                ipv4.find(value)?.groupValues?.get(1)?.let { ip ->
                    if (usableGuestIp(ip)) found += ip
                }
            }
        }
    }
    return found.toList()
}

fun parseLxcInterfaceIps(array: JsonArray): List<String> {
    val found = linkedSetOf<String>()
    for (element in array) {
        val obj = element as? JsonObject ?: continue
        val inet = (obj["inet"] as? JsonPrimitive)?.contentOrNull ?: continue
        ipv4.find(inet)?.groupValues?.get(1)?.let { ip ->
            if (usableGuestIp(ip)) found += ip
        }
    }
    return found.toList()
}

fun parseQemuAgentIps(data: JsonElement): List<String> {
    val result = when (data) {
        is JsonObject -> data["result"] as? JsonArray ?: JsonArray(emptyList())
        is JsonArray -> data
        else -> JsonArray(emptyList())
    }
    val found = linkedSetOf<String>()
    for (iface in result) {
        val obj = iface as? JsonObject ?: continue
        val name = (obj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (name.equals("lo", ignoreCase = true)) continue
        val addresses = obj["ip-addresses"] as? JsonArray ?: continue
        for (entry in addresses) {
            val addr = entry as? JsonObject ?: continue
            val type = (addr["ip-address-type"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val ip = (addr["ip-address"] as? JsonPrimitive)?.contentOrNull ?: continue
            if (type.equals("ipv4", ignoreCase = true) && usableGuestIp(ip)) found += ip
        }
    }
    return found.toList()
}

fun usableGuestIp(ip: String): Boolean {
    if (ip.startsWith("127.") || ip.startsWith("169.254.") || ip == "0.0.0.0") return false
    val parts = ip.split('.')
    if (parts.size != 4) return false
    return parts.all { it.toIntOrNull() in 0..255 }
}

fun pickGuestIp(candidates: List<String>): String? = candidates.firstOrNull { usableGuestIp(it) }

fun backupCapable(storage: StorageInfo): Boolean =
    storage.active && storage.content.orEmpty().split(',', ';').any { it.trim().equals("backup", ignoreCase = true) }

fun pickBackupStorage(
    storage: List<StorageInfo>,
    node: String,
    preferred: String?,
): StorageInfo? {
    val capable = storage.filter { backupCapable(it) && (it.shared || it.node == node) }
    val wanted = preferred?.trim().orEmpty()
    if (wanted.isNotEmpty()) {
        capable.firstOrNull { it.name == wanted }?.let { return it }
    }
    return capable.firstOrNull { it.node == node } ?: capable.firstOrNull()
}
