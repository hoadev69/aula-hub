package com.aula.hub.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.font.FontFamily
import com.aula.hub.bridge.WebHidBridge
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import com.aula.hub.s75pro.S75ProUsbConnectionStatus
import com.aula.hub.s75pro.S75ProUsbConnectionUiState
import org.json.JSONObject
import kotlin.math.roundToInt

internal object WebViewZoomCalculator {
    const val DEFAULT_ZOOM_PERCENT = 70
    const val MIN_ZOOM_PERCENT = 50
    const val MAX_ZOOM_PERCENT = 200
    const val STEP_PERCENT = 10

    fun zoomIn(currentPercent: Int): Int =
        (currentPercent + STEP_PERCENT).coerceIn(MIN_ZOOM_PERCENT, MAX_ZOOM_PERCENT)

    fun zoomOut(currentPercent: Int): Int =
        (currentPercent - STEP_PERCENT).coerceIn(MIN_ZOOM_PERCENT, MAX_ZOOM_PERCENT)

    fun computeZoomFactor(currentPercent: Int, targetPercent: Int): Float {
        val safeCurrent = currentPercent.coerceIn(MIN_ZOOM_PERCENT, MAX_ZOOM_PERCENT)
        val safeTarget = targetPercent.coerceIn(MIN_ZOOM_PERCENT, MAX_ZOOM_PERCENT)
        return safeTarget.toFloat() / safeCurrent.toFloat()
    }

    fun computeScaleZoomFactor(
        currentScale: Float?,
        baselineScale: Float?,
        currentPercent: Int,
        targetPercent: Int
    ): Float {
        val safeTarget = targetPercent.coerceIn(MIN_ZOOM_PERCENT, MAX_ZOOM_PERCENT)
        if (currentScale != null && baselineScale != null && currentScale > 0f && baselineScale > 0f) {
            val targetScale = baselineScale * (safeTarget / 100f)
            return (targetScale / currentScale).coerceIn(0.25f, 4.0f)
        }
        return computeZoomFactor(currentPercent, safeTarget)
    }

    fun percentFromScale(currentScale: Float, baselineScale: Float): Int {
        if (baselineScale <= 0f) return DEFAULT_ZOOM_PERCENT
        return ((currentScale / baselineScale) * 100f).roundToInt()
            .coerceIn(MIN_ZOOM_PERCENT, MAX_ZOOM_PERCENT)
    }
}

internal fun shouldSuppressConsoleErrorBanner(message: String): Boolean =
    message.contains("ViewTransition failed", ignoreCase = true)

