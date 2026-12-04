# AULA Hub Android — USB & HID Protocol Reference

> [!NOTE]
> This document describes standard **USB 2.0 / USB HID 1.11** specifications and how they map to **Android USB Host API** (`android.hardware.usb`). No device-specific VID/PID, endpoints, or proprietary commands are assumed or invented here; those will be recorded after physical device testing.

---

## 1. Android USB Host API Overview

Android provides user-space USB host access through `android.hardware.usb`:
- `UsbManager`: Enumerates attached USB devices (`deviceList`), checks/requests permissions (`hasPermission`, `requestPermission`), and opens connections (`openDevice`).
- `UsbDevice`: Represents a physical USB device (`vendorId`, `productId`, `deviceClass`, `deviceSubclass`, `deviceProtocol`, `interfaceCount`).
- `UsbInterface`: Represents a USB interface (`id`, `interfaceClass`, `interfaceSubclass`, `interfaceProtocol`, `endpointCount`). HID interfaces use `UsbConstants.USB_CLASS_HID` (`0x03`).
- `UsbEndpoint`: Represents a data endpoint (`address`, `direction`, `type`, `maxPacketSize`, `interval`).
- `UsbDeviceConnection`: Executes `controlTransfer(...)`, `bulkTransfer(...)`, and `claimInterface(...)` / `releaseInterface(...)`.

---

## 2. USB Enumeration & Interface Selection

1. **Enumeration:** `UsbManager.deviceList` returns a map of currently connected USB devices.
2. **Composite Devices:** Modern keyboards and mice often expose multiple `UsbInterface` instances:
   - Standard HID Boot Keyboard / Mouse interface (claimed by the Android kernel HID driver for OS input).
   - Vendor-defined HID configuration interface (e.g., `Usage Page >= 0xFF00`) or Media/Consumer Control interface.
3. **Claiming Interfaces Safely:**
   - `connection.claimInterface(intf, force)`:
     - `force = false` (Phase 1 default): Fails safely if another driver owns the interface.
     - `force = true`: Detaches the kernel driver. **Not used in Phase 1** to avoid disabling keyboard/mouse input on the device.

---

## 3. Control Transfers vs. Interrupt Endpoint Transfers

| Characteristic | USB Control Transfer (`controlTransfer`) | USB Interrupt Transfer (`bulkTransfer` / `UsbRequest` on Interrupt EP) |
|---|---|---|
| **Endpoint** | Default Endpoint 0 (`EP0`) | Dedicated `USB_ENDPOINT_XFER_INT` (`IN` or `OUT`) endpoint |
| **USB Host API** | `UsbDeviceConnection.controlTransfer(...)` | `UsbDeviceConnection.bulkTransfer(...)` or async `UsbRequest` |
| **Primary HID Use** | • Reading HID Report Descriptor (`GET_DESCRIPTOR`)<br>• `GET_REPORT` (Feature / Input)<br>• `SET_REPORT` (Feature / Output when no Interrupt OUT EP exists) | • Asynchronous `Input Report` notifications from device (`IN` endpoint)<br>• Low-latency `Output Report` writes (`OUT` endpoint, if present) |
| **Interface Claim** | Standard `GET_DESCRIPTOR` on `EP0` targets interface index (`wIndex = interfaceId`); some devices/Android kernels may require claiming the interface first. | Requires claiming the interface owning the endpoint (`claimInterface`). |

---

## 4. HID Report Descriptor & Parsing Requirements

### 4.1. Retrieving the HID Report Descriptor
Per **USB HID 1.11 Section 7.1.1**, the HID Report Descriptor is retrieved via a standard USB Control IN transfer:
- `requestType`: `0x81` (`USB_DIR_IN | USB_TYPE_STANDARD | USB_RECIP_INTERFACE`)
- `request`: `0x06` (`GET_DESCRIPTOR`)
- `value`: `0x2200` (`(HID_REPORT_DESCRIPTOR_TYPE << 8) | 0x00`, where `0x22` = Report Descriptor)
- `index`: `interface.id` (`wIndex`)
- `buffer`: byte array (e.g., 2048 or 4096 bytes)

