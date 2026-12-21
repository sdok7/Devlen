package dev.devlen.terminal

import android.graphics.Color
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.view.TerminalView
import dev.devlen.bootstrap.InstalledEnvironment

@androidx.compose.runtime.Composable
internal fun ProotTerminalScreen(environment: InstalledEnvironment) {
    val context = LocalContext.current
    val client = remember(environment) { ProotTerminalClient(context, environment) }
    val session = remember(client) { client.createSession() }

    DisposableEffect(session) {
        onDispose {
            session.finishIfRunning()
            client.terminalView = null
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = androidx.compose.ui.graphics.Color.Black,
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                TerminalView(viewContext, null).apply {
                    setBackgroundColor(Color.BLACK)
                    setTextSize(16)
                    setTerminalViewClient(client)
                    isFocusableInTouchMode = true
                    client.terminalView = this
                    attachSession(session)
                }
            },
            update = { view ->
                client.terminalView = view
                view.setTerminalViewClient(client)
                view.attachSession(session)
            },
        )
    }
}
