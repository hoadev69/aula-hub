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
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.aula.hub.bridge.WebHidBridge
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import com.aula.hub.s75pro.S75ProDeviceSelector
import com.aula.hub.s75pro.S75ProUsbConnectionStatus
import com.aula.hub.s75pro.S75ProUsbConnectionUiState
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

private fun buildWelcomeSkipScript(): String = """
    (function() {
        if (window.__aulaWelcomeSkipInstalled) return;
        window.__aulaWelcomeSkipInstalled = true;
        var handled = false;
        function tryDismissWelcome() {
            if (handled) return;
            var buttons = document.querySelectorAll('button, [role="button"], .skip-btn, .welcome-skip');
            for (var i = 0; i < buttons.length; i++) {
                var btn = buttons[i];
                var text = (btn.innerText || btn.textContent || '').trim().toLowerCase();
                if (!text) continue;
                if (text === 'skip' || text === 'skip welcome' || text === 'bỏ qua' ||
                    text === '跳过' || text === '跳过欢迎页' || text === '立即体验' ||
                    text === 'enter' || text === 'vào ngay') {
                    handled = true;
                    btn.click();
                    return;
                }
            }
            var splash = document.querySelector('[class*="splash"][class*="welcome"], [class*="welcome-modal"], [class*="welcome-mask"]');
            if (splash && splash.style) {
                splash.style.display = 'none';
            }
        }
        tryDismissWelcome();
        var observer = new MutationObserver(function() { tryDismissWelcome(); });
        var target = document.documentElement || document.body;
        if (target) {
            observer.observe(target, { childList: true, subtree: true });
            setTimeout(function() { observer.disconnect(); }, 15000);
        }
    })();
""".trimIndent()

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OfficialHubScreen(
    transport: RootHidTransport,
    s75UsbState: S75ProUsbConnectionUiState = S75ProUsbConnectionUiState(),
    onRouteS75UsbToNative: (HidrawDeviceInfo) -> Unit = {},
    onDisconnectS75Usb: () -> Unit = {},
    onOpenHidrawInspector: () -> Unit = {},
    onBack: () -> Unit = {}
) {
    var pickerCandidates by remember { mutableStateOf<List<HidrawDeviceInfo>?>(null) }
    var pickerCallback by remember { mutableStateOf<((List<HidrawDeviceInfo>) -> Unit)?>(null) }
    var showNativeS75Panel by remember { mutableStateOf(false) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webViewGeneration by remember { mutableIntStateOf(0) }
    var baselineScale by remember { mutableStateOf<Float?>(null) }
    var currentScale by remember { mutableStateOf<Float?>(null) }
    var isProgrammaticZoom by remember { mutableStateOf(false) }
    var appliedZoomForLoad by remember { mutableStateOf(false) }

    var pageProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var pageErrorTitle by remember { mutableStateOf<String?>(null) }
    var pageError by remember { mutableStateOf<String?>(null) }
    var rendererDead by remember { mutableStateOf(false) }
    var defaultUserAgent by remember { mutableStateOf("") }

    val bridge = remember(transport) {
        WebHidBridge(
            transport = transport,
            onRequestDevicePicker = { candidates, onSelected ->
                val nativeS75Candidates = candidates.filter {
                    OfficialHubPickerRouter.decide(it) is OfficialHubPickerDecision.RouteToNativeS75Usb
                }
                val onlyS75UsbDevice = nativeS75Candidates.size == 1 &&
                    candidates.all {
                        it.vendorId == S75ProDeviceSelector.USB_VID &&
                            it.productId == S75ProDeviceSelector.USB_PID
                    }
                if (onlyS75UsbDevice) {
                    onSelected(emptyList())
                    showNativeS75Panel = true
                    onRouteS75UsbToNative(nativeS75Candidates.first())
                } else {
                    pickerCandidates = candidates
                    pickerCallback = onSelected
                }
            },
            autoAuthorize = true
        )
    }

    DisposableEffect(bridge) {
        onDispose {
            bridge.detach()
        }
    }

    fun applyTargetZoomAfterLoad(wv: WebView) {
        if (appliedZoomForLoad) return
        appliedZoomForLoad = true
        val targetPercent = WebViewZoomCalculator.DEFAULT_ZOOM_PERCENT
        if (targetPercent == 100) return
        val factor = WebViewZoomCalculator.computeScaleZoomFactor(
            currentScale = currentScale,
            baselineScale = baselineScale,
            currentPercent = 100,
            targetPercent = targetPercent
        )
        isProgrammaticZoom = true
        try {
            wv.zoomBy(factor)
        } finally {
            wv.post { isProgrammaticZoom = false }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        if (isLoading && pageProgress in 1..99) {
            LinearProgressIndicator(
                progress = { pageProgress / 100f },
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (pageError != null) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "${pageErrorTitle ?: "Lỗi tải trang"}: $pageError",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = {
                            pageErrorTitle = null
                            pageError = null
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
                        Text("Thử lại")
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
                                true,
                                defaultUserAgent
                            )
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.setSupportZoom(true)
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false

                            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                                WebViewCompat.addDocumentStartJavaScript(
                                    this,
                                    WebViewDesktopConfig.buildDesktopViewportScript(),
                                    setOf(OFFICIAL_HUB_ORIGIN)
                                )
                                WebViewCompat.addDocumentStartJavaScript(
                                    this,
                                    buildWelcomeSkipScript(),
                                    setOf(OFFICIAL_HUB_ORIGIN)
                                )
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    pageProgress = newProgress
                                    if (newProgress >= 100) {
                                        isLoading = false
                                    }
                                }

                                override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                                    Log.d(TAG, "WebView console [${consoleMessage.messageLevel()}]: ${consoleMessage.message().take(200)}")
                                    return false
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean = false

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    isLoading = true
                                    pageErrorTitle = null
                                    pageError = null
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    isLoading = false
                                    if (view != null) {
                                        view.evaluateJavascript(WebViewDesktopConfig.buildDesktopViewportScript(), null)
                                        view.evaluateJavascript(buildWelcomeSkipScript(), null)
                                        applyTargetZoomAfterLoad(view)
                                    }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    val desc = "${error?.errorCode}: ${error?.description}"
                                    if (request?.isForMainFrame == true) {
                                        isLoading = false
                                        pageErrorTitle = "Lỗi kết nối"
                                        pageError = desc
                                    }
                                }

                                override fun onReceivedHttpError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    errorResponse: WebResourceResponse?
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        isLoading = false
                                        pageErrorTitle = "Lỗi HTTP"
                                        pageError = "HTTP ${errorResponse?.statusCode} ${errorResponse?.reasonPhrase ?: ""}".trim()
                                    }
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: SslError?
                                ) {
                                    handler?.cancel()
                                    isLoading = false
                                    pageErrorTitle = "Lỗi SSL"
                                    pageError = "Xác thực TLS thất bại (${error?.primaryError})"
                                }

                                override fun onScaleChanged(view: WebView?, oldScale: Float, newScale: Float) {
                                    if (baselineScale == null && oldScale > 0f) {
                                        baselineScale = oldScale
                                    }
                                    currentScale = newScale
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: RenderProcessGoneDetail?
                                ): Boolean {
                                    isLoading = false
                                    rendererDead = true
                                    baselineScale = null
                                    currentScale = null
                                    appliedZoomForLoad = false
                                    pageErrorTitle = "Lỗi hiển thị"
                                    pageError = "Tiến trình WebView đã dừng. Bấm Thử lại để tải lại."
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
                    text = "Đang tải AULA Hub...",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                )
            }

            FilledTonalButton(
                onClick = onOpenHidrawInspector,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = 12.dp)
            ) {
                Text("HIDRAW Inspector")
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
            title = { Text("Chọn thiết bị AULA") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (candidates.any(OfficialHubPickerRouter::isSharedModelAmbiguousVidPid)) {
                        Text(
                            text = "Lưu ý: Thiết bị dùng VID:PID chung (05AC:024F / 0C45:800A) có thể bị hub.aulacn.com nhận nhầm model nếu không chọn đúng interface.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (candidates.isEmpty()) {
                        Text("Không tìm thấy thiết bị tương thích.")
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
                                    Text(text = dev.matchedProfileLabel ?: dev.displayTitle)
                                }
                            }
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pickerCallback?.invoke(emptyList())
                        pickerCandidates = null
                        pickerCallback = null
                        onOpenHidrawInspector()
                    }
                ) {
                    Text("HIDRAW Inspector")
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
                    Text("Đóng")
                }
            }
        )
    }

    if (showNativeS75Panel) {
        val statusLabel = when (s75UsbState.status) {
            S75ProUsbConnectionStatus.DISCONNECTED -> "Đã ngắt kết nối"
            S75ProUsbConnectionStatus.DISCOVERED -> "Đã phát hiện thiết bị"
            S75ProUsbConnectionStatus.AMBIGUOUS -> "Nhiều interface trùng khớp"
            S75ProUsbConnectionStatus.OPENING -> "Đang kết nối..."
            S75ProUsbConnectionStatus.READING_FEATURE -> "Đang đồng bộ..."
            S75ProUsbConnectionStatus.CONNECTED -> "Đã kết nối"
            S75ProUsbConnectionStatus.ERROR -> "Kết nối thất bại"
        }
        AlertDialog(
            onDismissRequest = {
                showNativeS75Panel = false
                onDisconnectS75Usb()
            },
            title = { Text("AULA S75 Pro (USB)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "hub.aulacn.com chưa hỗ trợ S75 Pro qua USB có dây.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Trạng thái: $statusLabel",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (s75UsbState.status == S75ProUsbConnectionStatus.OPENING ||
                        s75UsbState.status == S75ProUsbConnectionStatus.READING_FEATURE
                    ) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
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
                        Text("Ngắt kết nối")
                    }
                } else if (selected != null &&
                    (s75UsbState.status == S75ProUsbConnectionStatus.DISCOVERED ||
                        s75UsbState.status == S75ProUsbConnectionStatus.ERROR)
                ) {
                    Button(onClick = { onRouteS75UsbToNative(selected) }) {
                        Text("Thử lại")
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
                    Text("Quay lại")
                }
            }
        )
    }
}
