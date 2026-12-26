# MUMU smoke evidence

Date: 2026-12-26  
Target: `127.0.0.1:7555` only; MUMU Android emulator, `SM-S938U`, Android 12/API 32. The emulator reported 900×1600 at 240 dpi and was rendered in landscape at 1600×900 during the captures. The Xiaomi 15 Pro was not used in this pass.

APK under test: `build/outputs/apk/debug/TubePocket-debug.apk`  
SHA-256: `10D3B4CD87D7161732EBDF4A5977CABCC1D9E44AA265D72D6C1AD260ADDBA72E`

## Steps and observations

1. Installed the final debug APK with `adb -s 127.0.0.1:7555 install -r`, cold-launched `vn.local.tubepocket/.ui.MainActivity`, and confirmed the guest Home state.
2. Opened the guest account dialog. The final build shows browser sign-in, Import cookies, Allow background, and Cancel as separate visible content actions. The device UI hierarchy exposed all four button nodes. The text also explains that Car Host can expose selected account data and playback controls to reachable local clients. No sign-in, import, or battery-settings action was invoked.
3. Opened Playlists, Shorts, Queue, and History. Playlists/Queue/History displayed their guest empty states; Shorts displayed its sign-in gate. No account was used.
4. Opened Up Next with no current video. It displayed “Play a video to see what comes next.” No item was opened or played.
5. Entered a public-domain-themed search. ADB keyboard select-all did not behave as intended, so the final query text was imperfect; the app still returned video metadata cards. The resulting screenshot is retained to show the cards, not to certify the exact query string.
6. Added the first result to Queue. The app showed “Added to queue” and Queue (1). Used the app’s Clear queue confirmation to remove only this test item and verified Queue returned to its empty state. No video was opened or played.
7. Captured screenshots in this directory. `mumu-account-dialog-before.png` documents the earlier gated-import dialog; `mumu-account-dialog-final.png` documents the final action layout. `mumu-account-dialog-final.xml` is the UI hierarchy captured from the same final MUMU dialog. `mumu-up-next-empty.xml` records the final Up Next empty-state text.

## Not exercised

Playback/audio, signed-in account requests and sign-out, comments fetch/pagination, public playlist detail, local playlist mutations, offline transfers/process death, Car Host/remote LAN traffic, PiP/overlay, voice/microphone, TalkBack, 200% font scale, rotation, split-screen, and forced network failure were not tested in this pass. Source review/build evidence does not substitute for those runtime checks.


