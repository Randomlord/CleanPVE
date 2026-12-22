package dev.pvesimple

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pocketpve.core.model.ClusterSnapshot
import dev.pocketpve.core.model.NodeInfo
import dev.pocketpve.core.model.formatBytes
import dev.pocketpve.core.model.formatPercent
import dev.pocketpve.core.model.memoryFraction
import dev.pocketpve.core.monitor.AlertRecord

@Composable
internal fun ClusterPane(cluster: ClusterSnapshot?, alerts: List<AlertRecord>, tasks: List<dev.pocketpve.core.model.TaskInfo>) {
    Text("Cluster", color = TextMain, fontSize = 28.sp)
    if (cluster == null) {
        Text("Loading cluster…", color = Muted)
        return
    }
    val running = cluster.guests.count { it.status == "running" }
    val ramUsed = cluster.nodes.sumOf { it.mem }
    val ramTotal = cluster.nodes.sumOf { it.maxMem }
    val cpu = cluster.nodes.filter { it.online }.map { it.cpu }.average().let { if (it.isNaN()) 0.0 else it }
    val activeAlerts = alerts.count { it.active }
    Spacer(Modifier.height(12.dp))
    Card {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            HeaderStat("Cluster", cluster.info.name ?: "Standalone")
            HeaderStat("Quorum", if (cluster.info.quorate == false) "Lost" else "OK")
            HeaderStat("RAM", "${formatBytes(ramUsed)} / ${formatBytes(ramTotal)}")
            HeaderStat("CPU", formatPercent(cpu))
            HeaderStat("Services", "$running / ${cluster.guests.size}")
            HeaderStat("Alerts", if (activeAlerts == 0) "None" else "$activeAlerts active")
        }
    }
    Spacer(Modifier.height(14.dp))
    var selected by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Card(Modifier.weight(1.15f)) {
            Text("Topology", color = TextMain, fontSize = 16.sp)
            Text("Separate nodes, one cluster. Click a pod to inspect it.", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Chip("Whole Cluster", selected == null) { selected = null }
            Spacer(Modifier.height(8.dp))
            Topology(cluster, selected) { selected = it }
        }
        Card(Modifier.weight(0.85f)) {
            Inspector(cluster, selected)
        }
    }
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Card(Modifier.weight(1f)) {
            Text("RAM across nodes", color = TextMain, fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))
            cluster.nodes.forEach { node ->
                MiniMeter(node.name, memoryFraction(node.mem, node.maxMem), "${formatBytes(node.mem)} / ${formatBytes(node.maxMem)}", Ram)
                Spacer(Modifier.height(8.dp))
            }
        }
        Card(Modifier.weight(1f)) {
            Text("Recent activity", color = TextMain, fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))
            if (alerts.isEmpty() && tasks.isEmpty()) Text("No recent alerts or tasks.", color = Muted)
            alerts.take(3).forEach { alert ->
                Text(alert.title, color = if (alert.severity == "critical") Danger else Warn, fontSize = 13.sp)
                Text(alert.detail, color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
            }
            tasks.take(4).forEach { task ->
                Text("${task.type} ${task.id.orEmpty()} · ${task.node} · ${task.status ?: "running"}", color = Muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun HeaderStat(label: String, value: String) {
    Column {
        Text(label, color = Muted, fontSize = 11.sp)
        Text(value, color = TextMain, fontSize = 15.sp)
    }
}

@Composable
private fun Topology(cluster: ClusterSnapshot, selected: String?, onSelect: (String?) -> Unit) {
    val nodes = cluster.nodes
    Box(Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val hub = Offset(size.width / 2f, size.height / 2f)
            nodes.forEachIndexed { index, _ ->
                val angle = Math.toRadians((-90.0 + index * (360.0 / nodes.size.coerceAtLeast(1))))
                val radius = size.minDimension * 0.34f
                val end = Offset(hub.x + (kotlin.math.cos(angle) * radius).toFloat(), hub.y + (kotlin.math.sin(angle) * radius).toFloat())
                drawLine(Line, hub, end, strokeWidth = 3f, cap = StrokeCap.Round)
            }
            drawCircle(TextMain, 10f, hub)
        }
        nodes.forEachIndexed { index, node ->
            val guests = cluster.guests.count { it.node == node.name }
            NodePod(node, guests, selected == node.name, index, nodes.size) { onSelect(node.name) }
        }
    }
}

@Composable
private fun NodePod(node: NodeInfo, guests: Int, selected: Boolean, index: Int, total: Int, onClick: () -> Unit) {
    val border by animateColorAsState(if (selected) TextMain else Line, label = "pod")
    val lift by animateFloatAsState(if (selected) 1.04f else 1f, label = "lift")
    val angle = Math.toRadians((-90.0 + index * (360.0 / total.coerceAtLeast(1))))
    val x = (kotlin.math.cos(angle) * 128).dp
    val y = (kotlin.math.sin(angle) * 88).dp
    Column(
        Modifier
            .offset(x, y)
            .width(150.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(FieldBg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (node.online) Ok else Danger))
            Spacer(Modifier.width(6.dp))
            Text(node.name, color = TextMain, fontSize = (14 * lift).sp)
        }
        MiniBar(node.cpu.toFloat(), TextMain)
        MiniBar(memoryFraction(node.mem, node.maxMem), Ram)
        Text("$guests guests · ${node.ip ?: "no IP"}", color = Muted, fontSize = 11.sp)
        Text("disk ${formatBytes(node.disk)}", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun Inspector(cluster: ClusterSnapshot, nodeName: String?) {
    if (nodeName == null) {
        Column {
            Text("Whole Cluster", color = TextMain, fontSize = 18.sp)
            Text("${cluster.nodes.count { it.online }} of ${cluster.nodes.size} nodes online", color = Muted)
            Spacer(Modifier.height(8.dp))
            cluster.nodes.forEach { node ->
                Text("${node.name} · ${if (node.online) "online" else "offline"} · CPU ${formatPercent(node.cpu)}", color = Muted, fontSize = 13.sp)
            }
        }
        return
    }
    val node = cluster.nodes.firstOrNull { it.name == nodeName } ?: return
    val guests = cluster.guests.filter { it.node == node.name }
    Text(node.name, color = TextMain, fontSize = 18.sp)
    Text(if (node.online) "Online" else "Offline", color = if (node.online) Ok else Danger)
    Spacer(Modifier.height(8.dp))
    MiniMeter("CPU", node.cpu.toFloat(), formatPercent(node.cpu), TextMain)
    Spacer(Modifier.height(6.dp))
    MiniMeter("RAM", memoryFraction(node.mem, node.maxMem), "${formatBytes(node.mem)} / ${formatBytes(node.maxMem)}", Ram)
    Spacer(Modifier.height(8.dp))
    Text("IP ${node.ip ?: "—"}", color = Muted)
    Text("Disk ${formatBytes(node.disk)} / ${formatBytes(node.maxDisk)}", color = Muted)
    Text("${guests.count { it.status == "running" }} of ${guests.size} services running", color = Muted)
    if (!node.online) Text("This node is offline. Guests on it will show as unknown until it returns.", color = Warn, fontSize = 12.sp)
}

@Composable
internal fun MiniMeter(label: String, fraction: Float, caption: String, color: Color) {
    val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), label = label)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, color = Muted, fontSize = 12.sp, modifier = Modifier.width(42.dp))
        Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(99.dp)).background(Track)) {
            Box(Modifier.fillMaxWidth(animated).height(6.dp).background(color))
        }
        Text(caption, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun MiniBar(fraction: Float, color: Color) {
    val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), label = "bar")
    Box(Modifier.fillMaxWidth().padding(vertical = 3.dp).height(4.dp).clip(RoundedCornerShape(99.dp)).background(Track)) {
        Box(Modifier.fillMaxWidth(animated).height(4.dp).background(color))
    }
}
