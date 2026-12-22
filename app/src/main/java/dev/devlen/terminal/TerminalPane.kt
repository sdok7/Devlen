package dev.devlen.terminal

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.os.IBinder
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import java.io.File

private data class TerminalConnectionState(
    val service: TerminalService? = null,
    val session: TerminalSession? = null,
    val client: ProotTerminalClient? = null,
    val error: String? = null,
)

@androidx.compose.runtime.Composable
internal fun TerminalPane(
    projectDirectory: File,
    mode: TerminalSessionMode = TerminalSessionMode.TERMINAL,
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    val context = LocalContext.current
    val projectPath = remember(projectDirectory) { projectDirectory.canonicalPath }
    var connection by remember(projectPath, mode) { mutableStateOf(TerminalConnectionState()) }
    var retryToken by remember(projectPath, mode) { mutableStateOf(0) }

    DisposableEffect(context, projectPath, mode, retryToken) {
        val intent = Intent(context, TerminalService::class.java)
            .putExtra(TerminalService.EXTRA_PROJECT_PATH, projectPath)
            .putExtra(TerminalService.EXTRA_SESSION_MODE, mode.name)
        var bound = false
        val serviceConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                val service = (binder as TerminalService.LocalBinder).getService()
                connection = TerminalConnectionState(
                    service = service,
                    session = service.currentSession(mode),
                    client = service.currentClient(mode),
                    error = service.currentError(mode),
                )
            }

            override fun onServiceDisconnected(name: ComponentName) {
                connection = TerminalConnectionState(error = "Terminal service disconnected.")
            }
        }

        try {
            context.startForegroundService(intent)
            bound = context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
            if (!bound) connection = TerminalConnectionState(error = "Could not connect to terminal.")
        } catch (error: Exception) {
            connection = TerminalConnectionState(
                error = error.message ?: "Could not start terminal service.",
            )
        }

        onDispose {
            if (bound) context.unbindService(serviceConnection)
        }
    }

    val session = connection.session
    val client = connection.client
    if (session != null && client != null) {
        DisposableEffect(session, client) {
            onDispose {
                client.terminalView?.let(client::detachTerminalView)
            }
        }
        AndroidView(
            modifier = modifier,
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
    } else {
        Surface(modifier = modifier) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    connection.error ?: "Starting terminal…",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (connection.error != null) {
                    Button(
                        onClick = {
                            connection = TerminalConnectionState()
                            retryToken++
                        },
                    ) {
                        Text("Retry")
                    }
                }
            }
        }
    }
}
