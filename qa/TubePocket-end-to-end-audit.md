# TubePocket end-to-end audit and product specification

Audit date: 2026-12-26  
Scope: TubePocket mobile and sibling TubePocket TV Android source, repository documentation, MUMU smoke coverage of the mobile app, and a same-emulator two-app receiver check. The check exercised the TV receiver's local HTTP status path through the mobile app; MUMU's own NSD service failed, so discovery across separate devices remains unverified. This report describes the inspected working tree, including user-owned uncommitted work present during the audit.

## Executive assessment

**Product/UI score: 7/10 for the states inspected on MUMU and in source.** The captured MUMU viewport was 1600×900 landscape (the emulator reports 900×1600 at 240 dpi); it shows the wide layout but does not establish a standard portrait-phone score. The app has a coherent dark palette, a recognizable accent, readable empty states, and practical browse/search/player paths. The score is held back by large blank empty views with limited next-step actions, uneven error recovery, incomplete queue/history controls, accessibility and layout-scaling gaps, and a large activity that makes UI changes harder to evolve safely. Shorts is account-gated, and the Home message tells guests they need to sign in. This is a heuristic review, not a formal usability study.

The product is a local multi-device experience: TubePocket is the mobile app/controller; TubePocket TV is the main display app for a TV, tablet, or Android car tablet; and compatible TubePocket apps on other devices can also act as receivers or remotes on the same LAN. A browser remote covers devices that do not use the Android controller app. The most consequential product risk is the local receiver server: any reachable nearby device can currently use its routes, including routes that expose account details/history and control playback. Keep connection easy: the Android app should discover a TubePocket device and connect in one tap; a browser should scan that device's QR once. Access protection should happen automatically. The current implementation requires the devices to reach each other on the same local network; this audit does not establish internet-wide exposure. The second major reliability issue is that the offline download work queue is in-memory, so jobs may disappear if Android kills the process. Search failure previously looked like a legitimate zero-results state; that distinction has been corrected in the inspected working tree.

### Five highest-impact product findings

1. **Display receiver access:** While a receiver is on, a nearby device that can reach it can see account details and history, change playlists, and control playback. The intended setup is one-tap discovery/connect from the Android phone app or one QR scan for the browser remote, with access protection handled automatically.
2. **Offline durability:** queued work and failure state are volatile; interrupted transfers can leave partial files that the saved-download list does not show.
3. **Account validity:** signed-in status is cookie/SAPISID presence, not a current account check; expired credentials can still look signed in.
4. **Feed and playlist recovery:** initial Home failures can resemble an empty feed; account playlist loading has no state; playlist refresh can discard visible rows on error.
5. **Library and accessibility polish:** queue reorder and History delete/clear are missing from the phone UI, and several active controls are below 48dp.

## Product model and functional specification

### Product intent: send playback to any convenient TubePocket screen

