# Generic HID Foundation Implementation Plan — AULA Hub Android

> **Status**: DESIGN ONLY (No production code modified, no refactoring executed, no commit/push)  
> **Foundation References**:
> - `docs/audit/generic-hid-hardcoding-audit.md`
> - `docs/architecture/generic-hid-architecture-proposal.md`
> - `docs/architecture/device-profile-standard.md`
> - `docs/architecture/aula-protocol-family-matrix.md`
>
> **Core Principle**: **Reuse the existing Generic HID Core** (`hidraw_jni.cpp`, `RootDaemonMain`, `HidReportDescriptorParser`, `HidrawDeviceRegistry`, `RootHidService`, `WebHidPolyfill`, `WebHidBridge`). Do NOT rewrite `WebHidBridge` or Root HIDRAW.

---

## 1. Target Package Structure

```text
app/src/main/java/com/aula/hub/
├─ bridge/                       # UNCHANGED Generic WebHID layer (reuse as-is; optional origin policy injection)
│  ├─ WebHidBridge.kt
│  └─ WebHidPolyfill.kt
├─ core/
│  └─ AppState.kt                # Wires DeviceProfileRegistry & ProtocolRegistry (read-only DI)
├─ hidraw/                       # PURE Linux HIDRAW + sysfs + HID 1.11 descriptor layer (zero model hardcoding)
│  ├─ HidReportDescriptorParser.kt
│  ├─ HidrawDeviceRegistry.kt
│  ├─ HidrawModels.kt            # Remove model-specific matchedProfileLabel coupling in Phase 3
│  ├─ HidrawSysfsParser.kt       # Remove matchKnownProfileLabel() in Phase 3
│  ├─ RootDaemonMain.kt
│  ├─ RootDaemonProtocol.kt
│  ├─ RootDiagnostics.kt
│  ├─ RootHidService.kt
│  └─ RootLauncher.kt
├─ profiles/                     # NEW (Phase 1): Declarative model metadata & matching
│  ├─ ProfileModels.kt           # DeviceProfile, DeviceIdentity, DescriptorShapeRule, VerificationLevel, DeviceCapabilities
│  ├─ DeviceProfileMatcher.kt    # Multi-interface, descriptor-first, non-exclusive matching + confidence scoring
│  ├─ DeviceProfileRegistry.kt   # Registers built-in profiles + Generic HID fallback
│  └─ BuiltInDeviceProfiles.kt   # Seed profiles (V9 Pro+, S75 Pro; future L99/F75/...)
├─ protocol/                     # NEW (Phase 2): Protocol-family abstraction & registry
│  ├─ ProtocolModels.kt          # ProtocolResolution, ProtocolTransportRequirements, ProtocolEvidence, ProtocolFamilyId
│  ├─ ProtocolFamilyDriver.kt    # Driver interface (read-only probe + optional capability execution)
│  ├─ ProtocolMatcher.kt         # Matches HidrawDeviceInfo -> ProtocolResolution (never VID/PID alone)
│  ├─ ProtocolRegistry.kt        # Registers families: Aula04, G5KB, Incott, YXT, GenericHid
│  ├─ aula04/                    # NEW / Generalized from s75pro (Phase 3)
│  │  ├─ Aula04Protocol.kt       # Moved/aliased from s75pro/Aula04Protocol.kt
│  │  ├─ Aula04TransportAdapter.kt
│  │  └─ Aula04ProbeDriver.kt
│  ├─ g5kb/                      # Stub/Read-only matcher only until physical Android capture
│  ├─ incott/                    # Stub/Read-only matcher only until physical Android capture
│  └─ yxt/                       # Stub/Read-only matcher only until physical Android capture
├─ s75pro/                       # Transitional wrapper/bridge during Phase 2-3; removed only after full test parity
└─ ui/
   ├─ HomeScreen.kt              # Resolves display title via DeviceProfileMatcher (fallback: displayTitle)
   ├─ HidrawInspectorScreen.kt   # Resolves display title via DeviceProfileMatcher (fallback: displayTitle)
   ├─ HidrawDeviceDetailScreen.kt# Queries ProtocolRegistry instead of importing com.aula.hub.s75pro.*
   └─ OfficialHubScreen.kt       # Unchanged WebHID host
```

