# AULA Hub Android — Web Compatibility Analysis

## 1. Phase 0.2 Findings (`https://hub.aulacn.com/`)

Public inspection of `https://hub.aulacn.com/` and its preloaded JavaScript bundles (`index-Dx7Edjma.js`, `BFxvnqkk.js`) established the following verified behaviors:

- **Hardware API:** The website relies exclusively on **WebHID (`navigator.hid`)**. No `navigator.usb` (WebUSB), `navigator.serial`, or `navigator.bluetooth` calls were found in the main bundles.
- **Compatibility Check:** The site checks `"hid" in navigator && typeof navigator.hid == "object"` (and `if (!navigator.hid)`), displaying browser-unsupported errors when absent (recommending Chrome/Edge/Opera 89+).
- **Device Discovery & Events:**
  - `navigator.hid.getDevices()` to list previously authorized devices.
  - `navigator.hid.requestDevice({ filters })` to prompt device selection.
  - `navigator.hid.addEventListener("connect", ...)` and `"disconnect"` for hot-plug handling.
- **Collection Filtering:** Inspects `device.collections` (including `usagePage` and `usage`) to identify configuration interfaces.
- **Session & Transfers:**
  - `HIDDevice.open()` and `HIDDevice.close()`.
  - `HIDDevice.sendReport(reportId, data)` (Output reports).
  - `HIDDevice.sendFeatureReport(reportId, data)` (Feature write).
  - `HIDDevice.receiveFeatureReport(reportId)` (Feature read).
  - `HIDDevice.addEventListener("inputreport", ...)` and `oninputreport` (Input reports).
- **Workers:** No `new Worker(...)`, `SharedWorker`, or `serviceWorker` instantiation was observed in the main bundles.

---

## 2. Android WebView & Chrome Android Limitations

1. **No WebHID on Android:**
   - Neither **Chrome for Android** nor **Android System WebView** implements `navigator.hid`.
   - Loading `https://hub.aulacn.com/` in stock Chrome Android or WebView fails the `"hid" in navigator` check immediately.
2. **No Browser Extension Support:**
   - Chrome for Android does not support desktop-style extensions that could polyfill `navigator.hid`.
3. **WebView Injection Timing:**
   - Injecting `navigator.hid` via `onPageFinished` is too late because module scripts check `navigator.hid` during initial evaluation.
   - `androidx.webkit.WebViewCompat.addDocumentStartJavaScript` is required so the polyfill is present before any page script executes.

---

## 3. Proposed WebHID Compatibility Layer (Planned — Phase 3)

> [!WARNING]
> **Validation Status:** The feasibility of injecting a **complete** WebHID implementation into Android WebView that satisfies all edge cases of `https://hub.aulacn.com/` **remains to be validated** in Phase 3 & Phase 4. This document does not claim that a full polyfill has already been proven end-to-end.

Planned components:
1. **JS Polyfill (`navigator.hid` + `HIDDevice` + `HIDInputReportEvent`):**
   - Exposes `getDevices()`, `requestDevice()`, `addEventListener("connect" | "disconnect")`.
   - Represents each authorized interface as a `HIDDevice` instance with `vendorId`, `productId`, `productName`, `opened`, `collections`, and async report methods.
2. **Native Bridge (`WebViewCompat.addWebMessageListener`):**
   - Routes JS `Promise` requests to Kotlin `UsbManagerService` and returns responses/events (with `ArrayBuffer` or Base64-encoded payloads).
3. **Origin & Security Guard:**
   - Restricts bridge access strictly to `https://hub.aulacn.com`.
