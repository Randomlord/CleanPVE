package dev.pocketpve.core.monitor

import kotlinx.serialization.Serializable

@Serializable
data class AlertRule(
    val id: String,
    val kind: String,
    val enabled: Boolean = true,
    val severity: String = "warning",
    val threshold: Double = 0.0,
    val muted: Boolean = false,
) {
    companion object {
        fun defaults(): List<AlertRule> = listOf(
            AlertRule("node-cpu", "node-cpu", threshold = 90.0, severity = "warning"),
            AlertRule("node-mem", "node-mem", threshold = 90.0, severity = "warning"),
            AlertRule("node-swap", "node-swap", threshold = 50.0, severity = "warning"),
            AlertRule("node-disk", "node-disk", threshold = 85.0, severity = "warning"),
            AlertRule("guest-cpu", "guest-cpu", threshold = 90.0, severity = "warning"),
            AlertRule("guest-mem", "guest-mem", threshold = 90.0, severity = "warning"),
            AlertRule("guest-disk", "guest-disk", threshold = 85.0, severity = "warning"),
            AlertRule("guest-stopped", "guest-stopped", severity = "critical"),
            AlertRule("task-failed", "task-failed", severity = "warning"),
            AlertRule("smart-health", "smart-health", severity = "critical"),
            AlertRule("smart-sectors", "smart-sectors", threshold = 0.0, severity = "critical"),
            AlertRule("smart-wear", "smart-wear", threshold = 10.0, severity = "warning"),
            AlertRule("zfs-health", "zfs-health", severity = "critical"),
            AlertRule("zfs-capacity", "zfs-capacity", threshold = 85.0, severity = "warning"),
            AlertRule("backup-stale", "backup-stale", threshold = 7.0, severity = "warning"),
            AlertRule("service-down", "service-down", severity = "critical"),
            AlertRule("docker-unhealthy", "docker-unhealthy", severity = "warning"),
        )
    }
}

@Serializable
data class ServiceMonitor(
    val id: String,
    val name: String,
    val kind: String,
    val target: String,
    val enabled: Boolean = true,
    val insecureTls: Boolean = false,
    val expectedStatus: Int = 0,
)

@Serializable
data class CustomWebLink(
    val guestId: String,
    val name: String,
    val url: String,
)

@Serializable
data class MonitorConfig(
    val rules: List<AlertRule> = AlertRule.defaults(),
    val monitors: List<ServiceMonitor> = emptyList(),
    val dockerUrl: String = "",
    val dockerToken: String = "",
    val dockerEndpoints: Map<String, String> = emptyMap(),
    val webhookKind: String = "none",
    val webhookUrl: String = "",
    val backupStaleDays: Int = 7,
    val backupStorage: String = "",
    val backgroundAlerts: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val customLinks: List<CustomWebLink> = emptyList(),
    val hiddenLinks: List<String> = emptyList(),
) {
    fun rule(kind: String): AlertRule? = rules.firstOrNull { it.kind == kind }

    fun dockerUrlFor(guestId: String, node: String): String {
        dockerEndpoints[guestId]?.takeIf { it.isNotBlank() }?.let { return it }
        dockerEndpoints[node]?.takeIf { it.isNotBlank() }?.let { return it }
        return dockerUrl
    }

    fun hiddenFor(guestId: String): Set<String> =
        hiddenLinks.mapNotNull { entry ->
            val split = entry.split('|', limit = 2)
            if (split.size == 2 && split[0] == guestId) split[1] else null
        }.toSet()
}

@Serializable
data class AlertRecord(
    val id: String,
    val ruleId: String,
    val severity: String,
    val title: String,
    val detail: String,
    val source: String,
    val openedAt: Long,
    val updatedAt: Long,
    val resolvedAt: Long? = null,
    val acknowledged: Boolean = false,
    val snoozedUntil: Long? = null,
    val muted: Boolean = false,
) {
    val active: Boolean get() = resolvedAt == null

    fun visible(now: Long): Boolean = active && (snoozedUntil == null || snoozedUntil <= now)
}

@Serializable
data class CheckSample(
    val at: Long,
    val up: Boolean,
    val latencyMs: Long,
    val detail: String,
)

