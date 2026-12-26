# MUMU TubePocket remote check

Date: 2026-12-26  
Target: `127.0.0.1:7555` only; MUMU Android 12/API 32, 900×1600 at 240 dpi, captured in landscape at 1600×900. No desktop screen was accessed and no Xiaomi device was used.

## Artifacts

- Phone APK: `TubePocket/build/outputs/apk/debug/TubePocket-debug.apk`  
  SHA-256: `4E864C388C78AE247A00188A699595BCEB49BBB7E4181B9E3B117F11FD0E2F5C`
- TV APK: `TubePocketTV/build/outputs/apk/debug/TubePocketTV-debug.apk`  
  SHA-256: `5BFC74B2A28F9ED9096AADE3BFDBB78C425258D35A268E78463B886817D6C5F8`

## Steps and observations

1. Installed both debug APKs on the single MUMU instance. Started the TubePocket TV receiver; its UI showed the receiver active on port `8787`, a QR URL of `http://10.0.2.15:8787/`, and host controls before the client section.
2. Opened TubePocket mobile's remote dialog. Device discovery appeared first; manual address entry stayed collapsed. No receiver was listed by discovery.
3. Filtered Android logs showed the MUMU platform NSD service failing both service registration and browsing with `DNSServiceRegister -65563` and `DNSServiceBrowse -65563`. This emulator run cannot establish whether NSD discovery works across separate real devices.
4. Expanded the manual fallback and connected to `10.0.2.15:8787`. Repeated this after installing the exact APK hashes listed above. The phone fetched receiver status successfully and showed `Connected to SM-S938U`, `Idle`, and the remote controls. This verifies the local HTTP status path between the two app packages on one emulator with the audited builds.
5. No video was played or handed off. Playback continuity and real LAN discovery remain unverified. The receiver and app processes were stopped after capture.

## Captures

- `mumu-remote-dialog.png` and `mumu-phone-remote.xml`: mobile dialog with discovery first and manual entry collapsed.
- `mumu-tv-host.png` and `mumu-tv-host-final.xml`: TV receiver QR/URL and active host state.
- `mumu-phone-connected.png` and `mumu-phone-connect.xml`: captured after the final-hash connection check; the mobile app is connected to the TV receiver and shows its idle status/control panel.

