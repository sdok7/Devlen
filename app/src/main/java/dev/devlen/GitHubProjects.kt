package dev.devlen

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import dev.devlen.DevlenButton as Button
import dev.devlen.DevlenOutlinedButton as OutlinedButton
import dev.devlen.DevlenTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

@Composable
internal fun GitHubRepositoryPicker(
    initialProjectName: String,
    onCancel: () -> Unit,
    onProjectCreated: (Project) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var projectName by remember { mutableStateOf(initialProjectName) }
    var user by remember { mutableStateOf<GitHubUser?>(null) }
    var repositories by remember { mutableStateOf(emptyList<GitHubRepository>()) }
    var selectedRepository by remember { mutableStateOf<GitHubRepository?>(null) }
    var accountLoading by remember { mutableStateOf(true) }
    var repositoriesLoading by remember { mutableStateOf(false) }
    var cloning by remember { mutableStateOf(false) }
    var reloadRepositories by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            user = withContext(Dispatchers.IO) { GitHubTokenStore.readAccount(context) }
        } catch (failure: IOException) {
            error = failure.message ?: "Could not load the GitHub account."
        } finally {
            accountLoading = false
        }
    }

    LaunchedEffect(user, reloadRepositories) {
        repositories = emptyList()
        selectedRepository = null
        if (user != null) {
            repositoriesLoading = true
            error = null
            try {
                repositories = withContext(Dispatchers.IO) {
                    val token = GitHubTokenStore.readToken(context)
                        ?: throw IOException("Sign in to GitHub again to load repositories.")
                    GitHubApi.repositories(token)
                }
            } catch (failure: IOException) {
                error = failure.message ?: "Could not load GitHub repositories."
            } finally {
                repositoriesLoading = false
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = onCancel,
                enabled = !cloning,
                modifier = Modifier.weight(1f),
            ) { Text("‹  Projects") }
            Text(
                "Clone from GitHub",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        OutlinedTextField(
            value = projectName,
            onValueChange = {
                projectName = it
                error = null
            },
            label = { Text("Project name") },
            singleLine = true,
            enabled = !cloning,
            modifier = Modifier.fillMaxWidth(),
        )
        GitHubAccountControl(
            user = user,
            onUserChanged = {
                user = it
                error = null
            },
        )
        if (accountLoading || repositoriesLoading || cloning) {
            Text(
                when {
                    cloning -> "Cloning repository…"
                    accountLoading -> "Loading GitHub account…"
                    else -> "Loading repositories…"
                },
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (user != null && !repositoriesLoading) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Choose a repository",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(
                    enabled = !cloning,
                    onClick = { reloadRepositories++ },
                    modifier = Modifier.weight(1f),
                ) { Text("Refresh") }
            }
            if (repositories.isEmpty()) {
                Text("No repositories found.")
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(repositories, key = { it.id }) { repository ->
                        OutlinedButton(
                            onClick = { selectedRepository = repository },
                            enabled = !cloning,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                (if (selectedRepository?.id == repository.id) "✓  " else "") +
                                    repository.fullName +
                                    if (repository.isPrivate) "  ·  Private" else "",
                            )
                        }
                    }
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            enabled = user != null && selectedRepository != null && !cloning &&
                !accountLoading && !repositoriesLoading,
            onClick = {
                val repository = selectedRepository ?: return@Button
                scope.launch {
                    cloning = true
                    error = null
                    try {
                        val project = withContext(Dispatchers.IO) {
                            val token = GitHubTokenStore.readToken(context)
                                ?: throw IOException("Sign in to GitHub again to clone repositories.")
                            GitRepository.cloneProject(
                                context,
                                projectName,
                                repository,
                                token,
                            )
                        }
                        onProjectCreated(project)
                    } catch (failure: IOException) {
                        error = failure.message ?: "Could not clone the repository."
                    } catch (failure: IllegalArgumentException) {
                        error = failure.message ?: "The project name is invalid."
                    } catch (failure: IllegalStateException) {
                        error = failure.message ?: "Could not create the project."
                    } catch (failure: SecurityException) {
                        error = failure.message ?: "Could not access the project folder."
                    } finally {
                        cloning = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (cloning) "Cloning…" else "Clone repository")
        }
    }
}

@Composable
internal fun ProjectChangesPane(project: Project, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var user by remember(project.directory) { mutableStateOf<GitHubUser?>(null) }
    var changes by remember(project.directory) { mutableStateOf(emptyList<GitChange>()) }
    var history by remember(project.directory) { mutableStateOf(emptyList<GitHistoryEntry>()) }
    var commitMessage by remember(project.directory) { mutableStateOf("") }
    var selectedDiff by remember { mutableStateOf<Pair<String, String>?>(null) }
    var discardTarget by remember { mutableStateOf<GitChange?>(null) }
    var restoreTarget by remember { mutableStateOf<GitHistoryEntry?>(null) }
    var busy by remember(project.directory) { mutableStateOf(false) }
    var refreshing by remember(project.directory) { mutableStateOf(true) }
    var refreshKey by remember(project.directory) { mutableStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(project.directory) {
        try {
            user = withContext(Dispatchers.IO) { GitHubTokenStore.readAccount(context) }
        } catch (failure: IOException) {
            error = failure.message ?: "Could not load the GitHub account."
        }
    }

    LaunchedEffect(project.directory, refreshKey) {
        refreshing = true
        try {
            val result = withContext(Dispatchers.IO) {
                GitRepository.changes(project) to GitRepository.history(project)
            }
            changes = result.first
            history = result.second
            selectedDiff = null
        } catch (failure: IOException) {
            error = failure.message ?: "Could not load project changes."
        } finally {
            refreshing = false
        }
    }

    fun perform(action: suspend () -> String) {
        scope.launch {
            busy = true
            error = null
            message = null
            try {
                message = withContext(Dispatchers.IO) { action() }
                refreshKey++
            } catch (failure: IOException) {
                error = failure.message ?: "The Git operation failed."
            } catch (failure: IllegalArgumentException) {
                error = failure.message ?: "The Git operation failed."
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GitHubAccountControl(
            user = user,
            onUserChanged = {
                user = it
                error = null
            },
        )
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                enabled = user != null && !busy,
                onClick = {
                    val currentUser = user ?: return@TextButton
                    perform {
                        val token = GitHubTokenStore.readToken(context)
                            ?: throw IOException("Sign in to GitHub again.")
                        GitRepository.pull(project, currentUser, token)
                    }
                },
            ) { Text("Pull") }
            TextButton(
                enabled = user != null && !busy,
                onClick = {
                    val currentUser = user ?: return@TextButton
                    perform {
                        val id = GitRepository.commit(project, currentUser, commitMessage)
                        "Created commit ${id.take(8)}."
                    }
                },
            ) { Text("Commit") }
            TextButton(
                enabled = user != null && !busy,
                onClick = {
                    perform {
                        val token = GitHubTokenStore.readToken(context)
                            ?: throw IOException("Sign in to GitHub again.")
                        GitRepository.push(project, token)
                    }
                },
            ) { Text("Push") }
            TextButton(
                enabled = !busy && !refreshing,
                onClick = { refreshKey++ },
            ) { Text("Refresh") }
        }
        OutlinedTextField(
            value = commitMessage,
            onValueChange = { commitMessage = it },
            label = { Text("Commit message") },
            singleLine = true,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
        if (busy || refreshing) {
            Text(if (busy) "Working…" else "Refreshing…", color = MaterialTheme.colorScheme.primary)
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                Text("Working tree", style = MaterialTheme.typography.titleLarge)
                if (!refreshing && changes.isEmpty()) Text("No uncommitted changes.")
            }
            items(changes, key = { it.path }) { change ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedDiff = change.path to change.diff }
                            .padding(vertical = 8.dp),
                    ) {
                        Text(change.path, style = MaterialTheme.typography.bodyLarge)
                        Text(change.state, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(
                        enabled = !busy,
                        onClick = { discardTarget = change },
                        modifier = Modifier.weight(0.65f),
                    ) { Text("Revert") }
                }
            }
            item {
                Spacer(Modifier.height(8.dp))
                Text("History", style = MaterialTheme.typography.titleLarge)
                if (!refreshing && history.isEmpty()) Text("No commits yet.")
            }
            items(history, key = { it.id }) { entry ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text("${entry.shortId}  ${entry.message}")
                    Text(
                        "${entry.author} · ${entry.changedPaths.size} file(s)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { selectedDiff = entry.shortId to entry.diff },
                        ) { Text("View diff") }
                        TextButton(
                            enabled = user != null && !busy,
                            onClick = { restoreTarget = entry },
                        ) { Text("Restore as new commit") }
                    }
                }
            }
        }
    }

    discardTarget?.let { change ->
        AlertDialog(
            onDismissRequest = { discardTarget = null },
            title = { Text("Revert ${change.path}?") },
            text = { Text("This discards all staged and unstaged changes to this file.") },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        val target = change.path
                        discardTarget = null
                        perform {
                            GitRepository.discard(project, target)
                            "Changes to $target reverted."
                        }
                    },
                ) { Text("Revert", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { discardTarget = null }) { Text("Cancel") }
            },
        )
    }

    restoreTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { restoreTarget = null },
            title = { Text("Restore ${entry.shortId}?") },
            text = {
                Text("This creates a new commit that reverts “${entry.message}”. Existing history is preserved.")
            },
            confirmButton = {
                TextButton(
                    enabled = user != null && !busy,
                    onClick = {
                        val currentUser = user ?: return@TextButton
                        restoreTarget = null
                        perform {
                            GitRepository.restore(project, currentUser, entry.id)
                            "Restore commit created."
                        }
                    },
                ) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { restoreTarget = null }) { Text("Cancel") }
            },
        )
    }

    selectedDiff?.let { (title, diff) ->
        AlertDialog(
            onDismissRequest = { selectedDiff = null },
            title = { Text(title) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        diff.ifBlank { "No textual diff available." },
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedDiff = null }) { Text("Close") }
            },
        )
    }
}
