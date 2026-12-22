package dev.pocketpve.core.monitor

object AlertEngine {
    fun conditions(
        snapshot: HealthSnapshot,
        config: MonitorConfig,
        previousGuestStatus: Map<String, String>,
        seenFailedTasks: Set<String>,
        nowSeconds: Long,
    ): List<Condition> {
        val out = mutableListOf<Condition>()
        fun rule(kind: String) = config.rule(kind)?.takeIf { it.enabled }

        rule("node-cpu")?.let { r ->
            snapshot.nodes.filter { it.online }.forEach { node ->
                out += condition(r, "node-cpu:${node.name}", node.cpuPercent >= r.threshold, "${node.name} CPU", "${fmt(node.cpuPercent)}% used", node.name)
            }
        }
        rule("node-mem")?.let { r ->
            snapshot.nodes.filter { it.online }.forEach { node ->
                out += condition(r, "node-mem:${node.name}", node.memPercent >= r.threshold, "${node.name} memory", "${fmt(node.memPercent)}% used", node.name)
            }
        }
        rule("node-swap")?.let { r ->
            snapshot.nodes.filter { it.online }.forEach { node ->
                out += condition(r, "node-swap:${node.name}", node.swapPercent >= r.threshold, "${node.name} swap", "${fmt(node.swapPercent)}% used", node.name)
            }
        }
        rule("node-disk")?.let { r ->
            snapshot.nodes.filter { it.online }.forEach { node ->
                out += condition(r, "node-disk:${node.name}", node.diskPercent >= r.threshold, "${node.name} disk", "${fmt(node.diskPercent)}% used", node.name)
            }
        }
        rule("guest-cpu")?.let { r ->
            snapshot.guests.filter { it.status == "running" }.forEach { guest ->
                out += condition(r, "guest-cpu:${guest.id}", guest.cpuPercent >= r.threshold, "${guest.name} CPU", "${fmt(guest.cpuPercent)}% used", guest.id)
            }
        }
        rule("guest-mem")?.let { r ->
            snapshot.guests.filter { it.status == "running" }.forEach { guest ->
                out += condition(r, "guest-mem:${guest.id}", guest.memPercent >= r.threshold, "${guest.name} memory", "${fmt(guest.memPercent)}% used", guest.id)
            }
        }
        rule("guest-disk")?.let { r ->
            snapshot.guests.forEach { guest ->
                val disk = guest.diskPercent ?: return@forEach
                out += condition(r, "guest-disk:${guest.id}", disk >= r.threshold, "${guest.name} disk", "${fmt(disk)}% used", guest.id)
            }
        }
        rule("guest-stopped")?.let { r ->
            snapshot.guests.filter { !it.template }.forEach { guest ->
                val previous = previousGuestStatus[guest.id]
                val stopped = guest.status != "running" && guest.status != "paused"
                val unexpected = previous == "running" && stopped && guest.vmid !in snapshot.expectedStops
                out += condition(
                    r,
                    "guest-stopped:${guest.id}",
                    unexpected,
                    "${guest.name} stopped",
                    "${guest.name} (${guest.vmid}) went from running to ${guest.status} on ${guest.node}.",
                    guest.id,
                )
            }
        }
        rule("task-failed")?.let { r ->
            snapshot.failedTasks.forEach { task ->
                val recent = task.endTime == null || nowSeconds - task.endTime <= 86_400
                val firing = recent && task.upid !in seenFailedTasks
                out += condition(
                    r,
                    "task-failed:${task.upid}",
                    firing,
                    "Task failed",
                    "${task.type} ${task.id.orEmpty()} on ${task.node}: ${task.status}",
                    task.node,
                )
            }
        }
        rule("smart-health")?.let { r ->
            snapshot.disks.forEach { disk ->
                val health = disk.health?.uppercase().orEmpty()
                val bad = health.isNotEmpty() && health != "PASSED" && health != "OK" && health != "UNKNOWN"
                out += condition(r, "smart-health:${disk.node}:${disk.devPath}", bad, "${disk.node} ${disk.devPath}", "SMART health is ${disk.health}", disk.node)
            }
            snapshot.smart.forEach { report ->
                val health = report.health?.uppercase().orEmpty()
                val bad = health.isNotEmpty() && health != "PASSED" && health != "OK" && health != "UNKNOWN"
                out += condition(r, "smart-health:${report.node}:${report.disk}", bad, "${report.node} ${report.disk}", "SMART health is ${report.health}", report.node)
            }
        }
        rule("smart-sectors")?.let { r ->
            snapshot.smart.forEach { report ->
                out += condition(
                    r,
                    "smart-sectors:${report.node}:${report.disk}",
                    report.badSectors > r.threshold,
                    "${report.node} ${report.disk} sectors",
                    "Reallocated ${report.reallocated}, pending ${report.pending}, uncorrectable ${report.uncorrectable + report.reportedUncorrect}.",
                    report.node,
                )
            }
        }
        rule("smart-wear")?.let { r ->
            snapshot.disks.forEach { disk ->
                val wear = disk.wearout ?: return@forEach
                out += condition(
                    r,
                    "smart-wear:${disk.node}:${disk.devPath}",
                    wear <= r.threshold,
                    "${disk.node} ${disk.devPath} wear",
                    "Wearout remaining is $wear%.",
                    disk.node,
                )
            }
        }
        rule("zfs-health")?.let { r ->
            snapshot.pools.forEach { pool ->
                val bad = !pool.health.equals("ONLINE", ignoreCase = true)
                out += condition(r, "zfs-health:${pool.node}:${pool.name}", bad, "${pool.name} on ${pool.node}", "Pool health is ${pool.health}.", pool.node)
            }
        }
        rule("zfs-capacity")?.let { r ->
            snapshot.pools.forEach { pool ->
                out += condition(
                    r,
                    "zfs-capacity:${pool.node}:${pool.name}",
                    pool.usedPercent >= r.threshold,
                    "${pool.name} capacity",
                    "${fmt(pool.usedPercent)}% allocated on ${pool.node}.",
                    pool.node,
                )
            }
        }
        rule("backup-stale")?.let { r ->
            val latest = latestBackupByGuest(snapshot.backups)
            val days = config.backupStaleDays.toDouble().takeIf { it > 0 } ?: r.threshold
            snapshot.guests.filter { !it.template }.forEach { guest ->
                val age = backupAgeDays(latest[guest.vmid], nowSeconds)
                val stale = age == null || age > days
                val detail = if (age == null) "No backup found for ${guest.name} (${guest.vmid})." else "Last backup was ${fmt(age)} days ago."
                out += condition(r, "backup-stale:${guest.vmid}", stale, "${guest.name} backup", detail, guest.id)
            }
        }
        rule("service-down")?.let { r ->
            snapshot.checks.forEach { (monitor, sample) ->
                out += condition(
                    r,
                    "service-down:${monitor.id}",
                    monitor.enabled && !sample.up,
                    "${monitor.name} is down",
                    sample.detail,
                    monitor.id,
                )
            }
        }
        rule("docker-unhealthy")?.let { r ->
            snapshot.containers.forEach { container ->
                val bad = container.health.equals("unhealthy", true) || container.state.equals("dead", true)
                out += condition(r, "docker:${container.name}", bad, "${container.name} container", container.status.ifBlank { container.state }, container.name)
            }
        }
        snapshot.problems.forEachIndexed { index, problem ->
            out += Condition("collect:$index", "collect", "info", "Monitor check", problem, "cluster", true)
        }
        return out.distinctBy { it.key }
    }

