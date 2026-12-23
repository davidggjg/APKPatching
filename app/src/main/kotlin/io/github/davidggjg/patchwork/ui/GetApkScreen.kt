@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.davidggjg.patchwork.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.ApkSite
import io.github.davidggjg.patchwork.net.ApkDownloads
import io.github.davidggjg.patchwork.net.DownloadState
import kotlinx.coroutines.launch

/**
 * A small browser for finding the wanted version. Whatever is downloaded in it comes straight to the
 * app, which then goes back by itself to where the user left off.
 */
@Composable
fun GetApkScreen(packageName: String, version: String?) {
    val ui = LocalUi.current
    val container = ui.container
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.settings.flow.collectAsStateWithLifecycle()
    val apps by container.directory.apps.collectAsStateWithLifecycle()
    val download by container.downloads.flow.collectAsStateWithLifecycle()
    val name = remember(apps != null) { apps?.firstOrNull { it.packageName == packageName }?.name ?: packageName }

    var site by rememberSaveable { mutableStateOf(settings.apkSite) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var loading by remember { mutableIntStateOf(0) }

    // Leaving gives up what is still coming
    DisposableEffect(Unit) { onDispose { container.downloads.reset() } }
    BackHandler(canGoBack) { web?.goBack() }

    LaunchedEffect(download) {
        val finished = download as? DownloadState.Finished ?: return@LaunchedEffect
        container.choose(finished.apk)
        ui.say(context.getString(R.string.file_ready, name, finished.apk.version))
        ui.back()
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val apk = container.apks.takeDocument(uri)
                container.choose(apk)
                if (apk.packageName == packageName) ui.back() else ui.openApp(apk.packageName)
            } catch (e: Exception) {
                ui.say(e.message ?: e.toString())
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                Bar(name, ui::back, version?.let { stringResource(R.string.looking_for, it) }) {
                    IconButton({ web?.reload() }) { Icon(Icons.Rounded.Refresh, stringResource(R.string.reload)) }
                    IconButton({ context.openWeb(web?.url ?: ApkDownloads.pageFor(site, packageName, name, version)) }) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.open_browser))
                    }
                    IconButton({ pickFile.launch(arrayOf("*/*")) }) { Icon(Icons.Rounded.FolderOpen, stringResource(R.string.choose_file)) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                    ApkSite.entries.forEach { choice ->
                        FilterChip(choice == site, {
                            site = choice
                            container.settings.update { it.copy(apkSite = choice) }
                            web?.loadUrl(ApkDownloads.pageFor(choice, packageName, name, version))
                        }, { Text(choice.label) })
                    }
                }
                if (loading in 1..99) LinearProgressIndicator({ loading / 100f }, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondary)
            }
        },
        bottomBar = { DownloadBar(download, version) { container.downloads.reset() } }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = {
                    browser(it, onProgress = { loading = it }, onNavigated = { view -> canGoBack = view.canGoBack() }) { url, agent, disposition, type, referer ->
                        container.downloads.start(url, agent, disposition, type, referer, packageName) { found ->
                            // The plan knows better than one version: any fully supported one is as good
                            version == null || found == version || container.plan(packageName).supports(found)
                        }
                    }.also { view ->
                        web = view
                        view.loadUrl(ApkDownloads.pageFor(site, packageName, name, version))
                    }
                },
                onRelease = { it.destroy() }
            )
        }
    }

    (download as? DownloadState.Unexpected)?.let { state ->
        val apk = state.apk
        val sameApp = apk.packageName == packageName
        AlertDialog(
            onDismissRequest = container.downloads::reset,
            title = { Text(stringResource(if (sameApp) R.string.other_version_title else R.string.other_app_title)) },
            text = {
                Text(
                    if (sameApp) stringResource(R.string.other_version_text, apk.version, version.orEmpty())
                    else stringResource(R.string.other_app_text, apk.label, name)
                )
            },
            confirmButton = { TextButton(container.downloads::reset) { Text(stringResource(R.string.keep_looking)) } },
            dismissButton = {
                if (sameApp) TextButton({
                    container.choose(apk)
                    ui.back()
                }) { Text(stringResource(R.string.use_it)) }
            }
        )
    }
}

@Composable
private fun DownloadBar(state: DownloadState, version: String?, onCancel: () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
        when (state) {
            is DownloadState.Running -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(state.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Text(
                            context.size(state.done) + if (state.total > 0) " / " + context.size(state.total) else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onCancel) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) }
                }
                StitchProgress(if (state.total > 0) state.done.toFloat() / state.total else null)
            }
            is DownloadState.Failed -> Text(
                stringResource(R.string.download_failed, state.message),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error
            )
            else -> Text(
                if (version != null) stringResource(R.string.browser_hint, version) else stringResource(R.string.browser_hint_any),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled") // The download sites do not work without it
private fun browser(
    context: android.content.Context, onProgress: (Int) -> Unit, onNavigated: (WebView) -> Unit,
    onDownload: (url: String, userAgent: String, disposition: String?, mimeType: String?, referer: String?) -> Unit
) = WebView(context).apply {
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        useWideViewPort = true
        loadWithOverviewMode = true
        builtInZoomControls = true
        displayZoomControls = false
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        // Some sites turn embedded browsers away
        userAgentString = userAgentString.replace("; wv", "").replace(Regex(" Version/[\\d.]+"), "")
    }
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
    webChromeClient = object : android.webkit.WebChromeClient() {
        override fun onProgressChanged(view: WebView, progress: Int) = onProgress(progress)
    }
    webViewClient = object : WebViewClient() {
        // Ads like to open other apps. Only pages are followed
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            request.url.scheme != "https" && request.url.scheme != "http"

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = onNavigated(view)
        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = onNavigated(view)
    }
    setDownloadListener { url, agent, disposition, type, _ ->
        if (url.startsWith("https://") || url.startsWith("http://")) onDownload(url, agent, disposition, type, this.url)
    }
}
