# Hardware Profile: AULA-V9-PRO-PLUS-USB

**Device:** AULA V9 Pro+ (USB Connection)  
**Test Host:** Samsung Galaxy Z Fold4 (Android 15) via USB-C OTG  
**Inspection Tool:** AULA Hub Android — Phase 1 USB Inspector (read-only)  
**Output Report Status:** **No device Output Reports or configuration commands have been sent.**

---

## 1. Confirmed Observations

- **VID:** `0x320F`
- **PID:** `0x22BA`
- **Total Interfaces:** `3` (`#0`, `#1`, `#2`)

---

## 2. Failed Inspection Attempts

- **Interface #0:** `GET_DESCRIPTOR` returned `-1`; `claimInterface(force=false)` failed (interface may be bound to the Android kernel HID driver).
- **Interface #1:** `GET_DESCRIPTOR` returned `-1`; `claimInterface(force=false)` failed (interface may be bound to the Android kernel HID driver).
- **Interface #2:** `GET_DESCRIPTOR` returned `-1`; `claimInterface(force=false)` failed (interface may be bound to the Android kernel HID driver).

> [!NOTE]
> **Do not interpret these failures as proof that HID descriptors do not exist on interfaces #0, #1, or #2.** They only indicate that `EP0 GET_DESCRIPTOR` returned `-1` and `claimInterface(force=false)` was denied under Phase 1's non-destructive safety rules.

---

## 3. Inferences

- Because all three interfaces failed `claimInterface(force=false)` on Android 15, the Android kernel HID driver is likely bound to all three interfaces (e.g., standard mouse/input or composite HID functions).
- Unlike the S75 Pro 2.4G dongle's Interface #3, no unowned vendor HID interface was accessible without `force=true` during this read-only capture.

---

## 4. Unknown Information & Remaining Tests

- **Interface Metadata:** Exact `interfaceClass`, `interfaceSubclass`, `interfaceProtocol`, and endpoint lists (`IN`/`OUT`, `maxPacketSize`, `interval`) for interfaces `#0`, `#1`, and `#2` were not recorded in this capture.
- **HID Report Descriptors:** Raw descriptor bytes, `Usage Page`, `Usage`, `Collection` hierarchy, `Report ID`s, and Input/Output/Feature report sizes are **UNKNOWN** for all three interfaces.
- **2.4GHz Dongle Mode:** AULA V9 Pro+ 2.4GHz USB receiver profile has not been captured yet.
- **Kernel Driver Detach Impact (Future Test):** In a controlled Phase 2/3 test, we must determine which of `#0`, `#1`, `#2` is the vendor configuration interface and whether temporarily claiming it (e.g., via `force=true` only on the non-boot interface) preserves normal mouse cursor operation.
