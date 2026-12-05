# Generic HID Architecture & Hardcoding Audit

> **Audit Scope**: `/storage/emulated/0/AULA-Hub` (`main` branch, commit `93e1ac675e959760c14cc6ebfa8de73049f1aabe`)  
> **Audit Policy**: Read-only inspection and architectural design. No production code, tests, or WebHID behavior was modified.  
> **Evidence Discipline**: Every finding is tagged as `Source-confirmed` (verified in repository source), `Physical-hardware verified` (observed on Samsung Galaxy Z Fold4 + physical hardware), `Inferred` (deduced from code/external sources), or `UNKNOWN` (cannot be concluded without physical capture/runtime test).

---

## 1. Executive Summary

1. **The core HIDRAW + WebHID transport pipeline is already generic.**  
   `hidraw_jni.cpp`, `RootDaemonMain.kt`, `HidReportDescriptorParser.kt`, `HidrawDeviceRegistry.kt`, `RootHidService.kt`, `WebHidPolyfill.kt`, and the WebHID device/report methods of `WebHidBridge.kt` contain **zero** model-specific VID/PID/protocol branching. Any USB or wireless HID device exposed as `/dev/hidraw*` by the Linux kernel is automatically enumerated, parsed from its raw HID Report Descriptor, and dynamically filtered/exposed to `navigator.hid`.
2. **Model-specific hardcoding is concentrated in three places:**
   - **Sysfs display labeling (`HidrawSysfsParser.kt`)**: `matchKnownProfileLabel()` embeds VID/PID/interface/usage checks for `AULA V9 Pro+` (`0x320F:0x22BA`) and `AULA S75 Pro` (`0x0C45:0x800A` USB, `0x05AC:0x024F` 2.4G Dongle) directly inside the `hidraw` parser layer.
   - **UI-to-model coupling (`HidrawDeviceDetailScreen.kt`)**: The generic device detail screen directly imports `com.aula.hub.s75pro.*` and renders S75 Pro-only probe buttons.
   - **S75 Pro protocol & selector (`s75pro/*`)**: `S75ProDeviceSelector`, `Aula04Protocol`, `S75ProTransportAdapter`, and `S75ProReadOnlyProbeRunner` implement S75 Pro (`Aula04`) specifics. Protocol constants inside `Aula04Protocol.kt` are legitimate for a protocol-family driver, whereas UI/selector coupling prevents reuse across other `Aula04` keyboards (e.g., L99, SC900 Pro, SC390, F75 in `livvaa/AulaToolkit`).
3. **Origin & website coupling (`WebHidBridge.kt`, `OfficialHubScreen.kt`, `WebViewDesktopConfig.kt`, `HomeScreen.kt`)**:  
   `WebHidBridge` and `OfficialHubScreen` restrict WebHID access to `https://hub.aulacn.com` (intentional origin security policy, though hardcoded as a single constant), and `OfficialHubScreen` / `WebViewDesktopConfig` embed site-specific console/layout workarounds.
4. **Why `hub.aulacn.com` rejects S75 Pro even when Android exposes it (`Inferred` from `hub.aulacn.com` JS bundle + `Source-confirmed` in Android):**  
   `WebHidBridge` returns all matching HIDRAW interfaces requested by `navigator.hid.requestDevice({ filters })`. However, `hub.aulacn.com`'s own frontend device catalog (`addDevice()`) checks `vId`, `pId`, and `entry.pName.includes(device.productName)` against its hardcoded allowlist. Models not in `hub.aulacn.com`'s allowlist (or whose USB product string / VID:PID pair is absent from that catalog) are silently dropped by the website after `requestDevice()` resolves.

---

## 2. Hardcoding Inventory