@Serializable
data class MonitorState(
    val alerts: List<AlertRecord> = emptyList(),
    val history: List<AlertRecord> = emptyList(),
    val checks: Map<String, List<CheckSample>> = emptyMap(),
    val lastGuestStatus: Map<String, String> = emptyMap(),
    val seenFailedTasks: List<String> = emptyList(),
    val lastPollAt: Long = 0,
    val lastError: String? = null,
)

data class Condition(
    val key: String,
    val ruleId: String,
    val severity: String,
    val title: String,
    val detail: String,
    val source: String,
    val firing: Boolean,
)

data class DiskInfo(
    val node: String,
    val devPath: String,
    val model: String?,
    val serial: String?,
    val size: Long,
    val health: String?,
    val wearout: Int?,
    val type: String?,
)

data class SmartAttribute(
    val id: Int,
    val name: String,
    val raw: String,
    val count: Long?,
)

data class SmartReport(
    val node: String,
    val disk: String,
    val health: String?,
    val attributes: List<SmartAttribute>,
    val text: String?,
) {
    fun count(id: Int): Long = attributes.firstOrNull { it.id == id }?.count ?: 0L

    val reallocated: Long get() = count(5)
    val pending: Long get() = count(197)
    val uncorrectable: Long get() = count(198)
    val reportedUncorrect: Long get() = count(187)
    val crcErrors: Long get() = count(199)

    val badSectors: Long get() = reallocated + pending + uncorrectable + reportedUncorrect
}

data class ZfsPool(
    val node: String,
    val name: String,
    val health: String,
    val size: Long,
    val alloc: Long,
    val free: Long,
) {
    val usedPercent: Double get() = if (size <= 0L) 0.0 else alloc.toDouble() / size.toDouble() * 100.0
}

data class BackupJob(
    val id: String,
    val storage: String?,
    val schedule: String?,
    val enabled: Boolean,
    val vmids: List<Int>,
    val all: Boolean,
)

data class BackupItem(
    val volid: String,
    val vmid: Int?,
    val ctime: Long,
    val size: Long,
    val storage: String,
    val node: String,
)

data class DockerContainer(
    val name: String,
    val state: String,
    val status: String,
    val health: String?,
)

data class NodeHealth(
    val name: String,
    val online: Boolean,
    val cpuPercent: Double,
    val memPercent: Double,
    val swapPercent: Double,
    val diskPercent: Double,
)

data class GuestHealth(
    val id: String,
    val name: String,
    val node: String,
    val kind: String,
    val vmid: Int,
    val status: String,
    val template: Boolean,
    val cpuPercent: Double,
    val memPercent: Double,
    val diskPercent: Double?,
)

data class HealthSnapshot(
    val nodes: List<NodeHealth> = emptyList(),
    val guests: List<GuestHealth> = emptyList(),
    val disks: List<DiskInfo> = emptyList(),
    val smart: List<SmartReport> = emptyList(),
    val pools: List<ZfsPool> = emptyList(),
    val backups: List<BackupItem> = emptyList(),
    val failedTasks: List<FailedTask> = emptyList(),
    val checks: List<Pair<ServiceMonitor, CheckSample>> = emptyList(),
    val containers: List<DockerContainer> = emptyList(),
    val expectedStops: Set<Int> = emptySet(),
    val problems: List<String> = emptyList(),
)

data class FailedTask(
    val upid: String,
    val node: String,
    val type: String,
    val id: String?,
    val status: String,
    val endTime: Long?,
)

data class ServicePreset(
    val name: String,
    val kind: String,
    val port: Int,
    val path: String,
    val hint: String,
)

val SERVICE_PRESETS = listOf(
    ServicePreset("Emby", "http", 8096, "/", "Media server"),
    ServicePreset("Sonarr", "http", 8989, "/", "TV"),
    ServicePreset("Radarr", "http", 7878, "/", "Movies"),
    ServicePreset("Prowlarr", "http", 9696, "/", "Indexers"),
    ServicePreset("Seerr", "http", 5055, "/", "Requests"),
    ServicePreset("Deluge", "http", 8112, "/", "Downloads"),
    ServicePreset("TubeHaus", "http", 8080, "/", "Set the host and port you use"),
    ServicePreset("Vault Finance", "http", 8080, "/", "Set the host and port you use"),
    ServicePreset("Pi-hole", "http", 80, "/admin/", "DNS"),
    ServicePreset("AMP", "http", 8080, "/", "Game panel"),
    ServicePreset("Home Assistant", "http", 8123, "/", "Home automation"),
)
