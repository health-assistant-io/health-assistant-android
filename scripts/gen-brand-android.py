#!/usr/bin/env python3
"""Generate and validate the Health Assistant Android brand resources.

Source of truth: the approved matte PNG renders in ``assets/brand/``
(2026-12-16). Requires Python 3 and Pillow (``PIL``), used for deterministic
PNG/WebP resizing, centering and launcher-icon masking. No SVG sources are
vendored or referenced; all Android artwork is generated from approved PNGs.

Usage:
    python3 scripts/gen-brand-android.py            # write resources
    python3 scripts/gen-brand-android.py --check    # validate hashes/dimensions/XML

Exit 0 on success; exit 1 with one line per failed check.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
BRAND = ROOT / "assets" / "brand"
RES = ROOT / "android" / "app" / "src" / "main" / "res"

# Approved palette from the Health Assistant kit.
CREAM = "#fff0ce"
CREAM_RGBA = (255, 240, 206, 255)

# Exact SHA-256 hashes of the approved matte PNG renders under assets/brand/.
EXPECTED_SOURCES = {
    "health-512.png": "e167b9a740d2c52b47c163ed76bf4da3b3dd6c652ba2cbd0e6bda63700a2f6da",
    "mono-on-dark.png": "36870af326013ce509cf288d1608fefca77b5bd5031110d5217ae85d6705fe92",
    "mono-on-light.png": "6b711f000adf7178c6a9f461bc1c941059ba70cd5813b451abb4924b95b9d27d",
}

# Exact SHA-256 hashes of the checked-in generated resources.
EXPECTED_OUTPUTS = {
    "android/app/src/main/res/drawable-hdpi/ic_splash.png": "cb76e3d795f3a34b24e77d1549f4f37d29d7022bd0b3c65c38c32897a3b5fb0b",
    "android/app/src/main/res/drawable-mdpi/ic_splash.png": "f3080158e9ec53924fdbf2f9c7745567873ca2416a771a1a3f783140edd97f11",
    "android/app/src/main/res/drawable-nodpi/ha_brand_icon.png": "85621f50838a1a1e729080b8532dac36ec8baa6ce9baeae13b3ab9d00c9d4a8c",
    "android/app/src/main/res/drawable-xhdpi/ic_splash.png": "d5698b04840c7f574c8685b462ddbfa2e1e164807575f7a0bbdbeda0f011af5c",
    "android/app/src/main/res/drawable-xxhdpi/ic_splash.png": "2adab187dbde355838b84f1506a5ff58b55521f72499927feba9fb9f8e067bc5",
    "android/app/src/main/res/drawable-xxxhdpi/ic_splash.png": "f551ffc529761136a7df337d5763b4bc09721ac43b50e4a3fb9b80f91a2e9d6e",
    "android/app/src/main/res/drawable/ic_launcher_background.xml": "b3846f2e53c69160b3c73b71625f54855a1d73f07730de13b39c627c5cc35e98",
    "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml": "dce5cc8a0617775a483b87da68e148d297ef9642a6b4b5bdaa96df7d7aace217",
    "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml": "dce5cc8a0617775a483b87da68e148d297ef9642a6b4b5bdaa96df7d7aace217",
    "android/app/src/main/res/mipmap-hdpi/ic_launcher.webp": "8a4a4c8df1963f60c63988caa74ad2eeedf054ceca628bb7967719084a199a02",
    "android/app/src/main/res/mipmap-hdpi/ic_launcher_foreground.png": "51f42781b3461f80054ac5c816c67a1cf2285128d90bbaa472a53d98539f3a0e",
    "android/app/src/main/res/mipmap-hdpi/ic_launcher_monochrome.png": "2b8476b353df7385738dbd213663dc9bf9d33a46b505105ffee3cf1e4abf4ad5",
    "android/app/src/main/res/mipmap-hdpi/ic_launcher_round.webp": "09880295e7da8209624cf466cdf5e8acad1f4afed76f33705fe2bde42d019b6d",
    "android/app/src/main/res/mipmap-mdpi/ic_launcher.webp": "208115a797790819c629e4c17ff9374fbef8f6cdc25b7201352673c37b047ccc",
    "android/app/src/main/res/mipmap-mdpi/ic_launcher_foreground.png": "a56724e73833252466dafdb3073e9afb4eb0cb199a4124e0d31ab95450928a7c",
    "android/app/src/main/res/mipmap-mdpi/ic_launcher_monochrome.png": "9e96b481c3f1f47ffd29e29df830c61e93c540af513dfd77b01cdd10ceeebb6d",
    "android/app/src/main/res/mipmap-mdpi/ic_launcher_round.webp": "0f0f4d67a6d3802b0c3a03d7e223b7542d7292ee419c84be7d79e264c954956d",
    "android/app/src/main/res/mipmap-xhdpi/ic_launcher.webp": "b121bbbb44d201446e0c8311723f8e4407281136b09620e8609879fc8d8097e2",
    "android/app/src/main/res/mipmap-xhdpi/ic_launcher_foreground.png": "7fce39d9aacb81f9fa7eab5442ec14a303a4664fa7aab57fa7da0d92eb93e4c6",
    "android/app/src/main/res/mipmap-xhdpi/ic_launcher_monochrome.png": "4bfbe4968e8304ec5b3f235142dabd071fce84645dfe5f83beeec271ee1348f0",
    "android/app/src/main/res/mipmap-xhdpi/ic_launcher_round.webp": "cacdc810c482d4151439bc5e8fe8871ca20e588cbb475e698d3da656eecba363",
    "android/app/src/main/res/mipmap-xxhdpi/ic_launcher.webp": "acbf7fa6c1a2761ab11f5bfbe990ed9cf0d570f1948f52837bcdc17c972fab0d",
    "android/app/src/main/res/mipmap-xxhdpi/ic_launcher_foreground.png": "58f5de633e658952740398fe70cdf0978c4f03f24f561c6d9c029cdb74e29cd6",
    "android/app/src/main/res/mipmap-xxhdpi/ic_launcher_monochrome.png": "98d51635c12d5a60c4726403a48ac831912a0c8a5875d56c437a0fe9f9a2a07f",
    "android/app/src/main/res/mipmap-xxhdpi/ic_launcher_round.webp": "dc9776de7c8bf156938c846538f15f0ae326b9991e4c654dfb0495c8809385d5",
    "android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp": "33a4ee4017c6d2aaba329dbc6265c27187f52203cc0a0c070f7e8ec5f6c565d5",
    "android/app/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png": "1e88de6761ff04a6fa1aadcfcdf6f80dec9b56cdc5003e7d848baa48f6abe5ff",
    "android/app/src/main/res/mipmap-xxxhdpi/ic_launcher_monochrome.png": "78812c8241c8877862c6f1c15987d499f0a3900d8d71237d5d4624195e69b4ac",
    "android/app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp": "459f280166867dbf75f9356b12ea9debd2ba2294ef77d718f7f9fb1883c86a28",
    "android/app/src/main/res/values/colors.xml": "5a0791fd1d0abfda1486d5d1f48ea05aae5b34ad11707c786f48fe1e1af41ce6",
    "android/app/src/main/res/values/themes.xml": "e3e8c3c195bff40fae7206f840ded2eaab6646c28fe8e6625655ba8afa506b30",
}

DENSITIES = {
    "mdpi": 48,
    "hdpi": 72,
    "xhdpi": 96,
    "xxhdpi": 144,
    "xxxhdpi": 192,
}

ADAPTIVE_SIZES = {
    "mdpi": 108,
    "hdpi": 162,
    "xhdpi": 216,
    "xxhdpi": 324,
    "xxxhdpi": 432,
}

SPLASH_SIZES = {
    "mdpi": 96,
    "hdpi": 144,
    "xhdpi": 192,
    "xxhdpi": 288,
    "xxxhdpi": 384,
}

BRAND_ICON = "android/app/src/main/res/drawable-nodpi/ha_brand_icon.png"
BANNED_OLD_COLORS = ("#3b82f6", "#8b5cf6", "#0f172a", "#1e293b")
OLD_PULSE_PATH = "M12,48 L26,48 L36,32 L48,70 L62,24 L72,48 L84,48"

OBSOLETE_OUTPUTS = (
    "android/app/src/main/res/drawable/ic_launcher_foreground.xml",
    "android/app/src/main/res/drawable/ic_launcher_monochrome.xml",
    "android/app/src/main/res/drawable/ic_splash.xml",
)

# Approved artwork sizes as a fraction of the canvas (68 dp foreground safe
# zone, 72 dp splash mark, 68 % legacy launcher mark).
FOREGROUND_FRACTION = 68 / 108
SPLASH_FRACTION = 72 / 96
LEGACY_FRACTION = 0.68


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    return sha256_bytes(path.read_bytes())


def _hex_android(color: str) -> str:
    value = color.lstrip("#").lower()
    if len(value) == 6:
        value = "ff" + value
    return "#" + value.upper()


def _trimmed_alpha_mark(image: Image.Image) -> Image.Image:
    bbox = image.getchannel("A").getbbox()
    if bbox is None:
        raise RuntimeError("approved brand source has no visible pixels")
    return image.crop(bbox)


def _fit_mark(mark: Image.Image, max_side: int) -> Image.Image:
    width, height = mark.size
    scale = min(max_side / width, max_side / height)
    size = (max(1, round(width * scale)), max(1, round(height * scale)))
    return mark.resize(size, Image.Resampling.LANCZOS)


def _centered_mark(mark: Image.Image, size: int, fraction: float) -> Image.Image:
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    fitted = _fit_mark(mark, round(size * fraction))
    offset = ((size - fitted.width) // 2, (size - fitted.height) // 2)
    canvas.alpha_composite(fitted, offset)
    return canvas


def _png_bytes(image: Image.Image) -> bytes:
    buf = io.BytesIO()
    image.save(buf, format="PNG", optimize=True)
    return buf.getvalue()


def _mask(size: int, round_icon: bool) -> Image.Image:
    supersample = 4
    big = size * supersample
    mask = Image.new("L", (big, big), 0)
    draw = ImageDraw.Draw(mask)
    if round_icon:
        draw.ellipse((0, 0, big - 1, big - 1), fill=255)
    else:
        radius = round(big * 0.22)
        draw.rounded_rectangle((0, 0, big - 1, big - 1), radius=radius, fill=255)
    return mask.resize((size, size), Image.Resampling.LANCZOS)


def _save_webp_lossless(image: Image.Image) -> bytes:
    buf = io.BytesIO()
    image.save(buf, format="WEBP", lossless=True, method=6, exact=True)
    return buf.getvalue()


def _monochrome_mark() -> Image.Image:
    source = Image.open(BRAND / "mono-on-light.png").convert("RGBA")
    alpha = _trimmed_alpha_mark(source).getchannel("A")
    mark = Image.new("RGBA", alpha.size, (255, 255, 255, 0))
    mark.putalpha(alpha)
    return mark


def generate_xml() -> dict[str, bytes]:
    background = f"""<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <!-- Approved Health Assistant cream background ({CREAM}). -->
    <solid android:color="{_hex_android(CREAM)}" />