- **TubePocket (mobile):** the handheld app for finding videos, watching on the phone, and sending the video currently playing to another convenient TubePocket screen. After the receiver accepts it, the phone remains the remote. It can also receive playback itself.
- **TubePocket TV (main display app):** intended mainly for a TV, tablet, or Android car tablet. It plays video and can receive a handoff. Any compatible TubePocket install reachable on the same LAN can be a target or remote; phone-to-TV is the common path, not a restriction.
- **Android app path:** TubePocket starts local-network discovery when its receiver dialog opens. A discovered compatible app is shown as a button; tapping it connects and saves the target. The mobile app can also use a manually entered IP:port fallback. It does not currently connect by scanning the receiver QR.
- **Browser path:** a receiver QR contains its local HTTP URL and opens the bundled web remote in a browser. The remote refreshes receiver status and exposes playback, queue, playlist, history, and other controls.
- **Core “send what I’m watching” flow:** while a video is playing on the phone, the user taps the receiver action such as “Continue on [device].” The phone sends the video URL, current position, play/pause state, audio-only mode, repeat-one setting, and speed. The receiver independently loads the same video; it does not copy a video file. The phone keeps local playback until the receiver accepts, then stops its local playback and stays connected so the user can control the receiver. Failed handoff leaves local playback running.
- **Other playback choices:** while connected, the user can choose whether a newly selected video plays locally or on the receiver, or send queue items separately. Remote controls include seeking, play/pause, previous/next, quality, speed, audio track, subtitles, repeat, audio-only, mini-player, and fullscreen where the receiver supports them. This shares a playback session and remote controls; it does not synchronize the phone's whole library, account, or all app state.
- **Reachability:** the source and receiver must be reachable on the same LAN. This is not a cloud remote for devices on unrelated networks. Once connected, the phone is the native remote; a browser can use the receiver's QR URL when an Android controller app is not convenient or available.
- **Effortless connection target:** label the feature around “Connect to TubePocket” or “Connect to a screen,” show a friendly device name and connection state, connect from the discovered list in one tap, and keep QR as the browser path. Put discovery first in the mobile app; put host/QR first in TubePocket TV. Keep IP:port entry as a secondary fallback. Automatically protect the receiver with a short-lived pairing capability, without requiring users to type or solve a code.
- **Current gap:** the underlying code and preference identifiers still use “Car” names, but the visible labels now say TubePocket remote/receiver. The mobile dialog puts discovery first; the user still has to open it and tap a discovered device. The TV app puts host/QR first. The QR opens the browser page, and the receiver has no request authentication today.
- Android's official [Network Service Discovery guidance](https://developer.android.com/develop/connectivity/wifi/use-nsd) describes discovering local network services through DNS-SD and notes support across Android and other mobile platforms. That supports the product's local discovery approach; it does not establish cross-network or cloud remote support, or prove this build's runtime behavior.

### Authentication follow-up

- Current YouTube sign-in uses an embedded WebView to capture YouTube cookies and SAPISID. Google's current [Sign in with Google best practices](https://developers.google.com/identity/siwg/best-practices) do not support embedded WebViews for sign-in. Credential Manager supplies native Google identity, but it does not replace the cookie session the app's account-backed YouTube web requests need.
- The official YouTube Data API can use native OAuth authorization, but it is quota-metered and does not preserve all current web-account behaviors. See the separate [Android Google account sign-in feasibility report](google-account-signin-feasibility.md) for the source trace, quota evidence, and feature gaps.

### 1. Entry, navigation, and shared state

- Launch enters the main activity. A full-width top app/search bar sits above a horizontally scrollable `TabLayout` with Home, Shorts, Playlists, Up Next, Queue, History, and Results; it is not bottom navigation. The main activity also owns substantial routing, dialog, settings, player, and car-host UI behavior.
- The app has guest and signed-in modes. Guest use supports public browsing/search; signed-in flows depend on imported/session cookies and account-specific requests.
- Launcher, text-share, YouTube HTTP(S) view-link, app-shortcut, and clipboard entry points can route to search, video playback, playlist loading, downloads, audio-only playback, or a clipboard banner. There is no separate video-detail screen: selecting a video starts playback; tapping a title opens a compact actions menu. Audit acceptance: malformed/unavailable links must not strand the user on a spinner or silently show unrelated content.
- Navigation acceptance: switching tabs preserves the user-visible state where expected; empty/loading/error/content states are distinct and localized.
- Current concern: `MainActivity` is a very large coordination surface (about 5.4k lines in the inspected tree). Split future changes by feature/controller boundary, with UI state owned by the relevant feature and explicit request cancellation/lifecycle handling.

### 2. Home, feeds, and discovery

- Home and feed surfaces present browseable video cards; selecting one starts playback directly. There is no separate video-detail screen.
- Public metadata search is available without an account. The MUMU smoke pass entered a public-domain-related query and later observed result cards; the saved screenshot query text was altered during a keyboard-control attempt, so it is not evidence of an exact search phrase.
- Expected states: idle prompt, loading, results, no matches, network/request failure, and retry. These states must remain visually distinct. Search empty-state messaging was changed to use `tp_search_failed` when the request failed instead of incorrectly showing “no results.”
- Result cards can be added to the local playback queue. The latest MUMU pass observed “Added to queue,” Queue (1), then confirmed and cleared the one test item back to the empty state. No item was played.
- Pagination scope: Home recommendations and the Shorts viewer have continuation paths. Search, public playlist loading, account playlist listing, and account playlist-video loading expose one request/result path in the inspected UI/API. Add continuation where those APIs provide a stable cursor; preserve current items and expose continuation failure/retry separately from initial-load failure.
- Audit finding: account status is inferred from stored cookie material and is not confirmed with a live account check. Show a clear “session needs refresh” state on a rejected request rather than implying the user is signed in and then returning empty content.

