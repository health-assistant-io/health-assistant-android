# Changelog — Health Assistant Android app

All notable user-visible changes to the Android companion app. Format follows
[Keep a Changelog](https://keepachangelog.com/); versions follow semver and are
tagged `vX.Y.Z` via `scripts/version_manager.py`.

## [Unreleased]

### Added

- **CGM analytics on the glucose screen.** The read-only glucose view now
  shows a server-computed CGM analytics card for the selected period
  (7/14/30/90 days, default 14) from the signed bridge `GET /analytics/cgm`
  route: time in range, time below/above each threshold, mean glucose, GMI
  with a reliable/unreliable note and an estimate-not-lab-HbA1c caveat,
  variability (CV/SD), low/high burden episodes, data days/coverage/skipped
  readings, the thresholds used, and a 24-hour ambulatory glucose profile
  (AGP) band chart (10th–90th and 25th–75th percentile bands, median line,
  time and mg/dL axes, screen-reader summary). When the AGP minimums are
  not met, the card explains the 5-day / 70 % coverage requirement with the
  period's actual values. The disclaimer, loading, error-with-retry and
  no-data states are localized in all six languages. The raw daily curve
  stays unchanged; an older server, switched-off feature flag, absent route
  or permission error leaves it untouched with no error UI, while a
  malformed or oversized response shows a retryable message. The client
  only renders server values — no clinical metric is calculated on device.
- **Devices & apps.** Profile now has a **Devices & apps** page. It lists apps
  that wrote the Health Assistant record types in the last 30 days (app name
  and icon with a package-name fallback, localized record types, last data from
  the newest 50 records per type, and a permission summary that makes clear
  permissions are granted per record type for the whole app, with a review
  action), and the supported device catalog grouped by category with search,
  filter and expandable Android setup details derived from each route's kind
  and status — Health Connect steps, companion app store links (Google Play or
  the Apple App Store only, https with declared package/path validation;
  otherwise shown as copyable text), a cloud "Connect on your server" hand-off
  to the configured server's integrations page only when the origin passes the
  same-host/port and transport rules (explained otherwise), and Gadgetbridge
  guidance. iOS-only devices are omitted; catalog research notes are not shown;
  no vendor logos are shipped.
- **Catalog refresh from the signed bridge.** With a connected server the
  device catalog attempts a refresh on every open and from the refresh action
  (hidden when not connected, with one in-flight request guard) through the
  signed bridge `GET /catalog` route. A successful answer updates the device
  list and overlays installed/enabled, incompatible/revoked and
  newer-version-requires-server-upgrade state on cloud routes. The last-good
  answer is cached per connection (ETag/version); the 6-hour TTL only seeds the
  pre-refresh stale marker, and a failed refresh immediately marks the cached
  overlay stale with a truthful notice. Old servers without `surface_flags`
  are still probed; `feature_disabled`, 404/400, network errors or
  malformed/oversize answers keep the bundled catalog silently — no error
  banner, crash or blank screen. The cache is cleared on connection purge and
  ignored after a server address change.
- **Device catalog data layer.** The shared core now carries the official vendor
  device catalog (`schemaVersion` 1) as a bundled JSON snapshot generated from
  core `devices.json` (`scripts/sync-device-catalog.py`, with a `--check` drift
  gate) and parses it defensively, so the app keeps working against a newer
  catalog with unknown fields or enum values. The same script copies the bridge
  catalog conformance fixture for golden tests. The Devices & apps screen
  renders the catalog.
- **CGM fixture drift check and parser hardening.** The CGM analytics golden
  fixture is synced from the core bridge conformance fixture by
  `scripts/sync-cgm-fixture.py` (`--check` fails on drift; the source must be
  passed explicitly with `--core` or `HA_CORE_DIR`). The defensive parser now
  rejects a payload missing required top-level schema fields or with an
  unsupported `schemaVersion` as a typed malformed result, still ignores
  unknown fields and preserves nullable values, and the AGP availability and
  per-bin tolerance invariants are pinned by tests.

### Changed

- **Core pin `v0.18.1` + generated CGM DTOs.** CI and release builds pin core
  `v0.18.1` and enforce both bundled-data drift checks before the Gradle build
  (`HA_CORE_DIR=../core python3 scripts/sync-cgm-fixture.py --check` and
  `python3 scripts/sync-device-catalog.py --core-dir ../core --check`). The CGM
  analytics DTOs are now typealiases over the generated `bridge-models`
  `CGMResponse` types; the bounded, defensive `CgmAnalyticsParser` is unchanged.

## [v1.6.1] - 2026-12-19

### Changed

- **Store listing in all six app languages.** The F-Droid metadata now has
  `el-GR`, `de-DE`, `fr-FR`, `es-ES` and `zh-CN` descriptions and changelogs
  beside `en-US`, with the same structure and disclaimer. No app code changed.
- `docs/STATUS.md` brought up to the 1.6 line.

`versionCode` 23.

### Changed

- **Brand kit refresh (matte PNG renders).** The app now uses the approved
  2026-12-16 Health Assistant brand kit matte PNG renders only: launcher icons
  (square and round, all densities), adaptive bitmap foreground/monochrome
  layers, splash bitmap mark and the in-app Home/Profile brand icon were
  regenerated from `assets/brand/` PNG sources via
  `scripts/gen-brand-android.py`. SVG logo sources and vector logo path
  artwork were removed from `assets/brand/` and Android drawables. The README
  ecosystem/hub logos now use single PNG images (`?v=4`).

## [v1.6.0] - 2026-12-14

### Added

- **Server notifications arrive in the app's language.** A push was posted from
  the server's fixed English template while the notification channel beside it
  was already translated — so a Greek or German phone showed a localized channel
  around an English sentence. The app now composes the copy from the
  notification kind it already receives (the templates carry no personal data)
  in all six locales, using the app's own language rather than the phone's. A
  kind this version does not know still shows the server's text, so a newer
  server never loses a notification.

`versionCode` 22.

## [v1.5.1] - 2026-12-14

### Fixed

- **The last English notification is gone.** A pull sync that found new
  examination results posted a hardcoded English title and built its plural by
  hand ("1 new result" / "N new results available"), so a German or Chinese app
  showed English. It is now a string resource with a `<plurals>` in all six
  locales, using the categories each language selects.

### Changed

- The family translations gate now runs in CI on every push, the stale
  `planned` locale list is gone, and the family-key parity test covers all six
  locales instead of English and Greek only.

`versionCode` 21.

## [v1.5.0] - 2026-12-14

### Added

- **Six languages, the same set as the web app.** German (Deutsch), French
  (Français), Spanish (Español) and Simplified Chinese (简体中文) join English
  and Greek. The language menu in Profile lists all six with their native names;
  Android 13+'s per-app language switch shows them too. Translations are
  produced and gated by the family translations tool (`format = "android"`),
  with formal address throughout (Sie / vous / usted / 您).
- Record content — biomarker names, examination text, notes — is shown as
  stored, not translated, matching the web app.

### Fixed

- **Dates and month names follow the app's language.** Charts, timelines and
  the summary date formatters used the phone's system locale, so a German app
  on an English phone rendered English month names (and vice versa below Android
  13). They now read the app's locale, and a source-scan test forbids a new
  `Locale.getDefault()` in the UI.

`versionCode` 20.

## [v1.4.1] - 2026-12-14

### Fixed

- **A refused share says why.** Creating a share link that the server refuses
  used to read "This connection can't make visit summaries" — which names
  neither the cause nor the fix. It now says that only the patient's own account
  can share their record and that the connection needs share access on the
  server.

`versionCode` 19.

## [v1.4.0] - 2026-12-13

### Added

- **A homelab server can connect over HTTP, with your eyes open.** HTTPS is
  still the default and a **public** address over `http://` is never
  connectable — no setting changes that. A private, link-local or `.local`
  address (and loopback) can be used over `http://` after you confirm one
  warning that says what it means: anyone on that network can read your health
  data in transit, while integrity stays protected by the bridge's signatures.
  Profile → Connection then shows **Unencrypted (HTTP)** with a **Require
  HTTPS** action, and the Home status sheet carries the same line. The
  exception is stored per connection and is cleared when the server address
  changes.

  This exists because the realistic self-hosted instance is a box on a LAN with
  no certificate, and the alternative — installing a custom CA — makes every
  app on the phone trust it. The family deployment standard already supports
  HTTP-only servers for VPN/loopback use (ADR-0005).

### Changed

- The transport rule is now a pure, unit-tested policy enforced in the single
  place a bridge client is built, with an architecture test that keeps it that
  way. The config comment and architecture doc now describe what the code does;
  they previously described a toggle that did not exist.

`versionCode` 18.

## [v1.3.1] - 2026-12-13

Two defects found by running the published `v1.3.0` APK on an API 37 / 16 KB
emulator against a demo tenant.

### Fixed

- **Labels no longer split mid-word at 200 % text.** Android's accessibility
  maximum rendered "Oxygen Saturatio/n" in a metric card and "Recor/ds",
  "Timeli/ne" in the bottom bar. Above the default scale the cards collapse to a
  single column so titles wrap at spaces, and the bottom bar drops its labels and
  keeps each tab's `contentDescription`, so nothing is split, clipped or shrunk.
  The 130 % header fix from `v1.3.0` still holds.
- **A failed connection says why.** A cleartext `http://` address — which the
  network policy correctly refuses — used to sit on "Connecting…" and then say
  "Software caused connection abort". The scheme is now refused before dialling
  with a sentence that explains that health data must not travel unencrypted, and
  a failed probe is classified as untrusted certificate, unreachable server,
  rejected secret or server error. The attempt is bounded instead of waiting
  indefinitely.

`versionCode` 17.

## [v1.3.0] - 2026-12-13

First stable release of the 1.3 line: the records and care features from W3 and
W3.4, on top of a startup that no longer waits for the network.

### Added

- **Records on the phone.** Documents, examinations, search, a timeline and
  grants, served by the backend bridge and readable offline from the encrypted
  cache.
- **A visit summary you can share.** A deterministic summary built from the
  record, previewed exactly as it will be sent, then shared as a frozen snapshot
  behind a passcode stored only as a hash. The patient sees the anchor and the
  language that will be used before creating the link.
- **Health Connect ingest with per-row identity**, so a re-read of the same
  record updates a row instead of duplicating it.
- **A dose ledger** with escalation and a weekly digest, and a reminder and
  quiet-hours control that actually reaches the scheduler.
- **Feature surfaces are negotiated.** `GET /status` reports which optional
  surfaces the server has enabled, so the app stops asking for features that are
  switched off instead of collecting 404s.

### Changed

- **Home renders from the cache before the sync.** Measured on a POCO X3, three
  cold starts: first content at 2,210 / 3,726 / 2,891 ms, from 4,637–4,783 ms in
  rc.10, and always before the sync completes. The latest-per-biomarker query is
  one index seek per code instead of a per-row correlated subquery.
- **The header adapts above the default font scale** instead of squeezing the
  wordmark: at 130 % and 200 % it reads as whole words, never `Assista/nt`.
- The bridge request budget is 300/min sustained with a 120-per-10-second burst,
  and concurrent reads of the same resource are coalesced instead of multiplied.

### Fixed

- **A failed sync can no longer claim the record is up to date.** Only a
  successful pass advances the last-successful stamp; a failure shows
  `Sync failed` with the time of the last success, so the chip and the empty
  state can never contradict each other.
- **"Up to date" is no longer paired with "sync to see your data".** A record
  that has synced and is genuinely empty says so, and points at connecting a
  device or adding a reading.
- **A 429 storm no longer multiplies.** The client backs off and coalesces
  in-flight reads, so a rate-limited server is asked once, not once per card.
- **The feature probe cache cannot outlive its connection.** It is keyed by the
  server it was negotiated with and cleared on purge, disconnect and
  re-onboarding, so stale flags cannot hide Timeline, Search or Documents.
- **A configured Home card is never dropped** while its catalog is still
  loading; it shows a skeleton and fills in.
- **A revoked or disabled integration reaches the device** as a typed
  `integration_revoked`, and the disabled surface stops serving.
- The startup trace now flushes its full phase breakdown, including a 6 s
  watchdog, so a slow launch names the slow part.

### Known limitations

- The 24 h soak and the TalkBack walkthrough were **not** completed for this
  release: Android's accessibility walkthrough needs tap injection, which the
  test device's MIUI build blocks until a reboot. Recorded in the W4 plan as cut.
- The remaining cold-start variance is one encrypted observation query
  (1.7–3.3 s on a cold pool). A materialised latest-per-biomarker row is the
  named follow-up.

`versionCode` 16.

## [v1.3.0-rc.11] - 2026-12-13

### Fixed

- **The last seconds of startup were the sync, not the encryption.** Measured on a POCO X3: Keystore and passphrase decoding are 0 ms, SQLCipher's open including its key derivation is ~620 ms, and the delay before content came from Home's thirteen flows racing the initial sync on the same encrypted pool. The first refresh now waits for the first content (bounded at 2 s, so a stalled cache cannot suppress sync), and every launch records a phase breakdown plus per-flow marks so the next device run names the slow part instead of guessing.

`versionCode` 15.
### Changed

- **Home renders from the cache before the sync.** The dashboard's `combine` now seeds the secondary cards (allergies, medications, exams, inbox, layout) and the biomarker catalog, so `first-content` waits only for the cached observations; the catalog falls back to each observation's own display name until it lands, and the sync is started only after `first-content` (bounded at the startup budget). The latest-per-biomarker SQL was also rewritten from a per-row correlated subquery to one index seek per distinct code. Measured on the POCO X3, three cold starts: `first-content` 2,210 / 3,726 / 2,891 ms (before: 4,637–4,783 ms), now always before `sync-done`; the 4 s budget is kept because the worst run is still 3.7 s.

## [v1.3.0-rc.10] - 2026-12-12

### Fixed

- **The app stops asking for features the server has switched off.** Every cold start produced 88 requests that could only answer 404, and a Record row that invited a tap into a disabled screen. One capability read at startup now tells the app which surfaces exist; the rest are neither requested nor shown, with the existing "turned off on this server" wording where a screen needs to explain itself. Older servers that do not report the flags keep the previous behaviour.
- **The start no longer blocks the main thread on the encrypted database.** Measured on a POCO X3: SQLCipher's first open reported 1.99 s of connection-pool contention and finished keying at +3.28 s. The Room singleton and that first open now run on the IO dispatcher, and a one-time outbox stamp no longer builds the database on every launch when its flag is already set. The loading state and the "never a false empty record" rule are unchanged.

`versionCode` 14. Pins core `v0.15.0-rc.12`.
### Changed

- **Launching no longer waits for the encrypted cache.** The Keystore passphrase and SQLCipher's first-open keying were built and paid on the main thread and then again at the first Home query; the database is now warmed on a background thread the moment the plaintext→SQLCipher migration allows it, and the one-time outbox stamp no longer builds the database on the way. On the API 37 emulator the encrypted cache is open 120 ms after process start instead of 355 ms, and first content lands around 3.1 s; on a POCO X3 the 2 s SQLCipher keying now starts with the app instead of behind the first query. The loading state, never a false empty, is unchanged, and the first-content budget is a recorded device-class figure (`STARTUP_BUDGET_MS`, 4 s) — see `docs/dev/development.md` › *Measuring a cold start*.
### Fixed

- **The app stops asking for features this server turned off.** A single signed `GET /status` now resolves the timeline, search, visit summary, share links and grants kill-switches at startup, and caches the answer for the session; a route the handshake reports off is never requested and its entry point is hidden, with the existing "turned off on this server" notice. A normal sync refreshes the handshake, so a surface turned on later appears without a restart, and a server that does not report the flags keeps the old 404 fallback.

## [v1.3.0-rc.9] - 2026-12-12

### Fixed

- **The app works against a real server again.** With a phone connected, every request came back "too many requests" and the app never finished its first sync: the server's budget is fixed, but a client that retried immediately and asked the same question from several places at once would still turn any limit into a storm. The app now obeys the server's `Retry-After`, backs off with jitter when it is absent, coalesces identical reads into one request, and meters its own cold-start reads (a burst, then one per second) so launching no longer fires everything at once.
- **A limited screen says it is limited.** Home shows "Your server asked us to slow down — retrying shortly" and loads when the gate opens; it never shows "no readings" for a rate limit.
- **No more false empty record on launch.** Home runs an explicit loading phase before the first cache read and cannot claim "up to date" without a known sync - the 13-16 s false empty state measured on a POCO X3.

`versionCode` 13. Pins core `v0.15.0-rc.11`.
### Fixed

- **A bridge rate limit is a pause, not a storm.** Every bridge request now shares one governor per connection: a 429 is honoured through its `Retry-After` (or a jittered exponential default) before any retry, identical in-flight reads are coalesced into one call, and cold-start reads are admitted through a burst-of-five, one-per-second budget. The Home tab says it is retrying shortly instead of claiming an empty record, and re-issues the blocked reads when the window closes.
- **Home no longer claims an empty or up-to-date record before it has read one.** A cold start shows a loading skeleton until the first local cache read completes, and the status chip says "Loading…" instead of "Up to date"; "Up to date" now requires a known successful sync, while a device that has never synced says so and offline keeps rendering the cached content.

## [v1.3.0-rc.8] - 2026-12-12

### Added

- **A visit summary you can hand to a doctor.** A row in Records opens one page for the next appointment: changes since the last visit, conditions, medications with dose, allergies, vaccines, the latest out-of-range results with the range that flagged them, and recent visits. Every line shows its date and where it came from, and tapping a number opens the reading with the range the server used - not today's.
- **Sharing it.** A preview of exactly what the link will contain, an expiry of 7, 14 or 30 days, and a server-generated 6-digit code shown once. The link and the code travel separately by design: the link action sends the URL only, the code action sends only the digits. Shared links lists what exists with its status and revokes on confirmation; abandoning the passcode step revokes the link it created, so nothing unopenable is left behind.
- **A PDF export** for the cases where a link is not wanted, with the honest note that a PDF cannot be revoked.

### Fixed

- **The APK is 16 KB page-size compatible.** SQLCipher moved to a release whose native libraries are 16 KB aligned, an existing encrypted database is proven to open with the new one, native libraries are stored uncompressed, and a CI gate fails if any library regresses below 4 KB alignment.
- **Secure screens stay secure.** The screenshot block is now reference-counted per window, so navigating between secure screens cannot leave one unprotected; copied codes and links are marked sensitive and cleared when the flow closes.

`versionCode` 12. Pins core `v0.15.0-rc.10`.
### Fixed

- **The APK is 16 KB page-size compatible.** SQLCipher moves to a release whose native libraries are 16 KB aligned, an existing encrypted database is proven to open with the new one, native libraries are stored uncompressed, and a gate (`scripts/check-16kb.py`) fails the build if any library regresses below 4 KB alignment.

## [v1.3.0-rc.7] - 2026-12-12

### Fixed

- **The surviving connection keeps its notifications.** Purging the active connection cleared the shared push registration, and the re-registration used the active credential - which was still the purged one. The survivor is now re-registered explicitly with its own credential, and the shared endpoint is cleared only when no connection remains.
- **Document bytes with no row are swept.** A document reconciled away from the cache left its encrypted file on disk after a purge; the purge now keeps only the documents any surviving connection still references and deletes the rest.
- **A document shared between connections keeps its bytes** when one of them is purged.

`versionCode` 11. Pins core `v0.15.0-rc.8`.
### Fixed

- **16 KB page-size devices can install and launch the app.** The APK now stores every native library uncompressed and 16 KB-aligned, and the SQLCipher dependency moved to `net.zetetic:sqlcipher-android` (4.21.0), whose `libsqlcipher.so` is built 16 KB-aligned. An existing encrypted database created by the previous library opens unchanged; `scripts/check-16kb.py` fails CI if a dependency regresses to 4 KB alignment.
## [v1.3.0-rc.6] - 2026-12-11

### Fixed

- **A revocation purges the right thing, and only on the right signal.** The earlier candidate purged a connection on any 401 - the status a rotated signing secret or a drifting clock produces - which silently deleted unsent writes and staged uploads. A 401 is now a visible "reconnect" with retries and no deletion; the purge happens only on the typed revocation answer from a signed probe, and it also runs from the background sync and a periodic probe, so a device that never opens the app still learns it was revoked.
- **Cleaning up one connection no longer breaks another.** Unregistering the push target, cancelling reminders and clearing notifications are all scoped to the connection being removed; an armed reminder can no longer fire after its connection is gone.
- **Document bytes are encrypted at rest**, existing plaintext files migrate on first read, and viewer copies are purged on screen-off, app-lock and backgrounding. The five-minute viewer-copy TTL is lazy: it is checked on the next reopen and by the `ON_STOP` purge, not by a timer.
- **Alert rules belong to a connection** and are purged with it, instead of surviving as an orphan carrying a biomarker name.

### Added

- **Share-sheet and camera intake.** A file shared from another app or a photo taken in the app lands in the chosen patient's documents through the durable upload queue, with the size limit checked before it leaves the phone.

### Fixed

- **Revocation now means revocation, not a bad signature.** A 401 (HMAC secret rotation or clock skew) is shown as an actionable "reconnect" state and retried, never a wipe; only the server's typed `integration_revoked` code from a signed/unsigned probe purges. The typed code is honoured by the foreground probe, the periodic background status probe, and the sync and pull workers, so a device that never opens the app still erases its cache. A purge covers Room caches, outbox and staged uploads, documents, viewer copies, timeline, alert rules, reminder cache/work, notifications and push registration, scoped to that connection, with an interrupted purge retried at startup.

### Device-only verification still open

- 130% font-scale screenshots and a full TalkBack walkthrough have not been completed on a device; automated accessibility tests and lint pass, but these two are not claimed as done.

## [v1.3.0-rc.5] - 2026-12-11

### Added

- **A records hub that reflects the record.** A family surface listing every saved person with the active one marked; a documents hub with every document for the active patient, including ones with no examination; an all-time timeline that merges visits, results, documents, events and doses; and one global search across all of them, grouped by source. Every one of these says plainly when the server has the surface switched off or the credential may not read it, instead of showing an empty screen.
- **Uploading a document that has no examination**, with the size limit checked before the file leaves the phone.
- **Editing what you could only read before.** Examinations, medications, allergies, vaccines, clinical events and doctors can be created, edited and deleted offline, and the change drains when the connection returns. A retried create returns the existing record rather than making a second one.
- **The owner's side of sharing.** People-with-access lists the outbound grants for the active patient and revokes one after a confirmation; a refused revoke is shown and the grant stays.

### Fixed

- **Reminders could double or vanish at the seams.** A daily capability heartbeat keeps the server's view of this device current, so exactly one side reminds; the device reports its timezone so the grace window is measured locally; a finished prescription no longer escalates; and the lock screen no longer names a medication unless the user opts in.
- **Quiet hours reach device reminders**, suppressing the notification while still recording the dose.

### Accessibility

- Every icon-only action is labelled, the small text style is now 12 sp, text scales to 130% without shrinking, and both shipped locales carry every key - enforced by tests and by lint treating missing translations and content descriptions as errors. Simple mode now gates deep links too, not just the visible tabs.

`versionCode` 9. Pins core `v0.15.0-rc.5`.

### Added

- **An all-time timeline and one global search.** A Timeline tab merges
  biomarkers, examinations, documents, clinical events and doses into one
  newest-first feed with cursor paging, type/date filters, a source line on
  every row and pull-to-refresh. Cached pages stay readable offline with a
  "cached data from …" marker. Search covers the patient, examinations, notes,
  documents (file name and extracted text), medications, biomarker names and
  events, grouped by source, with a three-character minimum and a debounced
  query. When the server turns either route off, its tab/entry is hidden and
  the Records hub says why; a credential without the grant gets a named
  "not available" state, never an empty list.
- **A documents hub for the whole patient.** Records › Documents lists every
  document of the active patient, including letters and PDFs that have no
  examination. Filter by type, date and extraction state, search by filename,
  open or download a file, and jump to the linked examination. Upload a new
  letter or PDF without inventing an examination; it survives a restart, can be
  cancelled, and is refused locally over 25 MiB. Document screens block
  screenshots, and disconnecting clears downloaded document bytes and viewer
  copies.
- **Record editing matches what the web can do.** Examination notes/date,
  medication dose/stop, allergy, vaccine, clinical-event, doctor and document
  edits/creates/deletes go through the durable outbox where the server offers
  an idempotency key: a duplicate delivery returns the existing row and clears
  the pending state, an offline edit/delete drains later, and a write that does
  not belong to the active patient is dead-lettered with a reason instead of
  being sent with the wrong connection. Offline deletes purge the cached row
  immediately. The examination edit is probed on load and hidden, with an
  explanation, when ``BRIDGE_EXAM_UPDATE_ENABLED`` is off.
- **Two appends stay online-only on purpose:** clinical-event occurrences and
  doctor creates have no server dedup key, so they use the non-retrying path —
  a lost connection shows "needs a connection" rather than retrying into a
  duplicate row.
- **Documents can be changed, not only opened.** Delete (offline-capable),
  re-extract, link/unlink an examination and include-in-extraction go through
  the outbox. Filename/date/type are not part of the shipped bridge
  `DocumentUpdate`; a document is never moved to another patient (there is no
  wire field for it).

## [v1.3.0-rc.4] - 2026-12-11

### Added

- **A daily capability heartbeat keeps reminder ownership honest.** The app
  re-reports its medication-reminder setting and its IANA timezone to the stored
  push endpoint once a day (and on first start or a zone change), so the
  server's app-binding never goes stale and resumes a second medication reminder
  beside the local one. An upgraded install reports its real setting on first
  start.
- **Quiet hours on this phone.** Reminders can be silenced during a chosen
  window (22:00–07:00 by default shape, off by default). The dose is still
  recorded for adherence and escalation; security and system alerts are never
  silenced.
- **Lock-screen privacy.** Reminder notifications are generic ("Time for a
  scheduled dose") and hidden on the lock screen unless "Show medication names
  on the lock screen" is turned on.

### Fixed

- **Double medication reminders.** The server now receives the device's current
  capability and zone at least daily, closing the stale-binding window that
  produced one local and one server reminder for the same dose.

## [v1.3.0-rc.3] - 2026-12-11

### Added

- **Medication reminders come from the prescription, not a separate reminder.** Each active medication's reminders are derived from its record (time of day, days of the week, or an every-N-days interval) and stop when the prescription ends or the medication is no longer active; "only when needed" medications never remind, and a frequency the app cannot express (for example "twice a week" without chosen days) says so instead of firing at a guessed time. The next dose is shown and the schedule edited in the medication's detail page; the edit goes through the offline queue and keeps the record's existing cadence, so the server rebuilds its own reminders from the same record and a refused edit says why. Local reminders are on by default for a connected patient and are re-armed after a clock or timezone change. A daylight-saving transition produces exactly one reminder.
- **Data-quality screen.** Profile › Sync › Data quality shows, per source, the coverage window, the last sample, visible gaps, and the honest reason a metric is empty — no source, update required, no permission, source/metric off, history import pending, not recognised by the server, rejected during validation, or simply no readings. It reuses the existing availability and permission states, keeps Manual Entry out of the Health Connect matrix, and shows counters only: no health values and no record names.
- **Duplicate readings are surfaced, not dropped silently.** A `/sync` answer now carries its `rejected`, `mapping_gaps` and `possible_duplicates` counters into the app. The Sync result shows a plain warning ("this may duplicate an existing result") plus separate counts for metrics the server does not recognise and readings it rejected during validation; the warning is persisted until you dismiss it or a newer non-zero result replaces it.
- **Read-only CGM glucose view.** The glucose biomarker detail links to a daily curve built from the stored readings, with an explicit "Time in range needs server analytics" label. The app never computes TIR, GMI or hypo-burden on the device.
- **Background Health Connect reads on Android 15+.** The app declares and requests `READ_HEALTH_DATA_IN_BACKGROUND` on its own from Sync settings, and the periodic worker only reads while the app is backgrounded when both the "Background reads" setting and the system grant allow it — a real gate, not a stored flag. The Advanced card shows the live grant state and the existing OEM battery/autostart guidance; a missing grant is also shown on the Sync source card, which reports "Background reads skipped — permission missing" instead of a plain success.
- **Partial Health Connect grants are visible and repairable.** Sync settings lists "Steps ok · Sleep denied", shows a permission-denied status on the affected type, and a repair action re-requests only the missing permissions. The source card reports "N need permission", the per-type sync health records the grant, and a denied type never stops the other enabled types from syncing.
- **A 90-day Health Connect history import that actually finishes.** With `READ_HEALTH_DATA_HISTORY` (Android 14+) the one-time import reads 90 days; Android 12/13 keeps the honest ~30-day cap and says so. The import is a resumable, checkpointed walk with a determinate progress bar, so a killed or interrupted run resumes where it stopped instead of restarting.

### Changed

- **Incremental Health Connect reads use change tokens.** Record types now read through `HealthConnectClient.getChanges` with an opaque per-type token instead of a wall-clock cursor; deletions are ignored and an expired token resumes from the last confirmed watermark (never "now"). Steps, distance and calories keep the bounded daily aggregate walk. The cursor store migrates the old epoch-ms values once, so upgrading loses no data.

## [v1.3.0-rc.2] - 2026-12-10

### Fixed

- **The QR scanner follows the phone's orientation.** The ZXing capture activity inherited the library's forced `sensorLandscape`; the app manifest now overrides it to `unspecified`, so the scanner opens and rotates with the device.

## [v1.3.0-rc.1] - 2026-12-10

### Added

- **Health Connect reads 36 types, not 13.** Resting heart rate, HRV (RMSSD), VO₂max, sleep stages, exercise sessions (type, duration, energy), speed, power, floors, wheelchair pushes, body fat, lean mass, bone mass, basal metabolic rate, nutrition (energy, protein, carbs, fat), hydration, mindfulness, menstrual flow and period — each mapped to the server catalog (`health-assistant-seeds` 1.1.0). Sleep stages, exercise type and menstrual flow are categorical: they render as state timelines, not fake numbers, and are excluded from manual entry and alert rules.
- **Per-reading identity.** Every record the app sends carries a stable id derived from the Health Connect record id and its own timestamp, so a re-sync updates instead of duplicating — including a three-sample heart-rate series and both halves of a blood-pressure pair.
- **Honest Health Connect availability.** Three states — no provider, update required, permission denied — with copy that does not send F-Droid users to Play.
- **Push endpoints are confirmed.** Registration now asks the server to push a one-time challenge and the app confirms it, so a leaked bridge secret cannot redirect health notifications.

### Changed

- **No Google Play services dependency** — the onboarding QR scanner now uses ZXing (`com.journeyapps:zxing-android-embedded` 4.3.0, Apache-2.0) instead of ML Kit's `play-services-code-scanner`, so the app ships without any GMS dependency.
- **Health Connect on the stable client** — `androidx.health.connect:connect-client` moves from `1.1.0-alpha02` to `1.1.0`; no behaviour change.

## [v1.2.1] - 2026-12-10

### Changed

- **Builds against core `v0.14.0-rc.6`** — the pinned core release for CI and release builds (reference ranges, unit normalization, blood-pressure identity, ops baseline).

### Added

- **Shareable diagnostics from Profile › Sync** — a preview-first export built from an explicit allowlist (app version/code, Android API level, sync counters and status classes, dead-letter counts and reason classes, error classes and timings). Names, record ids, filenames, free text, health values and tokens never enter the bundle, and nothing is uploaded by the app.

- **About page** (Profile › About) — the family `AboutPanel` pattern as a native page: app identity + version, description, Contact & Connect links (website, GitHub, tap-to-copy email), creator, tech-stack chips, the medical disclaimer, open-source licenses, and copyright — in English and Greek.

- **In-app language picker (Profile › Language)** — System default / English / Ελληνικά, applied instantly (platform `LocaleManager` on Android 13+, `AppCompatDelegate` below). `MainActivity` is now `AppCompatActivity` with `launchMode="singleTop"` — which also fixes widget taps on an already-open app silently dropping their navigation.
- **Full Greek translation** — the app is now fully localized: 435 strings translated, with the remaining entries intentionally English (brand names, URLs, format examples). Health Assistant also supports **per-app languages** (Android 13+): set its language independently of the phone in Settings → Apps → Health Assistant → Language, and adding a new locale is a documented, gate-enforced process (`docs/dev` + android/AGENTS.md).

### Added

- **Appearance presets (Profile › Appearance)** — three color themes: **Aurora** (new default — one periwinkle-indigo family, cool neutral surfaces), **Classic teal** (the original scheme), and **Material You** (wallpaper colors on Android 12+). AMOLED and high-contrast layer on top of any preset; a tap applies instantly.

### Fixed

- **The battery-optimisation button asks the system for the exemption instead of storing a flag.** It now opens the real Doze whitelist request, falls back to the vendor and system settings screens, and shows live state; the write-only setting is gone.
- **Sync fails closed without the encrypted outbox.** If the encrypted store is unavailable the worker aborts with a logged, non-PHI error instead of writing to a plaintext database.
- **The sync frequency now matches the periodic worker** — choosing 15, 30 or 60 minutes reschedules background sync immediately, and "Manual only" really cancels it; "Sync now" still drains on demand.
- **Medication and allergy writes can no longer be lost offline** — every create now goes through the durable mutation queue (client-generated UUID as the server idempotency key, so retries never duplicate) and the row appears immediately as "pending"; the queue is drained on the next sync and replaces the pending row. Deletes stay online-only: without a connection the app now says it needs a connection instead of silently failing, and a server-side edit conflict is surfaced rather than overwritten.
- **The database passphrase no longer falls back to plaintext** — an existing `ha_db_key_plain` passphrase is migrated into the Keystore-backed store and deleted before use; if secure storage is unavailable and there is no legacy key, key resolution fails closed instead of creating a plaintext key. The mutation queue now carries the durable create/update/delete API (client UUID, typed outcomes, server-wins edit conflicts) used by the offline-write migration.
- **Health Connect sync no longer silently skips data after a failed read** — a type's cursor now advances only after a clean read; a revoked permission or transient error keeps the old cursor, retries the same window on the next sync, and records the per-type error class (no health values in logs).
- **Layout switching now applies instantly** (Home status dropdown › Layout) — the layout pick updates the UI synchronously via an optimistic override instead of waiting on the DataStore write round-trip, with a live-collector regression test pinning the repository's reactivity.
- **Profile redesign** — the gray card containers are gone: settings render as transparent groups with inset hairline dividers between rows (the modern settings-list look), matching the mode + appearance sections and the flattened connection block. The **Simple/Advanced** and **Appearance** selectors are now single compact rows (current value as the subtitle) that open dropdown menus — the fully-expanded mode picker remains in the onboarding wizard.
- **Home header rework** — the server URL is gone from the header (it lives in Profile), the "Ask the assistant" card became a compact **AI button** in the header, and a new **status dropdown** (next to the AI button) gathers the sync status ("Up to date · Updated X ago" / syncing / offline / needs attention), a Sync-now action, **Edit dashboard**, the **Layout style** picker (Grid/List/Simple), and connection switching — replacing the separate status row, view-style menu, and edit button.

### Added

- **Open-source readiness**: `LICENSE` (Apache-2.0 — the README always claimed it; the file now exists), `CODE_OF_CONDUCT.md`, `SECURITY.md`, `SUPPORT.md`, issue templates + PR checklist, Dependabot (gradle + actions, toolchain pins excluded), and `.gitleaks.toml` (full-history scan clean on CI's gitleaks 8.30.1; the two hits are committed onboarding test fixtures, allowlisted with rationale).
- **GitHub Actions**: `ci.yml` (full gate — build + composite suites; clones the public core repo for the bridge-SDK composite build), `release.yml` (v* tag → tag/version guard → signed-when-configured release APK attached with a stable-name alias), `gitleaks.yml` (push/PR/weekly, full history).
- CI-configurable signing: release builds sign with `-Pkeystore*` project properties when present (repo secrets in CI), falling back to debug signing; the SDK composite path is overridable via `HA_KOTLIN_SDK_DIR`.
- README: CI/gitleaks/release/license badges + an Install section with the stable APK link.

### Changed

- **Docs restructured to the family audience-split tree** — `docs/user/` (new user guide: getting started, feature catalog, offline & your data, troubleshooting) and `docs/dev/` (architecture, development workflow incl. the release runbook, UI patterns, dev troubleshooting), plus `docs/README.md`, `docs/STATUS.md`, and a machine-readable `docs/docs-tree.json` nav source of truth. The UI-redesign plan moved out of the tracked tree into the internal (gitignored) `dev/` directory.

## [v1.2.0] - 2026-10-09

### Added

- **Offline-first, connection-scoped caches** — every domain (observations, biomarkers, examinations, documents, medications, allergies, vaccines, clinical events, notifications) is cached per connection (Room v9 with a `cache_meta` staleness table), so switching patients can never show another connection's rows and cached data serves instantly offline.
- **Staleness UX** — a shared "Updated X ago" chip on every cached screen, "Showing saved data · offline" banners, and a new Profile › **Data & storage** page (per-domain row counts, last refresh, clear cached data, downloaded-documents size + clear).
- **Simple / Advanced mode** — a first-run "How do you want to use the app?" pick plus an instant Profile switch; SIMPLE keeps the essentials (Home, Records basics, connection, app-lock) with large-print cards, ADVANCED reveals the full surface.
- **Biomarker detail depth** — Min/Max/Average/Last stats row over the selected range, real Δ-vs-previous trend chips (list + detail), and a state-change timeline for categorical biomarkers instead of a coerced chart.
- **Local health alerts** — plain-language rule builder ("Alert me when Heart rate is above 120 for 5 minutes"), window + cooldown evaluator, `ha_alert` notification channel, Profile › Alerts, and "Set an alert" straight from a biomarker's detail screen.
- **Home-screen widgets** — Latest vitals (2×2), a configurable single-metric ring (2×1), and a live heart-rate widget (4×2) with sparkline; battery-capped refresh straight from the offline cache.
- **Wellness overview** — Records › Biomarkers › Overview: up to 3 biomarkers normalized (min-max or z-score) onto one timeline for correlation, with a searchable picker and persisted selection.
- **Chart upgrades** — time-based axes, reference-range bands, tap-to-inspect markers, and pinch-zoom that expands dense telemetry with raw-window fetch + adaptive ticks.
- **Polish & accessibility** — animated value transitions, chart entry animation (both honoring reduce-motion), shimmer skeleton loading, haptics (alert fire, chart tap, pull-to-refresh), adaptive dynamic-color range bands, TalkBack fallbacks for every chart and widget row, and a 2× font-scale layout gate.
- **Sync dead-letter management** — bounded dead-letter previews, revive-all, and 429-aware release.
- Debug-build-only on-device verification driver (broadcast-driven; documented in `docs/TROUBLESHOOTING.md`).

### Changed

- **Native charts replace the WebView** — the "Advanced charts" WebView is gone; the native Vico chart handles everything.
- **Three-tab shell** — Today merged into Home (one check-in surface) and Insights dissolved: biomarkers live under Records.
- **Profile hub → detail pages**; rich content now renders natively (biomarker About, document extracted text, patient notes + AI impressions on exams, full notification detail, server notification preferences/triggers, doctors directory); PWA hand-off via Chrome Custom Tabs.
- **Baseline Profile ships in the APK** — faster cold starts (regeneration runbook in `docs/TROUBLESHOOTING.md`).

### Fixed

- Chart range windows showed the **oldest** slice — now newest-first, now-anchored.
- The offline banner never cleared after connectivity recovery.
- Profile › Sync section crash (nested scrolling under infinite height).
- Two release-build (R8) crashes: SQLCipher JNI resolution and the ML Kit code scanner.
- Crash-loop on launch from a missing Koin interface binding (`AlertEngine.AlertNotifier`), plus an on-device DI resolution test so the class is caught in the gate.

## [v1.1.0] - 2026-08-13

Phase L release readiness: version bump, debug StrictMode, release build green
with R8 + resource shrinking. (Historical note: 1.1.0 was never tagged — this
changelog starts at v1.2.0, the first tag-driven release.)
