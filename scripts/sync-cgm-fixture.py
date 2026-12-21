#!/usr/bin/env python3
"""Sync and check the bundled CGM analytics golden fixture from core.

The single source of truth is the core repo's bridge conformance fixture
``integrations/health-assistant-bridge/conformance/fixtures/cgm-analytics.json``.
This script copies it byte-for-byte (normalized to one trailing newline) to
``shared/src/jvmTest/resources/fixtures/cgm_analytics.json`` for the golden
parser tests.

The core root must be explicit: pass ``--core DIR`` or set ``$HA_CORE_DIR``
(relative paths resolve against this app repo root). There is no implicit
``../core`` fallback. ``--check`` only reads and exits 1 when the bundled copy
is missing or differs; it never writes.

Usage:
    HA_CORE_DIR=../core python3 scripts/sync-cgm-fixture.py
    HA_CORE_DIR=../core python3 scripts/sync-cgm-fixture.py --check
    python3 scripts/sync-cgm-fixture.py --core ../core --check
    python3 scripts/sync-cgm-fixture.py --self-test
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CORE_FIXTURE_REL = (
    Path("integrations")
    / "health-assistant-bridge"
    / "conformance"
    / "fixtures"
    / "cgm-analytics.json"
)
LOCAL_FIXTURE_REL = (
    Path("shared")
    / "src"
    / "jvmTest"
    / "resources"
    / "fixtures"
    / "cgm_analytics.json"
)
LOCAL_FIXTURE = ROOT / LOCAL_FIXTURE_REL
MAX_FIXTURE_BYTES = 256 * 1024


class FixtureError(Exception):
    """Raised when a fixture cannot be read or fails validation."""


def resolve_source(core_arg: str | None) -> Path:
    raw = core_arg or os.environ.get("HA_CORE_DIR")
    if not raw:
        raise FixtureError(
            "set HA_CORE_DIR or pass --core DIR pointing at the core repo root"
        )
    core = Path(raw).expanduser()
    if not core.is_absolute():
        core = ROOT / core
    return (core.resolve() / CORE_FIXTURE_REL).resolve()


def validate_document(text: str, path: Path) -> dict:
    try:
        document = json.loads(text)
    except json.JSONDecodeError as exc:
        raise FixtureError(f"{path} is not valid JSON: {exc}") from exc
    if not isinstance(document, dict):
        raise FixtureError(f"{path} must contain a JSON object")
    schema = document.get("schemaVersion")
    if isinstance(schema, bool) or schema != 1:
        raise FixtureError(f"{path}: schemaVersion must be 1")
    if not isinstance(document.get("patientId"), str):
        raise FixtureError(f"{path}: patientId must be a string")
    for key in ("window", "source", "thresholds", "agp", "quality"):
        if not isinstance(document.get(key), dict):
            raise FixtureError(f"{path}: {key} must be an object")
    unit = document.get("unit")
    if not isinstance(unit, str) or not unit.strip():
        raise FixtureError(f"{path}: unit must be a non-empty string")
    if "metrics" not in document or not (
        document["metrics"] is None or isinstance(document["metrics"], dict)
    ):
        raise FixtureError(f"{path}: metrics must be an object or null")
    if not isinstance(document.get("disclaimer"), str):
        raise FixtureError(f"{path}: disclaimer must be a string")
    thresholds = document["thresholds"]
    values = []
    for key in ("veryLow", "low", "high", "veryHigh"):
        value = thresholds.get(key)
        if isinstance(value, bool) or not isinstance(value, (int, float)) or value < 0:
            raise FixtureError(f"{path}: thresholds.{key} must be a non-negative number")
        values.append(value)
    if values != sorted(values):
        raise FixtureError(f"{path}: thresholds must be ordered veryLow <= low <= high <= veryHigh")
    readings = document["source"].get("readings")
    if isinstance(readings, bool) or not isinstance(readings, int) or readings < 0:
        raise FixtureError(f"{path}: source.readings must be a non-negative integer")
    agp = document["agp"]
    if not isinstance(agp.get("available"), bool):
        raise FixtureError(f"{path}: agp.available must be a boolean")
    bins = agp.get("bins")
    if not isinstance(bins, list):
        raise FixtureError(f"{path}: agp.bins must be a list")
    if agp["available"] and not bins:
        raise FixtureError(f"{path}: agp.available requires bins")
    window = document["window"]
    days = window.get("days")
    if isinstance(days, bool) or not isinstance(days, int) or days < 1:
        raise FixtureError(f"{path}: window.days must be a positive integer")
    return document


def fixture_payload(path: Path) -> bytes:
    try:
        if not path.is_file():
            raise FixtureError(f"cannot read CGM fixture {path}: file is missing")
        size = path.stat().st_size
        if size == 0:
            raise FixtureError(f"CGM fixture {path} is empty")
        if size > MAX_FIXTURE_BYTES:
            raise FixtureError(
                f"CGM fixture {path} is {size} bytes, above the {MAX_FIXTURE_BYTES}-byte cap"
            )
        data = path.read_bytes()
    except OSError as exc:
        raise FixtureError(f"cannot read CGM fixture {path}: {exc}") from exc
    if not data:
        raise FixtureError(f"CGM fixture {path} is empty")
    if len(data) > MAX_FIXTURE_BYTES:
        raise FixtureError(
            f"CGM fixture {path} is {len(data)} bytes, above the {MAX_FIXTURE_BYTES}-byte cap"
        )
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError as exc:
        raise FixtureError(f"CGM fixture {path} is not valid UTF-8: {exc}") from exc
    validate_document(text, path)
    normalized = text if text.endswith("\n") else text + "\n"
    return normalized.encode("utf-8")


def compare_fixture(expected: bytes, target: Path) -> str | None:
    if not target.is_file():
        return "missing"
    try:
        actual = target.read_bytes()
    except OSError as exc:
        return f"unreadable: {exc}"
    return None if actual == expected else "stale"


def summarize(expected: bytes) -> str:
    digest = hashlib.sha256(expected).hexdigest()[:12]
    return f"{len(expected)} bytes, sha256 {digest}"


def self_test() -> int:
    valid = json.dumps(
        {
            "schemaVersion": 1,
            "patientId": "patient-1",
            "window": {
                "start": "2026-12-01T00:00:00Z",
                "end": "2026-12-15T00:00:00Z",
                "days": 14,
                "timezone": "UTC",
            },
            "source": {
                "biomarkerCodes": ["2339-0"],
                "biomarkerSlugs": ["glucose"],
                "readings": 10,
                "skippedReadings": 0,
            },
            "unit": "mg/dL",
            "thresholds": {
                "veryLow": 54,
                "low": 70,
                "high": 180,
                "veryHigh": 250,
                "unit": "mg/dL",
            },
            "metrics": None,
            "agp": {"available": False, "bins": []},
            "quality": {"readings": 10},
            "disclaimer": "Informational.",
        }
    )
    validate_document(valid, Path("self-test"))
    invalid_documents = [
        "[]",
        "not json",
        valid.replace('"schemaVersion": 1', '"schemaVersion": 2'),
        valid.replace('"thresholds": {', '"thresholds": {"x": 1, ').replace(
            '"veryLow": 54, "low": 70, "high": 180, "veryHigh": 250, ', ""
        ),
        valid.replace('"agp": {"available": false, "bins": []}', '"agp": {"available": true, "bins": []}'),
        valid.replace('"metrics": null', '"metrics": "bad"'),
    ]
    for document in invalid_documents:
        try:
            validate_document(document, Path("self-test"))
        except FixtureError:
            continue
        print(f"self-test FAIL: accepted invalid document: {document[:80]}", file=sys.stderr)
        return 1
    with tempfile.TemporaryDirectory() as tmp:
        source = Path(tmp) / "cgm-analytics.json"
        target = Path(tmp) / "out" / "cgm_analytics.json"
        source.write_text(valid, encoding="utf-8")
        expected = fixture_payload(source)
        if not expected.endswith(b"\n"):
            print("self-test FAIL: payload was not newline-normalized", file=sys.stderr)
            return 1
        if compare_fixture(expected, target) != "missing":
            print("self-test FAIL: missing target was not detected", file=sys.stderr)
            return 1
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(expected)
        if compare_fixture(expected, target) is not None:
            print("self-test FAIL: synced target was not accepted", file=sys.stderr)
            return 1
        target.write_bytes(expected + b" ")
        if compare_fixture(expected, target) != "stale":
            print("self-test FAIL: drifted target was not detected", file=sys.stderr)
            return 1
    print("self-test OK: validation, newline normalization, missing/stale detection")
    return 0


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(
        description="Sync or --check the bundled CGM analytics golden fixture from core."
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="fail (exit 1) when the bundled fixture is missing or differs; never writes",
    )
    parser.add_argument(
        "--core",
        help=(
            "core repo root; a relative path resolves against the app repo root, "
            "or set $HA_CORE_DIR (both explicit; no fallback)"
        ),
    )
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="run offline validation and drift-detection self-tests and exit",
    )
    args = parser.parse_args(argv)

    if args.self_test:
        return self_test()

    try:
        source = resolve_source(args.core)
        expected = fixture_payload(source)
    except FixtureError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1

    if args.check:
        problem = compare_fixture(expected, LOCAL_FIXTURE)
        if problem is not None:
            print(
                f"CGM analytics fixture is {problem}: {LOCAL_FIXTURE_REL} ({summarize(expected)} "
                f"expected from {source}); run python3 scripts/sync-cgm-fixture.py",
                file=sys.stderr,
            )
            return 1
        print(f"CGM analytics fixture is up to date ({summarize(expected)})")
        return 0

    LOCAL_FIXTURE.parent.mkdir(parents=True, exist_ok=True)
    LOCAL_FIXTURE.write_bytes(expected)
    print(f"wrote {LOCAL_FIXTURE_REL} ({summarize(expected)}) from {source}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
