#!/usr/bin/env python3
"""Sync the bundled device catalog asset and bridge catalog fixture from core.

The single source of truth is the core repo's
``backend/app/extensions/catalog/devices.json`` (schemaVersion 1) plus the
bridge conformance fixture
``integrations/health-assistant-bridge/conformance/fixtures/catalog.json``.
This script embeds devices.json in
``shared/src/commonMain/kotlin/io/healthassistant/shared/devices/DefaultDeviceCatalogJson.kt``
so the KMP shared module ships an offline copy without a JVM-only resource
loader, and copies the catalog fixture to
``shared/src/jvmTest/resources/fixtures/catalog.json`` for the golden parser
test.

Usage:
    python3 scripts/sync-device-catalog.py            # regenerate both
    python3 scripts/sync-device-catalog.py --check    # exit 1 when stale

Source resolution (first match wins):
    --source PATH        explicit devices.json path (relative to cwd)
    --core-dir DIR       core repo root (relative to the app repo root)
    $HA_CORE_DIR         core repo root (relative to the app repo root)
    ../core              sibling checkout, relative to the app repo root

Internal device research notes (`notes`) are stripped from the bundled
projection because the app never renders them; the generated asset only
carries the fields the app consumes.

``--check`` compares the parsed bundled projections (notes omitted) and the
parsed catalog fixture, so whitespace or key-order changes never fail the
drift gate; any consumed-field change does.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSET = (
    ROOT
    / "shared"
    / "src"
    / "commonMain"
    / "kotlin"
    / "io"
    / "healthassistant"
    / "shared"
    / "devices"
    / "DefaultDeviceCatalogJson.kt"
)
CATALOG_REL = Path("backend") / "app" / "extensions" / "catalog" / "devices.json"
CATALOG_FIXTURE_REL = (
    Path("integrations")
    / "health-assistant-bridge"
    / "conformance"
    / "fixtures"
    / "catalog.json"
)
CATALOG_FIXTURE = ROOT / "shared" / "src" / "jvmTest" / "resources" / "fixtures" / "catalog.json"
ISO_DATE = re.compile(r"^\d{4}-\d{2}-\d{2}$")

HEADER = (
    "// Generated from core/backend/app/extensions/catalog/devices.json — DO NOT EDIT.\n"
    "// Regenerate with: python3 scripts/sync-device-catalog.py\n"
)


def resolve_core_root(args: argparse.Namespace) -> tuple[Path, Path]:
    if args.source:
        path = Path(args.source).expanduser()
        source = path if path.is_absolute() else (Path.cwd() / path).resolve()
        if len(source.parents) > 4:
            return source.parents[4].resolve(), source
        return source.parent.resolve(), source
    raw = args.core_dir or os.environ.get("HA_CORE_DIR")
    if raw:
        core = Path(raw).expanduser()
        if not core.is_absolute():
            core = ROOT / core
    else:
        core = ROOT / ".." / "core"
    core = core.resolve()
    return core, (core / CATALOG_REL).resolve()


def resolve_fixture_source(core_root: Path) -> Path:
    return (core_root / CATALOG_FIXTURE_REL).resolve()


def load_document(path: Path) -> dict:
    try:
        text = path.read_text(encoding="utf-8")
    except OSError as exc:
        print(f"error: cannot read device catalog {path}: {exc}", file=sys.stderr)
        raise SystemExit(1)
    try:
        document = json.loads(text)
    except json.JSONDecodeError as exc:
        print(f"error: {path} is not valid JSON: {exc}", file=sys.stderr)
        raise SystemExit(1)
    if not isinstance(document, dict):
        print("error: device catalog must be a JSON object", file=sys.stderr)
        raise SystemExit(1)
    schema = document.get("schemaVersion")
    if isinstance(schema, bool) or not isinstance(schema, int) or schema < 1:
        print("error: schemaVersion must be a positive integer", file=sys.stderr)
        raise SystemExit(1)
    updated = document.get("updated")
    if not isinstance(updated, str) or not ISO_DATE.fullmatch(updated):
        print("error: updated must be an ISO date (YYYY-MM-DD)", file=sys.stderr)
        raise SystemExit(1)
    devices = document.get("devices")
    if not isinstance(devices, list) or not devices:
        print("error: devices must be a non-empty list", file=sys.stderr)
        raise SystemExit(1)
    return document


INTERNAL_DEVICE_KEYS = frozenset({"notes"})


def bundle_document(document: dict) -> dict:
    bundled = dict(document)
    devices = []
    for raw in document["devices"]:
        if isinstance(raw, dict):
            devices.append({key: value for key, value in raw.items() if key not in INTERNAL_DEVICE_KEYS})
        else:
            devices.append(raw)
    bundled["devices"] = devices
    return bundled


def canonical_payload(document: dict) -> str:
    payload = json.dumps(document, indent=2, ensure_ascii=False, sort_keys=True)
    payload = payload.replace("$", "\\u0024")
    if '"""' in payload:
        print(
            "error: device catalog JSON contains triple quotes; cannot embed in a Kotlin raw string",
            file=sys.stderr,
        )
        raise SystemExit(1)
    return payload


