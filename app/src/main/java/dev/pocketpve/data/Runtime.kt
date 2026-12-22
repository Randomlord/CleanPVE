package dev.pocketpve.data

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pocketpve.MainActivity
import dev.pocketpve.R
import dev.pocketpve.core.api.ProxmoxClient
import dev.pocketpve.core.api.ProxmoxException
import dev.pocketpve.core.model.TaskState
import dev.pocketpve.core.model.sanitize
import dev.pocketpve.core.tls.findUnpinned
import dev.pocketpve.widget.GuestWidgetProvider
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

val LocalGraph = staticCompositionLocalOf<AppGraph> { error("AppGraph is not provided") }

fun explainFailure(error: Throwable): String {
    findUnpinned(error)?.let { return "This server's certificate is not pinned yet." }
    val api = generateSequence(error) { it.cause }.filterIsInstance<ProxmoxException>().firstOrNull()
    if (api != null) {
        val message = when (api.code) {
            401 -> "Authentication failed. Check the token or password."
            403 -> api.message ?: "Permission denied."
            else -> api.message ?: "The server returned ${api.code}."
        }
        return sanitize(message)
    }
    val blob = sanitize(
        generateSequence(error) { it.cause }.joinToString(" ") { "${it.javaClass.simpleName} ${it.message.orEmpty()}" },
    )
    return when {
        blob.contains("UnknownHost", true) || blob.contains("Unable to resolve", true) ->
            "Couldn't resolve that host. Check the name, or enter the IP address."
        blob.contains("timeout", true) || blob.contains("Failed to connect", true) ||
            blob.contains("Connection refused", true) || blob.contains("ConnectException", true) ->
            "Couldn't reach the server. Check the address, port 8006, and that this phone is on the LAN or Tailscale."
        else -> sanitize(error.message ?: "Something went wrong.").take(280)
    }
}

suspend fun watchTask(client: ProxmoxClient, node: String, upid: String, timeoutMs: Long = 10 * 60 * 1000L): TaskState {
    val deadline = System.currentTimeMillis() + timeoutMs
    var last = TaskState("running", null, null, null, null)
    while (System.currentTimeMillis() < deadline) {
        last = client.taskStatus(node, upid)
        if (!last.running) return last
        delay(1_500)
    }
    return last
}

object AppForeground {
    @Volatile var resumed: Boolean = false
}

class AppGraph(context: Context) {
    val appContext: Context = context.applicationContext
    val profiles = ProfileStore(
        File(appContext.filesDir, "profiles.json"),
        appContext.getSharedPreferences("pocket_state", Context.MODE_PRIVATE),
    )
    val secrets = SecretStore(appContext)
    val cache = GuestCache(File(appContext.filesDir, "guest-cache.json"))
    val widgets = WidgetStore(appContext)
    val session = SessionController(profiles, secrets)
    val pendingRoute = MutableStateFlow<String?>(null)
    val banner = MutableStateFlow<String?>(null)
    val notifier by lazy { TaskNotifier(appContext, this) }
    val monitor by lazy { MonitorHub(this) }
}

class TaskNotifier(private val context: Context, private val graph: AppGraph) {
    fun watch(node: String, upid: String, title: String, route: String?) {
        val profileId = graph.session.current()?.profile?.id ?: return
        val data = Data.Builder()
            .putString("profileId", profileId)
            .putString("node", node)
            .putString("upid", upid)
            .putString("title", title)
            .putString("route", route ?: "")
            .build()
        val request = OneTimeWorkRequestBuilder<TaskWatchWorker>()
            .setInputData(data)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("task-$upid", ExistingWorkPolicy.REPLACE, request)
    }
}

class TaskWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val profileId = inputData.getString("profileId") ?: return Result.failure()
        val node = inputData.getString("node") ?: return Result.failure()
        val upid = inputData.getString("upid") ?: return Result.failure()
        val title = inputData.getString("title") ?: "Task"
        val route = inputData.getString("route").orEmpty().ifBlank { null }
        val graph = (applicationContext as PocketApp).graph
        val client = graph.session.borrowClient(profileId)
        if (client == null) {
            notifyTask(applicationContext, title, "Sign in again to check this task.", route)
            return Result.success()
        }
        val state = try {
            watchTask(client, node, upid)
        } catch (error: Exception) {
            notifyTask(applicationContext, title, explainFailure(error), route)
            return Result.success()
        }
        val body = if (state.success) "Finished successfully" else "Failed: ${state.exitStatus ?: "task error"}"
        notifyTask(applicationContext, title, body, route)
        runCatching {
            val snap = client.clusterSnapshot()
            graph.cache.save(profileId, snap.guests)
            GuestWidgetProvider.refreshAll(applicationContext)
        }
        return Result.success()
    }
}

fun notifyTask(context: Context, title: String, body: String, route: String?) {
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        return
    }
    val manager = context.getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Tasks", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Proxmox task results"
            },
        )
    }
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (route != null) putExtra(MainActivity.EXTRA_ROUTE, route)
    }
    val pending = PendingIntent.getActivity(
        context,
        (route ?: title).hashCode(),
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val notification = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setContentIntent(pending)
        .setAutoCancel(true)
        .build()
    NotificationManagerCompat.from(context).notify((title + body).hashCode(), notification)
}

class PocketApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Tasks", NotificationManager.IMPORTANCE_DEFAULT),
                )
            }
            if (manager.getNotificationChannel("alerts") == null) {
                manager.createNotificationChannel(
                    NotificationChannel("alerts", "Alerts", NotificationManager.IMPORTANCE_HIGH),
                )
            }
        }
        MonitorHub.schedule(this, graph.monitor.config.value.backgroundAlerts)
    }

    companion object {
        const val CHANNEL = "tasks"
    }
}

private const val CHANNEL = PocketApp.CHANNEL