---

## 2. Dependency Graph

```mermaid
flowchart TD
    UI["ui (Home, Inspector, Detail, OfficialHub)"] --> PROFILES["profiles (DeviceProfileRegistry / Matcher)"]
    UI --> PROTOCOL["protocol (ProtocolRegistry / ProtocolMatcher)"]
    UI --> BRIDGE["bridge (WebHidBridge / WebHidPolyfill)"]
    UI --> HIDRAW["hidraw (HidrawDeviceRegistry / RootHidService)"]

    PROTOCOL --> HIDRAW
    PROTOCOL -. "optional profile enrichment" .-> PROFILES
    PROFILES --> HIDRAW
    BRIDGE --> HIDRAW
    HIDRAW --> DAEMON["RootDaemonMain -> JNI hidraw_jni.cpp -> Linux /dev/hidraw*"]
```

> **Dependency Invariants**:
> - `hidraw` MUST NEVER depend on `profiles`, `protocol`, or `bridge`.
> - `bridge` MUST NEVER depend on `profiles` or `protocol`.
> - `protocol` MUST NOT hardcode a single `DeviceProfile`; one `ProtocolFamilyDriver` serves `0..N` profiles.

---

## 3. Kotlin Interfaces & Data Classes

### 3.1 Phase 1 — Device Profile Registry (`com.aula.hub.profiles`)

```kotlin
package com.aula.hub.profiles

import com.aula.hub.hidraw.HidrawDeviceInfo

enum class VerificationLevel {
    VERIFIED,       // Confirmed on physical Android hardware with captured frames
    INFERRED,       // Derived from OSS driver / HID descriptor / official JS
    UNSUPPORTED,    // Confirmed unsupported on this link/model
    UNKNOWN         // Not yet observed; write operations forbidden
}

enum class ProfileMatchConfidence {
    EXACT,          // VID + PID + DescriptorShape + (optional productName/identity hint)
    PROBABLE,       // VID + PID + DescriptorShape (shared VID/PID e.g. 0C45:800A or 05AC:024F)
    GENERIC_ONLY    // Unknown device -> registered as Generic HID
}

enum class TransportLinkRole {
    USB_WIRED,
    DONGLE_24G,
    BLUETOOTH_HID,
    UNKNOWN
}

data class DescriptorShapeRule(
    val usagePage: Int,
    val usage: Int? = null,
    val featureReportId: Int? = null,
    val featureReportBytes: Int? = null,
    val minFeatureReportBytes: Int? = null,
    val outputReportId: Int? = null,
    val outputReportBytes: Int? = null,
    val minOutputReportBytes: Int? = null,
    val inputReportId: Int? = null,
    val inputReportBytes: Int? = null
)

data class DeviceIdentity(
    val vendorId: Int,
    val productId: Int,
    val linkRole: TransportLinkRole,
    val interfaceRoleLabel: String,          // e.g. "Config 0xFF13", "Screen 0xFF68", "Keyboard"
    val descriptorShape: DescriptorShapeRule?,
    val interfaceNumberHint: Int? = null,    // Informational only; NEVER primary selector
    val productNamePattern: Regex? = null    // Optional hint; NEVER sole matcher
)

data class DeviceCapabilities(
    val webHidPassthrough: VerificationLevel = VerificationLevel.VERIFIED,
    val readOnlyProbe: VerificationLevel = VerificationLevel.UNKNOWN,
    val batteryRead: VerificationLevel = VerificationLevel.UNKNOWN,
    val lightingRead: VerificationLevel = VerificationLevel.UNKNOWN,
    val lightingWrite: VerificationLevel = VerificationLevel.UNKNOWN,
    val keymapWrite: VerificationLevel = VerificationLevel.UNKNOWN,
    val screenUpload: VerificationLevel = VerificationLevel.UNKNOWN
)

data class DeviceProfile(
    val profileId: String,                   // e.g. "aula_s75_pro", "aula_v9_pro_plus"
    val displayName: String,
    val protocolFamilyId: String,            // "aula04", "g5kb", "incott", "yxt", "generic_hid"
    val identities: List<DeviceIdentity>,
    val capabilities: DeviceCapabilities,
    val evidenceRef: String
)

data class DeviceProfileMatch(
    val profile: DeviceProfile?,             // null when GENERIC_ONLY
    val matchedIdentity: DeviceIdentity?,
    val confidence: ProfileMatchConfidence,
    val displayLabel: String                 // Always non-empty; falls back to device.displayTitle
)

interface DeviceProfileMatcher {
    fun match(device: HidrawDeviceInfo): List<DeviceProfileMatch>
    fun bestMatch(device: HidrawDeviceInfo): DeviceProfileMatch
}

interface DeviceProfileRegistry {
    fun allProfiles(): List<DeviceProfile>
    fun findById(profileId: String): DeviceProfile?
    fun resolveForDevice(device: HidrawDeviceInfo): DeviceProfileMatch
    fun resolveAllCandidates(device: HidrawDeviceInfo): List<DeviceProfileMatch>
}
```

