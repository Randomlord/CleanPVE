package dev.pvesimple

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.pocketpve.core.api.LoginResult
import dev.pocketpve.core.api.ProxmoxAuth
import dev.pocketpve.core.api.ProxmoxClient
import dev.pocketpve.core.model.ClusterSnapshot
import dev.pocketpve.core.model.Guest
import dev.pocketpve.core.model.PowerAction
import dev.pocketpve.core.model.RrdPoint
import dev.pocketpve.core.model.availableActions
import dev.pocketpve.core.model.formatBytes
import dev.pocketpve.core.model.formatPercent
import dev.pocketpve.core.model.parseEndpoint
import dev.pocketpve.core.model.qualifiedUser
import dev.pocketpve.core.monitor.AlertEngine
import dev.pocketpve.core.monitor.FileMonitorStore
import dev.pocketpve.core.monitor.MonitorConfig
import dev.pocketpve.core.monitor.MonitorPoller
import dev.pocketpve.core.monitor.MonitorState
import dev.pocketpve.core.monitor.SERVICE_PRESETS
import dev.pocketpve.core.monitor.ServiceMonitor
import dev.pocketpve.core.monitor.Webhooks
import dev.pocketpve.core.monitor.backupAgeDays
import dev.pocketpve.core.monitor.latestBackupByGuest
import dev.pocketpve.core.tls.findUnpinned
import dev.pocketpve.core.tls.pinnedClient
import dev.pocketpve.core.tls.subjectLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.TrayIcon
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

private val Bg = Color(0xFF0A0A0A)
private val Surface = Color(0xFF161616)
private val Field = Color(0xFF1C1C1C)
private val Line = Color(0xFF2A2A2A)
private val TextMain = Color(0xFFF3F3F3)
private val Muted = Color(0xFFA3A3A3)
private val Danger = Color(0xFFF07178)
private val Ok = Color(0xFF8FDBB0)
private val Warn = Color(0xFFE6C37A)

@Serializable
private data class DesktopProfile(
    val host: String = "",
    val port: Int = 8006,
    val mode: String = "token",
    val identity: String = "",
    val realm: String = "pam",
    val fingerprint: String? = null,
    val caPem: String? = null,
)

private class DesktopSession(
    val profile: DesktopProfile,
    val client: ProxmoxClient,
)

fun main() = application {
    val state = rememberWindowState(width = 1280.dp, height = 840.dp)
    Window(onCloseRequest = ::exitApplication, title = "CleanPVE", state = state) {
        MaterialTheme(
            colorScheme = darkColorScheme(background = Bg, surface = Surface, primary = TextMain, onPrimary = Bg, onBackground = TextMain, onSurface = TextMain),
        ) {
            PveSimpleApp()
        }
    }
}

