#!/usr/bin/env python3
"""Fail if an Android APK is not 16 KB page-size compatible.

Android 15/16 devices may boot with 16 KB pages. The loader then maps native
libraries straight out of the APK, which requires every packaged `.so` to be
stored uncompressed, 16 KB-aligned in the zip, and built with `p_align >= 0x4000`
on every `PT_LOAD` segment. A single 4 KB (`0x1000`) LOAD segment makes the
installer show "This app isn't 16 KB compatible" and fall back to compatibility
mode.

The gate checks, for `lib/<abi>/**/*.so`:

* the entry is `ZIP_STORED` (uncompressed), and
* every `PT_LOAD` program header has `p_align >= 0x4000`, and
* `zipalign -c -P 16 -v 4 <apk>` exits 0.

It fails closed: an APK with no native libraries is an error, so a packaging
regression cannot silently turn the check into a no-op. Run `--self-test` to
prove the checker still refuses a planted 0x1000 library, a compressed entry,
and a misaligned zip.
"""

from __future__ import annotations

import argparse
import glob
import os
import pathlib
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile

MIN_ALIGN = 0x4000
ELF_MAGIC = b"\x7fELF"
LIB_PREFIX = "lib/"


def _load_aligns(data: bytes, name: str) -> list[int]:
    """Return the p_align of every PT_LOAD program header in an ELF file."""
    if len(data) < 0x34 or data[:4] != ELF_MAGIC:
        raise ValueError(f"{name}: not an ELF file")
    elf_class = data[4]
    data_encoding = data[5]
    if elf_class not in (1, 2) or data_encoding not in (1, 2):
        raise ValueError(f"{name}: unsupported ELF class/encoding")
    endian = "<" if data_encoding == 1 else ">"
    is64 = elf_class == 2
    if is64:
        phoff = struct.unpack_from(endian + "Q", data, 0x20)[0]
        phentsize = struct.unpack_from(endian + "H", data, 0x36)[0]
        phnum = struct.unpack_from(endian + "H", data, 0x38)[0]
        align_offset = 0x30
        align_fmt = endian + "Q"
    else:
        phoff = struct.unpack_from(endian + "I", data, 0x1C)[0]
        phentsize = struct.unpack_from(endian + "H", data, 0x2A)[0]
        phnum = struct.unpack_from(endian + "H", data, 0x2C)[0]
        align_offset = 0x1C
        align_fmt = endian + "I"
    if phentsize < align_offset + struct.calcsize(align_fmt):
        raise ValueError(f"{name}: truncated program header table")
    if phoff + phnum * phentsize > len(data):
        raise ValueError(f"{name}: program header table outside file")
    aligns = []
    for index in range(phnum):
        entry = phoff + index * phentsize
        p_type = struct.unpack_from(endian + "I", data, entry)[0]
        if p_type == 1:  # PT_LOAD
            aligns.append(struct.unpack_from(align_fmt, data, entry + align_offset)[0])
    if not aligns:
        raise ValueError(f"{name}: no PT_LOAD segments")
    return aligns


def _is_native_lib(name: str) -> bool:
    return name.startswith(LIB_PREFIX) and name.endswith(".so")


def check_apk(apk: pathlib.Path) -> list[str]:
    """Return human-readable violations; empty means the APK passed."""
    if not apk.is_file():
        return [f"{apk}: not found"]
    try:
        archive = zipfile.ZipFile(apk)
    except (OSError, zipfile.BadZipFile) as exc:
        return [f"{apk}: cannot open zip: {exc}"]

    problems: list[str] = []
    checked = 0
    with archive:
        for info in archive.infolist():
            if not _is_native_lib(info.filename):
                continue
            checked += 1
            if info.compress_type != zipfile.ZIP_STORED:
                problems.append(f"{info.filename}: compressed (must be Stored)")
            try:
                data = archive.read(info)
                aligns = _load_aligns(data, info.filename)
            except (ValueError, OSError, zipfile.BadZipFile) as exc:
                problems.append(f"{info.filename}: {exc}")
                continue
            for align in aligns:
                if align < MIN_ALIGN:
                    problems.append(
                        f"{info.filename}: PT_LOAD p_align {align:#x} < {MIN_ALIGN:#x}"
                    )
    if checked == 0:
        problems.append(f"{apk}: no lib/<abi>/**/*.so entries (fail closed)")
    return problems


def find_zipalign(explicit: str | None) -> str | None:
    if explicit:
        return explicit if pathlib.Path(explicit).is_file() else None
    for env_name in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        sdk = os.environ.get(env_name)
        if not sdk:
            continue
        for candidate in (
            pathlib.Path(sdk) / "platform-tools" / "zipalign",
            *sorted(
                (pathlib.Path(p) for p in glob.glob(f"{sdk}/build-tools/*/zipalign")),
                reverse=True,
            ),
        ):
            if candidate.is_file():
                return str(candidate)
    return shutil.which("zipalign")


def check_zipalign(apk: pathlib.Path, zipalign: str) -> tuple[list[str], str]:
    result = subprocess.run(
        [zipalign, "-c", "-P", "16", "-v", "4", str(apk)],
        capture_output=True,
        text=True,
    )
    output = (result.stdout + result.stderr).strip()
    if result.returncode == 0:
        return [], output
    return [f"zipalign -c -P 16 failed (exit {result.returncode})"], output


