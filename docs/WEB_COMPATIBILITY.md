# AULA Hub Android — Web Compatibility Layer (WebHID → Root HIDRAW)

## 1. Official Website Requirements (`https://hub.aulacn.com/`)

Phase 0.2 verified that `https://hub.aulacn.com/` relies exclusively on **WebHID (`navigator.hid`)**:
- `navigator.hid.getDevices()` & `navigator.hid.requestDevice({ filters })`
- `connect` / `disconnect` events
- `HIDDevice.open()` / `HIDDevice.close()`
- `HIDDevice.sendReport(reportId, data)`
- `HIDDevice.sendFeatureReport(reportId, data)`
- `HIDDevice.receiveFeatureReport(reportId)`
- `inputreport` events (`oninputreport` / `addEventListener("inputreport")`)

---

## 2. WebHID Compatibility Layer Implementation

Because Android System WebView lacks `navigator.hid`, AULA Hub Android injects a compatibility layer via `androidx.webkit`:
- **`WebHidPolyfill.buildDocumentStartScript()`** injected via `WebViewCompat.addDocumentStartJavaScript` (origin-restricted to `https://hub.aulacn.com`).
- **`WebHidBridge`** registered via `WebViewCompat.addWebMessageListener` (origin-restricted to `https://hub.aulacn.com`), routing all calls directly to **`RootHidService` (`RootHidTransport`)**.
- **`requestDevice({ filters })`** filters discovered `HidrawDeviceInfo` items by `vendorId`, `productId`, `usagePage`, and `usage`, presenting a native Compose device picker dialog.

> [!IMPORTANT]
> End-to-end compatibility with `https://hub.aulacn.com/` on physical AULA hardware remains **unverified** until tested on the rooted Galaxy Z Fold4 in the hardware verification stage.
