package com.aula.hub.bridge

import android.annotation.SuppressLint
import android.net.Uri
import android.util.Base64
import android.util.Log
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.aula.hub.hidraw.HidCollectionNode
import com.aula.hub.hidraw.HidReportSummary
import com.aula.hub.hidraw.HidReportType
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import com.aula.hub.s75pro.S75ProDeviceSelector
import com.aula.hub.ui.OfficialHubPickerDecision
import com.aula.hub.ui.OfficialHubPickerRouter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class WebHidFilter(
    val vendorId: Int?,
    val productId: Int?,
    val usagePage: Int?,
    val usage: Int?
) {
    fun matches(device: HidrawDeviceInfo): Boolean {
        if (vendorId != null && device.vendorId != vendorId) return false
        if (productId != null && device.productId != productId) return false
        if (usagePage != null || usage != null) {
            val cols = device.parsedDescriptor?.collections.orEmpty()
            val anyMatch = hasMatchingCollection(cols, usagePage, usage)
            if (!anyMatch) return false
        }
        return true
    }

    private fun hasMatchingCollection(
        nodes: List<HidCollectionNode>,
        targetUsagePage: Int?,
        targetUsage: Int?
    ): Boolean = nodes.any { col ->
        val pageOk = targetUsagePage == null || col.usagePage == targetUsagePage
        val usageOk = targetUsage == null || col.usage == targetUsage
        (pageOk && usageOk) || hasMatchingCollection(col.children, targetUsagePage, targetUsage)
    }
}

/**
 * Bridges WebHID calls from Android WebView (https://hub.aulacn.com)
 * to the single authoritative RootHidTransport backend.
 */
