# AULA Protocol Family Compatibility Matrix & Registry Design

> **Scope**: Evidence-based verification of AULA HID protocol families across open-source implementations (`livvaa/AulaToolkit`, `yhuikzdtguioaert/AulaSofwareLinux`, `Dahuum/aula-studio`, `Weeabo-Inc/keyboard-research`), the local `AULA-Hub` codebase, and `hub.aulacn.com` JS bundle metadata.  
> **Policy**: Research & architecture only. No production code modified, no hardware commands sent. Conclusions strictly follow the 5 allowed statuses: `SAME_PROTOCOL_VERIFIED`, `SAME_TRANSPORT_ONLY`, `RELATED_PROTOCOL`, `DIFFERENT_PROTOCOL`, `UNKNOWN`.

---

## 1. Protocol Families Verified from Source Code

### Family A: `Aula04` (`device-driver-101` / Sonix `0x0C45:0x800A` family)
- **Source Proof**:
  - `AULA-Hub`: `app/src/main/java/com/aula/hub/s75pro/Aula04Protocol.kt`, `S75ProTransportAdapter.kt`
  - `livvaa/AulaToolkit`: `src/shared/protocols/aula04.ts`, `src/main/hid/drivers/aula04Driver.ts`
  - `Dahuum/aula-studio`: `crates/aula-models/src/sonix.rs`
- **USB Transport**:
  - VID/PID: `0x0C45:0x800A` (plus optional screen interface on `0xFF68:0x0061`, `Output >= 4096B`).
  - Usage Page / Usage: `0xFF13:0x0001`.
  - Report: **64-byte Feature Report** (`reportId = 0`, `65` bytes with kernel ID byte).
  - Control Framing: `04 <op> <b2> 00 00 00 00 00 <count_lo> <count_hi>`; data packets `64B` ending with `0xAA 0x55`; typical sequence `BEGIN(0x18) -> op -> data(0x240 block) -> END(0x02) -> APPLY(0xF0)`.
  - Key Opcodes: `BEGIN=0x18`, `END=0x02`, `APPLY=0xF0`, `KEYMAP=0x11`, `LIGHT=0x13`, `MACRO=0x15`, `SETTINGS=0x17`, `MACRO_BEGIN=0x19`, `LIVE_LIGHT=0x20`, `USER_LIGHT=0x23`, `KEYMAP_FN=0x27`, `TIME=0x28`, `SCREEN=0x72`, `USER_LIGHT_READ=0xF5`.
- **2.4 GHz Dongle Transport**:
  - VID/PID: `0x05AC:0x024F` or `0x0C45:0xFEFE`.
  - Usage Page / Usage: `0xFF60:0x0061`.
  - Report: **32-byte Output Report + 32-byte Input Report** (`reportId = 0`).
  - Framing: `[cmd, len, seq, data[0..27], checksum]` where `checksum = sum(bytes[0..30]) & 0xFF`. Battery query cmd: `0x25`.

### Family B: `G5KB` / `g5-feature-520` (SinoWealth `BYCOMBO4` / `CDevG5KB`)
- **Source Proof**:
  - `livvaa/AulaToolkit`: `src/shared/protocols/g5kb.ts`, `src/main/hid/drivers/g5kbDriver.ts`
  - `yhuikzdtguioaert/AulaSofwareLinux`: `src/proto.rs`, `src/device.rs`, `src/hid.rs`, `assets/devices/*/device.ini`
  - `Dahuum/aula-studio`: `crates/aula-protocol/src/lib.rs`, `data/models.json`
- **USB Transport**:
  - VID/PID: `0x258A:0x010C` (Usage Page `0xFF00`).
  - Report: **520-byte Feature Report** (`reportId = 0x06`, `8B` header + `512B` payload: `06 <cmd> <param> 00 <packages> <index> <len_lo> <len_hi> <payload...>`).
  - Read convention: `cmd | 0x80` (`SET_MATRIX=0x03 / GET_MATRIX=0x83`, `SET_LED=0x04 / GET_LED=0x84`, `SET_RGB_TABLE=0x06 / GET_RGB_TABLE=0x86`, `GET_INFO=0x82` param `0x01` -> 6-byte model `Psd`, `GET_POWER=0x87` param `0x02`, `RESET=0x11`).
  - Signatures/Checksums: Config/palette `0x5A 0xA5` markers (`aula-studio/crates/aula-protocol/src/lib.rs`).
