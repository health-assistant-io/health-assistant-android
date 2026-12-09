# Contributing to Health Assistant for Android

Thanks for your interest in improving **Health Assistant for Android**. This
guide covers the development setup, the verification gates, and the
conventions we review against. The deeper walkthrough lives in
[docs/dev/development.md](docs/dev/development.md).

## Before you start

- **JDK 25** on the host (`openjdk-21` is not supported by the Gradle
  launcher).
- **Android SDK** installed; set `ANDROID_HOME` to it.
- A **sibling checkout of the `health-assistant` repo** next to this one. The
  bridge Kotlin SDK is consumed as a Gradle composite build, so the two repos
  must resolve under the same parent directory:

  ```text
  Health-Assistant/
  ├── core/   # health-assistant-io/health-assistant
  └── app/    # this repository
  ```

- A device or emulator for the instrumented tests. Most work only needs the
  JVM unit-test loop.

## Build and test

From the `android/` directory:

```bash
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64
export ANDROID_HOME=$HOME/Android/Sdk

./gradlew build                           # compile + unit tests + ktlint + Android Lint
./gradlew --no-configuration-cache :shared:jvmTest :kotlin-sdk:test   # shared core + SDK (composite builds)
./gradlew :app:testDebugUnitTest          # fast JVM unit-test loop
./gradlew :app:ktlintCheck                # formatting gate
./gradlew :app:connectedDebugAndroidTest  # instrumented / Compose UI tests (device)
```

`./gradlew build` does **not** include the composite-build suites; run
`:shared:jvmTest :kotlin-sdk:test` explicitly. CI runs both, so a green local
`build` alone is not a green PR.

The HMAC parity test (`SigningParityTest`) is a correctness gate: the Kotlin
`signRequest` must match the Python `sign_request` byte-for-byte. If you
change `Signing.kt`, regenerate the golden vectors in the same commit.

## Code conventions

- **Kotlin + Compose.** Screens are plain composables; stateful route
  wrappers hold navigation. Keep pure logic in `shared/` or in a
  JVM-testable class so the fast unit-test loop covers it.
- **Design tokens only.** Colors, typography, shapes and spacing come from
  `ui/theme/` (`MaterialTheme.spacing`, `HATheme`). Do not hard-code `dp`,
  `Color` or font literals in screens.
- **Every user-facing string is a resource.** Put copy in
  `res/values/strings.xml` (with the Greek mirror in `res/values-el/`) and
  read it with `stringResource(...)`.
- **Test-first for new modules.** Every new module lands with at least one JVM
  unit test. Compose UI tests use `createComposeRule()` plus the screen's own
  `setContent` and a fake state object.
- **Keep secrets and health data local.** Never commit keystores, API keys,
  tokens, database files or captured personal data. Follow
  [SECURITY.md](SECURITY.md) for vulnerability reports.
- **Accessibility is part of the change.** Charts need a
  `contentDescription` built from their data; new screens must work in dark,
  AMOLED and high-contrast modes and survive the 2.0× font-scale gate.

## Commits

- Follow Conventional Commits: `type(scope): summary`, for example
  `fix(sync): keep the outbox after a transient 502`.
- Keep a commit focused on one change. Format with
  `./gradlew :app:ktlintFormat` and make sure `ktlintCheck` is green.
- App code (`android/`, `shared/`) commits in this repository. The Kotlin SDK
  and backend live in the sibling `core/` repository; a cross-repo change is
  two commits, one per repository, landed together.
- Update `CHANGELOG.md` under `## [Unreleased]` for any user-visible change.
  The entry belongs in the same commit as the change.
- Do not rewrite shared history or force-push a branch others may be building
  on.

## Pull requests

1. Branch from `main`.
2. Keep the PR to one feature or fix; describe the observable behavior change.
3. Add or update tests and docs in the same PR.
4. Run the verification commands above and make sure CI is green.
5. Link the issue the PR resolves, if there is one.

Review looks for correct behavior, test coverage, user-facing copy, and
accessibility. A PR that changes architecture, the wire contract or the
release path should also update the matching page under `docs/`.

## Releases

Releases are tag-driven from `main`. Maintainers handle version bumps and the
release workflow; contributors do not need to tag or publish. See
[docs/dev/development.md](docs/dev/development.md#releases) for the
maintainer runbook.
