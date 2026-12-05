# Device Profile Standard — AULA Hub Android

> **Purpose**: Define a strict, evidence-bounded standard for declaring AULA HID devices in AULA Hub Android without introducing model-specific hardcoding into `hidraw`, `RootHidService`, `WebHidBridge`, or generic UI screens.

---

## 1. Core Rule: Generic WebHID vs. Device Profiles

A device **does not need a `DeviceProfile`** to be discovered by `RootDaemonMain`, parsed by `HidReportDescriptorParser`, or exposed to WebHID by `WebHidBridge`.

A `DeviceProfile` exists strictly to provide:
1. Accurate human-readable identification in UI (`HomeScreen`, `HidrawInspectorScreen`, `HidrawDeviceDetailScreen`).
2. Protocol-family binding (`AULA_04`, `G5_FEATURE_520`, etc.) for local diagnostics and read-only probes.
3. Explicit, evidence-backed capability declarations so unsupported or unverified hardware operations are never guessed or executed blindly.

---

## 2. Required Profile Schema

Every registered `DeviceProfile` MUST provide all required fields below:

| Field | Type | Required | Description |
| :--- | :--- | :--- | :--- |
| `modelId` | `String` | Yes | Stable lowercase slug (`"v9_pro_plus"`, `"s75_pro"`, `"f75_ansi"`). |
| `displayName` | `String` | Yes | Canonical UI name (`"AULA V9 Pro+"`, `"AULA S75 Pro"`). |
| `deviceKind` | `Enum` | Yes | `KEYBOARD`, `MOUSE`, `DONGLE`, or `OTHER`. |
| `protocolFamily` | `ProtocolFamilyId` | Yes | Protocol driver binding (`GENERIC_WEBHID`, `AULA_04`, `G5_FEATURE_520`, `SONIX_SN32`, `UNKNOWN`). |
| `usbRules` | `List<UsbIdentityRule>` | Yes | One or more VID/PID + descriptor-shape rules (`usb`, `dongle_24g`, `bluetooth`). |
| `capabilities` | `List<CapabilityEntry>` | Yes | Explicit capability map with `VerificationLevel`. |
| `evidence` | `ProfileEvidence` | Yes | Traceable documentation/capture/source reference. |

### 2.1 `UsbIdentityRule` & `DescriptorShapeRule`
Matching MUST use **VID/PID + HID Report Descriptor shape** (`usagePage`, `usage`, expected report IDs and byte lengths).
- `interfaceNumberHint` MAY be recorded for UI display, **NEVER** as a mandatory selector (interface numbers can shift across firmware revisions or kernel configs).
- `/dev/hidrawN` paths MUST **NEVER** appear in a profile.

---

## 3. Protocol Family Registration

| `ProtocolFamilyId` | Wire Characteristics | Known Reference Models |
| :--- | :--- | :--- |
| `GENERIC_WEBHID` | Standard WebHID passthrough via `WebHidBridge` only; no local Android protocol probe | AULA V9 Pro+ (`0x320F:0x22BA`) |
| `AULA_04` | USB: 64B Feature Report (`0xFF13:0x0001`), optional Screen (`0xFF68:0x0061`); 2.4G Dongle: 32B Output + 32B Input (`0xFF60:0x0061`), `0x240` block transfers | S75 Pro (local + `AulaToolkit`), L99 (`AulaToolkit`), F108 Pro (`aula-studio` `device-driver-101` — `RELATED_PROTOCOL` / unverified) |
| `G5_FEATURE_520` | Wired: 520B Feature Report ID `0x06` (`512B` page + `8B` header); 2.4G Dongle: 20B Interrupt Output ID `0x13` (`AulaSofwareLinux`) or `0xFF00` Feature (`AulaToolkit`) | F75, F87, F99, H108 (`AulaToolkit` `g5kb`, `AulaSofwareLinux`, `aula-studio`) |
| `INCOTT_8K` | Usage Page `0xFF05`, 9-byte Feature Report ID `0x09` (`09 cmd sub ...`) | SC900 Pro (`AulaToolkit` `incott`) |
| `YXT_MOUSE` | 32-byte Output Report ID `0x0E` (`0e 20 <section> ...`) | SC390 (`AulaToolkit` `yxt`) |
| `SONIX_SN32` | Sonix SN32 vendor HID framing (`0x0C45` family) | Select F-series / Sonix boards (`keyboard-research` / `aula-studio`) |
| `UNKNOWN` | Discovered HIDRAW device with unmapped vendor protocol | Any newly plugged unknown device |

---

## 4. Capability Declaration Standard

Every capability MUST be declared with one of four states:

- `VERIFIED`: Executed and confirmed against physical hardware in AULA Hub Android (capture or log recorded in `docs/devices/`).
- `INFERRED`: Derived from HID Report Descriptor, official `hub.aulacn.com` JS, or upstream OSS driver (`AulaToolkit`, `AulaSofwareLinux`, `aula-studio`), not yet tested on physical hardware in this app.
- `UNSUPPORTED`: Confirmed not supported by the hardware or transport link (e.g., screen upload over 2.4G dongle).
- `UNKNOWN`: No evidence yet. UI MUST treat `UNKNOWN` as disabled for write operations.