- **2.4 GHz Dongle Transport**:
  - VID/PID: `0x3554:0xFA09`.
  - Transport difference across OSS implementations:
    - `AulaSofwareLinux` (`src/proto.rs` `wireless` module): **20-byte Interrupt Output Report** on `reportId = 0x13` (`14B` data chunks, bit 6 set for reads e.g. `0x44`, `GET_IDENTITY=0x05`, `GET_BATTERY=0x4A`, byte 19 = `sum(bytes[0..18]) mod 256`).
    - `AulaToolkit` (`g5kbDriver.ts`): uses `0xFF00` Feature Report (`sendFeatureRaw`) on dongle or USB.

### Family C: `Incott` (PixArt 8K Wireless Mouse Platform)
- **Source Proof**: `livvaa/AulaToolkit`: `src/shared/protocols/incott.ts`, `src/shared/models/sc900.ts`, `src/main/hid/drivers/incottDriver.ts`.
- **Transport**: USB/Dongle (`093A:622C/522C`, `248A:5B4A/5B49`, `379A:0CF0/0CEF`), Usage Page `0xFF05`, **9-byte Feature Report** (`reportId = 0x09`: `09 <cmd> <sub> <args...>`). Queries use `cmd | 0x80` (`Q_VERSION=0x80`, `Q_STATUS=0x81`, `Q_IDENTITY=0x8F`, `SET_POLLING=0x0D`, `SET_DPI=0x0C`, `SET_DPI_CYCLE=0x0B`, `SET_SENSOR=0x0A`, `SET_TIMING=0x09`).

### Family D: `YXT` (Mouse 32B Output Protocol)
- **Source Proof**: `livvaa/AulaToolkit`: `src/shared/protocols/yxt.ts`, `src/shared/models/sc390.ts`.
- **Transport**: USB `32C2:0024` (iface 2; dongle `32C2:0027` noted in comment, unimplemented), **32-byte Output Report** (`reportId = 0x0E`: `0e 20 <section> ...`), response read on same interface.

### Family E: `V9 Pro+` (Generic WebHID / `0xFF1C:0x0092`)
- **Source Proof**: `AULA-Hub` (`HidrawSysfsParser.kt:87-92`) + `hub.aulacn.com` JS bundle (`vId: 0x320F, pId: 0x22BA` wireless / `0x22B7` wired, `usagePage: 0xFF1C, usage: 0x0092, deviceType: 2`).
- **Transport**: Exposed generically via `WebHidBridge` + `RootHidService`. No local Android protocol driver exists; internal command framing is `UNKNOWN` (passthrough to `hub.aulacn.com`).

---

## 2. Protocol Compatibility Matrix (10 Target Devices)

*Baseline comparison for "Compatibility vs S75 Pro (`Aula04`)" and intra-family compatibility:*

