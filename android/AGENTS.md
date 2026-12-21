# AGENTS.md — Health Assistant Android app (`app/`)

> Read this first in every opencode session working in `app/android` or `app/shared`.
> Full architecture lives in [`docs/dev/architecture.md`](../docs/dev/architecture.md).
> UI patterns in [`docs/dev/ui-patterns.md`](../docs/dev/ui-patterns.md).

## What this is

An offline-first Android companion app for a self-hosted Health Assistant
instance. It reads on-device health data (Android **Health Connect**, 36
types), pushes it through the **Health Assistant Bridge** integration,
and lets the user view biomarkers, examinations, documents, medications,
and notifications — all through a single, patient-scoped connection
identity. Open source (Apache-2.0), privacy-first, no third-party cloud.

**Two-repo model:** `app/` (this repo) + `core/` (sibling) are separate git
repos. App code commits here; the Kotlin SDK + bridge backend commit in
`core/`. The parent `Health-Assistant/` is NOT a git repo.

## Module map (v2: KMP)

```
app/shared/  (Kotlin Multiplatform: jvm() + linuxX64(); group io.healthassistant)
├── commonMain/    platform-neutral domain + pure wire models
│   ├── sync/          Outbox, SyncCoordinator, HealthSyncPipeline, MutationQueue, SyncItems
│   ├── healthconnect/ HcType (36 types) + RawSample + HealthConnectMapper
│   ├── source/        HealthDataSource/Clock + cursor read loop + ManualEntrySource
│   ├── onboarding/    ConnectionCredential + QR/deep-link/manual parsers
│   ├── reminders/     MedicationSchedule (window + FHIR derivation + next dose),
│   │                  ReminderRecords (raw bridge body), ReminderCache
│   ├── richtext/      HtmlToMarkdown + TextFormat
│   ├── devices/       Device catalog models + defensive parser + bundled JSON snapshot (from core devices.json)
│   ├── time/          Clock / SystemClock
│   └── data/          BridgeModels (pure DTOs) + cache rows + Normalization/Stats/Chart*
├── jvmMain/       JVM-only I/O boundary
│   ├── data/          BridgeReads + BridgeUploads + DocumentSummary + cache
│   │                  + repositories/gateways
│   └── sync/          BridgeSyncSender (wraps BridgeClient)
└── jvmTest/       JVM unit + contract/golden tests (HMAC is in the SDK's jvmTest)

Included builds (android/settings.gradle.kts):
├── ../shared                      root project `shared`        (jvm + linuxX64)
├── <core>/…/kotlin-sdk            root project `kotlin-sdk`    (JVM-only: BridgeClient, Signing)
└── <core>/…/bridge-models         root project `bridge-models` (pure @Serializable models, jvm + linuxX64)

app/android/app/  (Jetpack Compose, io.healthassistant.android)
├── HAApplication         Koin + periodic SyncWorker + 6 notification channels + AppLockManager
├── MainActivity          FragmentActivity (for BiometricPrompt) + AppLock gate + ProcessLifecycleOwner
├── data/                 CredentialStore, SqliteOutboxStore (legacy, no longer constructed),
│                         RoomOutboxStore
│                         (Phase C — encrypted Room), MutationQueueProvider (UUID/clock + sender
│                         adapter for the shared mutation queue), ConnectionRepository,
│                         DocumentOpener (FileProvider + remembered viewer),
│                         AppLockManager (biometric + PIN + 60s grace),
│                         PullSyncRepository (Phase G — /changes cursor + lastPullEpochMs signal),
│                         MedicationReminderRepository (W2.1 — master toggle + offline schedule cache)
├── source/               HealthConnectSource (36 HC types) + SourceRegistry├── settings/             SyncSettings + DataStore + SyncSettingsScreen + HealthConnectPermissions
├── devices/              Device catalog link allowlist + filters, DeviceHealthSource + Android Health Connect contributor adapter (W6)
├── monitoring/           SyncMonitorRepository + SyncScreen + DataQualityScreen (W1.5)
├── work/                 SyncWorker (push: HC → bridge) + PullSyncWorker (Phase G pull: /changes)
│                         + MedicationReminderWorker (W2.1 — one time-bound dose tick per
│                           medication, action-free) + MedicationReminderResync
│                           (derive from the record → cache → arm) + its
│                           TIMEZONE_CHANGED/TIME_SET re-arm receiver
│                         + MobilePushReceiver (Phase I — UnifiedPush) + PushRegistration
│                         + SyncScheduler (syncNow/pullNow + periodic) + SyncNotifications
├── ui/                   AppRoot (NavHost + 5-tab bottom bar) + screens (see below)
│   ├── HomeRoute/Screen + HomeViewModel          Dashboard cards (StateFlow<HomeUiState>)
│   ├── TodayRoute/Screen + TodayViewModel         Daily summary (vitals + meds + exams + inbox)
│   ├── BiomarkersRoute/Screen + BiomarkerDetailRoute  Biomarkers card list (Records) + the graph
│   │                                              drill-down (Vico chart, range chips) + the
│   │                                              read-only glucose daily curve (W1.5)
│   ├── GlucoseRoute/Screen/ViewModel               CGM curve + server-computed analytics card
│   ├── RecordsRoute/Screen                        Records hub — uniform rows (Biomarkers / Examinations /
│   │                                              Documents / Medications / Allergies / Vaccines / Clinical events)
│   ├── ExaminationsRoute/Screen + RecordsViewModel  Exam list (clickable cards) + FAB (new exam + add reading)
│   ├── ExaminationDetailRoute/Screen + VM         Native doc list + upload + delete + re-extract + remembered viewer
│   ├── DocumentsRoute/Screen/VM                   Patient-wide documents hub: type/date/OCR filters, filename search,
│   │                                              open/download, standalone upload to a chosen patient
│   ├── TimelineRoute/Screen/VM                    All-time merged timeline: type/date filters, cursor paging,
│   │                                              source line, pull-to-refresh, cached-offline marker
│   ├── SearchRoute/Screen/VM                      Global search across records, grouped by source, debounced,
│   │                                              three-character minimum
│   ├── DocumentPreviewRoute                       Inline Coil image preview
│   ├── InboxRoute/Screen + InboxViewModel         Notification inbox (mark-read, mark-all-read)
│   ├── chat/                                     Native streaming AI chat (ChatRoute/Screen/ViewModel +
│   │                                              VoiceRecorder); read-only ask_user cards resolve,
│   │                                              write cards hand off to the web app (W2.5)
│   ├── MedicationsRoute/Screen + VM               Meds list + add + delete + next dose /
│   │                                              schedule edit (Phase H, W2.1)
│   ├── AllergiesRoute/Screen + VM                 Allergies list + add + delete (Phase H, from Records)
│   ├── VaccinesRoute/Screen + VM                  Vaccines list (Phase H, from Records)
│   ├── ClinicalEventsRoute/Screen + VM            Clinical events list (Phase H, from Records)
│   ├── AppLockRoute/Screen                        BiometricPrompt + 4-digit PIN pad
│   ├── AppLockSection                             Profile › Privacy app-lock toggle + PIN setup
│   ├── ProfileRoute/Screen                        Connection + sync settings + a11y + app-lock + about
│   ├── DeviceCatalogRoute/Screen/ViewModel        Profile › Devices & apps: HC connected apps + supported device catalog (W6)
│   ├── OnboardingScreen                           QR + paste-code + manual
│   └── navigation/                                HATab (5 tabs) + HARoutes (detail routes)
└── web/                  WebAppLauncher (Custom Tabs hand-off to the PWA — web dashboard, full record, write-card approval)
```