    fun reconcile(previous: MonitorState, conditions: List<Condition>, rules: List<AlertRule>, now: Long): ReconcileResult {
        val mutedRules = rules.filter { it.muted }.map { it.id }.toSet()
        val firing = conditions.filter { it.firing }.associateBy { it.key }
        val active = previous.alerts.associateBy { it.id }.toMutableMap()
        val history = previous.history.toMutableList()
        val opened = mutableListOf<AlertRecord>()
        val recovered = mutableListOf<AlertRecord>()

        for (condition in firing.values) {
            val existing = active[condition.key]
            if (existing == null) {
                val record = AlertRecord(
                    id = condition.key,
                    ruleId = condition.ruleId,
                    severity = condition.severity,
                    title = condition.title,
                    detail = condition.detail,
                    source = condition.source,
                    openedAt = now,
                    updatedAt = now,
                    muted = condition.ruleId in mutedRules,
                )
                active[condition.key] = record
                opened += record
            } else {
                active[condition.key] = existing.copy(
                    detail = condition.detail,
                    title = condition.title,
                    severity = condition.severity,
                    updatedAt = now,
                    muted = existing.muted || condition.ruleId in mutedRules,
                )
            }
        }

        val still = firing.keys
        val resolved = active.values.filter { it.id !in still && !it.id.startsWith("task-failed:") }
        // Failed-task alerts stay until acknowledged, even after the task leaves the recent window.
        for (alert in resolved) {
            val done = alert.copy(resolvedAt = now, updatedAt = now)
            active.remove(alert.id)
            history.add(0, done)
            recovered += done
        }
        val acknowledgedTasks = active.values.filter { it.id.startsWith("task-failed:") && it.acknowledged && it.id !in still }
        for (alert in acknowledgedTasks) {
            val done = alert.copy(resolvedAt = now, updatedAt = now)
            active.remove(alert.id)
            history.add(0, done)
        }

        val next = previous.copy(
            alerts = active.values.sortedWith(compareBy<AlertRecord> { severityRank(it.severity) }.thenByDescending { it.openedAt }),
            history = history.take(200),
            lastPollAt = now,
        )
        return ReconcileResult(next, opened, recovered)
    }

    fun acknowledge(state: MonitorState, id: String): MonitorState =
        state.copy(alerts = state.alerts.map { if (it.id == id) it.copy(acknowledged = true) else it })

    fun snooze(state: MonitorState, id: String, until: Long): MonitorState =
        state.copy(alerts = state.alerts.map { if (it.id == id) it.copy(snoozedUntil = until) else it })

    fun mute(state: MonitorState, id: String, muted: Boolean): MonitorState =
        state.copy(alerts = state.alerts.map { if (it.id == id) it.copy(muted = muted) else it })

    private fun condition(
        rule: AlertRule,
        key: String,
        firing: Boolean,
        title: String,
        detail: String,
        source: String,
    ) = Condition(key, rule.id, rule.severity, title, detail, source, firing)

    private fun severityRank(severity: String) = when (severity) {
        "critical" -> 0
        "warning" -> 1
        else -> 2
    }

    private fun fmt(value: Double): String = if (value >= 10) value.toInt().toString() else String.format(java.util.Locale.US, "%.1f", value)
}

data class ReconcileResult(
    val state: MonitorState,
    val opened: List<AlertRecord>,
    val recovered: List<AlertRecord>,
)

fun monitorTransition(previousUp: Boolean?, up: Boolean): String? = when {
    previousUp == null && !up -> "down"
    previousUp == true && !up -> "down"
    previousUp == false && up -> "recovered"
    else -> null
}
