# Project Status — Health Assistant Android app

## Current phase: v1.3.0 — shipped (2026-12-13)

The offline-first companion app covers every clinical domain with native reads,
charts, widgets, local alerts, Simple/Advanced modes and full offline operation,
and adds the records and care features of the 1.3 line: documents, examinations,
search, timeline and grants, a deterministic visit summary with frozen share
links, the dose ledger with escalation and a weekly digest, and a startup that
renders from the cache before the sync instead of waiting for the network.

The 1.3 line was validated end to end on a real POCO X3 against a live backend;
the emulator tiers prove install, cold start and 16 KB page-size compatibility
only. The 24 h soak and the TalkBack walkthrough were not completed and are
recorded as cut in the W4 plan. Next candidates live in the "Open items" table
below.

## Module status

| Module | Status | Notes |
|---|---|---|
| Onboarding + connection (QR/paste/manual, multi-connection) | ✅ stable | TOFU for self-signed certs |
| Sync engine (outbox → bridge `/sync`, `/changes` pull, dead-letter mgmt) | ✅ stable | SQLCipher-encrypted at rest |
| Offline cache (all domains, connection-scoped, `cache_meta` staleness) | ✅ stable | Room v9; atomic staleness writes |
| Health Connect source (36 types) | ✅ stable | Per-type permissions + toggles |
| Home / Records / Profile shell (3 tabs, ViewModels) | ✅ stable | All destinations migrated |
| Biomarker charts + stats + trend + state timelines | ✅ stable | Vico; pinch-zoom raw windows |
| Examinations + documents (native detail, upload, re-extract) | ✅ stable | Remembered viewer per MIME |
| Clinical records (meds/allergies/vaccines/events + doctors) | ✅ stable | CRUD via SDK readers |
| Inbox + server notification prefs/triggers + medication reminders | ✅ stable | UnifiedPush-ready |
| Simple/Advanced mode | ✅ stable | Default SIMPLE on fresh installs |
| Local alerts (M5) | ✅ stable | On-device evaluator; `ha_alert` channel |
| Widgets (M4) | ✅ stable | Glance 1.2; cache-only reads |
| Wellness overview (M6) | ✅ stable | ≤3 series, min-max/z-score |
| App lock (biometric/PIN) | ✅ stable | 60s grace |
| Baseline Profile + release build (R8) | ✅ stable | Regeneration runbook in dev docs |
| Polish & a11y (M9) | ✅ stable | Reduce-motion aware; TalkBack fallbacks; 2× font gate |

## Changelog

Kept in the root [CHANGELOG.md](../CHANGELOG.md) (Keep-a-Changelog format;
`[Unreleased]` is the live scope of the next release).

## Open items

| Item | Status | Notes |
|---|---|---|
| UI languages | ✅ six locales since v1.5.0 — `en, el, de, fr, es, zh-Hans` (same as core), produced and gated by the family translations tool (`format = "android"`); `LocaleParityTest` checks keys, placeholders, CLDR plural categories and untranslated copy; dates follow the app locale (`UiLocaleGuardTest`) |
| M3 leftovers (live HR tile on Home, today-vs-typical) | deferred | Superseded by the Home merge; revisit with user feedback |
| M7 LTTB downsampling | deferred | Only if 1-year ranges feel slow (pinch-zoom windowing covers most cases) |
| Remote, CI, signing + published APK artifacts | ✅ landed 2026-10-09 — public repo, `ci.yml`/`release.yml`/`gitleaks.yml`, release keystore (+ secrets), v1.2.0 then v1.3.0 published with a signed APK |
| Health Connect `connect-client` alpha bump | parked | Deliberate on-device-verified upgrade (new SDK-status constants broke lint in the grouped ride-along); Dependabot now excludes it |
| Vico 2 → 3 major | parked (PR #9 open) | Chart-API rewrite on a core surface — dedicated change with on-device verification |
| R7 roadmap (calendar view, AI bridging, analytics, anatomy explorer) | backlog | Calendar feasible app-side; the rest need `core/` work |
| TalkBack full walkthrough on-device | pending | Chart/widget fallbacks shipped (M9); the walkthrough remains manual |
