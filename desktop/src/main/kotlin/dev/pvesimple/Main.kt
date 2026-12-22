package dev.pvesimple

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import dev.pocketpve.core.model.TaskInfo
import dev.pocketpve.core.model.parseEndpoint
import dev.pocketpve.core.model.pickBackupStorage
import dev.pocketpve.core.model.pickGuestIp
import dev.pocketpve.core.model.qualifiedUser
import dev.pocketpve.core.monitor.AlertEngine
import dev.pocketpve.core.monitor.CustomWebLink
import dev.pocketpve.core.monitor.DiscoveredWebUi
import dev.pocketpve.core.monitor.DockerProbe
import dev.pocketpve.core.monitor.FileMonitorStore
import dev.pocketpve.core.monitor.MonitorConfig
import dev.pocketpve.core.monitor.MonitorPoller
import dev.pocketpve.core.monitor.MonitorState
import dev.pocketpve.core.monitor.SERVICE_PRESETS
import dev.pocketpve.core.monitor.ServiceMonitor
import dev.pocketpve.core.monitor.WebUiProbe
import dev.pocketpve.core.monitor.Webhooks
import dev.pocketpve.core.monitor.mergeWebUis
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
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

@Serializable
internal data class DesktopProfile(
    val host: String = "",
    val port: Int = 8006,
    val mode: String = "token",
    val identity: String = "",
    val realm: String = "pam",
    val fingerprint: String? = null,
    val caPem: String? = null,
)

internal class DesktopSession(
    val profile: DesktopProfile,
    val client: ProxmoxClient,
)

private val demo = System.getenv("CLEANPVE_DEMO") == "1"
private val demoPhone = System.getenv("CLEANPVE_DEMO_PHONE") == "1"
private val demoPage = System.getenv("CLEANPVE_DEMO_PAGE") ?: "Cluster"

fun main() = application {
    val phone = demo && demoPhone
    val state = rememberWindowState(width = if (phone) 412.dp else 1280.dp, height = if (phone) 860.dp else 840.dp)
    Window(onCloseRequest = ::exitApplication, title = "CleanPVE", state = state) {
        MaterialTheme(
            colorScheme = darkColorScheme(background = Bg, surface = Surface, primary = TextMain, onPrimary = Bg, onBackground = TextMain, onSurface = TextMain),
        ) {
            if (phone) PhonePreview() else PveSimpleApp()
        }
    }
}