### 3.2 Phase 2 — Protocol Registry (`com.aula.hub.protocol`)

```kotlin
package com.aula.hub.protocol

import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import com.aula.hub.profiles.TransportLinkRole
import com.aula.hub.profiles.VerificationLevel

enum class ProtocolFamilyId(val id: String) {
    AULA_04("aula04"),
    G5KB("g5kb"),
    INCOTT("incott"),
    YXT("yxt"),
    GENERIC_HID("generic_hid")
}

data class ProtocolTransportRequirements(
    val linkRole: TransportLinkRole,
    val usagePage: Int,
    val usage: Int? = null,
    val featureReportId: Int? = null,
    val exactFeatureBytes: Int? = null,
    val inputReportId: Int? = null,
    val exactInputBytes: Int? = null,
    val outputReportId: Int? = null,
    val exactOutputBytes: Int? = null
)

data class ProtocolEvidence(
    val level: VerificationLevel,
    val sourceRefs: List<String>,
    val allowReadOnlyProbe: Boolean,
    val allowConfigWrites: Boolean = false   // Must stay false until physical hardware verified
)

enum class ProtocolMatchDecision {
    MATCHED_READ_ONLY,      // Descriptor + capabilities satisfied; safe for read-only probe
    MATCHED_WITH_CONFIG,    // Explicitly verified for config writes (future)
    REJECTED_LOW_EVIDENCE,  // VID/PID seen but descriptor/evidence insufficient -> fallback Generic HID
    GENERIC_HID_ONLY        // No vendor protocol driver needed/available
}

data class ProtocolResolution(
    val familyId: ProtocolFamilyId,
    val decision: ProtocolMatchDecision,
    val driver: ProtocolFamilyDriver?,
    val matchedRequirement: ProtocolTransportRequirements?,
    val evidence: ProtocolEvidence,
    val reason: String
)

data class ProtocolProbeOutput(
    val familyId: ProtocolFamilyId,
    val linkRole: TransportLinkRole,
    val status: String,     // "SUCCESS", "TIMEOUT", "RUNNING", "TRANSPORT_ERROR", "UNSUPPORTED"
    val identityHex: String? = null,
    val rawHex: String? = null,
    val summary: String
)

interface ProtocolFamilyDriver {
    val familyId: ProtocolFamilyId
    val displayName: String
    val transportRequirements: List<ProtocolTransportRequirements>
    val evidence: ProtocolEvidence

    /** Must inspect parsedDescriptor + capabilities; MUST NOT return true on VID/PID alone. */
    fun supports(device: HidrawDeviceInfo): Boolean

    /** Read-only probe only; must respect RootHidTransport session ownership. */
    suspend fun probeReadOnly(
        transport: RootHidTransport,
        device: HidrawDeviceInfo
    ): ProtocolProbeOutput
}

interface ProtocolMatcher {
    fun resolve(device: HidrawDeviceInfo): ProtocolResolution
}

interface ProtocolRegistry {
    fun register(driver: ProtocolFamilyDriver)
    fun allDrivers(): List<ProtocolFamilyDriver>
    fun resolve(device: HidrawDeviceInfo): ProtocolResolution
}
```