| Device | Protocol Family | Transport (VID:PID / Usage / Report) | Source Repository & File/Function Proof | Compatibility vs `Aula04` (`S75 Pro`) | Key Differences | Verification Status |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **S75 Pro** | `Aula04` | USB `0C45:800A` (`0xFF13:0x0001`, 64B Feature ID 0; Screen `0xFF68:0x0061` >=4096B Out); 2.4G `05AC:024F` / `0C45:FEFE` (`0xFF60:0x0061`, 32B Out/In ID 0) | `AULA-Hub` (`Aula04Protocol.kt`, `S75ProTransportAdapter.kt`); `AulaToolkit` (`s75pro.ts`, `aula04.ts`, `aula04Driver.ts`); `aula-studio` (`sonix.rs`) | **Baseline (`Aula04`)** | Reference model (`winLock=2, altF4=3, altTab=4`, 135x240 TFT) | **`SAME_PROTOCOL_VERIFIED`** (2.4G capture + USB/2.4G probe implemented; full write ops `INFERRED` from `AulaToolkit`) |
| **L99** | `Aula04` | USB `0C45:800A` (`0xFF13:0x0001`, 64B Feature ID 0); 2.4G `05AC:024F` (`0xFF60:0x0061`, 32B Out/In) | `AulaToolkit` (`src/shared/models/l99.ts` spreads `S75PRO`; `aula04Driver.ts`) | **`RELATED_PROTOCOL`** | Shares `Aula04` framing, **but** `settingsBytes` swaps `winLock=4, altTab=2`; `barModes=undefined`; 320x480 screen target differs (`screen` disabled in `AulaToolkit`); `verified: false` | `RELATED_PROTOCOL` (needs Android physical capture) |
| **SC900 Pro** | `Incott` (PixArt 8K) | `093A:622C/522C`, `248A:5B4A/5B49`, `379A:0CF0/0CEF` (`0xFF05`, 9B Feature ID `0x09`) | `AulaToolkit` (`sc900.ts`, `protocols/incott.ts`, `incottDriver.ts`) | **`DIFFERENT_PROTOCOL`** | Mouse protocol: 9B Feature ID `0x09`, opcodes `0x06..0x0D` / `0x80..0x8F` | **`DIFFERENT_PROTOCOL`** (`SAME_PROTOCOL_VERIFIED` within `Incott` family in `AulaToolkit`) |
| **SC390** | `YXT` | USB `32C2:0024` (iface 2, 32B Output ID `0x0E`); Dongle `32C2:0027` (unimplemented) | `AulaToolkit` (`sc390.ts`, `protocols/yxt.ts` `queryFrame`/`ratesFrame`) | **`DIFFERENT_PROTOCOL`** | Mouse protocol: 32B Output ID `0x0E` (`0e 20 <section>`), no Feature report | **`DIFFERENT_PROTOCOL`** (`verified: false` in `AulaToolkit`) |
| **F75** | `G5KB` (`g5-feature-520`) | USB `258A:010C` (`0xFF00`, 520B Feature ID `0x06`); 2.4G `3554:FA09` (20B Out ID `0x13` in `AulaSofwareLinux` / `0xFF00` in `AulaToolkit`), `Psd=[3,0,0,0,0,cd]` | `AulaToolkit` (`f75.ts`, `g5kb.ts`, `g5kbDriver.ts`); `AulaSofwareLinux` (`proto.rs`, `device.rs`, `f75-fr/device.ini`); `aula-studio` (`models.json`, `crates/aula-protocol/src/lib.rs`) | **`DIFFERENT_PROTOCOL`** | SinoWealth BYCOMBO4 (520B Feature ID `0x06` / 20B `0x13` wireless), **NOT `Aula04`** | **`DIFFERENT_PROTOCOL`** vs S75 Pro; **`SAME_PROTOCOL_VERIFIED`** within `G5KB` (wired F75) |
| **F75Max** | `UNKNOWN` | Not in `AulaToolkit`, `AulaSofwareLinux`, `aula-studio`, or `keyboard-research`. Mentioned only by name string `'AULA F75Max'` in `hub.aulacn.com` JS | `hub.aulacn.com` (`aula_index.js` string table only; no decoded VID/PID/commands) | **`UNKNOWN`** | No source evidence of VID/PID, descriptor, or command set | **`UNKNOWN`** (must NOT be grouped into `Aula04` or `G5KB` without capture) |
| **F87** | `G5KB` (`g5-feature-520`) | USB `258A:010C`, 2.4G `3554:FA09`, 520B Feature ID `0x06` / 20B Out ID `0x13`; `Psd=[3,0,0,0,0,8f]` (Pro: `...,1,0b`; Wired: `...,0,a9`) | `AulaSofwareLinux` (`f87-1`, `f87-pro-*` `device.ini`, `proto.rs`, `device.rs`); `aula-studio` (`models.json`) | **`DIFFERENT_PROTOCOL`** | Same `G5KB` commands as `F75`, distinct `Psd` & key matrix (`aula-studio`: `investigated_not_hardware_validated`) | **`SAME_PROTOCOL_VERIFIED`** with `F75` in `AulaSofwareLinux` source; **`DIFFERENT_PROTOCOL`** vs S75 Pro |
| **F99** | `G5KB` (`g5-feature-520`) | USB `258A:010C`, 2.4G `3554:FA09`, 520B Feature ID `0x06` / 20B Out ID `0x13`; `Psd=[3,0,0,0,0,a4]` (Pro: `...,1,58`; Wired: `...,0,9a`) | `AulaSofwareLinux` (`f99-1`, `f99-pro-*` `device.ini`, `device.rs:is_f99_pro()`, `proto.rs`) | **`DIFFERENT_PROTOCOL`** | Same `G5KB` commands as `F75`; **F99 Pro requires paced config writes** (`use_paced_config_writes()`) | **`SAME_PROTOCOL_VERIFIED`** with `F75` in `AulaSofwareLinux` source; **`DIFFERENT_PROTOCOL`** vs S75 Pro |
| **H108** | `G5KB` (`g5-feature-520`) | USB `258A:010C`, 2.4G `3554:FA09`, 520B Feature ID `0x06` / 20B Out ID `0x13`; `Psd=[3,0,0,0,3,7c]` | `AulaSofwareLinux` (`h108-1/device.ini`, `proto.rs`, `device.rs`); `aula-studio` (`models.json`) | **`DIFFERENT_PROTOCOL`** | Same `G5KB` commands as `F75`, distinct `Psd` & layout (`aula-studio`: `investigated_not_hardware_validated`) | **`SAME_PROTOCOL_VERIFIED`** with `F75` in `AulaSofwareLinux` source; **`DIFFERENT_PROTOCOL`** vs S75 Pro |
| **V9 Pro+** | `UNKNOWN` (WebHID passthrough) | `320F:22BA` (wireless) / `320F:22B7` (wired), `usagePage=0xFF1C, usage=0x0092` (`hub.aulacn.com` JS + `HidrawSysfsParser.kt:87-92`) | `AULA-Hub` (`HidrawSysfsParser.kt`); `hub.aulacn.com` (`aula_index.js`) | **`DIFFERENT_PROTOCOL`** | Mouse using `0xFF1C:0x0092`; works via generic `WebHidBridge` without Android protocol driver | **`UNKNOWN`** internal commands; **`VERIFIED`** generic WebHID passthrough |