| File | Line(s) | Hardcoded Value | Purpose | Layer | Scope | Risk | Recommendation |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `app/src/main/java/com/aula/hub/hidraw/HidrawModels.kt` | 18 | `matchedProfileLabel: String? = null` | Carries a pre-matched model label inside the generic HIDRAW model | `hidraw` (Domain Model) | Local (`HidrawDeviceInfo`) | Low: couples generic sysfs model to profile matching | Replace with optional `profileMatch: DeviceProfileMatch?` resolved in a separate `profiles` layer, or keep UI-resolved |
| `app/src/main/java/com/aula/hub/hidraw/HidrawSysfsParser.kt` | 80–124 | `matchKnownProfileLabel(...)`: `0x320F:0x22BA` (V9 Pro+ IF 0/1/2), `0x05AC:0x024F` (S75 Pro 2.4G IF 0/1/2/3 `0xFF60:0x0061` / 4 / 5 `0xFF59`), `0x0C45:0x800A` (S75 Pro USB `0xFF13:0x0001`, `0xFF68:0x0061`, IF 0/1) | Assigns friendly display labels during sysfs parsing | `hidraw` (Sysfs Parser) | Local (`matchKnownProfileLabel`) | **Medium**: forces editing `hidraw` parser whenever adding any new AULA model; creates false assumption that `0x05AC:0x024F` or `0x0C45:0x800A` always means S75 Pro (shared dongle/MCU VID:PIDs exist across models) | Extract out of `hidraw` into a declarative `DeviceProfileRegistry` (`profiles` layer) with priority/confidence rules |
| `app/src/main/java/com/aula/hub/ui/HomeScreen.kt` | 86 | `"WebHID compatibility bridge for hub.aulacn.com"` | Explanatory card subtitle | `ui` | Cosmetic | Low | Reference configured hub host or generic WebHID wording |
| `app/src/main/java/com/aula/hub/ui/HomeScreen.kt` | 194 | `device.matchedProfileLabel ?: device.displayTitle` | Displays device title in Home card | `ui` | Cosmetic | Low | Resolve display label via `ProfileMatcher` / `UiDeviceFormatter` |
| `app/src/main/java/com/aula/hub/ui/HidrawInspectorScreen.kt` | 114 | `device.matchedProfileLabel ?: device.displayTitle` | Displays device title in Inspector card | `ui` | Cosmetic | Low | Resolve display label via `ProfileMatcher` / `UiDeviceFormatter` |
| `app/src/main/java/com/aula/hub/ui/HidrawDeviceDetailScreen.kt` | 47–49, 67–68, 160–253 | `S75ProDeviceSelector.isUsbConfigCandidate(device)`, `isDongleConfigCandidate(device)`, `S75ProReadOnlyProbeRunner` | Renders S75 Pro-specific Read-Only Probe UI inside generic device detail screen | `ui` ↔ `s75pro` | **Cross-layer UI coupling** | **High**: every new protocol family or model would add `if (isModelX)` branches into `HidrawDeviceDetailScreen` | Replace with a generic `DeviceProbeCapability` / `ProtocolProbeRegistry` interface queried by `HidrawDeviceDetailScreen` |
| `app/src/main/java/com/aula/hub/s75pro/S75ProTransportAdapter.kt` | 33–45 | `USB_VID = 0x0C45`, `USB_PID = 0x800A`, `USB_CONFIG_USAGE_PAGE = 0xFF13`, `USB_CONFIG_USAGE = 0x0001`, `USB_SCREEN_USAGE_PAGE = 0xFF68`, `USB_SCREEN_USAGE = 0x0061`, `DONGLE_VID = 0x05AC`, `DONGLE_PID = 0x024F`, `DONGLE_ALT_VID = 0x0C45`, `DONGLE_ALT_PID = 0xFEFE`, `DONGLE_CONFIG_USAGE_PAGE = 0xFF60`, `DONGLE_CONFIG_USAGE = 0x0061` | Identifies S75 Pro USB & 2.4G config/screen interfaces | `s75pro` (Selector) | `s75pro` + `HidrawDeviceDetailScreen` | **Medium**: encodes model-specific VID/PIDs inside Kotlin `object` instead of data-driven `DeviceProfile` | Move VID/PID/usage matching rules into declarative `DeviceProfile` definitions; keep `Aula04` transport generic |
| `app/src/main/java/com/aula/hub/s75pro/S75ProReadOnlyProbe.kt` | 49, 57, 137, 146 | Hardcoded `S75ProDeviceSelector` checks & S75 Pro error strings (`"Device does not match S75 Pro USB Config..."`) | Runs read-only probe for S75 Pro USB and 2.4G | `s75pro` | Local to `s75pro` | Medium: binds `Aula04` probe logic to S75 Pro name/selector | Parameterize probe runner by `ProtocolFamily` (`Aula04`) + `HidrawDeviceInfo` |
| `app/src/main/java/com/aula/hub/s75pro/Aula04Protocol.kt` | Protocol constants | `USB_REPORT_SIZE = 64`, `DONGLE_REPORT_SIZE = 32`, `BLOCK_SIZE = 0x240`, `UsbOp`, `DongleCmd`, checksum/framing | Encodes/decodes `Aula04` wire frames | `protocol/aula04` | Protocol family | **Appropriate** (protocol-family constants, not model hardcoding) | Rename/move to generic `protocol/aula04` package so L99, SC900 Pro, SC390, F75 (`Aula04`) can reuse it |
| `app/src/main/java/com/aula/hub/bridge/WebHidBridge.kt` | 128–129, 281 | `ALLOWED_ORIGINS = setOf("https://hub.aulacn.com")` | Restricts `@JavascriptInterface` WebHID calls to trusted origin | `bridge` | Security boundary | Low–Medium: intentional origin guard, but blocks local/custom WebHID test hosts unless configurable | Keep strict origin allowlist by default; externalize to an injected `WebHidOriginPolicy` |
| `app/src/main/java/com/aula/hub/ui/OfficialHubScreen.kt` | 113–118 | `OFFICIAL_HUB_URL = "https://hub.aulacn.com/"`, `OFFICIAL_HUB_ORIGIN = "https://hub.aulacn.com"`, `"ViewTransition failed"` suppression | Loads official AULA Hub website & suppresses harmless WebView transition error banner | `ui` | Hub WebView screen | Low: intentional site integration | Keep in `OfficialHubScreen` / `HubTargetConfig` |
| `app/src/main/java/com/aula/hub/ui/WebViewDesktopConfig.kt` | 75 | `"Cửa sổ quá nhỏ"`, `"窗口太小"`, `"too small"` | Detects viewport-too-small banner from `hub.aulacn.com` | `ui` | Hub WebView diagnostics | Low: site-specific diagnostic text | Isolate under `hub-site-compat` diagnostics |

