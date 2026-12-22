package dev.devlen

import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URI
import java.net.URISyntaxException

@Composable
internal fun ProjectWebPreviewPane(
    project: Project,
    local: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val preferences = remember(project.directory) {
        context.getSharedPreferences("project-preview", 0)
    }
    val preferenceKey = remember(project.directory) {
        "url:${project.directory.canonicalPath}"
    }
    var input by remember(project.directory, local) {
        mutableStateOf(
            if (local) "3000" else preferences.getString(preferenceKey, "").orEmpty(),
        )
    }
    var loadedUrl by remember(project.directory, local) { mutableStateOf<String?>(null) }
    var loadError by remember(project.directory, local) { mutableStateOf<String?>(null) }
    var loading by remember(project.directory, local) { mutableStateOf(false) }
    val webView = remember(context, project.directory, local) {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.safeBrowsingEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    val uri = request.url
                    return if (local) !uri.isLoopbackHttp() else !uri.isWebUrl()
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    loading = true
                    loadError = null
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    loading = false
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: android.webkit.WebResourceError,
                ) {
                    if (request.isForMainFrame) {
                        loading = false
                        loadError = error.description.toString()
                    }
                }
            }
        }
    }

    DisposableEffect(webView) {
        onDispose { webView.destroy() }
    }

    LaunchedEffect(project.directory, local) {
        if (!local) {
            val savedUrl = preferences.getString(preferenceKey, null)
            if (savedUrl != null && normalizeWebsiteUrl(savedUrl) != null) {
                loadedUrl = savedUrl
                webView.loadUrl(savedUrl)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
    ) {
        Text(
            if (local) "Local preview" else "Deployed website",
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(8.dp))
        if (local) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("localhost:", modifier = Modifier.padding(top = 16.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("Saved website URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                val url = if (local) {
                    val port = input.toIntOrNull()
                    if (port == null || port !in 1..65535) {
                        null
                    } else {
                        "http://127.0.0.1:$port/"
                    }
                } else {
                    normalizeWebsiteUrl(input)
                }
                if (url == null) {
                    loadError = if (local) "Enter a port between 1 and 65535."
                    else "Enter a valid http or https website URL."
                } else {
                    if (!local) preferences.edit().putString(preferenceKey, url).apply()
                    loadedUrl = url
                    loadError = null
                    webView.loadUrl(url)
                }
            },
        ) { Text(if (local) "Open preview" else "Save and preview") }
        if (loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        loadError?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
        }
        if (loadedUrl == null) {
            Text(
                if (local) "Start your project server, then enter its port."
                else "Save the deployed website URL to preview it here.",
            )
        } else {
            AndroidView(
                factory = { webView },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun Uri.isLoopbackHttp(): Boolean =
    scheme == "http" && host in setOf("localhost", "127.0.0.1", "::1", "[::1]")

private fun Uri.isWebUrl(): Boolean = scheme == "http" || scheme == "https"

private fun normalizeWebsiteUrl(value: String): String? = try {
    val withScheme = if (value.startsWith("http://", true) ||
        value.startsWith("https://", true)
    ) value else "https://$value"
    val parsed = URI(withScheme)
    val scheme = parsed.scheme?.lowercase()
    if ((scheme != "http" && scheme != "https") || parsed.host.isNullOrBlank()) {
        null
    } else {
        parsed.toASCIIString()
    }
} catch (_: IllegalArgumentException) {
    null
} catch (_: URISyntaxException) {
    null
}
