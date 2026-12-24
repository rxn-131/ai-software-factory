package com.example.engine

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

data class RuntimeVerificationReport(
    val passed: Boolean,
    val runtimeErrors: List<String>,
    val consoleLogs: List<String>,
    val domSummary: String,
    val interactiveElementsCount: Int,
    val mobileOverflowDetected: Boolean
)

/**
 * Runs the built HTML/JS bundle inside an isolated headless WebView (Chromium V8)
 * with file/content access disabled to capture real runtime JS errors, DOM health,
 * and responsive viewport overflow checks.
 */
class IsolatedPreviewVerifier(private val context: Context) {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun verify(compiledHtml: String): RuntimeVerificationReport = withContext(Dispatchers.Main) {
        val errors = mutableListOf<String>()
        val consoleLogs = mutableListOf<String>()
        val pageLoaded = CompletableDeferred<Unit>()

        val webView = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // Set mobile width 390px density-independent simulation
            layout(0, 0, 390, 844)
        }

        val bridge = object {
            @JavascriptInterface
            fun onLog(level: String, msg: String) {
                if (level == "ERROR") errors += msg
                else consoleLogs += "[$level] $msg"
            }
        }
        webView.addJavascriptInterface(bridge, "__FORGE_TELEMETRY__")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                consoleMessage ?: return false
                val text = "${consoleMessage.message()} (line ${consoleMessage.lineNumber()})"
                if (consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    errors += text
                } else {
                    consoleLogs += "[${consoleMessage.messageLevel().name}] $text"
                }
                return true
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (!pageLoaded.isCompleted) {
                    pageLoaded.complete(Unit)
                }
            }
        }

        webView.loadDataWithBaseURL("https://forgelocal.sandbox/", compiledHtml, "text/html", "UTF-8", null)
        withTimeoutOrNull(4500L) { pageLoaded.await() }

        // Allow synchronous & microtask scripts a moment to settle, then probe DOM & interactive controls
        val probeResultDeferred = CompletableDeferred<String>()
        webView.postDelayed({
            val probeJs = """
                (function() {
                  try {
                    const bodyText = (document.body && document.body.innerText) ? document.body.innerText.trim() : '';
                    const interactive = document.querySelectorAll('button, input, select, textarea, a, [role="button"]').length;
                    const overflow = document.documentElement.scrollWidth > (window.innerWidth + 4);
                    const children = document.body ? document.body.children.length : 0;
                    return JSON.stringify({
                      textLen: bodyText.length,
                      interactive: interactive,
                      overflow: overflow,
                      children: children
                    });
                  } catch (e) {
                    return JSON.stringify({ error: String(e) });
                  }
                })();
            """.trimIndent()
            webView.evaluateJavascript(probeJs) { result ->
                if (!probeResultDeferred.isCompleted) probeResultDeferred.complete(result ?: "{}")
            }
        }, 350L)

        val rawProbe = withTimeoutOrNull(2500L) { probeResultDeferred.await() } ?: "{}"
        webView.destroy()

        val cleanedJson = rawProbe.trim().removeSurrounding("\"").replace("\\\"", "\"")
        val json = runCatching { JSONObject(cleanedJson) }.getOrNull()
        val probeError = json?.optString("error").orEmpty()
        if (probeError.isNotBlank()) errors += probeError

        val textLen = json?.optInt("textLen") ?: 0
        val children = json?.optInt("children") ?: 0
        val interactiveCount = json?.optInt("interactive") ?: 0
        val mobileOverflow = json?.optBoolean("overflow") ?: false

        if (children == 0 && textLen == 0) {
            errors += "Rendered DOM body is empty (blank page detected)."
        }

        val summary = "DOM nodes: $children, text chars: $textLen, interactive controls: $interactiveCount" +
            if (mobileOverflow) " (horizontal overflow at 390px)" else " (responsive fit OK)"

        RuntimeVerificationReport(
            passed = errors.isEmpty() && (children > 0 || textLen > 0),
            runtimeErrors = errors.distinct(),
            consoleLogs = consoleLogs.distinct(),
            domSummary = summary,
            interactiveElementsCount = interactiveCount,
            mobileOverflowDetected = mobileOverflow
        )
    }
}