---

## 4. Runtime Sequence Diagrams

### 4.1 Discovery, Profile Resolution & Protocol Resolution
```mermaid
sequenceDiagram
    participant K as Linux /dev/hidrawN
    participant D as RootDaemonMain + HidReportDescriptorParser
    participant R as HidrawDeviceRegistry
    participant PM as DeviceProfileRegistry
    participant PR as ProtocolRegistry
    participant UI as HidrawDeviceDetailScreen

    K->>D: sysfs uevent + HIDIOCGRDESC
    D->>R: HidrawDeviceInfo (pure sysfs + ParsedHidDescriptor)
    UI->>R: observe devices
    UI->>PM: resolveForDevice(device)
    alt Matched descriptor + VID/PID
        PM-->>UI: DeviceProfileMatch(EXACT/PROBABLE, label)
    else Unknown device
        PM-->>UI: DeviceProfileMatch(GENERIC_ONLY, device.displayTitle)
    end
    UI->>PR: resolve(device)
    alt Descriptor & Evidence sufficient
        PR-->>UI: ProtocolResolution(MATCHED_READ_ONLY, Aula04ProbeDriver)
    else Insufficient evidence or unknown protocol
        PR-->>UI: ProtocolResolution(GENERIC_HID_ONLY / REJECTED_LOW_EVIDENCE, driver=null)
    end
```

### 4.2 WebHID Passthrough (Reused Unchanged for V9 Pro+ & Generic Devices)
```mermaid
sequenceDiagram
    participant Web as Official Hub / WebHID Frontend
    participant JS as WebHidPolyfill.kt
    participant Br as WebHidBridge.kt
    participant R as HidrawDeviceRegistry
    participant Svc as RootHidService

    Web->>JS: navigator.hid.requestDevice({ filters })
    JS->>Br: requestDevice(filtersJson)
    Br->>R: filter devices by VID/PID/usagePage/usage (no profile check)
    Br-->>Web: HIDDevice JSON (real VID/PID/productName/collections)
    Web->>Br: sendReport / sendFeatureReport / receiveFeatureReport
    Br->>Svc: RootHidTransport I/O (generic report padding)
    Svc-->>Web: InputReport / FeatureReport bytes
```

---

## 5. Migration Strategy (Phase 3 — Zero Regression)

**Golden Rule**: Never delete or break an existing implementation before replacement unit tests pass.

1. **`HidrawSysfsParser` (`hidraw/HidrawSysfsParser.kt`)**:
   - **Step 3.1**: Create `DeviceProfileRegistry` + `BuiltInDeviceProfiles` with the exact V9 Pro+ (`0x320F:0x22BA`) and S75 Pro (`0x0C45:0x800A`, `0x05AC:0x024F`) rules.
   - **Step 3.2**: Switch `HomeScreen`, `HidrawInspectorScreen`, and `HidrawDeviceDetailScreen` to resolve display labels via `DeviceProfileRegistry.resolveForDevice(device).displayLabel` instead of `device.matchedProfileLabel`.
   - **Step 3.3**: Remove `matchKnownProfileLabel()` from `HidrawSysfsParser.kt` and deprecate/remove `matchedProfileLabel` from `HidrawModels.kt`, updating `HidrawSysfsParserTest.kt`.
2. **`S75ProDeviceSelector` (`s75pro/S75ProTransportAdapter.kt`)**:
   - Keep `S75ProDeviceSelector` intact while `Aula04ProtocolMatcher` / `DescriptorShapeRule` unit tests are added and verified to match the exact same `0xFF13:0x0001` (64B Feature) and `0xFF60:0x0061` (32B I/O) descriptors.
   - Delegate `S75ProDeviceSelector` methods to the new `Aula04` matcher before eventual removal.
3. **`S75ProTransportAdapter` (`s75pro/S75ProTransportAdapter.kt`)**:
   - Extract `Aula04UsbFeatureTransport` and `Aula04Dongle24gTransport` into `com.aula.hub.protocol.aula04` (parameterized by `HidrawDeviceInfo`, zero S75 Pro name assumptions).
   - Keep `S75ProTransportAdapterTest.kt` running against both aliases until parity is 100% verified.
