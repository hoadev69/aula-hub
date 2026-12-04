# AULA Hub Android — Root HIDRAW Device Testing Plan

## 1. Test Environment
- **Host:** Samsung Galaxy Z Fold4 (Android 15, ARM64, rooted) + Samsung DeX
- **Devices:**
  - **AULA V9 Pro+** (`0x320F:0x22BA`)
  - **AULA S75 Pro 2.4G Dongle** (`0x05AC:0x024F`)

## 2. Ordered Verification Sequence

1. **CI Build & Unit Tests:** Verify `gradle testDebugUnitTest assembleDebug` passes on GitHub Actions.
2. **HIDRAW Discovery:** Open `HIDRAW Inspector`, grant root (`su`), verify all `/sys/class/hidraw/hidraw*` nodes are discovered dynamically with correct `VID:PID`, `bInterfaceNumber`, `HID_NAME`, and `HID_PHYS`.
3. **Report Descriptor Parsing:** Verify sysfs `report_descriptor` parses cleanly for all V9 Pro+ (`#0, #1, #2`) and S75 Pro (`#0, #1, #2, #4`) interfaces.
4. **Open / Close Lifecycle:** Open and close `/dev/hidrawN` handles without crashing or leaking file descriptors.
5. **Read-Only Feature Reports (V9 Pro+ Interface #2):** Test `Read 0x2A`, `Read 0x2B`, and `Read 0x14` (`HIDIOCGFEATURE`). Record results.
6. **Input Preservation & Input Reports:** While S75 Pro (including Interface `#0` Keyboard) and V9 Pro+ handles are open, verify Android keyboard typing and mouse cursor movement continue working normally, and verify `inputreport` events arrive cleanly.
7. **Disconnect / Reconnect:** Unplug and replug devices; verify clean `-ENODEV` handling and re-enumeration (noting that `/dev/hidrawN` numbers may change).
8. **Official AULA Hub Website:** Open `Official AULA Hub`, verify `navigator.hid` is detected, select device via `requestDevice`, and test device communication end-to-end.

> [!NOTE]
> All hardware test steps above are **UNVERIFIED** until actually executed on the Galaxy Z Fold4.
