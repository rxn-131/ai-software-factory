package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.example.ui.theme.Coral400
import com.example.ui.theme.Cyan400
import java.io.File

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LivePreviewPane(
    compiledHtml: String?,
    runtimeErrors: List<String>,
    onClearRuntimeErrors: () -> Unit,
    onRuntimeError: (String) -> Unit,
    onRebuildRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var mobileViewport by remember { mutableStateOf(true) }
    var reloadKey by remember { mutableIntStateOf(0) }

    Column(modifier = modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = mobileViewport,
                        onClick = { mobileViewport = true },
                        leadingIcon = { Icon(Icons.Outlined.PhoneAndroid, contentDescription = null) },
                        label = { Text("Mobile") },
                        modifier = Modifier.testTag("preview_mobile_chip")
                    )
                    FilterChip(
                        selected = !mobileViewport,
                        onClick = { mobileViewport = false },
                        leadingIcon = { Icon(Icons.Outlined.DesktopWindows, contentDescription = null) },
                        label = { Text("Desktop") },
                        modifier = Modifier.testTag("preview_desktop_chip")
                    )
                }

                Row {
                    IconButton(
                        onClick = {
                            onClearRuntimeErrors()
                            reloadKey++
                            onRebuildRequest()
                        },
                        modifier = Modifier.testTag("preview_refresh_button")
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh preview", tint = Cyan400)
                    }
                    IconButton(
                        enabled = compiledHtml != null,
                        onClick = {
                            compiledHtml?.let { html ->
                                val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
                                val previewFile = File(shareDir, "preview.html").apply { writeText(html) }
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", previewFile)
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, "text/html")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(Intent.createChooser(intent, "Open Preview")) }
                            }
                        },
                        modifier = Modifier.testTag("preview_open_external_button")
                    ) {
                        Icon(Icons.Outlined.OpenInBrowser, contentDescription = "Open preview externally")
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        if (runtimeErrors.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                border = BorderStroke(1.dp, Coral400),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = Coral400)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = runtimeErrors.last(),
                        style = MaterialTheme.typography.bodySmall,
                        color = Coral400,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (compiledHtml == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Build a web project (HTML/CSS/JS or React/Vite) to launch the isolated live preview.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp)
                )
            }
            return@Column
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .padding(if (mobileViewport) 12.dp else 0.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Surface(
                shape = if (mobileViewport) MaterialTheme.shapes.large else MaterialTheme.shapes.extraSmall,
                border = if (mobileViewport) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                modifier = Modifier
                    .then(if (mobileViewport) Modifier.widthIn(max = 412.dp) else Modifier.fillMaxWidth())
                    .fillMaxHeight()
            ) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

                            addJavascriptInterface(
                                object {
                                    @JavascriptInterface
                                    fun onLog(level: String, msg: String) {
                                        if (level == "ERROR") {
                                            post { onRuntimeError(msg) }
                                        }
                                    }
                                },
                                "__FORGE_TELEMETRY__"
                            )
                            webChromeClient = object : WebChromeClient() {
                                override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                                    if (cm?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                        onRuntimeError("${cm.message()} (line ${cm.lineNumber()})")
                                    }
                                    return true
                                }
                            }
                            webViewClient = WebViewClient()
                        }
                    },
                    update = { webView ->
                        val signature = "${compiledHtml.hashCode()}_$reloadKey"
                        if (webView.tag != signature) {
                            webView.tag = signature
                            webView.loadDataWithBaseURL(
                                "https://forgelocal.sandbox/",
                                compiledHtml,
                                "text/html",
                                "UTF-8",
                                null
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("live_preview_webview")
                )
            }
        }
    }
}
