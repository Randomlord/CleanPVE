package dev.pvesimple

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pocketpve.core.model.ClusterSnapshot
import dev.pocketpve.core.model.Guest
import dev.pocketpve.core.model.PowerAction
import dev.pocketpve.core.model.availableActions
import dev.pocketpve.core.model.formatBytes
import dev.pocketpve.core.model.formatPercent
import dev.pocketpve.core.monitor.DiscoveredWebUi
import dev.pocketpve.core.monitor.DockerContainer
import java.awt.Desktop
import java.net.URI

internal data class ServiceExtras(
    val ip: String? = null,
    val web: List<DiscoveredWebUi> = emptyList(),
    val docker: List<DockerContainer> = emptyList(),
    val backupStatus: String? = null,
)

@Composable
internal fun ServicesPane(
    cluster: ClusterSnapshot?,
    extras: Map<String, ServiceExtras>,
    onAction: (Guest, PowerAction) -> Unit,
    onBackup: (Guest) -> Unit,
    onShell: (Guest) -> Unit,
    onAddLink: (Guest, String, String) -> Unit,
    onHideLink: (Guest, String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var node by remember { mutableStateOf("All") }
    val demoExpand = System.getenv("CLEANPVE_DEMO") == "1"
    var expanded by remember { mutableStateOf(if (demoExpand) "lxc:pve:105" else null) }
    var pills by remember { mutableStateOf(if (demoExpand) "lxc:pve:105" else null) }
    var confirm by remember { mutableStateOf<Pair<Guest, PowerAction>?>(null) }
    var typed by remember { mutableStateOf("") }
    var customName by remember { mutableStateOf("") }
    var customUrl by remember { mutableStateOf("") }
    Text("Services", color = TextMain, fontSize = 28.sp)
    Text("VMs, containers, discovered Web UIs, shells, and backups.", color = Muted)
    Spacer(Modifier.height(10.dp))
    BasicTextField(
        value = query,
        onValueChange = { query = it },
        textStyle = TextStyle(color = TextMain, fontSize = 15.sp),
        cursorBrush = SolidColor(Color.White),
        modifier = Modifier.width(520.dp).clip(RoundedCornerShape(12.dp)).background(FieldBg).border(1.dp, Line, RoundedCornerShape(12.dp)).padding(12.dp),
        decorationBox = { inner ->
            Box {
                if (query.isEmpty()) Text("Search services, tags, nodes", color = Muted)
                inner()
            }
        },
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("All", node == "All") { node = "All" }
        cluster?.nodes?.forEach { item ->
            Chip(item.name, node == item.name) { node = item.name }
        }
    }
    Spacer(Modifier.height(12.dp))
    val guests = cluster?.guests.orEmpty().filter { guest ->
        (node == "All" || guest.node == node) &&
            (query.isBlank() || listOf(guest.displayName, guest.node, guest.vmid.toString(), guest.tags.joinToString()).any { it.contains(query, true) })
    }
    guests.forEach { guest ->
        val extra = extras[guest.id] ?: ServiceExtras()
        Card(Modifier.clickable { expanded = if (expanded == guest.id) null else guest.id }.animateContentSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${guest.displayName}  ·  ${guest.kind.label} ${guest.vmid}", color = TextMain)
                    Text("${guest.node} · ${guest.status} · CPU ${formatPercent(guest.cpu)} · RAM ${formatBytes(guest.mem)} · ${extra.ip ?: "IP pending"}", color = Muted)
                }
                Text(guest.status, color = if (guest.status == "running") Ok else Muted)
            }
            AnimatedVisibility(expanded == guest.id) {
                Column {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (guest.status == "running") {
                            val count = extra.web.size
                            Chip(if (count > 1) "Web UIs ($count)" else "Open Web UI", true) {
                                when {
                                    count == 1 -> openUrl(extra.web.first().url)
                                    count > 1 -> pills = if (pills == guest.id) null else guest.id
                                }
                            }
                            Chip("Open Shell", false) { onShell(guest) }
                        }
                        Chip("Backup", true) { onBackup(guest) }
                        availableActions(guest).forEach { action ->
                            Chip(action.label, action == PowerAction.START || action == PowerAction.RESUME) {
                                if (action.destructive) {
                                    typed = ""
                                    confirm = guest to action
                                } else onAction(guest, action)
                            }
                        }
                    }
                    extra.backupStatus?.let { Text(it, color = Warn, modifier = Modifier.padding(top = 8.dp)) }
                    AnimatedVisibility(pills == guest.id && extra.web.size > 1) {
                        Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            extra.web.chunked(3).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    row.forEach { app ->
                                        WebPill(app) { openUrl(app.url) }
                                    }
                                }
                            }
                            extra.web.forEach { app ->
                                Text("Hide ${app.name}", color = Muted, fontSize = 11.sp, modifier = Modifier.clickable { onHideLink(guest, app.url) })
                            }
                        }
                    }
                    if (extra.docker.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text("Docker containers", color = Muted, fontSize = 12.sp)
                        extra.docker.forEach { container ->
                            Text("${container.name} · ${container.state} · ${container.status}", color = if (container.state == "running") Ok else Muted, fontSize = 13.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("+ Add custom link", color = Muted, fontSize = 12.sp)
                    Field("Name", customName) { customName = it }
                    Field("URL", customUrl) { customUrl = it }
                    Chip("Save link", false) {
                        if (customUrl.isNotBlank()) {
                            onAddLink(guest, customName.ifBlank { "Custom" }, customUrl.trim())
                            customName = ""
                            customUrl = ""
                        }
                    }
                }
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
private fun WebPill(app: DiscoveredWebUi, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(999.dp)).background(FieldBg).border(1.dp, Line, RoundedCornerShape(999.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (app.up) Ok else Danger))
        Spacer(Modifier.width(6.dp))
        Text(app.name, color = TextMain, fontSize = 13.sp)
    }
}

internal fun openUrl(url: String) {
    runCatching {
        if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(url))
    }
}