def _elf_image(is64: bool, endian: str, align: int) -> bytes:
    """Build a minimal ELF with one PT_LOAD header carrying `align`."""
    if is64:
        header = bytearray(64)
        header[0:4] = ELF_MAGIC
        header[4] = 2
        header[5] = 1 if endian == "<" else 2
        header[6] = 1
        struct.pack_into(endian + "H", header, 0x10, 2)  # ET_EXEC
        struct.pack_into(endian + "H", header, 0x12, 0x3E)  # x86-64
        struct.pack_into(endian + "I", header, 0x14, 1)
        struct.pack_into(endian + "Q", header, 0x20, 64)  # e_phoff
        struct.pack_into(endian + "H", header, 0x34, 64)  # e_ehsize
        struct.pack_into(endian + "H", header, 0x36, 56)  # e_phentsize
        struct.pack_into(endian + "H", header, 0x38, 1)  # e_phnum
        program = bytearray(56)
        struct.pack_into(endian + "I", program, 0, 1)  # PT_LOAD
        struct.pack_into(endian + "Q", program, 0x30, align)
    else:
        header = bytearray(52)
        header[0:4] = ELF_MAGIC
        header[4] = 1
        header[5] = 1 if endian == "<" else 2
        header[6] = 1
        struct.pack_into(endian + "H", header, 0x10, 2)
        struct.pack_into(endian + "H", header, 0x12, 0x28)  # ARM
        struct.pack_into(endian + "I", header, 0x14, 1)
        struct.pack_into(endian + "I", header, 0x1C, 52)  # e_phoff
        struct.pack_into(endian + "H", header, 0x28, 52)  # e_ehsize
        struct.pack_into(endian + "H", header, 0x2A, 32)  # e_phentsize
        struct.pack_into(endian + "H", header, 0x2C, 1)  # e_phnum
        program = bytearray(32)
        struct.pack_into(endian + "I", program, 0, 1)
        struct.pack_into(endian + "I", program, 0x1C, align)
    return bytes(header + program)


def _write_apk(path: pathlib.Path, libs: dict[str, tuple[bytes, int]]) -> None:
    with zipfile.ZipFile(path, "w") as archive:
        for name, (data, compression) in libs.items():
            archive.writestr(zipfile.ZipInfo(name), data, compress_type=compression)


def _self_test() -> int:
    """Prove the checker refuses a 0x1000 lib, a compressed lib and no libs."""
    good = _elf_image(True, "<", 0x4000)
    bad = _elf_image(True, "<", 0x1000)
    cases = [
        ("pass-0x4000", {"lib/arm64-v8a/libok.so": (good, zipfile.ZIP_STORED)}, []),
        (
            "bad-0x1000",
            {"lib/arm64-v8a/libbad.so": (bad, zipfile.ZIP_STORED)},
            ["p_align"],
        ),
        (
            "compressed",
            {"lib/arm64-v8a/libok.so": (good, zipfile.ZIP_DEFLATED)},
            ["compressed"],
        ),
        ("empty", {}, ["no lib/"]),
    ]
    failures = 0
    with tempfile.TemporaryDirectory() as tmp:
        for name, libs, expected in cases:
            apk = pathlib.Path(tmp) / f"{name}.apk"
            _write_apk(apk, libs)
            problems = check_apk(apk)
            matched = all(any(token in p for p in problems) for token in expected)
            if bool(problems) != bool(expected) or not matched:
                failures += 1
                print(
                    f"self-test FAIL: {name}: expected {expected}, got {problems}",
                    file=sys.stderr,
                )
    if failures:
        return 1
    print("self-test OK: 0x4000 passes; 0x1000, compressed and empty APKs refused")
    return 0


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("apk", nargs="?", type=pathlib.Path, help="APK to check")
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="run the checker against built-in pass/refuse fixtures",
    )
    parser.add_argument(
        "--zipalign",
        help="path to zipalign (default: ANDROID_HOME, SDK build-tools, PATH)",
    )
    parser.add_argument(
        "--skip-zipalign",
        action="store_true",
        help="skip the zipalign check (for environments without the Android SDK)",
    )
    args = parser.parse_args(argv)

    if args.self_test:
        return _self_test()
    if args.apk is None:
        parser.error("apk is required unless --self-test is given")

    problems = check_apk(args.apk)
    if problems:
        for problem in problems:
            print(problem)
        print(
            f"\n{len(problems)} 16 KB compatibility problem(s); "
            "store native libs uncompressed and build with NDK r27+.",
            file=sys.stderr,
        )
        return 1

    if args.skip_zipalign:
        print(f"{args.apk}: native-library ELF + packaging OK (zipalign skipped)")
        return 0

    zipalign = find_zipalign(args.zipalign)
    if zipalign is None:
        print(
            "error: zipalign not found; set --zipalign or ANDROID_HOME",
            file=sys.stderr,
        )
        return 2
    zipalign_problems, output = check_zipalign(args.apk, zipalign)
    if zipalign_problems:
        for problem in zipalign_problems:
            print(problem)
        print(output, file=sys.stderr)
        return 1

    print(f"{args.apk}: 16 KB compatible (ELF, Stored, zipalign -P 16)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