The `commonMain`/`jvmMain` boundary and the ports a second platform must
implement are specified in
[`docs/MOBILE_PLATFORM_CONTRACT.md`](../docs/MOBILE_PLATFORM_CONTRACT.md).

## Screen / Route pattern (Phase D)

Every destination is **three** pieces:

1. **`FooScreen`** (pure): takes `FooUiState` + lambdas, no coroutines, no collection.
2. **`FooViewModel`** (lifecycle-aware): owns `StateFlow<FooUiState>`, all bridge reads,
   mutations, side-effects. Built via `viewModel(factory = FooViewModel.factory(client, ...))`.
   Survives process death.
3. **`FooRoute`** (thin shim): `viewModel(factory=...)` + `collectAsStateWithLifecycle()` +
   one-liner delegates. ~25-50 lines.

Migrated: all destinations — Home, Today, Records hub, Biomarkers list,
Biomarker graph detail, Examinations, ExaminationDetail, Inbox, Medications,
Allergies, Vaccines, Clinical events, Profile, Sync, Onboarding (completed
2026-08-16; the Insights tab was removed — biomarkers live under Records). The
`rememberSyncSettingsController` in ProfileRoute is intentionally still
composable-owned (HC permission launcher).

## Records: FAB + dialogs

RecordsScreen has a **FloatingActionButton** at the bottom-right. Tapping it opens a
dropdown with "New examination" + "Add reading":
- "New examination" → AlertDialog (date picker + notes) → queued through
  `MutationQueue.create("/examinations")` (client UUID = idempotency key)