### Explicitly Verified Clean (Zero Model/Protocol Hardcoding)
- `app/src/main/cpp/hidraw_jni.cpp` (`Source-confirmed`): Pure POSIX/Linux `hidraw` `open`, `close`, `write`, `poll`+`read`, `HIDIOCSFEATURE`, `HIDIOCGFEATURE`, `HIDIOCGRDESC`.
- `app/src/main/java/com/aula/hub/hidraw/RootDaemonMain.kt` (`Source-confirmed`): Scans `/sys/class/hidraw/hidraw*`, reads sysfs + `HIDIOCGRDESC`, serves binary IPC commands.
- `app/src/main/java/com/aula/hub/hidraw/HidReportDescriptorParser.kt` (`Source-confirmed`): Pure USB HID 1.11 report descriptor parser (`UsagePage`, `Usage`, `Collection`, `Input`/`Output`/`Feature` report sizes & IDs).
- `app/src/main/java/com/aula/hub/hidraw/HidrawDeviceRegistry.kt` (`Source-confirmed`): Generic `StateFlow<List<HidrawDeviceInfo>>`.
- `app/src/main/java/com/aula/hub/hidraw/RootHidService.kt` (`Source-confirmed`): Generic `RootHidTransport` implementation; `HidrawReportCodec.normalizeOutputReport()` pads short Output reports to `expectedBytes` generically using parsed descriptor lengths.
- `app/src/main/java/com/aula/hub/bridge/WebHidPolyfill.kt` (`Source-confirmed`): Generic `navigator.hid` JS polyfill (`getDevices`, `requestDevice`, `open`, `close`, `sendReport`, `sendFeatureReport`, `receiveFeatureReport`, `inputreport`, `connect`, `disconnect`).
- `app/src/main/java/com/aula/hub/bridge/WebHidBridge.kt` (`Source-confirmed`, lines 131–375): `matchesWebHidFilters()`, `resolveWebHidProductName()`, `deviceToJson()`, `sendReport()`, `sendFeatureReport()`, `receiveFeatureReport()` are all 100% generic across any HID device.

---

## 3. Runtime Call Paths

### 3.1 Generic WebHID Path (Official Website & Future Generic WebHID Clients)
```text
Official AULA Hub Website (https://hub.aulacn.com)
  └─ navigator.hid.requestDevice({ filters }) / getDevices()
       └─ WebHidPolyfill.kt (JS bridge call + Promise resolution)
            └─ WebHidBridge.kt
                 ├─ isOriginAllowed(url)  [checks ALLOWED_ORIGINS]
                 ├─ matchesWebHidFilters(device, filters)  [VID, PID, usagePage, usage]
                 ├─ deviceToJson(device)  [uses resolveWebHidProductName + parsedDescriptor]
                 └─ open / close / sendReport / sendFeatureReport / receiveFeatureReport
                      └─ RootHidService.kt (RootHidTransport + HidrawReportCodec)
                           └─ RootDaemonMain.kt (root su shell binary IPC over stdin/stdout)
                                └─ hidraw_jni.cpp (JNI -> Linux /dev/hidrawN + ioctl)
                                     └─ Linux Kernel hidraw + sysfs
```

