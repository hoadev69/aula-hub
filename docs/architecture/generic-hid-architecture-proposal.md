# Generic HID Architecture Proposal — AULA Hub Android

> **Status**: Proposed Target Architecture (Design Only — No Code Modified)  
> **Transport Constraint**: Root Linux `hidraw` + `sysfs` (`RootHidService` / `RootDaemonMain` / `hidraw_jni.cpp`) remains the sole required hardware transport. Android `UsbManager` / USB Host fallback is explicitly out of scope.

---

## 1. Architectural Principles

1. **Transport Agnosticism**: `hidraw`, `RootDaemonMain`, `HidReportDescriptorParser`, `RootHidService`, `WebHidPolyfill`, and `WebHidBridge` MUST remain 100% free of device model names, VID/PID branches, and protocol opcodes.
2. **Protocol Family vs. Device Model Separation** (inspired by `AulaToolkit` & `aula-studio`):
   - A **Protocol Family** (e.g., `aula04`, `g5-feature-520`, `sonix-sn32`, `generic-webhid`) defines wire framing, report sizes, checksums, and read/write state machines.
   - A **Device Profile** declares model metadata, USB/dongle identities, descriptor shape signatures, and verified capabilities, referencing a `ProtocolFamilyId`.
3. **Descriptor-First Candidate Matching** (inspired by `AulaSofwareLinux` & `S75ProDeviceSelector`):  
   Never hardcode `/dev/hidrawN` paths or interface numbers as primary selectors. Match interfaces by **HID Report Descriptor shape** (`usagePage`, `usage`, `Input`/`Output`/`Feature` report IDs and byte lengths) combined with VID/PID hints.
4. **Evidence-Bounded Capabilities**:  
   Every declared capability carries an explicit verification status (`VERIFIED`, `INFERRED`, `UNSUPPORTED`, `UNKNOWN`). UI and probes only expose actions permitted by capability + verification policy.
5. **Non-Breaking WebHID Compatibility**:  
   The WebHID compatibility path (`OfficialHubScreen` ↔ `WebHidPolyfill` ↔ `WebHidBridge` ↔ `RootHidService`) continues to operate generically for any device accepted by a WebHID client, independently of whether a local Android `DeviceProfile` exists.

---

## 2. Target Layer Architecture

```text
+-----------------------------------------------------------------------+
| 6. Presentation / UI Layer (com.aula.hub.ui)                          |
|    - OfficialHubScreen (WebView + WebHID client host)                 |
|    - HomeScreen / HidrawInspectorScreen (generic device list)         |
|    - HidrawDeviceDetailScreen (queries ProtocolProbeRegistry)         |
+-----------------------------------+-----------------------------------+
                                    |
          +-------------------------+-------------------------+
          v                                                   v
+-----------------------------------+   +-------------------------------+
| 5. WebHID Layer                   |   | 4. Profile & Protocol Layer   |
|    (com.aula.hub.bridge)          |   |    (profiles + protocol/*)    |
|  - WebHidPolyfill.kt (JS)         |   |  - DeviceProfileRegistry      |
|  - WebHidBridge.kt (origin check, |   |  - ProfileMatcher (non-intrus.|
|    filter match, HIDDevice JSON,  |   |    display + candidate match) |
|    report forwarding)             |   |  - ProtocolProbeRegistry      |
|  - WebHidOriginPolicy             |   |  - protocol/aula04 (S75 Pro,  |
|                                   |   |    L99, SC900 Pro, F75, ...)  |
|                                   |   |  - protocol/g5 (future, etc.) |
+-----------------------------------+   +---------------+---------------+
          |                                             |
          +----------------------+----------------------+
                                 v
+-----------------------------------------------------------------------+
| 3. HIDRAW Transport & Registry (com.aula.hub.hidraw)                  |
|    - RootHidTransport / RootHidService (session lock, report codec)   |
|    - HidrawDeviceRegistry (StateFlow<List<HidrawDeviceInfo>>)         |
|    - HidReportDescriptorParser (USB HID 1.11 pure parser)             |
|    - HidrawSysfsParser (pure sysfs uevent & USB product strings ONLY) |
+-----------------------------------------------------------------------+
                                 |
                                 v
+-----------------------------------------------------------------------+
| 2. Root HID Daemon (RootDaemonMain.kt over su stdin/stdout IPC)       |
|    - Enumerates /sys/class/hidraw/hidraw*, reads HIDIOCGRDESC         |
+-----------------------------------------------------------------------+
                                 |
                                 v
+-----------------------------------------------------------------------+
| 1. Native JNI + Linux Kernel (hidraw_jni.cpp -> /dev/hidrawN + sysfs) |
+-----------------------------------------------------------------------+
```