class WebHidBridge(
    private val transport: RootHidTransport,
    private val onRequestDevicePicker: (
        candidates: List<HidrawDeviceInfo>,
        onResult: (List<HidrawDeviceInfo>) -> Unit
    ) -> Unit,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val autoAuthorize: Boolean = false
) {
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val authorizedIds = ConcurrentHashMap.newKeySet<String>()
    private val openedByBridge = ConcurrentHashMap.newKeySet<String>()
    private val inputJobs = ConcurrentHashMap<String, Job>()
    private val detached = AtomicBoolean(false)
    private var connectionJob: Job? = null

    @SuppressLint("RequiresFeature")
    fun attach(webView: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(
                webView,
                WebHidPolyfill.buildDocumentStartScript(),
                ALLOWED_ORIGINS
            )
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(
                webView,
                WebHidPolyfill.BRIDGE_NAME,
                ALLOWED_ORIGINS
            ) { _, message, sourceOrigin, _, replyProxy ->
                if (!isOriginAllowed(sourceOrigin)) return@addWebMessageListener
                val raw = message.data ?: return@addWebMessageListener
                handleJsMessage(webView, sourceOrigin, raw, replyProxy)
            }
        }

        connectionJob?.cancel()
        connectionJob = scope.launch {
            transport.connectionEvents.collect { (device, connected) ->
                if (autoAuthorize && connected && isAutoAuthorizable(device)) {
                    authorizedIds.add(device.deviceId)
                }
                if (device.deviceId in authorizedIds) {
                    val eventName = if (connected) "connect" else "disconnect"
                    dispatchJsEvent(webView, eventName, deviceToJson(device))
                }
            }
        }
    }

    fun detach() {
        if (!detached.compareAndSet(false, true)) return
        connectionJob?.cancel()
        connectionJob = null
        inputJobs.values.forEach { it.cancel() }
        inputJobs.clear()

        val toClose = openedByBridge.toList()
        openedByBridge.clear()
        authorizedIds.clear()

        if (toClose.isNotEmpty()) {
            CoroutineScope(Dispatchers.IO).launch {
                withContext(NonCancellable) {
                    toClose.forEach { id -> runCatching { transport.close(id) } }
                }
            }
        }
        scope.cancel()
    }

    private fun isOriginAllowed(origin: Uri): Boolean =
        origin.scheme == "https" && origin.host == "hub.aulacn.com"

    private fun handleJsMessage(
        webView: WebView,
        sourceOrigin: Uri,
        raw: String,
        replyProxy: JavaScriptReplyProxy
    ) {
        val req = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val id = req.optInt("id", 0)
        val method = req.optString("method", "")
        val params = req.optJSONObject("params") ?: JSONObject()

        scope.launch {
            try {
                logDiag("origin=${sourceOrigin} op=$method")
                val result = when (method) {
                    "getDevices" -> handleGetDevices()
                    "requestDevice" -> handleRequestDevice(params)
                    "open" -> handleOpen(webView, params.getString("deviceId"))
                    "close" -> handleClose(params.getString("deviceId"))
                    "sendReport" -> handleSendReport(params)
                    "sendFeatureReport" -> handleSendFeatureReport(params)
                    "receiveFeatureReport" -> handleReceiveFeatureReport(params)
                    else -> throw IllegalArgumentException("Unsupported WebHID method: $method")
                }
                replyProxy.postMessage(
                    JSONObject().put("id", id).put("result", result).toString()
                )
            } catch (t: Throwable) {
                replyProxy.postMessage(
                    JSONObject().put("id", id).put("error", t.message ?: t.javaClass.simpleName).toString()
                )
            }
        }
    }

    private fun isAutoAuthorizable(device: HidrawDeviceInfo): Boolean =
        !S75ProDeviceSelector.isUsbConfigCandidate(device) &&
            !OfficialHubPickerRouter.isSharedModelAmbiguousVidPid(device)

    private suspend fun handleGetDevices(): JSONObject {
        val devices = transport.enumerateDevices().getOrThrow()
        if (autoAuthorize) {
            devices.filter(::isAutoAuthorizable).forEach { authorizedIds.add(it.deviceId) }
        }
        val authorized = devices.filter { it.deviceId in authorizedIds }
        return JSONObject().put("devices", JSONArray(authorized.map(::deviceToJson)))
    }

    internal suspend fun resolveRequestDevice(
        filters: List<WebHidFilter>,
        filtersJson: JSONArray? = null
    ): List<HidrawDeviceInfo> {
        val allDevices = transport.enumerateDevices().getOrThrow()
        val candidates = if (filters.isEmpty()) {
            allDevices
        } else {
            allDevices.filter { dev -> filters.any { it.matches(dev) } }
        }
        if (filtersJson != null) {
            logDiag(buildRequestDeviceDiagnosticLog(filtersJson, filters, allDevices, candidates))
        }

        if (autoAuthorize) {
            val hasNativeS75Usb = candidates.any {
                OfficialHubPickerRouter.decide(it) is OfficialHubPickerDecision.RouteToNativeS75Usb
            }
            val hasAmbiguousSharedVidPid = candidates.any(OfficialHubPickerRouter::isSharedModelAmbiguousVidPid)
            val passThrough = candidates.filter {
                OfficialHubPickerRouter.decide(it) is OfficialHubPickerDecision.PassThroughToWebHid
            }
            if (!hasNativeS75Usb && !hasAmbiguousSharedVidPid && passThrough.isNotEmpty()) {
                passThrough.forEach { authorizedIds.add(it.deviceId) }
                return passThrough
            }
            if (candidates.isEmpty()) {
                return emptyList()
            }
        }

        val chosen = suspendCancellableCoroutine<List<HidrawDeviceInfo>> { cont ->
            onRequestDevicePicker(candidates) { selected ->
                if (cont.isActive) cont.resume(selected)
            }
        }

        chosen.forEach { authorizedIds.add(it.deviceId) }
        return chosen
    }

    private suspend fun handleRequestDevice(params: JSONObject): JSONObject {
        val filtersJson = params.optJSONArray("filters") ?: JSONArray()
        val filters = parseFilters(filtersJson)
        val selected = resolveRequestDevice(filters, filtersJson)
        return JSONObject().put("devices", JSONArray(selected.map(::deviceToJson)))
    }

    internal suspend fun openDeviceForBridge(
        deviceId: String,
        onInputReport: (com.aula.hub.hidraw.HidInputReportEvent) -> Unit
    ) {
        check(!detached.get()) { "WebHidBridge is detached." }
        transport.open(deviceId).getOrThrow()
        if (detached.get()) {
            runCatching { transport.close(deviceId) }
            throw IllegalStateException("WebHidBridge detached during open().")
        }
        openedByBridge.add(deviceId)
        inputJobs.remove(deviceId)?.cancel()
        inputJobs[deviceId] = scope.launch {
            transport.observeInputReports(deviceId).collect { evt ->
                onInputReport(evt)
            }
        }
    }

    private suspend fun handleOpen(webView: WebView, deviceId: String): JSONObject {
        openDeviceForBridge(deviceId) { evt ->
            val payload = JSONObject()
                .put("deviceId", evt.deviceId)
                .put("reportId", evt.reportId)
                .put("dataBase64", Base64.encodeToString(evt.data, Base64.NO_WRAP))
            dispatchJsEvent(webView, "inputreport", payload)
        }
        return JSONObject()
    }

    private suspend fun handleClose(deviceId: String): JSONObject {
        inputJobs.remove(deviceId)?.cancel()
        openedByBridge.remove(deviceId)
        transport.close(deviceId).getOrThrow()
        return JSONObject()
    }

    private suspend fun handleSendReport(params: JSONObject): JSONObject {
        val deviceId = params.getString("deviceId")
        val reportId = params.getInt("reportId")
        val data = Base64.decode(params.optString("dataBase64", ""), Base64.DEFAULT)
        transport.sendReport(deviceId, reportId, data).getOrThrow()
        return JSONObject()
    }

    private suspend fun handleSendFeatureReport(params: JSONObject): JSONObject {
        val deviceId = params.getString("deviceId")
        val reportId = params.getInt("reportId")
        val data = Base64.decode(params.optString("dataBase64", ""), Base64.DEFAULT)
        transport.sendFeatureReport(deviceId, reportId, data).getOrThrow()
        return JSONObject()
    }

    private suspend fun handleReceiveFeatureReport(params: JSONObject): JSONObject {
        val deviceId = params.getString("deviceId")
        val reportId = params.getInt("reportId")
        val bytes = transport.receiveFeatureReport(deviceId, reportId).getOrThrow()
        return JSONObject().put("dataBase64", Base64.encodeToString(bytes, Base64.NO_WRAP))
    }

    private fun dispatchJsEvent(webView: WebView, eventType: String, payload: JSONObject) {
        val js = "window.__aulaHidDispatch && window.__aulaHidDispatch(${JSONObject.quote(eventType)}, $payload);"
        webView.post { webView.evaluateJavascript(js, null) }
    }

    private fun parseFilters(arr: JSONArray): List<WebHidFilter> {
        val out = mutableListOf<WebHidFilter>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out.add(
                WebHidFilter(
                    vendorId = if (obj.has("vendorId")) obj.optInt("vendorId") else null,
                    productId = if (obj.has("productId")) obj.optInt("productId") else null,
                    usagePage = if (obj.has("usagePage")) obj.optInt("usagePage") else null,
                    usage = if (obj.has("usage")) obj.optInt("usage") else null
                )
            )
        }
        return out
    }

    private fun logDiag(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    companion object {
        private const val TAG = "WebHidBridge"
        private val ALLOWED_ORIGINS = setOf("https://hub.aulacn.com")

        internal fun describeDeviceSummary(device: HidrawDeviceInfo): String {
            val cols = device.parsedDescriptor?.collections.orEmpty()
            val colSummary = if (cols.isEmpty()) {
                "collections=0"
            } else {
                "collections=${cols.size} [" + cols.joinToString(",") {
                    "0x%04X:0x%04X".format(it.usagePage, it.usage)
                } + "]"
            }
            return "${device.vidHex}:${device.pidHex} if=#${device.interfaceNumber ?: "?"} ($colSummary)"
        }

        internal fun explainFilterRejection(
            device: HidrawDeviceInfo,
            filters: List<WebHidFilter>
        ): String {
            if (filters.isEmpty()) return "no filters"
            val reasons = filters.mapIndexed { idx, f ->
                val reason = when {
                    f.vendorId != null && device.vendorId != f.vendorId ->
                        "vendorId ${device.vidHex} != 0x%04X".format(f.vendorId)
                    f.productId != null && device.productId != f.productId ->
                        "productId ${device.pidHex} != 0x%04X".format(f.productId)
                    f.usagePage != null || f.usage != null -> {
                        val cols = device.parsedDescriptor?.collections.orEmpty()
                        if (cols.isEmpty()) {
                            "no parsed collections"
                        } else {
                            "no collection matches usagePage=${f.usagePage?.let { "0x%04X".format(it) } ?: "*"}, usage=${f.usage?.let { "0x%04X".format(it) } ?: "*"}"
                        }
                    }
                    else -> "matched"
                }
                "f[$idx]: $reason"
            }
            return reasons.joinToString("; ")
        }

        internal fun buildRequestDeviceDiagnosticLog(
            filtersJson: JSONArray,
            filters: List<WebHidFilter>,
            allDevices: List<HidrawDeviceInfo>,
            candidates: List<HidrawDeviceInfo>
        ): String = buildString {
            appendLine("requestDevice filters=${filtersJson}")
            appendLine("totalDevices=${allDevices.size}, matchedDevices=${candidates.size}")
            val matchedIds = candidates.map { it.deviceId }.toSet()
            allDevices.filter { it.deviceId !in matchedIds }.forEach { rejected ->
                appendLine("  REJECTED ${describeDeviceSummary(rejected)} -> ${explainFilterRejection(rejected, filters)}")
            }
            candidates.forEach { accepted ->
                appendLine("  MATCHED  ${describeDeviceSummary(accepted)}")
            }
        }

        internal fun resolveWebHidProductName(device: HidrawDeviceInfo): String =
            device.usbProductName.ifBlank { device.hidName }

        fun deviceToJson(device: HidrawDeviceInfo): JSONObject {
            val collections = device.parsedDescriptor?.collections.orEmpty().map(::collectionToJson)
            return JSONObject()
                .put("deviceId", device.deviceId)
                .put("vendorId", device.vendorId)
                .put("productId", device.productId)
                .put("productName", resolveWebHidProductName(device))
                .put("opened", device.isOpened)
                .put("collections", JSONArray(collections))
        }

        private fun collectionToJson(node: HidCollectionNode): JSONObject {
            val inputReports = node.reports.filter { it.reportType == HidReportType.INPUT }.map(::reportToJson)
            val outputReports = node.reports.filter { it.reportType == HidReportType.OUTPUT }.map(::reportToJson)
            val featureReports = node.reports.filter { it.reportType == HidReportType.FEATURE }.map(::reportToJson)
            return JSONObject()
                .put("usagePage", node.usagePage)
                .put("usage", node.usage)
                .put("type", node.collectionType)
                .put("children", JSONArray(node.children.map(::collectionToJson)))
                .put("inputReports", JSONArray(inputReports))
                .put("outputReports", JSONArray(outputReports))
                .put("featureReports", JSONArray(featureReports))
        }

        private fun reportToJson(summary: HidReportSummary): JSONObject {
            val items = summary.fields.map { f ->
                JSONObject()
                    .put("usagePage", f.usagePage)
                    .put("usages", JSONArray(f.usages))
                    .put("reportSize", f.reportSizeBits)
                    .put("reportCount", f.reportCount)
            }
            return JSONObject()
                .put("reportId", summary.reportId)
                .put("items", JSONArray(items))
        }
    }
}
