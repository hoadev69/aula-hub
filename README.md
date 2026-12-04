# AULA Hub Android

An independent Android client for **AULA Hub** (`https://hub.aulacn.com/`), targeting **Samsung Galaxy Z Fold4** (**Android 15**, ARM64, rooted) and **Samsung DeX**.

## Architecture (Root HIDRAW)

**Root HIDRAW is the sole HID communication backend** (no Android USB Host backend or fallback):

```text
Official AULA Hub Website (https://hub.aulacn.com/)
        ↓
WebHID Compatibility Layer (WebHidPolyfill)
        ↓
Native Bridge (WebHidBridge via WebMessageListener)
        ↓
Root HID Service (RootHidTransport / RootHidService)
        ↓
Linux HIDRAW (/dev/hidraw* + libhidraw_jni.so ioctl)
        ↓
Physical AULA Devices (S75 Pro, V9 Pro+)
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/ROOT_HIDRAW.md](docs/ROOT_HIDRAW.md), [docs/HIDRAW_DEVICE_PROFILES.md](docs/HIDRAW_DEVICE_PROFILES.md), [docs/USB_PROTOCOL.md](docs/USB_PROTOCOL.md), [docs/WEB_COMPATIBILITY.md](docs/WEB_COMPATIBILITY.md), [docs/ROADMAP.md](docs/ROADMAP.md), and [docs/DEVICE_TESTING.md](docs/DEVICE_TESTING.md).

## Build Instructions (GitHub Actions)

GitHub Actions is the authoritative build system (`gradle testDebugUnitTest assembleDebug --no-daemon --stacktrace --console=plain`), producing `app/build/outputs/apk/debug/app-debug.apk`.
