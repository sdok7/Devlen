package dev.devlen.agents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import dev.devlen.DevlenButton as Button
import dev.devlen.DevlenTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.devlen.ProjectStorage
import dev.devlen.bootstrap.InstalledEnvironment
import dev.devlen.terminal.TerminalPane
import dev.devlen.terminal.TerminalSessionMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

@Composable
internal fun CopilotAgentPane(projectDirectory: File) {
    val context = LocalContext.current.applicationContext
    val workManager = remember { WorkManager.getInstance(context) }
    val workInfos by workManager
        .getWorkInfosForUniqueWorkLiveData(CopilotInstallWorker.WORK_NAME)
        .observeAsState(initial = emptyList())
    val workInfo = workInfos.firstOrNull { !it.state.isFinished } ?: workInfos.lastOrNull()
    val projectPath = remember(projectDirectory) { projectDirectory.canonicalPath }
    var installed by remember { mutableStateOf(false) }
    var agentsFileError by remember(projectPath) { mutableStateOf<String?>(null) }
    var screenError by remember { mutableStateOf<String?>(null) }
    var activeSession by remember(projectPath) { mutableStateOf<TerminalSessionMode?>(null) }

    LaunchedEffect(projectPath) {
        try {
            withContext(Dispatchers.IO) {
                ProjectStorage.ensureAgentsFile(context, projectDirectory)
            }
        } catch (error: IOException) {
            agentsFileError = error.message ?: "Could not create AGENTS.md."
        } catch (error: IllegalArgumentException) {
            agentsFileError = error.message ?: "Could not create AGENTS.md."
        } catch (error: IllegalStateException) {
            agentsFileError = error.message ?: "Could not create AGENTS.md."
        } catch (error: SecurityException) {
            agentsFileError = error.message ?: "Could not create AGENTS.md."
        }
    }

    LaunchedEffect(workInfo?.state) {
        installed = withContext(Dispatchers.IO) {
            val environment = InstalledEnvironment.find(context)
            environment?.let {
                File(it.rootfs, "usr/local/bin/copilot").canExecute() &&
                    File(it.rootfs, "usr/local/bin/copilot.version").isFile
            } == true
        }
    }

    val sessionMode = activeSession
    if (sessionMode != null) {
        Column(modifier = Modifier.fillMaxSize()) {
            TextButton(
                onClick = { activeSession = null },
                modifier = Modifier.padding(horizontal = 12.dp),
            ) {
                Text("‹  Agent")
            }
            TerminalPane(projectDirectory, sessionMode, Modifier.weight(1f))
        }
        return
    }

    val state = workInfo?.state
    val isInstalling = state == WorkInfo.State.RUNNING ||
        state == WorkInfo.State.ENQUEUED ||
        state == WorkInfo.State.BLOCKED
    val progress = workInfo?.progress?.getInt(CopilotInstallWorker.PROGRESS_KEY, 0) ?: 0
    val phase = workInfo?.progress?.getString(CopilotInstallWorker.PHASE_KEY)
    val installError = workInfo?.outputData?.getString(CopilotInstallWorker.ERROR_KEY)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("GitHub Copilot CLI", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Text("Runs in this project's Debian workspace.")

        agentsFileError?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }

        screenError?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }

        if (isInstalling) {
            Spacer(Modifier.height(24.dp))
            Text(phase ?: "Preparing Copilot CLI…")
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = progress / 100f,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Text("$progress%")
        } else if (!installed) {
            if (state == WorkInfo.State.FAILED && !installError.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(installError, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = {
                    try {
                        val request = OneTimeWorkRequestBuilder<CopilotInstallWorker>()
                            .setConstraints(
                                Constraints.Builder()
                                    .setRequiredNetworkType(NetworkType.CONNECTED)
                                    .build(),
                            )
                            .setBackoffCriteria(
                                BackoffPolicy.EXPONENTIAL,
                                RETRY_DELAY_SECONDS,
                                TimeUnit.SECONDS,
                            )
                            .build()
                        workManager.enqueueUniqueWork(
                            CopilotInstallWorker.WORK_NAME,
                            ExistingWorkPolicy.KEEP,
                            request,
                        )
                        screenError = null
                    } catch (error: IllegalStateException) {
                        screenError = error.message ?: "Could not start Copilot CLI installation."
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
            ) {
                Text(if (state == WorkInfo.State.FAILED) "Retry install" else "Install Copilot CLI")
            }
        } else {
            Spacer(Modifier.height(24.dp))
            Text("Copilot login is stored separately from Git configuration.")
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { activeSession = TerminalSessionMode.COPILOT_LOGIN },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
            ) {
                Text("Log in to GitHub")
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { activeSession = TerminalSessionMode.COPILOT },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
            ) {
                Text("Start Copilot")
            }
        }
    }
}

private const val RETRY_DELAY_SECONDS = 30L
