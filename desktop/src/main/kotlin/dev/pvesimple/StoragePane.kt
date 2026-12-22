package dev.pvesimple

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pocketpve.core.model.ClusterSnapshot
import dev.pocketpve.core.model.StorageInfo
import dev.pocketpve.core.model.formatBytes
import dev.pocketpve.core.monitor.HealthSnapshot
import dev.pocketpve.core.monitor.MonitorConfig
import kotlin.math.atan2
import kotlin.math.hypot

@Composable
internal fun StoragePane(cluster: ClusterSnapshot?, snapshot: HealthSnapshot?, config: MonitorConfig) {
    var tab by remember { mutableStateOf("Visual Ring") }
    Text("Storage", color = TextMain, fontSize = 28.sp)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Visual Ring", tab == "Visual Ring") { tab = "Visual Ring" }
        Chip("Drive Health & SMART", tab == "Drive Health & SMART") { tab = "Drive Health & SMART" }
    }
    Spacer(Modifier.height(12.dp))
    AnimatedContent(tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "storage-tab") { current ->
        if (current == "Visual Ring") RingView(cluster) else SmartView(snapshot, config)
    }
}

@Composable
private fun RingView(cluster: ClusterSnapshot?) {
    val pools = cluster?.storage.orEmpty().filter { it.total > 0 }
    if (pools.isEmpty()) {
        Text("No storage pools reported yet.", color = Muted)
        return
    }
    var selected by remember { mutableStateOf(pools.first().node + "/" + pools.first().name) }
    val current = pools.firstOrNull { it.node + "/" + it.name == selected } ?: pools.first()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Donut(pools, selected) { selected = it }
        Card(Modifier.weight(1f)) {
            Text("Pool Inspector", color = Muted, fontSize = 12.sp)
            Text(current.name, color = TextMain, fontSize = 22.sp)
            Text("${current.plugin ?: "storage"} on ${current.node}", color = Muted)
            Spacer(Modifier.height(8.dp))
            Text("Used ${formatBytes(current.used)} · free ${formatBytes((current.total - current.used).coerceAtLeast(0))}", color = TextMain)
            Text("Health ${if (current.active) "available" else "inactive"} · ${if (current.shared) "shared" else "local"}", color = if (current.active) Ok else Warn)
            Text("Content ${current.content ?: "—"}", color = Muted)
            val residents = cluster?.guests?.filter { it.node == current.node }.orEmpty()
            Spacer(Modifier.height(8.dp))
            Text("On this node", color = Muted, fontSize = 12.sp)
            if (residents.isEmpty()) Text("No guests listed.", color = Muted)
            residents.take(8).forEach { guest ->
                Text("${guest.displayName} · ${guest.kind.label} ${guest.vmid} · ${guest.status}", color = TextMain, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun Donut(pools: List<StorageInfo>, selected: String, onSelect: (String) -> Unit) {
    val total = pools.sumOf { it.total }.coerceAtLeast(1)
    val selectedSweep by animateFloatAsState(if (selected.isNotBlank()) 1f else 1f, label = "donut")
    Canvas(
        Modifier.size(280.dp).pointerInput(pools, selected) {
            detectTapGestures { offset ->
                val cx = size.width / 2f
                val cy = size.height / 2f
                val dx = offset.x - cx
                val dy = offset.y - cy
                val dist = hypot(dx, dy)
                val min = minOf(size.width, size.height).toFloat()
                if (dist < min * 0.22f || dist > min * 0.5f) return@detectTapGestures
                var angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                angle = (angle + 360f + 90f) % 360f
                var cursor = 0f
                pools.forEach { pool ->
                    val sweep = pool.total.toFloat() / total.toFloat() * 360f
                    if (angle >= cursor && angle < cursor + sweep) onSelect(pool.node + "/" + pool.name)
                    cursor += sweep
                }
            }
        },
    ) {
        val stroke = size.minDimension * 0.16f
        var start = -90f
        pools.forEachIndexed { index, pool ->
            val sweep = pool.total.toFloat() / total.toFloat() * 360f
            val key = pool.node + "/" + pool.name
            val extra = if (key == selected) 10f * selectedSweep else 0f
            drawArc(
                color = SliceColors[index % SliceColors.size],
                startAngle = start,
                sweepAngle = (sweep - 2f).coerceAtLeast(1f),
                useCenter = false,
                topLeft = Offset(stroke / 2f - extra / 2f, stroke / 2f - extra / 2f),
                size = Size(size.width - stroke + extra, size.height - stroke + extra),
                style = Stroke(width = stroke + extra, cap = StrokeCap.Butt),
            )
            start += sweep
        }
    }
}

@Composable
private fun SmartView(snapshot: HealthSnapshot?, config: MonitorConfig) {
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
            if (smart != null) {
                Text(
                    "Reallocated ${smart.reallocated} · pending ${smart.pending} · uncorrectable ${smart.uncorrectable}",
                    color = if (smart.badSectors > 0) Danger else Muted,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