### 3.2 S75 Pro Diagnostic Probe Path (Currently Coupled to UI)
```text
HidrawDeviceDetailScreen.kt
  ├─ S75ProDeviceSelector.isUsbConfigCandidate(device) / isDongleConfigCandidate(device)
  └─ S75ProReadOnlyProbeRunner.probeUsbConfig(...) / probeDongle24g(...)
       ├─ S75ProUsbFeatureTransport -> RootHidTransport.receiveFeatureReport(deviceId, 0, 64)
       └─ S75ProDongle24gTransport -> RootHidTransport.sendReport(...) + inputReports.first()
            └─ Aula04Protocol (frame construction & response parsing)
```

---

## 4. Layer-by-Layer Audit Findings

1. **Native JNI & Root Daemon (`hidraw_jni.cpp`, `RootDaemonMain.kt`)**:  
   Clean, minimal, and hardware-agnostic. No model logic exists here. Note that `RootDaemonMain` relies on `sysfs` `uevent` + `HIDIOCGRDESC`, which aligns with Linux `hidraw` kernel specifications.
2. **HIDRAW Sysfs & Descriptor Layer (`HidrawSysfsParser.kt`, `HidReportDescriptorParser.kt`, `RootHidService.kt`)**:  
   `HidReportDescriptorParser` and `RootHidService` are fully generic. **Defect**: `HidrawSysfsParser.matchKnownProfileLabel` mixes model-specific VID/PID labeling (`0x320F:0x22BA`, `0x05AC:0x024F`, `0x0C45:0x800A`) into the low-level sysfs parser. In multi-model ecosystems (confirmed by `AulaToolkit` and `AulaSofwareLinux`), VID/PIDs like `0x0C45:0x800A` or `0x05AC:0x024F` can be shared across multiple OEM/Sonix/Royuan-based keyboards or dongles; sysfs parsing must not claim a definitive model name solely from VID/PID when handshake/device-ID probing has not run.
3. **WebHID Polyfill & Bridge (`WebHidPolyfill.kt`, `WebHidBridge.kt`)**:  
   Clean separation. `WebHidBridge` uses `parsedDescriptor` collections and report definitions to expose `collections`, `reportId`, and report sizes dynamically to JS, and `resolveWebHidProductName()` falls back to `usbProductName` → `hidName` → `"HID Device VID:PID"`. Note: `sendReport` pads short Output reports via `HidrawReportCodec.normalizeOutputReport()`, which benefits all devices whose descriptor defines fixed-length Output reports (such as V9 Pro+ and 32B/64B AULA dongles).
4. **Protocol & Device Modules (`s75pro/*`)**:  
   `Aula04Protocol.kt` cleanly separates wire framing from Android transport, but `S75ProDeviceSelector` and `S75ProReadOnlyProbeRunner` bake `"S75 Pro"` identity into the protocol transport and UI instead of separating:
   - **Protocol Family** (`aula04`: 64B USB Feature + 32B 2.4G Interrupt I/O, block `0x240`, opcodes)
   - **Device Profile** (`s75pro`, `l99`, `sc900pro`, `sc390`, `f75`, etc.)
   - **Capability Probe** (read-only identification / battery / fw version)
5. **Compose UI (`HidrawDeviceDetailScreen.kt`, `OfficialHubScreen.kt`)**:  
   `HidrawDeviceDetailScreen` directly imports `com.aula.hub.s75pro.*`, breaking open/closed extensibility.

---

## 5. Compatibility Analysis (Key Questions Answered)

1. **Are `RootHidService` and `WebHidBridge` already generic for all HID devices?**  
   **Yes (`Source-confirmed`).** Neither `RootHidService` nor the device discovery/filter/report methods of `WebHidBridge` filter by VID, PID, or model name. Any `/dev/hidraw*` node readable by root with a valid HID report descriptor is exposed and operable.
2. **Does `HidReportDescriptorParser` depend on any specific model?**  
   **No (`Source-confirmed`).** It implements standard USB HID 1.11 item parsing (`Main`, `Global`, `Local` tags) with zero model constants.
3. **Is V9 Pro+ hardcoded anywhere? Why does it work with `hub.aulacn.com`?**  
   - **Hardcoding (`Source-confirmed`)**: V9 Pro+ has **zero** protocol, transport, WebHID bridge, or UI logic. Its only mention in `app/src/main` is 6 lines of display labeling in `HidrawSysfsParser.matchKnownProfileLabel()` (`0x320F:0x22BA`, lines 87–92).
   - **Why it works (`Source-confirmed` + `Inferred` from `hub.aulacn.com`)**: `hub.aulacn.com` includes `0x320F:0x22BA` in its own WebHID filter/catalog (`productName` matches), and V9 Pro+ uses standard WebHID `sendReport`/`sendFeatureReport`/input reports handled generically by `WebHidBridge` + `HidrawReportCodec`.