---

## 3. Component Responsibilities & Lifecycles

### 3.1 Discovery Lifecycle (`hidraw` → `profiles`)
1. `RootDaemonMain` polls/watches `/sys/class/hidraw` and emits raw `HidrawDeviceInfo` (no `matchedProfileLabel` computed inside `HidrawSysfsParser`).
2. `HidReportDescriptorParser` parses `reportDescriptorBytes` into `ParsedHidDescriptor`.
3. `HidrawDeviceRegistry` stores the live list of `HidrawDeviceInfo`.
4. `DeviceProfileMatcher` (in `com.aula.hub.profiles`) computes `List<DeviceProfileMatch>` lazily for UI display and probe candidate selection, ranked by match specificity:
   - **Exact**: VID + PID + Descriptor Shape (+ optional runtime identity read if probed)
   - **Probable**: Descriptor Shape + known VID/PID family
   - **Generic Fallback**: `"HID Device (VID:PID)"` / `usbProductName`

### 3.2 WebHID Lifecycle (`OfficialHubScreen` ↔ `WebHidBridge` ↔ `RootHidService`)
1. `OfficialHubScreen` injects `WebHidPolyfill` at document start and attaches `WebHidBridge` with an injected `WebHidOriginPolicy` (defaulting to `https://hub.aulacn.com`).
2. When JS calls `navigator.hid.requestDevice({ filters })`:
   - `WebHidBridge` matches `HidrawDeviceRegistry.devices` against `filters` (`vendorId`, `productId`, `usagePage`, `usage`) — **zero profile dependency**.
   - User picks a device in the Android picker; `WebHidBridge` opens the device on `RootHidService` and resolves the JS `Promise` with `HIDDevice` JSON.
3. Input reports from `RootHidService.inputReports` flow through `WebHidBridge` to JS `inputreport` events; `sendReport` / `sendFeatureReport` / `receiveFeatureReport` delegate directly to `RootHidService`.
4. On WebView destroy or device unplug, `WebHidBridge` closes owned sessions.

### 3.3 Probe & Protocol Lifecycle (`ui` → `protocol`)
1. `HidrawDeviceDetailScreen` asks `ProtocolProbeRegistry.findProbesFor(device)` for matching read-only `ProtocolProbeDriver` instances.
2. When the user triggers a probe, the driver acquires a temporary `RootHidTransport` session (respecting in-flight session locks), executes a **read-only** handshake/status read, closes the session if it opened it, and returns a standardized `ProtocolProbeResult` (protocol family, link type, firmware/device ID if read, raw hex dump, status).

---

## 4. Proposed Core Kotlin Data Models

```kotlin
// package com.aula.hub.profiles

enum class ProtocolFamilyId {
    GENERIC_WEBHID,
    AULA_04,          // S75 Pro, L99, F108 Pro / F98 Pro family (Sonix / AulaToolkit aula04)
    G5_FEATURE_520,   // F75, F87, F99, H108 (SinoWealth BYCOMBO4 / g5kb)
    INCOTT_8K,        // SC900 Pro (PixArt 8K / incott)
    YXT_MOUSE,        // SC390 (yxt 0x0E 32B output)
    SONIX_SN32,       // Sonix-based AULA boards
    UNKNOWN
}

enum class VerificationLevel {
    VERIFIED,         // Confirmed on physical hardware with captured frames
    INFERRED,         // Derived from reference source / descriptor / official JS
    UNSUPPORTED,      // Known unsupported on this transport/model
    UNKNOWN           // Not yet tested or observed
}

data class DescriptorShapeRule(
    val usagePage: Int,
    val usage: Int? = null,
    val featureReportId: Int? = null,
    val featureReportBytes: Int? = null,
    val outputReportId: Int? = null,
    val outputReportBytes: Int? = null,
    val inputReportId: Int? = null,
    val inputReportBytes: Int? = null
)

data class UsbIdentityRule(
    val vendorId: Int,
    val productId: Int,
    val linkRole: String, // "usb", "dongle_24g", "bluetooth"
    val interfaceNumberHint: Int? = null, // informational only, never sole selector
    val descriptorShape: DescriptorShapeRule
)

data class CapabilityEntry(
    val capabilityId: String, // e.g. "read_only_probe", "battery_read", "lighting_read"
    val status: VerificationLevel,
    val notes: String? = null
)

data class DeviceProfile(
    val modelId: String,                // e.g. "s75_pro"
    val displayName: String,            // e.g. "AULA S75 Pro"
    val protocolFamily: ProtocolFamilyId,
    val usbRules: List<UsbIdentityRule>,
    val capabilities: List<CapabilityEntry>,
    val evidenceRef: String             // e.g. "docs/devices/AULA-S75-PRO-2.4G-DONGLE.md"
)

data class ProtocolProbeResult(
    val protocolFamily: ProtocolFamilyId,
    val linkRole: String,
    val status: String,                 // SUCCESS, TIMEOUT, TRANSPORT_ERROR, UNSUPPORTED
    val firmwareOrIdentity: String? = null,
    val rawHex: String? = null,
    val message: String
)

interface ProtocolProbeDriver {
    val protocolFamily: ProtocolFamilyId
    val displayTitle: String
    fun supports(device: HidrawDeviceInfo): Boolean
    suspend fun runReadOnlyProbe(
        transport: RootHidTransport,
        device: HidrawDeviceInfo
    ): ProtocolProbeResult
}
```

