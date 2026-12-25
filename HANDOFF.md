# MariaRay — Engineering Handoff

## 1. Repository Overview

Multi-module Kotlin / Jetpack Compose & Compose Multiplatform repository (`settings.gradle.kts`):
- `:app` — Android application (`namespace = "com.mariaray.app"`, `applicationId = "com.mariaray.app"`, `minSdk = 26`, `compileSdk = 34`, `targetSdk = 34`).
- `:shared` — Shared Kotlin Multiplatform models, parsers, discovery helpers, and JVM desktop core runner.
- `:desktopApp` — Windows / Linux / macOS Compose Desktop shell.
- `iosApp/` — SwiftUI wrapper consuming `Shared.xcframework`.
- `version.properties` — `major=2`, `minor=1` (`versionName = "$verMajor.$verMinor.$buildNum"`).

## 2. Recent Major Changes Completed

1. **Antigravity Service Check**
   - Added `SanctionedService.ANTIGRAVITY` (`id = "antigravity"`, `probeUrl = "https://antigravity.google/"`) in both Android (`app/src/main/java/com/mariaray/app/data/model/ProxyModels.kt`, `DualCoreRunner.kt`, `CommonComponents.kt`) and `:shared` (`shared/src/commonMain/kotlin/com/mariaray/shared/model/ProxyModels.kt`, `JvmDesktopCoreRunner.kt`).
2. **Empty-Start + 5-Ring Hierarchical Recursive Fuzzy Tree Brain**
   - Removed hardcoded default pre-seeded subscription URLs so clients start clean and disperse discovery across a 250-query static catalog spread over 360° (8 angular sectors).
   - Implemented 5 concentric rings in `FuzzyCircleEngine`:
     - `Q` (Queries, 36 buckets)
     - `S` (Sources, 18 buckets)
     - `K` (Name Keywords, 18 buckets: learned working remark tokens + user Priority `+K` and Exclude/Blacklist `-K`)
     - `A` (Algorithms, 12 buckets)
     - `P` (Proxy Core, 8 buckets: recursive Phase-1 re-entry before outward exploration)
   - Wired Ring `K` priority steering into Ring `Q` query selection (`queryKeywordMatchScore`) and Ring `-K` filtering across Phase 1 Core, Tier 2, Tier 3, and full deep pipeline in `FastFilterEngine`.
   - Wired `MariaVpnService` to pass `currentNodeRemark` for passive connected throughput learning.
   - Fixed Ring `K` pill height ballooning by moving `Modifier.minimumInteractiveComponentSize()` onto an outer invisible `Box` wrapper.
3. **Self-Expanding Fuzzy Query Evolver (`✦`)**
   - Created `FuzzyQueryEvolver.kt` for 100% local, zero-LLM evolutionary query expansion:
     - **Keyword + Algorithm Fusion** (fuses Ring `+K` / learned remarks with hottest Ring `A` algorithm)
     - **Crossover** (recombines tokens from two high-reward parent queries)
     - **Contextual Mutation** (mutates winning queries, Telegram handles, site modifiers, freshness terms, or regex snippets)
     - **Live Result Mining** (`harvestSignalsFromResults` extracts real verified Telegram handles, GitHub owners, uncommon edge hosts, and recurring descriptive tokens from `SubLinkFinder.fuzzyParallelDiscover`)
   - Persisted `evolvedQueries` (capped at `180`, pruning lowest-scoring cold entries while keeping winners and brand-new hypotheses).
   - Updated `FastFilterEngine` to reinforce evolved queries via `FuzzyCircleEngine.findQueryById(...)`.
   - Added on-demand `AutoAwesome` (`✦`) button on `FuzzyCircleCard` (`vm::evolveFuzzyQueries`), `+N✦` counters, and `✦` labels inside Ring `Q` details.
4. **Compact Proxies UI**
   - Single-line compact header toolbar, single-line scrollable `ServiceReachabilityBadges` with tap-to-expand count pill, and guaranteed non-wrapping `ProxyNodeCard` action row.
