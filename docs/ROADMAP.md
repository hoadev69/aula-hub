# AULA Hub Android — Project Roadmap

## Phase Overview

| Phase | Title | Status |
|---|---|---|
| **Phase 0** | Initial Environment Audit | Completed |
| **Phase 0.2** | Official Website & USB Compatibility Discovery | Completed |
| **Phase 0.3** | Documentation Foundation | Completed (this phase) |
| **Phase 1** | Android Skeleton & USB Inspector | Completed (this phase) |
| **Phase 2** | USB Descriptor Inspection & Hardware Validation | Planned (Next) |
| **Phase 3** | Native WebHID Compatibility Bridge | Planned |
| **Phase 4** | Official Website Integration | Planned |
| **Phase 5** | Device Compatibility & Release | Planned |

---

## Phase Details & Acceptance Criteria

### Phase 0 — Initial Environment Audit (Completed)
- **Scope:** Verify Termux workspace (`/storage/emulated/0/AULA-Hub`), Git remote, installed tools (Git, Node.js, npm, Java 17), GitHub connectivity, and shared storage constraints (`noexec`, FUSE).
- **Acceptance Criteria:** Written audit report confirming constraints and establishing GitHub Actions as the authoritative build system.

### Phase 0.2 — Official Website Investigation (Completed)
- **Scope:** Inspect `https://hub.aulacn.com/` to identify hardware APIs, Android compatibility gaps, and architecture options.
- **Acceptance Criteria:** Verified API findings (WebHID), architecture comparison, and approval of WebView + Native USB Bridge direction.

### Phase 0.3 — Documentation Foundation (Completed)
- **Scope:** Create `ARCHITECTURE.md`, `USB_PROTOCOL.md`, `WEB_COMPATIBILITY.md`, `ROADMAP.md`, and `DEVICE_TESTING.md`.
- **Acceptance Criteria:** All 5 documents exist, are mutually consistent, and contain no fabricated device/protocol data.

### Phase 1 — Android Skeleton & USB Inspector (Completed)
- **Scope:** Set up Gradle Kotlin DSL project (`com.aula.hub`), Jetpack Compose Material 3 UI, `UsbManagerService`, `HidDescriptorReader` (full HID short/long item parser), and GitHub Actions CI workflow.
- **Acceptance Criteria:**
  - Clean Android project compiles via GitHub Actions and produces `app/build/outputs/apk/debug/app-debug.apk`.
  - USB Inspector enumerates devices, handles Android 15 USB permissions safely, displays interfaces/endpoints, and parses HID Report Descriptors without force-detaching kernel drivers.
  - No WebHID bridge code included yet.

### Phase 2 — USB Descriptor Inspection & Hardware Validation (Next)
- **Scope:** Install Phase 1 Debug APK on Samsung Galaxy Z Fold4 (Android 15) and test with AULA S75 Pro and AULA V9 Pro+ (wired & 2.4GHz dongle).
- **Acceptance Criteria:**
  - Real VID, PID, interfaces, endpoints, and HID Report Descriptors captured and documented in `docs/USB_PROTOCOL.md` and `docs/DEVICE_TESTING.md`.
  - Verified whether configuration interfaces can be read/claimed without breaking keyboard/mouse input.

### Phase 3 — Native WebHID Compatibility Bridge
- **Scope:** Implement `navigator.hid` JS shim via `WebViewCompat.addDocumentStartJavaScript` and Kotlin `WebHidBridge` over `WebMessageListener` + `UsbManager`.
- **Acceptance Criteria:**
  - `https://hub.aulacn.com/` passes `"hid" in navigator` check inside WebView.
  - `requestDevice()`, `open()`, `sendReport()`, `sendFeatureReport()`, `receiveFeatureReport()`, and `inputreport` work reliably against physical AULA devices.

### Phase 4 — Official Website Integration
- **Scope:** End-to-end integration of `https://hub.aulacn.com/` in Compose WebView screen with responsive layouts for Fold4 (folded/unfolded) and Samsung DeX.
- **Acceptance Criteria:**
  - Users can open AULA Hub, connect S75 Pro / V9 Pro+, and read/apply device settings without regressions.

### Phase 5 — Device Compatibility & Release
- **Scope:** Edge-case hardening (reconnects, multi-device, DeX window resizing), signed release pipeline via GitHub Releases.
- **Acceptance Criteria:**
  - Stable release APK published on GitHub Releases with verified compatibility matrix.
