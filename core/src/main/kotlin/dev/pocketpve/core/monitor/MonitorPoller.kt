package dev.pocketpve.core.monitor

import dev.pocketpve.core.api.ProxmoxClient
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

class MonitorPoller(private val client: ProxmoxClient) {
    suspend fun poll(config: MonitorConfig, previous: MonitorState, now: Long = System.currentTimeMillis()): PollOutcome {
        val snapshot = collect(config, now)
        val conditions = AlertEngine.conditions(
            snapshot = snapshot,
            config = config,
            previousGuestStatus = previous.lastGuestStatus,
            seenFailedTasks = previous.seenFailedTasks.toSet(),
            nowSeconds = now / 1000,
        )
        val reconciled = AlertEngine.reconcile(previous, conditions, config.rules, now)
        val checks = previous.checks.toMutableMap()
        snapshot.checks.forEach { (monitor, sample) ->
            checks[monitor.id] = (checks[monitor.id].orEmpty() + sample).takeLast(40)
        }
        val nextStatus = snapshot.guests.associate { it.id to it.status }.toMutableMap()
        reconciled.state.alerts.filter { it.id.startsWith("guest-stopped:") }.forEach { alert ->
            val guestId = alert.id.removePrefix("guest-stopped:")
            if (nextStatus[guestId] != null && nextStatus[guestId] != "running") {
                nextStatus[guestId] = "running"
            }
        }
        val seen = (previous.seenFailedTasks + snapshot.failedTasks.map { it.upid }).distinct().takeLast(300)
        val state = reconciled.state.copy(
            checks = checks,
            lastGuestStatus = nextStatus,
            seenFailedTasks = seen,
            lastError = snapshot.problems.firstOrNull(),
        )
        return PollOutcome(state, snapshot, reconciled.opened, reconciled.recovered)
    }

    private suspend fun collect(config: MonitorConfig, now: Long): HealthSnapshot = coroutineScope {
        val problems = mutableListOf<String>()
        val cluster = client.clusterSnapshot()
        val nodes = mutableListOf<NodeHealth>()
        val disks = mutableListOf<DiskInfo>()
        val smart = mutableListOf<SmartReport>()
        val pools = mutableListOf<ZfsPool>()
        val backups = mutableListOf<BackupItem>()

        for (node in cluster.nodes) {
            val mem = percent(node.mem, node.maxMem)
            val disk = percent(node.disk, node.maxDisk)
            var swap = 0.0
            if (node.online) {
                try {
                    val status = client.nodeStatus(node.name)
                    swap = percent(status.swapUsed, status.swapTotal)
                } catch (error: Exception) {
                    problems += "${node.name} status: ${error.message}"
                }
                try {
                    val listed = parseDisks(node.name, client.disks(node.name))
                    disks += listed
                    for (item in listed) {
                        try {
                            smart += parseSmart(node.name, item.devPath, client.smart(node.name, item.devPath))
                        } catch (error: Exception) {
                            problems += "${node.name} SMART ${item.devPath}: ${error.message}"
                        }
                    }
                } catch (error: Exception) {
                    problems += "${node.name} disks: ${error.message}"
                }
                try {
                    pools += parseZfs(node.name, client.zfsPools(node.name))
                } catch (error: Exception) {
                    problems += "${node.name} ZFS: ${error.message}"
                }
            }
            nodes += NodeHealth(node.name, node.online, node.cpu * 100.0, mem, swap, disk)
        }

        val guests = cluster.guests.map { guest ->
            GuestHealth(
                id = guest.id,
                name = guest.displayName,
                node = guest.node,
                kind = guest.kind.api,
                vmid = guest.vmid,
                status = guest.status,
                template = guest.template,
                cpuPercent = guest.cpu * 100.0,
                memPercent = percent(guest.mem, guest.maxMem),
                diskPercent = if (guest.maxDisk > 0) percent(guest.disk, guest.maxDisk) else null,
            )
        }

        val backupStores = cluster.storage
            .filter { it.content.orEmpty().contains("backup") }
            .distinctBy { it.node to it.name }
        for (store in backupStores) {
            try {
                backups += parseBackups(store.node, store.name, client.storageContent(store.node, store.name, "backup"))
            } catch (error: Exception) {
                problems += "Backups ${store.node}/${store.name}: ${error.message}"
            }
        }
        try {
            client.backupJobs()
        } catch (error: Exception) {
            problems += "Backup jobs: ${error.message}"
        }

        val tasks = try {
            client.clusterTasks(80)
        } catch (error: Exception) {
            problems += "Tasks: ${error.message}"
            emptyList()
        }
        val nowSeconds = now / 1000
        val failed = tasks.filter { task ->
            val status = task.status ?: task.exitStatus
            !task.running && status != null && status != "OK" && (task.endTime == null || nowSeconds - task.endTime <= 86_400)
        }.map { FailedTask(it.upid, it.node, it.type, it.id, it.status ?: it.exitStatus ?: "failed", it.endTime) }

        val expected = tasks.mapNotNull { task ->
            val stop = task.type in setOf("qmshutdown", "qmstop", "vzshutdown", "vzstop", "qmreboot", "vzreboot")
            val ok = task.ok || task.status == "OK"
            val recent = task.endTime == null || nowSeconds - (task.endTime ?: 0) <= 1_200
            if (stop && ok && recent) task.id?.toIntOrNull() else null
        }.toSet()

        val checks = config.monitors.filter { it.enabled && it.target.isNotBlank() }.map { monitor ->
            async { monitor to UptimeChecker.check(monitor, now) }
        }.awaitAll()

        val containers = if (config.dockerUrl.isBlank()) {
            emptyList()
        } else {
            try {
                DockerProbe.fetch(config.dockerUrl, config.dockerToken)
            } catch (error: Exception) {
                problems += "Docker: ${error.message}"
                emptyList()
            }
        }

        HealthSnapshot(nodes, guests, disks, smart, pools, backups, failed, checks, containers, expected, problems.distinct())
    }
}

data class PollOutcome(
    val state: MonitorState,
    val snapshot: HealthSnapshot,
    val opened: List<AlertRecord>,
    val recovered: List<AlertRecord>,
)