</shape>
"""

    adaptive_icon = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
    <monochrome android:drawable="@mipmap/ic_launcher_monochrome" />
</adaptive-icon>
"""

    colors = """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <!-- Brand palette (kept for XML themes; Compose reads ui/theme/Color.kt).
         Launcher/splash background is the approved Health Assistant cream
         (#fff0ce); the splash and launcher marks are bitmap PNGs generated
         from the approved matte renders. -->
    <color name="ha_primary">#FF009F98</color>
    <color name="ha_primary_dark">#FF007873</color>
    <color name="ha_primary_light">#FF4CD8D2</color>
    <color name="ha_on_primary">#FFFFFFFF</color>
    <color name="ha_secondary">#FF007873</color>
    <color name="ha_background">#FFFAFCFB</color>
    <color name="ha_error">#FFBA1A1A</color>
    <color name="black">#FF000000</color>
    <color name="white">#FFFFFFFF</color>
    <color name="ha_splash_bg">#FFFFF0CE</color>
</resources>
"""

    themes = f"""<resources xmlns:tools="http://schemas.android.com/tools">
    <!-- Base application theme (XML — used for the launch screen before Compose mounts). -->
    <style name="Theme.HealthAssistant" parent="Theme.MaterialComponents.DayNight.DarkActionBar">
        <item name="colorPrimary">@color/ha_primary</item>
        <item name="colorPrimaryVariant">@color/ha_primary_dark</item>
        <item name="colorOnPrimary">@color/ha_on_primary</item>
        <item name="colorSecondary">@color/ha_secondary</item>
        <item name="colorOnSecondary">@color/ha_on_primary</item>
        <item name="android:statusBarColor">?attr/colorPrimaryVariant</item>
        <item name="android:windowBackground">@color/ha_background</item>
    </style>

    <!-- Compose screens render their own top app bar. -->
    <style name="Theme.HealthAssistant.NoActionBar" parent="Theme.HealthAssistant">
        <item name="windowActionBar">false</item>
        <item name="windowNoTitle">true</item>
    </style>

    <!-- R8: branded launch (androidx.core:core-splashscreen). The app theme is
         the post-splash theme; the launch screen shows the approved cream
         brand background + Health Assistant matte mark bitmap before Compose
         mounts. -->
    <style name="Theme.HealthAssistant.Splash" parent="Theme.SplashScreen">
        <item name="windowSplashScreenBackground">@color/ha_splash_bg</item>
        <item name="windowSplashScreenAnimatedIcon">@drawable/ic_splash</item>
        <item name="postSplashScreenTheme">@style/Theme.HealthAssistant.NoActionBar</item>
    </style>
</resources>
"""

    return {
        "android/app/src/main/res/drawable/ic_launcher_background.xml": background.encode(),
        "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml": adaptive_icon.encode(),
        "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml": adaptive_icon.encode(),
        "android/app/src/main/res/values/colors.xml": colors.encode(),
        "android/app/src/main/res/values/themes.xml": themes.encode(),
    }