### Standard Capability IDs
- `webhid_passthrough` — Exposed via `WebHidBridge` to `navigator.hid`
- `hub_aulacn_supported` — Confirmed accepted by `https://hub.aulacn.com`
- `read_only_probe` — Safe read-only identity / status / battery query
- `battery_read` — Battery percentage / charging status read
- `lighting_read` / `lighting_write` — RGB effect/brightness/speed/per-key read or write
- `keymap_read` / `keymap_write` — Key remapping / Fn layer read or write
- `macro_write` — Macro upload
- `screen_upload` — TFT/OLED screen image/GIF upload

---

## 5. Evidence & Validation Levels

Following the evidence-bounded approach in `Dahuum/aula-studio`:
1. **Level 1 — Descriptor Only**: `sysfs` `uevent` + `HIDIOCGRDESC` dump recorded in `docs/devices/<MODEL>.md`. Allows `GENERIC_WEBHID` profile + display labeling only.
2. **Level 2 — Upstream / Official Reference**: Cross-referenced with `AulaToolkit`, `AulaSofwareLinux`, `aula-studio`, or `hub.aulacn.com` JS. Allows `INFERRED` protocol family assignment.
3. **Level 3 — Android Physical Read-Only Verified**: Read-only probe tested on physical Android device (`RootHidService` + `/dev/hidrawN`) with zero errors and captured response hex. Promotes `read_only_probe` to `VERIFIED`.
4. **Level 4 — Android Physical Write Verified**: Mutating operations verified safely on physical hardware with rollback/read-back confirmation.

---

## 6. Rules for Adding a New Device Model

To add support for a new AULA device (e.g., L99, F75, F87, F99, SC900 Pro):

1. **Do NOT edit `hidraw` or `bridge` layers**:  
   `hidraw_jni.cpp`, `RootDaemonMain.kt`, `HidrawSysfsParser.kt`, `HidReportDescriptorParser.kt`, `RootHidService.kt`, `WebHidPolyfill.kt`, and `WebHidBridge.kt` MUST NOT be modified for a new model.
2. **Do NOT add model checks to `HidrawDeviceDetailScreen.kt`**:  
   UI must remain driven by `DeviceProfileRegistry` and `ProtocolProbeRegistry`.
3. **Capture & document first**:  
   Create `docs/devices/<MODEL>.md` with VID/PID, `sysfs` `usbProductName`, `HIDIOCGRDESC` parsed collections, and report sizes.
4. **Reuse an existing `ProtocolFamilyId` whenever possible**:  
   Only create a new `protocol/<family>` package if the wire framing genuinely differs from `AULA_04`, `G5_FEATURE_520`, and `SONIX_SN32`.
5. **Mark unverified capabilities `INFERRED` or `UNKNOWN`**:  
   Never mark a capability `VERIFIED` based on another model's capture or desktop OSS code alone.
6. **Add unit tests for descriptor matching**:  
   Add a descriptor-fixture test verifying `DeviceProfileRegistry` matches the new `DescriptorShapeRule` and rejects unrelated interfaces (e.g., standard keyboard/mouse boot interfaces).

---

## 7. Seed Profile Examples (Reference)

### AULA V9 Pro+ (Mouse)
- `modelId`: `"v9_pro_plus"`
- `protocolFamily`: `GENERIC_WEBHID`
- `usbRules`: `0x320F:0x22BA` (Keyboard + Vendor Reports / Vendor-Defined Reports)
- `capabilities`:
  - `webhid_passthrough`: `VERIFIED`
  - `hub_aulacn_supported`: `VERIFIED` (works via generic WebHID bridge)
  - `read_only_probe`: `UNKNOWN` (not needed for WebHID; no local protocol driver)

### AULA S75 Pro (Keyboard)
- `modelId`: `"s75_pro"`
- `protocolFamily`: `AULA_04`
- `usbRules`:
  - `usb`: `0x0C45:0x800A`, `usagePage=0xFF13`, `usage=0x0001`, `featureReport(id=0, bytes=64)`
  - `usb_screen`: `0x0C45:0x800A`, `usagePage=0xFF68`, `usage=0x0061`, `outputReport(id=0, bytes>=4096)`
  - `dongle_24g`: `0x05AC:0x024F` (and alt `0x0C45:0xFEFE`), `usagePage=0xFF60`, `usage=0x0061`, `inputReport(id=0, bytes=32)`, `outputReport(id=0, bytes=32)`
- `capabilities`:
  - `webhid_passthrough`: `VERIFIED` (Android exposes matching HIDRAW interfaces)
  - `hub_aulacn_supported`: `UNSUPPORTED` (`hub.aulacn.com` catalog rejects/drops S75 Pro; `Inferred` from site JS + `Physical-hardware verified` symptom)
  - `read_only_probe`: `VERIFIED` (USB Feature 0 & 2.4G Dongle `0x25` probe implemented and unit-tested; 2.4G capture documented in `docs/devices/AULA-S75-PRO-2.4G-DONGLE.md`)
