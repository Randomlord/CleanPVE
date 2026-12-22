package dev.pocketpve.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pocketpve.core.api.ProxmoxClient
import dev.pocketpve.core.model.ClusterInfo
import dev.pocketpve.core.model.Guest
import dev.pocketpve.core.model.GuestConfig
import dev.pocketpve.core.model.GuestFilter
import dev.pocketpve.core.model.GuestSort
import dev.pocketpve.core.model.NodeInfo
import dev.pocketpve.core.model.NodeStatus
import dev.pocketpve.core.model.PowerAction
import dev.pocketpve.core.model.RrdPoint
import dev.pocketpve.core.model.SnapshotInfo
import dev.pocketpve.core.model.StorageInfo
import dev.pocketpve.core.model.TaskInfo
import dev.pocketpve.data.AppGraph
import dev.pocketpve.data.ConnectOutcome
import dev.pocketpve.data.LocalGraph
import dev.pocketpve.data.ServerProfile
import dev.pocketpve.data.explainFailure
import dev.pocketpve.data.watchTask
import dev.pocketpve.widget.GuestWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
inline fun <reified T : ViewModel> graphModel(key: String? = null, crossinline build: (AppGraph) -> T): T {
    val graph = LocalGraph.current
    return viewModel(
        key = key,
        factory = object : ViewModelProvider.Factory {
            override fun <VM : ViewModel> create(modelClass: Class<VM>): VM {
                @Suppress("UNCHECKED_CAST")
                return build(graph) as VM
            }
        },
    )
}

data class DashState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
    val clusterName: String? = null,
    val quorate: Boolean? = null,
    val endpoint: String = "",
    val nodes: List<NodeInfo> = emptyList(),
    val guests: List<Guest> = emptyList(),
    val query: String = "",
    val filter: GuestFilter = GuestFilter.ALL,
    val sort: GuestSort = GuestSort.NAME,
    val pending: Map<String, String> = emptyMap(),
    val updatedAt: Long? = null,
    val nodeFilter: String = "All",
    val extras: Map<String, ServiceCardExtra> = emptyMap(),
    val storage: List<StorageInfo> = emptyList(),
)

data class ServiceCardExtra(
    val ip: String? = null,
    val web: List<dev.pocketpve.core.monitor.DiscoveredWebUi> = emptyList(),
    val docker: List<dev.pocketpve.core.monitor.DockerContainer> = emptyList(),
    val backupStatus: String? = null,
)

class DashboardViewModel(private val graph: AppGraph) : ViewModel() {
    private val _state = MutableStateFlow(DashState())
    val state = _state.asStateFlow()
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()
    private val mutex = Mutex()
    private var job: Job? = null