- "Add reading" → ModalBottomSheet (searchable biomarker picker → value entry) →
  `MutationQueue.create("/sync")` (durable outbox, mapped through
  `HealthConnectMapper`) + `SyncScheduler.syncNow`

No inline "Add a reading" card — the FAB is the single entry point for creating items.

## Documents: native rendering + remembered viewer

ExaminationDetailScreen renders documents natively (Phase A):
- Images → inline Coil preview (DocumentPreviewRoute)
- PDF/other → `DocumentOpener.launch()` → FileProvider + `Intent.ACTION_VIEW`
- The user's **last-chosen viewer is remembered per MIME type** (SharedPreferences) so
  subsequent opens skip the system chooser entirely (instant)

## App-lock (Phase B.4)

`AppLockManager.isLocked: StateFlow<Boolean>` gates the whole UI. When locked,
`AppLockRoute` substitutes for `AppRoot`. BiometricPrompt (face/fingerprint) is the
primary auth; a 4-digit PIN is the fallback. 60s grace window via `ProcessLifecycleOwner`.

## The bridge wire contract

Authoritative: `core/integrations/health-assistant-bridge/docs/api-reference.md`.
Key facts:
- Base: `{base_url}/api/v1/integrations/health_assistant_bridge/api/{integration_id}/{path}`
- **`GET /status` is NEVER signed.** Every other path is HMAC-gated when `api_secret` is set.
- HMAC canonical: `<METHOD>\n<path>\n<timestamp>\n<raw_body>` → hex HMAC-SHA256.
- Patient scoping: every patient-scoped path filters by `integration.patient_id`.

**Paths (v2 — bridge Phase 1-8 shipped):**
```
GET    /status                         (unsigned)
POST   /map, POST /sync                (push)
GET    /observations/latest            GET /observations  GET /biomarkers
GET    /examinations                   POST /examinations
GET    /examinations/{id}              DELETE /examinations/{id}
GET    /examinations/{id}/documents    POST /examinations/{id}/documents
GET    /examinations/{id}/status       GET /examinations/{id}/logs
GET    /documents                      GET /documents/{id}
GET    /documents/{id}/content         GET /documents/{id}/preview
DELETE /documents/{id}                 POST /documents/{id}/extract
GET    /documents/{id}/extract/status
POST/PUT/DELETE /medications           POST/PUT/DELETE /allergies
POST/PUT/DELETE /vaccines              POST/PUT/DELETE /clinical-events (+ occurrences)
POST/PUT/DELETE /doctors
GET    /notifications/inbox            GET /notifications/unread-count
PATCH  /notifications/{id}/read|dismiss  POST /notifications/read-all
GET    /notifications/preferences      PUT /notifications/preferences/{kind_id}
GET/POST/DELETE /notifications/triggers
POST   /notifications/register-device  DELETE /notifications/register-device/{id}  ← Phase I push
GET    /devices                         ← Phase I push ("where am I signed in")
GET    /changes?since=&types=&limit=   (unified delta)
POST   /search                         (signed body {q, types, limit}; q >= 3)
POST   /timeline                       (signed body {cursor, type, from, to, limit})
```

