package dev.devlen

import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import dev.devlen.terminal.TerminalPane
import dev.devlen.terminal.TerminalService
import dev.devlen.agents.CopilotAgentPane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.IOException

internal enum class HomeRoute {
    HOME,
    PROJECTS,
    GITHUB,
    AGENTS,
}

@Composable
internal fun HomeScreen(
    route: HomeRoute,
    onNavigate: (HomeRoute) -> Unit,
    onOpenProject: (Project) -> Unit,
) {
    BackHandler(enabled = route != HomeRoute.HOME) {
        onNavigate(HomeRoute.HOME)
    }

    when (route) {
        HomeRoute.HOME -> HomeMenu(onNavigate)
        HomeRoute.PROJECTS -> ProjectsScreen(onNavigate, onOpenProject)
        HomeRoute.GITHUB -> GitHubScreen(onHome = { onNavigate(HomeRoute.HOME) })
        HomeRoute.AGENTS -> AgentsProjectsScreen(onNavigate, onOpenProject)
    }
}

@Composable
private fun AgentsProjectsScreen(
    onNavigate: (HomeRoute) -> Unit,
    onOpenProject: (Project) -> Unit,
) {
    val context = LocalContext.current
    var projects by remember { mutableStateOf(emptyList<Project>()) }

    LaunchedEffect(Unit) { projects = ProjectStorage.list(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
    ) {
        TextButton(onClick = { onNavigate(HomeRoute.HOME) }) {
            Text("‹  Home")
        }
        Text("Agents", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Text("Choose a project to install or run GitHub Copilot CLI.")
        Spacer(Modifier.height(20.dp))
        if (projects.isEmpty()) {
            Text("Create a project first.")
            Spacer(Modifier.height(12.dp))
            HomeButton("Projects") { onNavigate(HomeRoute.PROJECTS) }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(projects, key = { it.directory.absolutePath }) { project ->
                    Button(
                        onClick = { onOpenProject(project) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp),
                    ) {
                        Text(project.name)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeMenu(onNavigate: (HomeRoute) -> Unit) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Devlen", style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(32.dp))
            HomeButton("Projects") { onNavigate(HomeRoute.PROJECTS) }
            Spacer(Modifier.height(16.dp))
            HomeButton("GitHub") { onNavigate(HomeRoute.GITHUB) }
            Spacer(Modifier.height(16.dp))
            HomeButton("Agents") { onNavigate(HomeRoute.AGENTS) }
        }
    }
}

@Composable
private fun HomeButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp),
    ) {
        Text(label, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun ProjectsScreen(
    onNavigate: (HomeRoute) -> Unit,
    onOpenProject: (Project) -> Unit,
) {
    val context = LocalContext.current
    var projects by remember { mutableStateOf(emptyList<Project>()) }
    var newProjectName by remember { mutableStateOf("") }
    var cloneFromGitHub by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun refreshProjects() {
        projects = ProjectStorage.list(context)
    }

    LaunchedEffect(Unit) { refreshProjects() }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
        ) {
            TextButton(onClick = { onNavigate(HomeRoute.HOME) }) {
                Text("‹  Home")
            }
            Text("Projects", style = MaterialTheme.typography.headlineMedium)
            if (cloneFromGitHub) {
                GitHubRepositoryPicker(
                    initialProjectName = newProjectName,
                    onCancel = { cloneFromGitHub = false },
                    onProjectCreated = onOpenProject,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.height(20.dp))
                OutlinedTextField(
                    value = newProjectName,
                    onValueChange = {
                        newProjectName = it
                        error = null
                    },
                    label = { Text("Project name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        try {
                            onOpenProject(ProjectStorage.create(context, newProjectName))
                        } catch (failure: IllegalArgumentException) {
                            error = failure.message
                        } catch (failure: IllegalStateException) {
                            error = failure.message
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp),
                ) {
                    Text("Create empty project")
                }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = {
                        cloneFromGitHub = true
                        error = null
                    },
                ) {
                    Text("Clone from GitHub")
                }
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(16.dp))
                Text("Your projects", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                if (projects.isEmpty()) {
                    Text("No projects yet.")
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(projects, key = { it.directory.absolutePath }) { project ->
                            Button(
                                onClick = { onOpenProject(project) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(60.dp),
                            ) {
                                Text(
                                    project.name +
                                        if (project.isLegacy) " (existing storage)" else "",
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GitHubScreen(onHome: () -> Unit, homeLabel: String = "Home") {
    val context = LocalContext.current
    var canGoBack by remember { mutableStateOf(false) }
    var loadingProgress by remember { mutableStateOf(0) }
    var account by remember { mutableStateOf<GitHubUser?>(null) }
    var accountError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            account = withContext(Dispatchers.IO) { GitHubTokenStore.readAccount(context) }
        } catch (failure: IOException) {
            accountError = failure.message ?: "Could not load the GitHub account."
        }
    }

    val webView = remember(context) {
        WebView(context).apply {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                allowFileAccessFromFileURLs = false
                allowUniversalAccessFromFileURLs = false
                mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                safeBrowsingEnabled = true
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
                WebSettingsCompat.setForceDark(settings, WebSettingsCompat.FORCE_DARK_ON)
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) {
                WebSettingsCompat.setForceDarkStrategy(
                    settings,
                    WebSettingsCompat.DARK_STRATEGY_PREFER_WEB_THEME_OVER_USER_AGENT_DARKENING,
                )
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, true)
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean = !isAllowedGitHubUrl(request.url)

                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? {
                    if (isAllowedGitHubUrl(request.url)) return null
                    return WebResourceResponse(
                        "text/plain",
                        "utf-8",
                        ByteArrayInputStream(ByteArray(0)),
                    )
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    loadingProgress = 0
                    canGoBack = view.canGoBack()
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    canGoBack = view.canGoBack()
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: android.webkit.WebResourceError,
                ) {
                    if (request.isForMainFrame) loadingProgress = 100
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    loadingProgress = newProgress
                    canGoBack = view.canGoBack()
                }
            }
            loadUrl(GITHUB_URL)
        }
    }

    BackHandler {
        if (canGoBack) webView.goBack() else onHome()
    }

    DisposableEffect(webView) {
        onDispose {
            CookieManager.getInstance().flush()
            webView.destroy()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            GitHubAccountControl(
                user = account,
                onUserChanged = {
                    account = it
                    accountError = null
                },
            )
            accountError?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(onClick = onHome) { Text("‹  $homeLabel") }
            Text("GitHub", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { if (canGoBack) webView.goBack() },
                enabled = canGoBack,
            ) {
                Text("Back")
            }
            TextButton(onClick = { webView.reload() }) { Text("Refresh") }
        }
        if (loadingProgress < 100) {
            LinearProgressIndicator(
                progress = loadingProgress / 100f,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        AndroidView(
            factory = { webView },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun ProjectWorkspace(project: Project, onHome: () -> Unit) {
    val context = LocalContext.current
    var projectSection by remember(project.directory) { mutableStateOf(ProjectSection.CODE) }
    var codeTab by remember(project.directory) { mutableStateOf(CodeTab.AGENT) }
    var showDeleteDialog by remember(project.directory) { mutableStateOf(false) }
    var deleteConfirmation by remember(project.directory) { mutableStateOf("") }
    var deleteError by remember(project.directory) { mutableStateOf<String?>(null) }
    var isDeleting by remember(project.directory) { mutableStateOf(false) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    BackHandler {
        onHome()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Text(
                    project.name,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(24.dp),
                )
                ProjectSection.entries.forEach { section ->
                    Button(
                        onClick = {
                            projectSection = section
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .height(56.dp),
                    ) {
                        Text(section.label)
                    }
                }
                TextButton(
                    onClick = {
                        scope.launch { drawerState.close() }
                        onHome()
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    Text("Home")
                }
                TextButton(
                    onClick = {
                        deleteConfirmation = ""
                        deleteError = null
                        showDeleteDialog = true
                        scope.launch { drawerState.close() }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    Text("Delete project", color = MaterialTheme.colorScheme.error)
                }
            }
        },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                    Text("☰", style = MaterialTheme.typography.headlineSmall)
                }
                Text(
                    project.name,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }

            when (projectSection) {
                ProjectSection.CODE -> {
                    ScrollableTabRow(selectedTabIndex = codeTab.ordinal) {
                        CodeTab.entries.forEach { tab ->
                            Tab(
                                selected = codeTab == tab,
                                onClick = { codeTab = tab },
                                text = { Text(tab.label) },
                            )
                        }
                    }
                    when (codeTab) {
                        CodeTab.AGENT -> CopilotAgentPane(project.directory)
                        CodeTab.TERMINAL -> TerminalPane(project.directory)
                        CodeTab.FILES -> ProjectFilesPane(project, Modifier.weight(1f))
                        CodeTab.CHANGES -> ProjectChangesPane(project, Modifier.weight(1f))
                        CodeTab.PREVIEW -> ProjectWebPreviewPane(
                            project,
                            local = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                ProjectSection.DEPLOY -> ProjectWebPreviewPane(
                    project,
                    local = false,
                    modifier = Modifier.weight(1f),
                )
                ProjectSection.GITHUB -> GitHubScreen(
                    onHome = { projectSection = ProjectSection.CODE },
                    homeLabel = "Project",
                )
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!isDeleting) showDeleteDialog = false
            },
            title = { Text("Delete ${project.name}?") },
            text = {
                Column {
                    Text("This permanently deletes the project folder. Any unpushed work is lost.")
                    Spacer(Modifier.height(12.dp))
                    Text("Type ${project.name} to confirm.")
                    OutlinedTextField(
                        value = deleteConfirmation,
                        onValueChange = {
                            deleteConfirmation = it
                            deleteError = null
                        },
                        label = { Text("Project name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    deleteError?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = deleteConfirmation == project.name && !isDeleting,
                    onClick = {
                        scope.launch {
                            isDeleting = true
                            try {
                                TerminalService.requestStop(context, project.directory)
                                withContext(Dispatchers.IO) {
                                    ProjectStorage.delete(context, project, deleteConfirmation)
                                }
                                showDeleteDialog = false
                                onHome()
                            } catch (failure: IOException) {
                                deleteError = failure.message ?: "Could not delete the project."
                            } catch (failure: IllegalArgumentException) {
                                deleteError = failure.message ?: "Could not delete the project."
                            } catch (failure: SecurityException) {
                                deleteError = failure.message ?: "Could not delete the project."
                            } catch (failure: IllegalStateException) {
                                deleteError = failure.message ?: "Could not delete the project."
                            } finally {
                                isDeleting = false
                            }
                        }
                    },
                ) {
                    Text(if (isDeleting) "Deleting…" else "Delete")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isDeleting,
                    onClick = { showDeleteDialog = false },
                ) {
                    Text("Cancel")
                }
            },
        )
    }
}

private enum class ProjectSection(val label: String) {
    CODE("Code"),
    DEPLOY("Deploy"),
    GITHUB("GitHub"),
}

private enum class CodeTab(val label: String) {
    AGENT("Agent"),
    TERMINAL("Terminal"),
    FILES("Files"),
    CHANGES("Changes"),
    PREVIEW("Preview"),
}

private const val GITHUB_URL = "https://github.com"
private val ALLOWED_GITHUB_DOMAINS = setOf(
    "github.com",
    "githubassets.com",
    "githubusercontent.com",
)

private fun isAllowedGitHubUrl(uri: Uri): Boolean {
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase() ?: return false
    return ALLOWED_GITHUB_DOMAINS.any { domain ->
        host == domain || host.endsWith(".$domain")
    }
}
