# AULA Hub Android — Project Roadmap

| Phase | Title | Status |
|---|---|---|
| **Phase 0** | Initial Environment Audit | Completed |
| **Phase 0.2** | Official Website Discovery (WebHID) | Completed |
| **Phase 0.3–2.2.1** | Initial USB Host Prototype & Hardware Discovery | Superseded by Root HIDRAW |
| **Phase 3 (Migration)** | Full Migration to Root HIDRAW + WebHID Bridge | **Implemented (Pending CI & Hardware Verification)** |
| **Phase 4** | Physical Hardware & `hub.aulacn.com` End-to-End Verification | Planned (Next) |
| **Phase 5** | Stability Hardening & Release | Planned |

## Acceptance Criteria for Current Stage (Root HIDRAW Migration)
- Zero Android USB Host (`UsbManager`) backend or fallback code remaining.
- `RootHidService` (`RootHidTransport`) + `libhidraw_jni.so` compile cleanly on GitHub Actions (`testDebugUnitTest assembleDebug`).
- Unit tests pass for sysfs parsing, HID Report Descriptor parsing, binary daemon framing, and WebHID polyfill surface.
- Physical hardware verification on rooted Galaxy Z Fold4 (Android 15) with S75 Pro & V9 Pro+ completed and recorded without breaking Android keyboard/mouse input.
