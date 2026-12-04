# Hardware Profile: AULA-S75-PRO-2.4G-DONGLE

**Device:** AULA S75 Pro (2.4GHz USB Dongle)  
**Test Host:** Samsung Galaxy Z Fold4 (Android 15) via USB-C OTG  
**Inspection Tool:** AULA Hub Android — Phase 1 USB Inspector (read-only)  
**Output Report Status:** **No device Output Reports or configuration commands have been sent.**

---

## 1. Confirmed Observations

### Device Identification
- **Device Label:** `2.4G Dongle`
- **VID:** `0x05AC`
- **PID:** `0x024F`
- **Provenance:** Observed in the USB Inspector Home Screen screenshot; device identity confirmed by the user. *(Note: The Device Detail screen did not independently verify these values in the captured evidence.)*

### Interface #3 (Captured Successfully)
- **USB Class:** `HID (0x03)`
- **Endpoint IN:** `0x85` — Transfer Type: `Interrupt`, Max Packet Size: `32` bytes
- **Endpoint OUT:** `0x05` — Transfer Type: `Interrupt`, Max Packet Size: `32` bytes
- **HID Report Descriptor Length:** `34` bytes
- **Parsed Structure:**
  - **Collection:** `Application` (`0x01`)
  - **Usage Page:** `0xFF60` (Vendor-Defined)
  - **Usage:** `0x0061`
  - **Input Report:** `Report ID = 0` (no Report ID item), `256 bits` / `32 bytes` (`Usage 0x62`, `Logical Min 0`, `Logical Max 255`, `Report Size 8`, `Report Count 32`, `Input (Data, Var, Abs)`)
  - **Output Report:** `Report ID = 0` (no Report ID item), `256 bits` / `32 bytes` (`Usage 0x63`, `Logical Min 0`, `Logical Max 255`, `Report Size 8`, `Report Count 32`, `Output (Data, Var, Abs)`)
  - **Feature Report:** None present in this descriptor

### Exact Raw HID Report Descriptor (34 bytes)
```text
06 60 FF 09 61 A1 01 09 62 15 00 26 FF 00 95 20 75 08 81 02 09 63 15 00 26 FF 00 95 20 75 08 91 02 C0
```

| Offset | Raw Bytes | HID 1.11 Item |
|---|---|---|
| `0x00` | `06 60 FF` | Global: Usage Page (`0xFF60`) |
| `0x03` | `09 61` | Local: Usage (`0x61`) |
| `0x05` | `A1 01` | Main: Collection (`Application`) |
| `0x07` | `09 62` | Local: Usage (`0x62`) |
| `0x09` | `15 00` | Global: Logical Minimum (`0`) |
| `0x0B` | `26 FF 00` | Global: Logical Maximum (`255`) |
| `0x0E` | `95 20` | Global: Report Count (`32`) |
| `0x10` | `75 08` | Global: Report Size (`8` bits) |
| `0x12` | `81 02` | Main: Input (`Data, Var, Abs`) |
| `0x14` | `09 63` | Local: Usage (`0x63`) |
| `0x16` | `15 00` | Global: Logical Minimum (`0`) |
| `0x18` | `26 FF 00` | Global: Logical Maximum (`255`) |
| `0x1B` | `95 20` | Global: Report Count (`32`) |
| `0x1D` | `75 08` | Global: Report Size (`8` bits) |
| `0x1F` | `91 02` | Main: Output (`Data, Var, Abs`) |
| `0x21` | `C0` | Main: End Collection |

---

## 2. Failed Inspection Attempts

- **Interface #0:** `GET_DESCRIPTOR` returned `-1`; `claimInterface(force=false)` failed.
- **Interface #1:** `GET_DESCRIPTOR` returned `-1`; `claimInterface(force=false)` failed.
- **Interface #2:** `GET_DESCRIPTOR` returned `-1`; `claimInterface(force=false)` failed.
- **Interface #4:** `GET_DESCRIPTOR` returned `-1`; `claimInterface(force=false)` failed.

> [!NOTE]
> These failures indicate that the Phase 1 non-destructive reader could not claim those interfaces or read them via `EP0` without detaching a driver. **Do not interpret these failures as proof that HID descriptors do not exist on interfaces #0, #1, #2, or #4.**

---

## 3. Inferences

- **Interface #3** exposes a dedicated vendor-defined HID collection (`Usage Page 0xFF60`, `Usage 0x0061`) with symmetric 32-byte Interrupt IN (`0x85`) and Interrupt OUT (`0x05`) endpoints, which is characteristic of a vendor configuration/telemetry channel separate from standard OS input interfaces.
- Interfaces `#0`, `#1`, `#2`, and `#4` could not be claimed with `force=false` likely because the Android kernel HID driver (or another system subsystem) is bound to them.

---

## 4. Unknown Information & Remaining Tests

- **Device Detail Verification & Strings:** Independent confirmation of `VID`/`PID` on the Device Detail screen and full `Manufacturer`/`Product` strings have not yet been recorded.
- **Interfaces #0, #1, #2, #4:** Class, subclass, protocol, endpoints, and descriptors remain uncaptured.
- **Wired USB Mode:** AULA S75 Pro wired USB-C profile has not been captured yet.
- **Protocol & WebHID Compatibility:** Whether `hub.aulacn.com` selects `Usage Page 0xFF60` / `Usage 0x0061` and what payload format it expects over `0x05` / `0x85` remains to be validated in Phase 3.