**Clinical-record create gotcha (Phase H):** the Pydantic create schemas use
**UPPERCASE enum values** — `status: "ACTIVE"` (not `"active"`), allergy
`clinical_status: "ACTIVE"`, `criticality: "HIGH" | "LOW" | "UNABLE_TO_ASSESS"`
(see `core/backend/app/models/enums.py`). Build create bodies via
`io.healthassistant.shared.data.ClinicalRecordBodies` (JVM-tested); the allergy
builder normalizes + drops unrecognized severities so a request never 422s.
Display names: `io.healthassistant.shared.data.ClinicalRecordDisplays`.

## Bridge transport (rate limits, coalescing, cold start)

Every bridge client is opened through
`io.healthassistant.shared.bridge.BridgeClients` (`shared` jvmMain), which
installs one shared `ThrottledEngine` per `baseUrl` + integration. It owns:

- **`Retry-After`** — a 429 closes a shared gate for the header's value (or a
  jittered exponential default); every later request waits for the gate, so the
  SDK's immediate retry is delayed rather than fired.
- **Read coalescing** — identical GETs (and the read POSTs `/timeline`,
  `/search`, `/summary` with the same body) share one in-flight call. Writes
  are never coalesced.
- **Cold-start budget** — reads are admitted through a burst-of-five,
  one-per-second token bucket; writes bypass it.

A direct `BridgeClient(...)` construction (tests, or a new call site) bypasses
all three. Open new clients with `BridgeClients.create`, and read the shared
gate with `BridgeClients.throttle(baseUrl, integrationId)` when a screen must
say it is rate-limited (see `HomeViewModel`).

## Kotlin SDK (0.4.0)

`core/integrations/health-assistant-bridge/kotlin-sdk/` — `BridgeClient` with typed
readers (`getObservationsLatest`, `getMedications`, `getNotificationInbox`, etc.) +
binary download (`requestBytes`, `getDocumentContent`) + mutation wrappers
(`createMedication`, `deleteExam` via `requestText("DELETE", ...)`) + the generic
`request(method, path, body)` for anything not yet wrapped. HMAC parity-tested.

## Health Connect: 36 types (Phase J + W1.1)

```
HcType.HEART_RATE          8867-4  loinc    bpm       HeartRateRecord
HcType.STEPS               55423-8 loinc    count     StepsRecord
HcType.WEIGHT              29463-7 loinc    kg        WeightRecord
HcType.OXYGEN_SATURATION   59408-5 loinc    %         OxygenSaturationRecord
HcType.SLEEP_DURATION      custom  custom   min       SleepSessionRecord
HcType.BLOOD_PRESSURE_SYS  8480-6  loinc    mmHg      BloodPressureRecord.systolic
HcType.BLOOD_PRESSURE_DIA  8462-4  loinc    mmHg      BloodPressureRecord.diastolic
HcType.BLOOD_GLUCOSE       2339-0  loinc    mmol/L    BloodGlucoseRecord
HcType.BODY_TEMPERATURE    8310-5  loinc    °C        BodyTemperatureRecord
HcType.RESPIRATION_RATE    9279-1  loinc    br/min    RespiratoryRateRecord
HcType.HEIGHT              8302-2  loinc    m         HeightRecord
HcType.DISTANCE            custom  custom   m         DistanceRecord
HcType.CALORIES            custom  custom   kcal      TotalCaloriesBurnedRecord
```

