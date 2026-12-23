package dev.devlen

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import dev.devlen.DevlenButton as Button
import dev.devlen.DevlenTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.IOException

@Composable
internal fun GitHubAccountControl(
    user: GitHubUser?,
    onUserChanged: (GitHubUser?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var deviceFlow by remember { mutableStateOf<GitHubDeviceFlow?>(null) }
    var authorizationJob by remember { mutableStateOf<Job?>(null) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { authorizationJob?.cancel() }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (user == null) {
            Button(
                enabled = !working,
                onClick = {
                    authorizationJob = scope.launch {
                        working = true
                        error = null
                        status = "Requesting a GitHub device code…"
                        try {
                            val flow = withContext(Dispatchers.IO) {
                                GitHubApi.requestDeviceFlow()
                            }
                            deviceFlow = flow
                            status = "Enter this code on GitHub to authorize Devlen."
                            var interval = flow.intervalSeconds.coerceAtLeast(1L)
                            val expiresAt =
                                SystemClock.elapsedRealtime() + flow.expiresInSeconds * 1000
                            while (SystemClock.elapsedRealtime() < expiresAt) {
                                val remaining = expiresAt - SystemClock.elapsedRealtime()
                                delay(minOf(interval * 1000, remaining))
                                when (val result = withContext(Dispatchers.IO) {
                                    GitHubApi.pollDeviceFlow(flow)
                                }) {
                                    GitHubDevicePoll.Pending -> Unit
                                    is GitHubDevicePoll.SlowDown ->
                                        interval += result.extraSeconds.coerceAtLeast(5L)
                                    GitHubDevicePoll.Expired -> {
                                        throw IOException("GitHub's device code expired. Start sign-in again.")
                                    }
                                    GitHubDevicePoll.Denied -> {
                                        throw IOException("GitHub authorization was denied.")
                                    }
                                    is GitHubDevicePoll.Authorized -> {
                                        val account = withContext(Dispatchers.IO) {
                                            val signedInUser = GitHubApi.currentUser(result.accessToken)
                                            GitHubTokenStore.save(
                                                context,
                                                result.accessToken,
                                                signedInUser,
                                            )
                                            signedInUser
                                        }
                                        onUserChanged(account)
                                        deviceFlow = null
                                        status = "Signed in to GitHub as @${account.login}."
                                        return@launch
                                    }
                                }
                            }
                            throw IOException("GitHub's device code expired. Start sign-in again.")
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: IOException) {
                            error = failure.message ?: "GitHub sign-in failed."
                            deviceFlow = null
                            status = null
                        } finally {
                            working = false
                        }
                    }
                },
            ) { Text("Sign in to GitHub") }
        } else {
            Text("Signed in as @${user.login}", style = MaterialTheme.typography.titleMedium)
            TextButton(
                enabled = !working,
                onClick = {
                    authorizationJob = scope.launch {
                        working = true
                        error = null
                        try {
                            withContext(Dispatchers.IO) { GitHubTokenStore.clear(context) }
                            onUserChanged(null)
                            status = null
                        } catch (failure: IOException) {
                            error = failure.message ?: "Could not sign out of GitHub."
                        } finally {
                            working = false
                        }
                    }
                },
            ) { Text("Sign out") }
        }

        if (working) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        status?.let { Text(it) }
        deviceFlow?.let { flow ->
            Text(flow.userCode, style = MaterialTheme.typography.headlineMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    try {
                        openVerification(context, flow)
                    } catch (failure: IOException) {
                        error = failure.message ?: "Could not open GitHub verification."
                    }
                }, modifier = Modifier.weight(1f)) {
                    Text("Open GitHub")
                }
                TextButton(onClick = {
                    val clipboard =
                        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("GitHub device code", flow.userCode))
                    Toast.makeText(context, "Code copied", Toast.LENGTH_SHORT).show()
                }, modifier = Modifier.weight(1f)) {
                    Text("Copy code")
                }
                TextButton(onClick = {
                    authorizationJob?.cancel()
                    authorizationJob = null
                    deviceFlow = null
                    working = false
                    status = null
                }, modifier = Modifier.weight(1f)) { Text("Cancel") }
            }
            Spacer(Modifier.height(2.dp))
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

private fun openVerification(context: Context, flow: GitHubDeviceFlow) {
    val uri = Uri.parse(flow.completeUri ?: flow.verificationUri)
    if (uri.scheme != "https" || uri.host != "github.com") {
        throw IOException("GitHub returned an invalid verification URL.")
    }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No browser is available to open GitHub.", Toast.LENGTH_SHORT).show()
    }
}
