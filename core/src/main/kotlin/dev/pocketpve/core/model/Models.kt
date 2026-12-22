package dev.pocketpve.core.model

enum class GuestKind(val api: String, val label: String) {
    QEMU("qemu", "VM"),
    LXC("lxc", "CT"),
    ;

    companion object {
        fun fromApi(value: String?): GuestKind? = entries.firstOrNull { it.api == value }
    }
}

enum class PowerAction(val api: String, val label: String, val destructive: Boolean) {
    START("start", "Start", false),
    SHUTDOWN("shutdown", "Shut down", true),
    STOP("stop", "Force stop", true),
    REBOOT("reboot", "Reboot", true),
    SUSPEND("suspend", "Suspend", true),
    RESUME("resume", "Resume", false),
}

enum class GuestFilter { ALL, RUNNING, STOPPED, VMS, LXC, FAVORITES }

enum class GuestSort { NAME, VMID, STATUS, CPU, MEMORY, NODE }

data class Guest(
    val kind: GuestKind,
    val node: String,
    val vmid: Int,
    val name: String,
    val status: String,
    val cpu: Double,
    val maxCpu: Int,
    val mem: Long,
    val maxMem: Long,
    val disk: Long,
    val maxDisk: Long,
    val uptime: Long,
    val tags: List<String>,
    val template: Boolean,
    val lock: String?,
    val pool: String?,
) {
    val id: String get() = "${kind.api}:$node:$vmid"

    val displayName: String
        get() = name.ifBlank { "${kind.label} $vmid" }
}

data class NodeInfo(
    val name: String,
    val online: Boolean,
    val cpu: Double,
    val maxCpu: Int,
    val mem: Long,
    val maxMem: Long,
    val disk: Long,
    val maxDisk: Long,
    val uptime: Long,
    val ip: String?,
    val local: Boolean,
)

data class ClusterInfo(
    val name: String?,
    val quorate: Boolean?,
    val expectedNodes: Int?,
)

data class StorageInfo(
    val name: String,
    val node: String,
    val plugin: String?,
    val content: String?,
    val used: Long,
    val total: Long,
    val shared: Boolean,
    val active: Boolean,
)

data class ClusterSnapshot(
    val info: ClusterInfo,
    val nodes: List<NodeInfo>,
    val guests: List<Guest>,
    val storage: List<StorageInfo>,
)

data class DeviceLine(
    val key: String,
    val value: String,
    val kind: String,
)

data class GuestConfig(
    val name: String?,
    val cores: Int?,
    val sockets: Int?,
    val memoryMb: Long?,
    val swapMb: Long?,
    val cpu: String?,
    val ostype: String?,
    val bios: String?,
    val machine: String?,
    val vga: String?,
    val agent: String?,
    val onboot: Boolean,
    val unprivileged: Boolean?,
    val tags: List<String>,
    val description: String?,
    val boot: String?,
    val disks: List<DeviceLine>,
    val nics: List<DeviceLine>,
    val passthrough: List<DeviceLine>,
    val serial: List<DeviceLine>,
) {
    val vcpus: Int? get() = cores?.let { it * (sockets ?: 1) }
    val vncAvailable: Boolean get() = vncAvailable(vga)
    val hasPciPassthrough: Boolean get() = passthrough.any { it.kind == "pci" }
}

data class SnapshotInfo(
    val name: String,
    val description: String?,
    val snapTime: Long?,
    val parent: String?,
    val vmstate: Boolean,
    val current: Boolean,
)

data class RrdPoint(
    val time: Long,
    val cpu: Double?,
    val maxCpu: Double?,
    val mem: Double?,
    val maxMem: Double?,
    val netIn: Double?,
    val netOut: Double?,
    val diskRead: Double?,
    val diskWrite: Double?,
    val memUsed: Double?,
    val memTotal: Double?,
    val load: Double?,
    val rootUsed: Double?,
    val rootTotal: Double?,
)

data class NodeStatus(
    val cpu: Double,
    val cpuCount: Int,
    val cpuModel: String?,
    val memoryUsed: Long,
    val memoryTotal: Long,
    val swapUsed: Long,
    val swapTotal: Long,
    val rootUsed: Long,
    val rootTotal: Long,
    val uptime: Long,
    val load: List<String>,
    val pveVersion: String?,
    val kernel: String?,
    val ioWait: Double?,
)

data class PveVersion(
    val version: String,
    val release: String,
    val repoId: String,
)

data class TaskInfo(
    val upid: String,
    val node: String,
    val type: String,
    val id: String?,
    val user: String?,
    val status: String?,
    val startTime: Long?,
    val endTime: Long?,
    val exitStatus: String?,
) {
    val running: Boolean get() = endTime == null && (status == null || status == "running")
    val ok: Boolean get() = status == "OK" || exitStatus == "OK"
}

data class TaskState(
    val status: String,
    val exitStatus: String?,
    val type: String?,
    val id: String?,
    val user: String?,
) {
    val running: Boolean get() = status == "running"
    val success: Boolean get() = status == "stopped" && (exitStatus == null || exitStatus == "OK")
    val failed: Boolean get() = status == "stopped" && !success
}

data class ProxyTicket(
    val port: String,
    val ticket: String,
    val user: String,
)

data class Endpoint(
    val host: String,
    val port: Int,
)