---

## 3. Transport Matrix

| Protocol Family | Wired USB Transport | 2.4 GHz Dongle Transport | Bluetooth HID |
| :--- | :--- | :--- | :--- |
| **`Aula04`** | Feature Report ID `0`, `64B` (`0xFF13:0x0001`), optional Screen Output >= `4096B` (`0xFF68:0x0061`) | Output + Input Report ID `0`, `32B` (`0xFF60:0x0061`), checksum mod 256 | Not used by `Aula04` driver (HID keyboard only) |
| **`G5KB` (`g5-feature-520`)** | Feature Report ID `0x06`, `520B` (`8B` header + `512B` page, `0xFF00`) | `AulaSofwareLinux`: Interrupt Output ID `0x13`, `20B` (`14B` chunk + checksum); `AulaToolkit`: Feature on `0xFF00` | `is_aula_bluetooth()` (`0x3554:0xFA08` in `AulaSofwareLinux/src/hid.rs`) — config transport unverified |
| **`Incott`** | Feature Report ID `0x09`, `9B` (`0xFF05`) | Feature Report ID `0x09`, `9B` (`0xFF05`) | Not supported by `IncottDriver` |
| **`YXT`** | Output Report ID `0x0E`, `32B` (iface 2) | `32C2:0027` noted in `sc390.ts`, unverified/unsupported | Not supported by `YxtDriver` |
| **`V9 Pro+`** | `0x320F:0x22B7` (`0xFF1C:0x0092`) via generic WebHID | `0x320F:0x22BA` (`0xFF1C:0x0092`) via generic WebHID | `UNKNOWN` |

---

## 4. Protocol Registry Design (By Protocol Family, Not Model Name)