    fun start() {
        job?.cancel()
        job = viewModelScope.launch {
            while (true) {
                refresh(false)
                kotlinx.coroutines.delay(5_000)
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    fun pull() {
        viewModelScope.launch { refresh(true) }
    }

    fun query(value: String) = _state.update { it.copy(query = value) }
    fun filter(value: GuestFilter) = _state.update { it.copy(filter = value) }
    fun sort(value: GuestSort) = _state.update { it.copy(sort = value) }
    fun nodeFilter(value: String) = _state.update { it.copy(nodeFilter = value) }
    fun toggleFavorite(id: String) = graph.session.toggleFavorite(id)

    fun backup(guest: Guest) {
        val session = graph.session.current() ?: return
        viewModelScope.launch {
            val storage = dev.pocketpve.core.model.pickBackupStorage(
                _state.value.storage,
                guest.node,
                graph.monitor.config.value.backupStorage,
            )
            if (storage == null) {
                _events.emit("No backup-capable storage on ${guest.node}.")
                return@launch
            }
            _state.update {
                it.copy(
                    pending = it.pending + (guest.id to "Backup"),
                    extras = it.extras + (guest.id to (it.extras[guest.id] ?: ServiceCardExtra()).copy(backupStatus = "Starting backup to ${storage.name}…")),
                )
            }
            try {
                val upid = withContext(Dispatchers.IO) { session.client.backupGuest(guest.node, guest.vmid, storage.name) }
                graph.notifier.watch(guest.node, upid, "${guest.displayName} backup", "guest/${guest.kind.api}/${guest.node}/${guest.vmid}")
                val result = withContext(Dispatchers.IO) { watchTask(session.client, guest.node, upid) }
                val message = if (result.success) "Backup finished" else "Backup failed: ${result.exitStatus ?: "task error"}"
                _state.update { it.copy(extras = it.extras + (guest.id to (it.extras[guest.id] ?: ServiceCardExtra()).copy(backupStatus = message))) }
                _events.emit(message)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _events.emit(explainFailure(error))
            } finally {
                _state.update { it.copy(pending = it.pending - guest.id) }
            }
        }
    }

    fun addLink(guest: Guest, name: String, url: String) {
        val config = graph.monitor.config.value
        graph.monitor.saveConfig(config.copy(customLinks = config.customLinks + dev.pocketpve.core.monitor.CustomWebLink(guest.id, name, url)))
        discover(_state.value.guests)
    }

    fun hideLink(guest: Guest, url: String) {
        val config = graph.monitor.config.value
        graph.monitor.saveConfig(config.copy(hiddenLinks = config.hiddenLinks + "${guest.id}|$url"))
        _state.update { state ->
            val extra = state.extras[guest.id] ?: return@update state
            state.copy(extras = state.extras + (guest.id to extra.copy(web = extra.web.filter { it.url != url })))
        }
    }

    fun run(guest: Guest, action: PowerAction) {
        val session = graph.session.current() ?: return
        viewModelScope.launch {
            _state.update { it.copy(pending = it.pending + (guest.id to action.label)) }
            try {
                val upid = withContext(Dispatchers.IO) {
                    session.client.guestAction(guest.node, guest.kind.api, guest.vmid, action.api)
                }
                val title = "${guest.displayName} ${action.label.lowercase()}"
                _events.emit("$title requested")
                graph.notifier.watch(guest.node, upid, title, "guest/${guest.kind.api}/${guest.node}/${guest.vmid}")
                val result = withContext(Dispatchers.IO) { watchTask(session.client, guest.node, upid) }
                _events.emit(if (result.success) "$title finished" else "$title failed: ${result.exitStatus ?: "task error"}")
                refresh(false)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _events.emit(explainFailure(error))
            } finally {
                _state.update { it.copy(pending = it.pending - guest.id) }
            }
        }
    }

    private suspend fun refresh(manual: Boolean) {
        if (manual) mutex.lock() else if (!mutex.tryLock()) return
        try {
            val session = graph.session.current() ?: return
            if (manual) _state.update { it.copy(refreshing = true) }
            val snap = withContext(Dispatchers.IO) { session.client.clusterSnapshot() }
            graph.cache.save(session.profile.id, snap.guests)
            GuestWidgetProvider.refreshAll(graph.appContext)
            _state.update {
                it.copy(
                    loading = false,
                    refreshing = false,
                    error = null,
                    clusterName = snap.info.name ?: session.clusterName,
                    quorate = snap.info.quorate,
                    endpoint = "${session.profile.host}:${session.profile.port}",
                    nodes = snap.nodes,
                    guests = snap.guests,
                    storage = snap.storage,
                    updatedAt = System.currentTimeMillis(),
                )
            }
            discover(snap.guests)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _state.update { it.copy(loading = false, refreshing = false, error = explainFailure(error)) }
        } finally {
            mutex.unlock()
        }
    }

    private fun discover(guests: List<Guest>) {
        val session = graph.session.current() ?: return
        viewModelScope.launch {
            val config = graph.monitor.config.value
            val next = _state.value.extras.toMutableMap()
            guests.filter { it.status == "running" && !it.template }.forEach { guest ->
                val ips = withContext(Dispatchers.IO) {
                    runCatching { session.client.guestIps(guest.node, guest.kind.api, guest.vmid) }.getOrDefault(emptyList())
                }
                val ip = dev.pocketpve.core.model.pickGuestIp(ips)
                val custom = config.customLinks.filter { it.guestId == guest.id }.map {
                    dev.pocketpve.core.monitor.DiscoveredWebUi(it.name, it.url, 0, true, custom = true)
                }
                val probed = if (ip == null) emptyList() else withContext(Dispatchers.IO) {
                    runCatching { dev.pocketpve.core.monitor.WebUiProbe.discover(ip) }.getOrDefault(emptyList())
                }
                val web = dev.pocketpve.core.monitor.mergeWebUis(probed, custom, config.hiddenFor(guest.id))
                val dockerUrl = config.dockerUrlFor(guest.id, guest.node)
                val docker = if (dockerUrl.isBlank()) emptyList() else withContext(Dispatchers.IO) {
                    runCatching { dev.pocketpve.core.monitor.DockerProbe.fetch(dockerUrl, config.dockerToken) }.getOrDefault(emptyList())
                }
                next[guest.id] = ServiceCardExtra(ip, web, docker, next[guest.id]?.backupStatus)
            }
            _state.update { it.copy(extras = next) }
        }
    }
}

data class GuestState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
    val guest: Guest? = null,
    val config: GuestConfig? = null,
    val rrd: List<RrdPoint> = emptyList(),
    val timeframe: String = "hour",
    val metric: String = "cpu",
    val snapshots: List<SnapshotInfo> = emptyList(),
    val tasks: List<TaskInfo> = emptyList(),
    val pending: String? = null,
    val log: String? = null,
)

class GuestViewModel(private val graph: AppGraph, private val kind: String, private val node: String, private val vmid: Int) : ViewModel() {
    private val _state = MutableStateFlow(GuestState())
    val state = _state.asStateFlow()
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()
    private val mutex = Mutex()
    private var job: Job? = null

    fun start() {
        job?.cancel()
        job = viewModelScope.launch {
            while (true) {
                refresh(false)
                kotlinx.coroutines.delay(4_000)
            }
        }
    }

    fun stop() = job?.cancel()
    fun pull() { viewModelScope.launch { refresh(true) } }
    fun timeframe(value: String) {
        _state.update { it.copy(timeframe = value) }
        viewModelScope.launch { loadRrd() }
    }
    fun metric(value: String) = _state.update { it.copy(metric = value) }
    fun toggleFavorite() = graph.session.toggleFavorite("$kind:$node:$vmid")
    fun dismissLog() = _state.update { it.copy(log = null) }

    fun run(action: PowerAction) = launchTask("${action.label}") {
        graph.session.current()?.client?.guestAction(node, kind, vmid, action.api).orEmpty()
    }

    fun backup() = launchTask("Backup") {
        val session = graph.session.current() ?: return@launchTask ""
        val snap = withContext(Dispatchers.IO) { session.client.clusterSnapshot() }
        val storage = dev.pocketpve.core.model.pickBackupStorage(snap.storage, node, graph.monitor.config.value.backupStorage)
            ?: error("No backup-capable storage on $node.")
        session.client.backupGuest(node, vmid, storage.name)
    }

    fun createSnapshot(name: String, description: String, vmstate: Boolean) = launchTask("Snapshot $name") {
        graph.session.current()?.client?.createSnapshot(node, kind, vmid, name, description, vmstate).orEmpty()
    }

    fun deleteSnapshot(name: String) = launchTask("Delete $name") {
        graph.session.current()?.client?.deleteSnapshot(node, kind, vmid, name).orEmpty()
    }

    fun rollback(name: String) = launchTask("Roll back $name") {
        graph.session.current()?.client?.rollbackSnapshot(node, kind, vmid, name).orEmpty()
    }

    fun openLog(task: TaskInfo) {
        viewModelScope.launch {
            val client = graph.session.current()?.client ?: return@launch
            val text = runCatching { withContext(Dispatchers.IO) { client.taskLog(task.node, task.upid) } }.getOrElse { explainFailure(it) }
            _state.update { it.copy(log = text.ifBlank { "No log lines." }) }
        }
    }

    private fun launchTask(title: String, block: suspend () -> String) {
        val session = graph.session.current() ?: return
        viewModelScope.launch {
            _state.update { it.copy(pending = title) }
            try {
                val upid = withContext(Dispatchers.IO) { block() }
                if (upid.isBlank()) {
                    _events.emit("$title finished")
                } else {
                    graph.notifier.watch(node, upid, "${sessionLabel()} $title", "guest/$kind/$node/$vmid")
                    val result = withContext(Dispatchers.IO) { watchTask(session.client, node, upid) }
                    _events.emit(if (result.success) "$title finished" else "$title failed: ${result.exitStatus ?: "task error"}")
                }
                refresh(false)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _events.emit(explainFailure(error))
            } finally {
                _state.update { it.copy(pending = null) }
            }
        }
    }

    private fun sessionLabel() = _state.value.guest?.displayName ?: "$kind $vmid"

    private suspend fun refresh(manual: Boolean) {
        mutex.withLock {
            val client = graph.session.current()?.client ?: return
            if (manual) _state.update { it.copy(refreshing = true) }
            try {
                val guest = withContext(Dispatchers.IO) { client.guestStatus(node, kind, vmid) }
                val config = withContext(Dispatchers.IO) { runCatching { client.guestConfig(node, kind, vmid) }.getOrNull() }
                val snaps = withContext(Dispatchers.IO) { runCatching { client.snapshots(node, kind, vmid) }.getOrDefault(emptyList()) }
                val tasks = withContext(Dispatchers.IO) {
                    runCatching { client.nodeTasks(node).filter { it.id == vmid.toString() }.take(12) }.getOrDefault(emptyList())
                }
                _state.update {
                    it.copy(loading = false, refreshing = false, error = null, guest = guest, config = config ?: it.config, snapshots = snaps, tasks = tasks)
                }
                loadRrd()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update { it.copy(loading = false, refreshing = false, error = explainFailure(error)) }
            }
        }
    }

    private suspend fun loadRrd() {
        val client = graph.session.current()?.client ?: return
        val frame = _state.value.timeframe
        val points = runCatching { withContext(Dispatchers.IO) { client.guestRrd(node, kind, vmid, frame) } }.getOrDefault(emptyList())
        _state.update { it.copy(rrd = points) }
    }
}

data class NodeState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
    val nodes: List<NodeInfo> = emptyList(),
    val info: ClusterInfo? = null,
    val status: NodeStatus? = null,
    val storage: List<StorageInfo> = emptyList(),
    val rrd: List<RrdPoint> = emptyList(),
    val tasks: List<TaskInfo> = emptyList(),
    val pending: String? = null,
)

class NodesViewModel(private val graph: AppGraph) : ViewModel() {
    private val _state = MutableStateFlow(NodeState())
    val state = _state.asStateFlow()
    private var job: Job? = null
    private val mutex = Mutex()

