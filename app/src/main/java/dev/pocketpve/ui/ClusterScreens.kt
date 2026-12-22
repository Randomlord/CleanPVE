package dev.pocketpve.ui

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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pocketpve.core.model.NodeInfo
import dev.pocketpve.core.model.formatBytes
import dev.pocketpve.core.model.formatPercent
import dev.pocketpve.core.model.memoryFraction
import dev.pocketpve.data.LocalGraph
import dev.pocketpve.ui.theme.Ink

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClusterScreen(onNode: (String) -> Unit) {
    val graph = LocalGraph.current
    val session by graph.session.state.collectAsStateWithLifecycle()
    val vm = graphModel(key = session?.profile?.id) { DashboardViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val monitor by graph.monitor.state.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<String?>(null) }
    AutoRefresh(vm::start, vm::stop)
    PullToRefreshBox(state.refreshing, vm::pull, Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("Cluster", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium, color = Ink.text)
                Text(state.clusterName ?: "Cluster", color = Ink.secondary)
            }
            item {
                val ramUsed = state.nodes.sumOf { it.mem }
                val ramTotal = state.nodes.sumOf { it.maxMem }
                val cpu = state.nodes.filter { it.online }.map { it.cpu }.average().let { if (it.isNaN()) 0.0 else it }
                val running = state.guests.count { it.status == "running" }
                val alerts = monitor.alerts.count { it.active }
                SurfaceCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        MiniStat("Quorum", if (state.quorate == false) "Lost" else "OK")
                        MiniStat("RAM", formatBytes(ramUsed))
                        MiniStat("CPU", formatPercent(cpu))
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        MiniStat("Services", "$running / ${state.guests.size}")
                        MiniStat("Alerts", if (alerts == 0) "None" else "$alerts")
                        MiniStat("Nodes", "${state.nodes.count { it.online }} / ${state.nodes.size}")
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("${formatBytes(ramUsed)} / ${formatBytes(ramTotal)} RAM", color = Ink.tertiary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
            }
            if (state.quorate == false) {
                item { NoteCard("This cluster does not have quorum. Some actions will fail until a majority of nodes are online.", Tone.Danger) }
            }
            state.error?.let { item { NoteCard(it, Tone.Danger) } }
            item {
                SurfaceCard {
                    Text("Topology", color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                    Text("Tap a node pod or Whole Cluster.", color = Ink.tertiary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    ClusterTopology(state.nodes, state.guests.groupBy { it.node }.mapValues { it.value.size }, selected) { selected = it }
                }
            }
            item {
                AnimatedContent(selected, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "inspector") { name ->
                    SurfaceCard(onClick = { name?.let(onNode) }) {
                        if (name == null) {
                            Text("Whole Cluster", color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                            Text("${state.nodes.count { it.online }} nodes online", color = Ink.secondary)
                            state.nodes.forEach { node ->
                                Text("${node.name} · ${if (node.online) "online" else "offline"} · CPU ${formatPercent(node.cpu)}", color = Ink.secondary)
                            }
                        } else {
                            val node = state.nodes.firstOrNull { it.name == name }
                            if (node != null) {
                                Text(node.name, color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                                StatusPill(if (node.online) "online" else "offline")
                                Spacer(Modifier.height(8.dp))
                                Meter("CPU", node.cpu.toFloat(), formatPercent(node.cpu), Ink.cpu)
                                Spacer(Modifier.height(6.dp))
                                Meter("RAM", memoryFraction(node.mem, node.maxMem), formatBytes(node.mem), Ink.ram)
                                Spacer(Modifier.height(8.dp))
                                Text("IP ${node.ip ?: "—"} · disk ${formatBytes(node.disk)}", color = Ink.secondary)
                                Text("${state.guests.count { it.node == node.name && it.status == "running" }} services running", color = Ink.tertiary)
                                Text("Open node details", color = Ink.focus, modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                }
            }
            item {
                SurfaceCard {
                    Text("RAM across nodes", color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    state.nodes.forEach { node ->
                        Meter(node.name.take(3), memoryFraction(node.mem, node.maxMem), formatBytes(node.mem), Ink.ram)
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
            item {
                SurfaceCard {
                    Text("Recent alerts", color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                    val active = monitor.alerts.filter { it.active }.take(4)
                    if (active.isEmpty()) Text("No active alerts.", color = Ink.secondary)
                    active.forEach { alert ->
                        Text(alert.title, color = Ink.text, modifier = Modifier.padding(top = 6.dp))
                        Text(alert.detail, color = Ink.secondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String) {
    Column {
        Text(label, color = Ink.tertiary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
        Text(value, color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun ClusterTopology(
    nodes: List<NodeInfo>,
    guests: Map<String, Int>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    Box(Modifier.fillMaxWidth().height(280.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val hub = Offset(size.width / 2f, size.height / 2f)
            nodes.forEachIndexed { index, _ ->
                val angle = Math.toRadians(-90.0 + index * (360.0 / nodes.size.coerceAtLeast(1)))
                val radius = size.minDimension * 0.34f
                val end = Offset(hub.x + (kotlin.math.cos(angle) * radius).toFloat(), hub.y + (kotlin.math.sin(angle) * radius).toFloat())
                drawLine(Ink.line, hub, end, strokeWidth = 3f, cap = StrokeCap.Round)
            }
            drawCircle(Ink.text, 9f, hub)
        }
        FilterPill("Whole Cluster", selected == null) { onSelect(null) }
        nodes.forEachIndexed { index, node ->
            val angle = Math.toRadians(-90.0 + index * (360.0 / nodes.size.coerceAtLeast(1)))
            NodePod(node, guests[node.name] ?: 0, selected == node.name, (kotlin.math.cos(angle) * 108).dp, (kotlin.math.sin(angle) * 86).dp) {
                onSelect(node.name)
            }
        }
    }
}

@Composable
private fun NodePod(node: NodeInfo, guests: Int, selected: Boolean, x: androidx.compose.ui.unit.Dp, y: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val border by animateColorAsState(if (selected) Ink.white else Ink.line, label = "pod")
    val scale by animateFloatAsState(if (selected) 1.03f else 1f, label = "scale")
    Column(
        Modifier
            .offset(x, y)
            .width(132.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Ink.field)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (node.online) Ink.ok else Ink.danger))
            Spacer(Modifier.width(6.dp))
            Text(node.name, color = Ink.text, style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
        }
        Text("CPU ${formatPercent(node.cpu)} · RAM ${formatBytes(node.mem)}", color = Ink.secondary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        Text("$guests guests · ${node.ip ?: "—"}", color = Ink.tertiary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        Text("disk ${formatBytes(node.disk)}", color = Ink.tertiary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height((scale * 0).dp))
    }
}
