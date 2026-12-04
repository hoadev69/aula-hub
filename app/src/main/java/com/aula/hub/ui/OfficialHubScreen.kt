package com.aula.hub.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.util.Log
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.aula.hub.bridge.WebHidBridge
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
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

private const val OFFICIAL_HUB_URL = "https://hub.aulacn.com/"
private const val TAG = "OfficialHubScreen"

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OfficialHubScreen(
    transport: RootHidTransport,
    onBack: () -> Unit
) {
    var pickerCandidates by remember { mutableStateOf<List<HidrawDeviceInfo>?>(null) }
    var pickerCallback by remember { mutableStateOf<((List<HidrawDeviceInfo>) -> Unit)?>(null) }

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
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                settings.setSupportZoom(true)
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false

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
                                        if (level == ConsoleMessage.MessageLevel.ERROR) {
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
                                        Log.e(TAG, "onReceivedHttpError (${request?.url}, main=${request?.isForMainFrame}): HTTP $status")
                                        if (request?.isForMainFrame == true) {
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
                                    pickerCallback?.invoke(listOf(dev))
                                    pickerCandidates = null
                                    pickerCallback = null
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
}
