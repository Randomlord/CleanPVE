package dev.pvesimple

import dev.pocketpve.core.model.ClusterInfo
import dev.pocketpve.core.model.ClusterSnapshot
import dev.pocketpve.core.model.Guest
import dev.pocketpve.core.model.GuestKind
import dev.pocketpve.core.model.NodeInfo
import dev.pocketpve.core.model.StorageInfo
import dev.pocketpve.core.model.TaskInfo
import dev.pocketpve.core.monitor.AlertRecord
import dev.pocketpve.core.monitor.BackupItem
import dev.pocketpve.core.monitor.DiskInfo
import dev.pocketpve.core.monitor.DockerContainer
import dev.pocketpve.core.monitor.HealthSnapshot
import dev.pocketpve.core.monitor.MonitorState
import dev.pocketpve.core.monitor.SmartReport
import dev.pocketpve.core.monitor.ZfsPool

internal object DemoData {
    val snapshot = ClusterSnapshot(
        info = ClusterInfo("home", true, 3),
        nodes = listOf(
            NodeInfo("pve", true, 0.18, 8, 9_200_000_000, 32_000_000_000, 48_000_000_000, 120_000_000_000, 864_000, "192.168.4.41", true),
            NodeInfo("pve2", true, 0.31, 8, 14_400_000_000, 32_000_000_000, 70_000_000_000, 240_000_000_000, 640_000, "192.168.4.40", false),
            NodeInfo("pve3", true, 0.22, 16, 11_000_000_000, 64_000_000_000, 90_000_000_000, 500_000_000_000, 420_000, "192.168.4.42", false),
        ),
        guests = listOf(
            guest(GuestKind.LXC, "pve", 101, "emby", "running", 0.08, 1_200_000_000, 4_000_000_000, listOf("media")),
            guest(GuestKind.LXC, "pve", 105, "arr", "running", 0.12, 2_400_000_000, 6_000_000_000, listOf("media")),
            guest(GuestKind.LXC, "pve", 108, "pihole", "running", 0.02, 180_000_000, 512_000_000, listOf("dns")),
            guest(GuestKind.LXC, "pve2", 110, "homeassistant", "running", 0.06, 900_000_000, 2_000_000_000, listOf("home")),
            guest(GuestKind.LXC, "pve2", 112, "portainer", "running", 0.04, 420_000_000, 1_000_000_000, listOf("ops")),
            guest(GuestKind.QEMU, "pve3", 301, "bazzite", "stopped", 0.0, 0, 16_000_000_000, listOf("gaming")),
            guest(GuestKind.LXC, "pve3", 120, "vault", "running", 0.03, 360_000_000, 1_000_000_000, listOf("finance")),
        ),
        storage = listOf(
            StorageInfo("local-lvm", "pve", "lvmthin", "images,rootdir", 42_000_000_000, 120_000_000_000, false, true),
            StorageInfo("local", "pve", "dir", "iso,backup,vztmpl", 18_000_000_000, 80_000_000_000, false, true),
            StorageInfo("tank", "pve2", "zfspool", "images,rootdir", 160_000_000_000, 400_000_000_000, false, true),
            StorageInfo("backup", "pve2", "nfs", "backup", 220_000_000_000, 800_000_000_000, true, true),
            StorageInfo("local-lvm", "pve3", "lvmthin", "images,rootdir", 90_000_000_000, 480_000_000_000, false, true),
        ),
    )

