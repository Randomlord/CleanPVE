package dev.pocketpve.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pocketpve.core.model.Guest
import dev.pocketpve.core.model.GuestFilter
import dev.pocketpve.core.model.GuestSort
import dev.pocketpve.core.model.PowerAction
import dev.pocketpve.core.model.RrdPoint
import dev.pocketpve.core.model.arrangeGuests
import dev.pocketpve.core.model.availableActions
import dev.pocketpve.core.model.formatBytes
import dev.pocketpve.core.model.formatPercent
import dev.pocketpve.core.model.formatUptime
import dev.pocketpve.core.model.memoryFraction
import dev.pocketpve.core.model.primaryAction
import dev.pocketpve.core.model.validSnapshotName
import dev.pocketpve.data.ConnectOutcome
import dev.pocketpve.data.LocalGraph
import dev.pocketpve.ui.theme.Ink
import dev.pocketpve.ui.theme.Mono
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.TextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm:ss")
private val stampFormat = DateTimeFormatter.ofPattern("MMM d, HH:mm")

private fun clock(ms: Long) = clockFormat.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
private fun stamp(seconds: Long) = stampFormat.format(Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()))

@Composable
fun BootScreen(onReady: () -> Unit, onServers: () -> Unit) {
    val graph = LocalGraph.current
    LaunchedEffect(Unit) {
        val id = graph.profiles.lastId()
        if (id == null) {
            onServers()
            return@LaunchedEffect
        }
        when (val outcome = graph.session.connectSaved(id)) {
            is ConnectOutcome.Connected -> onReady()
            else -> {
                graph.banner.value = when (outcome) {
                    is ConnectOutcome.Failed -> outcome.message
                    is ConnectOutcome.NeedsPin -> "Verify the certificate before connecting."
                    is ConnectOutcome.NeedsOtp -> "Enter the authenticator code to finish signing in."
                    else -> null
                }
                onServers()
            }
        }
    }
    Box(Modifier.fillMaxSize().fullScreenSafeInsets(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Wordmark()
            Spacer(Modifier.height(18.dp))
            CircularProgressIndicator(color = Ink.text, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(onAdd: () -> Unit, onOpen: (String) -> Unit, onConnected: () -> Unit) {
    val graph = LocalGraph.current
    val banner by graph.banner.collectAsStateWithLifecycle()
    var profiles by remember { mutableStateOf(graph.profiles.list()) }
    var pendingDelete by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().fullScreenSafeInsets().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp)) {
        Text("Servers", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium, color = Ink.text)
        Text("Each profile is one Proxmox endpoint. The cluster API on any node can see the others.", color = Ink.secondary, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
        banner?.let {
            NoteCard(it, Tone.Warn)
            Spacer(Modifier.height(12.dp))
        }
        if (profiles.isEmpty()) {
            EmptyText("No servers yet. Add the node you reach over the LAN or Tailscale.")
        }
        profiles.forEach { profile ->
            SurfaceCard(onClick = {
                busy = profile.id
                graph.banner.value = null
            }) {
                Text(profile.label, color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Text("${profile.host}:${profile.port} · ${if (profile.mode == "token") "API token" else "Password"}", color = Ink.secondary)
                Row {
                    TextButton(onClick = { onOpen(profile.id) }) { Text("Edit", color = Ink.secondary) }
                    TextButton(onClick = { pendingDelete = profile.id }) { Text("Remove", color = Ink.danger) }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (busy == profile.id) {
                LaunchedEffect(profile.id) {
                    when (val outcome = graph.session.connectSaved(profile.id)) {
                        is ConnectOutcome.Connected -> onConnected()
                        is ConnectOutcome.NeedsPin, is ConnectOutcome.NeedsOtp -> onOpen(profile.id)
                        is ConnectOutcome.Failed -> graph.banner.value = outcome.message
                    }
                    busy = null
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        PrimaryButton("Add server", onAdd)
    }
    pendingDelete?.let { id ->
        val profile = profiles.firstOrNull { it.id == id }
        ConfirmDialog(
            title = "Remove ${profile?.label ?: "server"}?",
            body = "The saved token or password is deleted from the Android Keystore.",
            confirm = "Remove",
            danger = true,
            onConfirm = {
                graph.session.forget(id)
                profiles = graph.profiles.list()
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectScreen(profileId: String?, onBack: () -> Unit, onConnected: () -> Unit) {
    val vm = graphModel(key = profileId ?: "new") { ConnectViewModel(it, profileId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(vm) { vm.done.collect { onConnected() } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        if (text.isNullOrBlank() || !text.contains("BEGIN CERTIFICATE")) {
            vm.edit { it.copy(error = "That file does not contain a PEM certificate.") }
        } else {
            vm.edit { it.copy(caPem = text, error = null) }
        }
    }
    Column(Modifier.fillMaxSize().fullScreenSafeInsets().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back", tint = Ink.text) }
            Text(if (profileId == null) "Add server" else "Server", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, color = Ink.text)
        }
        Spacer(Modifier.height(8.dp))
        PocketField("Name", state.label, { vm.edit { s -> s.copy(label = it) } }, placeholder = "Home cluster")
        Spacer(Modifier.height(12.dp))
        PocketField("Host", state.host, { vm.edit { s -> s.copy(host = it) } }, placeholder = "192.168.4.41", keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri))
        Spacer(Modifier.height(12.dp))
        PocketField("Port", state.port, { vm.edit { s -> s.copy(port = it.filter { ch -> ch.isDigit() }) } }, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number))
        Spacer(Modifier.height(16.dp))
        Segmented(
            listOf("token" to "API token", "password" to "Password"),
            state.mode,
            { mode -> vm.edit { it.copy(mode = mode) } },
        )
        Spacer(Modifier.height(16.dp))
        if (state.mode == "token") {
            PocketField("Token ID", state.identity, { vm.edit { s -> s.copy(identity = it) } }, placeholder = "cleanpve@pam!app")
            Spacer(Modifier.height(12.dp))
            PocketField("Secret", state.secret, { vm.edit { s -> s.copy(secret = it) } }, secret = true, placeholder = if (profileId == null) "Shown once when the token is created" else "Leave blank to keep the saved secret")
        } else {
            PocketField("Username", state.identity, { vm.edit { s -> s.copy(identity = it) } }, placeholder = "root")
            Spacer(Modifier.height(12.dp))
            Text("Realm", color = Ink.secondary, style = androidx.compose.material3.MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("pam", "pve").forEach { realm -> FilterPill(realm, state.realm == realm) { vm.edit { it.copy(realm = realm) } } }
            }
            Spacer(Modifier.height(12.dp))
            PocketField("Password", state.secret, { vm.edit { s -> s.copy(secret = it) } }, secret = true, placeholder = if (profileId == null) "" else "Leave blank to keep the saved password")
            if (state.challenge != null) {
                Spacer(Modifier.height(12.dp))
                PocketField("Authenticator code", state.otp, { vm.edit { s -> s.copy(otp = it) } }, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        }
        Spacer(Modifier.height(12.dp))
        state.fingerprint?.let { fp ->
            Text("Pinned SHA-256", color = Ink.tertiary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
            Text(fp, color = Ink.secondary, fontFamily = Mono, modifier = Modifier.padding(vertical = 6.dp))
        }
        if (state.caPem != null) Text("A CA certificate will be trusted for this server.", color = Ink.secondary)
        TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Import CA certificate", color = Ink.focus) }
        state.error?.let {
            Spacer(Modifier.height(8.dp))
            NoteCard(it, Tone.Danger)
        }
        Spacer(Modifier.height(16.dp))
        PrimaryButton(if (state.challenge != null) "Verify code" else "Connect", vm::submit, loading = state.busy)
        Spacer(Modifier.height(28.dp))
    }
    state.pin?.let { pin ->
        PocketDialog(onDismiss = vm::dismissPin) {
            Text("Trust this certificate?", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, color = Ink.text)
            Spacer(Modifier.height(8.dp))
            Text("Proxmox uses its own certificate. CleanPVE will not connect until you pin this fingerprint or import the cluster CA. Compare it with the node:", color = Ink.secondary)
            Spacer(Modifier.height(10.dp))
            Text(pin.subject, color = Ink.text)
            Text(pin.fingerprint, color = Ink.text, fontFamily = Mono, modifier = Modifier.padding(top = 8.dp))
            TextButton(onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("fingerprint", pin.fingerprint))
                Toast.makeText(context, "Fingerprint copied", Toast.LENGTH_SHORT).show()
            }) { Text("Copy", color = Ink.focus) }
            Spacer(Modifier.height(8.dp))
            PrimaryButton("Trust this fingerprint", vm::trustPin)
            Spacer(Modifier.height(8.dp))
            GhostButton("Not now", vm::dismissPin, Modifier.fillMaxWidth())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(onGuest: (Guest) -> Unit, onShell: (Guest) -> Unit) {
    val graph = LocalGraph.current
    val session by graph.session.state.collectAsStateWithLifecycle()
    val vm = graphModel(key = session?.profile?.id) { DashboardViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var confirm by remember { mutableStateOf<Pair<Guest, PowerAction>?>(null) }
    var sortOpen by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    AutoRefresh(vm::start, vm::stop)
    LaunchedEffect(vm) { vm.events.collect { snack.showSnackbar(it) } }
    val favorites = session?.profile?.favorites.orEmpty()
    val shown = remember(state.guests, favorites, state.query, state.filter, state.sort, state.nodeFilter) {
        arrangeGuests(state.guests, favorites, state.query, state.filter, state.sort)
            .filter { state.nodeFilter == "All" || it.node == state.nodeFilter }
    }
    var expanded by remember { mutableStateOf<String?>(null) }
    var pills by remember { mutableStateOf<String?>(null) }
    var customName by remember { mutableStateOf("") }
    var customUrl by remember { mutableStateOf("") }
    val context = LocalContext.current
    fun openUrl(url: String) {
        runCatching {
            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }
    }
    Box(Modifier.fillMaxSize().imePadding()) {
        PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = vm::pull, modifier = Modifier.fillMaxSize()) {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Text("Services", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium, color = Ink.text)
                    Text(
                        buildString {
                            append(state.clusterName ?: "Cluster")
                            append("  ·  ")
                            append(state.endpoint.ifBlank { session?.profile?.host.orEmpty() })
                            state.updatedAt?.let { append("  ·  ").append(clock(it)) }
                        },
                        color = Ink.secondary,
                    )
                }
                item {
                    SearchField(state.query, vm::query, "Search services, tags, nodes")
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterPill("All", state.nodeFilter == "All") { vm.nodeFilter("All") }
                        state.nodes.forEach { node ->
                            FilterPill(node.name, state.nodeFilter == node.name) { vm.nodeFilter(node.name) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GuestFilter.entries.forEach { filter ->
                            FilterPill(filter.name.lowercase().replaceFirstChar { it.uppercase() }, state.filter == filter) { vm.filter(filter) }
                        }
                    }
                    Box {
                        TextButton(onClick = { sortOpen = true }) { Text("Sort · ${state.sort.name.lowercase()}", color = Ink.secondary) }
                        DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }, containerColor = Ink.surface) {
                            GuestSort.entries.forEach { sort ->
                                DropdownMenuItem(text = { Text(sort.name.lowercase(), color = Ink.text) }, onClick = { vm.sort(sort); sortOpen = false })
                            }
                        }
                    }
                }
                state.error?.let { message -> item { NoteCard(message, Tone.Danger) } }
                if (state.loading) {
                    items(3) { Skeleton() }
                } else if (shown.isEmpty()) {
                    item { EmptyText(if (state.guests.isEmpty()) "No services returned yet." else "Nothing matches that filter.") }
                } else {
                    items(shown, key = { it.id }) { guest ->
                        val pending = state.pending[guest.id]
                        val extra = state.extras[guest.id]
                        SurfaceCard(onClick = { expanded = if (expanded == guest.id) null else guest.id }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickable { expanded = if (expanded == guest.id) null else guest.id }) {
                                    Text(guest.displayName, color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                                    Text("${guest.kind.label} ${guest.vmid}  ·  ${guest.node}  ·  ${extra?.ip ?: "IP pending"}", color = Ink.secondary, fontFamily = Mono)
                                }
                                IconButton(onClick = { vm.toggleFavorite(guest.id) }) {
                                    Icon(
                                        if (guest.id in favorites) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                                        "Favorite",
                                        tint = if (guest.id in favorites) Ink.white else Ink.tertiary,
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Meter("CPU", guest.cpu.coerceIn(0.0, 1.0).toFloat(), formatPercent(guest.cpu), Ink.cpu)
                            Spacer(Modifier.height(6.dp))
                            Meter("RAM", memoryFraction(guest.mem, guest.maxMem), "${formatBytes(guest.mem)} / ${formatBytes(guest.maxMem)}", Ink.ram)
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusPill(guest.status)
                                Spacer(Modifier.width(8.dp))
                                Text(formatUptime(guest.uptime), color = Ink.tertiary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                            }
                            androidx.compose.animation.AnimatedVisibility(expanded == guest.id) {
                                Column {
                                    Spacer(Modifier.height(12.dp))
                                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        val web = extra?.web.orEmpty()
                                        if (guest.status == "running") {
                                            FilterPill(if (web.size > 1) "Web UIs (${web.size})" else "Open Web UI", web.isNotEmpty()) {
                                                when {
                                                    web.size == 1 -> openUrl(web.first().url)
                                                    web.size > 1 -> pills = if (pills == guest.id) null else guest.id
                                                }
                                            }
                                            FilterPill("Open Shell", false) { onShell(guest) }
                                        }
                                        FilterPill("Backup", true) { vm.backup(guest) }
                                        availableActions(guest).forEach { action ->
                                            FilterPill(action.label, action == PowerAction.START) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                if (action.destructive) confirm = guest to action else vm.run(guest, action)
                                            }
                                        }
                                    }
                                    extra?.backupStatus?.let { Text(it, color = Ink.warn, modifier = Modifier.padding(top = 8.dp)) }
                                    androidx.compose.animation.AnimatedVisibility(pills == guest.id && extra?.web.orEmpty().size > 1) {
                                        FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            extra?.web.orEmpty().forEach { app ->
                                                Row(
                                                    Modifier
                                                        .clip(RoundedCornerShape(999.dp))
                                                        .background(Ink.field)
                                                        .clickable { openUrl(app.url) }
                                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Box(Modifier.size(8.dp).clip(RoundedCornerShape(99.dp)).background(if (app.up) Ink.ok else Ink.danger))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(app.name, color = Ink.text)
                                                }
                                            }
                                        }
                                    }
                                    extra?.web.orEmpty().forEach { app ->
                                        TextButton(onClick = { vm.hideLink(guest, app.url) }) { Text("Hide ${app.name}", color = Ink.tertiary) }
                                    }
                                    if (extra?.docker.orEmpty().isNotEmpty()) {
                                        Spacer(Modifier.height(8.dp))
                                        Text("Docker", color = Ink.tertiary)
                                        extra?.docker.orEmpty().forEach { container ->
                                            Text("${container.name} · ${container.state}", color = if (container.state == "running") Ink.ok else Ink.secondary)
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    PocketField("Custom link name", customName, { customName = it }, placeholder = "TubeHaus")
                                    Spacer(Modifier.height(8.dp))
                                    PocketField("Custom link URL", customUrl, { customUrl = it }, placeholder = "http://192.168.4.80:8080")
                                    Spacer(Modifier.height(8.dp))
                                    GhostButton("+ Add custom link", {
                                        if (customUrl.isNotBlank()) {
                                            vm.addLink(guest, customName.ifBlank { "Custom" }, customUrl.trim())
                                            customName = ""
                                            customUrl = ""
                                        }
                                    }, Modifier.fillMaxWidth())
                                    Spacer(Modifier.height(8.dp))
                                    GhostButton("Open details", { onGuest(guest) }, Modifier.fillMaxWidth())
                                    if (pending != null) {
                                        Spacer(Modifier.height(8.dp))
                                        CircularProgressIndicator(Modifier.size(22.dp), color = Ink.text, strokeWidth = 2.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
    }
    confirm?.let { (guest, action) ->
        val strong = action == PowerAction.STOP
        ConfirmDialog(
            title = "${action.label} ${guest.displayName}?",
            body = if (strong) "Force stop is like pulling the power cord. Unsaved work in the guest is lost." else "The guest will ${action.label.lowercase()}.",
            confirm = action.label,
            danger = true,
            match = if (strong) guest.displayName else null,
            onConfirm = { vm.run(guest, action); confirm = null },
            onDismiss = { confirm = null },
        )
    }
}

@Composable
private fun PowerButton(filled: Boolean, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (filled) Ink.white else Ink.chip)
            .border(1.dp, if (filled) Ink.white else Ink.line, RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (filled) Icons.Outlined.PlayArrow else Icons.Outlined.PowerSettingsNew,
            label,
            tint = if (filled) Ink.black else Ink.text,
        )
    }
}