5. **Nebula Fuzzy Cortex Visual Redesign**
   - Centralized frosted-glass cosmic palette and helpers in `ui/theme/Theme.kt`: `GlassSurface`, `GlassElevated`, `GlassDock`, `SpecularRim`, `KeywordRose`, `glassBorderBrush(...)`, `neuralGradient(...)`.
   - Preserved opaque `SurfaceNavy` / `SurfaceElevated` for `AlertDialog` and `DropdownMenu` readability.
   - Added `FuzzyAuraBackground` (`ui/components/FuzzyAuraComponents.kt`) responding to connection state & `focusAngleDeg` — **completely static when Idle**.
   - Wrapped `MainActivity` `Scaffold` in `FuzzyAuraBackground` with a floating frosted glass bottom dock and updated all 5 screens (`HomeScreen`, `ProxiesScreen`, `MeshScreen`, `DiscoverSubScreen`, `SettingsDiagnosticsScreen`) to transparent roots over the live aura.
   - Upgraded `CircularConnectRing` (3-orbit fuzzy core), `TrafficSparkline` (gradient stroke + live tip dot), `FuzzyCircleCard` (pauses pulse when inactive), `SectionCard` (shared across Discover & Settings), and `ProxyNodeCard`.
6. **Localization (`EN`, `FA`, `AR`)**
   - Added fuzzy brain & evolved query strings in `AppLanguage.kt` (English defaults), `StringsFa.kt`, and `StringsAr.kt`.

## 3. Key File Map (Android `:app`)

### Core Fuzzy Engine (`app/src/main/java/com/mariaray/app/core/fuzzy/`)
- `DiscoveryQueryCatalog.kt` — 250 static discovery queries across 8 sectors (`DiscoverySector`), angular projections, and `DiscoveryQuery` (`isEvolved`, `generation`, `origin`).
- `FuzzyKeywordMatcher.kt` — Tokenization, Unicode/flag/synonym bucketing (`0..17`), `+K` priority scoring, `-K` exclusion matching, and Ring-`Q` keyword steering.
- `FuzzyQueryEvolver.kt` — `EvolvedQuery` model + local evolutionary synthesis (`synthesizeBatch`, `mineFromVerifiedHits`, deduplication via `canonicalKey`).
- `FuzzyCircleEngine.kt` — Thread-safe singleton managing all 5 rings, persistence (`SharedPreferences` `"mariaray_fuzzy_circle"`, key `"fuzzy_tree_v2"`), recursive Phase-1 planning, `evolveQueriesNow`, `harvestSignalsFromResults`, `findQueryById`, and `StateFlow<FuzzyCircleSnapshot>`.

### Pipelines & Services
- `app/src/main/java/com/mariaray/app/SubLinkFinder.kt` — Multi-source search & `fuzzyParallelDiscover` (calls `pickNextExplorationBatch`, `recordQueryOutcome`, and `harvestSignalsFromResults`).
- `app/src/main/java/com/mariaray/app/core/engine/FastFilterEngine.kt` — Smart/full pipelines integrating Core loop, `-K` blacklist, `priorScoreForProxy`, `userKeywordPriorityScore`, and `findQueryById`.
- `app/src/main/java/com/mariaray/app/MariaVpnService.kt` — Foreground VPN service; calls `recordConnectedHealth` passively during active sessions only.

### UI & Theme (`app/src/main/java/com/mariaray/app/ui/`)
- `theme/Theme.kt` — Nebula Fuzzy Cortex palette, `glassBorderBrush`, `neuralGradient`, typography (`SpaceGrotesk`, `PlusJakartaSans`, `JetBrainsMono`).
- `components/FuzzyAuraComponents.kt` — `FuzzyAuraBackground` (zero animation when idle).
- `components/CommonComponents.kt` — `CircularConnectRing`, `TrafficSparkline`, `ServiceReachabilityBadges`.
- `components/FuzzyCircleCard.kt` — 5-ring radar canvas (static when inactive), uniform tappable ring pills, `+K`/`-K` drawer, evolved query button (`✦`), and `FuzzyCircleMiniBadge`.
- `screens/HomeScreen.kt`, `ProxiesScreen.kt`, `MeshScreen.kt`, `DiscoverSubScreen.kt` (defines shared `SectionCard`), `SettingsDiagnosticsScreen.kt`.
- `MariaViewModel.kt` — Exposes `fuzzyCircle: StateFlow<FuzzyCircleSnapshot>` and actions (`resetFuzzyCircle`, `evolveFuzzyQueries`, `add/toggle/remove/clearFuzzyKeyword`, `add/toggle/remove/clearFuzzyExcludedKeyword`).
- `i18n/AppLanguage.kt`, `StringsFa.kt`, `StringsAr.kt` — Localized UI strings.

