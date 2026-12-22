package dev.pocketpve.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.pocketpve.data.LocalGraph
import dev.pocketpve.ui.theme.Ink

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("cluster", "Cluster", Icons.Outlined.Dns),
    Tab("services", "Services", Icons.Outlined.Public),
    Tab("storage", "Storage", Icons.Outlined.Storage),
    Tab("alerts", "Alerts", Icons.Outlined.Notifications),
    Tab("settings", "Settings", Icons.Outlined.Settings),
)

@Composable
fun AutoRefresh(onStart: () -> Unit, onStop: () -> Unit) {
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) onStart()
            if (event == Lifecycle.Event.ON_PAUSE) onStop()
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) onStart()
        onDispose {
            lifecycle.removeObserver(observer)
            onStop()
        }
    }
}

@Composable
fun PocketNav() {
    val graph = LocalGraph.current
    val nav = rememberNavController()
    val session by graph.session.state.collectAsStateWithLifecycle()
    val pending by graph.pendingRoute.collectAsStateWithLifecycle()
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(session, pending, entry?.destination?.route) {
        val route = graph.pendingRoute.value ?: return@LaunchedEffect
        val here = entry?.destination?.route ?: return@LaunchedEffect
        if (session != null && here != "boot" && here != "servers" && !here.startsWith("connect")) {
            nav.navigate(route) { launchSingleTop = true }
            graph.pendingRoute.value = null
        }
    }
    NavHost(nav, startDestination = "boot") {
        composable("boot") {
            BootScreen(
                onReady = {
                    nav.navigate("app") { popUpTo("boot") { inclusive = true } }
                },
                onServers = {
                    nav.navigate("servers") { popUpTo("boot") { inclusive = true } }
                },
            )
        }
        composable("servers") {
            ServersScreen(
                onAdd = { nav.navigate("connect/new") },
                onOpen = { id -> nav.navigate("connect/$id") },
                onConnected = {
                    nav.navigate("app") { popUpTo(nav.graph.id) { inclusive = true } }
                },
            )
        }
        composable(
            "connect/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { entry ->
            val id = entry.arguments?.getString("id")
            ConnectScreen(
                profileId = id?.takeUnless { it == "new" },
                onBack = { nav.popBackStack() },
                onConnected = {
                    nav.navigate("app") { popUpTo(nav.graph.id) { inclusive = true } }
                },
            )
        }
        composable("app") { MainShell(nav) }
        composable(
            "guest/{kind}/{node}/{vmid}",
            arguments = listOf(
                navArgument("kind") { type = NavType.StringType },
                navArgument("node") { type = NavType.StringType },
                navArgument("vmid") { type = NavType.IntType },
            ),
        ) { entry ->
            GuestScreen(
                kind = entry.arguments?.getString("kind") ?: "qemu",
                node = entry.arguments?.getString("node") ?: "",
                vmid = entry.arguments?.getInt("vmid") ?: 0,
                onBack = { nav.popBackStack() },
                onConsole = { mode ->
                    val kind = entry.arguments?.getString("kind")
                    val node = entry.arguments?.getString("node")
                    val vmid = entry.arguments?.getInt("vmid")
                    nav.navigate("console/$kind/$node/$vmid/$mode")
                },
            )
        }
        composable(
            "console/{kind}/{node}/{vmid}/{mode}",
            arguments = listOf(
                navArgument("kind") { type = NavType.StringType },
                navArgument("node") { type = NavType.StringType },
                navArgument("vmid") { type = NavType.IntType },
                navArgument("mode") { type = NavType.StringType },
            ),
        ) { entry ->
            ConsoleScreen(
                kind = entry.arguments?.getString("kind") ?: "qemu",
                node = entry.arguments?.getString("node") ?: "",
                vmid = entry.arguments?.getInt("vmid") ?: 0,
                mode = entry.arguments?.getString("mode") ?: "vnc",
                onBack = { nav.popBackStack() },
                onMode = { mode ->
                    val kind = entry.arguments?.getString("kind")
                    val node = entry.arguments?.getString("node")
                    val vmid = entry.arguments?.getInt("vmid")
                    nav.navigate("console/$kind/$node/$vmid/$mode") {
                        popUpTo("console/$kind/$node/$vmid/${entry.arguments?.getString("mode")}") { inclusive = true }
                    }
                },
            )
        }
        composable("nodes") { NodesScreen(onNode = { nav.navigate("node/$it") }) }
        composable("tasks") { TasksScreen() }
        composable(
            "node/{node}",
            arguments = listOf(navArgument("node") { type = NavType.StringType }),
        ) { entry ->
            NodeDetailScreen(
                node = entry.arguments?.getString("node") ?: "",
                onBack = { nav.popBackStack() },
                onShell = { node -> nav.navigate("console/node/$node/0/term") },
            )
        }
    }
}

@Composable
private fun MainShell(parent: NavHostController) {
    val tabsNav = rememberNavController()
    val entry by tabsNav.currentBackStackEntryAsState()
    val current = entry?.destination?.route ?: "cluster"
    val context = androidx.compose.ui.platform.LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    Scaffold(
        containerColor = Ink.bg,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            NavigationBar(containerColor = Ink.bg, tonalElevation = 0.dp) {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = current == tab.route,
                        onClick = {
                            tabsNav.navigate(tab.route) {
                                popUpTo(tabsNav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, tab.label) },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Ink.text,
                            selectedTextColor = Ink.text,
                            unselectedIconColor = Ink.tertiary,
                            unselectedTextColor = Ink.tertiary,
                            indicatorColor = Ink.chip,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            tabsNav,
            startDestination = "cluster",
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() },
        ) {
            composable("cluster") {
                ClusterScreen(onNode = { parent.navigate("node/$it") })
            }
            composable("services") {
                DashboardScreen(
                    onGuest = { guest -> parent.navigate("guest/${guest.kind.api}/${guest.node}/${guest.vmid}") },
                    onShell = { guest -> parent.navigate("console/${guest.kind.api}/${guest.node}/${guest.vmid}/term") },
                )
            }
            composable("alerts") { AlertsScreen(onTasks = { parent.navigate("tasks") }) }
            composable("storage") { StorageScreen() }
            composable("settings") {
                SettingsScreen(
                    onServers = { parent.navigate("servers") },
                    onAdd = { parent.navigate("connect/new") },
                    onNodes = { parent.navigate("nodes") },
                    onTasks = { parent.navigate("tasks") },
                    onDisconnected = {
                        parent.navigate("servers") { popUpTo(parent.graph.id) { inclusive = true } }
                    },
                )
            }
        }
    }
}