4. **`S75ProReadOnlyProbe` (`s75pro/S75ProReadOnlyProbe.kt`)**:
   - Wrap the existing USB Feature 0 and 2.4G `0x25` read-only probe inside `Aula04ProbeDriver : ProtocolFamilyDriver`, preserving session ownership (`sessionOpenedByProbe` / `inFlightDeviceIds` concurrency guard) and exact timeout handling (`MutableSharedFlow` compatibility).
5. **`HidrawDeviceDetailScreen` (`ui/HidrawDeviceDetailScreen.kt`)**:
   - Replace direct `S75ProDeviceSelector` / `S75ProReadOnlyProbeRunner` calls with `ProtocolRegistry.resolve(device)`.
   - Render the Read-Only Probe card dynamically whenever `resolution.decision == MATCHED_READ_ONLY && resolution.driver != null`.
6. **`WebHidBridge` & `WebHidPolyfill` (`bridge/*`)**:
   - **Do NOT rewrite.** Keep `requestDevice`, `getDevices`, `open`, `close`, `sendReport`, `sendFeatureReport`, `receiveFeatureReport`, `deviceToJson`, and `matchesWebHidFilters` completely untouched.
   - Only externalize `ALLOWED_ORIGINS` into an injectable `WebHidOriginPolicy` when needed for alternative WebHID frontends.
7. **`V9 Pro+` Compatibility**:
   - Verify via unit tests that `V9 Pro+` (`0x320F:0x22BA`) resolves to `DeviceProfileMatch` (`"AULA V9 Pro+"`) for UI display, resolves to `ProtocolResolution(GENERIC_HID_ONLY, driver=null)` in `ProtocolRegistry`, and routes identically through `WebHidBridge` + `RootHidService`.

---

## 6. Compatibility Requirements Checklist (Phase 4)

| Requirement | Enforcement Mechanism |
| :--- | :--- |
| V9 Pro+ works with Official Hub | `WebHidBridge` + `HidrawReportCodec` untouched; `DeviceProfileRegistry` preserves display label |
| S75 Pro enumerated via Generic HID | `RootDaemonMain` + `HidrawDeviceRegistry` enumerate all `/dev/hidraw*` without profile filter |
| S75 Pro USB vs 2.4G separated by capability | `DescriptorShapeRule`: USB (`0xFF13:0x0001`, 64B Feature) vs 2.4G (`0xFF60:0x0061`, 32B In/Out) |
| Unknown AULA device shown in HIDRAW Inspector | `DeviceProfileRegistry` returns `GENERIC_ONLY` with `device.displayTitle` |
| Unknown protocol never sends config reports | `ProtocolMatcher` returns `GENERIC_HID_ONLY` / `REJECTED_LOW_EVIDENCE` (`allowConfigWrites = false`) |
| No VID/PID/`productName` spoofing | `WebHidBridge.deviceToJson()` reads raw `HidrawDeviceInfo` fields only |
| No Android USB Host fallback | `RootHidService` (`su` + `hidraw_jni.cpp`) remains sole transport |

---

## 7. Test Strategy & Matrix (Phase 5)