## 4. Critical Invariants & Constraints

1. **Zero Idle Drain**: Never run infinite animations or background network/CPU tasks when disconnected/idle (`FuzzyAuraBackground` and `FuzzyCircleRadarCanvas` both guard `rememberInfiniteTransition` behind active flags).
2. **Thread Safety / Lock Ordering**: Inside `FuzzyCircleEngine`, never invoke `diffuseInRing(...)`, `evolveQueriesNow(...)`, `publishSnapshot(...)`, or `persistAsync(...)` while holding `synchronized(lock)`? (`diffuseInRing` and `publishSnapshot` acquire `lock` safely; keep `evolveQueriesNow` outside `lock` as currently written.) On `ConcurrentHashMap`, always use explicit `.containsKey(id)` (not `in` / `!in` — Kotlin warns/errors with `KT-18053`).
3. **48.dp Touch Targets & Test Tags**: Preserve `Modifier.minimumInteractiveComponentSize()` on compact clickable pill wrappers and keep existing `Modifier.testTag(...)` identifiers intact.
4. **Dialog/Menu Readability**: Keep `SurfaceNavy` / `SurfaceElevated` opaque for `AlertDialog` and `DropdownMenu` containers; reserve `GlassSurface` / `GlassElevated` / `GlassDock` for screen cards and floating dock.
5. **Signing & Build Config**: Do not touch `signingConfigs`, `debug.keystore*`, or `buildTypes` signing assignments in `app/build.gradle.kts`.
6. **Persistence Compatibility**: Keep defaults on every field of `FuzzyCirclePersisted` (e.g., `evolvedQueries: Map<String, EvolvedQuery> = emptyMap()`) so existing users migrate cleanly without losing learned memory.

## 5. Build & Verification Status

- Verified with `:app:compileDebugKotlin` / full Android build (`compile_applet`) — **succeeded** after adding the Nebula Fuzzy Cortex theme and Self-Expanding Fuzzy Query Evolver.
- No automated emulator tests are run in this cloud container; manual smoke testing on device/streaming emulator is recommended for:
  - Ring `K` `+K` / `-K` filtering & query steering
  - Manual `✦` evolution button & Ring `Q` drawer labels
  - `FuzzyAuraBackground` transition across `IDLE` → connecting → `CONNECTED` → `ERROR`
  - RTL rendering in Persian (`FA`) and Arabic (`AR`)

## 6. Suggested Next Steps

1. **Port Fuzzy Tree Brain & Query Evolver to `:shared`** so Desktop (`:desktopApp`) and iOS (`iosApp/`) benefit from the same 5-ring learning and self-expanding queries.
2. **Manual Search Result Harvesting**: Optionally call `FuzzyCircleEngine.harvestSignalsFromResults(...)` from manual `Discover` searches (`SubLinkFinder` / `MariaViewModel.runAdvancedSearch`) once results are verified.
3. **Evolved Query Management UI**: Allow users to inspect, pin, or prune individual evolved queries (`✦`) inside the Ring `Q` drawer and filter by origin (`KEYWORD`, `CROSS`, `MUTATE`, `HOST`, `TG`, `TOKEN`).
4. **Unit Tests (Robolectric / JVM)**: Add focused JVM tests for `FuzzyQueryEvolver` (dedup, blacklist enforcement, crossover, Telegram/GitHub owner extraction) and `FuzzyKeywordMatcher`.
5. **Complete `RU`, `TR`, `ZH` Fuzzy Strings**: Translate the newly added `fuzzy*` keys (currently falling back cleanly to English defaults from `AppLanguage.kt`).
