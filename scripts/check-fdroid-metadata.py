#!/usr/bin/env python3
"""Check the F-Droid / fastlane listing metadata against its limits.

F-Droid rejects a listing whose title, short description or changelog exceeds
its limits, and the changelog file is named by the Android `versionCode`, so a
version bump with no matching changelog silently ships an empty release note.

Exit 0 when every rule passes; exit 1 with one line per failure.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
META = ROOT / "fastlane" / "metadata" / "android"
GRADLE = ROOT / "android" / "app" / "build.gradle.kts"

LIMITS = {
    "title.txt": 30,
    "short_description.txt": 80,
    "full_description.txt": 4000,
}
CHANGELOG_LIMIT = 500

# F-Droid's own policy language: a health app may not claim to diagnose, treat
# or cure. The disclaimer wording is allowed, so only positive claims are
# searched for.
CLAIM = re.compile(r"\b(diagnos\w*|cures?\b|treats?\b|cures?\b|medical advice)\b", re.I)
DISCLAIMER = re.compile(r"not a substitute|δεν (αποτελεί|υποκαθιστά)", re.I)


def version_code() -> int | None:
    text = GRADLE.read_text()
    match = re.search(r"versionCode\s*=\s*(\d+)", text)
    return int(match.group(1)) if match else None


def main() -> int:
    failures: list[str] = []
    if not META.is_dir():
        print(f"missing metadata tree: {META}", file=sys.stderr)
        return 1

    code = version_code()
    if code is None:
        failures.append(f"could not read versionCode from {GRADLE}")

    locales = sorted(p for p in META.iterdir() if p.is_dir())
    if not locales:
        failures.append("no locale directory under fastlane/metadata/android")
    if not any(p.name.startswith("en") for p in locales):
        failures.append("no English locale directory (F-Droid requires en-US)")

    for locale in locales:
        for name, limit in LIMITS.items():
            path = locale / name
            if not path.is_file():
                failures.append(f"{locale.name}/{name}: missing")
                continue
            value = path.read_text().strip()
            if not value:
                failures.append(f"{locale.name}/{name}: empty")
                continue
            if len(value) > limit:
                failures.append(f"{locale.name}/{name}: {len(value)} chars > {limit}")
            if name == "short_description.txt" and "\n" in value:
                failures.append(f"{locale.name}/{name}: must be a single line")
            if name == "full_description.txt":
                for line_no, line in enumerate(value.splitlines(), 1):
                    if CLAIM.search(line) and not DISCLAIMER.search(line):
                        failures.append(
                            f"{locale.name}/{name}:{line_no}: clinical claim "
                            f"({line.strip()[:60]!r})"
                        )

        if code is not None:
            changelog = locale / "changelogs" / f"{code}.txt"
            if not changelog.is_file():
                failures.append(
                    f"{locale.name}/changelogs/{code}.txt: missing for versionCode {code}"
                )
            else:
                value = changelog.read_text().strip()
                if len(value) > CHANGELOG_LIMIT:
                    failures.append(
                        f"{locale.name}/changelogs/{code}.txt: "
                        f"{len(value)} chars > {CHANGELOG_LIMIT}"
                    )

    for failure in failures:
        print(f"FAIL {failure}", file=sys.stderr)
    if failures:
        return 1
    print(f"fdroid metadata ok: {len(locales)} locale(s), versionCode {code}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