### 3. Primary browse areas

- **Home/feed:** browse discovery cards and open a selected item.
- **Shorts:** signed-in feed cards enter a fullscreen short viewer with swipes and previous/next navigation, a deduplicated session sequence, more-feed loading, and bounded next-clip preload. The guest Home copy says “Sign in for recommendations and Shorts,” and the Shorts tab explains the sign-in gate. The flow is consistent, though a public guest path could broaden discovery.
- **Playlists:** combines local playlists with account playlists when signed in; opens public playlist URLs; local playlists support create/add/remove/delete; signed-in users can add to remote playlists. The empty guest state explains how to create a local list and how to load remote lists. Account-list loading has no visible loading/error state; playlist-detail refresh can retry, but clears displayed videos before the request and returns only a toast on failure. Public playlist retry is possible by resubmitting the retained URL, but there is no inline retry state.
- **Queue:** shows the playback queue and supports add/remove/clear. MUMU verified add and clear for one test item, then restored the empty state. The browse action is localized. Queue state persists; phone-side reorder is not wired even though the playback service supports moving items.
- **History:** displays recently opened/loaded items; history is recorded after stream extraction, not after a verified viewing duration. The store supports removal/clear operations, but the phone UI does not expose matching clear/remove actions in the inspected path.
- **Up Next:** shows related videos from the current playback item. With no current video, it shows a prompt to play something first. Selecting a related card starts playback; the playback service can skip to the first related item when no queue item takes precedence. This `TAB_RESULTS` tab is distinct from Queue and the Search tab (`TAB_SEARCH`).
- **Search:** public metadata search, result cards, and queue add. See the explicit request-state contract above.

## End-to-end workflow specification

