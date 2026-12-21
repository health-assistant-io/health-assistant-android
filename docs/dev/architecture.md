# Architecture

> The technical reference for the Health Assistant Android companion app.
> For the UI patterns deep-dive, see [UI.md](./UI.md). For the build/test
> commands + per-session orientation, see [`android/AGENTS.md`](../android/AGENTS.md).

## 1. Overview

An **offline-first** Android companion app for a self-hosted [Health
Assistant](https://github.com/health-assistant-io/health-assistant) instance.
It reads on-device health data via Android **Health Connect** (36 types),
pushes it through the **Health Assistant Bridge** integration, and lets the
user view biomarkers, examinations, documents, medications, and
notifications — entirely native, without opening the PWA.

**Key properties:**
- **Single connection identity.** One bridge integration instance = one
  patient. The app holds `base_url + integration_id + api_secret` (never
  the user's login token). Multi-patient = multi-connection (switcher).
- **Offline-first.** Every local event is persisted to a SQLite outbox +
  enqueued atomically. The `SyncCoordinator` drains in bounded batches,
  signs each request (HMAC-SHA256), retries with full-jitter backoff, and
  dead-letters permanent failures.
- **Privacy-first.** No third-party cloud. UnifiedPush (self-hostable) is
  the default push transport. Credentials at rest in
  `EncryptedSharedPreferences` (Keystore-backed). R8 + resource shrinking
  in release (7.5 MB APK). App-lock (biometric + PIN) gates the whole UI.
- **Native-first.** Native Compose owns all daily flows (Home, Records,
  Inbox, Profile, the streaming AI assistant with read-only HITL cards)
  including the biomarker charts (Vico: time axis, dots,
  reference-range band). Rich web surfaces (knowledge graph, analytics,
  write-card approval) open in the browser via Custom Tabs
  (`web/WebAppLauncher`) — the in-app asset WebView was removed with the
  deprecated "Advanced charts" screen.

## 2. Two-repo model

```
Health-Assistant/                         # parent (NOT a git repo)
├── core/   # git: backend + integrations + frontend + Kotlin SDK
│   ├── backend/                          # FastAPI + SQLAlchemy + Celery
│   ├── frontend/                         # React/Vite PWA
│   └── integrations/health-assistant-bridge/
│       ├── provider.py                   # the bridge read/management/mutation paths
│       ├── kotlin-sdk/                   # io.healthassistant:kotlin-sdk:0.4.0
│       ├── docs/                         # the wire contract (api-reference.md, etc.)
│       └── manifest.json                 # advertises sdks.kotlin = 0.4.0
└── app/    # git: THIS repo (the Android app)
    ├── shared/                           # KMP shared core (pure Kotlin, JVM-tested)
    ├── android/                          # Gradle composite root (:app + includeBuild)
    └── docs/                             # this file + UI patterns + support docs
```

- App code (`app/android`, `app/shared`) commits in `app/`.
- Kotlin SDK + bridge backend + bridge frontend commit in `core/`.
- Composite builds: `app/android/settings.gradle.kts` includes both
  `includeBuild("../shared")` + `includeBuild("../../core/.../kotlin-sdk")`.
  A local edit in either is picked up by the next `./gradlew build` — no
  publish step.

## 3. Module structure

### `app/shared/` (KMP shared core — `commonMain` + `jvmMain`)

`commonMain` is platform-neutral and compiles for `jvm()` + `linuxX64()`;
JVM-only I/O (`BridgeClient`, `BridgeSyncSender`, `BridgeReads`/`BridgeUploads`,
repositories) lives in `jvmMain`. The boundary and the ports a second platform
must implement are specified in
[`docs/MOBILE_PLATFORM_CONTRACT.md`](../MOBILE_PLATFORM_CONTRACT.md).

| Package | Responsibility |
|---|---|
| `sync/` | Outbox + state machine (`PENDING → IN_FLIGHT → SYNCED | DEAD_LETTER`), `SyncCoordinator` (1000-record grouped batches, full-jitter backoff, dead-letter), `BridgeSyncSender`, `MutationQueue` (durable create/update/delete with typed outcomes + conflict policy), `HealthSyncPipeline` (source.read → mapper → enqueue) |
| `healthconnect/` | `HcType` enum (36 types with LOINC/custom codes), `RawSample`, `HealthConnectMapper` (HcType → `ClientRecord`) |
| `source/` | `HealthDataSource` plugin contract + `ManualEntrySource` (inert; manual readings are queued through the durable outbox) |
| `onboarding/` | `ConnectionCredential` + QR / deep-link / manual parsers |
| `data/` | `BridgeReads` (typed readers: examinations, observations, biomarkers, documents), `BridgeUploads`, `DocumentSummary`, `ExaminationSummary`, `HomeDashboardBuilder`, `DashboardLayout`, `ObservationCache` interface |
| `data/cache/` | Cache contracts + rows: `ObservationCache`, `BiomarkerCache`, `ExaminationCache`, `DocumentCache`, `ClinicalRecordCache`, `NotificationCache`, `CacheMetaStore` (staleness) — connection-scoped, Room-backed reactive caches |
| `alerts/` | `AlertRule` + `AlertOp` + `Breach` + the pure evaluator (time-window evidence + cooldown semantics) and `outboxItemToPoint` (push-hook mapping) — M5 local threshold alerts |
| `chat/` | Chat wire DTOs + SSE frame parser + turn reducer, the trust-boundary text sanitizer, `ask_user` card projection and the `ChatGateway` contract |
| `devices/` | Device catalog (schemaVersion 1) models + defensive parser + bundled JSON snapshot (`DefaultDeviceCatalogJson.kt`) generated from core `devices.json` by `scripts/sync-device-catalog.py`; signed bridge `GET /catalog` parser/mapper (`RemoteCatalog`, `RemoteCatalogParser`, `BridgeCatalog`) tolerant to unknown fields, size-capped and typed-unavailable |
| `analytics/` | CGM analytics payload (`schemaVersion` 1) — `Cgm*` typealiases over the generated `bridge-models` `CGM*` types, defensive parser (`CgmAnalyticsParser`) and signed bridge `GET /analytics/cgm` client (`BridgeCgmAnalytics`) — unknown-field tolerant, nullable SD/CV and AGP statistics, 48 half-hour bins, typed unavailable/malformed results, 256 KiB cap |

**Device catalog.** `shared/devices/` mirrors the core `devices.json` schema:
devices carry per-platform routes (`health_connect`, `cloud`, `gadgetbridge`,
`apple_export`, `healthkit`), status lives on the route, and cloud routes name
an `integrationId`. The parser is forward-tolerant so an old build survives a
newer core catalog: unknown fields are ignored at every object level, a higher
`schemaVersion` is parsed best-effort, and an unknown enum value skips only the
affected route or device; malformed documents throw `DeviceCatalogException`
instead of crashing. The bundled snapshot (`defaultDeviceCatalogJson` /
`defaultDeviceCatalog()`) is generated from core
`backend/app/extensions/catalog/devices.json` by
`scripts/sync-device-catalog.py` — `--check` fails when it is stale (normalized
JSON comparison), and `--source` / `--core-dir` / `HA_CORE_DIR` point at another
core checkout. The same script copies the bridge conformance fixture
`integrations/health-assistant-bridge/conformance/fixtures/catalog.json` into
`shared/src/jvmTest/resources/fixtures/catalog.json` for the golden parser test
and checks it in `--check`.

**Remote catalog refresh.** `BridgeCatalog.fetch(client)` calls the signed
`GET /catalog` route over the shared `BridgeClient`. `ServerFeature.CATALOG`
gates on `surface_flags.catalog`: when the handshake reports the flag off the
route is skipped; old servers without `surface_flags` are still probed and a
404/400, `feature_disabled`, or malformed/oversize >256 KiB answer resolves to
a typed `CatalogRefreshResult.Unavailable` that keeps the bundled catalog
silently. The body read is capped (Content-Length precheck plus a bounded
channel read; the server-side 256 KiB cap and HMAC transport remain the
primary defence). `RemoteCatalogParser` maps the response's embedded device
catalog through the existing `DeviceCatalog` parser and merges the
integration/installed overlay (installed, enabled, updateAvailable,
requiresCoreUpgrade, incompatible, revoked). The app keeps the last-good
overlay in a DataStore cache (`DeviceCatalogCache`, keyed by connection id +
base URL + catalog ETag/version, cleared on connection purge/server change).
The ViewModel attempts a refresh on every open and on the manual refresh
action (hidden when not connected) with a single in-flight guard; the 6-hour
TTL only seeds the pre-refresh stale marker, and a failed refresh immediately
marks a cached overlay stale. Fallback to the bundled catalog is silent.

**CGM analytics.** `BridgeCgmAnalytics.fetch(client, days, timezone, …)` calls
the signed `GET /analytics/cgm` route (query params URL-encoded over the shared
`BridgeClient`). `ServerFeature.CGM_ANALYTICS` gates on
`surface_flags.cgm_analytics`: when the handshake reports the flag off the route
is skipped; old servers without `surface_flags` are still probed, and a
404/400/403, `feature_disabled`, a 429/408, a 5xx or transport error resolves to
a typed `CgmAnalyticsResult.Unavailable` so the glucose screen keeps its raw
curve with no error UI. A malformed or oversize (>256 KiB) 2xx body is a typed
`CgmAnalyticsResult.Malformed`; response bodies (2xx and error) are read through
the same bounded reader as `BridgeCatalog` (Content-Length precheck + bounded
channel read, cancel on overflow). `CgmAnalyticsParser` ignores unknown fields
at every level, requires the schema's top-level fields (`schemaVersion` 1,
`patientId`, `window`, `source`, `unit`, `thresholds`, `metrics` present and
nullable, `agp`, `quality`, `disclaimer`) with missing or invalid ones a typed
`Malformed`, keeps nullable SD/CV and AGP bin statistics (`null` for empty
bins), skips invalid AGP bin rows individually, and requires at least one
valid bin when `agp.available` is true. The golden fixture
`shared/src/jvmTest/resources/fixtures/cgm_analytics.json` is a byte copy of
the core bridge conformance fixture
(`integrations/health-assistant-bridge/conformance/fixtures/cgm-analytics.json`),
synced by `scripts/sync-cgm-fixture.py`: pass `--core DIR` or set
`$HA_CORE_DIR` (relative to the app repo root; no implicit fallback), and
`--check` exits 1 when the bundled copy is missing or differs without writing.
CI (`ci.yml`) and the release workflow (`release.yml`) pin core at `v0.18.1`
and run both bundled-data drift gates before the Gradle build
(`HA_CORE_DIR=../core python3 scripts/sync-cgm-fixture.py --check` and
`python3 scripts/sync-device-catalog.py --core-dir ../core --check`). The
`Cgm*` analytics DTOs are typealiases over the generated `bridge-models`
`CGM*` types (`CgmWindow = CGMWindow`, `CgmAnalytics = CGMResponse`, etc.),
while the bounded, defensive `CgmAnalyticsParser` remains the decoder and keeps
its unknown-field tolerance, nullable SD/CV and AGP-bin guards.
`GlucoseViewModel` loads analytics independently from the raw daily
observations (period state 7/14/30/90, default 14, stale/cancel guard on period
changes and retry); `GlucoseScreen` replaces the old server-analytics notice
with the analytics card (summary metrics, thresholds, GMI caveat, burden,
quality, Compose `Canvas` AGP chart with content description, insufficient-AGP
reason-aware state, disclaimer) rendered beside the Loaded/Empty/Error raw
states and using the payload's unit and localized hour labels; it renders only
server values.

### `app/android/app/` (Jetpack Compose)

| Package | Responsibility |
|---|---|
| `HAApplication` | Koin startup, periodic `SyncWorker`, 7 notification channels, `AppLockManager` init |
| `MainActivity` | `FragmentActivity` (for BiometricPrompt), AppLock gate (`isLocked` StateFlow), `ProcessLifecycleOwner` observer for the 60s grace window |
| `data/` | `CredentialStore` (EncryptedSharedPreferences), `RoomOutboxStore` (Phase C, encrypted Room — replaces the plaintext `SqliteOutboxStore`), `ConnectionRepository`, `DocumentOpener` (FileProvider + remembered viewer), `AppLockManager` (biometric + PIN + SHA-256 hashed PIN in EncryptedSharedPreferences), `DatabaseKeyProvider`/`DatabaseMigrator` (Phase C SQLCipher key + one-shot migration), `cache/` (Room DB + DAO) |
| `source/` | `HealthConnectSource` (36 HC record types → `RawSample`), `SourceRegistry`, bounded 30-day contributor scan (`HcContributorScan`) for Connected apps |
| `settings/` | `SyncSettings` + DataStore, `SyncSettingsScreen`, `HealthConnectPermissions`, `UiPreferences` (a11y) |
| `devices/` | Device catalog link allowlist + filter helpers (`DeviceCatalogLinks`, `DeviceCatalogActions`), `DeviceHealthSource` / `DefaultDeviceCatalogSource`, and `AndroidDeviceHealthSource` (Health Connect grants + contributor scan, PackageManager label/icon with package fallback) — W6; DataStore last-good overlay cache (`DeviceCatalogCache`) + bridge refresh orchestrator (`DeviceCatalogRepository`) — W5-A2 |
| `alerts/` | `AlertRulesRepository` (DataStore-backed rules), `AlertEngine` (cache subscription + `onSyncedItems` evaluation, pure Kotlin), `AlertEngineHost` (per-active-connection engine lifecycle), `AlertNotifications` + `AndroidAlertNotifier` + `AlertPhrases` (`ha_alert` channel, plain-language breach text) — M5 |
| `monitoring/` | `SyncMonitorRepository` (StateFlow), `SyncScreen` (plain-language) |
| `work/` | `SyncWorker` (read-then-drain loop, chained passes, live progress), `SyncScheduler`, `SyncNotifications` |
| `ui/` | AppRoot (NavHost + 5-tab bottom bar), all screens/routes/ViewModels (see §5), `theme/`, `components/`, `navigation/` |
| `chat/` | Native streaming AI chat (W2.5): `ChatRoute`/`ChatScreen`/`ChatViewModel`, `VoiceRecorder`; read-only `ask_user` cards resolve over the bridge, write cards are previews with a web hand-off |
| `widget/` | M4 Glance home-screen widgets — Latest vitals (2x2), Single metric ring (2x1) + its configuration activity, Live heart rate (4x2, canvas sparkline); `WidgetDataRepository` (cache-only reads of the ACTIVE connection), `WidgetStateMapper` (pure JVM-tested cache→UI mapping), `WidgetRefresher` (30-min periodic, 1/min-capped re-render), token-mapped `WidgetTheme` |
| `web/` | `WebAppLauncher` + `webAppUrl` (Custom Tabs hand-off to the PWA — web dashboard, full record, write-card approval), `integrationsWebUrl` (the configured connection origin's Integrations page) |

**Devices & apps (W6).** `Profile › Devices & apps` (`HARoutes.DEVICES` →
`DeviceCatalogRoute` / `DeviceCatalogScreen` / `DeviceCatalogViewModel`) shows
the Health Connect connected apps and the device catalog. Connected
apps come from a bounded 30-day scan of every declared `HcType` entry that is
granted: one descending page of the newest 50 records per type via
`HealthConnectSource` (origin package → record types + newest record end time;
app label/icon via `PackageManager` with a package-name fallback; the screen
states the newest-50-per-type rule), plus a localized record-type label
mapping, a permission summary (granted/declared record-type permissions,
history and background-read status) and a review action that launches the
existing Health Connect permission flow. The catalog is `defaultDeviceCatalog()`
grouped by category with search/filter and expandable Android details derived
from route kind/status (never raw catalog research notes): `health_connect`
steps (or a planned notice), `cloud` status with a "Connect on your server"
action that opens only the stored credential origin's `settings/integrations`
page when the origin passes the https/allowed-cleartext + same-host + port
policy (falling back to the configured base URL; explained when no connection or
unverifiable origin), `gadgetbridge` guidance, and companion-app store links
opened only for Google Play (`id=<packageId>`) or the Apple App Store
(`/app/id<digits>`) over https (other links render as copyable text). iOS-only
devices are omitted; the copy states permissions are granted per record type
globally, not per app. When a signed connection exists, the ViewModel attempts
the signed bridge `GET /catalog` refresh on every open (and via the top-bar
refresh action, hidden when not connected, with one shared in-flight guard),
overlays remote devices and installed/enabled/incompatible/revoked/T1-update
status on cloud routes, keeps the bundled catalog visible immediately and falls
back to the cached last-good overlay (marked stale when refresh fails) or the
bundled catalog silently when the route is unavailable or the surface flag is
off. Old servers without `surface_flags` are still probed; 404/400 responses
are ignored silently.

## 4. The offline sync engine

The heart of the app. Every local event is persisted locally AND enqueued
in the outbox atomically. The engine drains it in bounded batches.

### State machine

```
PENDING ──▶ IN_FLIGHT ──▶ SYNCED        (success → delete row)
   ▲           │
   │           └──▶ PENDING             (transient → full-jitter backoff, attempt++)
   │           └──▶ DEAD_LETTER         (permanent → surface to user)
   └─ (requeue by user action)
```

### Two lanes

- **DEFAULT** (small JSON): `/sync` records, `/examinations` creates.
  Batched (1000 records merged into one `SyncPayload`).
- **LARGE** (document uploads): drained one-at-a-time from a content
  reference (local file path), NOT the bytes — so retries don't re-load
  megabytes into memory. Staged upload bytes are encrypted at rest with
  `EncryptedFile` (Keystore `ha_db_master_key`, AES-256-GCM) and decrypted only
  in memory at drain time; the staged file is deleted when the item settles
  (synced or dead-lettered).

### Mutation queue and conflict policy (BUG-012)

User mutations go through `MutationQueue` rather than calling the bridge inline.
**Medications, allergies and examination creates are wired (C0.5), as are
document uploads (LARGE lane, exam-linked or standalone `POST /documents`),
the W3.5 record edit paths (examination notes/date, medication dose/schedule/
stop, allergy, vaccine, clinical-event create/resolve/delete, doctor
edit/delete and document operations delete/re-extract/link/unlink/include).**
Clinical-event occurrences and doctor creates are the two deliberate
exceptions (see below). Every outbox row carries the
target `connectionId`; the drain resolves that row's client, so a write queued for
another patient is never sent with the previously active patient's credential. A
row with no `connectionId` predates the column and is dead-lettered
`connection_unknown` rather than guessed. Grouped `/sync` batches are split per
`connectionId`, so one request never mixes two patients. Claiming is one Room
transaction, the periodic work only enqueues the same one-time drain chain, and a
process-wide drain mutex serializes the passes — so two workers cannot claim or
send the same row. Every mutation gets a **client-generated UUID**
as its outbox id
(the idempotency key); `create`/`update`/`delete` return a typed
`MutationOutcome` and `status(id)` exposes the id, state and any conflict for the
Sync screen.

**Pending rows survive a process restart.** The ViewModel's pending list is not
the source of truth: on `init`, medications, allergies and examinations seed
their "pending" rows from the outbox with a payload-free query
(`OutboxStore.pendingPreviews(pathPrefix, limit, connectionId)` →
`PendingPreview(id, method, path, createdAt)`). The connection id is part of the
SQL predicate, so another patient's queued row is never even loaded. Only the id
and route are read — never the body/PHI — so a restarted app still shows that a
create is queued. If the row drained while the
app was closed it is gone from the store and disappears on the first refresh;
a row still PENDING stays visible.

- **Creates — client-wins.** Queued when the route accepts a client id.
  `create(path, buildBody)` generates the client UUID and passes it to
  `buildBody` so it is the item id *and* the body's idempotency key; a retried
  create is a no-op server-side. The two routes without a server dedup key use
  `attempt` instead (below).
- **Edits — server-wins with a visible conflict.** Attempted immediately. A
  `409`/`412` returns `Conflict` and is not queued, so a stale local edit never
  overwrites the server; the caller refetches. A transient failure queues the
  edit, and if the retry later conflicts the coordinator dead-letters it with the
  status code in `MutationStatus.deadReason` (`conflict = true`).
- **Deletes — online-only by default.** A transient failure returns `RetryLater`
  and is not persisted; a caller that explicitly wants an offline delete passes
  `queue = true`. A `404` is an idempotent success, both inline and for a queued
  `DELETE` (the drain settles it as synced). Document delete uses the offline
  path (`DocumentMutations.delete`): queuing the delete purges the cached row +
  downloaded byte immediately, so the device never keeps a stale copy.
- **Only idempotent mutations enter the queue.** A route qualifies when the
  bridge dedups on a client `id`/`client_request_id` (examination, medication,
  allergy and clinical-event creates; updates and deletes keyed by row id).
- **Two routes stay online-only on purpose.** Clinical-event **occurrences**
  (`POST /clinical-events/{id}/occurrences`) append a row per delivery, and
  `POST /doctors` ignores the client `id`, so neither has a server dedup key.
  Both use `MutationQueue.attempt`: a transient failure surfaces "needs a
  connection" and is never retried into a duplicate row.
- **Exam edit flag fallback.** `PUT /examinations/{id}` is gated by
  `BRIDGE_EXAM_UPDATE_ENABLED`. On load the app probes with an empty body
  (validation answers 400 on a live route, 404 on a disabled/absent one) and
  hides the edit affordance immediately for any 404; an in-flight refusal also
  surfaces `MutationIssue.FEATURE_DISABLED`, never a silent retry.

### The drain loop

`SyncWorker.doWork()` runs a read-then-drain **loop** (~5 min):
1. Read from Health Connect (bounded by the walking-window cursor).
2. Map via `HealthConnectMapper`.
3. Enqueue `/sync` items into the outbox.
4. Drain the outbox (DEFAULT + LARGE lanes).
5. If items remain, chain another pass via `SyncScheduler.syncContinue`
   (`ExistingWorkPolicy.APPEND_OR_REPLACE` — never cancels the in-flight run).
6. Live progress reported each batch.

### Health Connect read pipeline

```
Health Connect ──▶ HealthConnectSource ──▶ HealthSyncPipeline ──▶ OutboxStore
                  (walking-window read)    (map RawSample→ClientRecord)        │
                                                                                ▼
                          SyncCoordinator.drain() → BridgeSyncSender → POST /sync
                          (1000-record grouped batches, looped + chained)      │
                                                                                ▼
                                   Backend: FHIR Observation + telemetry split (is_telemetry)
```

### Two-way sync (Phase G — shipped)

The bridge's `GET /changes?since=<cursor>` returns a unified delta across
all data types (medications, allergies, vaccines, clinical events, documents,
examinations). The `PullSyncWorker` (30-min periodic + on-demand pull-to-refresh)
calls it via the SDK's `getChangesRaw`, hands the result to the pure-Kotlin
`PullSyncCoordinator` (`app/shared/sync/`) which **applies the delta before
advancing the cursor** — a crash mid-apply leaves the cursor untouched so the
next pass re-fetches the same window (idempotent). The DataStore-backed
`PullSyncRepository` persists the cursor and emits a `lastPullEpochMs` signal
that `HomeViewModel` collects (`drop(1)`) to re-fetch and
reflect PWA-side edits automatically. Push (HC → bridge) and pull
(server → device) are now both live; the push `SyncWorker` runs on its own
15-min cadence + `syncNow`, the pull `PullSyncWorker` on 30-min + `pullNow`
("Sync now" fires both). Conflict policy: server wins for clinical writes.

### Offline-first read cache (M0–M9 — connection-scoped SSOT)

Every read domain (observations, biomarker catalog, examinations, documents,
medications, allergies, vaccines, clinical events, notifications) is served
by a Single-Source-of-Truth repository: the UI observes a reactive Room
`Flow` (instant, offline, survives process death) and a `refresh()` writes
successful bridge fetches back into the cache. A failed or offline refresh
leaves the cache untouched — the user keeps the saved snapshot instead of an
empty/error screen.

### Timeline and search

`POST /timeline` and `POST /search` are bridge reads whose filters and query
travel in the **signed JSON body**, so care dates, cursors and search terms
never reach an access log. `TimelineRepository` (shared `commonMain`) pages
with the opaque cursor, deduplicates an overlapping page by `type:id`, and
persists one JSON snapshot per connection (`FileTimelineCacheStore`,
`filesDir/timeline_cache`); offline it serves that snapshot with a cached-at
marker, and a disabled (`404 feature_disabled`) or forbidden (`403`) route is a
named state that never falls back to "no records". `SearchRunner` refuses a
query under three characters client-side and reports no network as an offline
state; `groupSearchHits` labels every hit with its source and drops an unknown
type rather than showing it unattributed. The shell probes both routes once per
connection: a disabled timeline tab is removed from the bottom bar and the
Records hub explains why.


**Connection scoping (M9):** every cache row carries `connection_id` (the
bridge integration id) as part of its primary key and indices, and every DAO
query filters by it. The Room cache implementations are bound to one
connection at construction (`RoomCaches(db, connectionId)` — built next to
the per-connection `BridgeClient` in the Routes and in `PullSyncWorker`), so
switching patients swaps the whole cache scope and no query can cross the
patient boundary. The v8→v9 Room migration rebuilds each table with the
scoped primary key and backfills existing rows with the active connection's
id (a pre-M9 install only ever cached the active connection).
`fallbackToDestructiveMigration` stays off; the migration is gated by a
`MigrationTestHelper` test against the exported schemas (`app/schemas/`,
`exportSchema = true`).

**Staleness (`cache_meta`, M9):** one row per (connection, domain) records
`last_success_at` (epoch ms), `last_error` (null when the last attempt
succeeded), and `row_count`. Repositories write the success row **in the same
Room transaction** as the cache upsert (the `*Synced` write methods) and
record failures standalone via `CacheMetaStore`. The staleness chip and the
Settings "Data & storage" screen read these rows back.

**Staleness UX (M8):** the shared `StaleChip` renders the domain's row —
"Updated X ago" while fresh, "Showing saved data · offline" after a failed
refresh with no network, and a clickable "Couldn't refresh — tap to retry"
once online (the screens' existing reload action). Home's plain offline
banner is replaced by the saved-data banner whenever a cached snapshot backs
the screen; an empty cache offline keeps the plain banner. Profile →
**Data & storage** shows per-domain row counts + last refresh, "Clear cached
data" (every repository's `clear()` for the active connection), and the
document byte-cache size with "Clear downloaded documents".

**Document bytes (M4):** document content/preview bytes live as files under
`filesDir/ha_docs/` (one per document id, atomic tmp+rename writes) with a
100 MiB LRU cap enforced daily by `DocumentCacheEvictor`. The byte store is
connection-agnostic (a document id addresses one file), so eviction
bookkeeping clears manifest columns across all connections
(`RoomDocumentManifestCache`); metadata rows themselves stay scoped.

## 5. Screens + navigation

### Bottom-nav tabs (5)

| Tab | Screen | VM | Loads from |
|---|---|---|---|
| Home | `HomeScreen` | `HomeViewModel` | `combine()` over 7 flows: monitor + bridge reads + dashboard prefs + edit state |
| **Today** (Phase E) | `TodayScreen` | `TodayViewModel` | 4 parallel bridge reads: latest vitals + medications + exams + inbox preview |
| Records | `RecordsScreen` | — | Hub of record-type rows (Biomarkers / Examinations / Documents / Medications / Allergies / Vaccines / Clinical events) → detail routes |
| Profile | `ProfileScreen` | `ProfileViewModel` | Connection + sync settings + a11y + app-lock + about |

### Detail routes (no bottom bar)

| Route | Screen | VM | Purpose |
|---|---|---|---|
| `examinations` | `ExaminationsScreen` | `RecordsViewModel` | Exam list + FAB dropdown (new exam + add reading) |
| `exam_detail/{id}` | `ExaminationDetailScreen` | `ExaminationDetailViewModel` | Native doc list + upload + delete + re-extract + remembered viewer |
| `documents` | `DocumentsScreen` | `DocumentsViewModel` | Patient-wide documents hub (exam-less included), filters/search, download, standalone upload |
| `doc_preview/{id}` | `DocumentPreviewRoute` | — | Inline Coil image preview |
| `inbox` | `InboxScreen` | `InboxViewModel` | Notification inbox (mark-read, mark-all-read) |
| `sync` | `SyncScreen` | `SyncViewModel` | Plain-language sync status + failed-readings retry |
| `medications` | `MedicationsScreen` | `MedicationsViewModel` | Meds list + add + delete |
| `allergies` | `AllergiesScreen` | `AllergiesViewModel` | Allergies list + add + delete |
| `vaccines` | `VaccinesScreen` | `VaccinesViewModel` | Vaccinations list |
| `events` | `ClinicalEventsScreen` | `ClinicalEventsViewModel` | Clinical events list |
| `biomarkers` | `BiomarkersScreen` | `BiomarkersViewModel` | Card list of every biomarker (cached catalog + latest, offline-first); the Overview entry row (M6, ADVANCED only) pins atop it |
| `biomarker_detail?code=` | `BiomarkerDetailScreen` | `BiomarkerDetailViewModel` | Vico graph drill-down (range chips, reference band, stats row, trend chip) |
| `overview` | `OverviewScreen` | `OverviewViewModel` | Wellness overview (M6): up to 3 picked biomarkers normalized per-series (`shared/data/Normalization.kt`) onto one timeline; selection persists in `DashboardPrefsRepository` |
| `alert_rules?code=` | `AlertRulesScreen` | `AlertRulesViewModel` | M5 alert rules list + the plain-language rule builder (ADVANCED-only Profile entry; the optional code arg prefills the builder from the biomarker detail's "Set an alert") |

### Native clinical records (Phase H)

All record types live under the **Records tab**, which is now a hub of five
uniform rows — Examinations, Medications, Allergies, Vaccines, Clinical events —
each deep-linking to its native list screen (detail routes; the bottom bar is
at the 5-tab Material 3 ceiling). The exam list (cards + extraction-status
chips + the FAB dropdown for "New examination" / "Add reading") moved to the
`examinations` detail route. Medications + Allergies are full CRUD (list / add
dialog / delete confirm); Vaccines + Clinical events are list-only for v2 (the
bridge CRUD paths exist, add/edit is a follow-up). Every screen observes the
Phase G `PullSyncRepository.lastPullEpochMs` signal (`drop(1)`) so a record
added on the PWA refreshes the list automatically. The Home allergies safety
card (H.3) renders the active allergies above the metric cards in both modes.
Create bodies are built by `shared/data/ClinicalRecordBodies` (uppercase enum
values — see `android/AGENTS.md`); display names via
`shared/data/ClinicalRecordDisplays`.

### Medication reminders (W2.1 — one reminder model, timezone-correct)

The medication **record is the schedule**: the app never creates a bridge trigger
and keeps no local copy of the server's trigger. `MedicationSchedules`
(`shared/reminders`) derives each medication's local times from the record:

- **Window** — `start_date` is a lower bound (no dose before it) and `end_date`
  an upper bound (none after it); a non-`ACTIVE` record never reminds. A future
  prescription still arms its first real dose; a finished course arms nothing.
- **Times/days** — `timeOfDay` → the dose times, `dayOfWeek` → the ISO weekdays
  (empty = every day). A per-day count > 1 is carried by the times.
- **Phase** — an interval (`1 per 2 days`, `1 per week`) is phased on a real
  date: `start_date`, else the record's `created_at` date. With no anchor there
  is **no** interval schedule (the UI says "not supported yet") instead of a
  phase that would reset to "today" and drift.
- **Unsupported frequencies** — `N per week` with `N > 1` and no `dayOfWeek`
  would fire 7× too often, and month/hour/minute periods have no local daily
  form; both produce no schedule, never a guessed one.
- **PRN** — read from every shape the server emits: the stored
  `frequency.repeat.asNeeded` (`medication_service` create/update), the flat
  `as_needed`, and the FHIR projection `dosage[].asNeededBoolean`. The resync
  reads `GET /medications` **raw** (`ReminderRecords`), not the typed DTO, so the
  PRN flag and the window are never lost to a DTO field gap.

The zone is resolved once (user → tenant → device; the bridge serves no
user/tenant zone yet, so the device zone wins).

`MedicationReminderResync` reads the records (offline fallback to the cached
derivation in `MedicationReminderRepository`), derives, caches and hands the
result to `MedicationReminderScheduler`, which arms one time-bound
`MedicationReminderWorker` per medication at the **next dose instant** (absolute,
so a DST transition produces exactly one reminder per day; the notification id is
stable per medication+dose). The worker posts a notification with Taken / Skipped
/ Snooze actions on the high-importance `ha_medication` channel and re-arms. The
resync runs on app
launch, after the master toggle changes, after a schedule edit drains, and from
`MedicationReminderTimeChangeReceiver` (`TIMEZONE_CHANGED`/`TIME_SET`/
`DATE_CHANGED`) — an absolute instant derived in the old zone must be recomputed,
otherwise 09:00 keeps firing at the previous zone's 09:00.

Profile › Notifications keeps only the master toggle. Medications › a medication
shows the next dose and its schedule; the schedule editor (times, weekdays,
"every N days") writes `PUT /medications/{id}` with only the `frequency` block
through the durable outbox (attempt now, queue on a transient failure, "saving"
until it drains, a clear conflict/rejection message otherwise). The PUT carries
the record's existing `frequency`/`period`/`period_unit` through unchanged when
the user did not touch the interval, so editing only a time cannot silently turn
an every-2-days medication into a daily one.

**Dose ledger (W2.2).** Taken / Skipped / Snooze from the notification or the
detail sheet write a dose event through the outbox (`POST /dose-events`); the
detail acts on the **most recent occurrence at or before now** (6 h window, same
resolved zone), not the next one. `client_uuid = dose-<med>-<scheduledAt>-<status>`,
with `-<snoozedUntil>` appended for a snooze, is one row per **(occurrence,
action, snooze target)** — a snooze, a re-snooze to a different time, and a later
taken are distinct truthful synced rows, while repeating an action for the same
target is a duplicate (the server returns the existing row, 200). A Snooze is
synced (`snoozed_until`) and re-arms
a local reminder at it; Taken/Skipped cancels that pending snooze. The final
state of an occurrence is the newest row by action time, and **taken if any taken
row exists** (`DoseLedger.occurrenceState`); the offline Room mirror uses one row
per (occurrence, action, snooze target) and the same rule. A drain reclaims
`IN_FLIGHT` outbox items whose 5-minute claim lease expired, so a process death
mid-send cannot strand any queued mutation.

**Adherence (W2.2.3).** The medication detail shows 7- and 30-day adherence. The
**scheduled** set comes from the record-derived schedule
(`MedicationSchedules.occurrencesBetween`), never from the dose rows, so a day
with no tap is still a missed dose. The window is half-open `(now−N days, now]`
so a boundary dose cannot be double-counted, and two dose times that collapse
onto one instant in a DST gap count once. Taken/skipped come from the ledger with
the same `DoseLedger.occurrenceState` rule as everywhere else.

**Occurrence identity.** Each local dose row persists the local scheduled
date-time (`scheduledLocalKey`, `YYYY-MM-DD HH:MM`) and the zone id it was
derived in (`scheduledZoneId`). Adherence matches an occurrence on that identity,
so a device-zone change (Athens → Los Angeles) still matches the 09:00 dose
instead of recomputing a different instant; a local-time match in another zone
counts, and a legacy row with no identity falls back to the stored instant. If a
row still cannot be matched, the occurrence is counted as **unmatched** and shown
in the sheet — never guessed as missed.

**Denominator.** `scheduled` is taken + skipped + missed: occurrences whose grace
has elapsed and can be judged. A dose still inside its grace is **pending** and is
excluded from the denominator (a 09:00 dose does not depress a 09:10
percentage); pending and unmatched are printed alongside the percentage. A
scheduled occurrence is missed once 60 minutes (the W2.3 escalation grace) have
passed with no taken/skipped row; a **snooze restarts the clock** from
`snoozed_until`, matching the server. The percentage is taken/scheduled, rounded
half-up. A PRN (`asNeeded`) medication has no schedule, so it is excluded from
the percentage and the scheduled count and shown only as "as needed · N taken".
A future prescription start or a course that ended before the window contributes
no scheduled doses.

**Printable list.** "Share dose list" filters the ledger to the selected
medication only and renders its actual taken/skipped occurrences of the last 30
days (action time, medication, status) as plain text through the Android share
sheet — the same content the screen already shows, no network and no logging.

**Supply (W2.2.4).** A medication can carry an optional supply count and a
user-set low-supply threshold. There is **no server field for this yet**, so it
is stored only on the device in the Room `medication_supply` table (v10 → v11
migration) and is never sent to the bridge. The estimate is the user's count at
the moment they saved it minus every *taken* occurrence since (one dose = one
unit, floored at zero); skipped and snoozed doses do not consume a unit. Editing
only the threshold keeps the count anchor and the reminder marker; only a changed
count re-anchors the estimate and clears the marker. After a
Taken action the app checks the estimate and posts one local notification on the
`ha_medication` channel when it reaches the threshold; a new count resets the
"already reminded" marker. The follow-up is a server-side supply field (and
caregiver visibility) once the bridge contract carries one.

**Channel coexistence.** Local reminders default **on** once the install has an
active bridge binding (the server suppresses its own `MEDICATION_REMINDER` for an
app-bound patient, so a default-off toggle would mean no reminder at all); the
toggle stays user-editable and the user's explicit choice wins. The toggle lives
under a new DataStore key (`medication_reminders.enabled_v2`): the pre-W2.1
Boolean key is honoured once when the new key is unset (so a user who had
reminders off stays off) and is never read as a String, which would throw on an
upgrading install. The push
registration carries `reminders_enabled` (true only when the toggle is on, and
refreshed on every toggle change) so the server can require the capability before
suppressing. A **daily capability heartbeat** (`CapabilityHeartbeatScheduler`)
re-reports `reminders_enabled` and the device's IANA `timezone` for the stored
endpoint (a network-constrained, unique, backoff-retried WorkManager job), and a
one-time beat runs on app start when the last report is older than a day. It
reuses the saved endpoint and never asks the distributor for a new one, so the
`(user, device)` upsert cannot create a second target; a server that rotates the
one-time challenge is completed in place. This keeps the server's 7-day binding
window from lapsing (which would resume its own medication reminder beside the
local one), and an upgraded install reports its real toggle value on first
start. Known double-fire windows: (a) until the core side lands (#301), a
bound patient with local reminders on can receive **both** the local dose and the
server's scheduled reminder — the local channel's notification id is per dose, so
they are two distinct notifications, not a duplicate of one; (b) a device that
registers before the toggle exists on the server reports the flag but an old
bridge ignores it; (c) local reminders off + server suppression already active
would leave no reminder — the reason the capability must be required, not
assumed.

**Local quiet hours and lock-screen privacy (W2.3.3 / W2.4).** The device
reminder is generic by default ("Time for a scheduled dose") and is posted with
`VISIBILITY_SECRET`, so no medication name reaches the lock screen unless the
patient turns on "Show medication names on the lock screen". A local quiet-hours
window (`notifications.quiet_hours`-shaped: `HH:MM` start/end, IANA zone, a
per-kind allow list; off by default, `start == end` inert) suppresses only the
notification at fire time. The worker still records the due occurrence as a
local-only dose row (`status = scheduled`, `DoseSyncState.LOCAL`, no outbox
item), so adherence counts a missed dose and the server's escalation clock is
not fooled. Security/system/clinical kinds are never suppressed.

### App-lock gate (Phase B.4)

When `AppLockManager.isLocked == true`, `MainActivity` substitutes
`AppLockRoute` for `AppRoot` — the navigation state behind the lock isn't
observable. BiometricPrompt auto-fires when biometrics are enrolled; a
4-digit PIN pad is the fallback. The 60s grace window is driven by
`ProcessLifecycleOwner` (`ON_STOP → onBackgrounded`, `ON_START → onForeground`).

## 6. Security model

### At rest
- **Credentials** in `EncryptedSharedPreferences` (AES-GCM values,
  AES256-SIV keys, Keystore-backed master key).
- **App-lock PIN** SHA-256 hashed (10k rounds + per-install salt) in
  `EncryptedSharedPreferences`. The PIN itself is never stored.
- **On-device databases** (Phase C): the observation cache + the offline outbox
  both live in one **SQLCipher-encrypted Room DB** (`ha_observations.db`,
  `net.zetetic:sqlcipher-android` via
  `net.zetetic.database.sqlcipher.SupportOpenHelperFactory`).
  The passphrase is 32 random bytes generated once + sealed in
  `EncryptedSharedPreferences` (Keystore-backed master key — see
  `DatabaseKeyProvider`). The Keystore read is ~0–1 ms; SQLCipher's PBKDF2
  stretch inside the first open is ~620 ms on a POCO X3. The passphrase design
  is unchanged: the measured cost is the KDF inside `PRAGMA key`, not the
  Keystore, and 32 random bytes already carry 256 bits of entropy. The plaintext
  `SqliteOutboxStore` was migrated to
  `RoomOutboxStore` via a one-shot, row-preserving `DatabaseMigrator`.
  A legacy `ha_db_key_plain` passphrase is migrated into the encrypted store and
  deleted from plaintext before use; if the Keystore is unavailable and no
  legacy key exists, key resolution **fails closed** (`secure storage
  unavailable`) instead of creating a new plaintext key (BUG-012). If the
  Keystore is unavailable but a legacy key exists, it is served **degraded**:
  kept on disk (no data loss), logged without key material, and exposed via
  `DatabaseKeyProvider.secureStorageDegraded`; migration retries next launch.
- **Staged document uploads** (`filesDir/ha_uploads`) are encrypted at rest with
  `androidx.security.crypto.EncryptedFile` (AES-256-GCM, `ha_db_master_key`) and
  deleted when the LARGE outbox item syncs or dead-letters (BUG-012).
- **`allowBackup=false`** — health data never backs up to Google Drive.

### In transit
- **HMAC-SHA256** over `METHOD\n<path>\n<timestamp>\n<raw_body>` on every
  mutating/reading path. `GET /status` is the sole unsigned probe.
- **±5 min replay window** on the timestamp.
- **HTTPS by default; cleartext only with a per-connection opt-in** — a public
  address over `http://` is never connectable, with no override. A private,
  link-local or local-name host over `http://` is reachable only after an
  explicit confirmation; loopback needs the same explicit opt-in. The rule is
  `io.healthassistant.shared.onboarding.TransportPolicy`, enforced in
  `BridgeClients.create` (the only place a client is constructed; an
  architecture test keeps it that way). `ConnectionCredential.allowCleartext`
  stores the exception and resets when the server address changes.
  `network_security_config.xml` permits cleartext at the platform layer because
  Android's policy is static XML and cannot allow one host at runtime — the
  code policy is the real boundary. The connect probe reports
  cleartext/TLS/secret/unreachable reasons separately, and a permitted private
  `http://` failure reads as unreachable, not as a refusal.
  TOFU (trust-on-first-use) for self-signed certs on LAN —
  planned (the config trusts the user CA store as a prerequisite).

### App-lock
- **BiometricPrompt** (face/fingerprint) via `androidx.biometric:1.1.0`.
- **4-digit PIN fallback** when no biometric enrolled.
- **60s grace** — backgrounding for <60s doesn't re-prompt (quick tab
  switches). Backgrounding >60s re-locks.
- **ProcessLifecycleOwner** observer feeds `onBackgrounded` / `onForeground`
  app-wide (not per-activity).

### Release build
- **R8 + resource shrinking ON** (release APK: 7.5 MB, down from 87 MB debug).
- **Keep rules** (`proguard-rules.pro`) for kotlinx.serialization, Ktor,
  Koin, Room, Health Connect, Coil, BiometricPrompt.
- **Predictive back** (`enableOnBackInvokedCallback="true"`).

## 7. Notification system (Phase I — partial)

### Channels (7)

| Channel | Importance | Purpose |
|---|---|---|
| `ha_sync` | LOW | Sync status (dead-letter, success) |
| `ha_medication` | HIGH | Medication reminders |
| `ha_examination` | DEFAULT | Exam results / status changes |
| `ha_clinical_alert` | HIGH | Important clinical notifications |
| `ha_anomaly` | HIGH | Biomarker out-of-range alerts |
| `ha_general` | DEFAULT | System announcements |
| `ha_alert` | HIGH | Local threshold-rule breaches (M5) |

Each channel is user-tunable in the system notification settings.

### Local alerts (M5 — shipped)

Threshold rules evaluated **on-device**, no server round-trips. The pure
evaluator lives in `shared/alerts/AlertRule.kt`: a rule carries a comparison
(`GT/LT/GE/LE/OUT_OF_RANGE`) plus a threshold (or range), a `timeWindowSec`,
and a `cooldownSec`. A windowed breach ("above 120 **for 5 minutes**")
requires the condition to hold for EVERY reading inside the window anchored
on the new reading's own time AND evidence spanning the full window — a
lone fresh reading is not "for 5 minutes". The cooldown suppresses
re-firing; its `lastFiredEpochMs` stamp is persisted with the rule
(DataStore `ha_alert_rules` via `AlertRulesRepository`), so suppression
survives process death.

The Android `AlertEngine` (pure Kotlin, JVM-tested with fake flows) has two
best-effort trigger paths: a subscription to the connection-scoped
observation cache (a one-time baseline emission records existing rows
without alerting; every genuinely new latest point is evaluated against its
cached series) and the push pipeline's existing
`SyncCoordinator.Config.onSyncedItems` hook (freshly pushed `/sync` records
are decoded and evaluated), so alerts fire both in the foreground and from
background syncs. `AlertEngineHost` (Koin) owns the per-active-connection
engine lifecycle — AppRoot starts/stops it on connection changes, and the
`SyncWorker` builds one-shot engines for its connection. Breaches post on
the `ha_alert` channel as plain language ("Heart rate is above 120 for 5
minutes. Latest reading: 135 bpm."), one stable notification id per rule so
a re-fire replaces instead of stacking, with a notification-style double
haptic fired alongside (`alertFireHaptic` in `ui/components/Haptics.kt`;
`VIBRATE` is declared).

Rules are managed in Profile › **Alerts** (ADVANCED only — SIMPLE hides the
row) and from the biomarker detail's **Set an alert** action, which opens
the same builder prefilled with that biomarker. The builder speaks plain
language ("Alert me when Heart rate is above 120 for 5 minutes"); op and
threshold stay internal.

### Inbox (native)

`InboxViewModel` reads from `GET /notifications/inbox` (bridge Phase 7,
owner-scoped — not patient-scoped). Per-item mark-read, mark-all-read.
Reachable from Today's Inbox section → full detail route.

### Push (pending — Phase I remaining)

The bridge Phase 8 backend is shipped (`MobilePushTarget` model +
`mobile_push_service` + `deliver_notification` dispatch). The mobile-side
`UnifiedPushReceiver` + registration is pending:
- **UnifiedPush** (self-hostable, default) — the user chooses a distributor
  (ntfy, Gotify, etc.); the app registers the endpoint with the bridge via
  `POST /notifications/register-device`.
- **FCM** (optional, build flavor) — for users who prefer Google services.

## 8. The Kotlin SDK (io.healthassistant:kotlin-sdk:0.4.0)

Lives in `core/integrations/health-assistant-bridge/kotlin-sdk/`. Three
source files:

| File | Contents |
|---|---|
| `BridgeClient.kt` | The client: `getStatus` (unsigned), `requestMapping`, `syncData`, typed readers (`getObservationsLatest`, `getMedications`, `getExaminations`, `getNotificationInbox`, `listDocuments`, etc.), mutation wrappers (`createMedication`, `deleteNotificationTrigger`), binary (`requestBytes`, `getDocumentContent`), generic (`request`, `requestText`, `statusOf`). HMAC-signed when secret set. Full-jitter retry (3 attempts, 8s cap). |
| `Models.kt` | All `@Serializable` types: `ReadEnvelope<T>`, `BridgeStatus`, `ClientRecord`, `SyncPayload`, `ObservationPoint`, `BiomarkerSummary`, `ExaminationSummary`, `DocumentSummary`, `Medication`, `Allergy`, `Vaccine`, `ClinicalEvent`, `Doctor`, `NotificationItem`, `NotificationKind`, `NotificationTrigger`, `MobilePushTarget`, `DeviceRegistration`, + ack types. |
| `Signing.kt` | HMAC-SHA256 canonical sign. Parity-tested against the Python SDK (golden vectors). |

The SDK stays on `kotlin("jvm")` — KMP conversion (for iOS) is deferred
until iOS becomes real (per-platform crypto/time/charset cost).

## 9. Health Connect: 36 types (Phase J + W1.1)

| HcType | LOINC | Unit | HC Record |
|---|---|---|---|
| HEART_RATE | 8867-4 | bpm | HeartRateRecord |
| STEPS | 55423-8 | count | StepsRecord |
| WEIGHT | 29463-7 | kg | WeightRecord |
| OXYGEN_SATURATION | 59408-5 | % | OxygenSaturationRecord |
| SLEEP_DURATION | custom | min | SleepSessionRecord |
| BLOOD_PRESSURE_SYS | 8480-6 | mmHg | BloodPressureRecord.systolic |
| BLOOD_PRESSURE_DIA | 8462-4 | mmHg | BloodPressureRecord.diastolic |
| BLOOD_GLUCOSE | 2339-0 | mmol/L | BloodGlucoseRecord |
| BODY_TEMPERATURE | 8310-5 | °C | BodyTemperatureRecord |
| RESPIRATION_RATE | 9279-1 | breaths/min | RespiratoryRateRecord |
| HEIGHT | 8302-2 | m | HeightRecord |
| DISTANCE | custom | m | DistanceRecord |
| CALORIES | custom | kcal | TotalCaloriesBurnedRecord |

W1.1 adds the remaining 23 emitted fields from the canonical
`core/docs/HEALTH_CONNECT_TYPE_MAP.md` (cardiac, sleep stages, exercise,
speed/power/floors/wheelchair, body composition, nutrition, hydration,
mindfulness, cycle). Categorical fields (sleep stage, exercise type, menstrual
flow) use `recordType = "categorical"` and `value_codeable_concept` with the
seeded state codes.

Proprietary aggregates (Distance, Calories) use the `custom` coding system
to prevent collisions with clinical LOINC codes.

## 10. Testing

Four layers; only the bottom needs a device.

| Layer | Scope | Command |
|---|---|---|
| JVM unit | `shared` (sync engine, mapper, onboarding), `kotlin-sdk` (HMAC parity) | `./gradlew --no-configuration-cache :shared:jvmTest :kotlin-sdk:test` |
| KMP native compile | `shared/commonMain` + `bridge-models` compile for `linuxX64` (proves the platform-neutral source set) | `./gradlew :shared:compileKotlinLinuxX64 :bridge-models:compileKotlinLinuxX64` |
| JVM unit | `:app` (formatUploadStatus, VM logic) | `./gradlew :app:testDebugUnitTest` |
| Instrumented | Compose UI, HC reads, Room | `./gradlew :app:connectedDebugAndroidTest` |
| Backend | Bridge paths (DB-backed, cross-patient isolation) | `cd core/backend && pytest tests/test_bridge_*.py` |

Headline gate: **HMAC parity test** (`SigningParityTest.kt`) — byte-identical
signatures to the Python SDK across ASCII / empty / non-ASCII / GET golden
vectors.

## 11. The bridge wire contract (summary)

Authoritative: `core/integrations/health-assistant-bridge/docs/`.

- **Base path:** `{base_url}/api/v1/integrations/health_assistant_bridge/api/{integration_id}/{path}`
- **Auth:** `GET /status` is never signed. Every other path is HMAC-gated
  when `api_secret` is set. HMAC canonical:
  `<METHOD>\n<path>\n<timestamp>\n<raw_body>` → hex HMAC-SHA256 in
  `X-Api-Signature`, epoch seconds in `X-Api-Timestamp`, ±300s skew.
- **Patient scoping:** every patient-scoped path filters by
  `integration.patient_id`. Notifications are owner-scoped
  (`integration.user_id`), not patient-scoped.
- **Rate limit:** per-IP 120/60s + per-integration 60/60s.
- **Upload cap:** 25 MiB (`MAX_UPLOAD_BYTES`).
- **Idempotency:** client-supplied `id`/`client_request_id` → `external_id`;
  backend dedups on `(tenant, patient, integration_id, external_id)`.

## See also

- [`android/AGENTS.md`](../android/AGENTS.md) — per-session agent orientation.
- [`ui-patterns.md`](./ui-patterns.md) — the Compose UI architecture deep-dive.
- [`development.md`](./development.md) — dev setup, phased delivery, testing.
- [`troubleshooting.md`](./troubleshooting.md) — MIUI issues, JDK, HMAC 401.
- [`core/integrations/health-assistant-bridge/docs/`](../../core/integrations/health-assistant-bridge/docs/) — the bridge wire contract.
- [`core/docs/MOBILE_SYNC.md`](../../core/docs/MOBILE_SYNC.md) — public-facing mobile-sync overview.
