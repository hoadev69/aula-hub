# AULA Hub Android

An independent Android client for **AULA Hub** (`https://hub.aulacn.com/`), targeting **Samsung Galaxy Z Fold4** (**Android 15**, ARM64) and **Samsung DeX**.

## Overview

The official AULA Hub web driver relies on **WebHID (`navigator.hid`)**, which is not supported by Chrome for Android or Android System WebView. **AULA Hub Android** aims to bridge that gap using an Android WebView + Native USB Host (`UsbManager`) architecture.

### Development Status

- **Phase 0**: Initial Environment Audit — Completed
- **Phase 0.2**: Official Website & USB Compatibility Discovery — Completed
- **Phase 0.3**: Documentation Foundation (`docs/`) — Completed
- **Phase 1**: Android Skeleton, USB Inspector & HID Report Descriptor Parser — **Current**
- **Phase 2**: Physical Device Testing (AULA S75 Pro & AULA V9 Pro+) — Planned Next
- **Phase 3–5**: Native WebHID Compatibility Bridge, Website Integration & Release — Planned

> **Note:** Phase 1 implements a read-only **USB Inspector** and a plain WebView preview. The WebHID compatibility bridge is intentionally **not** included yet.

## Architecture

```text
Official AULA Hub Website (https://hub.aulacn.com/)
        ↓
WebHID Compatibility Layer (Planned - Phase 3)
        ↓
Native WebHID Bridge (Planned - Phase 3)
        ↓
Android USB/HID Engine (UsbManagerService + HidDescriptorReader)
        ↓
Physical AULA Devices (USB-C OTG / 2.4GHz USB Dongle)
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/USB_PROTOCOL.md](docs/USB_PROTOCOL.md), [docs/WEB_COMPATIBILITY.md](docs/WEB_COMPATIBILITY.md), [docs/ROADMAP.md](docs/ROADMAP.md), and [docs/DEVICE_TESTING.md](docs/DEVICE_TESTING.md).

## Build Instructions (GitHub Actions)

This repository is developed in Termux on Android shared storage (`/storage/emulated/0/AULA-Hub`) without local Android SDK or Gradle installation. **GitHub Actions is the authoritative build system.**

1. Push to GitHub or trigger **Build Android Debug APK** manually via `workflow_dispatch`.
2. Download the `aula-hub-debug-apk` artifact (`app/build/outputs/apk/debug/app-debug.apk`).

## Device Testing Instructions

See [docs/DEVICE_TESTING.md](docs/DEVICE_TESTING.md) for the step-by-step test plan on Samsung Galaxy Z Fold4 (Android 15) and Samsung DeX with **AULA S75 Pro** and **AULA V9 Pro+**.
