# Mobile platform contract (C1 / B-lite v2)

> Status: current. Defines the `shared` source-set boundary and the ports a
> second platform (iOS, desktop, …) must implement to reuse the app's domain.
> It ships with C1 in `android-foundation-correctness-2026-12-09.md` §W0.4
> (tasks 7–11). It is descriptive, not aspirational: only the seams that are
> exercised by the code today are listed. See also
> [architecture.md](./dev/architecture.md) and the module map in
> [android/AGENTS.md](../android/AGENTS.md).

## 1. The source-set boundary

`shared/` is a Kotlin Multiplatform module with `jvm()` + `linuxX64()` targets.
The app still consumes the `jvm()` variant through the composite build; the
`linuxX64` target exists as a compile-time purity oracle, not a shipped product.

| Source set | Holds | May depend on |
|---|---|---|
| `commonMain` | Pure domain: models usage, cursor/outbox state machines, mappers, planners, parsers, `Clock`, cache contracts | `io.healthassistant:bridge-models` (pure `@Serializable` models), `kotlinx-serialization`, `kotlinx-coroutines`, `kotlinx-datetime`, Kotlin stdlib (`kotlin.uuid`, `kotlin.time`) |
| `jvmMain` | JVM-only I/O: `BridgeClient` (SDK), HTTP, HMAC, SQL/Room-backed storage, typed readers, repositories/gateways | Anything, including `kotlin-sdk` and `java.*` |
| `jvmTest` | JVM unit + golden/contract tests | `junit`, `kotlinx-coroutines-test`, `ktor-client-mock` |

**Forbidden in `commonMain`** (enforced by the compiler and the named CI step):

- `java.*`, `javax.*`, `android.*`, `androidx.*`, `okhttp3.*`
- `io.healthassistant.bridge.BridgeClient` and `io.healthassistant.bridge.Signing`
  (the JVM-only client/crypto surface)

Model types from `io.healthassistant.bridge.*` are explicitly allowed — that is
the whole point of extracting `bridge-models`. A wildcard
`import io.healthassistant.bridge.*` is refused because it would hide the banned
names from the lint.

`scripts/check-shared-purity.py` is the belt-and-braces checker; the real
guarantee is that `kotlin-sdk` lives in `jvmMain`, so `commonMain` cannot see it.
A planted import must fail: run `python3 scripts/check-shared-purity.py --self-test`.

## 2. Ports the shared core consumes

These are the platform seams the shared module consumes. `commonMain` needs the
first four; `ConnectivityProvider` is consumed by the `jvmMain` repositories.
A port supplies a concrete implementation; the domain code is unchanged.

| Port | Declared in | Contract | Android implementation |
|---|---|---|---|
| `Clock` / `SystemClock` | `commonMain/.../time/Clock.kt` | `nowMs(): Long` — epoch milliseconds. Injected into `SyncCoordinator`, `PullSyncCoordinator`, `HealthDataSource` (default `SystemClock`). | `SystemClock` uses `kotlin.time.Clock.System`; no Android code needed. |
| Identifier generation | No named type yet: `idGenerator: () -> String` on `MutationQueue`; `Uuid.random()` in `SyncItems`/`Outbox` defaults | Returns a client-generated UUID string. The same id must survive retries and be the outbox primary key / server idempotency key. | `UUID.randomUUID().toString()` supplied by `MutationQueueProvider`; `kotlin.uuid` for default paths. |
| `SyncSender` | `commonMain/.../sync/SyncSender.kt` | `suspend send(method, path, body): SendResult`. Classify 2xx → `Success`, 429/5xx/network → `Transient`, other 4xx → `Permanent`. | `BridgeSyncSender` wraps `BridgeClient.statusOf` and catches `IOException`. |
| `HealthDataSource` | `commonMain/.../source/HealthDataSource.kt` | `id`, `clock`, `displayName`, `availableTypes`, `isAvailable()`, `availability()` (named `HcAvailability` states), `read(types, cursors): ReadResult` where `cursors` is a `Map<HcType, HcCursorState>` (an opaque `getChanges` token for record types, a bounded-window watermark for aggregates). On failure the cursor must **not** advance; an invalid change token resumes from the last confirmed watermark, never from "now"; `ReadResult.health` carries per-type status and `ReadResult.caughtUp` reports backfill progress. | `HealthConnectSource` reads the 36 HC types (record types via `getChanges`, steps/distance/calories via `aggregatePerSource`). |
| `ConnectivityProvider` | `jvmMain/.../data/repository/ConnectivityProvider.kt` | `isOnline(): Boolean`. Lets a repository skip a network refresh when the device is known offline (returns `OFFLINE`, not an error). | `ConnectivityRepository` (ConnectivityManager-backed), bound in Koin. |

**Storage seams** (also real and implemented per platform): `OutboxStore`
(`commonMain/.../sync/OutboxStore.kt`) owns the
`PENDING → IN_FLIGHT → SYNCED | DEAD_LETTER` transitions; the Android adapter is
`RoomOutboxStore`. The read-cache contracts (`ObservationCache`, `BiomarkerCache`,
`ExaminationCache`, `ClinicalRecordCache`, `NotificationCache`, `CacheMetaStore`,
`DocumentByteStore`) and `DocumentCache` (jvmMain) are the same idea: common
code names the operations, the host supplies encrypted persistence.

## 3. What stays in `jvmMain`

The JVM adapter layer that a second platform replaces, not reuses:

| Item | Why it is platform-specific |
|---|---|
| `BridgeClient` (SDK) | ktor HTTP client, HMAC signing, retry policy. |
| `Signing` (SDK) | `javax.crypto` HMAC-SHA256; parity-tested against the Python SDK. |
| `BridgeSyncSender` | Binds `BridgeClient` to the common `SyncSender` and maps HTTP outcomes. |
| `BridgeReads` + `DocumentSummary` | Typed bridge readers (`getObservationsLatest`, `getMedications`, `getExaminations`, `listDocuments`, …). |
| `BridgeUploads` | Multipart document upload through the SDK. |
| Repositories / gateways | `ObservationRepository`, `BiomarkerCatalogRepository`, `ExaminationRepository`, `DocumentRepository`, `DocumentByteRepository`, `ClinicalRecordRepository`, `NotificationRepository`, plus `ObservationGateway` / `BiomarkerGateway` / `RecordGateways` and `DocumentCache`. They bind HTTP + SQL + platform storage. |

The app imports these objects unchanged; the split kept the package names.

## 4. Contract and golden tests

These pin the behavior a port must reproduce. All are green today.

| Test | Proves | Location |
|---|---|---|
| `SigningParityTest` | HMAC-SHA256 canonical signature is byte-identical to the Python SDK (ASCII / empty / non-ASCII / GET vectors). | `kotlin-sdk` `jvmTest` |
| `SyncPayloadGoldenTest` | The persisted outbox `SyncPayload` JSON shape and ISO-8601 **string** timestamps round-trip unchanged. | `shared` `jvmTest` |
| `MutationQueueReplayTest`, `OutboxReviveTest` | Outbox replay: exactly-once delivery via the client UUID, kill/restart recovery, dead-letter revive. | `shared` `jvmTest` |
| `HcReadLoopTest`, `HealthDataSourceTest` | Cursor advances only on a clean read; a throwing source leaves the cursor unchanged and retries the same window (BUG-001). W1.2 adds: a change token advances without skipping a late-arriving sample; an invalid token (including a wrapped one) resumes from the last confirmed watermark; a killed 90-day backfill resumes from its per-type checkpoint; the three aggregate types walk **one-day** windows and never request a change token; a pass stops at its wall-clock budget. | `shared` `jvmTest` |
| `HcCursorCodecTest` | Store migration: a pre-W1.2 epoch-ms cursor becomes "resume the walk from this time"; token, walk and in-flight-backfill encodings round-trip (a missing watermark stays null); a new-format state wins over a stale legacy value. | `shared` `jvmTest` |
| `SyncSettingsRepositoryMigrationTest` | Real DataStore: legacy timestamps merge into cursor states, a new-format state wins, and writing a cursor removes the legacy key. | `app` `testDebugUnitTest` |
| `PullSyncCoordinatorTest` | `/changes` cursor pull semantics. | `shared` `jvmTest` |
| `OnboardingTest` | QR / deep-link / manual connection-code parsers. | `shared` `jvmTest` |
| `check-shared-purity.py --self-test` | A planted `java.*`/`androidx.*`/`BridgeClient`/`Signing` import is refused; a clean model import passes. | `scripts/` |

`SyncPayloadGoldenTest` covers the **outbox JSON**, not the Room cache (a
separate, host-owned format).

## 5. What a second platform must implement

Minimum checklist to reuse `shared/commonMain` unchanged:

1. **Clock** — supply epoch-ms time; reuse `SystemClock` if `kotlin.time` is
   available on the target.
2. **Identifier generation** — a UUID string generator for client ids.
3. **SyncSender** — HTTP send + the three-way outcome classification. The
   platform also needs a **signer** producing the same HMAC-SHA256 canonical
   signature as `Signing` (validated against the Python golden vectors); the
   current signer is JVM-only.
4. **HealthDataSource** — read the platform's health store into `HcCursorState`
   per type: an opaque change token for record types (falling back to the last
   confirmed watermark on invalidation) and a bounded window walk for
   aggregate/backfill reads. Advance the cursor on success only, report per-type
   health, and resume an interrupted import from its checkpoint.
5. **ConnectivityProvider** — online/offline probe.
6. **Storage** — `OutboxStore` and the cache interfaces on encrypted local
   storage, preserving the state machine and client-UUID idempotency.

Then `:shared:compileKotlinLinuxX64`, `:shared:jvmTest`, and the golden tests
apply to the shared logic as-is.

## 6. Enforcement (C1 CI)

- `python3 scripts/check-shared-purity.py --self-test` + the check itself — a
  named CI step; the self-test proves it can fail.
- `./gradlew :shared:compileKotlinLinuxX64 :bridge-models:compileKotlinLinuxX64`
  — the compiler refuses any platform import in `commonMain`.
- `./gradlew --no-configuration-cache :shared:jvmTest :kotlin-sdk:test` — behavior and golden vectors.

## 7. Patient identity

The phone is a single-patient device client: each saved connection is one
patient, and the multi-connection switcher is how the user changes which patient
the app is acting for. Caregiver access is granted on the server through the
caregiver's own user token, so the phone shows the owner's outbound access list
only and never accepts a caregiver token; a grant-scoped device credential is
deferred to a later design.

## Non-goals

No iOS target in C1; no duplicated DTOs; no conversion of `BridgeClient`/ktor/HMAC
(that is the iOS gate spike). `linuxX64` is a proof target, not a release.
