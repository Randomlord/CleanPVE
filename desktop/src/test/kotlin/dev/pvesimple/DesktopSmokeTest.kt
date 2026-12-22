package dev.pvesimple

import dev.pocketpve.core.monitor.AlertRule
import dev.pocketpve.core.monitor.FileMonitorStore
import dev.pocketpve.core.monitor.MonitorConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DesktopSmokeTest {
    @Test
    fun sharedMonitorStoreRoundTrip() {
        val dir = Files.createTempDirectory("cleanpve").toFile()
        val store = FileMonitorStore(dir)
        val config = MonitorConfig(backupStaleDays = 9, webhookKind = "ntfy", webhookUrl = "https://ntfy.sh/example")
        store.saveConfig(config)
        val loaded = store.loadConfig()
        assertEquals(9, loaded.backupStaleDays)
        assertEquals("ntfy", loaded.webhookKind)
        assertTrue(AlertRule.defaults().any { it.kind == "zfs-health" })
        assertTrue(loaded.dockerUrl.isBlank())
    }

    @Test
    fun desktopAlertsDegradeWithoutCrashing() {
        DesktopAlerts.installTray()
        DesktopAlerts.notify("CleanPVE", "Tray or notification service may be unavailable")
        DesktopAlerts.notify("Recovered: node", "pve is online")
    }
}