def generate_all() -> dict[str, bytes]:
    source = Image.open(BRAND / "health-512.png").convert("RGBA")

    outputs = {
        BRAND_ICON: _png_bytes(
            source.resize((384, 384), Image.Resampling.LANCZOS)
        )
    }

    health_mark = _trimmed_alpha_mark(source)
    mono_mark = _monochrome_mark()

    # Legacy launcher icons (pre-API 26): approved matte render on cream.
    for density, size in DENSITIES.items():
        for round_icon in (False, True):
            filename = "ic_launcher_round.webp" if round_icon else "ic_launcher.webp"
            canvas = Image.new("RGBA", (size, size), CREAM_RGBA)
            fitted = _fit_mark(health_mark, round(size * LEGACY_FRACTION))
            offset = ((size - fitted.width) // 2, (size - fitted.height) // 2)
            canvas.alpha_composite(fitted, offset)
            mask = _mask(size, round_icon)
            alpha = ImageChops.multiply(canvas.getchannel("A"), mask)
            canvas.putalpha(alpha)
            outputs[f"android/app/src/main/res/mipmap-{density}/{filename}"] = (
                _save_webp_lossless(canvas)
            )

    # Adaptive foreground + monochrome bitmap layers (108 dp base).
    for density, size in ADAPTIVE_SIZES.items():
        outputs[
            f"android/app/src/main/res/mipmap-{density}/ic_launcher_foreground.png"
        ] = _png_bytes(_centered_mark(health_mark, size, FOREGROUND_FRACTION))
        outputs[
            f"android/app/src/main/res/mipmap-{density}/ic_launcher_monochrome.png"
        ] = _png_bytes(_centered_mark(mono_mark, size, FOREGROUND_FRACTION))

    # Splash mark bitmap (96 dp base).
    for density, size in SPLASH_SIZES.items():
        outputs[f"android/app/src/main/res/drawable-{density}/ic_splash.png"] = (
            _png_bytes(_centered_mark(health_mark, size, SPLASH_FRACTION))
        )

    outputs.update(generate_xml())
    return outputs


def check_sources() -> list[str]:
    errors = []
    svg_files = sorted(
        str(path.relative_to(ROOT)) for path in BRAND.rglob("*.svg")
    )
    for rel in svg_files:
        errors.append(f"SVG source must not be vendored: {rel}")
    for name, expected in EXPECTED_SOURCES.items():
        path = BRAND / name
        if not path.exists():
            errors.append(f"missing source assets/brand/{name}")
            continue
        actual = sha256_file(path)
        if actual != expected:
            errors.append(
                f"source hash mismatch assets/brand/{name}: {actual} != {expected}"
            )
    return errors


def _has_banned_color(text: str) -> list[str]:
    lowered = text.lower()
    return [color for color in BANNED_OLD_COLORS if color in lowered]


def _check_centered_png(
    path: Path,
    expected_size: int,
    fraction: float,
    monochrome: bool,
) -> list[str]:
    errors = []
    rel = path.relative_to(ROOT)
    if not path.exists():
        return [f"missing {rel}"]
    with Image.open(path) as im:
        if im.size != (expected_size, expected_size) or im.mode != "RGBA":
            return [
                f"{rel} must be {expected_size}x{expected_size} RGBA, "
                f"got {im.size} {im.mode}"
            ]
        rgba = im.convert("RGBA")
        corners = [
            rgba.getpixel((0, 0))[3],
            rgba.getpixel((expected_size - 1, 0))[3],
            rgba.getpixel((0, expected_size - 1))[3],
            rgba.getpixel((expected_size - 1, expected_size - 1))[3],
        ]
        if any(corners):
            errors.append(f"{rel} corners must be transparent")
        alpha = rgba.getchannel("A")
        bbox = alpha.getbbox()
        if bbox is None:
            errors.append(f"{rel} has no visible pixels")
            return errors
        target = round(expected_size * fraction)
        extent = max(bbox[2] - bbox[0], bbox[3] - bbox[1])
        if abs(extent - target) > 2:
            errors.append(
                f"{rel} mark extent {extent}px differs from expected {target}px"
            )
        center_x = (bbox[0] + bbox[2]) / 2
        center_y = (bbox[1] + bbox[3]) / 2
        if abs(center_x - expected_size / 2) > 1.5 or abs(
            center_y - expected_size / 2
        ) > 1.5:
            errors.append(f"{rel} mark is not centered")
        if monochrome:
            bad = False
            for r, g, b, a in rgba.getdata():
                if a and (r, g, b) != (255, 255, 255):
                    bad = True
                    break
            if bad:
                errors.append(f"{rel} monochrome must be pure white with alpha mask")
    return errors


def check_invariants(outputs: dict[str, bytes]) -> list[str]:
    errors = []

    # --- Binary resources -------------------------------------------------
    brand_icon = RES / "drawable-nodpi" / "ha_brand_icon.png"
    if not brand_icon.exists():
        errors.append("missing ha_brand_icon.png")
    else:
        with Image.open(brand_icon) as im:
            if im.size != (384, 384) or im.mode != "RGBA":
                errors.append(
                    f"ha_brand_icon.png must be 384x384 RGBA, got {im.size} {im.mode}"
                )

    webps = sorted(RES.glob("mipmap-*/ic_launcher*.webp"))
    if len(webps) != 10:
        errors.append(f"expected 10 launcher webp files, found {len(webps)}")
    for density, expected_size in DENSITIES.items():
        for round_icon in (False, True):
            filename = "ic_launcher_round.webp" if round_icon else "ic_launcher.webp"
            path = RES / f"mipmap-{density}" / filename
            if not path.exists():
                errors.append(f"missing {path.relative_to(ROOT)}")
                continue
            data = path.read_bytes()
            if b"VP8L" not in data[:16]:
                errors.append(f"{path.relative_to(ROOT)} is not lossless WebP")
            with Image.open(path) as im:
                if im.size != (expected_size, expected_size) or im.mode != "RGBA":
                    errors.append(
                        f"{path.relative_to(ROOT)} must be "
                        f"{expected_size}x{expected_size} RGBA, got {im.size} {im.mode}"
                    )
                rgba = im.convert("RGBA")
                corner_alpha = [
                    rgba.getpixel((0, 0))[3],
                    rgba.getpixel((expected_size - 1, 0))[3],
                    rgba.getpixel((0, expected_size - 1))[3],
                    rgba.getpixel((expected_size - 1, expected_size - 1))[3],
                ]
                if any(corner_alpha):
                    errors.append(
                        f"{path.relative_to(ROOT)} corners must be transparent"
                    )
                center = rgba.getpixel(
                    (expected_size // 2, expected_size // 2)
                )
                if center[3] != 255:
                    errors.append(f"{path.relative_to(ROOT)} center must be opaque")

    for density, size in ADAPTIVE_SIZES.items():
        errors.extend(
            _check_centered_png(
                RES / f"mipmap-{density}" / "ic_launcher_foreground.png",
                size,
                FOREGROUND_FRACTION,
                monochrome=False,
            )
        )
        errors.extend(
            _check_centered_png(
                RES / f"mipmap-{density}" / "ic_launcher_monochrome.png",
                size,
                FOREGROUND_FRACTION,
                monochrome=True,
            )
        )

    for density, size in SPLASH_SIZES.items():
        errors.extend(
            _check_centered_png(
                RES / f"drawable-{density}" / "ic_splash.png",
                size,
                SPLASH_FRACTION,
                monochrome=False,
            )
        )

    # --- XML invariants ---------------------------------------------------
    for rel in OBSOLETE_OUTPUTS:
        path = ROOT / rel
        if path.exists():
            errors.append(f"obsolete vector/resource must be removed: {rel}")

    for path in sorted(RES.rglob("*.xml")):
        if not path.parent.name.startswith("drawable"):
            continue
        rel = path.relative_to(ROOT)
        text = path.read_text()
        try:
            root = ET.fromstring(text.encode())
        except ET.ParseError as exc:
            errors.append(f"{rel}: invalid XML: {exc}")
            continue
        if root.tag.split("}")[-1] == "vector":
            errors.append(f"{rel}: vector logo XML must not be used")
        if "pathData" in text or "<vector" in text:
            errors.append(f"{rel}: vector pathData must not be present")
        for banned in _has_banned_color(text):
            errors.append(f"{rel}: banned old brand color {banned}")
        if "M12,48" in text or OLD_PULSE_PATH in text:
            errors.append(f"{rel}: old pulse path still present")

    background_path = RES / "drawable" / "ic_launcher_background.xml"
    if not background_path.exists():
        errors.append("missing drawable/ic_launcher_background.xml")
    else:
        text = background_path.read_text()
        root = ET.fromstring(text.encode())
        if root.tag.split("}")[-1] != "shape":
            errors.append("ic_launcher_background.xml must be a simple <shape>")
        if "gradient" in text.lower():
            errors.append("ic_launcher_background.xml must be a solid approved color")
        if _hex_android(CREAM) not in text.upper():
            errors.append("ic_launcher_background.xml must use approved cream #fff0ce")

    for rel in (
        "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml",
        "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml",
    ):
        path = ROOT / rel
        if not path.exists():
            errors.append(f"missing {rel}")
            continue
        text = path.read_text()
        try:
            root = ET.fromstring(text.encode())
        except ET.ParseError as exc:
            errors.append(f"{rel}: invalid XML: {exc}")
            continue
        if root.tag.split("}")[-1] != "adaptive-icon":
            errors.append(f"{rel}: root must be <adaptive-icon>")
            continue
        android = "{http://schemas.android.com/apk/res/android}"
        refs = {
            child.tag.split("}")[-1]: child.attrib.get(android + "drawable")
            for child in root
        }
        expected_refs = {
            "background": "@drawable/ic_launcher_background",
            "foreground": "@mipmap/ic_launcher_foreground",
            "monochrome": "@mipmap/ic_launcher_monochrome",
        }
        for layer, expected in expected_refs.items():
            if refs.get(layer) != expected:
                errors.append(
                    f"{rel}: {layer} must reference {expected}, got {refs.get(layer)}"
                )

    colors_path = RES / "values" / "colors.xml"
    if colors_path.exists():
        colors_text = colors_path.read_text()
        if 'name="ha_splash_bg">#FFFFF0CE</color>' not in colors_text:
            errors.append("colors.xml ha_splash_bg must be approved cream #FFF0CE")

    themes_path = RES / "values" / "themes.xml"
    if themes_path.exists():
        themes_text = themes_path.read_text()
        if (
            'name="windowSplashScreenAnimatedIcon">@drawable/ic_splash</item>'
            not in themes_text
        ):
            errors.append(
                "themes.xml windowSplashScreenAnimatedIcon must resolve @drawable/ic_splash"
            )
        if 'name="windowSplashScreenBackground">@color/ha_splash_bg</item>' not in themes_text:
            errors.append(
                "themes.xml windowSplashScreenBackground must be @color/ha_splash_bg"
            )

    for path in sorted(RES.rglob("*.xml")):
        for banned in _has_banned_color(path.read_text()):
            rel = path.relative_to(ROOT)
            errors.append(f"{rel}: banned old brand color {banned}")

    # --- Docs / README ----------------------------------------------------
    readme = ROOT / "README.md"
    if readme.exists():
        readme_text = readme.read_text()
        if "mipmap-xxxhdpi/ic_launcher.webp" not in readme_text:
            errors.append("README top logo path missing")
        for url in (
            "https://neuronection.com/logos/health.png?v=4",
            "https://neuronection.com/logos/career.png?v=4",
            "https://neuronection.com/logos/study.png?v=4",
            "https://neuronection.com/logos/desktop.png?v=4",
        ):
            if url not in readme_text:
                errors.append(f"README missing PNG hub link {url}")
        if re.search(r"https://neuronection\.com/logos/[^\s\"']+\.svg", readme_text):
            errors.append("README still contains an SVG logo URL")
        if "?v=3" in readme_text:
            errors.append("README still contains hub URL ?v=3")
        if re.search(
            r'<source[^>]*srcset="https://neuronection\.com/logos/',
            readme_text,
        ):
            errors.append("README hub logos must be single images, not dark/light pictures")
    else:
        errors.append("missing README.md")

    brand_readme = BRAND / "README.md"
    if brand_readme.exists():
        brand_readme_text = brand_readme.read_text()
        if ".svg" in brand_readme_text.lower():
            errors.append("assets/brand/README.md must not reference SVG sources")
        for name in EXPECTED_SOURCES:
            if name not in brand_readme_text:
                errors.append(f"assets/brand/README.md missing {name}")

    ui_patterns = ROOT / "docs" / "dev" / "ui-patterns.md"
    if ui_patterns.exists():
        text = ui_patterns.read_text()
        for stale in (
            "symbol-flat.svg",
            "favicon.svg",
            "mono-on-light.svg",
            "mono-on-dark.svg",
            "pathData",
        ):
            if stale in text:
                errors.append(f"docs/dev/ui-patterns.md still references {stale}")
        if "matte PNG" not in text:
            errors.append("docs/dev/ui-patterns.md must document matte PNG renders")
    else:
        errors.append("missing docs/dev/ui-patterns.md")

    # --- Generated bytes must round-trip --------------------------------
    for rel, expected in EXPECTED_OUTPUTS.items():
        path = ROOT / rel
        if not path.exists():
            errors.append(f"missing output {rel}")
            continue
        actual = path.read_bytes()
        if rel in outputs and actual != outputs[rel]:
            errors.append(f"{rel}: differs from deterministic generator output")
        if expected and sha256_bytes(actual) != expected:
            errors.append(
                f"{rel}: sha256 mismatch ({sha256_bytes(actual)} != {expected})"
            )
    for rel in sorted(outputs):
        if rel not in EXPECTED_OUTPUTS:
            errors.append(f"output missing from EXPECTED_OUTPUTS: {rel}")
    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="validate only, do not write")
    args = parser.parse_args()

    source_errors = check_sources()
    if source_errors:
        for error in source_errors:
            print(error, file=sys.stderr)
        return 1

    outputs = generate_all()

    if args.check:
        errors = check_invariants(outputs)
        if errors:
            for error in errors:
                print(error, file=sys.stderr)
            return 1
        print(
            f"OK: {len(EXPECTED_SOURCES)} approved PNG sources, "
            f"{len(EXPECTED_OUTPUTS)} generated Android resources validated"
        )
        return 0

    for rel in OBSOLETE_OUTPUTS:
        path = ROOT / rel
        if path.exists():
            path.unlink()
            print(f"removed obsolete {rel}")

    for rel, data in sorted(outputs.items()):
        path = ROOT / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        print(f"wrote {rel} ({len(data)} bytes, sha256 {sha256_bytes(data)})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