    fun start() {
        job?.cancel()
        job = viewModelScope.launch {
            while (true) {
                refresh(false)
                kotlinx.coroutines.delay(6_000)
            }
        }
    }

    fun stop() = job?.cancel()
    fun pull() { viewModelScope.launch { refresh(true) } }

    private suspend fun refresh(manual: Boolean) {
        if (!manual && !mutex.tryLock()) return
        if (manual) mutex.lock()
        try {
            val client = graph.session.current()?.client ?: return
            if (manual) _state.update { it.copy(refreshing = true) }
            val snap = withContext(Dispatchers.IO) { client.clusterSnapshot() }
            _state.update { it.copy(loading = false, refreshing = false, error = null, nodes = snap.nodes, info = snap.info) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _state.update { it.copy(loading = false, refreshing = false, error = explainFailure(error)) }
        } finally {
            mutex.unlock()
        }
    }
}

class NodeDetailViewModel(private val graph: AppGraph, private val node: String) : ViewModel() {
    private val _state = MutableStateFlow(NodeState())
    val state = _state.asStateFlow()
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()
    private var job: Job? = null
    private val mutex = Mutex()

    fun start() {
        job?.cancel()
        job = viewModelScope.launch {
            while (true) {
                refresh(false)
                kotlinx.coroutines.delay(5_000)
            }
        }
    }