### 4.1 Resolution Pipeline
```text
HidrawDeviceInfo (from RootHidService / HidrawDeviceRegistry)
  │
  ├─► WebHidBridge (ALWAYS available, zero driver/profile dependency)
  │
  └─► ProtocolRegistry
        └─► ProtocolMatcher.match(device): List<ProtocolMatch>
              ├─ Evaluates: VID/PID hint + DescriptorShape (UsagePage, Usage, Report ID & Byte Length)
              ├─ Checks Confidence:
              │    - HIGH   : DescriptorShape + VID/PID + Read-Only Identity/Password Probe passes
              │    - MEDIUM : DescriptorShape + VID/PID match (no probe yet)
              │    - LOW    : VID/PID only (REJECTED for driver attach — e.g. 0C45:800A shared by S75 Pro, L99, F108 Pro, F98 Pro!)
              ▼
        ProtocolFamilyDriver (e.g., Aula04Driver, G5kbDriver, IncottDriver, YxtDriver)
              ├─ Handles link differences (USB Feature vs 2.4G Interrupt I/O)
              ├─ Executes optional read-only identity probe (e.g. G5KB 0x82/0x01 6-byte Psd; Incott 0x8F)
              ▼
        DeviceProfile (resolved from identity + productName + VID/PID; falls back to Generic Profile if ambiguous)
```