private const val OFFICIAL_HUB_URL = "https://hub.aulacn.com/"
private const val OFFICIAL_HUB_ORIGIN = "https://hub.aulacn.com"
private const val TAG = "OfficialHubScreen"

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OfficialHubScreen(
    transport: RootHidTransport,
    s75UsbState: S75ProUsbConnectionUiState = S75ProUsbConnectionUiState(),
    onRouteS75UsbToNative: (HidrawDeviceInfo) -> Unit = {},
    onDisconnectS75Usb: () -> Unit = {},
    onBack: () -> Unit
) {
    var pickerCandidates by remember { mutableStateOf<List<HidrawDeviceInfo>?>(null) }
    var pickerCallback by remember { mutableStateOf<((List<HidrawDeviceInfo>) -> Unit)?>(null) }
    var showNativeS75Panel by remember { mutableStateOf(false) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webViewGeneration by remember { mutableIntStateOf(0) }
    var zoomPercent by remember { mutableIntStateOf(WebViewZoomCalculator.DEFAULT_ZOOM_PERCENT) }
    var baselineScale by remember { mutableStateOf<Float?>(null) }
    var currentScale by remember { mutableStateOf<Float?>(null) }
    var isProgrammaticZoom by remember { mutableStateOf(false) }
    var appliedZoomForLoad by remember { mutableStateOf(false) }

    var pageProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var pageErrorTitle by remember { mutableStateOf<String?>(null) }
    var pageError by remember { mutableStateOf<String?>(null) }
    var rendererDead by remember { mutableStateOf(false) }
    var lastConsoleError by remember { mutableStateOf<String?>(null) }

    var desktopModeEnabled by remember { mutableStateOf(true) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showClearCacheConfirm by remember { mutableStateOf(false) }
    var lastHttpErrorSummary by remember { mutableStateOf<String?>(null) }
    var defaultUserAgent by remember { mutableStateOf("") }
    var diagnosticsInfo by remember { mutableStateOf(WebViewDiagnosticsInfo()) }

    val bridge = remember(transport) {
        WebHidBridge(
            transport = transport,
            onRequestDevicePicker = { candidates, onSelected ->
                pickerCandidates = candidates
                pickerCallback = onSelected
            }
        )
    }

    DisposableEffect(bridge) {
        onDispose {
            bridge.detach()
        }
    }

    fun applyZoomPercent(targetPercent: Int) {
        val wv = webViewRef ?: return
        val clamped = targetPercent.coerceIn(
            WebViewZoomCalculator.MIN_ZOOM_PERCENT,
            WebViewZoomCalculator.MAX_ZOOM_PERCENT
        )
        if (clamped == zoomPercent) return
        val factor = WebViewZoomCalculator.computeScaleZoomFactor(
            currentScale = currentScale,
            baselineScale = baselineScale,
            currentPercent = zoomPercent,
            targetPercent = clamped
        )
        isProgrammaticZoom = true
        try {
            wv.zoomBy(factor)
            zoomPercent = clamped
        } finally {
            wv.post { isProgrammaticZoom = false }
        }
    }

    fun refreshDiagnostics(wv: WebView) {
        if (desktopModeEnabled) {
            wv.evaluateJavascript(WebViewDesktopConfig.buildDesktopViewportScript(), null)
        }
        wv.evaluateJavascript(WebViewDesktopConfig.buildDiagnosticsScript()) { rawJson ->
            val obj = runCatching { JSONObject(rawJson ?: "") }.getOrNull() ?: return@evaluateJavascript
            if (obj.has("error")) return@evaluateJavascript
            diagnosticsInfo = WebViewDiagnosticsInfo(
                innerWidth = obj.optInt("innerWidth"),
                innerHeight = obj.optInt("innerHeight"),
                outerWidth = obj.optInt("outerWidth"),
                outerHeight = obj.optInt("outerHeight"),
                screenWidth = obj.optInt("screenWidth"),
                screenHeight = obj.optInt("screenHeight"),
                availWidth = obj.optInt("availWidth"),
                availHeight = obj.optInt("availHeight"),
                clientWidth = obj.optInt("clientWidth"),
                clientHeight = obj.optInt("clientHeight"),
                devicePixelRatio = obj.optDouble("devicePixelRatio", 1.0),
                visualViewportWidth = obj.optDouble("visualViewportWidth", 0.0),
                visualViewportHeight = obj.optDouble("visualViewportHeight", 0.0),
                userAgent = obj.optString("userAgent", ""),
                metaViewport = obj.optString("metaViewport", ""),
                detectedWarningInfo = obj.optString("detectedWarningInfo").takeIf { it.isNotBlank() && it != "null" },
                useWideViewPort = wv.settings.useWideViewPort,
                loadWithOverviewMode = wv.settings.loadWithOverviewMode,
                textZoom = wv.settings.textZoom,
                desktopModeEnabled = desktopModeEnabled
            )
        }
    }

    fun applyTargetZoomAfterLoad(wv: WebView) {
        if (appliedZoomForLoad) return
        appliedZoomForLoad = true
        if (zoomPercent == 100) return
        val factor = WebViewZoomCalculator.computeScaleZoomFactor(
            currentScale = currentScale,
            baselineScale = baselineScale,
            currentPercent = 100,
            targetPercent = zoomPercent
        )
        isProgrammaticZoom = true
        try {
            wv.zoomBy(factor)
        } finally {
            wv.post { isProgrammaticZoom = false }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "AULA Hub",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { applyZoomPercent(WebViewZoomCalculator.zoomOut(zoomPercent)) },
                        enabled = zoomPercent > WebViewZoomCalculator.MIN_ZOOM_PERCENT
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "Zoom out")
                    }
                    Text(
                        text = "$zoomPercent%",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                    IconButton(
                        onClick = { applyZoomPercent(WebViewZoomCalculator.zoomIn(zoomPercent)) },
                        enabled = zoomPercent < WebViewZoomCalculator.MAX_ZOOM_PERCENT
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Zoom in")
                    }
                    IconButton(
                        onClick = { applyZoomPercent(WebViewZoomCalculator.DEFAULT_ZOOM_PERCENT) },
                        enabled = zoomPercent != WebViewZoomCalculator.DEFAULT_ZOOM_PERCENT
                    ) {
                        Icon(
                            Icons.Default.RestartAlt,
                            contentDescription = "Reset zoom to ${WebViewZoomCalculator.DEFAULT_ZOOM_PERCENT}%"
                        )
                    }
                    IconButton(onClick = { showDiagnostics = !showDiagnostics }) {
                        Icon(Icons.Default.Info, contentDescription = "Toggle WebView diagnostics")
                    }
                    IconButton(
                        onClick = {
                            pageErrorTitle = null
                            pageError = null
                            lastConsoleError = null
                            baselineScale = null
                            currentScale = null
                            appliedZoomForLoad = false
                            if (rendererDead) {
                                rendererDead = false
                                webViewGeneration++
                            } else {
                                webViewRef?.reload()
                            }
                        }
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reload")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isLoading && pageProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { pageProgress / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            AnimatedVisibility(visible = showDiagnostics) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Desktop Compatibility Mode",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Switch(
                                checked = desktopModeEnabled,
                                onCheckedChange = { enabled ->
                                    desktopModeEnabled = enabled
                                    baselineScale = null
                                    currentScale = null
                                    appliedZoomForLoad = false
                                    webViewRef?.let { wv ->
                                        wv.settings.userAgentString = WebViewDesktopConfig.effectiveUserAgent(
                                            enabled,
                                            defaultUserAgent
                                        )
                                        wv.reload()
                                    }
                                }
                            )
                        }
                        Text(
                            text = "Viewport: ${diagnosticsInfo.innerWidth}x${diagnosticsInfo.innerHeight} " +
                                "(client ${diagnosticsInfo.clientWidth}x${diagnosticsInfo.clientHeight}, " +
                                "vv ${diagnosticsInfo.visualViewportWidth.toInt()}x${diagnosticsInfo.visualViewportHeight.toInt()})",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Screen: ${diagnosticsInfo.screenWidth}x${diagnosticsInfo.screenHeight} " +
                                "(avail ${diagnosticsInfo.availWidth}x${diagnosticsInfo.availHeight}) • DPR: ${diagnosticsInfo.devicePixelRatio}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "UA: ${if (desktopModeEnabled) "Desktop (Linux x86_64)" else "Android WebView"} • " +
                                "Zoom: $zoomPercent% (textZoom=${diagnosticsInfo.textZoom})",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Meta viewport: ${diagnosticsInfo.metaViewport.ifBlank { "None" }}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Min-width warning: ${diagnosticsInfo.detectedWarningInfo ?: "None detected"}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                        lastHttpErrorSummary?.let { httpErr ->
                            Text(
                                text = "Last HTTP error: $httpErr",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { showClearCacheConfirm = true }
                        ) {
                            Text("Clear Cache & Reload")
                        }
                    }
                }
            }

            if (pageError != null || lastConsoleError != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        pageError?.let { err ->
                            Text(
                                text = "${pageErrorTitle ?: "Load Error"}: $err",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        lastConsoleError?.let { jsErr ->
                            Text(
                                text = "JS Console Error: $jsErr",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(
                            onClick = {
                                pageErrorTitle = null
                                pageError = null
                                lastConsoleError = null
                                baselineScale = null
                                currentScale = null
                                appliedZoomForLoad = false
                                if (rendererDead) {
                                    rendererDead = false
                                    webViewGeneration++
                                } else {
                                    webViewRef?.loadUrl(OFFICIAL_HUB_URL)
                                }
                            }
                        ) {
                            Text("Retry")
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                key(webViewGeneration) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context ->
                            WebView(context).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.databaseEnabled = true
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                settings.textZoom = 100
                                if (defaultUserAgent.isEmpty()) {
                                    defaultUserAgent = settings.userAgentString
                                }
                                settings.userAgentString = WebViewDesktopConfig.effectiveUserAgent(
                                    desktopModeEnabled,
                                    defaultUserAgent
                                )
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                settings.setSupportZoom(true)
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false

                                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) && desktopModeEnabled) {
                                    WebViewCompat.addDocumentStartJavaScript(
                                        this,
                                        WebViewDesktopConfig.buildDesktopViewportScript(),
                                        setOf(OFFICIAL_HUB_ORIGIN)
                                    )
                                }

                                addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                                    val wChanged = (right - left) != (oldRight - oldLeft)
                                    val hChanged = (bottom - top) != (oldBottom - oldTop)
                                    if ((wChanged || hChanged) && v is WebView && !isLoading) {
                                        v.post { refreshDiagnostics(v) }
                                    }
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        pageProgress = newProgress
                                        if (newProgress >= 100) {
                                            isLoading = false
                                        }
                                    }

                                    override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                                        val level = consoleMessage.messageLevel()
                                        val msg = "${consoleMessage.message()} (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})".take(300)
                                        Log.d(TAG, "WebView console [$level]: $msg")
                                        if (level == ConsoleMessage.MessageLevel.ERROR && !shouldSuppressConsoleErrorBanner(consoleMessage.message())) {
                                            lastConsoleError = msg
                                        }
                                        return false
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean = false

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        Log.d(TAG, "onPageStarted: $url")
                                        isLoading = true
                                        pageErrorTitle = null
                                        pageError = null
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        Log.d(TAG, "onPageFinished: $url")
                                        isLoading = false
                                        if (view != null) {
                                            refreshDiagnostics(view)
                                            applyTargetZoomAfterLoad(view)
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        val desc = "${error?.errorCode}: ${error?.description}"
                                        Log.e(TAG, "onReceivedError (${request?.url}, main=${request?.isForMainFrame}): $desc")
                                        if (request?.isForMainFrame == true) {
                                            isLoading = false
                                            pageErrorTitle = "Main-Frame Network Error"
                                            pageError = desc
                                        }
                                    }

                                    override fun onReceivedHttpError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        errorResponse: WebResourceResponse?
                                    ) {
                                        val status = errorResponse?.statusCode
                                        val isMain = request?.isForMainFrame == true
                                        val safeUrl = request?.url?.let { u ->
                                            "${u.scheme ?: ""}://${u.host ?: ""}${u.path ?: ""}"
                                        } ?: "unknown"
                                        val timestampMs = System.currentTimeMillis()
                                        Log.e(
                                            TAG,
                                            "onReceivedHttpError (url=$safeUrl, main=$isMain, status=$status, atMs=$timestampMs)"
                                        )
                                        lastHttpErrorSummary =
                                            "HTTP ${status ?: "?"} (${if (isMain) "main" else "subresource"}) $safeUrl @ $timestampMs"
                                        if (isMain) {
                                            isLoading = false
                                            pageErrorTitle = "Main-Frame HTTP Error"
                                            pageError = "HTTP $status ${errorResponse?.reasonPhrase ?: ""}".trim()
                                        }
                                    }

                                    override fun onReceivedSslError(
                                        view: WebView?,
                                        handler: SslErrorHandler?,
                                        error: SslError?
                                    ) {
                                        Log.e(TAG, "onReceivedSslError: ${error?.primaryError}")
                                        handler?.cancel()
                                        isLoading = false
                                        pageErrorTitle = "SSL Certificate Error"
                                        pageError = "TLS validation failed (${error?.primaryError})"
                                    }

                                    override fun onScaleChanged(view: WebView?, oldScale: Float, newScale: Float) {
                                        if (baselineScale == null && oldScale > 0f) {
                                            baselineScale = oldScale
                                        }
                                        currentScale = newScale
                                        val base = baselineScale
                                        if (!isLoading && !isProgrammaticZoom && base != null && base > 0f && kotlin.math.abs(newScale - oldScale) > 0.001f) {
                                            zoomPercent = WebViewZoomCalculator.percentFromScale(newScale, base)
                                        }
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?
                                    ): Boolean {
                                        Log.e(TAG, "onRenderProcessGone: didCrash=${detail?.didCrash()}")
                                        isLoading = false
                                        rendererDead = true
                                        baselineScale = null
                                        currentScale = null
                                        appliedZoomForLoad = false
                                        pageErrorTitle = "Renderer Crash"
                                        pageError = "WebView render process terminated (didCrash=${detail?.didCrash()}). Tap Retry to recreate."
                                        if (webViewRef === view) {
                                            webViewRef = null
                                        }
                                        view?.destroy()
                                        return true
                                    }
                                }

                                bridge.attach(this)
                                webViewRef = this
                                loadUrl(OFFICIAL_HUB_URL)
                            }
                        },
                        onRelease = { webView ->
                            if (webViewRef === webView) {
                                webViewRef = null
                            }
                            webView.stopLoading()
                            webView.destroy()
                        }
                    )
                }

                if (isLoading && pageProgress == 0) {
                    Text(
                        text = "Loading AULA Hub...",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp)
                    )
                }
            }
        }
    }

    val candidates = pickerCandidates
    if (candidates != null) {
        AlertDialog(
            onDismissRequest = {
                pickerCallback?.invoke(emptyList())
                pickerCandidates = null
                pickerCallback = null
            },
            title = { Text("Select HIDRAW Device") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (candidates.isEmpty()) {
                        Text("No matching HIDRAW devices found.")
                    } else {
                        candidates.forEach { dev ->
                            OutlinedButton(
                                onClick = {
                                    when (val decision = OfficialHubPickerRouter.decide(dev)) {
                                        is OfficialHubPickerDecision.RouteToNativeS75Usb -> {
                                            pickerCallback?.invoke(emptyList())
                                            pickerCandidates = null
                                            pickerCallback = null
                                            showNativeS75Panel = true
                                            onRouteS75UsbToNative(decision.device)
                                        }
                                        is OfficialHubPickerDecision.PassThroughToWebHid -> {
                                            pickerCallback?.invoke(listOf(decision.device))
                                            pickerCandidates = null
                                            pickerCallback = null
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = "${dev.matchedProfileLabel ?: dev.displayTitle} (${dev.nodePath}, IF #${dev.interfaceNumber ?: "?"})"
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerCallback?.invoke(emptyList())
                        pickerCandidates = null
                        pickerCallback = null
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showNativeS75Panel) {
        AlertDialog(
            onDismissRequest = {
                showNativeS75Panel = false
                onDisconnectS75Usb()
            },
            title = { Text("Native S75 Pro USB Connection") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "hub.aulacn.com does not recognize AULA S75 Pro in its web catalog. Using native Root HIDRAW connection.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "State: ${s75UsbState.status}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (s75UsbState.status == S75ProUsbConnectionStatus.OPENING ||
                        s75UsbState.status == S75ProUsbConnectionStatus.READING_FEATURE
                    ) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    s75UsbState.selectedDevice?.let { dev ->
                        Text(
                            text = "AULA S75 Pro • ${dev.vidHex}:${dev.pidHex} • ${dev.nodePath} • IF #${dev.interfaceNumber ?: "?"}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "DeviceId: ${dev.deviceId}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (s75UsbState.ambiguousCandidates.isNotEmpty()) {
                        Text(
                            text = "Ambiguous interfaces: " +
                                s75UsbState.ambiguousCandidates.joinToString { "${it.nodePath} (IF #${it.interfaceNumber ?: "?"})" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    s75UsbState.decodedStatusSummary?.let { summary ->
                        Text(
                            text = "Feature(0): $summary (${s75UsbState.actualResponseLength ?: 0}B)",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    s75UsbState.errorMessage?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                val selected = s75UsbState.selectedDevice
                if (s75UsbState.status == S75ProUsbConnectionStatus.CONNECTED) {
                    OutlinedButton(onClick = onDisconnectS75Usb) {
                        Text("Disconnect")
                    }
                } else if (selected != null &&
                    (s75UsbState.status == S75ProUsbConnectionStatus.DISCOVERED ||
                        s75UsbState.status == S75ProUsbConnectionStatus.ERROR)
                ) {
                    Button(onClick = { onRouteS75UsbToNative(selected) }) {
                        Text("Retry")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showNativeS75Panel = false
                        onDisconnectS75Usb()
                    }
                ) {
                    Text("Back to Official Hub")
                }
            }
        )
    }

    if (showClearCacheConfirm) {
        AlertDialog(
            onDismissRequest = { showClearCacheConfirm = false },
            title = { Text("Clear Cache & Reload") },
            text = {
                Text(
                    "Thao tác này chỉ xóa bộ nhớ đệm HTTP (HTTP cache) của WebView và tải lại " +
                        "$OFFICIAL_HUB_URL. Cookies, LocalStorage, IndexedDB, dữ liệu đăng nhập " +
                        "và kết nối Root HIDRAW được giữ nguyên."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearCacheConfirm = false
                        pageErrorTitle = null
                        pageError = null
                        lastConsoleError = null
                        lastHttpErrorSummary = null
                        baselineScale = null
                        currentScale = null
                        appliedZoomForLoad = false
                        Log.i(TAG, "Clearing WebView HTTP cache only and reloading $OFFICIAL_HUB_URL")
                        if (rendererDead) {
                            rendererDead = false
                            webViewGeneration++
                        } else {
                            webViewRef?.let { wv ->
                                // Clears only WebView HTTP/resource cache; preserves cookies and WebStorage.
                                wv.clearCache(true)
                                wv.loadUrl(OFFICIAL_HUB_URL)
                            }
                        }
                    }
                ) {
                    Text("Clear & Reload")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