The remaining 23 emitted fields (resting heart rate, HRV, VO₂max, sleep
stages, exercise type/duration/energy, speed, power, floors, wheelchair
pushes, body fat/lean/bone mass, basal metabolic rate, nutrition energy and
macros, hydration, mindfulness, menstrual flow/period) follow the canonical
type map in core `docs/HEALTH_CONNECT_TYPE_MAP.md`. Sleep stages, exercise
type and menstrual flow are categorical (`recordType = "categorical"` +
`value_codeable_concept`); everything else is quantitative.

Adding a new HC type: add the enum entry + manifest permission + HealthConnectSource
read branch + HealthConnectPermissions mapping + HcIcon icon. The Settings toggle +
Home/Insights/Today pick it up automatically.

## Health Connect permissions (W1.3)

The manifest declares exactly the per-type read permissions plus two separate
grants, asserted equal to the requested set by `HealthConnectPermissionsTest`:

- `READ_HEALTH_DATA_HISTORY` — one-time history import (Android 14+); never
  bundled into a per-type toggle.
- `READ_HEALTH_DATA_IN_BACKGROUND` — Android 15+ background reads, requested on
  its own from Sync settings. `SyncWorker` consults `BackgroundReadPolicy`:
  `isForeground || !permissionRequired || (backgroundReadsEnabled && granted)`,
  so the persisted "Background reads" setting really stops background reads
  (it is not write-only). The Advanced card pairs it with the existing OEM
  battery/autostart guidance rather than a new screen.

Partial grants surface per type ("Steps ok · Sleep denied") with a repair action
that re-requests only the missing permissions. `HcTypeHealth.permissionGranted`
reports permission per type (persisted by `SyncMonitorRepository`), the source
shows "N types need permission" instead of a fully-connected claim, and a denied
type keeps its cursor without stopping the other enabled types. A worker pass
that skips Health Connect reports `SyncStatus.BackgroundReadsSkipped` (with
`permissionMissing`) rather than a plain success, so the Sync screen explains why
nothing new arrived.

**Device-only acceptance (W1.3):** on one aggressive OEM (Xiaomi/MIUI or
Huawei/EMUI), enable "Background reads", grant the permission, set a 15-minute
interval, close the app, and leave the phone unplugged for 24 h; the Sync screen
must show fresh runs and the server must receive readings without reopening the
app. Repeat with battery optimization/autostart *not* whitelisted to confirm the
OEM guidance is the remaining variable. Also revoke one type's permission while
another stays granted: the granted type must keep syncing, and Sync settings
must show "… ok · … denied" with a repair that asks only for the revoked type.

## Incremental reads + history backfill (W1.2)

Record types read incrementally through `HealthConnectClient.getChanges` and
persist an opaque token per type; deletions are ignored and reads follow the
record page token to the end. Steps, distance and calories keep the bounded
`aggregatePerSource` walk in **one-day** windows so each aggregate lands on one
local day. The cursor store (`SyncSettingsRepository.cursorStates`) holds an
`HcCursorState` per type and migrates the pre-W1.2 epoch-ms map once (an old
timestamp means "resume the walk from this time"). An expired/invalid token
resumes from the **last confirmed watermark**, never from "now", and a token
taken before the walk closes the walk→token handoff. The one-time history
import is 90 days when `READ_HEALTH_DATA_HISTORY` is granted (Android 14+) and
~30 days on Android 12/13; it is a resumable checkpointed walk (daily aggregate
windows, 30-day record-backfill windows, up to 96 windows per pass, a 2-minute
budget). The `HealthDataSource` contract is documented in
`../docs/MOBILE_PLATFORM_CONTRACT.md`.

