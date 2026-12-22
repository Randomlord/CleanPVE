package dev.pocketpve.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pocketpve.core.monitor.AlertEngine
import dev.pocketpve.core.monitor.SERVICE_PRESETS
import dev.pocketpve.core.monitor.ServiceMonitor
import dev.pocketpve.core.monitor.backupAgeDays
import dev.pocketpve.core.model.formatBytes
import dev.pocketpve.data.LocalGraph
import dev.pocketpve.ui.theme.Ink
import dev.pocketpve.ui.theme.Mono
import kotlinx.coroutines.launch
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertsScreen(onTasks: () -> Unit) {
    val graph = LocalGraph.current
    val state by graph.monitor.state.collectAsStateWithLifecycle()
    val config by graph.monitor.config.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showRules by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    fun refresh() {
        scope.launch {
            refreshing = true
            runCatching { graph.monitor.poll() }
            refreshing = false
        }
    }
    LaunchedEffect(Unit) { refresh() }
    PullToRefreshBox(refreshing, ::refresh, Modifier.fillMaxSize().imePadding()) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Alerts", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium, color = Ink.text)
                Text(
                    if (state.lastPollAt == 0L) "Not checked yet." else "${state.alerts.count { it.visible(now) }} active",
                    color = Ink.secondary,
                )
                Row {
                    TextButton(onClick = { showHistory = !showHistory }) { Text(if (showHistory) "Active" else "History", color = Ink.focus) }
                    TextButton(onClick = { showRules = !showRules }) { Text(if (showRules) "Hide rules" else "Rules", color = Ink.focus) }
                    TextButton(onClick = onTasks) { Text("Tasks", color = Ink.focus) }
                }
                state.lastError?.let { NoteCard(it, Tone.Warn) }
            }
            if (showRules) {
                items(config.rules, key = { it.id }) { rule ->
                    SurfaceCard {
                        Text(rule.kind, color = Ink.text)
                        Text("${rule.severity} · threshold ${rule.threshold}", color = Ink.secondary)
                        Row {
                            TextButton(onClick = {
                                graph.monitor.saveConfig(config.copy(rules = config.rules.map {
                                    if (it.id == rule.id) it.copy(enabled = !it.enabled) else it
                                }))
                            }) { Text(if (rule.enabled) "Disable" else "Enable", color = Ink.focus) }
                            TextButton(onClick = {
                                graph.monitor.saveConfig(config.copy(rules = config.rules.map {
                                    if (it.id == rule.id) it.copy(muted = !it.muted) else it
                                }))
                            }) { Text(if (rule.muted) "Unmute" else "Mute", color = Ink.secondary) }
                        }
                    }
                }
                item {
                    PocketField("Backup stale after days", config.backupStaleDays.toString(), { value ->
                        value.toIntOrNull()?.let { graph.monitor.saveConfig(config.copy(backupStaleDays = it)) }
                    })
                    Spacer(Modifier.height(8.dp))
                    PocketField("Webhook URL", config.webhookUrl, { graph.monitor.saveConfig(config.copy(webhookUrl = it)) }, placeholder = "https://ntfy.sh/your-topic")
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("none", "ntfy", "discord", "json").forEach { kind ->
                            FilterPill(kind, config.webhookKind == kind) { graph.monitor.saveConfig(config.copy(webhookKind = kind)) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    FilterPill(if (config.backgroundAlerts) "Background checks on" else "Background checks off", config.backgroundAlerts) {
                        graph.monitor.saveConfig(config.copy(backgroundAlerts = !config.backgroundAlerts))
                    }
                }
            } else if (showHistory) {
                if (state.history.isEmpty()) item { EmptyText("No resolved alerts yet.") }
                items(state.history, key = { it.id + it.resolvedAt }) { alert ->
                    SurfaceCard {
                        Text(alert.title, color = Ink.text)
                        Text(alert.detail, color = Ink.secondary)
                    }
                }
            } else {
                val active = state.alerts.filter { it.active }
                if (active.isEmpty()) item { EmptyText("No active alerts.") }
                items(active, key = { it.id }) { alert ->
                    val tone = when (alert.severity) {
                        "critical" -> Tone.Danger
                        "warning" -> Tone.Warn
                        else -> Tone.Neutral
                    }
                    SurfaceCard {
                        Text(alert.severity.uppercase(), color = if (tone == Tone.Danger) Ink.danger else Ink.warn, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
                        Text(alert.title, color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                        Text(alert.detail, color = Ink.secondary)
                        if (alert.acknowledged) Text("Acknowledged", color = Ink.tertiary)
                        val snoozedUntil = alert.snoozedUntil
                        if (snoozedUntil != null && snoozedUntil > now) Text("Snoozed", color = Ink.tertiary)
                        Row {
                            TextButton(onClick = { graph.monitor.updateState { AlertEngine.acknowledge(it, alert.id) } }) { Text("Ack", color = Ink.focus) }
                            TextButton(onClick = { graph.monitor.updateState { AlertEngine.snooze(it, alert.id, now + 60 * 60 * 1000) } }) { Text("Snooze 1h", color = Ink.secondary) }
                            TextButton(onClick = { graph.monitor.updateState { AlertEngine.mute(it, alert.id, !alert.muted) } }) { Text(if (alert.muted) "Unmute" else "Mute", color = Ink.secondary) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServicesScreen() {
    val graph = LocalGraph.current
    val config by graph.monitor.config.collectAsStateWithLifecycle()
    val state by graph.monitor.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf("192.168.4.") }
    var docker by remember(config.dockerUrl) { mutableStateOf(config.dockerUrl) }
    fun refresh() {
        scope.launch {
            refreshing = true
            runCatching { graph.monitor.poll() }
            refreshing = false
        }
    }
    LaunchedEffect(Unit) { refresh() }
    PullToRefreshBox(refreshing, ::refresh, Modifier.fillMaxSize().imePadding()) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Services", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium, color = Ink.text)
                Text("HTTP and TCP checks. Presets fill the port; set the host for your LAN.", color = Ink.secondary)
                Spacer(Modifier.height(8.dp))
                PocketField("Host for presets", host, { host = it })
            }
            items(config.monitors, key = { it.id }) { monitor ->
                val samples = state.checks[monitor.id].orEmpty()
                val last = samples.lastOrNull()
                SurfaceCard {
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text(monitor.name, color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                            Text(monitor.target, color = Ink.tertiary, fontFamily = Mono)
                        }
                        Text(
                            when {
                                last == null -> "—"
                                last.up -> "up ${last.latencyMs} ms"
                                else -> "down"
                            },
                            color = if (last?.up == true) Ink.ok else Ink.danger,
                        )
                    }
                    if (samples.isNotEmpty()) {
                        Text(samples.takeLast(8).joinToString(" ") { if (it.up) "●" else "○" }, color = Ink.secondary)
                    }
                    TextButton(onClick = {
                        graph.monitor.saveConfig(config.copy(monitors = config.monitors.filter { it.id != monitor.id }))
                    }) { Text("Remove", color = Ink.danger) }
                }
            }
            item {
                SectionLabel("Add a preset")
                SERVICE_PRESETS.forEach { preset ->
                    TextButton(onClick = {
                        val target = "http://${host.trim().trimEnd('/')}:${preset.port}${preset.path}"
                        val monitor = ServiceMonitor(UUID.randomUUID().toString(), preset.name, preset.kind, target)
                        graph.monitor.saveConfig(config.copy(monitors = config.monitors + monitor))
                    }) { Text("${preset.name}  ·  ${preset.port}", color = Ink.text) }
                }
            }
            item {
                SectionLabel("Docker")
                PocketField("Optional Docker or health URL", docker, { docker = it }, placeholder = "Leave blank to hide")
                Spacer(Modifier.height(8.dp))
                GhostButton("Save Docker URL", {
                    graph.monitor.saveConfig(config.copy(dockerUrl = docker.trim()))
                }, Modifier.fillMaxWidth())
                val containers = graph.monitor.snapshot?.containers.orEmpty()
                if (config.dockerUrl.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    if (containers.isEmpty()) Text("No containers returned.", color = Ink.secondary)
                    containers.forEach { container ->
                        Text("${container.name} · ${container.status.ifBlank { container.state }}", color = Ink.secondary, modifier = Modifier.padding(vertical = 3.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DisksScreen() {
    val graph = LocalGraph.current
    val config by graph.monitor.config.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    fun refresh() {
        scope.launch {
            refreshing = true
            runCatching { graph.monitor.poll() }
            tick++
            refreshing = false
        }
    }
    LaunchedEffect(Unit) { refresh() }
    val snapshot = graph.monitor.snapshot
    PullToRefreshBox(refreshing, ::refresh, Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Disks", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium, color = Ink.text)
                Text("SMART, ZFS, and backup freshness. Stale after ${config.backupStaleDays} days.", color = Ink.secondary)
            }
            if (snapshot == null) item { EmptyText(if (refreshing) "Checking disks…" else "Pull to check disks, ZFS, and backups.") }
            snapshot?.problems?.forEach { problem -> item { NoteCard(problem, Tone.Warn) } }
            snapshot?.pools?.forEach { pool ->
                item {
                    SurfaceCard {
                        Text("${pool.name} · ${pool.node}", color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                        Text("${pool.health} · ${"%.0f".format(pool.usedPercent)}% used · ${formatBytes(pool.alloc)} / ${formatBytes(pool.size)}", color = if (pool.health == "ONLINE") Ink.secondary else Ink.danger)
                    }
                }
            }
            snapshot?.disks?.forEach { disk ->
                val smart = snapshot.smart.firstOrNull { it.node == disk.node && it.disk == disk.devPath }
                item {
                    SurfaceCard {
                        Text("${disk.devPath} · ${disk.node}", color = Ink.text)
                        Text(listOfNotNull(disk.model, disk.health, disk.wearout?.let { "wear $it%" }).joinToString(" · "), color = Ink.secondary)
                        if (smart != null) {
                            Text("Reallocated ${smart.reallocated} · pending ${smart.pending} · uncorrectable ${smart.uncorrectable}", color = if (smart.badSectors > 0) Ink.danger else Ink.tertiary)
                        }
                    }
                }
            }
            item { SectionLabel("Backups") }
            val latest = snapshot?.let { dev.pocketpve.core.monitor.latestBackupByGuest(it.backups) }.orEmpty()
            val now = System.currentTimeMillis() / 1000
            snapshot?.guests?.filter { !it.template }?.forEach { guest ->
                val age = backupAgeDays(latest[guest.vmid], now)
                item {
                    SurfaceCard {
                        Text(guest.name, color = Ink.text)
                        Text(
                            if (age == null) "No backup found" else "Last backup ${"%.1f".format(age)} days ago",
                            color = if (age == null || age > config.backupStaleDays) Ink.warn else Ink.secondary,
                        )
                    }
                }
            }
            // tick keeps the snapshot read after refresh; the hub stores it outside Compose state.
            item { Spacer(Modifier.height((tick % 1).dp)) }
        }
    }
}