### 4.2. HID Item Format (Short & Long Items)
A compliant HID Report Descriptor parser must process items sequentially per **HID 1.11 Section 6.2.2**:
- **Short Items** (1-byte prefix + 0, 1, 2, or 4 data bytes):
  - Bits `[1:0]` (`bSize`): `0`→0 bytes, `1`→1 byte, `2`→2 bytes, `3`→4 bytes.
  - Bits `[3:2]` (`bType`): `0` = Main, `1` = Global, `2` = Local, `3` = Reserved.
  - Bits `[7:4]` (`bTag`): Identifies the specific item (e.g., `Usage Page`, `Usage`, `Collection`, `Report ID`, `Report Size`, `Report Count`, `Input`, `Output`, `Feature`).
- **Long Items** (prefix byte `0xFE`):
  - Byte 1: `bDataSize` (length of long item data).
  - Byte 2: `bLongItemTag`.
  - Followed by `bDataSize` bytes (must be skipped cleanly without desynchronizing the stream).

### 4.3. State Table & Collection Hierarchy
- **Global items** (`Usage Page`, `Logical Minimum/Maximum`, `Report Size`, `Report Count`, `Report ID`) persist across Main items and can be saved/restored with `Push` (`0xA4`) and `Pop` (`0xB4`).
- **Local items** (`Usage`, `Usage Minimum`, `Usage Maximum`) apply only to the next Main item and reset afterward.
- **Main items**:
  - `Collection` (`0xA0`) / `End Collection` (`0xC0`): Define hierarchical groupings (Application, Physical, Logical, etc.).
  - `Input` (`0x80`), `Output` (`0x90`), `Feature` (`0xB0`): Accumulate `Report Size * Report Count` bits into the corresponding report (keyed by current `Report ID`, or `0` if none).

---

## 5. Mapping WebHID Operations to Native Android Operations (Planned — Phase 3)

| WebHID Operation | HID / USB Mechanism | Android USB Host Mapping |
|---|---|---|
| `navigator.hid.getDevices()` | Enumerate authorized HID devices | `UsbManager.deviceList` filtered by `hasPermission` + HID interfaces |
| `navigator.hid.requestDevice({ filters })` | User device selection & permission | Native picker filtered by VID/PID/UsagePage + `UsbManager.requestPermission` |
| `device.collections` | Parsed HID Report Descriptor | `HidDescriptorReader` output mapped to `usagePage`, `usage`, reports |
| `device.open()` / `close()` | Open connection & claim interface | `openDevice()` + `claimInterface()` / `releaseInterface()` + `close()` |
| `device.sendReport(reportId, data)` | HID Output Report | Interrupt `OUT` endpoint `bulkTransfer`, or fallback to `SET_REPORT` (`0x21`, `0x09`, `0x0200 \| reportId`) |
| `device.sendFeatureReport(reportId, data)` | HID Feature Report (Host → Device) | `controlTransfer(0x21, 0x09, 0x0300 \| reportId, interfaceId, ...)` |
| `device.receiveFeatureReport(reportId)` | HID Feature Report (Device → Host) | `controlTransfer(0xA1, 0x01, 0x0300 \| reportId, interfaceId, ...)` |
| `inputreport` event | HID Input Report (Device → Host) | Background reader loop on Interrupt `IN` endpoint (`bulkTransfer` / `UsbRequest`) |

---

## 6. Device-Specific Protocol Records

Captured Phase 2 hardware profiles (read-only inspection; no Output Reports sent):
- **AULA S75 Pro (2.4GHz Dongle):** See [AULA-S75-PRO-2.4G-DONGLE.md](devices/AULA-S75-PRO-2.4G-DONGLE.md) (`Interface #3` captured: `Usage Page 0xFF60`, `Usage 0x0061`, 32-byte Interrupt IN/OUT; VID/PID and interfaces `#0, #1, #2, #4` still unknown).
- **AULA V9 Pro+ (USB):** See [AULA-V9-PRO-PLUS-USB.md](devices/AULA-V9-PRO-PLUS-USB.md) (`VID 0x320F`, `PID 0x22BA`, 3 interfaces `#0, #1, #2`; all descriptor reads returned `-1` under `force=false`).
