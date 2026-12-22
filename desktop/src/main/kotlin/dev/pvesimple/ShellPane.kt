package dev.pvesimple

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pocketpve.core.api.ProxmoxClient
import dev.pocketpve.core.model.Guest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.atomic.AtomicBoolean

internal class DesktopShell(
    private val client: ProxmoxClient,
    private val guest: Guest,
) {
    var output by mutableStateOf("Connecting to ${guest.displayName}…\n")
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var socket: WebSocket? = null
    private val authed = AtomicBoolean(false)

    fun connect(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            try {
                val proxy = client.termProxy(guest.node, guest.kind.api, guest.vmid)
                val request: Request = client.consoleRequest(guest.node, guest.kind.api, guest.vmid, proxy)
                socket = client.ssl.newBuilder().build().newWebSocket(
                    request,
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send("${proxy.user}:${proxy.ticket}\n")
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            handle(text)
                        }

                        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                            handle(bytes.utf8())
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            error = t.message ?: "Shell connection failed"
                            output += "\n[${error}]\n"
                        }
                    },
                )
            } catch (failure: Exception) {
                error = failure.message
                output += "\n[${failure.message}]\n"
            }
        }
    }

    fun send(line: String) {
        val payload = line + "\n"
        val frame = "0:${payload.toByteArray().size}:$payload"
        socket?.send(frame)
        output += "$ $line\n"
    }

    fun close() {
        socket?.close(1000, "bye")
        socket = null
    }

    private fun handle(text: String) {
        if (!authed.get()) {
            if (text.startsWith("OK")) {
                authed.set(true)
                socket?.send("1:100:28:")
                val rest = text.removePrefix("OK")
                if (rest.isNotBlank()) output += stripAnsi(rest)
                output += "Connected.\n"
                return
            }
        }
        output += stripAnsi(text)
        if (output.length > 20_000) output = output.takeLast(16_000)
    }
}

private fun stripAnsi(text: String): String =
    text.replace(Regex("\u001B\\[[0-9;?]*[A-Za-z]"), "").replace("\u0007", "")

@Composable
internal fun ShellPane(shell: DesktopShell, onClose: () -> Unit) {
    var input by remember { mutableStateOf("") }
    DisposableEffect(shell) {
        onDispose { shell.close() }
    }
    Card {
        Row(Modifier.fillMaxWidth()) {
            Text("Shell", color = TextMain, modifier = Modifier.weight(1f))
            Chip("Close", false, onClose)
        }
        shell.error?.let { Text(it, color = Warn, fontSize = 12.sp) }
        Spacer(Modifier.height(8.dp))
        Text(
            shell.output,
            color = TextMain,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(12.dp)).background(Bg).border(1.dp, Line, RoundedCornerShape(12.dp)).padding(10.dp).verticalScroll(rememberScrollState()),
        )
        Spacer(Modifier.height(8.dp))
        BasicTextField(
            value = input,
            onValueChange = { input = it },
            textStyle = TextStyle(color = TextMain, fontSize = 14.sp, fontFamily = FontFamily.Monospace),
            cursorBrush = SolidColor(Color.White),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(FieldBg).border(1.dp, Line, RoundedCornerShape(12.dp)).padding(12.dp),
        )
        Spacer(Modifier.height(8.dp))
        Chip("Send", true) {
            if (input.isNotBlank()) {
                shell.send(input)
                input = ""
            }
        }
    }
}