---

## 5. Hardcoding Policy

| Rule | Allowed Location | Forbidden Location |
| :--- | :--- | :--- |
| VID / PID / UsagePage / Usage matching | Declarative `DeviceProfile` definitions (`com.aula.hub.profiles`) | `hidraw_jni.cpp`, `RootDaemonMain.kt`, `HidrawSysfsParser.kt`, `HidReportDescriptorParser.kt`, `RootHidService.kt`, `WebHidBridge.kt`, `ui/*` |
| Protocol opcodes, report sizes, framing | `com.aula.hub.protocol.<family>` (e.g., `protocol/aula04`) | `hidraw/*`, `bridge/*`, `ui/*` |
| Friendly model display labels | `DeviceProfileRegistry` + UI formatter | `HidrawSysfsParser.kt`, `RootDaemonMain.kt` |
| Trusted WebHID origins | `WebHidOriginPolicy` config | Scattered string literals in multiple UI files |
| Hardcoded `/dev/hidrawN` paths | **Forbidden everywhere** (except unit tests with fake fixtures) | Entire production codebase |

---

## 6. Migration Roadmap (Phases 0–5)

- **Phase 0 — Guardrails & Baseline (Current)**:  
  Keep existing tests green (`S75ProReadOnlyProbeTest`, `S75ProTransportAdapterTest`, `WebHidBridge` tests). Freeze adding new model `when` branches to `HidrawSysfsParser`.
- **Phase 1 — Extract `DeviceProfileRegistry` from `HidrawSysfsParser`**:  
  Move `matchKnownProfileLabel` out of `HidrawSysfsParser.kt` into `com.aula.hub.profiles.DeviceProfileRegistry`. Make `HidrawSysfsParser` purely generic sysfs/USB-string parsing. Resolve display labels in UI via `DeviceProfileRegistry`.
- **Phase 2 — Introduce `ProtocolProbeDriver` & `ProtocolProbeRegistry`**:  
  Wrap existing `S75ProReadOnlyProbeRunner` behind `ProtocolProbeDriver` without changing its probe bytes or behavior. Update `HidrawDeviceDetailScreen` to query `ProtocolProbeRegistry` instead of importing `com.aula.hub.s75pro.*`.
- **Phase 3 — Generalize `s75pro` to `protocol/aula04`**:  
  Rename/refactor `S75ProUsbFeatureTransport` and `S75ProDongle24gTransport` into generic `Aula04UsbFeatureTransport` and `Aula04Dongle24gTransport` parameterized by `DeviceProfile` / `DescriptorShapeRule`. Keep `S75Pro` tests passing as the flagship `Aula04` profile.
- **Phase 4 — Externalize `WebHidOriginPolicy` & Diagnostic Hooks**:  
  Inject `WebHidOriginPolicy` into `WebHidBridge` so future local/diagnostic WebHID test pages can be opted in explicitly in debug builds without weakening release security (`https://hub.aulacn.com` only).
- **Phase 5 — Add Next Protocol Families & Profiles**:  
  Add declarative profiles for `AULA_04` siblings (`L99`), `G5_FEATURE_520` (`F75`, `F87`, `F99`, `H108`), `INCOTT_8K` (`SC900 Pro`), and `YXT_MOUSE` (`SC390`) following `docs/architecture/device-profile-standard.md` and `docs/architecture/aula-protocol-family-matrix.md`.
