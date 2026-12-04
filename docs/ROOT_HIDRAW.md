# Root HIDRAW Architecture & Implementation

## 1. Why Root HIDRAW

Android USB Host (`UsbManager`) cannot claim boot/kernel-owned HID interfaces without detaching the Linux kernel `usbhid` driver (`force = true`), which disables normal keyboard/mouse input. On a rooted Android 15 device (Galaxy Z Fold4), **Linux HIDRAW (`/dev/hidraw*`)** allows concurrent user-space access to HID Input, Output, and Feature reports without detaching the kernel driver.

---

## 2. Dynamic Sysfs Discovery (No Hardcoded `/dev/hidrawN`)

`/dev/hidrawN` numbers are dynamically assigned by the kernel on each attach/reconnect and must **never** be hardcoded.

`RootDaemonMain` scans `/sys/class/hidraw/hidraw*`:
1. Reads `device/uevent` for `HID_ID` (`bustype:vendor:product`), `HID_NAME`, and `HID_PHYS`.
2. Walks up from `canonicalPath(device)` to locate `bInterfaceNumber` (hex).
3. Reads `device/report_descriptor` directly from sysfs and parses it via `HidReportDescriptorParser`.
4. Matches known device profiles by `(VID, PID, interfaceNumber, usagePage)`.

---

## 3. Native C++ JNI & `ioctl` Operations (`hidraw_jni.cpp`)

`RootDaemonMain` runs as `uid=0` via `su -c "CLASSPATH='<apk>' /system/bin/app_process /system/bin com.aula.hub.hidraw.RootDaemonMain '<libhidraw_jni.so>'"` (with shell-escaped paths, `20000ms` startup PING timeout distinguishing `ROOT_TIMEOUT` from `ROOT_DENIED`, and `FileDescriptor.out` reserved for binary IPC while `System.out` is redirected to `System.err`). It calls `NativeHidraw` JNI:

- **`open(path, O_RDWR | O_NONBLOCK | O_CLOEXEC)`**
- **`poll(&pfd, 1, 200)` + `read()`**: Non-blocking input report reader loop; detects `POLLERR | POLLHUP | POLLNVAL` (`-ENODEV`) on disconnect and exits cleanly on `close()`.
- **`write(fd, buf, len)`**: Output reports. Byte `0` is always `reportId` (`0x00` for unnumbered descriptors).
- **`ioctl(fd, HIDIOCSFEATURE(len), buf)`**: Send Feature Report (byte `0` = `reportId`).
- **`ioctl(fd, HIDIOCGFEATURE(len), buf)`**: Receive Feature Report (caller sets `buf[0] = reportId`; kernel fills `buf` with returned report).
- **`ioctl(fd, HIDIOCGRDESCSIZE)` / `HIDIOCGRDESC`**: Descriptor fallback via fd if needed.

---

## 4. Linux `hidraw` vs WebHID Report ID Semantics

- **Output & Feature Writes:** Linux `hidraw` always requires byte `0` to be the Report ID (`0x00` if the descriptor has no `Report ID` item). `RootHidService` validates declared Report IDs and exact payload sizes (rejecting oversized or undersized payloads without silent padding), then prepends `reportId` automatically.
- **Feature Reads:** `RootHidService` strips byte `0` **only** when the parsed descriptor confirms `FEATURE` uses numbered reports (`usesNumberedReports(FEATURE)`). Unnumbered (`reportId == 0`) Feature payloads are preserved untouched.
- **Input Reads:** Byte `0` from `read()` is extracted as `reportId` **only** when `usesNumberedReports(INPUT)` is `true`; otherwise `reportId = 0` and the full buffer is the payload.

---

## 5. Error Handling

- Root denied / daemon timeout → `RootDaemonState.ROOT_DENIED`, explicit `IllegalStateException`.
- Missing node / unplugged device → `-ENODEV` / `EVT_DEVICE_DISCONNECTED`, handle closed and UI updated.
- Wrong report ID or oversized payload → rejected in `RootHidService.validateOutgoingReport()` before `write`/`ioctl`.
