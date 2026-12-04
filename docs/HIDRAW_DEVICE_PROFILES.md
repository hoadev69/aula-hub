# HIDRAW Device Profiles (Observed on Galaxy Z Fold4, Android 15)

> [!NOTE]
> `/dev/hidrawN` node paths recorded below are **snapshot observations** from initial testing and **must not** be treated as fixed across reconnects. Discovery always resolves nodes dynamically via `/sys/class/hidraw/`.

---

## 1. AULA V9 Pro+ (`VID:PID = 320F:22BA`)

| Interface # | Observed `hidraw` Node (Snapshot) | Function |
|---|---|---|
| `0` | `hidraw0` | Mouse |
| `1` | `hidraw1` | Keyboard + Vendor reports |
| `2` | `hidraw2` | Vendor-defined reports |

### Interface `#2` Declared Report IDs
- **Report ID `0x2A`:** Input, Output, Feature
- **Report ID `0x2B`:** Feature
- **Report ID `0x2C`:** Input
- **Report ID `0x2D`:** Input
- **Report ID `0x14`:** Feature

*(Hardware Feature/Input read verification via `RootHidService` is pending on-device testing.)*

---

## 2. AULA S75 Pro 2.4G Dongle (`VID:PID = 05AC:024F`)

| Interface # | Observed `hidraw` Node (Snapshot) | Function |
|---|---|---|
| `0` | `hidraw3` | Keyboard *(not skipped; concurrent HIDRAW access to be verified)* |
| `1` | `hidraw4` | Mouse |
| `2` | `hidraw5` | Consumer / Keyboard / System |
| `4` | `hidraw7` | Vendor-defined |

### Interface `#4` Descriptor Summary
- **Usage Page:** `0xFF59`
- **Usage:** `0x61`
- **Input Report:** `64 bytes` (no separate Report ID declared → `Report ID = 0`)
- **Output Report:** `64 bytes` (no separate Report ID declared → `Report ID = 0`)

*(Note: Earlier USB Host inspection in Phase 2 saw a 34-byte `0xFF60` descriptor on Interface `#3`; current Linux `hidraw` sysfs enumeration on Android 15 observed Interface `#4` (`0xFF59` / `0x61`, 64-byte reports) at `hidraw7`. Both records are preserved until end-to-end website testing confirms which interface `hub.aulacn.com` selects.)*