| Journey | Expected flow | State and recovery contract | Current implementation / evidence |
|---|---|---|---|
| Launch and incoming link | Open app, accept a shared text URL, YouTube VIEW URL, app shortcut, or clipboard link; route to the intended video, playlist, download, or audio-only action | Show parsing/loading, then the resolved destination or a clear error. Never silently open unrelated content. | AndroidManifest intent filters; `MainActivity.handleIntent`, `applyShortcutAndPlay`, `checkClipboardForYouTubeUrl`. Source reviewed; malformed-link runtime cases not exercised. |
| Guest discovery | Home offers search, Shorts, playlists, and sign-in; tabs switch between the seven browse areas | Guest restrictions must be explicit; loading, empty, and error must not look alike. | `tp_guest_home.xml`; MUMU verified Home, empty Playlists/Queue/History, and signed-out Shorts. Home explains Shorts needs sign-in. |
| Text search | Enter a query, submit, inspect cards, add a card to queue or open it | Idle → loading → results / no results / request failure. Retry by resubmitting; preserve the query. | `MainActivity.submitSearchOrUrl`, `YouTubeRepository.search`; source/build verified and MUMU returned cards. Search failure branch was not forced at runtime. |
| Video or playlist URL | Paste a supported URL in the top field or receive it from another app | Route video URL to playback; playlist URL to playlist view. Invalid/unsupported URLs need a direct explanation and an editable retry path. | `YouTubeRepository.extractYouTubeUrl` / `extractPlaylistUrl`, `MainActivity.submitSearchOrUrl`, `openPublicPlaylist`. MUMU did not play a video or open a public playlist. |
| Up Next / related videos | Play a video, browse its related list, select a related item or use playback next | Show an empty “play a video first” state before a current item; distinguish no related items from loading/error. | `MainActivity.refreshList`, `PlaybackService.hasNext/skipToNext`; source review only, no playback tested. |
| Sign in / sign out | Use WebView sign-in or import/paste a cookie header; browse account feed/playlists; sign out | Sign-in is local cookie/SAPISID presence, not live validation. Rejected sessions need a re-auth action. Sign-out invalidates in-flight account callbacks, clears remote playlist state, WebView cookies, and storage. | `YouTubeWebSignInActivity`, `YouTubeCookieAuth`, `OAuthStore`, `loadSignedInAccountAndFeeds`. Sign-out race guard built; signed-in path not runtime-tested on MUMU. |
| Home feed and continuation | Load recommendations, fall back to subscriptions when the first Home response is empty, and request more as the user scrolls | Distinguish first-load empty from request failure; continuation failures preserve current cards and offer retry. | `YouTubeAccountApi.fetchHomeRecommendations/fetchMoreHome`, `MainActivity.loadNextFeedIfNeeded`. Current initial feed failure shares the “no recommendations” empty state; account playlist list also lacks loading/error state. |
| Playlist management | Browse local/account playlists; create a local list; add/remove/delete local items; add a video to a remote YouTube playlist; open public list | Keep current items visible if refresh fails; show list/detail loading and retry inline; make remote write success/failure visible. | `LocalPlaylistStore`, `MainActivity.openAccountPlaylist/openPublicPlaylist/showVideoActionsDialog`; remote list add exists, remote remove is not exposed in phone UI. No playlist mutation tested on MUMU. |
| Shorts | Open signed-in Shorts feed; swipe or use next/previous; load more and transition to the clip player | Sign-in gate for guests; loading, exhausted, and error states; bounded preload; back returns predictably. | `PublicShortsFeed`, `ShortsSequence`, `MainActivity.openShortViewer/loadMoreShorts`, `PlaybackService`; source reviewed, no clip was played on MUMU. |
| Playback and control | Resolve stream; play/pause/seek/skip; choose quality/speed/audio/subtitles; repeat; audio-only; title translation/stats; mini-player/fullscreen/PiP | Distinguish resolving, playing, paused, buffering, recoverable error, and terminal error. Keep service/session controls consistent across UI, notification, PiP, and receiver. | `PlaybackService`, `MainActivity` player actions; source reviewed, no playback/audio/PiP/overlay was started in MUMU. |
| Comments and dock | Open public comments for current video; load more; retry; switch between sheet and wide dock | Cancel on dismiss/video change; reject stale responses; show disabled/live-chat/empty/error distinctly; keep queue preview synchronized. | `VideoCommentsRepository`, `VideoCommentsDialog`, `CommentsRequestGate`; gate probe passed, comments fetch/layout not runtime-tested. Queue dock preview is a non-observed snapshot. |
| Queue and History | Add/remove/clear/reorder queued items; play from queue; inspect recent opened videos | Queue persists across service recreation and updates controls. History is recorded after extraction; expose clear/remove in UI or name it accurately. | `QueueStore`, `PlaybackService`, `HistoryStore`, `VideoListAdapter`; MUMU verified add, count, clear, and empty state. Phone reorder and History delete/clear controls are absent. |
| Offline downloads | Select available format, queue, pause/resume, cancel/remove, inspect saved files, play or delete | Durable job status through process death; explicit retry/failure; clean interrupted scratch files; display storage errors. | `OfflineQueueService`, `OfflineStore`, `MainActivity.showOfflineDownloads/showSavedDownloads`; source review only, no transfer tested. |
| Mobile-to-device handoff / remote control | TubePocket mobile discovers any compatible TubePocket receiver on the LAN; TubePocket TV is the main display use case for a TV, tablet, or Android car tablet. The user can send the current video with position and playback settings, then control it from the phone; a browser scans a receiver's QR and opens the web remote. | Say clearly that “Continue on [device]” stops local playback after a successful handoff; allow a local-only choice when selecting a new video. Keep current-video status synchronized, make queue handoff visible, identify each target by friendly name, and recover after network changes. Every route must require receiver-issued access, revoked when host stops. | Phone `handoffCurrentVideoToReceiver` sends URL, position, play state, audio-only, repeat, and speed; success stops local playback. `CarRemoteClient` returns receiver status to the phone. Phone and TV both advertise `_tubepocket._tcp.` and serve `web_remote.html`. Same-emulator MUMU manual-address connection fetched TV status successfully; NSD discovery failed at the MUMU platform layer, and no video handoff was attempted. |
| Sharing, settings, diagnostics | Share app via Android chooser, use QR/APK host path, change app/voice/title-translation languages, inspect playback diagnostics, manage lock-screen/background behavior | Permission denial and unavailable services need a useful fallback; diagnostics should not expose credentials; settings should keep independent actions discoverable. | `ApkShareServer`, `BundledApks`, `QrBitmapUtil`, `AppLanguage`, `PlaybackDiagnostics`; source reviewed; device permissions and external chooser were not tested. |
| Voice search | Tap microphone; grant `RECORD_AUDIO` for in-app recognition, choose recognition language, speak a query or URL, then stop/cancel | Permission denial or unavailable recognizer falls back to external recognition; partial/final/error/timeout states must restore playback and leave a usable query. | `MainActivity.startVoiceSearch`, `startInAppSpeechRecognizer`, `launchExternalVoiceIntent`, `finishActiveVoiceSearch`; not runtime-tested. |
| Runtime permissions and background mode | Use network features, voice, audio-only/background playback, notifications, PiP or floating mini-player | Network state must fail clearly; mic denial must not dead-end; notification denial may limit controls; overlay denial must leave system PiP; battery optimization status must explain background-audio trade-offs. | Manifest requests Internet/network, mic, foreground media/data-sync services, wake lock, notification, overlay, and battery-optimization exemption. Private files use app storage/FileProvider and system document picker; no broad storage permission is declared. Not runtime-tested. |

