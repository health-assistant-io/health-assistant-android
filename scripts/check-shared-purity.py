#!/usr/bin/env python3
"""Fail if shared/src/commonMain imports a platform-only symbol.

C1 / B-lite v2 (android-foundation-correctness §W0.4, task 7). The compiler is
the real guarantee: `kotlin-sdk` lives in `jvmMain`, so `commonMain` cannot see
`BridgeClient`/`Signing` or any JVM stdlib. This lint is belt-and-braces and is
intentionally narrow: it scans **import lines only**, which is what the Kotlin
compiler resolves. A fully-qualified reference is still caught by the compiler,
not here.

Rules for `shared/src/commonMain`:

* refuse `java.*`, `javax.*`, `android.*`, `androidx.*`, `okhttp3.*`
* refuse the JVM-only bridge client surface:
  `io.healthassistant.bridge.BridgeClient` and `io.healthassistant.bridge.Signing`
* allow the pure wire models from `io.healthassistant.bridge.*`

Fails closed: a missing/empty commonMain tree is an error (exit 2), never a
pass. Run with `--self-test` to prove a refusal and a pass both work.
"""

from __future__ import annotations

import argparse
import pathlib
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
COMMON_MAIN = ROOT / "shared" / "src" / "commonMain"

BANNED_PREFIXES = (
    "java.",
    "javax.",
    "android.",
    "androidx.",
    "okhttp3.",
)

# The wire-model package is shared on purpose; these two names are the JVM-only
# client/crypto surface that must never leak into commonMain.
BANNED_BRIDGE = (
    "io.healthassistant.bridge.BridgeClient",
    "io.healthassistant.bridge.Signing",
)
BRIDGE_PACKAGE = "io.healthassistant.bridge"


def _import_target(line: str) -> str | None:
    """Return the fully-qualified name of an import line, else None."""
    stripped = line.strip()
    if not stripped.startswith("import "):
        return None
    # Drop a trailing line comment, then `as Alias` is the second token.
    body = stripped[len("import ") :].split("//", 1)[0].strip()
    if not body:
        return None
    return body.split()[0]


def _violation(fqn: str) -> str | None:
    if fqn.startswith(BANNED_PREFIXES):
        return f"banned platform import '{fqn}'"
    for banned in BANNED_BRIDGE:
        if fqn == banned or fqn.startswith(banned + "."):
            return f"JVM-only bridge import '{fqn}'"
    if fqn == BRIDGE_PACKAGE + ".*":
        # A wildcard would pull BridgeClient/Signing in unseen; refuse it rather
        # than pretend the allowlist covers it.
        return f"wildcard bridge import '{fqn}' hides the JVM-only client"
    return None


def scan(common_main: pathlib.Path) -> list[str]:
    problems: list[str] = []
    files = sorted(common_main.rglob("*.kt"))
    for path in files:
        try:
            text = path.read_text(encoding="utf-8")
        except OSError as exc:
            raise SystemExit(f"error: cannot read {path}: {exc}")
        for lineno, line in enumerate(text.splitlines(), start=1):
            fqn = _import_target(line)
            if fqn is None:
                continue
            reason = _violation(fqn)
            if reason is not None:
                problems.append(f"{path}:{lineno}: {reason}")
    return problems


def _self_test() -> int:
    """Prove the checker refuses a planted import and passes a clean tree."""
    cases = [
        (
            "pass",
            "import io.healthassistant.bridge.SyncPayload\n"
            "import kotlinx.serialization.Serializable\n"
            "import io.healthassistant.shared.time.Clock\n",
            0,
        ),
        ("java", "import java.time.Instant\n", 1),
        ("androidx", "import androidx.compose.runtime.Composable\n", 1),
        ("bridge-client", "import io.healthassistant.bridge.BridgeClient\n", 1),
        ("signing", "import io.healthassistant.bridge.Signing\n", 1),
        ("wildcard", "import io.healthassistant.bridge.*\n", 1),
    ]
    failures = 0
    for name, source, expected in cases:
        with tempfile.TemporaryDirectory() as tmp:
            common = pathlib.Path(tmp) / "shared" / "src" / "commonMain"
            common.mkdir(parents=True)
            (common / "Case.kt").write_text(source, encoding="utf-8")
            got = len(scan(common))
            if got != expected:
                failures += 1
                print(
                    f"self-test FAIL: {name}: expected {expected} violation(s), got {got}",
                    file=sys.stderr,
                )
    if failures:
        return 1
    print("self-test OK: pass case clean; java/androidx/BridgeClient/Signing refused")
    return 0


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="run the checker against built-in pass/refuse fixtures",
    )
    args = parser.parse_args(argv)

    if args.self_test:
        return _self_test()

    if not COMMON_MAIN.is_dir():
        print(f"error: missing source set {COMMON_MAIN}", file=sys.stderr)
        return 2
    if not any(COMMON_MAIN.rglob("*.kt")):
        print(f"error: no Kotlin files under {COMMON_MAIN}", file=sys.stderr)
        return 2

    problems = scan(COMMON_MAIN)
    if problems:
        for problem in problems:
            print(problem)
        print(
            f"\n{len(problems)} banned import(s) in commonMain; "
            "move the code to jvmMain or use a common abstraction.",
            file=sys.stderr,
        )
        return 1

    print(f"shared commonMain purity OK ({COMMON_MAIN.relative_to(ROOT)})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
