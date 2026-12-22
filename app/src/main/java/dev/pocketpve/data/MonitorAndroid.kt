package dev.pocketpve.data

import android.Manifest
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
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pocketpve.MainActivity
import dev.pocketpve.R
import dev.pocketpve.core.monitor.AlertRecord
import dev.pocketpve.core.monitor.FileMonitorStore
import dev.pocketpve.core.monitor.MonitorConfig
import dev.pocketpve.core.monitor.MonitorPoller
import dev.pocketpve.core.monitor.MonitorState
import dev.pocketpve.core.monitor.PollOutcome
import dev.pocketpve.core.monitor.Webhooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class MonitorHub(private val graph: AppGraph) {
    private val store = FileMonitorStore(File(graph.appContext.filesDir, "monitor"))
    private val _config = MutableStateFlow(store.loadConfig())
    private val _state = MutableStateFlow(store.loadState())
    val config = _config.asStateFlow()
    val state = _state.asStateFlow()
    @Volatile var snapshot: dev.pocketpve.core.monitor.HealthSnapshot? = null
        private set

    fun saveConfig(config: MonitorConfig) {
        store.saveConfig(config)
        _config.value = config
        schedule(graph.appContext, config.backgroundAlerts)
    }

    fun updateState(transform: (MonitorState) -> MonitorState) {
        val next = transform(_state.value)
        store.saveState(next)
        _state.value = next
    }

    suspend fun poll(): PollOutcome? = withContext(Dispatchers.IO) {
        val profileId = graph.session.current()?.profile?.id ?: graph.profiles.lastId() ?: return@withContext null
        val client = graph.session.borrowClient(profileId) ?: return@withContext null
        val outcome = MonitorPoller(client).poll(_config.value, _state.value)
        snapshot = outcome.snapshot
        store.saveState(outcome.state)
        _state.value = outcome.state
        val config = _config.value
        if (config.notificationsEnabled) {
            outcome.opened.filter { !it.muted }.forEach { notifyAlert(graph.appContext, it, recovered = false) }
            outcome.recovered.filter { !it.muted }.forEach { notifyAlert(graph.appContext, it, recovered = true) }
        }
        outcome.opened.forEach { sendWebhook(config, it, recovered = false) }
        outcome.recovered.forEach { sendWebhook(config, it, recovered = true) }
        outcome
    }

    private fun sendWebhook(config: MonitorConfig, alert: AlertRecord, recovered: Boolean) {
        val request = Webhooks.request(config.webhookKind, config.webhookUrl, alert, recovered) ?: return
        runCatching { OkHttpClient().newCall(request).execute().close() }
    }

    companion object {
        fun schedule(context: Context, enabled: Boolean) {
            val manager = WorkManager.getInstance(context)
            if (!enabled) {
                manager.cancelUniqueWork(WORK)
                return
            }
            val request = PeriodicWorkRequestBuilder<AlertPollWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        private const val WORK = "pocket-alerts"
    }
}

class AlertPollWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as PocketApp).graph
        if (!graph.monitor.config.value.backgroundAlerts) return Result.success()
        return try {
            if (graph.monitor.poll() == null) Result.retry() else Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

fun notifyAlert(context: Context, alert: AlertRecord, recovered: Boolean) {
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        return
    }
    val manager = context.getSystemService(NotificationManager::class.java)
    if (manager.getNotificationChannel(ALERTS) == null) {
        manager.createNotificationChannel(
            NotificationChannel(ALERTS, "Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Cluster, disk, backup, and service alerts"
            },
        )
    }
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(MainActivity.EXTRA_ROUTE, "app")
    }
    val pending = PendingIntent.getActivity(
        context,
        alert.id.hashCode(),
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val title = if (recovered) "Recovered: ${alert.title}" else alert.title
    val notification = NotificationCompat.Builder(context, ALERTS)
        .setSmallIcon(R.drawable.ic_stat)
        .setContentTitle(title)
        .setContentText(alert.detail)
        .setStyle(NotificationCompat.BigTextStyle().bigText(alert.detail))
        .setContentIntent(pending)
        .setAutoCancel(true)
        .build()
    NotificationManagerCompat.from(context).notify(alert.id.hashCode(), notification)
}

private const val ALERTS = "alerts"
