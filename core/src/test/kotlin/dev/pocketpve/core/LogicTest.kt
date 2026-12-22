package dev.pocketpve.core

import dev.pocketpve.core.api.parseGuestConfig
import dev.pocketpve.core.api.parseRrd
import dev.pocketpve.core.api.parseSnapshots
import dev.pocketpve.core.api.parseTaskStatus
import dev.pocketpve.core.model.Guest
import dev.pocketpve.core.model.GuestFilter
import dev.pocketpve.core.model.GuestKind
import dev.pocketpve.core.model.GuestSort
import dev.pocketpve.core.model.PowerAction
import dev.pocketpve.core.model.arrangeGuests
import dev.pocketpve.core.model.availableActions
import dev.pocketpve.core.model.formatBytes
import dev.pocketpve.core.model.formatUptime
import dev.pocketpve.core.model.StorageInfo
import dev.pocketpve.core.model.parseConfigIps
import dev.pocketpve.core.model.parseEndpoint
import dev.pocketpve.core.model.parseLxcInterfaceIps
import dev.pocketpve.core.model.parseQemuAgentIps
import dev.pocketpve.core.model.parseTags
import dev.pocketpve.core.model.pickBackupStorage
import dev.pocketpve.core.model.primaryAction
import dev.pocketpve.core.model.qualifiedUser
import dev.pocketpve.core.model.sanitize
import dev.pocketpve.core.model.validSnapshotName
import dev.pocketpve.core.model.vncAvailable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test
    fun configExtractsDisksNicsAndGpuPassthrough() {
        val json = Json.parseToJsonElement(
            """
            {
              "cores": 8,
              "sockets": 1,
              "memory": 16384,
              "name": "bazzite",
              "vga": "none",
              "onboot": 1,
              "agent": "1",
              "tags": "gaming;gpu",
              "scsi0": "local-lvm:vm-301-disk-0,size=120G",
              "efidisk0": "local-lvm:vm-301-disk-1",
              "net0": "virtio=AA:BB:CC:DD:EE:FF,bridge=vmbr0",
              "hostpci0": "0000:01:00,pcie=1,x-vga=1",
              "usb0": "host=1234:5678"
            }
            """.trimIndent(),
        ).jsonObject
        val config = parseGuestConfig("qemu", json)
        assertEquals(8, config.vcpus)
        assertEquals(16384L, config.memoryMb)
        assertEquals(listOf("scsi0", "efidisk0"), config.disks.map { it.key })
        assertEquals("net0", config.nics.single().key)
        assertEquals(listOf("pci", "usb"), config.passthrough.map { it.kind })
        assertFalse(config.vncAvailable)
        assertTrue(config.hasPciPassthrough)
        assertTrue(config.onboot)
        assertEquals(listOf("gaming", "gpu"), config.tags)
    }

    @Test
    fun vgaDefaultsAndSerial() {
        assertTrue(vncAvailable(null))
        assertTrue(vncAvailable("std"))
        assertFalse(vncAvailable("none"))
        assertFalse(vncAvailable("serial0"))
    }

    @Test
    fun rrdDropsEmptyPointsAndKeepsRates() {
        val array = Json.parseToJsonElement(
            """
            [
              {"time": 100, "cpu": 0.25, "maxcpu": 4, "mem": 10, "maxmem": 40, "netin": 5, "netout": 6, "diskread": 7, "diskwrite": 8},
              {"time": 160},
              {"time": 220, "cpu": null, "mem": 12, "maxmem": 40}
            ]
            """.trimIndent(),
        ).jsonArray
        val points = parseRrd(array)
        assertEquals(2, points.size)
        assertEquals(0.25, points[0].cpu)
        assertEquals(5.0, points[0].netIn)
        assertEquals(12.0, points[1].mem)
    }

    @Test
    fun snapshotsMarkCurrent() {
        val array = Json.parseToJsonElement(
            """
            [
              {"name":"current","description":"now","running":1},
              {"name":"before","description":"upgrade","snaptime":1700000000,"vmstate":1,"parent":""}
            ]
            """.trimIndent(),
        ).jsonArray
        val snaps = parseSnapshots(array)
        assertTrue(snaps.first { it.name == "current" }.current)
        assertTrue(snaps.first { it.name == "before" }.vmstate)
        assertFalse(validSnapshotName("current"))
        assertTrue(validSnapshotName("before"))
        assertFalse(validSnapshotName("bad name"))
    }

    @Test
    fun taskStatus() {
        val running = parseTaskStatus(Json.parseToJsonElement("""{"status":"running","type":"qmstart","id":"301"}""").jsonObject)
        assertTrue(running.running)
        val ok = parseTaskStatus(Json.parseToJsonElement("""{"status":"stopped","exitstatus":"OK"}""").jsonObject)
        assertTrue(ok.success)
        val failed = parseTaskStatus(Json.parseToJsonElement("""{"status":"stopped","exitstatus":"command failed"}""").jsonObject)
        assertTrue(failed.failed)
    }

    @Test
    fun favoritesStayOnTopAndFiltersWork() {
        val guests = listOf(
            guest(301, "bazzite", "pve3", GuestKind.QEMU, "stopped", cpu = 0.0),
            guest(101, "emby", "pve", GuestKind.LXC, "running", cpu = 0.9),
            guest(104, "tailscale", "pve", GuestKind.LXC, "running", cpu = 0.1),
        )
        val favorites = listOf("qemu:pve3:301")
        val arranged = arrangeGuests(guests, favorites, "", GuestFilter.ALL, GuestSort.CPU)
        assertEquals(listOf(301, 101, 104), arranged.map { it.vmid })
        val onlyVm = arrangeGuests(guests, favorites, "baz", GuestFilter.VMS, GuestSort.NAME)
        assertEquals(listOf(301), onlyVm.map { it.vmid })
        val running = arrangeGuests(guests, emptyList(), "", GuestFilter.RUNNING, GuestSort.NAME)
        assertEquals(listOf("emby", "tailscale"), running.map { it.name })
    }

    @Test
    fun powerActions() {
        val stopped = guest(301, "bazzite", "pve3", GuestKind.QEMU, "stopped", 0.0)
        assertEquals(PowerAction.START, primaryAction(stopped))
        assertEquals(setOf(PowerAction.START), availableActions(stopped))
        val running = stopped.copy(status = "running")
        assertEquals(PowerAction.SHUTDOWN, primaryAction(running))
        assertTrue(PowerAction.STOP in availableActions(running))
        assertTrue(PowerAction.SUSPEND in availableActions(running))
        val paused = stopped.copy(status = "paused")
        assertEquals(PowerAction.RESUME, primaryAction(paused))
        val locked = running.copy(lock = "backup")
        assertTrue(availableActions(locked).isEmpty())
        assertNull(primaryAction(locked))
        val template = stopped.copy(template = true)
        assertTrue(availableActions(template).isEmpty())
    }

    @Test
    fun guestIpsAndBackupStorage() {
        val nics = parseGuestConfig(
            "lxc",
            Json.parseToJsonElement("""{"net0":"name=eth0,bridge=vmbr0,ip=192.168.4.50/24,gw=192.168.4.1"}""").jsonObject,
        ).nics
        assertEquals(listOf("192.168.4.50"), parseConfigIps(nics))
        val lxc = parseLxcInterfaceIps(
            Json.parseToJsonElement("""[{"name":"lo","inet":"127.0.0.1/8"},{"name":"eth0","inet":"192.168.4.51/24"}]""").jsonArray,
        )
        assertEquals(listOf("192.168.4.51"), lxc)
        val qemu = parseQemuAgentIps(
            Json.parseToJsonElement(
                """{"result":[{"name":"lo","ip-addresses":[{"ip-address":"127.0.0.1","ip-address-type":"ipv4"}]},{"name":"eth0","ip-addresses":[{"ip-address":"192.168.4.60","ip-address-type":"ipv4"}]}]}""",
            ),
        )
        assertEquals(listOf("192.168.4.60"), qemu)
        val stores = listOf(
            StorageInfo("local-lvm", "pve", "lvmthin", "images,rootdir", 1, 10, false, true),
            StorageInfo("local", "pve", "dir", "iso,backup,vztmpl", 1, 10, false, true),
            StorageInfo("nfs-bak", "pve2", "nfs", "backup", 1, 10, true, true),
        )
        assertEquals("local", pickBackupStorage(stores, "pve", null)?.name)
        assertEquals("nfs-bak", pickBackupStorage(stores, "pve", "nfs-bak")?.name)
    }

    @Test
    fun formattingAndEndpoint() {
        assertEquals("1 KB", formatBytes(1024))
        assertEquals("16 GB", formatBytes(16L * 1024 * 1024 * 1024))
        assertEquals("1d 2h", formatUptime(86_400 + 7_200))
        assertEquals(listOf("gaming", "gpu"), parseTags("gaming;gpu"))
        assertEquals("root@pam", qualifiedUser("root", "pam"))
        assertEquals("root@pam", qualifiedUser("root@pam", "pve"))
        assertEquals("192.168.4.41", parseEndpoint("https://192.168.4.41:8006/", 8006).host)
        assertEquals(8006, parseEndpoint("https://192.168.4.41:8006/", 443).port)
        assertEquals(443, parseEndpoint("pve.local", 443).port)
        assertTrue(sanitize("wss://h/ws?vncticket=abc+def").contains("vncticket=***"))
        assertFalse(sanitize("wss://h/ws?vncticket=abc+def").contains("abc+def"))
    }

    private fun guest(
        vmid: Int,
        name: String,
        node: String,
        kind: GuestKind,
        status: String,
        cpu: Double,
    ) = Guest(kind, node, vmid, name, status, cpu, 4, 0, 1024, 0, 0, 0, emptyList(), false, null, null)
}