    fun stop() = job?.cancel()
    fun pull() { viewModelScope.launch { refresh(true) } }

    fun power(command: String) {
        val session = graph.session.current() ?: return
        viewModelScope.launch {
            _state.update { it.copy(pending = command) }
            try {
                val upid = withContext(Dispatchers.IO) { session.client.nodePower(node, command) }
                graph.notifier.watch(node, upid, "$node $command", "node/$node")
                val result = withContext(Dispatchers.IO) { watchTask(session.client, node, upid) }
                _events.emit(if (result.success) "$node $command finished" else "$node $command failed: ${result.exitStatus ?: "task error"}")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _events.emit(explainFailure(error))
            } finally {
                _state.update { it.copy(pending = null) }
            }
        }
    }

    private suspend fun refresh(manual: Boolean) {
        mutex.withLock {
            val client = graph.session.current()?.client ?: return
            if (manual) _state.update { it.copy(refreshing = true) }
            try {
                val status = withContext(Dispatchers.IO) { client.nodeStatus(node) }
                val storage = withContext(Dispatchers.IO) { runCatching { client.nodeStorage(node) }.getOrDefault(emptyList()) }
                val tasks = withContext(Dispatchers.IO) { runCatching { client.nodeTasks(node).take(20) }.getOrDefault(emptyList()) }
                val rrd = withContext(Dispatchers.IO) { runCatching { client.nodeRrd(node, "hour") }.getOrDefault(emptyList()) }
                _state.update { it.copy(loading = false, refreshing = false, error = null, status = status, storage = storage, tasks = tasks, rrd = rrd) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update { it.copy(loading = false, refreshing = false, error = explainFailure(error)) }
            }
        }
    }
}

data class TasksState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
    val tasks: List<TaskInfo> = emptyList(),
    val query: String = "",
    val logTitle: String? = null,
    val log: String? = null,
)

class TasksViewModel(private val graph: AppGraph) : ViewModel() {
    private val _state = MutableStateFlow(TasksState())
    val state = _state.asStateFlow()
    private var job: Job? = null
    private val mutex = Mutex()

