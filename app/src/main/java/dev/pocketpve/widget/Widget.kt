package dev.pocketpve.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import dev.pocketpve.applyCleanPveEdgeToEdge
import dev.pocketpve.ui.fullScreenSafeInsets
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.pocketpve.MainActivity
import dev.pocketpve.R
import dev.pocketpve.core.model.PowerAction
import dev.pocketpve.data.CachedGuest
import dev.pocketpve.data.LocalGraph
import dev.pocketpve.data.PocketApp
import dev.pocketpve.data.explainFailure
import dev.pocketpve.ui.GhostButton
import dev.pocketpve.ui.PrimaryButton
import dev.pocketpve.ui.SurfaceCard
import dev.pocketpve.ui.theme.Ink
import dev.pocketpve.ui.theme.PocketTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GuestWidgetProvider : android.appwidget.AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { updateOne(context, manager, it) }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        val store = (context.applicationContext as PocketApp).graph.widgets
        ids.forEach { store.remove(it) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_POWER) {
            val pending = goAsync()
            scope.launch {
                try {
                    val graph = (context.applicationContext as PocketApp).graph
                    if (intent.getStringExtra("token") != graph.widgets.token()) return@launch
                    val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
                    val profileId = graph.widgets.profile(widgetId) ?: return@launch
                    val guestId = graph.widgets.guest(widgetId) ?: return@launch
                    val guest = graph.cache.load(profileId).firstOrNull { it.id == guestId } ?: return@launch
                    val action = when (guest.status) {
                        "paused", "suspended" -> PowerAction.RESUME
                        "running" -> return@launch
                        else -> PowerAction.START
                    }
                    runGuest(context, graph, profileId, guest, action)
                } finally {
                    pending.finish()
                }
            }
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        const val ACTION_POWER = "dev.pocketpve.widget.POWER"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, GuestWidgetProvider::class.java))
            ids.forEach { updateOne(context, manager, it) }
        }

        fun updateOne(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val graph = (context.applicationContext as PocketApp).graph
            val views = RemoteViews(context.packageName, R.layout.widget_guest)
            val profileId = graph.widgets.profile(widgetId)
            val guestId = graph.widgets.guest(widgetId)
            val guest = if (profileId != null && guestId != null) {
                graph.cache.load(profileId).firstOrNull { it.id == guestId }
            } else {
                null
            }
            if (guest == null || profileId == null) {
                views.setTextViewText(R.id.widget_name, "CleanPVE")
                views.setTextViewText(R.id.widget_meta, "Choose a favorite guest")
                views.setTextViewText(R.id.widget_status, "")
                views.setTextViewText(R.id.widget_action, "Open")
            } else {
                val running = guest.status == "running"
                views.setTextViewText(R.id.widget_name, guest.name)
                views.setTextViewText(R.id.widget_meta, "${guest.kind.uppercase()} ${guest.vmid} · ${guest.node}")
                views.setTextViewText(R.id.widget_status, guest.status.replaceFirstChar { it.uppercase() })
                views.setTextViewText(R.id.widget_action, if (running) "Shut down" else if (guest.status == "paused") "Resume" else "Start")
                views.setTextColor(R.id.widget_action, if (running) 0xFFF07178.toInt() else 0xFF111111.toInt())
                views.setInt(R.id.widget_action, "setBackgroundResource", if (running) R.drawable.widget_button_ghost else R.drawable.widget_button)
            }
            val open = PendingIntent.getActivity(
                context,
                widgetId,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    if (guest != null) putExtra(MainActivity.EXTRA_ROUTE, "guest/${guest.kind}/${guest.node}/${guest.vmid}")
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, open)
            val actionIntent = if (guest != null && profileId != null && guest.status == "running") {
                PendingIntent.getActivity(
                    context,
                    widgetId + 50_000,
                    Intent(context, ConfirmPowerActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        putExtra("profileId", profileId)
                        putExtra("guestId", guest.id)
                        putExtra("name", guest.name)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            } else {
                PendingIntent.getBroadcast(
                    context,
                    widgetId + 10_000,
                    Intent(context, GuestWidgetProvider::class.java).apply {
                        action = ACTION_POWER
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                        putExtra("token", graph.widgets.token())
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
            views.setOnClickPendingIntent(R.id.widget_action, actionIntent)
            manager.updateAppWidget(widgetId, views)
        }
    }
}

class WidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        applyCleanPveEdgeToEdge()
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        val graph = (application as PocketApp).graph
        setContent {
            CompositionLocalProvider(LocalGraph provides graph) {
                PocketTheme {
                    Surface(Modifier.fillMaxSize(), color = Ink.bg) {
                        Picker(graph, widgetId) { profileId, guestId ->
                            graph.widgets.save(widgetId, profileId, guestId)
                            graph.widgets.setTile(profileId, guestId)
                            GuestWidgetProvider.updateOne(this, AppWidgetManager.getInstance(this), widgetId)
                            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
                            finish()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Picker(graph: dev.pocketpve.data.AppGraph, widgetId: Int, onPick: (String, String) -> Unit) {
    val options = graph.profiles.list().flatMap { profile ->
        graph.cache.load(profile.id).filter { it.id in profile.favorites }.map { profile to it }
    }
    Column(Modifier.fillMaxSize().fullScreenSafeInsets().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("Choose a guest", style = androidx.compose.material3.MaterialTheme.typography.headlineSmall, color = Ink.text)
        Text("Star a guest in the app first. The widget can start it in one tap, and asks before shutting it down.", color = Ink.secondary, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
        if (options.isEmpty()) {
            Text("No favorites yet.", color = Ink.secondary)
        }
        options.forEach { (profile, guest) ->
            SurfaceCard(onClick = { onPick(profile.id, guest.id) }) {
                Text(guest.name, color = Ink.text)
                Text("${profile.label} · ${guest.kind.uppercase()} ${guest.vmid}", color = Ink.secondary)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

class ConfirmPowerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        applyCleanPveEdgeToEdge()
        val profileId = intent.getStringExtra("profileId") ?: return finish()
        val guestId = intent.getStringExtra("guestId") ?: return finish()
        val name = intent.getStringExtra("name") ?: "guest"
        val graph = (application as PocketApp).graph
        setContent {
            PocketTheme {
                Surface(Modifier.fillMaxSize(), color = Ink.bg.copy(alpha = 0.92f)) {
                    Column(Modifier.fullScreenSafeInsets().padding(24.dp)) {
                        Spacer(Modifier.height(56.dp))
                        Text("Shut down $name?", style = androidx.compose.material3.MaterialTheme.typography.headlineSmall, color = Ink.text)
                        Text("This sends an ACPI shutdown. Force stop stays inside the app, behind a second confirmation.", color = Ink.secondary, modifier = Modifier.padding(top = 8.dp, bottom = 20.dp))
                        PrimaryButton("Shut down", {
                            lifecycleScope.launch {
                                val message = withContext(Dispatchers.IO) {
                                    val guest = graph.cache.load(profileId).firstOrNull { it.id == guestId }
                                    val client = graph.session.borrowClient(profileId)
                                    if (guest == null || client == null) {
                                        "Couldn't sign in."
                                    } else {
                                        runCatching {
                                            val upid = client.guestAction(guest.node, guest.kind, guest.vmid, PowerAction.SHUTDOWN.api)
                                            graph.notifier.watch(guest.node, upid, "${guest.name} shut down", "guest/${guest.kind}/${guest.node}/${guest.vmid}")
                                            "Shutdown requested"
                                        }.getOrElse { explainFailure(it) }
                                    }
                                }
                                Toast.makeText(this@ConfirmPowerActivity, message, Toast.LENGTH_LONG).show()
                                finish()
                            }
                        })
                        Spacer(Modifier.height(10.dp))
                        GhostButton("Cancel", { finish() }, Modifier.fillMaxSize().height(48.dp))
                    }
                }
            }
        }
    }
}

class GuestTileService : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        val graph = (applicationContext as PocketApp).graph
        val guest = selected(graph)
        tile.label = guest?.name ?: "CleanPVE"
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = guest?.status?.replaceFirstChar { it.uppercase() } ?: "Choose a favorite"
        }
        tile.state = if (guest?.status == "running") Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        val graph = (applicationContext as PocketApp).graph
        val profileId = graph.widgets.tileProfile() ?: graph.profiles.lastId()
        val guestId = graph.widgets.tileGuest()
        if (profileId == null || guestId == null) {
            val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            start(intent)
            return
        }
        val guest = graph.cache.load(profileId).firstOrNull { it.id == guestId } ?: return
        if (guest.status == "running") {
            start(Intent(this, ConfirmPowerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                putExtra("profileId", profileId)
                putExtra("guestId", guest.id)
                putExtra("name", guest.name)
            })
            return
        }
        qsTile?.apply {
            state = Tile.STATE_UNAVAILABLE
            if (Build.VERSION.SDK_INT >= 29) subtitle = "Working"
            updateTile()
        }
        scope.launch {
            val action = if (guest.status == "paused" || guest.status == "suspended") PowerAction.RESUME else PowerAction.START
            runGuest(this@GuestTileService, graph, profileId, guest, action)
            withContext(Dispatchers.Main) { onStartListening() }
        }
    }

    private fun start(intent: Intent) {
        val pending = PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(pending) else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun selected(graph: dev.pocketpve.data.AppGraph): CachedGuest? {
        val profileId = graph.widgets.tileProfile() ?: return null
        val guestId = graph.widgets.tileGuest() ?: return null
        return graph.cache.load(profileId).firstOrNull { it.id == guestId }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

private suspend fun runGuest(
    context: Context,
    graph: dev.pocketpve.data.AppGraph,
    profileId: String,
    guest: CachedGuest,
    action: PowerAction,
) {
    val message = runCatching {
        val client = graph.session.borrowClient(profileId) ?: error("Sign in from the app first.")
        val upid = client.guestAction(guest.node, guest.kind, guest.vmid, action.api)
        graph.notifier.watch(guest.node, upid, "${guest.name} ${action.label.lowercase()}", "guest/${guest.kind}/${guest.node}/${guest.vmid}")
        "${guest.name}: ${action.label.lowercase()} requested"
    }.getOrElse { explainFailure(it) }
    withContext(Dispatchers.Main) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }
    GuestWidgetProvider.refreshAll(context)
}
