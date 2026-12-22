# CleanPVE

**CleanPVE** is a clean Proxmox VE cluster manager, health monitor, and alerting suite for Android and desktop (Linux, Intel and Apple Silicon macOS, and Windows). It is one product with two clients: a phone app and a desktop app that share the same API client, certificate pinning, and monitoring engine.

Source: [Randomlord/CleanPVE](https://github.com/Randomlord/CleanPVE)

- **Android client.** Near-black, flat, built for a phone. Cluster, Services, Storage, Alerts, Settings, consoles, a home-screen widget, and a Quick Settings tile.
- **Desktop client.** Same dark layout for 64-bit Linux, Apple Silicon and Intel macOS, and 64-bit Windows, with a sidebar for Cluster, Services, Storage, Alerts, and Settings.

Both talk to `https://<host>:8006/api2/json`. Point them at any node. That node proxies the others, so one connection covers `pve`, `pve2`, and `pve3` while that node is up. If a Tailscale subnet router advertises `192.168.4.0/22`, use the LAN address, for example `192.168.4.41`.

## CleanPVE v0.2.0

v0.2.0 consolidates both clients onto five tabs: **Cluster**, **Services**, **Storage**, **Alerts**, and **Settings**.

- **Cluster.** A header strip for quorum, RAM, CPU, running services, and alerts, plus a topology of clickable node pods and an inspector for the whole cluster or one node.
- **Services.** Every VM and LXC, with node filters, search, auto-discovered Web UIs, optional Docker containers, an in-app Shell, and one-click Backup.
- **Storage.** An interactive ring of storage pools and a Drive Health & SMART sub-tab for wear, reallocated sectors, and pass/warning status.
- **Alerts.** Monitor rules, notifications, service checks, and recent cluster tasks.
- **Settings.** Server connection, API token, certificate pinning, default backup storage, and optional Docker endpoints.

![Cluster overview with topology, inspector, RAM bars, and recent activity](docs/screenshots/cluster-overview.png)

*Cluster overview: unified header, node topology, inspector, RAM distribution, and recent alerts.*

![Storage ring chart and pool inspector](docs/screenshots/storage-donut.png)

*Storage Visual Ring: click a slice to inspect the pool, node, used and free space, and guests on that node.*

![Services tab with multi Web UI pills, Shell, Backup, and Docker containers](docs/screenshots/services-webui-shell-backup.png)

*Services: node filters, Open Web UI / Web UIs (N), Open Shell, one-click Backup, and optional Docker containers.*

![Android Cluster tab with the five-tab bottom bar](docs/screenshots/android-cluster.png)

*Android Cluster tab with the same five-tab layout, header metrics, node topology, and inspector.*

## Downloads

Installers are published on [GitHub Releases](https://github.com/Randomlord/CleanPVE/releases). The rolling [`latest`](https://github.com/Randomlord/CleanPVE/releases/tag/latest) build tracks `main`.

| Platform | File |
| --- | --- |
| Android | [CleanPVE-android.apk](https://github.com/Randomlord/CleanPVE/releases/latest/download/CleanPVE-android.apk) |
| macOS, Apple Silicon and Intel | [CleanPVE-macos-universal.dmg](https://github.com/Randomlord/CleanPVE/releases/latest/download/CleanPVE-macos-universal.dmg) |
| Windows x64 | [CleanPVE-windows-x64.msi](https://github.com/Randomlord/CleanPVE/releases/latest/download/CleanPVE-windows-x64.msi) |
| Ubuntu / Debian | [CleanPVE-linux-x64.deb](https://github.com/Randomlord/CleanPVE/releases/latest/download/CleanPVE-linux-x64.deb) |
| Fedora / RHEL / openSUSE | [CleanPVE-linux-x64.rpm](https://github.com/Randomlord/CleanPVE/releases/latest/download/CleanPVE-linux-x64.rpm) |
| Other Linux distros | [CleanPVE-linux-x64.tar.gz](https://github.com/Randomlord/CleanPVE/releases/latest/download/CleanPVE-linux-x64.tar.gz) |

The macOS DMG is unsigned. After dragging `CleanPVE.app` to Applications, clear Gatekeeper quarantine with `xattr -cr /Applications/CleanPVE.app`, or Right-Click the app and choose Open.

## CleanPVE on Android

Sideload the debug APK:

```bash
adb install -r CleanPVE-android.apk
```

Allow installs from the file manager if you copy the APK onto the phone. Android 8 or newer. A reinstall signed with a different key requires uninstalling first, which removes saved secrets.

The bottom bar is Cluster, Services, Storage, Alerts, and Settings. Nodes and the cluster task log stay reachable from Settings and Alerts. Start a stopped service with one tap. Shutdown, reboot, and suspend ask first. Force stop asks you to type the guest name. A service page has hour, day, and week graphs, config, snapshots, task logs, Backup, and Open Shell. Consoles use bundled noVNC for VMs and xterm.js for containers and nodes.

A home-screen widget and a Quick Settings tile start a favorite guest immediately and ask before shutting it down. Pick that guest in Settings.

## CleanPVE on the desktop

Requirements: 64-bit Linux, an Apple Silicon or Intel Mac, or 64-bit Windows, and Java if you run from source. The packaged app bundles its own runtime. The release DMG is universal and runs natively on both Mac architectures.

From a checkout:

```bash
./gradlew :desktop:run
```

On Windows use `gradlew.bat :desktop:run`.

Packaged builds:

```bash
# macOS, on that Mac. An Intel or Apple Silicon host builds that architecture only.
./gradlew :desktop:createDistributable :desktop:packageDmg

# Windows
gradlew.bat :desktop:packageMsi :desktop:packageExe

# Linux, on Linux. Install rpm and fakeroot first so jpackage can write both packages.
# Ubuntu/Debian: sudo apt-get install -y rpm fakeroot
./gradlew :desktop:packageDeb :desktop:packageRpm :desktop:createDistributable
```

Outputs land under `desktop/build/compose/binaries/main/` as `CleanPVE` packages on macOS and Windows, and as `cleanpve` `.deb` / `.rpm` packages on Linux.

## CleanPVE on Linux

Install the Debian package on Ubuntu or Debian:

```bash
sudo apt install ./CleanPVE-linux-x64.deb
# or, from a local Gradle build:
sudo apt install ./cleanpve_*.deb
```

Install the RPM on Fedora, RHEL, or openSUSE:

```bash
sudo dnf install ./CleanPVE-linux-x64.rpm
# or, from a local Gradle build:
sudo dnf install ./cleanpve-*.rpm
```

On other distros, unpack the portable tarball and run the bundled launcher:

```bash
tar -xzf CleanPVE-linux-x64.tar.gz
./CleanPVE/bin/CleanPVE
```

The packages install a `CleanPVE` menu entry. Desktop alerts use the system tray when the environment provides one. On GNOME, KDE, Wayland, X11, or a session without a tray, CleanPVE falls back to `notify-send` when that tool is installed, and keeps every alert on the Alerts page if neither path is available.

The sidebar is Cluster, Services, Storage, Alerts, and Settings. Services can be started, shut down, rebooted, stopped, suspended, resumed, backed up, and opened in an in-app Shell. Destructive actions ask first, and force stop asks you to type the guest name.

Desktop secrets are stored in `~/.cleanpve`, with the secret file readable only by your user. That is not the Android Keystore. The certificate is still pinned before the secret is sent.

## API token

A token is the recommended login. On any node, as root:

```bash
pveum role add CleanPVE -privs "VM.Audit,VM.PowerMgmt,VM.Console,VM.Backup,VM.Snapshot,VM.Snapshot.Rollback,Sys.Audit,Sys.Console,Sys.Syslog,Datastore.Audit,Datastore.AllocateSpace,Pool.Audit"

pveum user add cleanpve@pam --comment "CleanPVE"
# Optional, only if you want the console password fallback:
# pveum passwd cleanpve@pam

pveum user token add cleanpve@pam mobile --privsep 1 --comment "Pixel"
# The secret is shown once.

pveum acl modify / -user cleanpve@pam -role CleanPVE
pveum acl modify / -token 'cleanpve@pam!mobile' -role CleanPVE
```

The token id looks like `cleanpve@pam!mobile`. `privsep 1` means Proxmox intersects the user ACL with the token ACL, so `cleanpve@pam` needs the same role. Without that user grant, the token fails the permission check on first connect.

| Privilege | Used for |
| --- | --- |
| `VM.Audit` | Guests, status, config |
| `VM.PowerMgmt` | Start, shutdown, stop, reboot, suspend, resume |
| `VM.Console` | VNC and terminals |
| `VM.Backup` | One-click vzdump backups |
| `VM.Snapshot`, `VM.Snapshot.Rollback` | Snapshots |
| `Sys.Audit` | Node stats, disks, SMART, ZFS, tasks |
| `Sys.Syslog` | Task logs |
| `Sys.Console` | Node shell |
| `Datastore.Audit` | Storage and backup listings |
| `Datastore.AllocateSpace` | Write backup archives |
| `Pool.Audit` | Pool names |

Disk, SMART, ZFS, and backup checks need `Sys.Audit` and `Datastore.Audit`. Without them the Storage SMART tab shows the permission error and the rest of the app still works. One-click Backup also needs `VM.Backup` and `Datastore.AllocateSpace`.

Node reboot and shutdown need `Sys.PowerMgmt`, which is not in the role above:

```bash
pveum role add CleanPVE-NodePower -privs "Sys.PowerMgmt"
pveum acl modify / -user cleanpve@pam -role CleanPVE-NodePower
pveum acl modify / -token 'cleanpve@pam!mobile' -role CleanPVE-NodePower
```

Password login is also supported, including TOTP. Recovery codes go in the same field. WebAuthn-only accounts are not supported.

## Certificates

Proxmox uses its own certificate. Neither client trusts it silently.

On first connect the app shows the SHA-256 fingerprint. Compare it with the node:

```bash
openssl x509 -in /etc/pve/local/pve-ssl.pem -noout -fingerprint -sha256
```

Each node has its own leaf certificate, signed by `/etc/pve/pve-root-ca.pem`. Pinning the leaf of the node you connect to is enough. Importing the cluster CA trusts every node. After a pin or a successful CA check, a hostname mismatch is allowed, because the default certificate names the node (`pve`) and you usually connect by IP.

## Alerts and service monitors

The shared monitor polls nodes, guests, disks, ZFS, backups, optional service checks, and an optional Docker URL.

Default rules:

- Node or guest CPU or memory at or above 90%, node swap at or above 50%, disk at or above 85%
- A guest that was running and is now stopped, unless a successful shutdown or stop task just finished
- Failed Proxmox tasks from the last day
- SMART health other than PASSED, reallocated/pending/uncorrectable sectors above 0, and wear remaining at or below 10%
- ZFS pool health other than ONLINE, or pool capacity at or above 85%
- A guest with no backup, or a newest backup older than 7 days (configurable)
- A service check that goes down, and a container reported unhealthy

Alerts can be acknowledged, snoozed for an hour, or muted. Rules can be disabled or muted. History keeps the last 200 resolved alerts.

The Android client posts a notification when an alert opens or recovers, and can poll every 15 minutes in the background when that option is on. The desktop client uses a system tray message while the app is running. On Linux, if the tray is missing, it tries a desktop notification and otherwise leaves the alert in the window.

Optional webhooks: ntfy (the URL is the topic URL), Discord, or a generic JSON POST with `title`, `body`, `severity`, `alertId`, and `recovered`.

HTTP or TCP service checks live on the Alerts tab. Presets cover Emby, Sonarr, Radarr, Prowlarr, Seerr, Deluge, TubeHaus, Vault Finance, Pi-hole, AMP, and Home Assistant. Set the host, then add the preset. Each check keeps recent up/down history and latency. A self-signed service certificate is rejected unless you turn on the per-monitor insecure option. Leave that off for public HTTPS.

The Services tab auto-discovers Web UIs from each guest IP. CleanPVE reads LXC addresses from `interfaces` or config, and VM addresses from the QEMU guest agent when it is available, then probes common homelab ports such as 8096, 8989, 7878, 9696, 5055, 8112, 8787, 8123, 8080, 3000, 80 `/admin`, 9000, and 9443. One detected UI opens directly. Several UIs expand into a pill grid with live status dots. You can add a custom link or hide a discovered one.

Docker health is hidden until you set a URL in Settings. The URL may return the Docker Engine `/containers/json` array, or JSON with a `containers` array of `{name, state, status, health}`. An optional bearer token is sent when configured. When a Docker URL is set, matching service cards list those containers and their running or exited state.

One-click Backup runs `vzdump` in snapshot mode with zstd compression, using the default backup storage from Settings or the first backup-capable storage on that node.

## Console limits

Creating a VNC or terminal proxy works with a token that has `VM.Console`. The websocket upgrade sometimes still returns 401, because Proxmox expects a login ticket there. The Android client explains that and asks for the password, and TOTP if required. That ticket is used only for the console.

A VM with `vga: none` or `vga: serial0` has no VNC display. GPU passthrough guests, including a Bazzite VM, are often in this state. The console says so. Use the guest's own remote desktop, or the serial terminal if the VM has a serial socket.

## Build and test

Android SDK 35 and JDK 17 or 21:

```bash
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew :core:test :desktop:test :app:assembleDebug :desktop:compileKotlin
```

The APK is `app/build/outputs/apk/debug/CleanPVE-debug.apk`.

GitHub Actions workflow `.github/workflows/build.yml` runs on push, pull request, tag, and manual dispatch. It builds `CleanPVE-android.apk` on Ubuntu, Intel and Apple Silicon macOS apps, `CleanPVE-macos-universal.dmg`, `CleanPVE-windows-x64.msi` / `CleanPVE-windows-x64.exe` on `windows-latest`, and Linux `.deb`, `.rpm`, and portable tarball artifacts (`CleanPVE-linux-deb`, `CleanPVE-linux-rpm`, `CleanPVE-linux-portable`) on `ubuntu-latest`. Pushes to `main`, `v*` tags, and manual dispatch publish those renamed files to [GitHub Releases](https://github.com/Randomlord/CleanPVE/releases).

## Repository

The project lives at [https://github.com/Randomlord/CleanPVE](https://github.com/Randomlord/CleanPVE). Push the branch you want Actions to run on. The workflow starts after that push. The universal Mac DMG is assembled on `macos-15-intel` from an Apple Silicon `macos-15` build and an Intel `macos-15-intel` build. GitHub provides `macos-15-intel` through August 2027.

Console assets are noVNC 1.6.0 (MPL-2.0) and xterm.js 5.5.0 with the fit addon (MIT). License texts are in `third_party/`.