4. **Why does S75 Pro USB (`0x0C45:0x800A`, `0xFF13:0x0001`) or 2.4G Dongle (`0x05AC:0x024F`, `0xFF60:0x0061`) not work with `hub.aulacn.com` even when Android exposes it to WebHID?**  
   - On Android (`Source-confirmed`): `WebHidBridge.requestDevice()` matches filters dynamically, opens the `RootHidService` session when selected, and resolves the JS `Promise<HIDDevice[]>` with the `HIDDevice` JSON.
   - On `hub.aulacn.com` (`Inferred` from cached site bundle `aula_index.js`): The website's `addDevice()` validates incoming `HIDDevice` objects against a hardcoded catalog checking `vId`, `pId`, and `entry.pName.includes(device.productName)`. Because S75 Pro (`0x0C45:0x800A` / `0x05AC:0x024F`) is not accepted by that website catalog check (or fails productName/PID matching in `hub.aulacn.com`), the website discards the returned `HIDDevice` and continues showing "No device".
5. **What happens today if a completely unknown AULA keyboard/mouse (e.g., F75, F87, F99, L99, SC900 Pro, F2088, etc.) is plugged in?**  
   - `RootDaemonMain` + `HidReportDescriptorParser` **automatically discover and parse** all its `/dev/hidraw*` interfaces (`Source-confirmed`).
   - `HomeScreen` and `HidrawInspectorScreen` display `usbProductName` / `hidName` (without a `matchedProfileLabel`).
   - `WebHidBridge` **automatically exposes it** to `navigator.hid.requestDevice()` / `getDevices()` if the webpage's `filters` match its `vendorId`/`productId`/`usagePage`/`usage` (`Source-confirmed`).
   - `HidrawDeviceDetailScreen` shows its raw descriptor & report IDs, with **no protocol probe card** (unless a future generic probe registry matches its descriptor/VID:PID).
   - Whether `hub.aulacn.com` accepts it depends **entirely on `hub.aulacn.com`'s own device catalog** (`Inferred`; `UNKNOWN` per-model without testing each device against `hub.aulacn.com`).
6. **What conclusions are `UNKNOWN` without physical hardware?**  
   - Actual live response bytes, timing/pacing sensitivity (e.g., F99 Pro write pacing noted in `AulaSofwareLinux`), and exact `hub.aulacn.com` acceptance behavior for untested models (F75, F87, F99, H108, L99, SC900 Pro, SC390, F98, F2088).
   - Whether `hub.aulacn.com` updates its remote catalog dynamically over time.
7. **Which external architecture lessons apply directly?**  
   - **`livvaa/AulaToolkit`**: One protocol driver (`aula04Driver.ts`) serves multiple models (`s75pro`, `l99`, `sc900pro`, `sc390`, `f75`) via a shared `DeviceModel` metadata table (`usb` roles, `lightRange`, `layout`, `capabilities`) alongside sibling protocol drivers (`g5kbDriver`, `incottDriver`, `yxtDriver`).
   - **`yhuikzdtguioaert/AulaSofwareLinux`**: Candidate interface discovery (`src/device.rs`) inspects **report descriptor shape** (`519`-byte feature report or `19`-byte wireless output report) rather than hardcoding interface numbers, and identifies exact model via a **device password/identity read** mapped against declarative profiles (`assets/devices/*/device.ini`).
   - **`Dahuum/aula-studio`**: Strict crate separation (`aula-hid` transport, `aula-protocol` framing, `aula-models` declarative `models.json` with explicit `evidence` provenance, `aula-service` operations) with `#[serde(deny_unknown_fields)]` schema discipline.
   - **`Weeabo-Inc/keyboard-research`**: Sonix (`0x0C45`) and companion-bus firmware/descriptor analysis underscores why `0x0C45:0x800A` and `0x05AC:0x024F` must be matched by descriptor capabilities + protocol probe rather than assuming a single model name from VID:PID alone.
   - **Linux `hidraw` kernel docs**: `HIDIOCGRDESC` + `HIDIOCGFEATURE` / `HIDIOCSFEATURE` require report ID in byte 0 (`0` for unnumbered reports) and exact report lengths derived from the report descriptor—already respected by `hidraw_jni.cpp` and `HidrawReportCodec`.