    val health = HealthSnapshot(
        disks = listOf(
            DiskInfo("pve", "/dev/nvme0n1", "Samsung 980 PRO", "S1", 1_000_000_000_000, "PASSED", 96, "nvme"),
            DiskInfo("pve2", "/dev/sda", "WD Red Plus", "W1", 4_000_000_000_000, "PASSED", null, "hdd"),
            DiskInfo("pve3", "/dev/nvme0n1", "Crucial P3", "C1", 2_000_000_000_000, "PASSED", 91, "nvme"),
        ),
        smart = listOf(
            SmartReport("pve", "/dev/nvme0n1", "PASSED", emptyList(), null),
            SmartReport("pve2", "/dev/sda", "PASSED", emptyList(), null),
            SmartReport("pve3", "/dev/nvme0n1", "PASSED", emptyList(), null),
        ),
        pools = listOf(
            ZfsPool("pve2", "tank", "ONLINE", 400_000_000_000, 160_000_000_000, 240_000_000_000),
        ),
        backups = listOf(
            BackupItem("local:backup/vzdump-lxc-101.zst", 101, System.currentTimeMillis() / 1000 - 86_400, 2_000_000_000, "local", "pve"),
        ),
        containers = listOf(
            DockerContainer("sonarr", "running", "Up 12 days", "healthy"),
            DockerContainer("radarr", "running", "Up 12 days", "healthy"),
            DockerContainer("prowlarr", "running", "Up 12 days", null),
            DockerContainer("seerr", "exited", "Exited (0) 2 days ago", null),
        ),
    )

    val monitor = MonitorState(
        alerts = listOf(
            AlertRecord("backup-stale:301", "backup-stale", "warning", "bazzite backup is stale", "Newest backup is 11 days old", "pve3", 1, 1),
        ),
        lastPollAt = System.currentTimeMillis(),
    )

    val tasks = listOf(
        TaskInfo("UPID:pve:1:1:vzdump:101:root@pam:", "pve", "vzdump", "101", "cleanpve@pam", "OK", 1_735_000_000, 1_735_000_080, "OK"),
        TaskInfo("UPID:pve2:1:2:vzstart:110:root@pam:", "pve2", "vzstart", "110", "root@pam", "OK", 1_734_990_000, 1_734_990_008, "OK"),
        TaskInfo("UPID:pve3:1:3:qmshutdown:301:root@pam:", "pve3", "qmshutdown", "301", "root@pam", "OK", 1_734_980_000, 1_734_980_020, "OK"),
    )

    val ips = mapOf(
        "lxc:pve:101" to "192.168.4.50",
        "lxc:pve:105" to "192.168.4.55",
        "lxc:pve:108" to "192.168.4.53",
        "lxc:pve2:110" to "192.168.4.60",
        "lxc:pve2:112" to "192.168.4.62",
        "lxc:pve3:120" to "192.168.4.70",
    )

    val web = mapOf(
        "lxc:pve:101" to listOf(demoUi("Emby", "http://192.168.4.50:8096/", 8096, true)),
        "lxc:pve:105" to listOf(
            demoUi("Sonarr", "http://192.168.4.55:8989/", 8989, true),
            demoUi("Radarr", "http://192.168.4.55:7878/", 7878, true),
            demoUi("Prowlarr", "http://192.168.4.55:9696/", 9696, true),
            demoUi("Seerr", "http://192.168.4.55:5055/", 5055, false),
        ),
        "lxc:pve:108" to listOf(demoUi("Pi-hole", "http://192.168.4.53:80/admin", 80, true)),
        "lxc:pve2:110" to listOf(demoUi("Home Assistant", "http://192.168.4.60:8123/", 8123, true)),
        "lxc:pve2:112" to listOf(demoUi("Portainer", "http://192.168.4.62:9000/", 9000, true)),
        "lxc:pve3:120" to listOf(demoUi("Vault Finance", "http://192.168.4.70:3000/", 3000, true)),
    )

    private fun guest(
        kind: GuestKind,
        node: String,
        vmid: Int,
        name: String,
        status: String,
        cpu: Double,
        mem: Long,
        maxMem: Long,
        tags: List<String>,
    ) = Guest(kind, node, vmid, name, status, cpu, 4, mem, maxMem, 8_000_000_000, 32_000_000_000, if (status == "running") 86_400 else 0, tags, false, null, null)

    private fun demoUi(name: String, url: String, port: Int, up: Boolean) =
        dev.pocketpve.core.monitor.DiscoveredWebUi(name, url, port, up)
}
