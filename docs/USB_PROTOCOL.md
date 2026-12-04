# AULA Hub Android — HIDRAW & HID 1.11 Protocol Reference

## 1. Backend Policy

**Root HIDRAW** (`RootHidTransport` / `RootHidService`) is the **only** HID communication backend in AULA Hub Android. Android USB Host (`UsbManager`, `claimInterface`, `controlTransfer`, `bulkTransfer`) has been removed.

---

## 2. HID 1.11 Report Descriptor Parsing

`HidReportDescriptorParser` parses raw descriptor bytes read from `/sys/class/hidraw/hidraw*/device/report_descriptor` (or `HIDIOCGRDESC`):
- **Short Items & Long Items (`0xFE`)** per USB HID 1.11 Section 6.2.2.
- **Global State & `Push`/`Pop` Stack:** `Usage Page`, `Report Size`, `Report Count`, `Report ID`.
- **Local State:** `Usage`, `Usage Minimum`, `Usage Maximum` (including 32-bit extended Usage decoding).
- **Collections & Reports:** Builds `HidCollectionNode` trees and `HidReportSummary` totals (`Input`, `Output`, `Feature`) using `Long` bit arithmetic with overflow clamping.

---

## 3. Mapping WebHID Operations to Root HIDRAW

| WebHID Operation | Root HIDRAW Implementation | Linux Mechanism |
|---|---|---|
| `navigator.hid.getDevices()` | `RootHidService.enumerateDevices()` (filtered by authorized IDs) | `/sys/class/hidraw/hidraw*/device/uevent` + `report_descriptor` |
| `navigator.hid.requestDevice()` | Enumerate + native picker dialog | Dynamic sysfs discovery |
| `device.collections` | `HidReportDescriptorParser.parse()` | `collections` tree + Input/Output/Feature items |
| `device.open()` / `close()` | `RootHidService.open()` / `close()` | `open(O_RDWR \| O_NONBLOCK)` / `close(fd)` |
| `device.sendReport(id, data)` | `RootHidService.sendReport()` | `write(fd, [id, ...data])` |
| `device.sendFeatureReport(id, data)` | `RootHidService.sendFeatureReport()` | `ioctl(fd, HIDIOCSFEATURE(len), [id, ...data])` |
| `device.receiveFeatureReport(id)` | `RootHidService.receiveFeatureReport()` | `ioctl(fd, HIDIOCGFEATURE(len), [id, ...])` |
| `inputreport` event | `RootHidService.observeInputReports()` | `poll(POLLIN, 200ms)` + `read(fd)` |
