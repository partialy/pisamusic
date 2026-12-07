# Client request cache V1 — implementation checkpoint

Base: dev ef5b1d5e. Branch: feature/client-request-cache-v1.

## Implemented in first slice
- Android: injectable RequestCacheManager, dedicated SQLite request_cache.db, bounded memory LRU, positive-result TTL, Shanghai natural-day expiry, single-flight, disk-failure fallback; wired KG/WY/KW song searches, KG/WY playlist searches and categories, WY category lists, KG daily recommendation, Music Service song searches.
- Electron: PublicRequestCache in main process with dedicated SQLite database, bounded memory, TTL and single-flight; wired KG/WY song/playlist searches and categories, KG daily recommendation, Music Service song searches. The public gateway payload projector strips unrelated/account-specific fields before persistence, leaving the live response unchanged.
- Public keys do not contain account identity or Cookie. Network route and endpoint namespace, source, operation and parameters are separate. No playback/download link, quota, user or credential interfaces are connected to the new cache.
- Empty results are conservatively not persisted pending per-source verification. Daily entries expire at 00:00 Asia/Shanghai and a previous-day in-flight response cannot replace the next day's entry.
- Existing specialist caches and user databases are not migrated in this slice.

## Verification
- PM :app:compileDebugKotlin successful.
- Yixi TypeScript node project typecheck successful.
- Yixi cache unit tests: five passing (persistent reopen, source/page separation, single-flight, failure/empty exclusion, midnight boundary, cross-day in-flight isolation, public field projection).
- git diff --check successful.