| Test Scenario | Target Test File | What Is Verified |
| :--- | :--- | :--- |
| Unknown HID device discovery | `HidrawSysfsParserTest.kt` + `DeviceProfileRegistryTest.kt` | Pure sysfs parse succeeds with zero profile match; `DeviceProfileRegistry` returns `GENERIC_ONLY` |
| Multi-interface device | `DeviceProfileRegistryTest.kt` | Device with IF #0 (Keyboard), IF #1 (Mouse), IF #3 (`0xFF60`) resolves distinct interface roles without hardcoding IF #3 |
| Multiple identical devices | `HidrawDeviceRegistryTest.kt` + `WebHidBridgeTest.kt` | Two devices with same VID/PID keep distinct `deviceId` / `nodePath` |
| Descriptor-based interface selection | `ProtocolMatcherTest.kt` | Selects `Aula04` only when `0xFF13`+64B Feature or `0xFF60`+32B I/O exists; rejects boot keyboard interface with same VID/PID |
| Profile matching confidence | `DeviceProfileMatcherTest.kt` | `EXACT` vs `PROBABLE` (shared `0C45:800A` / `05AC:024F`) vs `GENERIC_ONLY` |
| Protocol resolution & rejection | `ProtocolRegistryTest.kt` | `G5KB` / `Incott` / `YXT` / `Aula04` matched by descriptor; VID/PID-only match returns `REJECTED_LOW_EVIDENCE` |
| Unknown protocol fallback | `ProtocolRegistryTest.kt` | Unknown descriptor returns `GENERIC_HID_ONLY`, `driver == null`, zero I/O sent |
| Device disconnect/reconnect | `RootHidServiceSessionTest.kt` / `WebHidBridgeTest.kt` | Unplug closes owned session cleanly; re-plug assigns live state |
| Session ownership & concurrency | `Aula04ProbeDriverTest.kt` (migrated from `S75ProReadOnlyProbeTest.kt`) | In-flight probe blocks concurrent probe (`RUNNING`), closes self-opened session on `TIMEOUT`/error |
| WebHID routing (`requestDevice`/`getDevices`/`open`/report) | `WebHidBridgeTest.kt` + `WebHidPolyfillTest.kt` | Unchanged generic routing, filter matching, real VID/PID/`productName` |
| Regression: V9 Pro+ & S75 Pro | `V9ProPlusCompatibilityTest.kt` + `Aula04ProtocolTest.kt` | V9 Pro+ WebHID passthrough + S75 Pro USB/2.4G probe byte parity |

---

## 8. Risks & Rollback Plan

| Risk | Impact | Mitigation & Rollback |
| :--- | :--- | :--- |
| Shared VID/PID (`0C45:800A`, `05AC:024F`) mislabels L99/F108 Pro as S75 Pro | Medium (UI label only) | Mark `PROBABLE` unless `productName` confirms; never enable writes from VID/PID alone |
| Breaking `S75ProReadOnlyProbeTest` concurrency/timeout semantics during move | High | Keep `s75pro/*` classes as thin wrappers delegating to `protocol/aula04/*` until new tests pass 100% |
| Accidentally altering `WebHidBridge` behavior for V9 Pro+ | High | Freeze `WebHidBridge` report/filter/JSON paths; only touch origin policy if explicitly required |
| **Rollback Plan** | Clean git revert per phase | Each phase is isolated by package (`profiles/`, then `protocol/`, then UI switch, then `s75pro/` cleanup); reverting any single phase restores prior behavior |

---

## 9. Definition of Done (Per Phase)

- **Phase 1 DoD**: `com.aula.hub.profiles` implemented and unit-tested; `HidrawSysfsParser` contains zero VID/PID model checks; `HomeScreen` / `HidrawInspectorScreen` display labels via `DeviceProfileRegistry`; unknown devices show as Generic HID.
- **Phase 2 DoD**: `com.aula.hub.protocol` implemented and unit-tested; `ProtocolRegistry` resolves `Aula04` via descriptor+evidence and rejects VID/PID-only or `UNKNOWN` protocols from config writes.
- **Phase 3 DoD**: `HidrawDeviceDetailScreen` uses `ProtocolRegistry` with zero imports from `com.aula.hub.s75pro.*`; `testDebugUnitTest` and `assembleDebug` pass with zero regressions.
- **Phase 4 DoD**: V9 Pro+ WebHID regression test and S75 Pro USB/2.4G read-only probe parity tests pass; no VID/PID/`productName` spoofing; no USB Host fallback.
- **Phase 5 DoD**: Full test matrix green across unit tests and CI (`testDebugUnitTest` + `assembleDebug`).

---

## 10. Expected File Changes Per Phase

### Phase 1 — Device Profile Registry
- **Create**:
  - `app/src/main/java/com/aula/hub/profiles/ProfileModels.kt`
  - `app/src/main/java/com/aula/hub/profiles/DeviceProfileMatcher.kt`
  - `app/src/main/java/com/aula/hub/profiles/DeviceProfileRegistry.kt`
  - `app/src/main/java/com/aula/hub/profiles/BuiltInDeviceProfiles.kt`
  - `app/src/test/java/com/aula/hub/profiles/DeviceProfileMatcherTest.kt`
  - `app/src/test/java/com/aula/hub/profiles/DeviceProfileRegistryTest.kt`
