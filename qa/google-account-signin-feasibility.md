# Android Google account sign-in feasibility

Research date: 2026-12-26  
Scope: TubePocket mobile app's YouTube account sign-in, account-backed features, and the requirement to avoid YouTube Data API quota use.

## Verdict

I found no documented/supported Google sign-in path that meets all three requirements at once:

1. select an existing Android Google account without the YouTube web sign-in flow;
2. keep the current YouTube account features; and
3. guarantee that those features consume no YouTube Data API quota and have no quota limit.

Android's current native identity flow can authenticate a user to TubePocket. A separate authorization flow can get an OAuth token for documented Google APIs. Neither flow produces the YouTube web cookies and SAPISID value that the current account implementation requires. The documented YouTube Data API route has project-level quota. A quota extension is possible after review, but it is not unlimited.

## Current implementation in this worktree

- `ui/YouTubeWebSignInActivity` opens `accounts.google.com/ServiceLogin` in an embedded WebView, with a YouTube continuation URL (`src/main/java/vn/local/tubepocket/ui/YouTubeWebSignInActivity.java:41-48`). It clears that WebView cookie store before navigation (`:199-206`), then reads YouTube-origin cookies after the user reaches a YouTube page and saves the cookie header plus SAPISID (`:209-260`). The current UI is an in-app WebView, rather than a Chrome tab.
- The alternate sign-in action imports or pastes a cookie header (`ui/MainActivity.java:4904-4912,4947-5005`). `YouTubeCookieAuth` requires SID and SAPISID-family cookies and creates a `SAPISIDHASH` request header; it does not create OAuth access tokens (`auth/YouTubeCookieAuth.java:25-80`).
- `OAuthStore` is named for a previous design but currently stores cookie header and SAPISID in app-private preferences. It removes legacy OAuth token preference keys when saving or clearing a session (`auth/OAuthStore.java:9-29,32-46,93-105`).
- Account requests use YouTube web-client `youtubei/v1` routes with the stored cookies and SAPISIDHASH: account menu/profile, personalized home and subscription fallback, playlist aggregation/library, playlist contents, continuations, and add-to-playlist (`extractor/YouTubeAccountApi.java:41-44,562-724,849-867`). The repository also has an authenticated `youtubei/v1/player` fallback for extractor failures (`extractor/YouTubeRepository.java:1125-1253`). These are not YouTube Data API v3 calls. They are web-client endpoints, so their behavior and availability should not be described as unlimited or guaranteed.
- The module currently has no Google Identity Services / Credential Manager dependency and the manifest does not request Google Account access. The existing sign-in implementation therefore cannot silently use the device's signed-in account today.

## What Google's supported Android flows provide

- **Credential Manager / Sign in with Google:** native account selection and an ID token/profile for signing in to TubePocket. Google's Android guide describes this as authentication and profile sharing; it directs apps that need Google account data/API access to the separate AuthorizationClient flow. It does not document a way to read another app's YouTube WebView/YouTube-app cookies.
- **AuthorizationClient:** asks the selected user for specific OAuth scopes so the app can call Google APIs. For YouTube account data, that means the documented YouTube Data API and its OAuth scopes. It produces API authorization; it does not replace the current `Cookie` + `SAPISIDHASH` contract used by TubePocket's `youtubei/v1` requests.
- Google's Android guidance explicitly separates authentication from authorization and recommends Credential Manager for the former and AuthorizationClient for the latter: [Authorize access to Google user data](https://developer.android.com/identity/authorization) and [Sign in with Google](https://developer.android.com/identity/sign-in/credential-manager-siwg).
- The current Google sign-in runs inside a developer-controlled Android WebView. Google's Sign in with Google guidance says embedded WebViews are not supported for sign-in, and the OAuth policy disallows authorization requests in developer-controlled embedded user-agents. This creates a current reliability/policy concern; it does not prove every existing sign-in attempt is blocked. See [Sign in with Google best practices](https://developers.google.com/identity/siwg/best-practices) and [OAuth 2.0 policies](https://developers.google.com/identity/protocols/oauth2/policies).

## Quota and feature-parity impact

