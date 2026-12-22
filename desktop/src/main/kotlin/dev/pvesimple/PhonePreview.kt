package dev.pvesimple

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pocketpve.core.model.formatBytes
import dev.pocketpve.core.model.formatPercent
import dev.pocketpve.core.model.memoryFraction

@Composable
internal fun PhonePreview() {
    val cluster = DemoData.snapshot
    Column(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 16.dp)) {
            Text("Cluster", color = TextMain, fontSize = 26.sp)
            Text("home · quorum OK", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            Card {
                Text("RAM ${formatBytes(cluster.nodes.sumOf { it.mem })} / ${formatBytes(cluster.nodes.sumOf { it.maxMem })}", color = TextMain)
                Text("CPU ${formatPercent(cluster.nodes.map { it.cpu }.average())} · ${cluster.guests.count { it.status == "running" }} / ${cluster.guests.size} services", color = Muted)
                Text("1 active alert", color = Warn, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            Card {
                Text("Topology", color = TextMain)
                Spacer(Modifier.height(8.dp))
                cluster.nodes.forEach { node ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(RoundedCornerShape(99.dp)).background(Ok))
                        Spacer(Modifier.size(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(node.name, color = TextMain)
                            MiniMeter("CPU", node.cpu.toFloat(), formatPercent(node.cpu), TextMain)
                            MiniMeter("RAM", memoryFraction(node.mem, node.maxMem), formatBytes(node.mem), Ram)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Card {
                Text("Inspector · pve", color = TextMain)
                Text("192.168.4.41 · 3 services running", color = Muted)
                Text("Disk ${formatBytes(cluster.nodes.first().disk)}", color = Muted)
            }
        }
        Row(
            Modifier.fillMaxWidth().background(Surface).padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            listOf("Cluster", "Services", "Storage", "Alerts", "Settings").forEachIndexed { index, label ->
                Text(label, color = if (index == 0) TextMain else Muted, fontSize = 11.sp)
            }
        }
    }
}