@Composable
private fun PveSimpleApp() {
    val dir = remember { File(System.getProperty("user.home"), ".cleanpve").apply { mkdirs() } }
    val store = remember { DesktopFiles(dir) }
    val monitorStore = remember { FileMonitorStore(File(dir, "monitor")) }
    var session by remember { mutableStateOf<DesktopSession?>(null) }
    var page by remember { mutableStateOf(if (demo) demoPage else "Cluster") }
    var cluster by remember { mutableStateOf(if (demo) DemoData.snapshot else null) }
    var monitor by remember { mutableStateOf(if (demo) DemoData.monitor else monitorStore.loadState()) }
    var health by remember { mutableStateOf(if (demo) DemoData.health else null) }
    var config by remember { mutableStateOf(monitorStore.loadConfig()) }
    var error by remember { mutableStateOf<String?>(null) }
    var extras by remember { mutableStateOf(if (demo) demoExtras() else emptyMap()) }
    var tasks by remember { mutableStateOf(if (demo) DemoData.tasks else emptyList()) }
    var shell by remember { mutableStateOf<DesktopShell?>(null) }
    val scope = rememberCoroutineScope()

    fun discover(snap: ClusterSnapshot, current: DesktopSession?) {
        if (demo || current == null) return
        scope.launch {
            val next = extras.toMutableMap()
            snap.guests.filter { it.status == "running" && !it.template }.forEach { guest ->
                val ips = withContext(Dispatchers.IO) {
                    runCatching { current.client.guestIps(guest.node, guest.kind.api, guest.vmid) }.getOrDefault(emptyList())
                }
                val ip = pickGuestIp(ips)
                val custom = config.customLinks.filter { it.guestId == guest.id }.map {
                    DiscoveredWebUi(it.name, it.url, 0, true, custom = true)
                }
                val web = if (ip == null) custom else withContext(Dispatchers.IO) {
                    mergeWebUis(WebUiProbe.discover(ip), custom, config.hiddenFor(guest.id))
                }
                val dockerUrl = config.dockerUrlFor(guest.id, guest.node)
                val docker = if (dockerUrl.isBlank()) emptyList() else withContext(Dispatchers.IO) {
                    runCatching { DockerProbe.fetch(dockerUrl, config.dockerToken) }.getOrDefault(emptyList())
                }
                next[guest.id] = ServiceExtras(ip, web, docker, next[guest.id]?.backupStatus)
            }
            extras = next
        }
    }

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
                tasks = withContext(Dispatchers.IO) { runCatching { current.client.clusterTasks(40) }.getOrDefault(emptyList()) }
                outcome.opened.filter { !it.muted }.forEach { DesktopAlerts.notify(it.title, it.detail) }
                outcome.recovered.filter { !it.muted }.forEach { DesktopAlerts.notify("Recovered: ${it.title}", it.detail) }
                outcome.opened.forEach { alert ->
                    Webhooks.request(config.webhookKind, config.webhookUrl, alert, false)?.let { request ->
                        withContext(Dispatchers.IO) { runCatching { OkHttpClient().newCall(request).execute().close() } }
                    }
                }
                error = outcome.snapshot.problems.firstOrNull { it.startsWith("Tasks:") }
                discover(snap, current)
            } catch (failure: Exception) {
                error = failure.message
            }
        }
    }

    LaunchedEffect(session, demo) {
        if (demo) return@LaunchedEffect
        if (session == null) return@LaunchedEffect
        DesktopAlerts.installTray()
        while (true) {
            refresh()
            delay(15_000)
        }
    }

    if (!demo && session == null) {
        ConnectPane(store) { session = it }
        return
    }

    Row(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.width(220.dp).fillMaxHeight().background(Surface).padding(16.dp)) {
            Text("CleanPVE", color = TextMain, fontSize = 20.sp)
            Text(if (demo) "demo cluster" else session!!.profile.host, color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(18.dp))
            listOf("Cluster", "Services", "Storage", "Alerts", "Settings").forEach { item ->
                val on = page == item
                Text(
                    item,
                    color = if (on) Bg else Muted,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (on) TextMain else Color.Transparent).clickable { page = item }.padding(horizontal = 12.dp, vertical = 10.dp),
                )
                Spacer(Modifier.height(4.dp))
            }
            Spacer(Modifier.weight(1f))
            if (!demo) Text("Sign out", color = Muted, modifier = Modifier.clickable { session = null }.padding(8.dp))
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(24.dp)) {
            error?.let { Text(it, color = Danger, modifier = Modifier.padding(bottom = 12.dp)) }
            shell?.let { live ->
                ShellPane(live) {
                    live.close()
                    shell = null
                }
                Spacer(Modifier.height(12.dp))
            }
            Crossfade(page, label = "page") { current ->
                Column {
                when (current) {
                    "Cluster" -> ClusterPane(cluster, monitor.alerts, tasks)
                    "Services" -> ServicesPane(
                        cluster = cluster,
                        extras = extras,
                        onAction = { guest, action ->
                            if (demo) return@ServicesPane
                            scope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) { session!!.client.guestAction(guest.node, guest.kind.api, guest.vmid, action.api) }
                                }.onFailure { error = it.message }
                                refresh()
                            }
                        },
                        onBackup = { guest ->
                            if (demo) {
                                extras = extras + (guest.id to (extras[guest.id] ?: ServiceExtras()).copy(backupStatus = "Backup queued · snapshot · zstd"))
                                return@ServicesPane
                            }
                            scope.launch {
                                val snap = cluster ?: return@launch
                                val storage = pickBackupStorage(snap.storage, guest.node, config.backupStorage)
                                if (storage == null) {
                                    error = "No backup-capable storage on ${guest.node}."
                                    return@launch
                                }
                                extras = extras + (guest.id to (extras[guest.id] ?: ServiceExtras()).copy(backupStatus = "Starting backup to ${storage.name}…"))
                                runCatching {
                                    val upid = withContext(Dispatchers.IO) { session!!.client.backupGuest(guest.node, guest.vmid, storage.name) }
                                    extras = extras + (guest.id to (extras[guest.id] ?: ServiceExtras()).copy(backupStatus = "Backup running · $upid"))
                                    repeat(40) {
                                        delay(1500)
                                        val state = withContext(Dispatchers.IO) { session!!.client.taskStatus(guest.node, upid) }
                                        if (!state.running) {
                                            extras = extras + (guest.id to (extras[guest.id] ?: ServiceExtras()).copy(backupStatus = if (state.success) "Backup finished" else "Backup failed: ${state.exitStatus}"))
                                            return@runCatching
                                        }
                                    }
                                }.onFailure { error = it.message }
                            }
                        },
                        onShell = { guest ->
                            if (demo) {
                                extras = extras + (guest.id to (extras[guest.id] ?: ServiceExtras()).copy(backupStatus = "Shell opens against a live node."))
                                return@ServicesPane
                            }
                            val live = DesktopShell(session!!.client, guest)
                            live.connect(scope)
                            shell = live
                        },
                        onAddLink = { guest, name, url ->
                            config = config.copy(customLinks = config.customLinks + CustomWebLink(guest.id, name, url))
                            if (!demo) monitorStore.saveConfig(config)
                            extras = extras + (guest.id to (extras[guest.id] ?: ServiceExtras()).copy(web = (extras[guest.id]?.web.orEmpty() + DiscoveredWebUi(name, url, 0, true, true))))
                        },
                        onHideLink = { guest, url ->
                            config = config.copy(hiddenLinks = config.hiddenLinks + "${guest.id}|$url")
                            if (!demo) monitorStore.saveConfig(config)
                            extras = extras + (guest.id to (extras[guest.id] ?: ServiceExtras()).copy(web = extras[guest.id]?.web.orEmpty().filter { it.url != url }))
                        },
                    )
                    "Storage" -> StoragePane(cluster, health, config)
                    "Alerts" -> AlertsPane(monitor, config, tasks, onAck = { id ->
                        monitor = AlertEngine.acknowledge(monitor, id)
                        if (!demo) monitorStore.saveState(monitor)
                    }, onSnooze = { id ->
                        monitor = AlertEngine.snooze(monitor, id, System.currentTimeMillis() + 3_600_000)
                        if (!demo) monitorStore.saveState(monitor)
                    }, onConfig = {
                        config = it
                        if (!demo) monitorStore.saveConfig(it)
                    })
                    "Settings" -> SettingsPane(
                        profile = if (demo) DesktopProfile(host = "192.168.4.41", identity = "cleanpve@pam!desktop") else session!!.profile,
                        cluster = cluster,
                        config = config,
                        onConfig = {
                            config = it
                            if (!demo) monitorStore.saveConfig(it)
                        },
                    )
                }
                }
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
private fun AlertsPane(
    state: MonitorState,
    config: MonitorConfig,
    tasks: List<TaskInfo>,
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
    Text("Recent cluster tasks", color = TextMain, fontSize = 18.sp)
    if (tasks.isEmpty()) Text("No recent tasks.", color = Muted)
    tasks.take(12).forEach { task ->
        Text("${task.type} ${task.id.orEmpty()} · ${task.node} · ${task.status ?: "running"}", color = Muted, modifier = Modifier.padding(vertical = 2.dp))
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
    Spacer(Modifier.height(12.dp))
    Text("Service checks", color = TextMain, fontSize = 18.sp)
    var host by remember { mutableStateOf("192.168.4.") }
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
private fun SettingsPane(profile: DesktopProfile, cluster: ClusterSnapshot?, config: MonitorConfig, onConfig: (MonitorConfig) -> Unit) {
    var docker by remember { mutableStateOf(config.dockerUrl) }
    var webhook by remember { mutableStateOf(config.webhookUrl) }
    var days by remember { mutableStateOf(config.backupStaleDays.toString()) }
    var backup by remember { mutableStateOf(config.backupStorage) }
    Text("Settings", color = TextMain, fontSize = 28.sp)
    Text("${profile.host}:${profile.port} · ${profile.identity}", color = Muted)
    profile.fingerprint?.let { Text(it, color = Muted) }
    Spacer(Modifier.height(12.dp))
    Field("Default backup storage", backup) { backup = it }
    cluster?.storage?.filter { it.content.orEmpty().contains("backup") }?.map { it.name }?.distinct()?.forEach { name ->
        Chip(name, backup == name) { backup = name }
        Spacer(Modifier.height(4.dp))
    }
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
        onConfig(config.copy(dockerUrl = docker.trim(), webhookUrl = webhook.trim(), backupStaleDays = days.toIntOrNull() ?: 7, backupStorage = backup.trim()))
    }
    Spacer(Modifier.height(12.dp))
    Text("Open Shell uses Proxmox termproxy. One-click Backup uses snapshot mode and zstd.", color = Muted)
    Text("Secrets are stored in ~/.cleanpve, readable only by your user account.", color = Muted)
}

private fun demoExtras(): Map<String, ServiceExtras> = DemoData.snapshot.guests.associate { guest ->
    guest.id to ServiceExtras(
        ip = DemoData.ips[guest.id],
        web = DemoData.web[guest.id].orEmpty(),
        docker = if (guest.name == "arr") DemoData.health.containers else emptyList(),
        backupStatus = if (guest.name == "arr") "Backup finished · snapshot · zstd" else null,
    )
}

internal class DesktopFiles(private val dir: File) {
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