### 4.2 Key Design Rules
1. **Register by `ProtocolFamilyId`, not model name**: `ProtocolRegistry` holds `ProtocolFamilyDriver` implementations (`Aula04Driver`, future `G5kbDriver`, etc.).
2. **Descriptor + Capability Matching**: `ProtocolMatcher` requires exact report shape (e.g., `Aula04` USB requires `0xFF13:0x0001` AND `Feature(id=0, bytes=64)`; `G5KB` USB requires `0xFF00` AND `Feature(id=6, bytes=520)`).
3. **Firmware / Revision Disambiguation**:
   - `G5KB`: Read 6-byte `Psd` (`CMD 0x82, param 0x01`) to distinguish `F75` vs `F87` vs `F99` vs `F99 Pro` (apply write pacing) vs `H108`.
   - `Aula04`: Distinguish `S75 Pro` vs `L99` vs `F108 Pro` using `usbProductName` (over USB) or user/profile selection (over shared `05AC:024F` dongle, matching `AulaToolkit`'s `pickShared` pattern).
4. **Reject Low-Confidence Matches**: If descriptor shape does not match, or if a shared VID/PID (`0x0C45:0x800A`) cannot be disambiguated for mutating operations, `ProtocolMatcher` refuses write-capable driver attachment and restricts to **read-only probe** or **Generic WebHID passthrough**.
5. **Generic HID Access Always Preserved**: Failure to match any `ProtocolFamilyDriver` NEVER blocks `HidrawDeviceRegistry` or `WebHidBridge`.

---

## 5. Generic WebHID Layer Evaluation

1. **Can Android expose every HIDRAW device as a WebHID-compatible device?**  
   **Yes (`Source-confirmed`).** `RootDaemonMain.kt` + `HidrawSysfsParser.kt` + `HidReportDescriptorParser.kt` + `WebHidBridge.kt` enumerate all `/dev/hidraw*` nodes without VID/PID filtering.
2. **Can `collections` and report descriptors be built from the real HID Report Descriptor?**  
   **Yes (`Source-confirmed`).** `HidReportDescriptorParser.kt` parses `HIDIOCGRDESC` bytes into `HidCollectionInfo` (`usagePage`, `usage`, `type`, `inputReports`, `outputReports`, `featureReports`), and `WebHidBridge.deviceToJson()` serializes them directly into WebHID `HIDDevice.collections`.
3. **Where are website filters applied?**  
   **In `WebHidBridge.matchesWebHidFilters()` (`Source-confirmed`, `WebHidBridge.kt`).** When the webpage calls `navigator.hid.requestDevice({ filters })`, `WebHidBridge` matches `vendorId`, `productId`, `usagePage`, `usage` against live `HidrawDeviceInfo` without modifying or spoofing `productName`, `vendorId`, or `productId`.
4. **How can a model unsupported by `hub.aulacn.com` still be used via another compatible frontend?**  
   - Because `WebHidBridge` + `WebHidPolyfill` implement standard `navigator.hid` (`requestDevice`, `getDevices`, `open`, `close`, `sendReport`, `sendFeatureReport`, `receiveFeatureReport`, `inputreport`), **any** WebHID-compatible web app (e.g., an open-source WebHID configurator, a local bundled WebHID UI, or an updated `WebHidOriginPolicy` allowlist in debug/custom builds) can communicate with S75 Pro, F75, etc. **without changing `WebHidBridge` or faking VID/PID/productName**.
   - Keeping `ALLOWED_ORIGINS` (`WebHidOriginPolicy`) configurable rather than mixing model logic into `WebHidBridge` keeps the bridge 100% generic and honest.
5. **Can the WebHID API be preserved with zero model-specific logic in `WebHidBridge`?**  
   **Yes (`Source-confirmed`).** `WebHidBridge` already has zero model logic. Only origin policy (`ALLOWED_ORIGINS`) is site-specific.

---

## 6. Hardware Verification Backlog (`UNKNOWN` / Needs Physical Android Capture)

| Priority | Device | Link(s) | What Must Be Verified on Physical Hardware |
| :--- | :--- | :--- | :--- |
| 1 | **S75 Pro** | USB (`0C45:800A`) | Live `GET_FEATURE(0)` response bytes on `0xFF13:0x0001`; confirm `0xFF68:0x0061` screen descriptor |
| 2 | **L99** | USB & 2.4G (`0C45:800A`, `05AC:024F`) | Confirm `Aula04` `settingsBytes` (`winLock=4, altTab=2`) and screen upload target |
| 3 | **F75 / F87 / F99 / H108** | USB (`258A:010C`) & 2.4G (`3554:FA09`) | Confirm `520B` `HIDIOCGFEATURE(0x06)` `GET_INFO` `Psd` read on Android `hidraw`, plus 2.4G `0x13` (20B Out) vs `0xFF00` Feature |
| 4 | **F75Max** | USB & 2.4G | Capture VID/PID, `HIDIOCGRDESC`, and traffic to determine whether it is `G5KB`, `Aula04`, or a distinct protocol |
| 5 | **SC900 Pro / SC390** | USB & 2.4G | Capture `HIDIOCGRDESC` + read-only `Incott` (`0x8F`) / `YXT` (`0x0E 0x20 0x00`) responses on Android |
| 6 | **V9 Pro+** | USB (`320F:22B7`) & 2.4G (`320F:22BA`) | Capture `0xFF1C:0x0092` descriptor & WebHID traffic if local Android diagnostics are ever desired |

---

## 7. Recommended Implementation Order (Generic HID Core & Protocol Registry)

1. **Step 1 — Decouple `HidrawSysfsParser` (Zero Model Hardcoding in `hidraw`)**: Remove `matchKnownProfileLabel()` from `HidrawSysfsParser.kt`; keep `HidrawDeviceInfo` purely sysfs + `ParsedHidDescriptor`.
2. **Step 2 — Introduce `DeviceProfileRegistry` + `ProtocolMatcher` (`com.aula.hub.profiles`)**: Move V9 Pro+ and S75 Pro matching rules into declarative `DeviceProfile` data with `DescriptorShapeRule` and `VerificationLevel`.
3. **Step 3 — Introduce `ProtocolRegistry` & `ProtocolFamilyDriver` (`com.aula.hub.protocol`)**: Decouple `HidrawDeviceDetailScreen` from `com.aula.hub.s75pro.*` via `ProtocolProbeDriver` + `ProtocolRegistry`.
4. **Step 4 — Generalize `s75pro` → `protocol/aula04`**: Parameterize `Aula04UsbFeatureTransport` / `Aula04Dongle24gTransport` by `DeviceProfile`, keeping all existing S75 Pro unit tests green.
5. **Step 5 — Externalize `WebHidOriginPolicy`**: Inject trusted origin policy into `WebHidBridge` without touching generic WebHID device/report handling.
6. **Step 6 — Incremental Family Expansion**: Add `protocol/g5kb` (read-only `GET_INFO` `Psd` probe first) and `Incott` / `YXT` only as physical captures become available.
