package dev.pocketpve

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import dev.pocketpve.data.AppForeground
import dev.pocketpve.data.LocalGraph
import dev.pocketpve.data.PocketApp
import dev.pocketpve.ui.PocketNav
import dev.pocketpve.ui.theme.Ink
import dev.pocketpve.ui.theme.PocketTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        deliver(intent)
        val graph = (application as PocketApp).graph
        setContent {
            CompositionLocalProvider(LocalGraph provides graph) {
                PocketTheme {
                    Surface(Modifier.fillMaxSize(), color = Ink.bg) {
                        PocketNav()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deliver(intent)
    }

    override fun onStart() {
        super.onStart()
        AppForeground.resumed = true
    }

    override fun onStop() {
        AppForeground.resumed = false
        super.onStop()
    }

    private fun deliver(intent: Intent) {
        intent.getStringExtra(EXTRA_ROUTE)?.let { route ->
            (application as PocketApp).graph.pendingRoute.value = route
        }
    }

    companion object {
        const val EXTRA_ROUTE = "route"
    }
}