### 4. Playback and comments

- Selecting a video resolves its metadata/stream and delegates playback to the playback service. The playback queue persists independently from the offline-download queue. Playback includes quality, speed, captions/translation, alternate audio/dubbing, repeat, previous/next, seek, audio-only, title translation, video stats, gestures, mini-player, fullscreen, PiP, and comments.
- Source review found one stream re-resolution attempt after playback errors. Offline downloaded files/index are held in app-private storage. Shorts preloading is bounded and has a fallback.
- The repository's inspected/user-owned working tree includes a comments dialog/dock, comments repository, and request gate. The request gate QA probe compiled and passed. Source review found cancellation/generation checks intended to prevent stale requests from replacing newer comments.
- UI concern: the queue dock preview is a snapshot and can become stale while open; the comments dialog is closed during several lifecycle/fullscreen transitions. Define and verify rotation, back, player-state, and dock synchronization behavior.
- Accessibility concern: the strongest source-confirmed small targets are voice Stop (~28dp), receiver QR/Stop (~28dp), remote Disconnect (~26dp), and clipboard dismiss (~36dp). A separate ~34dp inline player row appears hidden in the inspected layout and should not be counted as an active control without runtime evidence. Increase active interactive targets to 48dp where feasible, or provide a larger hit area and equivalent accessible action. Validate with TalkBack and large text.

### 5. Offline downloads

- Downloaded files and their index persist in app-private storage. Download jobs are held in a static in-memory queue; the service is `START_NOT_STICKY`. Process death can therefore lose pending/running work state. Failed/cancelled jobs leave the active queue and get only transient feedback. Transfer `.part`, `.vpart`, `.apart`, and `.index` scratch files are removed in `finally`; a killed process can leave orphan partial files that the saved-download list does not show.
- Source URLs can expire. The inspected flow does not provide a robust automatic retry/re-resolve policy for all download failures.
- Product contract to implement: persist a job record before starting; show queued/downloading/completed/failed/cancelled states; recover after process restart; re-resolve an expired source when possible; offer explicit retry and delete; report storage failures and reserved/free space honestly.
- Android's WorkManager documentation describes persistent work for work that should survive app restarts/reboots. Select an appropriate foreground download design and preserve notification/user control requirements: [WorkManager persistent work](https://developer.android.com/develop/background-work/background-tasks/persistent).

### 6. Local-network display receiver and phone/browser remote