    fun start() {
        job?.cancel()
        job = viewModelScope.launch {
            while (true) {
                refresh(false)
                kotlinx.coroutines.delay(8_000)
            }
        }
    }

    fun stop() = job?.cancel()
    fun pull() { viewModelScope.launch { refresh(true) } }
    fun query(value: String) = _state.update { it.copy(query = value) }
    fun closeLog() = _state.update { it.copy(log = null, logTitle = null) }

    fun open(task: TaskInfo) {
        viewModelScope.launch {
            val client = graph.session.current()?.client ?: return@launch
            _state.update { it.copy(logTitle = "${task.type} ${task.id.orEmpty()}", log = "Loading…") }
            val text = runCatching { withContext(Dispatchers.IO) { client.taskLog(task.node, task.upid) } }
                .getOrElse { explainFailure(it) }
            _state.update { it.copy(log = text.ifBlank { "No log lines." }) }
        }
    }

    private suspend fun refresh(manual: Boolean) {
        if (!manual && !mutex.tryLock()) return
        if (manual) mutex.lock()
        try {
            val client = graph.session.current()?.client ?: return
            if (manual) _state.update { it.copy(refreshing = true) }
            val tasks = withContext(Dispatchers.IO) { client.clusterTasks(80) }
            _state.update { it.copy(loading = false, refreshing = false, error = null, tasks = tasks) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _state.update { it.copy(loading = false, refreshing = false, error = explainFailure(error)) }
        } finally {
            mutex.unlock()
        }
    }
}

data class ConnectState(
    val label: String = "",
    val host: String = "",
    val port: String = "8006",
    val mode: String = "token",
    val identity: String = "",
    val secret: String = "",
    val realm: String = "pam",
    val fingerprint: String? = null,
    val caPem: String? = null,
    val subject: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val pin: ConnectOutcome.NeedsPin? = null,
    val challenge: String? = null,
    val otp: String = "",
)

class ConnectViewModel(private val graph: AppGraph, profileId: String?) : ViewModel() {
    val id: String = profileId ?: UUID.randomUUID().toString()
    private val existing = profileId?.let { graph.profiles.get(it) }
    private val _state = MutableStateFlow(
        ConnectState(
            label = existing?.label.orEmpty(),
            host = existing?.host.orEmpty(),
            port = (existing?.port ?: 8006).toString(),
            mode = existing?.mode ?: "token",
            identity = existing?.username.orEmpty(),
            realm = existing?.realm ?: "pam",
            fingerprint = existing?.fingerprint,
            caPem = existing?.caPem,
        ),
    )
    val state = _state.asStateFlow()
    private val _done = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val done = _done.asSharedFlow()

