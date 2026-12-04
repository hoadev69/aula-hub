# AULA Hub Android — System Architecture (Root HIDRAW)

## 1. Project Objectives

**AULA Hub Android** is an independent Android application targeting **Samsung Galaxy Z Fold4** (**Android 15**, ARM64, rooted) and **Samsung DeX**, enabling configuration of AULA peripherals via `https://hub.aulacn.com/`.

**Root HIDRAW is the sole authoritative HID communication backend.** Android USB Host (`UsbManager`) is **not** used as a primary backend or fallback.

---

## 2. Target Architecture

```mermaid
flowchart TD
    Web["Official AULA Hub Website<br/>(https://hub.aulacn.com/)"]
    Shim["WebHID Compatibility Layer<br/>(WebHidPolyfill via addDocumentStartJavaScript)"]
    Bridge["Native Bridge<br/>(WebHidBridge via WebMessageListener)"]
    Transport["RootHidTransport / RootHidService<br/>(Persistent su + app_process binary IPC)"]
    JNI["Native C++ HIDRAW JNI<br/>(libhidraw_jni.so: open, read/poll, write, HIDIOCSFEATURE/GFEATURE)"]
    Kernel["Linux HIDRAW (/dev/hidraw* + /sys/class/hidraw/)<br/>Kernel HID driver remains bound"]
    Device["Physical AULA Devices<br/>(S75 Pro 2.4G Dongle 05AC:024F, V9 Pro+ 320F:22BA)"]

    Web --> Shim
    Shim --> Bridge
    Bridge --> Transport
    Transport --> JNI
    JNI --> Kernel
    Kernel --> Device
```

---

## 3. Application Modules (`com.aula.hub`)

| Package | Responsibility |
|---|---|
| `com.aula.hub` | `MainActivity` hosting Compose navigation and `RootHidService` lifecycle |
| `com.aula.hub.core` | `AppScreen` navigation state (`Home`, `HidrawInspector`, `DeviceDetail`, `OfficialHub`) |
| `com.aula.hub.hidraw` | `RootHidTransport`, `RootHidService`, `RootDaemonMain`, `RootDaemonProtocol`, `NativeHidraw`, `HidrawSysfsParser`, `HidReportDescriptorParser`, `HidrawDeviceRegistry`, `HidrawModels` |
| `com.aula.hub.bridge` | `WebHidPolyfill` (`navigator.hid` JS shim) & `WebHidBridge` (`WebMessageListener`, depends on `RootHidTransport` interface and closes bridge-opened handles on `detach()`) |
| `com.aula.hub.ui` | `HomeScreen`, `HidrawInspectorScreen`, `HidrawDeviceDetailScreen`, `OfficialHubScreen` |
| `app/src/main/cpp` | `hidraw_jni.cpp` & `CMakeLists.txt` (`libhidraw_jni.so`) |

---

## 4. Security & Input Preservation Boundaries

1. **Origin Restriction:** `WebHidBridge` restricts both `addDocumentStartJavaScript` and `addWebMessageListener` strictly to `https://hub.aulacn.com`.
2. **No Kernel Driver Detachment:** Unlike USB Host `claimInterface(..., true)`, Linux `hidraw` operates alongside the kernel HID driver so normal keyboard typing and mouse cursor movement remain intact. *(Physical verification on Fold4 still required.)*
3. **No Arbitrary Shell Commands Per Report:** Root privileges are used to spawn one persistent `app_process` daemon (`RootDaemonMain`) communicating over binary length-prefixed `stdin`/`stdout` frames.
4. **Report Validation:** Outgoing Output/Feature reports are validated against declared Report IDs and sizes in `HidParsedDescriptor` before reaching `hidraw`.