@Composable
private fun PveSimpleApp() {
    val dir = remember { File(System.getProperty("user.home"), ".cleanpve").apply { mkdirs() } }
    val store = remember { DesktopFiles(dir) }
    val monitorStore = remember { FileMonitorStore(File(dir, "monitor")) }
    var session by remember { mutableStateOf<DesktopSession?>(null) }
    var page by remember { mutableStateOf("Overview") }
    var cluster by remember { mutableStateOf<ClusterSnapshot?>(null) }
    var monitor by remember { mutableStateOf(monitorStore.loadState()) }
    var health by remember { mutableStateOf<dev.pocketpve.core.monitor.HealthSnapshot?>(null) }
    var config by remember { mutableStateOf(monitorStore.loadConfig()) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Guest?>(null) }
    var graph by remember { mutableStateOf<List<RrdPoint>>(emptyList()) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        val current = session ?: return
        scope.launch {
            try {
                val snap = withContext(Dispatchers.IO) { current.client.clusterSnapshot() }
                cluster = snap
                val outcome = withContext(Dispatchers.IO) { MonitorPoller(current.client).poll(config, monitor) }
                monitor = outcome.state
                health = outcome.snapshot
                monitorStore.saveState(outcome.state)
                outcome.opened.filter { !it.muted }.forEach { notify(it.title, it.detail) }
                outcome.recovered.filter { !it.muted }.forEach { notify("Recovered: ${it.title}", it.detail) }
                outcome.opened.forEach { alert ->
                    Webhooks.request(config.webhookKind, config.webhookUrl, alert, false)?.let { request ->
                        withContext(Dispatchers.IO) { runCatching { OkHttpClient().newCall(request).execute().close() } }
                    }
                }
                error = null
            } catch (failure: Exception) {
                error = failure.message
            }
        }
    }

    LaunchedEffect(session) {
        if (session == null) return@LaunchedEffect
        installTray()
        while (true) {
            refresh()
            delay(15_000)
        }
    }

    if (session == null) {
        ConnectPane(store) { session = it }
        return
    }

    Row(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.width(220.dp).fillMaxHeight().background(Surface).padding(16.dp)) {
            Text("CleanPVE", color = TextMain, fontSize = 20.sp)
            Text(session!!.profile.host, color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(18.dp))
            listOf("Overview", "Guests", "Alerts", "Services", "Storage", "Settings").forEach { item ->
                val on = page == item
                Text(
                    item,
                    color = if (on) Bg else Muted,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (on) TextMain else Color.Transparent).clickable { page = item }.padding(horizontal = 12.dp, vertical = 10.dp),
                )
                Spacer(Modifier.height(4.dp))
            }
            Spacer(Modifier.weight(1f))
            Text("Sign out", color = Muted, modifier = Modifier.clickable { session = null }.padding(8.dp))
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(24.dp)) {
            error?.let { Text(it, color = Danger, modifier = Modifier.padding(bottom = 12.dp)) }
            when (page) {
                "Overview" -> Overview(cluster)
                "Guests" -> Guests(cluster, selected, graph, onSelect = { guest ->
                    selected = guest
                    scope.launch {
                        graph = withContext(Dispatchers.IO) {
                            runCatching { session!!.client.guestRrd(guest.node, guest.kind.api, guest.vmid, "hour") }.getOrDefault(emptyList())
                        }
                    }
                }, onAction = { guest, action ->
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) { session!!.client.guestAction(guest.node, guest.kind.api, guest.vmid, action.api) }
                        }.onFailure { error = it.message }
                        refresh()
                    }
                })
                "Alerts" -> Alerts(monitor, config, onAck = { id ->
                    monitor = AlertEngine.acknowledge(monitor, id)
                    monitorStore.saveState(monitor)
                }, onSnooze = { id ->
                    monitor = AlertEngine.snooze(monitor, id, System.currentTimeMillis() + 3_600_000)
                    monitorStore.saveState(monitor)
                }, onConfig = {
                    config = it
                    monitorStore.saveConfig(it)
                })
                "Services" -> Services(config, monitor, onConfig = {
                    config = it
                    monitorStore.saveConfig(it)
                })
                "Storage" -> Storage(health, config)
                "Settings" -> SettingsPane(session!!.profile, config, onConfig = {
                    config = it
                    monitorStore.saveConfig(it)
                })
            }
        }
    }
}

