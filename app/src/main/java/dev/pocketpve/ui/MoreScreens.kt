package dev.pocketpve.ui

import android.annotation.SuppressLint
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dev.pocketpve.core.api.LoginResult
import dev.pocketpve.core.api.ProxmoxAuth
import dev.pocketpve.core.model.GuestConfig
import dev.pocketpve.core.model.PowerAction
import dev.pocketpve.core.model.RrdPoint
import dev.pocketpve.core.model.availableActions
import dev.pocketpve.core.model.formatBytes
import dev.pocketpve.core.model.formatPercent
import dev.pocketpve.core.model.formatUptime
import dev.pocketpve.core.model.memoryFraction
import dev.pocketpve.core.model.validSnapshotName
import dev.pocketpve.data.LocalGraph
import dev.pocketpve.data.explainFailure
import dev.pocketpve.ui.theme.Ink
import dev.pocketpve.ui.theme.Mono
import dev.pocketpve.core.ws.ConsoleRelay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val stampFormat = DateTimeFormatter.ofPattern("MMM d, HH:mm")
private fun stamp(seconds: Long) = stampFormat.format(Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuestScreen(kind: String, node: String, vmid: Int, onBack: () -> Unit, onConsole: (String) -> Unit) {
    val graph = LocalGraph.current
    val session by graph.session.state.collectAsStateWithLifecycle()
    val vm = graphModel(key = "$kind:$node:$vmid") { GuestViewModel(it, kind, node, vmid) }
    val state by vm.state.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var confirm by remember { mutableStateOf<PowerAction?>(null) }
    var snapName by remember { mutableStateOf("") }
    var snapNote by remember { mutableStateOf("") }
    var vmstate by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var pendingSnap by remember { mutableStateOf<Pair<String, String>?>(null) }
    AutoRefresh(vm::start, vm::stop)
    LaunchedEffect(vm) { vm.events.collect { snack.showSnackbar(it) } }
    val guest = state.guest
    val actions = guest?.let { availableActions(it) }.orEmpty()
    val favorite = session?.profile?.favorites?.contains("$kind:$node:$vmid") == true
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().fullScreenSafeInsets()) {
        PullToRefreshBox(state.refreshing, vm::pull, Modifier.fillMaxSize()) {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back", tint = Ink.text) }
                        Column(Modifier.weight(1f)) {
                            Text(guest?.displayName ?: "$kind $vmid", style = androidx.compose.material3.MaterialTheme.typography.headlineSmall, color = Ink.text)
                            Text("$node · $kind $vmid", color = Ink.secondary, fontFamily = Mono)
                        }
                        IconButton(onClick = vm::toggleFavorite) {
                            Icon(if (favorite) Icons.Outlined.Star else Icons.Outlined.StarBorder, "Favorite", tint = Ink.text)
                        }
                    }
                    guest?.let {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusPill(it.status)
                            Text(formatUptime(it.uptime), color = Ink.tertiary)
                            state.pending?.let { label -> Text(label, color = Ink.focus) }
                        }
                    }
                }
                state.error?.let { message -> item { NoteCard(message, Tone.Danger) } }
                if (state.loading) {
                    item { Skeleton(180) }
                }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Action(Icons.Outlined.PlayArrow, "Start", PowerAction.START in actions) { vm.run(PowerAction.START) }
                        Action(Icons.Outlined.PowerSettingsNew, "Shut down", PowerAction.SHUTDOWN in actions) { confirm = PowerAction.SHUTDOWN }
                        Action(Icons.Outlined.Stop, "Force stop", PowerAction.STOP in actions, true) { confirm = PowerAction.STOP }
                        Action(Icons.Outlined.RestartAlt, "Reboot", PowerAction.REBOOT in actions) { confirm = PowerAction.REBOOT }
                        Action(Icons.Outlined.Pause, "Suspend", PowerAction.SUSPEND in actions) { confirm = PowerAction.SUSPEND }
                        Action(Icons.Outlined.PlayArrow, "Resume", PowerAction.RESUME in actions) { vm.run(PowerAction.RESUME) }
                        Action(Icons.Outlined.PlayArrow, "Backup", guest?.template != true) { vm.backup() }
                        if (kind != "node") {
                            Action(Icons.Outlined.Terminal, "Console", true) {
                                onConsole(if (kind == "lxc") "term" else "vnc")
                            }
                            if (guest?.status == "running") {
                                Action(Icons.Outlined.Terminal, "Open Shell", true) { onConsole("term") }
                            }
                        }
                    }
                }
                state.config?.let { config ->
                    if (!config.vncAvailable || config.hasPciPassthrough) {
                        item {
                            NoteCard(
                                if (!config.vncAvailable) {
                                    "This VM has no VNC display (vga is ${config.vga ?: "unset"}). GPU passthrough guests often set vga to none, so the console will be blank."
                                } else {
                                    "This guest has a passthrough device. The VNC console still shows the virtual display, if one is configured."
                                },
                                Tone.Warn,
                            )
                        }
                    }
                }
                item {
                    SectionLabel("Performance")
                    Segmented(listOf("hour" to "Hour", "day" to "Day", "week" to "Week"), state.timeframe, vm::timeframe)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("cpu" to "CPU", "mem" to "Memory", "net" to "Network", "disk" to "Disk").forEach { (id, label) ->
                            FilterPill(label, state.metric == id) { vm.metric(id) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    SurfaceCard {
                        if (series(state.rrd, state.metric).size < 2) {
                            Text("No samples yet. Metrics show up after the guest has been running.", color = Ink.secondary)
                        } else {
                            Sparkline(series(state.rrd, state.metric), if (state.metric == "mem") Ink.ram else Ink.cpu)
                        }
                    }
                }
                state.config?.let { config ->
                    item {
                        SectionLabel("Configuration")
                        SurfaceCard {
                            config.vcpus?.let { Line("vCPUs", it.toString()) }
                            config.memoryMb?.let { Line("Memory", "${it} MB") }
                            config.cpu?.let { Line("CPU", it) }
                            config.bios?.let { Line("BIOS", it) }
                            config.machine?.let { Line("Machine", it) }
                            config.vga?.let { Line("VGA", it) }
                            config.ostype?.let { Line("OS type", it) }
                            config.boot?.let { Line("Boot", it) }
                            Line("Start on boot", if (config.onboot) "Yes" else "No")
                            config.unprivileged?.let { Line("Unprivileged", if (it) "Yes" else "No") }
                            if (config.disks.isNotEmpty()) Line("Disks", config.disks.joinToString("\n") { "${it.key}: ${it.value}" })
                            if (config.nics.isNotEmpty()) Line("NICs", config.nics.joinToString("\n") { "${it.key}: ${it.value}" })
                            if (config.passthrough.isNotEmpty()) Line("Passthrough", config.passthrough.joinToString("\n") { "${it.key}: ${it.value}" })
                        }
                    }
                }
                item {
                    SectionLabel("Snapshots")
                    state.snapshots.forEach { snap ->
                        SurfaceCard {
                            Text(snap.name, color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                            snap.snapTime?.let { Text(stamp(it), color = Ink.tertiary) }
                            snap.description?.takeIf { it.isNotBlank() }?.let { Text(it, color = Ink.secondary) }
                            if (!snap.current) {
                                Row {
                                    TextButton("Roll back") { pendingSnap = snap.name to "rollback" }
                                    TextButton("Delete", Ink.danger) { pendingSnap = snap.name to "delete" }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    if (!creating) {
                        GhostButton("New snapshot", { creating = true })
                    } else {
                        PocketField("Name", snapName, { snapName = it }, placeholder = "before-upgrade")
                        Spacer(Modifier.height(8.dp))
                        PocketField("Note", snapNote, { snapNote = it })
                        if (kind == "qemu" && guest?.status == "running") {
                            FilterPill(if (vmstate) "Include RAM" else "Disk only", vmstate) { vmstate = !vmstate }
                        }
                        Spacer(Modifier.height(8.dp))
                        PrimaryButton("Create snapshot", {
                            if (!validSnapshotName(snapName)) {
                                Toast.makeText(graph.appContext, "Use a short name: letters, numbers, _ or -", Toast.LENGTH_SHORT).show()
                            } else {
                                vm.createSnapshot(snapName, snapNote, vmstate)
                                creating = false
                                snapName = ""
                                snapNote = ""
                            }
                        })
                    }
                }
                if (state.tasks.isNotEmpty()) {
                    item {
                        SectionLabel("Recent tasks")
                        state.tasks.forEach { task ->
                            SurfaceCard(onClick = { vm.openLog(task) }) {
                                Text("${task.type} ${task.id.orEmpty()}", color = Ink.text)
                                Text(task.status ?: if (task.running) "running" else "", color = if (task.ok) Ink.ok else Ink.secondary)
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
    }
    confirm?.let { action ->
        ConfirmDialog(
            title = "${action.label} ${guest?.displayName ?: vmid}?",
            body = if (action == PowerAction.STOP) "Force stop is like pulling the power cord." else "This will ${action.label.lowercase()} the guest.",
            confirm = action.label,
            danger = true,
            match = if (action == PowerAction.STOP) guest?.displayName else null,
            onConfirm = { vm.run(action); confirm = null },
            onDismiss = { confirm = null },
        )
    }
    pendingSnap?.let { (name, op) ->
        ConfirmDialog(
            title = if (op == "delete") "Delete $name?" else "Roll back to $name?",
            body = if (op == "delete") "The snapshot will be removed." else "The guest returns to this snapshot. Changes since then are lost.",
            confirm = if (op == "delete") "Delete" else "Roll back",
            danger = true,
            onConfirm = {
                if (op == "delete") vm.deleteSnapshot(name) else vm.rollback(name)
                pendingSnap = null
            },
            onDismiss = { pendingSnap = null },
        )
    }
    state.log?.let { log ->
        ModalBottomSheet(onDismissRequest = vm::dismissLog, containerColor = Ink.surface) {
            Text(
                log,
                color = Ink.text,
                fontFamily = Mono,
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Action(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    danger: Boolean = false,
    onClick: () -> Unit,
) = IconAction(icon, label, enabled, danger, onClick)

@Composable
private fun Line(label: String, value: String) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(label, color = Ink.tertiary, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
        Text(value, color = Ink.text, fontFamily = if (value.contains('\n') || value.contains(':')) Mono else androidx.compose.ui.text.font.FontFamily.Default)
    }
}

@Composable
private fun TextButton(label: String, color: androidx.compose.ui.graphics.Color = Ink.focus, onClick: () -> Unit) {
    androidx.compose.material3.TextButton(onClick = onClick) { Text(label, color = color) }
}

private fun series(points: List<RrdPoint>, metric: String): List<Pair<Long, Double>> = points.mapNotNull { point ->
    val value = when (metric) {
        "cpu" -> point.cpu?.times(100) ?: point.load?.times(100)
        "mem" -> {
            val used = point.mem ?: point.memUsed
            val total = point.maxMem ?: point.memTotal
            if (used != null && total != null && total > 0) used / total * 100 else used
        }
        "net" -> point.netIn
        "disk" -> point.diskRead ?: point.rootUsed
        else -> null
    }
    value?.let { point.time to it }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodesScreen(onNode: (String) -> Unit) {
    val vm = graphModel { NodesViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    AutoRefresh(vm::start, vm::stop)
    PullToRefreshBox(state.refreshing, vm::pull, Modifier.fillMaxSize().fullScreenSafeInsets()) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("Nodes", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium, color = Ink.text)
                state.info?.name?.let { Text(it, color = Ink.secondary) }
                if (state.info?.quorate == false) {
                    Spacer(Modifier.height(8.dp))
                    NoteCard("No quorum.", Tone.Danger)
                }
            }
            state.error?.let { item { NoteCard(it, Tone.Danger) } }
            if (state.loading) items(3) { Skeleton(96) }
            items(state.nodes, key = { it.name }) { node ->
                SurfaceCard(onClick = { onNode(node.name) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(node.name, color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                            Text(node.ip ?: if (node.online) "online" else "offline", color = Ink.secondary)
                        }
                        StatusPill(if (node.online) "online" else "offline")
                    }
                    Spacer(Modifier.height(8.dp))
                    Meter("CPU", node.cpu.toFloat(), formatPercent(node.cpu), Ink.cpu)
                    Spacer(Modifier.height(6.dp))
                    Meter("RAM", memoryFraction(node.mem, node.maxMem), formatBytes(node.mem), Ink.ram)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeDetailScreen(node: String, onBack: () -> Unit, onShell: (String) -> Unit) {
    val vm = graphModel(key = node) { NodeDetailViewModel(it, node) }
    val state by vm.state.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var command by remember { mutableStateOf<String?>(null) }
    var typed by remember { mutableStateOf("") }
    AutoRefresh(vm::start, vm::stop)
    LaunchedEffect(vm) { vm.events.collect { snack.showSnackbar(it) } }
    val status = state.status
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().fullScreenSafeInsets()) {
        PullToRefreshBox(state.refreshing, vm::pull, Modifier.fillMaxSize()) {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back", tint = Ink.text) }
                        Text(node, style = androidx.compose.material3.MaterialTheme.typography.headlineSmall, color = Ink.text)
                    }
                }
                state.error?.let { item { NoteCard(it, Tone.Danger) } }
                if (status == null && state.loading) item { Skeleton(160) }
                status?.let { info ->
                    item {
                        SurfaceCard {
                            Line("CPU", "${formatPercent(info.cpu)} · ${info.cpuCount} threads")
                            info.cpuModel?.let { Line("Model", it) }
                            Line("Memory", "${formatBytes(info.memoryUsed)} / ${formatBytes(info.memoryTotal)}")
                            Line("Root disk", "${formatBytes(info.rootUsed)} / ${formatBytes(info.rootTotal)}")
                            Line("Uptime", formatUptime(info.uptime))
                            if (info.load.isNotEmpty()) Line("Load", info.load.joinToString("  "))
                            info.pveVersion?.let { Line("Version", it) }
                            info.kernel?.let { Line("Kernel", it) }
                        }
                    }
                    item {
                        SectionLabel("Hour")
                        SurfaceCard { Sparkline(series(state.rrd, "cpu"), Ink.cpu) }
                    }
                }
                if (state.storage.isNotEmpty()) {
                    item {
                        SectionLabel("Storage")
                        state.storage.forEach { storage ->
                            SurfaceCard {
                                Text(storage.name, color = Ink.text)
                                Text("${storage.plugin.orEmpty()} · ${storage.content.orEmpty()}", color = Ink.tertiary)
                                Text("${formatBytes(storage.used)} / ${formatBytes(storage.total)}", color = Ink.secondary)
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
                item {
                    SectionLabel("Shell")
                    PrimaryButton("Open node shell", { onShell(node) })
                }
                if (state.tasks.isNotEmpty()) {
                    item {
                        SectionLabel("Tasks on this node")
                        state.tasks.take(8).forEach { task ->
                            Text("${task.type} ${task.id.orEmpty()} · ${task.status ?: "running"}", color = Ink.secondary, modifier = Modifier.padding(vertical = 4.dp))
                        }
                    }
                }
                item {
                    SectionLabel("Power")
                    NoteCard("Reboot and shutdown stop every guest on this node. You will be asked to type the node name.", Tone.Warn)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GhostButton("Reboot", { command = "reboot" }, Modifier.weight(1f), Ink.warn)
                        GhostButton("Shut down", { command = "shutdown" }, Modifier.weight(1f), Ink.danger)
                    }
                    state.pending?.let { Text("Waiting for $it…", color = Ink.secondary, modifier = Modifier.padding(top = 8.dp)) }
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
    }
    command?.let { cmd ->
        ConfirmDialog(
            title = "${if (cmd == "reboot") "Reboot" else "Shut down"} $node?",
            body = "Every VM and container on $node will stop. Type the node name to continue. This needs the Sys.PowerMgmt privilege.",
            confirm = if (cmd == "reboot") "Reboot node" else "Shut down node",
            danger = true,
            match = node,
            onConfirm = { vm.power(cmd); command = null },
            onDismiss = { command = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen() {
    val vm = graphModel { TasksViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    AutoRefresh(vm::start, vm::stop)
    val shown = state.tasks.filter { task ->
        val q = state.query.trim().lowercase()
        q.isEmpty() || listOf(task.type, task.id.orEmpty(), task.node, task.user.orEmpty(), task.status.orEmpty()).any { it.lowercase().contains(q) }
    }
    PullToRefreshBox(state.refreshing, vm::pull, Modifier.fillMaxSize().fullScreenSafeInsets()) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Tasks", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium, color = Ink.text)
                Spacer(Modifier.height(10.dp))
                SearchField(state.query, vm::query, "Filter by type, guest, or node")
            }
            state.error?.let { item { NoteCard(it, Tone.Danger) } }
            if (state.loading) items(4) { Skeleton(72) }
            else if (shown.isEmpty()) item { EmptyText("No tasks.") }
            items(shown, key = { it.upid }) { task ->
                SurfaceCard(onClick = { vm.open(task) }) {
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text("${task.type} ${task.id.orEmpty()}", color = Ink.text)
                            Text("${task.node} · ${task.user.orEmpty()}", color = Ink.tertiary, fontFamily = Mono)
                        }
                        Text(task.status ?: if (task.running) "running" else "", color = if (task.ok) Ink.ok else if (task.running) Ink.focus else Ink.danger)
                    }
                }
            }
        }
    }
    val logTitle = state.logTitle
    if (logTitle != null) {
        ModalBottomSheet(onDismissRequest = vm::closeLog, containerColor = Ink.surface) {
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                Text(logTitle, color = Ink.text, modifier = Modifier.padding(horizontal = 16.dp))
                Text(state.log.orEmpty(), color = Ink.secondary, fontFamily = Mono, modifier = Modifier.padding(16.dp).verticalScroll(rememberScrollState()).height(360.dp))
            }
        }
    }
}

@Composable
fun SettingsScreen(onServers: () -> Unit, onAdd: () -> Unit, onNodes: () -> Unit, onTasks: () -> Unit, onDisconnected: () -> Unit) {
    val graph = LocalGraph.current
    val session by graph.session.state.collectAsStateWithLifecycle()
    val profile = session?.profile
    val context = LocalContext.current
    var forget by remember { mutableStateOf(false) }
    val guests = profile?.let { graph.cache.load(it.id) }.orEmpty()
    val favorites = guests.filter { it.id in profile?.favorites.orEmpty() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Settings", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium, color = Ink.text)
        Spacer(Modifier.height(16.dp))
        profile?.let {
            SectionLabel("This connection")
            SurfaceCard {
                Text(it.label, color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Text("${it.host}:${it.port}", color = Ink.secondary, fontFamily = Mono)
                Text(if (it.mode == "token") "API token ${it.username}" else it.username, color = Ink.tertiary)
                it.fingerprint?.let { fp ->
                    Spacer(Modifier.height(8.dp))
                    Text(fp, color = Ink.secondary, fontFamily = Mono)
                }
            }
            Spacer(Modifier.height(12.dp))
            if (session?.primary is ProxmoxAuth.Token) {
                NoteCard("Console websockets sometimes reject API tokens. If the console fails, CleanPVE asks for a password and uses that ticket only for the console.", Tone.Neutral)
                Spacer(Modifier.height(12.dp))
            }
            SectionLabel("Quick Settings and widget")
            if (favorites.isEmpty()) {
                Text("Star a service on the Services tab, then pick it here.", color = Ink.secondary)
            } else {
                favorites.forEach { guest ->
                    val selected = graph.widgets.tileGuest() == guest.id
                    SurfaceCard(onClick = {
                        graph.widgets.setTile(it.id, guest.id)
                        graph.session.setWidgetGuest(guest.id)
                        Toast.makeText(context, "${guest.name} is the Quick Settings guest", Toast.LENGTH_SHORT).show()
                    }) {
                        Text(guest.name, color = if (selected) Ink.white else Ink.text)
                        Text("${guest.kind.uppercase()} ${guest.vmid} · ${guest.status}", color = Ink.secondary)
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            val monitorConfig by graph.monitor.config.collectAsStateWithLifecycle()
            var backupStorage by remember(monitorConfig.backupStorage) { mutableStateOf(monitorConfig.backupStorage) }
            var dockerUrl by remember(monitorConfig.dockerUrl) { mutableStateOf(monitorConfig.dockerUrl) }
            SectionLabel("Backup and Docker")
            PocketField("Default backup storage", backupStorage, { backupStorage = it }, placeholder = "local")
            Spacer(Modifier.height(8.dp))
            PocketField("Optional Docker URL", dockerUrl, { dockerUrl = it }, placeholder = "http://192.168.4.62:9000")
            Spacer(Modifier.height(8.dp))
            GhostButton("Save backup and Docker", {
                graph.monitor.saveConfig(monitorConfig.copy(backupStorage = backupStorage.trim(), dockerUrl = dockerUrl.trim()))
            }, Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            GhostButton("Nodes", onNodes, Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            GhostButton("Cluster tasks", onTasks, Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            GhostButton("All servers", onServers, Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            GhostButton("Add a server", onAdd, Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            GhostButton("Sign out", {
                graph.session.disconnect()
                onDisconnected()
            }, Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            GhostButton("Forget this server", { forget = true }, Modifier.fillMaxWidth(), Ink.danger)
        }
        Spacer(Modifier.height(20.dp))
        Text("CleanPVE 0.2.0", color = Ink.tertiary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
    }
    if (forget && profile != null) {
        ConfirmDialog(
            title = "Forget ${profile.label}?",
            body = "The token or password stored in the Android Keystore is deleted.",
            confirm = "Forget",
            danger = true,
            onConfirm = {
                graph.session.forget(profile.id)
                forget = false
                onDisconnected()
            },
            onDismiss = { forget = false },
        )
    }
}

data class ConsoleState(
    val loading: Boolean = true,
    val error: String? = null,
    val authRejected: Boolean = false,
    val url: String? = null,
    val vncPassword: String = "",
    val termUser: String = "",
    val termTicket: String = "",
    val noDisplay: Boolean = false,
    val tokenAuth: Boolean = false,
    val password: String = "",
    val otp: String = "",
    val challenge: String? = null,
    val busy: Boolean = false,
)

class ConsoleViewModel(
    private val graph: dev.pocketpve.data.AppGraph,
    private val kind: String,
    private val node: String,
    private val vmid: Int,
    private val initialMode: String,
) : androidx.lifecycle.ViewModel() {
    private val _state = MutableStateFlow(ConsoleState())
    val state = _state.asStateFlow()
    private var relay: ConsoleRelay? = null
    private var mode: String = initialMode

    init {
        open()
    }

    fun edit(block: (ConsoleState) -> ConsoleState) = _state.update(block)

    fun switchMode(next: String) {
        mode = next
        open()
    }

    fun submitPassword() {
        val current = _state.value
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            when (val result = graph.session.consoleLogin(current.password, current.otp.ifBlank { null }, current.challenge)) {
                is LoginResult.Success -> {
                    _state.update { it.copy(busy = false, challenge = null, authRejected = false) }
                    open()
                }
                is LoginResult.NeedTfa -> _state.update { it.copy(busy = false, challenge = result.challenge, error = "Enter the authenticator code.") }
                is LoginResult.Failed -> _state.update { it.copy(busy = false, error = result.message) }
            }
        }
    }

    private fun open() {
        relay?.close()
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, url = null) }
            val session = graph.session.current()
            if (session == null) {
                _state.update { it.copy(loading = false, error = "Not connected") }
                return@launch
            }
            try {
                val client = session.client
                var noDisplay = false
                if (kind == "qemu") {
                    val config = runCatching { withContext(Dispatchers.IO) { client.guestConfig(node, kind, vmid) } }.getOrNull()
                    noDisplay = config?.vncAvailable == false
                }
                val useTerm = kind == "lxc" || kind == "node" || mode == "term"
                val proxy = withContext(Dispatchers.IO) {
                    if (useTerm) client.termProxy(node, kind, vmid) else client.vncProxy(node, vmid)
                }
                val request = client.consoleRequest(node, kind, vmid, proxy, session.socketAuth())
                val assets = consoleAssets(graph.appContext)
                val next = ConsoleRelay(request, client.ssl, assets)
                next.onFailure = { failure ->
                    _state.update {
                        it.copy(
                            authRejected = failure.authRejected || it.authRejected,
                            error = if (failure.authRejected) {
                                "The console websocket was refused (${failure.httpCode}). API tokens often cannot open VNC or a terminal, because Proxmox expects a login ticket on that connection. Sign in with a username and password to open the console. The token can still start and stop guests."
                            } else failure.message,
                        )
                    }
                }
                next.start()
                relay = next
                _state.update {
                    it.copy(
                        loading = false,
                        url = "http://127.0.0.1:${next.port}/${if (useTerm) "term.html" else "vnc.html"}",
                        vncPassword = proxy.ticket,
                        termUser = proxy.user,
                        termTicket = proxy.ticket,
                        noDisplay = noDisplay,
                        tokenAuth = session.primary is ProxmoxAuth.Token && session.socketAuth() !is ProxmoxAuth.Ticket,
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(loading = false, error = explainFailure(error)) }
            }
        }
    }

    override fun onCleared() {
        relay?.close()
    }
}

private fun consoleAssets(context: android.content.Context): Map<String, ConsoleRelay.Asset> {
    fun read(name: String) = context.assets.open("console/$name").use { it.readBytes() }
    return mapOf(
        "/vnc.html" to ConsoleRelay.Asset("text/html; charset=utf-8", read("vnc.html")),
        "/term.html" to ConsoleRelay.Asset("text/html; charset=utf-8", read("term.html")),
        "/novnc.js" to ConsoleRelay.Asset("text/javascript; charset=utf-8", read("novnc.js")),
        "/xterm.js" to ConsoleRelay.Asset("text/javascript; charset=utf-8", read("xterm.js")),
        "/xterm.css" to ConsoleRelay.Asset("text/css; charset=utf-8", read("xterm.css")),
        "/jetbrains.ttf" to ConsoleRelay.Asset("font/ttf", read("jetbrains.ttf")),
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ConsoleScreen(kind: String, node: String, vmid: Int, mode: String, onBack: () -> Unit, onMode: (String) -> Unit) {
    val vm = graphModel(key = "$kind:$node:$vmid:$mode") { ConsoleViewModel(it, kind, node, vmid, mode) }
    val state by vm.state.collectAsStateWithLifecycle()
    var ctrl by remember(state.url) { mutableStateOf(false) }
    var alt by remember(state.url) { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    val context = LocalContext.current
    fun js(script: String) { web?.evaluateJavascript(script, null) }
    Column(Modifier.fillMaxSize().fullScreenSafeInsets()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back", tint = Ink.text) }
            Column(Modifier.weight(1f)) {
                Text(if (mode == "term" || kind != "qemu") "Terminal" else "Display", color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Text("$node · $kind ${if (kind == "node") "" else vmid}", color = Ink.tertiary, fontFamily = Mono)
            }
            if (kind == "qemu") {
                TextButton(if (mode == "term") "Display" else "Serial") { onMode(if (mode == "term") "vnc" else "term") }
            }
        }
        if (state.noDisplay && mode != "term") {
            NoteCard("This VM's VGA is none or serial, so VNC has nothing to show. GPU passthrough guests are usually reached with their own remote desktop.", Tone.Warn, Modifier.padding(horizontal = 12.dp))
        }
        if (state.tokenAuth) {
            Text("Using an API token. If the console closes immediately, use the password sign-in below.", color = Ink.tertiary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        state.error?.let { NoteCard(it, if (state.authRejected) Tone.Warn else Tone.Danger, Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
        if (state.authRejected || state.challenge != null) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                PocketField("Password", state.password, { value -> vm.edit { it.copy(password = value) } }, secret = true)
                if (state.challenge != null) {
                    Spacer(Modifier.height(8.dp))
                    PocketField("Authenticator code", state.otp, { value -> vm.edit { it.copy(otp = value) } })
                }
                Spacer(Modifier.height(8.dp))
                PrimaryButton("Open console with password", vm::submitPassword, loading = state.busy)
            }
        }
        BoxConsole(state, { web = it }, Modifier.weight(1f))
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            KeyChip("Ctrl", ctrl) { ctrl = !ctrl; js("window.pve && window.pve.setCtrl($ctrl)") }
            KeyChip("Alt", alt) { alt = !alt; js("window.pve && window.pve.setAlt($alt)") }
            KeyChip("Esc") { js("window.pve && window.pve.esc()") }
            KeyChip("Tab") { js("window.pve && window.pve.tab()") }
            KeyChip("Ctrl+Alt+Del") { js("window.pve && window.pve.cad()") }
            if (mode == "term" || kind != "qemu") {
                KeyChip("↑") { js("window.pve && window.pve.up()") }
                KeyChip("↓") { js("window.pve && window.pve.down()") }
                KeyChip("←") { js("window.pve && window.pve.left()") }
                KeyChip("→") { js("window.pve && window.pve.right()") }
                KeyChip("Ctrl+C") { js("window.pve && window.pve.ctrlC()") }
            }
            KeyChip("Keyboard") {
                js("window.pve && window.pve.focusKeys()")
                web?.requestFocus()
                val imm = context.getSystemService(InputMethodManager::class.java)
                imm.showSoftInput(web, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }
}

@Composable
private fun BoxConsole(state: ConsoleState, onWeb: (WebView) -> Unit, modifier: Modifier) {
    when {
        state.loading -> Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(40.dp))
            CircularProgressIndicator(color = Ink.text, strokeWidth = 2.dp)
        }
        state.url == null -> Spacer(modifier)
        else -> key(state.url) {
            AndroidView(
                modifier = modifier.fillMaxWidth(),
                factory = { context ->
                    WebView(context).apply {
                        setBackgroundColor(android.graphics.Color.parseColor("#0A0A0A"))
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.builtInZoomControls = false
                        settings.displayZoomControls = false
                        isFocusable = true
                        isFocusableInTouchMode = true
                        addJavascriptInterface(ConsoleBridge(state.vncPassword, state.termUser, state.termTicket), "ConsoleBridge")
                        onWeb(this)
                        loadUrl(state.url)
                    }
                },
            )
        }
    }
}

class ConsoleBridge(private val password: String, private val user: String, private val ticket: String) {
    @JavascriptInterface fun vncPassword(): String = password
    @JavascriptInterface fun termUser(): String = user
    @JavascriptInterface fun termTicket(): String = ticket
}

@Composable
private fun KeyboardIcon() {
    Icon(Icons.Outlined.Keyboard, null, tint = Ink.text)
}
