package dev.devlen

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import dev.devlen.bootstrap.BootstrapConfig
import dev.devlen.bootstrap.DebianInstallWorker
import dev.devlen.bootstrap.InstalledEnvironment
import dev.devlen.DevlenButton as Button
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(14, 14, 17)
        window.navigationBarColor = android.graphics.Color.rgb(14, 14, 17)
        window.decorView.systemUiVisibility = window.decorView.systemUiVisibility and
            (android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR).inv()
        setContent {
            DevlenTheme {
                DevlenApp()
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun DevlenApp() {
    val context = LocalContext.current.applicationContext
    val workManager = remember { WorkManager.getInstance(context) }
    val workInfos by workManager
        .getWorkInfosForUniqueWorkLiveData(BootstrapConfig.WORK_NAME)
        .observeAsState(initial = emptyList())
    val workInfo = workInfos.firstOrNull { !it.state.isFinished } ?: workInfos.lastOrNull()
    var installedEnvironment by remember { mutableStateOf<InstalledEnvironment?>(null) }
    var supportedDevice by remember { mutableStateOf(true) }
    var homeRoute by remember { mutableStateOf(HomeRoute.HOME) }
    var selectedProject by remember { mutableStateOf<Project?>(null) }

    LaunchedEffect(Unit) {
        installedEnvironment = withContext(Dispatchers.IO) {
            ProfileStorage.initialize(context)
            InstalledEnvironment.find(context)
        }
        supportedDevice = android.os.Build.SUPPORTED_ABIS.any {
            BootstrapConfig.forAndroidAbi(it) != null
        }
    }

    LaunchedEffect(workInfo?.state) {
        if (workInfo?.state == WorkInfo.State.SUCCEEDED) {
            installedEnvironment = withContext(Dispatchers.IO) {
                InstalledEnvironment.find(context)
            }
        }
    }

    val environment = installedEnvironment
    if (environment != null) {
        val project = selectedProject
        if (project == null) {
            HomeScreen(
                route = homeRoute,
                onNavigate = { homeRoute = it },
                onOpenProject = { selectedProject = it },
            )
        } else {
            ProjectWorkspace(
                project = project,
                onHome = {
                    selectedProject = null
                    homeRoute = HomeRoute.PROJECTS
                },
            )
        }
    } else {
        InstallScreen(
            supportedDevice = supportedDevice,
            workInfo = workInfo,
            onInstall = {
                val request = OneTimeWorkRequestBuilder<DebianInstallWorker>()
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
                    BootstrapConfig.WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    request,
                )
            },
        )
    }
}

@androidx.compose.runtime.Composable
private fun InstallScreen(
    supportedDevice: Boolean,
    workInfo: WorkInfo?,
    onInstall: () -> Unit,
) {
    val state = workInfo?.state
    val isWorking = state == WorkInfo.State.RUNNING ||
        state == WorkInfo.State.ENQUEUED ||
        state == WorkInfo.State.BLOCKED
    val progress = workInfo?.progress?.getInt(DebianInstallWorker.PROGRESS_KEY, 0) ?: 0
    val phase = workInfo?.progress?.getString(DebianInstallWorker.PHASE_KEY)
    val error = workInfo?.outputData?.getString(DebianInstallWorker.ERROR_KEY)

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Devlen", style = MaterialTheme.typography.headlineLarge)
            Spacer(modifier = Modifier.height(12.dp))
            Text("Install Debian to start the terminal.")
            Spacer(modifier = Modifier.height(32.dp))

            if (isWorking) {
                Text(phase ?: "Preparing Debian…")
                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = progress / 100f,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text("$progress%")
            } else if (!supportedDevice) {
                Text("This device's CPU architecture is not supported.")
            } else {
                if (state == WorkInfo.State.FAILED && !error.isNullOrBlank()) {
                    Text(error, color = MaterialTheme.colorScheme.error)
                    Spacer(modifier = Modifier.height(16.dp))
                }
                Button(
                    onClick = onInstall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                ) {
                    Text(if (state == WorkInfo.State.FAILED) "Retry install" else "Install Debian")
                }
            }
        }
    }
}

private const val RETRY_DELAY_SECONDS = 30L