@Composable
private fun ConnectPane(store: DesktopFiles, onReady: (DesktopSession) -> Unit) {
    var profile by remember { mutableStateOf(store.loadProfile()) }
    var secret by remember { mutableStateOf(store.loadSecret()) }
    var host by remember { mutableStateOf(profile.host.ifBlank { "192.168.4.41" }) }
    var port by remember { mutableStateOf(profile.port.toString()) }
    var mode by remember { mutableStateOf(profile.mode) }
    var identity by remember { mutableStateOf(profile.identity) }
    var message by remember { mutableStateOf<String?>(null) }
    var pin by remember { mutableStateOf<Pair<String, String>?>(null) }
    var otp by remember { mutableStateOf("") }
    var challenge by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun connect(fingerprint: String?) {
        scope.launch {
            message = "Connecting…"
            try {
                val endpoint = parseEndpoint(host, port.toIntOrNull() ?: 8006)
                val nextProfile = profile.copy(host = endpoint.host, port = endpoint.port, mode = mode, identity = identity.trim(), fingerprint = fingerprint ?: profile.fingerprint)
                val ssl = pinnedClient(nextProfile.fingerprint, nextProfile.caPem)
                val auth = AtomicReference<ProxmoxAuth>(ProxmoxAuth.None)
                val base = "https://${endpoint.host}:${endpoint.port}/api2/json/".toHttpUrl()
                val client = ProxmoxClient(ssl, base, auth)
                if (mode == "token") {
                    auth.set(ProxmoxAuth.Token(identity.trim(), secret))
                    withContext(Dispatchers.IO) { client.version() }
                } else {
                    val user = qualifiedUser(identity, nextProfile.realm)
                    val password = if (challenge != null) otp else secret
                    when (val result = withContext(Dispatchers.IO) { client.login(user, password, null, challenge) }) {
                        is LoginResult.NeedTfa -> {
                            challenge = result.challenge
                            message = "Enter the authenticator code."
                            return@launch
                        }
                        is LoginResult.Failed -> {
                            message = result.message
                            return@launch
                        }
                        is LoginResult.Success -> {
                            auth.set(ProxmoxAuth.Ticket(result.ticket, result.csrf, result.username))
                            withContext(Dispatchers.IO) { client.version() }
                        }
                    }
                }
                store.save(nextProfile, secret)
                onReady(DesktopSession(nextProfile, client))
            } catch (failure: Exception) {
                val unpinned = findUnpinned(failure)
                if (unpinned != null) pin = unpinned.fingerprint to subjectLabel(unpinned.subject)
                else message = failure.message
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Bg).padding(48.dp), verticalArrangement = Arrangement.Center) {
        Text("CleanPVE", color = TextMain, fontSize = 32.sp)
        Text("Connect to a Proxmox node. The certificate is pinned before any secret is sent.", color = Muted)
        Spacer(Modifier.height(20.dp))
        Field("Host", host) { host = it }
        Field("Port", port) { port = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("API token", mode == "token") { mode = "token" }
            Chip("Password", mode == "password") { mode = "password" }
        }
        Field(if (mode == "token") "Token ID" else "Username", identity) { identity = it }
        Field(if (mode == "token") "Secret" else "Password", secret) { secret = it }
        if (challenge != null) Field("Authenticator code", otp) { otp = it }
        message?.let { Text(it, color = Warn, modifier = Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(12.dp))
        Chip("Connect", true) { connect(profile.fingerprint) }
        pin?.let { (fingerprint, subject) ->
            Spacer(Modifier.height(16.dp))
            Card {
                Text("Trust this certificate?", color = TextMain)
                Text(subject, color = Muted)
                Text(fingerprint, color = TextMain)
                Chip("Trust fingerprint", true) {
                    profile = profile.copy(fingerprint = fingerprint)
                    pin = null
                    connect(fingerprint)
                }
            }
        }
    }
}

@Composable
private fun Overview(cluster: ClusterSnapshot?) {
    Text("Overview", color = TextMain, fontSize = 28.sp)
    if (cluster == null) {
        Text("Loading cluster…", color = Muted)
        return
    }
    Text(cluster.info.name ?: "Cluster", color = Muted)
    Spacer(Modifier.height(12.dp))
    cluster.nodes.forEach { node ->
        Card {
            Text(node.name, color = TextMain, fontSize = 18.sp)
            Text("${if (node.online) "online" else "offline"} · CPU ${formatPercent(node.cpu)} · RAM ${formatBytes(node.mem)} / ${formatBytes(node.maxMem)} · disk ${formatBytes(node.disk)}", color = Muted)
        }
        Spacer(Modifier.height(8.dp))
    }
    val running = cluster.guests.count { it.status == "running" }
    Text("$running of ${cluster.guests.size} guests running", color = Muted, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun Guests(
    cluster: ClusterSnapshot?,
    selected: Guest?,
    graph: List<RrdPoint>,
    onSelect: (Guest) -> Unit,
    onAction: (Guest, PowerAction) -> Unit,
) {
    var confirm by remember { mutableStateOf<Pair<Guest, PowerAction>?>(null) }
    var typed by remember { mutableStateOf("") }
    Text("Guests", color = TextMain, fontSize = 28.sp)
    cluster?.guests?.forEach { guest ->
        Card(Modifier.clickable { onSelect(guest) }) {
            Text("${guest.displayName}  ·  ${guest.kind.label} ${guest.vmid}", color = TextMain)
            Text("${guest.node} · ${guest.status} · CPU ${formatPercent(guest.cpu)} · RAM ${formatBytes(guest.mem)}", color = Muted)
            if (selected?.id == guest.id) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    availableActions(guest).forEach { action ->
                        Chip(action.label, action == PowerAction.START || action == PowerAction.RESUME) {
                            if (action.destructive) {
                                typed = ""
                                confirm = guest to action
                            } else onAction(guest, action)
                        }
                    }
                }
                val points = graph.mapNotNull { point -> point.cpu?.let { point.time to it * 100 } }
                if (points.size >= 2) Text("CPU last hour: " + points.takeLast(8).joinToString(" ") { "${it.second.toInt()}%" }, color = Muted)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    confirm?.let { (guest, action) ->
        Card {
            Text("${action.label} ${guest.displayName}?", color = TextMain)
            if (action == PowerAction.STOP) Field("Type ${guest.displayName} to confirm", typed) { typed = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Cancel", false) { confirm = null }
                if (action != PowerAction.STOP || typed == guest.displayName) {
                    Chip(action.label, true) {
                        onAction(guest, action)
                        confirm = null
                    }
                }
            }
        }
    }
}

@Composable
private fun Alerts(
    state: MonitorState,
    config: MonitorConfig,
    onAck: (String) -> Unit,
    onSnooze: (String) -> Unit,
    onConfig: (MonitorConfig) -> Unit,
) {
    Text("Alerts", color = TextMain, fontSize = 28.sp)
    val now = System.currentTimeMillis()
    if (state.alerts.isEmpty()) Text("No active alerts.", color = Muted)
    state.alerts.forEach { alert ->
        Card {
            Text("${alert.severity} · ${alert.title}", color = if (alert.severity == "critical") Danger else Warn)
            Text(alert.detail, color = Muted)
            val snoozed = alert.snoozedUntil
            if (snoozed != null && snoozed > now) Text("Snoozed", color = Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(if (alert.acknowledged) "Acknowledged" else "Acknowledge", false) { onAck(alert.id) }
                Chip("Snooze 1h", false) { onSnooze(alert.id) }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    Spacer(Modifier.height(12.dp))
    Text("Rules", color = TextMain, fontSize = 18.sp)
    config.rules.forEach { rule ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${rule.kind} · ${rule.severity} · ${rule.threshold}", color = Muted)
            Chip(if (rule.enabled) "On" else "Off", rule.enabled) {
                onConfig(config.copy(rules = config.rules.map { if (it.id == rule.id) it.copy(enabled = !it.enabled) else it }))
            }
        }
    }
    if (state.history.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        Text("History", color = TextMain, fontSize = 18.sp)
        state.history.take(20).forEach { alert ->
            Text("${alert.title} · ${alert.detail}", color = Muted, modifier = Modifier.padding(vertical = 2.dp))
        }
    }
}

@Composable
private fun Services(config: MonitorConfig, state: MonitorState, onConfig: (MonitorConfig) -> Unit) {
    var host by remember { mutableStateOf("192.168.4.") }
    Text("Services", color = TextMain, fontSize = 28.sp)
    Field("Host for presets", host) { host = it }
    config.monitors.forEach { monitor ->
        val last = state.checks[monitor.id]?.lastOrNull()
        Card {
            Text(monitor.name, color = TextMain)
            Text(monitor.target, color = Muted)
            Text(if (last == null) "Not checked" else if (last.up) "Up · ${last.latencyMs} ms" else "Down · ${last.detail}", color = if (last?.up == true) Ok else Danger)
        }
        Spacer(Modifier.height(8.dp))
    }
    SERVICE_PRESETS.forEach { preset ->
        Chip("Add ${preset.name}", false) {
            val target = "http://${host.trim()}:${preset.port}${preset.path}"
            onConfig(config.copy(monitors = config.monitors + ServiceMonitor(UUID.randomUUID().toString(), preset.name, preset.kind, target)))
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun Storage(snapshot: dev.pocketpve.core.monitor.HealthSnapshot?, config: MonitorConfig) {
    Text("Storage", color = TextMain, fontSize = 28.sp)
    Text("SMART, ZFS, and backups. Stale after ${config.backupStaleDays} days.", color = Muted)
    if (snapshot == null) {
        Text("Waiting for the first poll.", color = Muted)
        return
    }
    snapshot.problems.forEach { Text(it, color = Warn) }
    snapshot.pools.forEach { pool ->
        Card {
            Text("${pool.name} on ${pool.node}", color = TextMain)
            Text("${pool.health} · ${pool.usedPercent.toInt()}% used", color = if (pool.health == "ONLINE") Muted else Danger)
        }
        Spacer(Modifier.height(8.dp))
    }
    snapshot.disks.forEach { disk ->
        val smart = snapshot.smart.firstOrNull { it.node == disk.node && it.disk == disk.devPath }
        Card {
            Text("${disk.devPath} on ${disk.node}", color = TextMain)
            Text(listOfNotNull(disk.model, disk.health, disk.wearout?.let { "wear $it% left" }).joinToString(" · "), color = Muted)
            if (smart != null) Text("Reallocated ${smart.reallocated} · pending ${smart.pending} · uncorrectable ${smart.uncorrectable}", color = if (smart.badSectors > 0) Danger else Muted)
        }
        Spacer(Modifier.height(8.dp))
    }
    val latest = latestBackupByGuest(snapshot.backups)
    val now = System.currentTimeMillis() / 1000
    snapshot.guests.filter { !it.template }.forEach { guest ->
        val age = backupAgeDays(latest[guest.vmid], now)
        Text("${guest.name}: " + if (age == null) "no backup" else "backup ${"%.1f".format(age)} days ago", color = if (age == null || age > config.backupStaleDays) Warn else Muted)
    }
}

@Composable
private fun SettingsPane(profile: DesktopProfile, config: MonitorConfig, onConfig: (MonitorConfig) -> Unit) {
    var docker by remember { mutableStateOf(config.dockerUrl) }
    var webhook by remember { mutableStateOf(config.webhookUrl) }
    var days by remember { mutableStateOf(config.backupStaleDays.toString()) }
    Text("Settings", color = TextMain, fontSize = 28.sp)
    Text("${profile.host}:${profile.port} · ${profile.identity}", color = Muted)
    profile.fingerprint?.let { Text(it, color = Muted) }
    Spacer(Modifier.height(12.dp))
    Field("Backup stale after days", days) { days = it }
    Field("Optional Docker health URL", docker) { docker = it }
    Field("Webhook URL", webhook) { webhook = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("none", "ntfy", "discord", "json").forEach { kind ->
            Chip(kind, config.webhookKind == kind) { onConfig(config.copy(webhookKind = kind)) }
        }
    }
    Spacer(Modifier.height(8.dp))
    Chip("Save", true) {
        onConfig(config.copy(dockerUrl = docker.trim(), webhookUrl = webhook.trim(), backupStaleDays = days.toIntOrNull() ?: 7))
    }
    Spacer(Modifier.height(12.dp))
    Text("The console stays in the CleanPVE Android app. This desktop app covers cluster control, graphs, disks, services, and alerts.", color = Muted)
    Text("Secrets are stored in ~/.cleanpve, readable only by your user account.", color = Muted)
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    Column(Modifier.padding(vertical = 6.dp).width(520.dp)) {
        Text(label, color = Muted, fontSize = 12.sp)
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onChange,
            textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 15.sp),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Field).border(1.dp, Line, RoundedCornerShape(12.dp)).padding(12.dp),
        )
    }
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (on) Bg else TextMain,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) TextMain else Field).border(1.dp, Line, RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Surface).border(1.dp, Line, RoundedCornerShape(16.dp)).padding(14.dp)) {
        content()
    }
}

private class DesktopFiles(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    fun loadProfile(): DesktopProfile {
        val file = File(dir, "profile.json")
        if (!file.exists()) return DesktopProfile()
        return runCatching { json.decodeFromString(DesktopProfile.serializer(), file.readText()) }.getOrDefault(DesktopProfile())
    }
    fun loadSecret(): String = File(dir, "secret").takeIf { it.exists() }?.readText().orEmpty()
    fun save(profile: DesktopProfile, secret: String) {
        File(dir, "profile.json").writeText(json.encodeToString(DesktopProfile.serializer(), profile))
        val secretFile = File(dir, "secret")
        secretFile.writeText(secret)
        secretFile.setReadable(false, false)
        secretFile.setReadable(true, true)
        secretFile.setWritable(false, false)
        secretFile.setWritable(true, true)
    }
}

private var trayIcon: TrayIcon? = null

private fun installTray() {
    if (!SystemTray.isSupported() || trayIcon != null) return
    val image = Toolkit.getDefaultToolkit().createImage(ByteArray(0))
    val icon = TrayIcon(image, "CleanPVE")
    icon.isImageAutoSize = true
    runCatching {
        SystemTray.getSystemTray().add(icon)
        trayIcon = icon
    }
}

private fun notify(title: String, body: String) {
    val icon = trayIcon
    if (icon != null) {
        icon.displayMessage(title, body, TrayIcon.MessageType.WARNING)
    }
}