- YouTube Data API quota belongs to the Cloud/API project. Signing in with a different end user's Google account does not create an independent unlimited quota for that user. Google's current quota page lists default daily buckets (including 100 `search.list` calls and 10,000 units for other methods combined); API calls incur cost, and quota increases require an audit/request: [YouTube Data API quota calculator](https://developers.google.com/youtube/data/determine_quota_cost) and [quota/compliance audit process](https://developers.google.com/youtube/data/guides/quota_and_compliance_audits).
- Some current account operations have documented API equivalents, such as reading private playlists with OAuth. Writes such as `playlistItems.insert` consume quota. The documented `activities.list?home=true` endpoint is deprecated and returns an empty response; playlist details/items for Watch Later and watch history also return empty results. The documented API therefore does not establish parity with the current `FEwhat_to_watch` home feed, Watch Later, Shorts, YouTube web account menu, or authenticated player fallback. The current InnerTube routes are supplying those behaviors in the app. See the [activities.list reference](https://developers.google.com/youtube/data/reference/rest/v3/activities/list) and [API revision history](https://developers.google.com/youtube/data/revision_history).
- Google's YouTube API terms prohibit attempting to exceed or circumvent quota limits. The developer policies also say not to use undocumented APIs without express permission. Therefore do not shard Cloud projects, rotate user/API credentials to manufacture more quota, or treat an undocumented endpoint as a supported no-quota replacement. These sources define the boundaries; they do not provide a guarantee that the current web-client routes are allowed or stable.
- A move to YouTube API Services also needs a product-policy review: the published developer policies restrict API clients from enabling offline copies/offline playback and background playback. TubePocket currently has offline and background playback features. This is a review blocker for an API migration plan, not a legal determination about the current app. See the [YouTube developer policies](https://developers.google.com/youtube/terms/developer-policies).

## Feasible product routes

| Route | Native Android account selection | Current account feature parity | YouTube Data API quota | Assessment |
| --- | --- | --- | --- | --- |
| Keep current cookie sign-in | No; user completes YouTube sign-in in the embedded WebView or imports cookies | Current implemented web-account behaviors remain available while the session works | No Data API v3 calls identified in these account paths; web endpoints can still rate-limit or change | Preserves current behavior, does not meet native sign-in request, has no unlimited-service guarantee, and the embedded WebView is not supported by current Google sign-in guidance |
| Credential Manager + AuthorizationClient + YouTube Data API | Yes | Partial; only documented resources and operations, with unsupported/missing web-feed behaviors to redesign | Yes; project quota applies | Supported native route, but fails the no-quota and full-parity requirements |
| Native Google sign-in token sent to current InnerTube routes | Yes | Not established | No public quota model established | No documented token-to-SAPISID exchange or supported authorization contract was found; not a valid implementation plan |

## Recommendation for the requested constraints

Do not replace the WebView cookie flow with Credential Manager while claiming the existing YouTube features will continue working. That would authenticate the TubePocket user but leave the actual account requests unauthenticated. Do not route all current account features through YouTube Data API while claiming there is no quota.

To use native account selection, the product requirement must change to accept YouTube Data API quota and a reduced/changed account feature set. To keep today's account-backed behavior without documented Data API calls, the current YouTube web sign-in/session dependency remains; there is no supported Android-account-to-YouTube-cookie bridge in the inspected code or official Google Android identity docs.

## Official references

- [Android: Authorize access to Google user data](https://developer.android.com/identity/authorization)
- [Android: Sign in with Google using Credential Manager](https://developer.android.com/identity/sign-in/credential-manager-siwg)
- [Google: Sign in with Google best practices](https://developers.google.com/identity/siwg/best-practices)
- [Google OAuth 2.0 policies](https://developers.google.com/identity/protocols/oauth2/policies)
- [YouTube Data API quota calculator](https://developers.google.com/youtube/data/determine_quota_cost)
- [YouTube Data API quota and compliance audits](https://developers.google.com/youtube/data/guides/quota_and_compliance_audits)
- [YouTube Data API activities.list](https://developers.google.com/youtube/data/reference/rest/v3/activities/list)
- [YouTube Data API revision history](https://developers.google.com/youtube/data/revision_history)
- [YouTube API Services Terms of Service, section 15](https://developers.google.com/youtube/terms/api-services-terms-of-service)
- [YouTube API Services Developer Policies, undocumented services](https://developers.google.com/youtube/terms/developer-policies/#undocumented_services)
- [YouTube Data API: playlists.list](https://developers.google.com/youtube/data/reference/rest/v3/playlists/list)
