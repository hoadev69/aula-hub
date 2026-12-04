# AULA Hub Android — System Architecture

## 1. Project Objectives

**AULA Hub Android** is an independent Android application designed to bring configuration and management support for AULA peripherals (such as keyboards and mice) to Android devices—specifically targeting **Samsung Galaxy Z Fold4** running **Android 15 (ARM64)** and **Samsung DeX**.

The long-term objective is to allow users to access the official **AULA Hub** web driver (`https://hub.aulacn.com/`) on Android by bridging browser **WebHID** calls to the **Android USB Host API**.

> [!IMPORTANT]
> **Phase 1 Scope:** The current phase implements the Android project foundation, GitHub Actions CI build pipeline, and a read-only **USB Inspector** (including a full HID Report Descriptor parser). The **WebHID Compatibility Layer** and **Native WebHID Bridge** are **not** implemented in Phase 1.

---

## 2. High-Level System Architecture

```mermaid
flowchart TD
    Web["Official AULA Hub Website<br/>(https://hub.aulacn.com/)"]
    Shim["WebHID Compatibility Layer<br/>(Planned - Phase 3: navigator.hid JS Shim)"]
    Bridge["Native WebHID Bridge<br/>(Planned - Phase 3: WebMessageListener / MessagePort)"]
    Engine["Android USB/HID Engine<br/>(UsbManagerService + HidDescriptorReader)"]
    Host["Android USB Host API<br/>(android.hardware.usb.*)"]
    Device["Physical AULA Devices<br/>(S75 Pro, V9 Pro+ via USB-C OTG / 2.4GHz Dongle)"]

    Web --> Shim
    Shim --> Bridge
    Bridge --> Engine
    Engine --> Host
    Host --> Device
```

---

## 3. Android Application Modules & Package Structure

The single-module Android application (`:app`, package `com.aula.hub`) is organized into three primary layers:

| Package | Responsibility | Phase 1 Status |
|---|---|---|
| `com.aula.hub` | Application entry point (`MainActivity`) and navigation host | Implemented |
| `com.aula.hub.core` | Shared immutable UI state models (`AppState`) | Implemented |
| `com.aula.hub.usb` | `UsbManagerService`, `UsbDeviceRegistry`, device/interface/endpoint models, `HidDescriptorReader` | Implemented |
| `com.aula.hub.ui` | Jetpack Compose Material 3 screens (`HomeScreen`, `UsbInspectorScreen`, `DeviceDetailScreen`) | Implemented |
| `com.aula.hub.bridge` | Future WebHID JS shim & Kotlin `WebMessageListener` bridge | Planned (Phase 3) |

---

## 4. WebView & Future WebHID Bridge Architecture

- **WebView Hosting:** Android System `WebView` configured with `androidx.webkit` (`WebViewCompat`) to load `https://hub.aulacn.com/` in a responsive layout supporting folded, unfolded, and Samsung DeX windowing.
- **Future WebHID Injection (Phase 3):**
  - `WebViewCompat.addDocumentStartJavaScript` will inject a `navigator.hid` compatibility layer before page scripts execute.
  - `WebViewCompat.addWebMessageListener` will provide asynchronous bidirectional messaging between the JS shim and Kotlin `WebHidBridge`.
  - Phase 1 includes only a safe entry point / placeholder notice for the official website without any WebHID injection.

---

## 5. Android USB Host Architecture

```mermaid
flowchart LR
    Receiver["BroadcastReceiver<br/>(USB_ATTACHED / USB_DETACHED / USB_PERMISSION)"]
    Service["UsbManagerService<br/>(Permission & Lifecycle)"]
    Registry["UsbDeviceRegistry<br/>(StateFlow of Connected Devices)"]
    Reader["HidDescriptorReader<br/>(GET_DESCRIPTOR 0x22 + HID Item Parser)"]
    UI["Compose UI<br/>(UsbInspectorScreen / DeviceDetailScreen)"]

    Receiver --> Service
    Service --> Registry
    Service --> Reader
    Registry --> UI
    Reader --> UI
```

- **Device Discovery:** `UsbManager.deviceList` combined with `ACTION_USB_DEVICE_ATTACHED` and `ACTION_USB_DEVICE_DETACHED` broadcasts.
- **Permission Lifecycle:** Explicit `UsbManager.requestPermission(device, pendingIntent)` compliant with Android 14/15 `PendingIntent` mutability rules (`FLAG_MUTABLE` for system extras) and `Context.RECEIVER_NOT_EXPORTED`.
- **Safe Inspection (Phase 1):** Read-only descriptor inspection. Interfaces are only claimed temporarily if needed to read the HID Report Descriptor, never with `force = true` by default, and always released immediately afterward.

---

## 6. Data Flow Between JavaScript and Kotlin (Planned — Phase 3)

```mermaid
sequenceDiagram
    participant JS as AULA Hub JS
    participant Shim as navigator.hid Shim
    participant Bridge as Kotlin WebHidBridge
    participant USB as UsbManagerService

    JS->>Shim: navigator.hid.requestDevice({ filters })
    Shim->>Bridge: postMessage("requestDevice", filters)
    Bridge->>USB: Enumerate & requestPermission()
    USB-->>Bridge: UsbDevice + Parsed HID Collections
    Bridge-->>Shim: Device Metadata (VID, PID, collections)
    Shim-->>JS: Promise<HIDDevice[]>
    JS->>Shim: device.sendReport(reportId, data)
    Shim->>Bridge: postMessage("sendReport", payload)
    Bridge->>USB: Interrupt OUT / SET_REPORT
```

---

## 7. Security Boundaries

1. **Origin Isolation (Future Phase 3):** The WebHID bridge must strictly validate `sourceOrigin` so only `https://hub.aulacn.com` can invoke USB bridge methods.
2. **Explicit User Consent:** Every USB device access requires Android's system USB permission dialog (`UsbManager.requestPermission`).
3. **Kernel Driver Preservation:** Phase 1 never force-detaches kernel HID drivers (`force = false` on `claimInterface`), ensuring normal keyboard typing and mouse movement remain uninterrupted.
4. **No Arbitrary Writes:** Phase 1 performs zero Output/Feature report writes or firmware operations.

---

## 8. GitHub Actions Build Architecture

Because the development environment resides on Termux over Android shared storage (`/storage/emulated/0/AULA-Hub`, mounted `noexec` without local Android SDK or Gradle), **GitHub Actions** is the authoritative build system:

- **Runner:** `ubuntu-latest`
- **JDK:** Eclipse Temurin JDK 17 (`actions/setup-java@v4`)
- **Gradle:** Provisioned cleanly on the runner (`gradle/actions/setup-gradle@v4`)
- **Android SDK:** Installed on the runner (`android-actions/setup-android@v3`)
- **Output Artifact:** `app/build/outputs/apk/debug/app-debug.apk` uploaded via `actions/upload-artifact@v4`, with build logs preserved on failure.