- **Modify**:
  - `app/src/main/java/com/aula/hub/core/AppState.kt` (expose `profileRegistry`)
  - `app/src/main/java/com/aula/hub/ui/HomeScreen.kt` (use `profileRegistry.resolveForDevice`)
  - `app/src/main/java/com/aula/hub/ui/HidrawInspectorScreen.kt` (use `profileRegistry.resolveForDevice`)
- **Delete**: None (keep `HidrawSysfsParser.matchKnownProfileLabel` until Phase 3 UI switch is verified).

### Phase 2 — Protocol Registry
- **Create**:
  - `app/src/main/java/com/aula/hub/protocol/ProtocolModels.kt`
  - `app/src/main/java/com/aula/hub/protocol/ProtocolFamilyDriver.kt`
  - `app/src/main/java/com/aula/hub/protocol/ProtocolMatcher.kt`
  - `app/src/main/java/com/aula/hub/protocol/ProtocolRegistry.kt`
  - `app/src/main/java/com/aula/hub/protocol/aula04/Aula04ProbeDriver.kt`
  - `app/src/test/java/com/aula/hub/protocol/ProtocolMatcherTest.kt`
  - `app/src/test/java/com/aula/hub/protocol/ProtocolRegistryTest.kt`
- **Modify**:
  - `app/src/main/java/com/aula/hub/core/AppState.kt` (expose `protocolRegistry`)
- **Delete**: None.

### Phase 3 — Migration & Cleanup
- **Create**:
  - `app/src/main/java/com/aula/hub/protocol/aula04/Aula04Protocol.kt` (generalized from `s75pro`)
  - `app/src/main/java/com/aula/hub/protocol/aula04/Aula04TransportAdapter.kt`
  - `app/src/test/java/com/aula/hub/protocol/aula04/Aula04ProtocolTest.kt`
  - `app/src/test/java/com/aula/hub/protocol/aula04/Aula04ProbeDriverTest.kt`
- **Modify**:
  - `app/src/main/java/com/aula/hub/hidraw/HidrawSysfsParser.kt` (remove `matchKnownProfileLabel()`)
  - `app/src/main/java/com/aula/hub/hidraw/HidrawModels.kt` (remove `matchedProfileLabel`)
  - `app/src/main/java/com/aula/hub/ui/HidrawDeviceDetailScreen.kt` (replace `s75pro` imports with `ProtocolRegistry` + `DeviceProfileRegistry`)
  - `app/src/test/java/com/aula/hub/hidraw/HidrawSysfsParserTest.kt` (update assertions for pure sysfs output)
- **Delete** (only after all Phase 3 replacement tests pass):
  - `app/src/main/java/com/aula/hub/s75pro/Aula04Protocol.kt`
  - `app/src/main/java/com/aula/hub/s75pro/S75ProTransportAdapter.kt`
  - `app/src/main/java/com/aula/hub/s75pro/S75ProReadOnlyProbe.kt`
  - `app/src/test/java/com/aula/hub/s75pro/Aula04ProtocolTest.kt`
  - `app/src/test/java/com/aula/hub/s75pro/S75ProTransportAdapterTest.kt`
  - `app/src/test/java/com/aula/hub/s75pro/S75ProReadOnlyProbeTest.kt`

### Phase 4 & Phase 5 — Compatibility Hardening & Regression Suite
- **Create**:
  - `app/src/test/java/com/aula/hub/profiles/V9ProPlusCompatibilityTest.kt`
- **Modify**:
  - `app/src/test/java/com/aula/hub/bridge/WebHidBridgeTest.kt` (add multi-device / unknown-device passthrough cases)
  - Optional: `app/src/main/java/com/aula/hub/bridge/WebHidBridge.kt` (only to inject `WebHidOriginPolicy`; core WebHID methods remain unchanged)
- **Delete**: None.