    fun edit(block: (ConnectState) -> ConnectState) = _state.update(block)

    fun trustPin() {
        val pin = _state.value.pin ?: return
        _state.update { it.copy(fingerprint = pin.fingerprint, subject = pin.subject, pin = null) }
        submit()
    }

    fun dismissPin() = _state.update { it.copy(pin = null) }

    fun submit() {
        val current = _state.value
        val endpoint = dev.pocketpve.core.model.parseEndpoint(current.host, current.port.toIntOrNull() ?: 8006)
        val secret = current.secret.ifBlank { graph.secrets.secret(id).orEmpty() }
        val error = validate(current, endpoint.host, endpoint.port, secret)
        if (error != null) {
            _state.update { it.copy(error = error) }
            return
        }
        val profile = ServerProfile(
            id = id,
            label = current.label.ifBlank { endpoint.host },
            host = endpoint.host,
            port = endpoint.port,
            mode = current.mode,
            username = current.identity.trim(),
            realm = current.realm,
            fingerprint = current.fingerprint,
            caPem = current.caPem,
            favorites = existing?.favorites ?: graph.profiles.get(id)?.favorites.orEmpty(),
            widgetGuestId = existing?.widgetGuestId ?: graph.profiles.get(id)?.widgetGuestId,
        )
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            when (val outcome = graph.session.signIn(profile, secret, current.otp.ifBlank { null }, current.challenge)) {
                is ConnectOutcome.Connected -> {
                    graph.profiles.upsert(profile)
                    if (current.secret.isNotBlank()) graph.secrets.saveSecret(id, current.secret)
                    graph.profiles.setLast(id)
                    _state.update { it.copy(busy = false) }
                    _done.emit(Unit)
                }
                is ConnectOutcome.NeedsPin -> _state.update { it.copy(busy = false, pin = outcome) }
                is ConnectOutcome.NeedsOtp -> _state.update { it.copy(busy = false, challenge = outcome.challenge, error = "Enter the authenticator code.") }
                is ConnectOutcome.Failed -> _state.update { it.copy(busy = false, error = outcome.message) }
            }
        }
    }

    private fun validate(state: ConnectState, host: String, port: Int, secret: String): String? {
        if (host.isBlank()) return "Enter the host or IP address."
        if (port !in 1..65535) return "Enter a port between 1 and 65535."
        if (state.mode == "token") {
            if (!state.identity.contains('@') || !state.identity.contains('!')) {
                return "Token ID looks like user@realm!tokenid."
            }
        } else if (state.identity.isBlank()) {
            return "Enter the username."
        }
        if (secret.isBlank() && state.challenge == null) return "Enter the secret."
        if (state.challenge != null && state.otp.isBlank()) return "Enter the authenticator code."
        return null
    }
}