## Data quality and CGM (W1.5)

`SyncMonitorRepository` persists the newest sample instant per type, the source's
named `HcAvailability`, and the last non-zero `/sync` ingest counters (with a
timestamp). The `/sync` outcome is decoded in `BridgeSyncSender` (via
`BridgeClient.requestText`) into `SyncOutcome`; the coordinator hands each batch
to `onSyncOutcome`, and the repository merges the batches of one pass while a
newer non-zero pass replaces the previous warning. An old core without the
fields decodes to an empty outcome.

Sync › **Data quality** renders per-source coverage, last sample, gaps, and the
empty reason for each enabled metric. `emptyReasonFor` is the single reason
selector, in priority order: `HcAvailability` (no provider / update required) →
source/type off → per-type permission (W1.3) → `mapping_gaps` (not recognised by
the server) → `rejected` (failed validation) → history backfill pending → no
readings. Manual Entry is a separate `SourceKind`: it never inherits Health
Connect availability, permission or backfill state and is simply "no readings"
until data arrives; the import window applies only to Health Connect. It never
invents a fifth availability state, it treats an unknown total like zero (never
like data), and a null last-sample stamp means "unknown", not a gap. The screen
is counters only: no values and no server-supplied names.

`possible_duplicates` is a persisted warning on the Sync result ("this may
duplicate an existing result") with a Dismiss action and a count on Data quality;
it is never a silent drop. `rejected` and `mapping_gaps` are shown separately —
a rejection is a validation failure, not a catalog gap.

**CGM stays read-only (H5/H12) and renders server analytics.** The glucose
biomarker detail links to `GlucoseScreen`, which plots one day of stored
readings through the existing Vico `InsightsChart` (anchored to the latest
reading's day). `glucoseCurve` is the only reading transformation: one input
point → one plotted point. The analytics card requests server-computed CGM
analytics from the signed bridge `GET /analytics/cgm` (`BridgeCgmAnalytics`,
gated on `surface_flags.cgm_analytics`, silent `Unavailable` for old core / flag
off, typed `Malformed` for bad/oversize bodies): period chips 7/14/30/90
(default 14), summary metrics (TIR, below/above thresholds, mean, GMI with
reliable note + estimate caveat, CV/SD, burden episodes, data quality,
thresholds), a Compose `Canvas` 24-hour AGP chart, reason-aware insufficient
data state, loading/error/empty states and the disclaimer, with every string in
all six locales. TIR, GMI and hypo-burden are never computed client-side. An
emulator CGM fixture is the device-only acceptance.

## Build & test (opencode shell — CRITICAL)

```bash
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64   # JDK 25
export ANDROID_HOME=$HOME/Android/Sdk
cd app/android
./gradlew build                          # compile + app unit tests + ktlint + Lint
./gradlew --no-configuration-cache :shared:jvmTest :kotlin-sdk:test :shared:compileKotlinLinuxX64 :bridge-models:compileKotlinLinuxX64
# ^ composite builds + KMP native compile are NOT wired into root `build` — run explicitly
# The FULL gate is BOTH lines above. Koin DI linkage is runtime-only: the
# on-device AppModuleResolutionTest (androidTest, no activity launch — MIUI-safe)
# is the net that catches binding misses; run it when touching di/AppModule.kt.
./gradlew :app:testDebugUnitTest         # JVM unit tests (fast loop)
./gradlew --no-configuration-cache :shared:jvmTest :kotlin-sdk:test  # shared core + SDK
./gradlew :app:ktlintFormat              # auto-format — RUN BEFORE committing
./gradlew :app:assembleDebug             # debug APK
./gradlew :app:assembleRelease           # release APK (R8 + resource shrinking, 7.5 MB)
./gradlew :app:installDebug              # install on a connected device
```

**Robolectric is hermetic (2026-12-10):** the app module resolves
`org.robolectric:android-all-instrumented:15-robolectric-13954326-i7` (SDK 35,
Robolectric 4.17) as a Gradle dependency, copies it to
`app/build/robolectric-runtime/`, and sets `robolectric.offline=true` +
`robolectric.dependency.dir` on every `Test` task. A unit-test run never fetches
from Maven Central after the first resolution, so `:app:testDebugUnitTest` works
with `--offline` and a network blip can no longer fail the gate. Bump the
coordinate together with `src/test/resources/robolectric.properties` and any
`@Config(sdk = […])` when the test SDK changes.

**Locale coverage:** six locales — `en` (values/), `el`, `de`, `fr`, `es` and
`zh-Hans` (`values-b+zh+Hans/`). Every locale mirrors `values/strings.xml`; the
family translations tool at `scripts/translations/` translates, and
`LocaleParityTest` asserts keys, placeholder multisets, CLDR plural categories
and no untranslated copy beyond its (locale-aware) allowlist. Missing keys also
fail `./gradlew build` as `MissingTranslation` lint errors. Compose screens read resources via
`stringResource(...)` (hoisted to composable scope), never `LocalContext.current.getString(...)`
in a lambda — the latter fails lint (`LocalContextGetResourceValueCall`).
User-visible dates/numbers must use `appLocale()` (`ui/AppLocale.kt`), never
`Locale.getDefault()` — `UiLocaleGuardTest` fails on a new one.

### Adding a language

1. Prefer the tool: add the locale to `scripts/translations/translations.toml`
   (`locales`), then `python3 scripts/translations/check_translations.py
   --add-locale <tag> --name <Name>` and `--fix --locale <tag> --apply` (needs
   `TRANSLATION_API_KEY`/`MODEL`/`BASE_URL` in the env; `--estimate` is offline).
   It writes `values-<code>/strings.xml` (BCP-47 subtags use a `b+` qualifier,
   e.g. `values-b+zh+Hans/`). The gate fails on missing keys, missing CLDR
   plural categories, placeholder mismatches, and untranslated copy beyond its
   allowlist. Leave brand names (Health Assistant, Health Connect), URLs, and
   format examples untranslated; the URL guard will refuse strings containing
   `https://`, so translate those few by hand. `--apply` backs up under
   `.translations-state/`, never inside `res/`.
2. Register the locale in `res/xml/locales_config.xml` (it appears in the
   Android 13+ per-app language switcher via the manifest's
   `android:localeConfig`), add its entry to `ui/AppLocales.kt` (drives the
   Profile → Language menu), and add its CLDR plural categories to
   `LocaleParityTest` if it is new. `AppLocalesTest` asserts registry,
   config and resource directories agree.
3. Respect the established terminology (βιοδείκτης, μέτρηση, εξέταση,
   συγχρονισμός — see `values-el` as the reference) and keep all
   placeholders (`%1$s`, `%1$d`, `%%`) and `\'` escapes intact.
4. Run the full gate. For UI verification, switch the app's language with
   `adb shell cmd locale set-app-locales io.healthassistant.android --locales <code>`.

Toolchain: AGP 9.3.1 · Gradle 9.5 · Kotlin 2.3.20 · minSdk 28 · targetSdk 37.
Release build has R8 ON (keep rules in `proguard-rules.pro`). `buildConfig = true`
(so `BuildConfig.DEBUG` is reachable — StrictMode in `HAApplication` is debug-only).

## DI + conventions

- **Koin 4.2.x** (`di/AppModule.kt`); `koinInject()` in Compose.
- **ktlint mandatory** (14.2.0) — run `ktlintFormat` before every commit.
- **No comments** unless requested; KDoc on public API only.
- **One phase per session**, test gate green before commit.
- **R8 keep rules**: `proguard-rules.pro` covers kotlinx.serialization, Ktor, Koin,
  Room, Health Connect, Coil, BiometricPrompt.
