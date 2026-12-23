package dev.devlen

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import dev.devlen.DevlenButton as Button
import dev.devlen.DevlenOutlinedButton as OutlinedButton
import dev.devlen.DevlenTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.net.IDN
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ProjectDeployPane(project: Project, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val logEvents = remember(project.directory) { Channel<String>(Channel.UNLIMITED) }
    val hostKeyEvents = remember(project.directory) {
        Channel<SshHostKeyChallenge>(Channel.UNLIMITED)
    }
    var servers by remember(project.directory) { mutableStateOf(emptyList<SshServer>()) }
    var selectedServerId by remember(project.directory) { mutableStateOf<String?>(null) }
    var command by remember(project.directory) { mutableStateOf("") }
    var settingsLoaded by remember(project.directory) { mutableStateOf(false) }
    var settingsSaved by remember(project.directory) { mutableStateOf(false) }
    var loading by remember(project.directory) { mutableStateOf(true) }
    var managingServers by remember { mutableStateOf(false) }
    var confirmingDeploy by remember { mutableStateOf(false) }
    var serverMenuExpanded by remember { mutableStateOf(false) }
    var activeOperation by remember { mutableStateOf<SshDeployOperation?>(null) }
    var deployJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var pendingHostKey by remember { mutableStateOf<SshHostKeyChallenge?>(null) }
    var running by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf(emptyList<String>()) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val selectedServer = servers.firstOrNull { it.id == selectedServerId }
    val logListState = rememberLazyListState()

    LaunchedEffect(project.directory) {
        loading = true
        try {
            val result = withContext(Dispatchers.IO) {
                DeployStorage.servers(context) to DeployStorage.projectSettings(context, project)
            }
            servers = result.first
            selectedServerId = result.second.serverId
            command = result.second.command
            val configuredServerId = result.second.serverId
            settingsSaved = configuredServerId != null &&
                result.first.any { it.id == configuredServerId } &&
                result.second.command.isNotBlank()
            settingsLoaded = true
        } catch (failure: IOException) {
            error = failure.message ?: "Could not load deploy settings."
        } catch (failure: SecurityException) {
            error = failure.message ?: "Could not access saved deploy settings."
        } finally {
            loading = false
        }
    }

    LaunchedEffect(logEvents) {
        for (line in logEvents) logs = (logs + line).takeLast(MAX_LOG_LINES)
    }
    LaunchedEffect(hostKeyEvents) {
        for (challenge in hostKeyEvents) pendingHostKey = challenge
    }
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) logListState.animateScrollToItem(logs.lastIndex)
    }

    DisposableEffect(logEvents, hostKeyEvents) {
        onDispose {
            activeOperation?.cancel()
            deployJob?.cancel()
            logEvents.close()
            hostKeyEvents.close()
        }
    }

    fun startDeploy(server: SshServer, deployCommand: String) {
        val operation = SshDeployOperation()
        activeOperation = operation
        logs = emptyList()
        error = null
        status = null
        running = true
        deployJob = scope.launch {
            try {
                val exitCode = SshDeployer.run(
                    context = context,
                    server = server,
                    command = deployCommand,
                    operation = operation,
                    onLog = { logEvents.trySend(it) },
                    onHostKeyChallenge = { challenge ->
                        if (hostKeyEvents.trySend(challenge).isFailure) challenge.respond(false)
                    },
                )
                if (exitCode == 0) {
                    status = "Deploy command completed successfully."
                } else {
                    error = "Deploy command exited with status $exitCode."
                }
            } catch (cancelled: CancellationException) {
                status = "Deploy cancelled."
                throw cancelled
            } catch (failure: IOException) {
                error = failure.message ?: "SSH deployment failed."
            } catch (failure: IllegalArgumentException) {
                error = failure.message ?: "SSH deployment settings are invalid."
            } catch (failure: SecurityException) {
                error = failure.message ?: "Android could not access the saved SSH key."
            } finally {
                running = false
                activeOperation = null
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text("Deploy", style = MaterialTheme.typography.titleLarge)
            TextButton(
                enabled = !running,
                onClick = { managingServers = true },
            ) { Text("Manage servers") }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                OutlinedButton(
                    enabled = !loading && !running,
                    onClick = { serverMenuExpanded = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(selectedServer?.name ?: "Choose SSH server")
                }
                DropdownMenu(
                    expanded = serverMenuExpanded,
                    onDismissRequest = { serverMenuExpanded = false },
                ) {
                    servers.forEach { server ->
                        DropdownMenuItem(
                            text = { Text("${server.name}  ·  ${server.endpoint}") },
                            onClick = {
                                selectedServerId = server.id
                                settingsSaved = false
                                serverMenuExpanded = false
                            },
                        )
                    }
                }
            }
        }
        OutlinedTextField(
            value = command,
            onValueChange = {
                command = it
                settingsSaved = false
            },
            label = { Text("Deploy command") },
            placeholder = { Text("e.g. cd /var/www/site && ./deploy.sh") },
            minLines = 2,
            maxLines = 4,
            enabled = !running,
            modifier = Modifier.fillMaxWidth(),
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(
                enabled = !loading && !running && selectedServerId != null &&
                    command.isNotBlank() && !settingsSaved,
                onClick = {
                    scope.launch {
                        error = null
                        try {
                            withContext(Dispatchers.IO) {
                                DeployStorage.saveProjectSettings(
                                    context,
                                    project,
                                    ProjectDeploySettings(selectedServerId, command),
                                )
                            }
                            settingsSaved = true
                            status = "Deploy settings saved for ${project.name}."
                        } catch (failure: IOException) {
                            error = failure.message ?: "Could not save deploy settings."
                        } catch (failure: SecurityException) {
                            error = failure.message ?: "Could not save deploy settings."
                        }
                    }
                },
            ) { Text("Save settings") }
            if (running) {
                TextButton(
                    onClick = {
                        activeOperation?.cancel()
                        deployJob?.cancel()
                    },
                ) { Text("Cancel deploy", color = MaterialTheme.colorScheme.error) }
            } else {
                Button(
                    enabled = !loading && settingsLoaded && settingsSaved &&
                        selectedServer != null && command.isNotBlank(),
                    onClick = { confirmingDeploy = true },
                ) { Text("Deploy") }
            }
        }
        if (running) CircularProgressIndicator(modifier = Modifier.height(24.dp))

        if (loading) Text("Loading deploy settings…")
        if (!loading && servers.isEmpty()) {
            Text("Add an SSH server to configure deployment.")
        }
        status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (logs.isNotEmpty()) {
            Text("Deploy logs", style = MaterialTheme.typography.titleSmall)
            LazyColumn(
                state = logListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 72.dp, max = 144.dp),
            ) {
                items(logs) { line -> Text(line, style = MaterialTheme.typography.bodySmall) }
            }
        }

        ProjectWebPreviewPane(
            project = project,
            local = false,
            modifier = Modifier.weight(1f),
        )
    }

    if (managingServers) {
        SshServerManagerDialog(
            context = context,
            servers = servers,
            onServersChanged = { updated ->
                servers = updated
                if (selectedServerId?.let { id -> updated.none { it.id == id } } == true) {
                    selectedServerId = null
                    settingsSaved = false
                }
            },
            onDismiss = { managingServers = false },
        )
    }

    if (confirmingDeploy) {
        val server = selectedServer
        AlertDialog(
            onDismissRequest = { confirmingDeploy = false },
            title = { Text("Run deploy command?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Connect to ${server?.username}@${server?.endpoint} as ${server?.name}.")
                    Text(command)
                    Text("This runs the command on the remote server and may change or delete remote files.")
                }
            },
            confirmButton = {
                TextButton(
                    enabled = server != null,
                    onClick = {
                        confirmingDeploy = false
                        server?.let { startDeploy(it, command) }
                    },
                ) { Text("Run deploy") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDeploy = false }) { Text("Cancel") }
            },
        )
    }

    pendingHostKey?.let { challenge ->
        AlertDialog(
            onDismissRequest = {
                pendingHostKey = null
                challenge.respond(false)
            },
            title = { Text("Verify SSH host key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${challenge.endpoint}  ·  ${challenge.algorithm}")
                    Text(challenge.fingerprint, style = MaterialTheme.typography.titleSmall)
                    Text("Compare this SHA-256 fingerprint with the server owner before trusting it. Devlen will remember this key for this host and port.")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingHostKey = null
                        challenge.respond(true)
                    },
                ) { Text("Trust and remember") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingHostKey = null
                        challenge.respond(false)
                    },
                ) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SshServerManagerDialog(
    context: Context,
    servers: List<SshServer>,
    onServersChanged: (List<SshServer>) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var editingServer by remember { mutableStateOf<SshServer?>(null) }
    var creatingServer by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<SshServer?>(null) }
    var forgetTarget by remember { mutableStateOf<SshServer?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("SSH servers") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (servers.isEmpty()) Text("No saved SSH servers.")
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(servers, key = { it.id }) { server ->
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(server.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${server.username}@${server.endpoint}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    enabled = !busy,
                                    onClick = {
                                        editingServer = server
                                        creatingServer = false
                                    },
                                    modifier = Modifier.weight(1f),
                                ) { Text("Edit") }
                                TextButton(
                                    enabled = !busy,
                                    onClick = { forgetTarget = server },
                                    modifier = Modifier.weight(1f),
                                ) { Text("Forget key") }
                                TextButton(
                                    enabled = !busy,
                                    onClick = { deleteTarget = server },
                                    modifier = Modifier.weight(1f),
                                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) CircularProgressIndicator()
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    creatingServer = true
                    editingServer = null
                },
            ) { Text("Add server") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("Done") }
        },
    )

    if (creatingServer || editingServer != null) {
        SshServerEditorDialog(
            initialServer = editingServer,
            saving = busy,
            saveError = error,
            onDismiss = {
                creatingServer = false
                editingServer = null
            },
            onSave = { server ->
                scope.launch {
                    busy = true
                    error = null
                    try {
                        val updated = withContext(Dispatchers.IO) {
                            DeployStorage.saveServer(context, server)
                            DeployStorage.servers(context)
                        }
                        onServersChanged(updated)
                        creatingServer = false
                        editingServer = null
                    } catch (failure: IOException) {
                        error = failure.message ?: "Could not save the SSH server."
                    } catch (failure: SecurityException) {
                        error = failure.message ?: "Could not save the SSH server."
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }

    deleteTarget?.let { server ->
        AlertDialog(
            onDismissRequest = { if (!busy) deleteTarget = null },
            title = { Text("Delete ${server.name}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This removes the saved SSH key and remembered host key from Devlen.")
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            try {
                                val updated = withContext(Dispatchers.IO) {
                                    DeployStorage.deleteServer(context, server.id)
                                    DeployStorage.servers(context)
                                }
                                onServersChanged(updated)
                                deleteTarget = null
                            } catch (failure: IOException) {
                                error = failure.message ?: "Could not delete the SSH server."
                            } catch (failure: SecurityException) {
                                error = failure.message ?: "Could not delete the SSH server."
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { deleteTarget = null }) { Text("Cancel") }
            },
        )
    }

    forgetTarget?.let { server ->
        AlertDialog(
            onDismissRequest = { if (!busy) forgetTarget = null },
            title = { Text("Forget ${server.name}'s host key?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The next deployment will require you to verify and trust the key presented by ${server.endpoint}.")
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            try {
                                withContext(Dispatchers.IO) {
                                    DeployStorage.forgetHostKey(context, server)
                                }
                                forgetTarget = null
                            } catch (failure: IOException) {
                                error = failure.message ?: "Could not forget the host key."
                            } catch (failure: SecurityException) {
                                error = failure.message ?: "Could not forget the host key."
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text("Forget key") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { forgetTarget = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SshServerEditorDialog(
    initialServer: SshServer?,
    saving: Boolean,
    saveError: String?,
    onDismiss: () -> Unit,
    onSave: (SshServer) -> Unit,
) {
    var name by remember(initialServer?.id) { mutableStateOf(initialServer?.name.orEmpty()) }
    var host by remember(initialServer?.id) { mutableStateOf(initialServer?.host.orEmpty()) }
    var port by remember(initialServer?.id) { mutableStateOf(initialServer?.port?.toString() ?: "22") }
    var username by remember(initialServer?.id) { mutableStateOf(initialServer?.username.orEmpty()) }
    var privateKey by remember(initialServer?.id) { mutableStateOf(initialServer?.privateKey.orEmpty()) }
    var passphrase by remember(initialServer?.id) {
        mutableStateOf(initialServer?.keyPassphrase.orEmpty())
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialServer == null) "Add SSH server" else "Edit SSH server") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Host or IP address") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("User") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = privateKey,
                    onValueChange = { privateKey = it },
                    label = { Text("Private key") },
                    minLines = 4,
                    maxLines = 8,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Key passphrase (optional)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                (saveError ?: error)?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving,
                onClick = {
                    try {
                        val normalizedName = name.trim()
                        val normalizedHost = normalizeSshHost(host)
                        val normalizedUser = username.trim()
                        val portNumber = port.toIntOrNull()
                            ?: throw IllegalArgumentException("Enter a valid port.")
                        require(normalizedName.isNotEmpty() && normalizedName.length <= 60) {
                            "Enter a server name up to 60 characters."
                        }
                        require(portNumber in 1..65535) {
                            "Enter a port between 1 and 65535."
                        }
                        require(normalizedUser.matches(Regex("[A-Za-z0-9._+-]{1,64}"))) {
                            "Enter a valid SSH user name."
                        }
                        require(privateKey.contains("PRIVATE KEY")) {
                            "Paste an SSH private key."
                        }
                        onSave(
                            SshServer(
                                id = initialServer?.id ?: UUID.randomUUID().toString(),
                                name = normalizedName,
                                host = normalizedHost,
                                port = portNumber,
                                username = normalizedUser,
                                privateKey = privateKey.trim(),
                                keyPassphrase = passphrase,
                            ),
                        )
                    } catch (failure: IllegalArgumentException) {
                        error = failure.message ?: "Check the SSH server details."
                    }
                },
            ) { Text(if (saving) "Saving…" else "Save server") }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private fun normalizeSshHost(value: String): String {
    val trimmed = value.trim().removeSurrounding("[", "]")
    require(
        trimmed.isNotBlank() && trimmed.length <= 253 &&
            trimmed.none { it.isWhitespace() || it in "/?#@" || it.code < 0x20 },
    ) { "Enter a valid SSH host." }
    if (':' in trimmed) {
        require(trimmed.matches(Regex("[A-Fa-f0-9:.%_-]+"))) { "Enter a valid SSH host." }
        return trimmed
    }
    val asciiHost = IDN.toASCII(trimmed)
    require(
        asciiHost.length <= 253 &&
            asciiHost.split('.').all { label ->
                label.length in 1..63 &&
                    label.matches(Regex("[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?"))
            },
    ) { "Enter a valid SSH host." }
    return asciiHost
}

private const val MAX_LOG_LINES = 300