## Remaining before V1 acceptance
- Server/Admin startup policy contract, dynamic rules, local settings and cache UI.
- Explicit refresh/bypass and stale-on-network-error support (including yesterday's recommendation presentation), foreground date rollover, version/clear generation guards, negative-cache validation, statistics, safe database recovery, physical disk limit and cleanup.
- Remaining public resources (public playlist details/tracks with verified visibility, all category/recommendation paths, hot search, lyrics, metadata, comments) and legacy Cache.kt migration; verify each upstream success and data-visibility contract.
- Use a logical service namespace instead of physical endpoint where interchangeable failover is guaranteed, and test route isolation.
- Android runtime and unit/instrumentation tests, end-to-end network request count and real response fixtures on both clients, review public projection compatibility, cross-module documentation and final regression.
- This checkpoint is not a complete V1 release; do not merge or publish until remaining requirements and acceptance tests are satisfied.


## Second slice (continuation)
- Added server clientRequestCache runtime config and bootstrap projection, Admin application-basics request-cache tab. Scalar controls cover global, PM, Yixi and daily toggles; per-operation TTL (0 disables), disk limits and epoch. Old clients can ignore the optional field.
- Both clients read current policy, recompute TTL from created time, isolate cache epochs, and provide independent request-cache settings, on/off, clear and session counters. Clear guards prevent old requests writing back.
- Added KG public playlist detail/track caching using response proof is_pri=0, is_publish=1, is_drop=0 and exact collection ID; KG track responses contain list_info in captured fixtures. No coalescing for unverified detail/track requests.
- Added KG category/recommendation lists and hot-search, Music Service public playlist search/categories/category/recommendation lists, KG/WY lyrics in PM and final lyric responses in Yixi, KG search suggestions, PM daily WY new-song component. Removed calls to the old generic memory Cache from KG/WY. Non-daily personalized WY recommendations are not publicly cached.
- Remaining: verify WY and Music Service playlist detail/tracks visibility contracts; foreground midnight UI refresh, explicit refresh/bypass and stale-result UI, short negative caching, per-source overrides, category cleanup, full storage recovery/physical limits and durable statistics; further metadata/comments coverage. Test real UI/runtime and response fixtures across all supported sources.
- This is still a development checkpoint, not ready to merge or publish.


## Third slice (continuation)
- Added bounded stale-on-transient-error handling for public search, categories, lists and lyrics; excludes daily recommendations and playlist detail/tracks, authorization and business errors. Admin staleOnError toggle controls this path. No yesterday-as-today fallback.
- Added persistent counters, operation-prefixed keys and category clear for both clients. Force refresh is supported by the cache core for non-daily operations; category clear is exposed to users. In-page forced-refresh wiring is still pending.
- Added source overrides via runtime config string-array rules (e.g. kg.songSearch=43200, qq.songSearch=0, kg.daily=1). Global and client switches still take precedence; daily remains fixed at Shanghai midnight.
- Added Shanghai date rollover checks to both PM home fragments and Yixi home view; no network polling within a day. Clearing stale daily UI on rollover, rejecting old-day UI responses. Dedicated Yixi recommendation subpage still requires rollover integration.
- WY public metadata contract confirmed in local NeteaseCloudMusicApi playlist_create.js (privacy 0 normal/10 private), playlist_privacy.js, and playlist_track_all.js (detail trackIds sliced then song/detail). Added public WY playlist detail cache in Yixi, and WY track cache in both clients with explicit public/no-cloud proof, exact ID/count/page-order check on a fresh authority response. Unverified results are returned live and not shared or persisted. Fresh proof adds one request on a qualifying track cache miss. PM link-import authority stays uncached for validation.
- Tests: Yixi request cache 13/13 including source overrides, stale exclusions, category clear, counters, and public WY track proof. PM targeted proof tests added; compile and test status recorded separately.
- Remaining: full actual network fixture/end-to-end UI and request-count verification, remaining source playlist visibility, metadata/comment coverage, legacy KW Yixi search, true negative caching, physical SQLite disk reclamation and recovery, user-visible stale marker, dedicated recommendation subpage rollover, actual in-page forced-refresh. Do not merge or publish until acceptance.


## Fourth slice (continuation)
- Yixi legacy KW search now uses the same public cache, separate legacy/system endpoint namespace, and a projected list of public song fields. All enabled search routes use request cache where their current gateway path is supported.
- PM extended Music Service lyric results (including QQ QRC/LRC) use the public lyric cache; absent/invalid lyrics are not written. No playback or download URL changes.
- PM home manual refresh bypasses the local KG recommendation playlist cache. Yixi home recommendation playlist refresh is wired through renderer, IPC and gateway bypass. Same-day daily recommendations are not forced to refetch. Existing Yixi home lists remain visible during refresh.
- Yixi dedicated daily recommendation view now checks the Shanghai date while active and on focus, rejects late responses and reloads at rollover.
- SQLite physical file size (including WAL/SHM) is used for both management UIs. Cache maintenance checkpoints WAL, compacts free pages and evicts old entries if above budget; explicit clear compacts immediately. Yixi open-time corruption recovery only rebuilds the dedicated disposable cache for SQLITE_CORRUPT/NOTADB (not generic IO errors). PM uses the platform SQLiteOpenHelper corruption behavior; no explicit Android WAL enablement added. Actual Android filesystem reclamation is not yet runtime-tested.
- Verification: PM compileDebugKotlin successful; Yixi node and Vue typechecks successful; Yixi cache suite 15/15 (including corruption rebuild and physical page reclamation), previous PM public WY proof tests 2/2. git diff --check successful.
- Remaining before acceptance: explicit empty-result negative cache with raw response proof; additional public comments/metadata paths (respect existing specialist cache and media URLs); extended playlist detail visibility, PM WY metadata (import authority must remain fresh); broader per-page refresh and stale UI indicator; performance of maintenance on real devices and actual API response fixtures/request counts. No release or merge yet.


## Fifth slice (continuation)
- PM/Yixi public KG/WY text comment lists (5 min) and replies (2 min), except personalized WY recommendation main lists and pages containing media or query-string avatar URLs. Comment data is never served stale. Added Admin controls and category clear options.
- KG raw public artist and track metadata cache (7 days), retaining existing specialist resolved metadata/match caches. Positive exact-ID validation; Yixi projects only known public DTO fields. Yixi KG top songs now use newSongs TTL (2h).
- Confirmed zero-result cache max 120 seconds, only with explicit business success, zero count and empty array (PM WY; Yixi KG/WY and legacy KW with validated system envelope). Missing fields, errors and unverified empty results are not persisted; negative entries never serve as stale. PM KG and remaining routes retain conservative non-caching because their current DTOs lack strict empty proof.
- KG import metadata now bypasses local detail cache, and multi-ID detail validation requires exact returned ID set. WY import authority remains live.
- Branch fast-forwarded to dev bb0a7ff9 with no path overlap, without committing cache changes or merging to the main tree. Bootstrap API docs and test script added.
- Verification: Yixi durable suite 19 tests plus temporary actual local KG capture smoke test (five response categories, 20 total passing); prior PM targeted WY public proof and empty proof tests passed; Server/Admin typechecks successful after fast-forward. Final regression results recorded below.
- Remaining: extended-source playlist detail visibility proof, full UI-level refresh coverage and stale-result indicator, true-device runtime/performance/live request-count verification. Existing specialist caches intentionally remain separate. Do not equate fixture checks with live network or Android instrumentation tests.


## Sixth slice (continuation)
- Added Refresh Playlist to PM KG/WY native action sheet and Yixi KG/WY detail menu. The forced request propagates through first page and subsequent pagination, bypassing local entries and attaching x-apicache-bypass to gateway requests; WY authority checks also attach the bypass. Existing content remains until new first page is available. Same-day daily behavior unchanged.
- Added foreground, rate-limited stale-cache notices via existing PmMessage and Yixi message/IPC; exclude lyrics and metadata requests from visible notices.
- Force-refresh flights are isolated from ordinary flights. Latest-write IDs prevent an older request from overwriting a newer result; a returned invalid forced playlist response evicts that exact cached request. No stale fallback for forced reads.
- Generic Music Service playlist/tracks responses expose track arrays, not authoritative public visibility; leave those routes live rather than invent a public proof. Previously public playlists can still change visibility between successful cache reads; TTL bounds that window, and link-import authority is fresh.
- Yixi request-cache test suite 21/21 including forced-refresh late-write/invalid-result eviction and stale-event tests; node and renderer typechecks pass. Android Kotlin/Hilt and targeted tests passed after header parameter repair; final rerun includes latest write-order guard. Server/Admin checks passed after the prior fast-forward, no Server/Admin code changed this slice.
- Connected devices identified (Android API 37 and 32). Both already contain the debug application, so no APK installed/replaced and no real network traffic or device storage changes were performed. Live UI and real request-count/performance validation remain open.
- Worktree base remains bb0a7ff9; no commit, push or merge back.


## Seventh slice (acceptance)
- Public daily recommendations use the anonymous client route before caching; any fallback that requires the user's third-party Cookie stays live and is never persisted as public data. This changes the recommendation source intentionally to preserve account-independent semantics, without introducing account partitions. The original per-user route is retained as fallback; upstream availability/actual daily stability still needs a live fixture check.
- Throttled persistent access-time updates to once/minute per memory entry, retained cumulative counters. Typed HTTP-status failures from Cookie clients are eligible for stale fallback only for 502/503/504. A later normal private-probe response cannot supersede an active forced refresh.
- Yixi cache tests 23/23. Real loopback HTTP acceptance: 20 concurrent reads + 20 repeated reads + one reopened SQLite read = 41 logical reads / 1 actual HTTP request (97.56% reduction vs uncached theoretical baseline); separate page adds one request, forced refresh adds one, HTTP 503 serves valid old data, HTTP 403 rejects. This is controlled test evidence, not production hit rate.
- Existing Yixi media-cache, sync, playlist-source-sync, download-metadata and home-announcement suites all passed (33 unique tests, playlist-source-sync rerun overlaps sync). Node and Vue typechecks passed.
- Android isolated APK and instrumentation APK built successfully. Device API 32 (192.168.9.29:5555): RequestCacheAcceptanceTest 2/2 passed; test uses real SQLite and a controlled loader, not real music-service calls. Build temporarily substituted .cacheacceptance applicationIdSuffix and RequestCacheAcceptanceRunner, then restored the Gradle source. The runner replaces App with plain Application for this test to prevent startup network work. Only the two isolated packages were installed/uninstalled; existing production/debug packages confirmed still present. No user DB accessed.
- No live upstream/user UI or sustained device performance test yet; no production release or merge. Generic extended-source playlist track arrays remain uncached without explicit visibility. PM/Yixi daily recommendation anonymous fallback behavior needs live validation.