- TubePocket and TubePocket TV both include the local receiver server and client. Both register the `_tubepocket._tcp.` NSD service using app-specific device names and can serve `web_remote.html` at the QR URL. TubePocket mobile automatically starts an NSD scan when the connection dialog opens; choosing a discovered receiver connects and saves the target. The mobile UI now keeps IP:port entry collapsed behind a manual-address button. Either app can host or connect, so the UI should make the selected device and current role clear. The inspected working tree puts discovery first in the mobile app, host/QR first in TubePocket TV, replaces visible car-specific labels with generic TubePocket remote/receiver wording, labels handoff “Continue on [device],” and keeps local playback running until a play request is accepted by the other device.
- Receiver routes include status, search, home feed, playlist list/detail/create/add/remove/delete, history read/clear, playback, queue, and controls; status includes account name/email, signed-in state, current title/URL, and playback state. The host also serves bundled APKs. Any nearby device that can reach the displayed address can use these routes; there is no access check in the inspected implementation. Text responses set wildcard CORS; raw LAN clients are not constrained by browser CORS. OPTIONS does not provide the full allow-method/header response, so wildcard alone does not prove every cross-origin browser POST succeeds. Do not treat CORS as access control.
- Current disclosure copy was updated in the working tree to state that selected data and controls are shared with reachable clients and that the current release has no pairing/request authentication. The active host status was localized, and its active color now uses the app accent resource.
- Keep the connection effortless across form factors: Android TubePocket discovers any compatible receiver and connects with one tap; a non-Android browser scans the receiver QR once. Issue a short-lived capability automatically and send it on every request; do not ask the user to type or solve a code. Check it on every read/write route, end access when the host stops, and show a persistent receiver-active indicator with a one-tap stop. Bind only to the intended interface where practical and avoid wildcard CORS unless required. Verify expiry, stop, network change, and denied unpaired requests.
- This is a source-confirmed local-network design finding, not a claim that the endpoint is exposed to the public internet. Review applicable YouTube terms for any use of content or service data: [YouTube Terms of Service](https://www.youtube.com/t/terms).

### 7. Settings, account, and privacy

- Settings include app language, account/session-related controls, and battery-optimization guidance for background audio. Guest cookie import is not technically dependent on battery optimization; the original dialog reused its one neutral-button slot and hid import when optimization was active. The inspected working tree now exposes Import cookies independently and keeps Allow background as a separate action.
- Guest account actions now sit at the top of a scrollable dialog body: Browser sign-in, Import cookies, Allow background when relevant, and Cancel remain independently visible. The sign-in explanation discloses selected account data/control sharing while the TubePocket receiver is active.
- Sign-out now invalidates pending feed/playlist callbacks, clears the active remote playlist, and prevents an in-flight account-profile response from saving profile metadata after the stored cookie session changes. This closes a source-confirmed stale-callback race; it has not yet been exercised with a signed-in MUMU account.
- Sign-out now clears the app's WebView cookies and WebStorage in addition to the OAuth store. This reduces leftover web session state. Stored cookie material remains in ordinary app-private SharedPreferences rather than an app-layer encrypted store; evaluate Android Keystore-backed protection if the threat model warrants it. [Android Keystore](https://developer.android.com/privacy-and-security/keystore).
- Privacy, terms, and landing-page copy were revised to describe direct online requests, local storage, and TubePocket receiver sharing more accurately. Treat website policy text as product disclosure, not as a security boundary.
- Android Media3 guidance recommends a `MediaSessionService` for background playback/session integration; compare the current playback service lifecycle and notification/session behavior with the current official guidance before changing it: [Media3 background playback](https://developer.android.com/media/media3/session/background-playback).

### 8. Layout, accessibility, and visual judgment

- The captured MUMU UI uses a coherent dark palette and teal accent. Its top tab strip and search bar remain visible in landscape. Guest Home gives a clear start point; empty Queue has a Browse videos action; Playlists explains local and account options; History and Shorts have centered empty text with no direct next-step action. The large unused space is calm but makes empty screens feel unfinished on a wide viewport. Add a Browse action to History and a clear account/local-playlist CTA to empty Playlists; relabel the Shorts CTA as described above.
- Grid columns switch at approximately 640dp and 1100dp; there is no card-width cap in the reviewed path. Side-by-side player/dock depends on landscape and roughly 840dp width plus 480dp height. Validate actual window size, not device model alone.
- The current one-column layout below 640dp and multi-column jump at breakpoints can create very wide cards or abrupt density changes. Add a max card width, test 320dp through tablet widths, and use Android window size classes to drive layout. [Android window size classes](https://developer.android.com/develop/ui/views/layout/use-window-size-classes).
- Main touch-target gaps found in static review: voice Stop about 28dp; receiver QR/Stop about 28dp; remote Disconnect about 26dp; clipboard dismiss about 36dp. A ~34dp row is hidden in the inspected XML and is not included as a live control. The refresh control was not treated as a confirmed gap because its minimum width and padding make its effective target larger.
- Test 200% font scale, TalkBack labels/order, keyboard focus, contrast, landscape, split-screen/resizing, and Vietnamese text wrapping. Android Views guidance recommends 48dp touch targets: [Android Views accessibility](https://developer.android.com/guide/topics/ui/accessibility/views/apps-views).
- Receiver active status used hardcoded English before this pass; the inspected working tree now uses a localized resource. Other hardcoded labels may remain and need a locale sweep.

## Prioritized findings

| Priority | Finding | User impact | Recommended closure |
|---|---|---|---|
| P1 | A reachable nearby device can currently use receiver routes, including account/history reads and playback controls | Private metadata and playback controls are exposed on the local network while the receiver is on | Add automatic, short-lived receiver-issued access to every route; keep start/scan/stop one-step and test expiry/revocation |
| P1 | Offline work is volatile; failed jobs disappear and killed transfers can leave hidden scratch files | Jobs may disappear after process death; users can miss failures and lose storage to orphan partials | Persist job state/outcomes, recover work, re-resolve/retry, expose failure/cancel states, and sweep stale partials |
| P1 | Account/session state is inferred from cookie presence | Expired/rejected sessions can look signed in and produce confusing empty/error screens | Validate account requests and offer refresh/sign-in recovery |
| P1 | Current account sign-in is an embedded Google WebView cookie-capture flow; native Google identity is not a replacement for the saved YouTube cookie session | Google sign-in can be blocked in embedded WebViews; a native flow alone would leave current private-feed, playlist, and authenticated-player requests unauthenticated | Choose between native OAuth plus YouTube Data API quota/feature changes and retaining the cookie-backed behavior with its support risks; see `google-account-signin-feasibility.md` |
| P2 | Playlist/feed failure, loading, and pagination states are uneven | Users can mistake request errors for empty content; playlist refresh can discard visible items | Keep inline request state, preserve old items on refresh failure, and implement available continuation |
| P2 | Phone queue reorder and History remove/clear UI are absent | Core library management is incomplete | Wire supported store operations into visible, accessible actions |
| P2 | Small interactive targets and unverified font/window adaptation | Harder use with motor/accessibility needs and on large/split windows | Expand hit areas; test 48dp targets, TalkBack, 200% text, adaptive breakpoints |
| P2 | Comments/player dock can stale or close during rotation/fullscreen transitions | Context and navigation state can be lost | Define state transitions and add lifecycle/runtime coverage |
| P3 | Main activity has a broad responsibility surface; no conventional Android test suites were found in this pass | Changes are harder to isolate and regressions are harder to catch | Extract feature controllers/repositories; add targeted automated tests as a planned follow-up |
| P3 | Website privacy/terms copy had under-described receiver behavior | Users could misunderstand local sharing | Updated copy in this working tree; keep it synchronized with future route/security changes |

## Improvements made during this audit

- Search failures now render the failure message rather than the no-results message.
- Sign-out clears WebView cookies and WebStorage in addition to OAuth state.
- Receiver active state uses a theme resource for color and a localized status string in English and Vietnamese.
- Guest cookie-file import is available regardless of battery-optimization status; the separate “Allow background” action remains available in the dialog when needed.
- Signed-out invalidation increments feed and playlist request generations, clears the active remote playlist, rejects late playlist/profile UI callbacks, and makes account-profile persistence conditional on the cookie session that started the request.
- `privacy.html`, `terms.html`, and `index.html` now describe local TubePocket receiver data/control sharing more accurately and remove the “without external API quotas” claim. Terms/privacy page dates were updated to the audit date.
- Preserved all pre-existing uncommitted user work, including comments UI/repository/request-gate and tablet/search layout changes.

## Verification performed

- Built both TubePocket and TubePocket TV debug APKs with the cached Gradle 9.8.1 distribution and `D:\android-sdk` scoped to the build process. Both builds succeeded; Gradle reported future Gradle 10 deprecation notices.
- `git diff --check` passed; Git printed only a line-ending normalization warning for `MainActivity.java`.
- Compiled `CommentsRequestGate.java` and `qa/CommentsRequestGateQa.java` with `javac`, then ran the QA probe successfully.
- Installed/launched the latest TubePocket mobile debug APK on MUMU at `127.0.0.1:7555`. Verified guest Home, empty Playlists, guest Shorts sign-in state, empty Up Next, search result cards, add/clear queue behavior, empty History, the guest account dialog actions, and the new remote dialog order. No playback or audio was started. Earlier smoke coverage also checked the Vietnamese setting and restored device-language mode.
- Installed both phone and TV debug APKs on that one MUMU instance. The TV receiver started; Android NSD registration and browse failed in the emulator platform with `DNSServiceRegister -65563` and `DNSServiceBrowse -65563`, so discovery across separate devices remains unverified. Repeated the manual local-address connection with the final APK hashes recorded in `audit-evidence/mumu-remote-test.md`; the phone fetched receiver idle status and displayed its remote controls. This did not test video handoff.
- Captured MUMU Home, Shorts, Playlists, Up Next, empty Queue, one-item Queue, search cards, cleared Queue, History, account dialog before/after, and device/build details in `audit-evidence/`. A concise step log is `audit-evidence/mumu-smoke.md`; build and comments-gate probe logs are saved beside it.
- Not runtime-verified on MUMU: video playback/handoff, comments network fetch, account sign-in/sign-out, NSD discovery across separate devices, offline transfers/process death, PiP/overlay, TalkBack, 200% font scale, rotation, or search network failure. The receiver's manual local-address status route was verified, but the emulator's NSD failure is not representative proof about a real LAN. The search failure branch is source/build verified only; the attempted airplane-mode broadcast was denied by Android, and network settings were restored.
- Prior QA reports from other environments are historical evidence and are not presented as this MUMU pass.

## Review method and limits

Ten GPT-6-Luna reviewer agents plus the primary pass (eleven perspectives) covered architecture, product flows, playback, data edge cases, accessibility, security/privacy, comments, QA coverage, and UI/content. Work was staged to fit available agent capacity; the highest available Luna reasoning setting was used because “Extra High” was not offered. Findings were reconciled by product impact; reviewers were not ranked as people. Source review cannot prove runtime network behavior or device-specific UX. MUMU results above are limited to the exact smoke steps listed.

## MUMU visual evidence

![Guest Home on MUMU](audit-evidence/mumu-home-final.png)

![Guest Shorts state on MUMU](audit-evidence/mumu-shorts.png)

![Empty Playlists on MUMU](audit-evidence/mumu-playlists.png)

![Up Next empty state on MUMU](audit-evidence/mumu-up-next-empty.png)

![One-item Queue on MUMU](audit-evidence/mumu-queue-one.png)

![Search cards and queue-add feedback on MUMU](audit-evidence/mumu-search-results-and-add.png)

![Queue returned to empty after the test item was cleared](audit-evidence/mumu-queue-empty-restored.png)

![Guest account dialog before the layout fix](audit-evidence/mumu-account-dialog-before.png)

![TubePocket mobile remote dialog with discovery first and address entry collapsed](audit-evidence/mumu-remote-dialog.png)

![TubePocket TV receiver with QR and browser URL active](audit-evidence/mumu-tv-host.png)

![TubePocket mobile connected to the TV receiver and showing idle status controls](audit-evidence/mumu-phone-connected.png)

![Guest account dialog after the fix](audit-evidence/mumu-account-dialog-final.png)

## Research references

- [Android window size classes](https://developer.android.com/develop/ui/views/layout/use-window-size-classes)
- [Android Views accessibility](https://developer.android.com/guide/topics/ui/accessibility/views/apps-views)
- [Android Media3 background playback](https://developer.android.com/media/media3/session/background-playback)
- [WorkManager persistent work](https://developer.android.com/develop/background-work/background-tasks/persistent)
- [Android Keystore](https://developer.android.com/privacy-and-security/keystore)
- [YouTube Terms of Service](https://www.youtube.com/t/terms)
