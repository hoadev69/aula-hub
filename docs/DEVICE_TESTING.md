# AULA Hub Android — Physical Device Testing Plan

## 1. Test Environment

- **Host Device:** Samsung Galaxy Z Fold4 (ARM64)
- **OS:** Android 15
- **Display Modes:** Folded (cover screen), Unfolded (inner screen), and **Samsung DeX**
- **Target Peripherals:**
  - **AULA S75 Pro** keyboard (wired USB-C via OTG, and 2.4GHz USB receiver if supported)
  - **AULA V9 Pro+** mouse (wired USB-C via OTG, and 2.4GHz USB receiver if supported)
- **Build Under Test:** Phase 1 Debug APK (`app-debug.apk` built by GitHub Actions)

> [!NOTE]
> All VID/PID, interface numbers, and HID descriptor values are currently **UNKNOWN** and must be recorded from actual test runs—never invented.

---

## 2. Test Cases

### TC-01: Device Enumeration
- **Precondition:** App open on `UsbInspectorScreen`; no AULA device attached.
- **Action:** Connect AULA S75 Pro (then repeat with AULA V9 Pro+) via USB-C OTG adapter.
- **Expected:** Device appears automatically in the device list via `ACTION_USB_DEVICE_ATTACHED` (or after pressing Refresh). VID, PID, product name (if exposed), and class are displayed.
- **Record:** `VID = ______`, `PID = ______`, `Interface Count = ______`.

### TC-02: USB Permission Request (Android 15)
- **Precondition:** Device enumerated with `Permission: Not Granted`.
- **Action:** Tap **Request Permission** on the device card/detail screen.
- **Expected:** Android system USB permission dialog appears. Approving updates status to `Permission: Granted`; denying displays a clear non-crashing error/status.

### TC-03: USB Interface & Endpoint Inspection
- **Precondition:** Permission granted; navigate to `DeviceDetailScreen`.
- **Action:** Inspect all listed `UsbInterface` and `UsbEndpoint` entries.
- **Expected:** Each interface shows ID, Class, Subclass, Protocol, and Endpoint count. Each endpoint shows Address, Direction (`IN`/`OUT`), Transfer Type (`INTERRUPT`/`BULK`/etc.), Max Packet Size, and Interval.
- **Record:** Which interface(s) are `HID (0x03)` and whether a non-boot/vendor interface exists.

### TC-04: HID Report Descriptor Retrieval & Parsing
- **Precondition:** Permission granted on `DeviceDetailScreen`.
- **Action:** Tap **Read HID Descriptors** for each HID interface.
- **Expected:**
  - `HidDescriptorReader` retrieves raw descriptor bytes via `GET_DESCRIPTOR (0x22)` or reports the exact Android/USB error reason (e.g., interface busy / kernel driver bound).
  - If retrieved, parsed `Usage Page`, `Usage`, `Collection` hierarchy, `Report ID`s, and Input/Output/Feature report bit/byte sizes are displayed.

### TC-05: Preservation of Normal Keyboard & Mouse Functionality
- **Precondition:** AULA S75 Pro or V9 Pro+ connected and inspected.
- **Action:** Type text in an Android text field / move mouse cursor after enumerating and reading HID descriptors.
- **Expected:** Normal typing and cursor movement continue working without interruption (confirming no unintended kernel driver detach).

### TC-06: Disconnect and Reconnect Lifecycle
- **Precondition:** Device connected and permission granted.
- **Action:** Unplug USB-C OTG / 2.4GHz dongle, wait 3 seconds, reconnect.
- **Expected:** Device is removed cleanly on `ACTION_USB_DEVICE_DETACHED` and re-detected on attach without app crash or stale state.

### TC-07: Input & Output Reports (Phase 2 / Phase 3 Readiness)
- **Scope for Phase 1:** Not executed (Phase 1 is read-only; no arbitrary commands or report writes).
- **Scope for Phase 3:** Verify `inputreport`, `sendReport`, `sendFeatureReport`, and `receiveFeatureReport` once the WebHID bridge is implemented.

### TC-08: Form Factor & Samsung DeX Verification
- **Action:** Run TC-01 through TC-06 in Folded mode, Unfolded mode, and Samsung DeX desktop windowing (including window resize).
- **Expected:** Layout adapts cleanly with no clipped text, unreachable buttons, or lost USB state on configuration/window changes.
