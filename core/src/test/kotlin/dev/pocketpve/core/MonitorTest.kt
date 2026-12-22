package dev.pocketpve.core

import dev.pocketpve.core.monitor.AlertEngine
import dev.pocketpve.core.monitor.BackupItem
import dev.pocketpve.core.monitor.CheckSample
import dev.pocketpve.core.monitor.DiskInfo
import dev.pocketpve.core.monitor.FailedTask
import dev.pocketpve.core.monitor.GuestHealth
import dev.pocketpve.core.monitor.HealthSnapshot
import dev.pocketpve.core.monitor.MonitorConfig
import dev.pocketpve.core.monitor.MonitorState
import dev.pocketpve.core.monitor.NodeHealth
import dev.pocketpve.core.monitor.ServiceMonitor
import dev.pocketpve.core.monitor.SmartAttribute
import dev.pocketpve.core.monitor.SmartReport
import dev.pocketpve.core.monitor.UptimeChecker
import dev.pocketpve.core.monitor.Webhooks
import dev.pocketpve.core.monitor.ZfsPool
import dev.pocketpve.core.monitor.backupAgeDays
import dev.pocketpve.core.monitor.latestBackupByGuest
import dev.pocketpve.core.monitor.monitorTransition
import dev.pocketpve.core.monitor.parseBackups
import dev.pocketpve.core.monitor.parseDisks
import dev.pocketpve.core.monitor.parseDocker
import dev.pocketpve.core.monitor.parseSmart
import dev.pocketpve.core.monitor.parseZfs
import dev.pocketpve.core.monitor.rawCount
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorTest {
    @Test
    fun parsesSmartZfsAndBackupAge() {
        val disks = parseDisks(
            "pve",
            Json.parseToJsonElement(
                """[{"devpath":"/dev/sda","model":"Samsung","size":1000,"health":"PASSED","wearout":8,"type":"ssd"}]""",
            ).jsonArray,
        )
        assertEquals(8, disks.single().wearout)
        val smart = parseSmart(
            "pve",
            "/dev/sda",
            Json.parseToJsonElement(
                """{"health":"PASSED","attributes":[
                  {"id":5,"name":"Reallocated_Sector_Ct","raw":"2"},
                  {"id":197,"name":"Current_Pending_Sector","raw":"1 (Min/Max 0/1)"},
                  {"id":198,"name":"Offline_Uncorrectable","raw":"0"}
                ]}""",
            ).jsonObject,
        )
        assertEquals(3L, smart.badSectors)
        assertEquals(1L, rawCount("1 (Min/Max 0/1)"))
        val pools = parseZfs(
            "pve",
            Json.parseToJsonElement("""[{"name":"Raid1","health":"DEGRADED","size":1000,"alloc":900,"free":100}]""").jsonArray,
        )
        assertEquals("DEGRADED", pools.single().health)
        assertEquals(90.0, pools.single().usedPercent, 0.01)
        val backups = parseBackups(
            "pve",
            "backup",
            Json.parseToJsonElement(
                """[
                  {"volid":"backup:backup/vzdump-lxc-101-2026_12_01-03_00_00.tar.zst","ctime":1000,"size":10},
                  {"volid":"backup:backup/vzdump-qemu-301-2026_12_10-03_00_00.vma.zst","vmid":301,"ctime":5000,"size":20}
                ]""",
            ).jsonArray,
        )
        assertEquals(101, backups.first().vmid)
        val latest = latestBackupByGuest(backups)
        assertEquals(5000L, latest[301]?.ctime)
        assertEquals(1.0, backupAgeDays(latest[301], 5000 + 86_400)!!, 0.01)
    }

    @Test
    fun alertRulesOpenAndRecover() {
        val config = MonitorConfig()
        val now = 1_700_000_000_000L
        val snapshot = HealthSnapshot(
            nodes = listOf(NodeHealth("pve", true, 95.0, 40.0, 10.0, 20.0)),
            guests = listOf(
                GuestHealth("lxc:pve:101", "emby", "pve", "lxc", 101, "stopped", false, 0.0, 0.0, null),
                GuestHealth("qemu:pve3:301", "bazzite", "pve3", "qemu", 301, "stopped", false, 0.0, 0.0, null),
            ),
            disks = listOf(DiskInfo("pve", "/dev/sda", "Samsung", "S1", 1000, "PASSED", 8, "ssd")),
            smart = listOf(
                SmartReport("pve", "/dev/sda", "PASSED", listOf(SmartAttribute(5, "Reallocated_Sector_Ct", "4", 4)), null),
            ),
            pools = listOf(ZfsPool("pve", "Raid1", "DEGRADED", 1000, 400, 600)),
            backups = listOf(BackupItem("x", 101, now / 1000 - 10 * 86_400, 1, "backup", "pve")),
            failedTasks = listOf(FailedTask("UPID:pve:1", "pve", "vzdump", "101", "job errors", now / 1000)),
            checks = listOf(
                ServiceMonitor("emby", "Emby", "http", "http://emby.local") to CheckSample(now, false, 12, "HTTP 502"),
            ),
        )
        val previous = MonitorState(lastGuestStatus = mapOf("lxc:pve:101" to "running", "qemu:pve3:301" to "stopped"))
        val conditions = AlertEngine.conditions(snapshot, config, previous.lastGuestStatus, emptySet(), now / 1000)
        assertTrue(conditions.any { it.key == "node-cpu:pve" && it.firing })
        assertTrue(conditions.any { it.key == "guest-stopped:lxc:pve:101" && it.firing })
        assertFalse(conditions.any { it.key == "guest-stopped:qemu:pve3:301" && it.firing })
        assertTrue(conditions.any { it.key == "smart-sectors:pve:/dev/sda" && it.firing })
        assertTrue(conditions.any { it.key == "smart-wear:pve:/dev/sda" && it.firing })
        assertTrue(conditions.any { it.key == "zfs-health:pve:Raid1" && it.firing })
        assertTrue(conditions.any { it.key == "backup-stale:101" && it.firing })
        assertTrue(conditions.any { it.key == "backup-stale:301" && it.firing })
        assertTrue(conditions.any { it.key == "service-down:emby" && it.firing })
        assertTrue(conditions.any { it.key == "task-failed:UPID:pve:1" && it.firing })

        val opened = AlertEngine.reconcile(previous, conditions, config.rules, now)
        assertTrue(opened.opened.any { it.id == "node-cpu:pve" })
        val acked = AlertEngine.acknowledge(opened.state, "node-cpu:pve")
        assertTrue(acked.alerts.first { it.id == "node-cpu:pve" }.acknowledged)

        val healthy = snapshot.copy(
            nodes = listOf(NodeHealth("pve", true, 10.0, 40.0, 10.0, 20.0)),
            guests = snapshot.guests.map { it.copy(status = "running") },
            smart = listOf(SmartReport("pve", "/dev/sda", "PASSED", listOf(SmartAttribute(5, "x", "0", 0)), null)),
            disks = listOf(DiskInfo("pve", "/dev/sda", "Samsung", "S1", 1000, "PASSED", 90, "ssd")),
            pools = listOf(ZfsPool("pve", "Raid1", "ONLINE", 1000, 400, 600)),
            backups = listOf(
                BackupItem("a", 101, now / 1000, 1, "backup", "pve"),
                BackupItem("b", 301, now / 1000, 1, "backup", "pve"),
            ),
            failedTasks = emptyList(),
            checks = listOf(ServiceMonitor("emby", "Emby", "http", "http://emby.local") to CheckSample(now, true, 8, "HTTP 200")),
        )
        val cleared = AlertEngine.conditions(healthy, config, mapOf("lxc:pve:101" to "running", "qemu:pve3:301" to "running"), setOf("UPID:pve:1"), now / 1000)
        val recovered = AlertEngine.reconcile(acked, cleared, config.rules, now + 1)
        assertTrue(recovered.recovered.any { it.id == "node-cpu:pve" })
        assertTrue(recovered.state.alerts.none { it.id == "node-cpu:pve" })
        assertTrue(recovered.state.alerts.any { it.id == "task-failed:UPID:pve:1" })
    }

    @Test
    fun uptimeTransitionsAndHttpCheck() {
        assertEquals("down", monitorTransition(true, false))
        assertEquals("recovered", monitorTransition(false, true))
        assertEquals(null, monitorTransition(true, true))
        assertEquals("down", monitorTransition(null, false))

        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        server.enqueue(MockResponse().setResponseCode(503).setBody("no"))
        server.start()
        try {
            val monitor = ServiceMonitor("emby", "Emby", "http", server.url("/").toString())
            val up = runBlocking { UptimeChecker.check(monitor) }
            assertTrue(up.up)
            val down = runBlocking { UptimeChecker.check(monitor) }
            assertFalse(down.up)
            assertEquals("recovered", monitorTransition(false, up.up))
            assertEquals("down", monitorTransition(up.up, down.up))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun dockerPayloadAndWebhookBodies() {
        val docker = parseDocker(
            """[{"Names":["/emby"],"State":"running","Status":"Up 2 hours (unhealthy)"}]""",
        )
        assertEquals("emby", docker.single().name)
        assertEquals("unhealthy", docker.single().health)
        val generic = parseDocker("""{"containers":[{"name":"sonarr","state":"running","health":"healthy"}]}""")
        assertEquals("healthy", generic.single().health)

        val alert = dev.pocketpve.core.monitor.AlertRecord(
            "service-down:emby", "service-down", "critical", "Emby is down", "HTTP 502", "emby", 1, 1,
        )
        val discord = Webhooks.request("discord", "https://example.invalid/hook", alert, false)!!
        val buffer = okio.Buffer()
        discord.body!!.writeTo(buffer)
        assertTrue(buffer.readUtf8().contains("Emby is down"))
        val ntfy = Webhooks.request("ntfy", "https://example.invalid/topic", alert, true)!!
        assertEquals("Recovered: Emby is down", ntfy.header("Title"))
    }
}
