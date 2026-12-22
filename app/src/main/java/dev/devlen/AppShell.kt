package dev.devlen

import android.webkit.CookieManager
import android.webkit.WebChromeClient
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import dev.devlen.terminal.TerminalPane
import kotlinx.coroutines.launch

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
        HomeRoute.GITHUB -> GitHubScreen { onNavigate(HomeRoute.HOME) }
        HomeRoute.AGENTS -> ComingSoonScreen("Agents")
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
                Text("Create project")
            }
            error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(24.dp))
            Text("Your projects", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            if (projects.isEmpty()) {
                Text("No projects yet.")
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(projects, key = { it.name }) { project ->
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
}

@Composable
private fun GitHubScreen(onHome: () -> Unit) {
    val context = LocalContext.current
    var canGoBack by remember { mutableStateOf(false) }
    val webView = remember(context) {
        WebView(context).apply {
            CookieManager.getInstance().setAcceptCookie(true)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    canGoBack = view.canGoBack()
                }
            }
            webChromeClient = WebChromeClient()
            loadUrl(GITHUB_URL)
        }
    }

    BackHandler(enabled = canGoBack) {
        webView.goBack()
    }

    DisposableEffect(webView) {
        onDispose {
            CookieManager.getInstance().flush()
            webView.destroy()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(onClick = onHome) { Text("‹  Home") }
            Text("GitHub", style = MaterialTheme.typography.titleLarge)
        }
        AndroidView(
            factory = { webView },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun ProjectWorkspace(project: Project, onHome: () -> Unit) {
    var projectSection by remember(project.directory) { mutableStateOf(ProjectSection.CODE) }
    var codeTab by remember(project.directory) { mutableStateOf(CodeTab.AGENT) }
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
                        CodeTab.AGENT -> ComingSoonScreen("Agent")
                        CodeTab.TERMINAL -> TerminalPane(project.directory)
                        CodeTab.FILES -> ComingSoonScreen("Files")
                        CodeTab.CHANGES -> ComingSoonScreen("Changes")
                        CodeTab.PREVIEW -> ComingSoonScreen("Preview")
                    }
                }
                ProjectSection.DEPLOY -> ComingSoonScreen("Deploy")
                ProjectSection.GITHUB -> ComingSoonScreen("GitHub")
            }
        }
    }
}

@Composable
private fun ComingSoonScreen(feature: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(feature, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Text("Coming soon")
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
