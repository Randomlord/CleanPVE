package dev.pocketpve.core.model

import java.util.Locale
import kotlin.math.roundToInt

fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "—"
    val units = arrayOf("B", "KB", "MB", "GB", "TB", "PB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024.0
        index++
    }
    if (index == 0) return "$bytes B"
    val rounded = value.roundToInt()
    val whole = kotlin.math.abs(value - rounded) < 0.05
    return if (whole || value >= 100) {
        "$rounded ${units[index]}"
    } else {
        String.format(Locale.US, "%.1f %s", value, units[index])
    }
}

fun formatPercent(fraction: Double): String {
    val pct = fraction.coerceAtLeast(0.0) * 100.0
    return if (pct >= 10.0 || pct == 0.0) "${pct.roundToInt()}%" else String.format(Locale.US, "%.1f%%", pct)
}

fun formatUptime(seconds: Long): String {
    if (seconds <= 0) return "—"
    val days = seconds / 86_400
    val hours = (seconds % 86_400) / 3_600
    val minutes = (seconds % 3_600) / 60
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m"
        else -> "${seconds}s"
    }
}

fun parseTags(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.split(';', ',', ' ', '\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
}

fun vncAvailable(vga: String?): Boolean {
    val value = vga?.trim()?.lowercase().orEmpty()
    if (value.isEmpty()) return true
    return !value.startsWith("none") && !value.startsWith("serial")
}

fun validSnapshotName(name: String): Boolean {
    if (name == "current") return false
    return name.matches(Regex("^[A-Za-z][A-Za-z0-9_-]{0,39}$"))
}

fun qualifiedUser(username: String, realm: String): String {
    val user = username.trim()
    if (user.contains('@') || user.contains('!')) return user
    val realmName = realm.trim().ifBlank { "pam" }
    return "$user@$realmName"
}

fun parseEndpoint(raw: String, defaultPort: Int = 8006): Endpoint {
    var text = raw.trim()
    text = text.removePrefix("https://").removePrefix("http://")
    text = text.substringBefore('/').substringBefore('?').trim()
    if (text.startsWith("[")) {
        val end = text.indexOf(']')
        if (end > 1) {
            val host = text.substring(1, end)
            val port = text.substring(end + 1).removePrefix(":").toIntOrNull() ?: defaultPort
            return Endpoint(host, port)
        }
    }
    val colon = text.lastIndexOf(':')
    if (colon > 0 && text.substring(colon + 1).all { it.isDigit() }) {
        val port = text.substring(colon + 1).toIntOrNull() ?: defaultPort
        return Endpoint(text.substring(0, colon), port)
    }
    return Endpoint(text, defaultPort)
}

fun memoryFraction(used: Long, total: Long): Float {
    if (total <= 0L) return 0f
    return (used.toDouble() / total.toDouble()).coerceIn(0.0, 1.0).toFloat()
}

fun sanitize(message: String): String {
    return message
        .replace(Regex("(?i)vncticket=[^&\\s]+"), "vncticket=***")
        .replace(Regex("(?i)PVEAPIToken=\\S+"), "PVEAPIToken=***")
        .replace(Regex("(?i)PVEAuthCookie=[^\\s;]+"), "PVEAuthCookie=***")
        .replace(Regex("(?i)(password|secret)=([^&\\s]+)"), "$1=***")
}