def render_asset(document: dict) -> str:
    return (
        HEADER
        + "package io.healthassistant.shared.devices\n\n"
        + "val defaultDeviceCatalogJson: String =\n"
        + '    """'
        + canonical_payload(bundle_document(document))
        + '"""\n'
    )


def load_fixture(path: Path) -> tuple[dict, str]:
    try:
        text = path.read_text(encoding="utf-8")
    except OSError as exc:
        print(f"error: cannot read catalog fixture {path}: {exc}", file=sys.stderr)
        raise SystemExit(1)
    try:
        document = json.loads(text)
    except json.JSONDecodeError as exc:
        print(f"error: {path} is not valid JSON: {exc}", file=sys.stderr)
        raise SystemExit(1)
    if not isinstance(document, dict):
        print("error: catalog fixture must be a JSON object", file=sys.stderr)
        raise SystemExit(1)
    return document, text


def extract_embedded(text: str) -> dict:
    parts = text.split('"""')
    if len(parts) != 3:
        print(
            "error: bundled asset is malformed (expected one Kotlin raw string)",
            file=sys.stderr,
        )
        raise SystemExit(1)
    try:
        return json.loads(parts[1])
    except json.JSONDecodeError as exc:
        print(f"error: bundled asset is not valid JSON: {exc}", file=sys.stderr)
        raise SystemExit(1)


def normalize(document: object) -> str:
    return json.dumps(document, sort_keys=True, separators=(",", ":"), ensure_ascii=False)


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="fail when the bundled asset is stale")
    parser.add_argument("--source", help="explicit path to core devices.json (relative to cwd)")
    parser.add_argument(
        "--core-dir",
        help=(
            "core repo root; a relative path resolves against the app repo root, "
            "and the default is $HA_CORE_DIR or ../core (so sibling checkout ../core "
            "works from the repo root)"
        ),
    )
    args = parser.parse_args(argv)

    core_root, source = resolve_core_root(args)
    document = load_document(source)
    fixture_source = resolve_fixture_source(core_root)
    fixture_document, fixture_text = load_fixture(fixture_source)

    if args.check:
        if not ASSET.is_file():
            print(f"device catalog bundle is missing: {ASSET.relative_to(ROOT)}", file=sys.stderr)
            return 1
        embedded = extract_embedded(ASSET.read_text(encoding="utf-8"))
        if normalize(embedded) != normalize(bundle_document(document)):
            print(
                "device catalog bundle is stale: run python3 scripts/sync-device-catalog.py",
                file=sys.stderr,
            )
            return 1
        if not CATALOG_FIXTURE.is_file():
            print(f"catalog fixture is missing: {CATALOG_FIXTURE.relative_to(ROOT)}", file=sys.stderr)
            return 1
        copied_document, _ = load_fixture(CATALOG_FIXTURE)
        if normalize(copied_document) != normalize(fixture_document):
            print(
                "catalog fixture is stale: run python3 scripts/sync-device-catalog.py",
                file=sys.stderr,
            )
            return 1
        print("device catalog bundle and catalog fixture are up to date")
        return 0

    ASSET.parent.mkdir(parents=True, exist_ok=True)
    ASSET.write_text(render_asset(document), encoding="utf-8")
    print(f"wrote {ASSET.relative_to(ROOT)} from {source}")
    CATALOG_FIXTURE.parent.mkdir(parents=True, exist_ok=True)
    CATALOG_FIXTURE.write_text(fixture_text if fixture_text.endswith("\n") else fixture_text + "\n", encoding="utf-8")
    print(f"wrote {CATALOG_FIXTURE.relative_to(ROOT)} from {fixture_source}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
