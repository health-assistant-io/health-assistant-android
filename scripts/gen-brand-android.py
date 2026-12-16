#!/usr/bin/env python3
"""Generate and validate the Health Assistant Android brand resources.

Source of truth: the approved kit copies in ``assets/brand/`` (2026-12-16).
Requires Python 3 and Pillow (``PIL``), used for deterministic PNG/WebP
resizing and launcher-icon masking. The XML vectors are generated from the
approved SVGs with the standard library only.

Usage:
    python3 scripts/gen-brand-android.py            # write resources
    python3 scripts/gen-brand-android.py --check    # validate hashes/shapes/XML

Exit 0 on success; exit 1 with one line per failed check.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import math
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
BRAND = ROOT / "assets" / "brand"
RES = ROOT / "android" / "app" / "src" / "main" / "res"

# Approved palette from the Health Assistant kit (symbol-flat.svg / favicon.svg).
NAVY = "#142e50"
BLUE = "#3070c7"
CREAM = "#fff0ce"
FAVICON_BLUE = "#3a7cd7"
FAVICON_CREAM = "#fff1d2"
SPECTRUM = [
    (0.0, "#34d399"),
    (1 / 3, "#4fc6ff"),
    (2 / 3, "#608bff"),
    (1.0, "#a37aff"),
]

# Exact SHA-256 hashes of the approved kit files vendored under assets/brand/.
EXPECTED_SOURCES = {
    "favicon.svg": "0aba0f1b9bcf0c8dd05fc4d0669b26705bdc6332a4ca8a0bbbec72098ee283e8",
    "health-512.png": "e167b9a740d2c52b47c163ed76bf4da3b3dd6c652ba2cbd0e6bda63700a2f6da",
    "mono-on-dark.svg": "bf469c2e4c583d20af90d87e5d1eac1e836216e06773e00e991bad82b7af99e0",
    "mono-on-light.svg": "86a94a1805c0cd3330bee3273d294c593bf642e34f963afc149c376d1ccebf21",
    "symbol-flat.svg": "12c3800b84cf57b5ad7b744eda15f669f62d5306e37e4d9bffdbd075e9871afa",
}

# Exact SHA-256 hashes of the checked-in generated resources.
EXPECTED_OUTPUTS = {
    "android/app/src/main/res/drawable-nodpi/ha_brand_icon.png": "85621f50838a1a1e729080b8532dac36ec8baa6ce9baeae13b3ab9d00c9d4a8c",
    "android/app/src/main/res/mipmap-mdpi/ic_launcher.webp": "78ec86872d6ecda2054b649299a8174e44f53bf39abe8c0fa0e3c97585502a60",
    "android/app/src/main/res/mipmap-mdpi/ic_launcher_round.webp": "a3e95f7990cfa6303c17cd6eb0fdd8bdc65ba744984155a520108777fa9dae0e",
    "android/app/src/main/res/mipmap-hdpi/ic_launcher.webp": "5173bf2009815431ab03a4c11ab9a4f700c68525517486761745f63810764c09",
    "android/app/src/main/res/mipmap-hdpi/ic_launcher_round.webp": "1f0da1e0e2d9bf8816a9f7915a8a43211d62904da000bbc75109de952b00c20e",
    "android/app/src/main/res/mipmap-xhdpi/ic_launcher.webp": "339a1de4c4f34f4bd0ae00ac6e61e02816a8126ecaf635ed64196532d7055b38",
    "android/app/src/main/res/mipmap-xhdpi/ic_launcher_round.webp": "823abd0bb3958f38a349821c4b7fa52d97fcbfe41791dc18c6e430cead9572a4",
    "android/app/src/main/res/mipmap-xxhdpi/ic_launcher.webp": "5d832ddfb9afe384e1b2e6d6b954ec781055a6b5a5215419df442267ffd6f205",
    "android/app/src/main/res/mipmap-xxhdpi/ic_launcher_round.webp": "06bbbe5905b507007f47c15bcc9947c03b6446c03d9c145da8368c7aa482856a",
    "android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp": "23176a0db35101c96a608b309bfd983930a837bd1c19d5df589774f68ef0790e",
    "android/app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp": "0b031df10ed1f721db7a248649b637fec8741a808c1b65a4b6ec29200a2163d0",
    "android/app/src/main/res/drawable/ic_launcher_background.xml": "4b544f8de15b877e170bcdbb5ea146e45c16e03776be9464b8603157a860c042",
    "android/app/src/main/res/drawable/ic_launcher_foreground.xml": "653df699494d2295badab838bed568d31fd35db6f54df3ed531b6d3230f544ce",
    "android/app/src/main/res/drawable/ic_launcher_monochrome.xml": "3ae7b4e1d86bbab78da625bbd4489fba5f4ef2640a5e7a1d8913c9ea506c4a34",
    "android/app/src/main/res/drawable/ic_splash.xml": "d70001024861c775486372343c76ea7a67be7bfabb64117e407a5d194037b802",
    "android/app/src/main/res/values/colors.xml": "76fd6cfea1cd8764b342f3d1ea32da9952fae10292e4a51478a8155c23a7a591",
    "android/app/src/main/res/values/themes.xml": "44f99407dacbc9ac1ae23540501f877baea1c5bb552c87cfeafbcadda0a1eb68",
}

DENSITIES = {
    "mdpi": 48,
    "hdpi": 72,
    "xhdpi": 96,
    "xxhdpi": 144,
    "xxxhdpi": 192,
}

BRAND_ICON = "android/app/src/main/res/drawable-nodpi/ha_brand_icon.png"
BANNED_OLD_COLORS = ("#3b82f6", "#8b5cf6", "#0f172a", "#1e293b")
OLD_PULSE_PATH = "M12,48 L26,48 L36,32 L48,70 L62,24 L72,48 L84,48"


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    return sha256_bytes(path.read_bytes())


def svg_paths(svg_path: Path) -> list[ET.Element]:
    root = ET.parse(svg_path).getroot()
    return [el for el in root.iter() if el.tag.split("}")[-1] == "path"]


def parse_svg_subpaths(d: str) -> list[list[tuple[float, float]]]:
    """Flatten an SVG path (M/L/H/V/Q/Z) to polylines for area/hole geometry."""
    tokens = re.findall(r"[MmLlHhVvQqZz]|-?\d*\.?\d+(?:[eE][-+]?\d+)?", d)
    i = 0
    subpaths: list[list[tuple[float, float]]] = []
    current: list[tuple[float, float]] = []
    cx = cy = 0.0
    start = (0.0, 0.0)
    command = ""
    steps = 10

    def number() -> float:
        nonlocal i
        value = float(tokens[i])
        i += 1
        return value

    def add_point(x: float, y: float) -> None:
        current.append((x, y))

    while i < len(tokens):
        token = tokens[i]
        if token.isalpha():
            command = token
            i += 1
            if command in "Zz":
                if current:
                    current.append(current[0])
                    subpaths.append(current)
                    current = []
                cx, cy = start
            continue
        if command == "M":
            x, y = number(), number()
            add_point(x, y)
            cx, cy = x, y
            start = (x, y)
            command = "L"
        elif command == "m":
            x, y = cx + number(), cy + number()
            add_point(x, y)
            cx, cy = x, y
            start = (x, y)
            command = "l"
        elif command == "L":
            x, y = number(), number()
            add_point(x, y)
            cx, cy = x, y
        elif command == "l":
            x, y = cx + number(), cy + number()
            add_point(x, y)
            cx, cy = x, y
        elif command == "H":
            x = number()
            add_point(x, cy)
            cx = x
        elif command == "h":
            x = cx + number()
            add_point(x, cy)
            cx = x
        elif command == "V":
            y = number()
            add_point(cx, y)
            cy = y
        elif command == "v":
            y = cy + number()
            add_point(cx, y)
            cy = y
        elif command == "Q":
            x1, y1, x, y = number(), number(), number(), number()
            for k in range(1, steps + 1):
                t = k / steps
                add_point(
                    (1 - t) ** 2 * cx + 2 * (1 - t) * t * x1 + t * t * x,
                    (1 - t) ** 2 * cy + 2 * (1 - t) * t * y1 + t * t * y,
                )
            cx, cy = x, y
        elif command == "q":
            x1, y1 = cx + number(), cy + number()
            x, y = cx + number(), cy + number()
            for k in range(1, steps + 1):
                t = k / steps
                add_point(
                    (1 - t) ** 2 * cx + 2 * (1 - t) * t * x1 + t * t * x,
                    (1 - t) ** 2 * cy + 2 * (1 - t) * t * y1 + t * t * y,
                )
            cx, cy = x, y
        else:
            raise ValueError(f"unsupported SVG path command: {command}")
    if current:
        subpaths.append(current)
    return subpaths


def signed_area(points: list[tuple[float, float]]) -> float:
    area = 0.0
    for i, (x1, y1) in enumerate(points):
        x2, y2 = points[(i + 1) % len(points)]
        area += x1 * y2 - x2 * y1
    return area / 2.0


def fmt(value: float) -> str:
    text = f"{value:.3f}".rstrip("0").rstrip(".")
    return "0" if text == "-0" else text


def polygon_path(points: list[tuple[float, float]]) -> str:
    return "M" + " L".join(f"{fmt(x)} {fmt(y)}" for x, y in points) + "Z"


def _sub(a, b):
    return (a[0] - b[0], a[1] - b[1])


def _add(a, b):
    return (a[0] + b[0], a[1] + b[1])


def _mul(a, s):
    return (a[0] * s, a[1] * s)


def _norm(a):
    length = math.hypot(a[0], a[1])
    return (a[0] / length, a[1] / length)


def _cross(a, b):
    return a[0] * b[1] - a[1] * b[0]


def _dot(a, b):
    return a[0] * b[0] + a[1] * b[1]


def _line_intersection(p1, u, p2, v):
    den = _cross(u, v)
    if abs(den) < 1e-9:
        return None
    t = _cross(_sub(p2, p1), v) / den
    return _add(p1, _mul(u, t))


def _arc_points(center, start_angle, sweep, radius, steps=10):
    return [
        (
            center[0] + radius * math.cos(start_angle + sweep * k / steps),
            center[1] + radius * math.sin(start_angle + sweep * k / steps),
        )
        for k in range(1, steps)
    ]


def stroke_outline(points: list[tuple[float, float]], radius: float) -> list[tuple[float, float]]:
    """Outline polygon of an open polyline with round caps and joins."""
    segments = []
    for i in range(len(points) - 1):
        u = _norm(_sub(points[i + 1], points[i]))
        n = (-u[1], u[0])
        segments.append((u, n))

    def side_points(side: int) -> list[tuple[float, float]]:
        out = [_add(points[0], _mul(segments[0][1], side * radius))]
        for j in range(1, len(points) - 1):
            u_prev, n_prev = segments[j - 1]
            u_next, n_next = segments[j]
            turn = _cross(u_prev, u_next)
            theta = math.atan2(turn, _dot(u_prev, u_next))
            outer = (turn > 0 and side == -1) or (turn < 0 and side == 1)
            p = points[j]
            if abs(theta) < 1e-9:
                out.append(_add(p, _mul(n_prev, side * radius)))
                continue
            if outer:
                vec = _mul(n_prev, side)
                a0 = math.atan2(vec[1], vec[0])
                out.append(_add(p, _mul(n_prev, side * radius)))
                out.extend(_arc_points(p, a0, theta, radius))
                out.append(_add(p, _mul(n_next, side * radius)))
            else:
                q1 = _add(p, _mul(n_prev, side * radius))
                q2 = _add(p, _mul(n_next, side * radius))
                inter = _line_intersection(q1, u_prev, q2, u_next)
                if inter is None:
                    out.extend([q1, q2])
                else:
                    out.append(inter)
        out.append(_add(points[-1], _mul(segments[-1][1], side * radius)))
        return out

    left = side_points(1)
    right = side_points(-1)
    u0, n0 = segments[0]
    un, nn = segments[-1]
    start_cap = _arc_points(
        points[0],
        math.atan2(-n0[1], -n0[0]),
        -math.pi,
        radius,
    )
    end_cap = _arc_points(
        points[-1],
        math.atan2(nn[1], nn[0]),
        -math.pi,
        radius,
    )
    polygon = left + end_cap + list(reversed(right)) + start_cap
    if signed_area(polygon) > 0:
        polygon.reverse()
    return polygon


def _parse_symbol_flat():
    paths = {el.attrib.get("id"): el for el in svg_paths(BRAND / "symbol-flat.svg")}
    return {
        "file": paths["file"].attrib["d"],
        "paper": paths["paper"].attrib["d"],
        "record": paths["record"].attrib["d"],
        "pulse": paths["pulse"].attrib["d"],
    }


def _parse_mono():
    paths = svg_paths(BRAND / "mono-on-light.svg")
    # Order: top cut path, pulse cut path, file, record.
    top_cut = paths[0].attrib["d"]
    pulse = paths[1].attrib["d"]
    file_d = paths[2].attrib["d"]
    record_d = paths[3].attrib["d"]
    stroke_width = float(paths[1].attrib.get("stroke-width", "6"))
    return top_cut, pulse, file_d, record_d, stroke_width


def _hex_android(color: str) -> str:
    value = color.lstrip("#").lower()
    if len(value) == 6:
        value = "ff" + value
    return "#" + value.upper()


def gradient_xml(stops, start_x, start_y, end_x, end_y, indent: str) -> list[str]:
    lines = [
        f'{indent}<aapt:attr name="android:strokeColor">',
        f"{indent}    <gradient",
        f'{indent}        android:startX="{start_x}"',
        f'{indent}        android:startY="{start_y}"',
        f'{indent}        android:endX="{end_x}"',
        f'{indent}        android:endY="{end_y}"',
        f'{indent}        android:type="linear">',
    ]
    for offset, color in stops:
        lines.append(
            f'{indent}        <item android:offset="{offset}" '
            f'android:color="{_hex_android(color)}" />'
        )
    lines.extend(
        [
            f"{indent}    </gradient>",
            f"{indent}</aapt:attr>",
        ]
    )
    return lines


def brand_mark_paths(mark: dict[str, str], indent: str = "        ") -> str:
    lines = [
        f"{indent}<path",
        f'{indent}    android:fillColor="{_hex_android(BLUE)}"',
        f'{indent}    android:pathData="{mark["file"]}" />',
        f"{indent}<path",
        f'{indent}    android:fillColor="{_hex_android(CREAM)}"',
        f'{indent}    android:pathData="{mark["paper"]}" />',
        f"{indent}<path",
        f'{indent}    android:fillColor="{_hex_android(NAVY)}"',
        f'{indent}    android:pathData="{mark["record"]}" />',
        f"{indent}<path",
        f'{indent}    android:fillColor="#00000000"',
        f'{indent}    android:strokeWidth="5.35"',
        f'{indent}    android:strokeLineCap="round"',
        f'{indent}    android:strokeLineJoin="round"',
        f'{indent}    android:pathData="{mark["pulse"]}">',
    ]
    lines.extend(gradient_xml(SPECTRUM, "22", "80.17", "106", "80.17", indent + "    "))
    lines.append(f"{indent}</path>")
    return "\n".join(lines)


def generate_xml() -> dict[str, bytes]:
    mark = _parse_symbol_flat()

    mark_paths = brand_mark_paths(mark)

    foreground = f"""<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <!-- Approved Health Assistant brand mark (assets/brand/symbol-flat.svg),
         68 dp artwork centered in the 108 dp adaptive-icon safe zone. -->
    <group
        android:pivotX="64"
        android:pivotY="61"
        android:scaleX="0.62963"
        android:scaleY="0.62963"
        android:translateX="-10"
        android:translateY="-7">
{mark_paths}
    </group>
</vector>
"""

    splash = f"""<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="96dp"
    android:height="96dp"
    android:viewportWidth="96"
    android:viewportHeight="96">
    <!-- Approved Health Assistant brand mark (assets/brand/symbol-flat.svg),
         72 dp artwork centered in the 96 dp splash viewport. -->
    <group
        android:pivotX="64"
        android:pivotY="61"
        android:scaleX="0.666667"
        android:scaleY="0.666667"
        android:translateX="-16"
        android:translateY="-13">
{mark_paths}
    </group>
</vector>
"""

    background = f"""<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <!-- Approved Health Assistant cream background ({CREAM}). -->
    <path
        android:fillColor="{_hex_android(CREAM)}"
        android:pathData="M0,0h108v108h-108z" />
</vector>
"""

    top_cut_d, pulse_d, file_d, record_d, stroke_width = _parse_mono()
    top_points = parse_svg_subpaths(top_cut_d)[0]
    if top_points[0] == top_points[-1]:
        top_points = top_points[:-1]
    top_points = list(reversed(top_points))  # hole: opposite winding to the outer shapes
    pulse_points = parse_svg_subpaths(pulse_d)[0]
    pulse_hole = stroke_outline(pulse_points, stroke_width / 2.0)

    outer_area = (
        signed_area(parse_svg_subpaths(file_d)[0])
        + signed_area(parse_svg_subpaths(record_d)[0])
    )
    if signed_area(top_points) * outer_area >= 0:
        top_points.reverse()
    if signed_area(pulse_hole) * outer_area >= 0:
        pulse_hole.reverse()

    mono_path = " ".join(
        [
            file_d,
            record_d,
            polygon_path(top_points),
            polygon_path(pulse_hole),
        ]
    )
    monochrome = f"""<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <!-- Approved monochrome health mark (assets/brand/mono-on-light.svg),
         single tintable color, same 68 dp placement as the foreground. -->
    <group
        android:pivotX="64"
        android:pivotY="61"
        android:scaleX="0.62963"
        android:scaleY="0.62963"
        android:translateX="-10"
        android:translateY="-7">
        <path
            android:fillColor="#FFFFFFFF"
            android:fillType="nonZero"
            android:pathData="{mono_path}" />
    </group>
</vector>
"""

    colors = """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <!-- Brand palette (kept for the XML splash / launcher only; Compose reads
         ui/theme/Color.kt). Launcher/splash background is the approved
         Health Assistant cream (#fff0ce). -->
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

    themes = """<resources xmlns:tools="http://schemas.android.com/tools">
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
         brand background + Health Assistant mark before Compose mounts. -->
    <style name="Theme.HealthAssistant.Splash" parent="Theme.SplashScreen">
        <item name="windowSplashScreenBackground">@color/ha_splash_bg</item>
        <item name="windowSplashScreenAnimatedIcon">@drawable/ic_splash</item>
        <item name="postSplashScreenTheme">@style/Theme.HealthAssistant.NoActionBar</item>
    </style>
</resources>
"""

    return {
        "android/app/src/main/res/drawable/ic_launcher_background.xml": background.encode(),
        "android/app/src/main/res/drawable/ic_launcher_foreground.xml": foreground.encode(),
        "android/app/src/main/res/drawable/ic_launcher_monochrome.xml": monochrome.encode(),
        "android/app/src/main/res/drawable/ic_splash.xml": splash.encode(),
        "android/app/src/main/res/values/colors.xml": colors.encode(),
        "android/app/src/main/res/values/themes.xml": themes.encode(),
    }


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


def generate_binary() -> dict[str, bytes]:
    source = Image.open(BRAND / "health-512.png").convert("RGBA")

    brand_buf = io.BytesIO()
    source.resize((384, 384), Image.Resampling.LANCZOS).save(
        brand_buf, format="PNG", optimize=True
    )
    outputs = {BRAND_ICON: brand_buf.getvalue()}

    bbox = source.getchannel("A").getbbox()
    if bbox is None:
        raise RuntimeError("approved health-512.png has no visible pixels")
    trimmed = source.crop(bbox)
    background = (255, 240, 206, 255)  # approved cream #fff0ce

    for density, size in DENSITIES.items():
        for round_icon in (False, True):
            filename = "ic_launcher_round.webp" if round_icon else "ic_launcher.webp"
            target = RES / f"mipmap-{density}" / filename
            mark_size = round(size * 0.68)
            mark = trimmed.resize((mark_size, mark_size), Image.Resampling.LANCZOS)
            canvas = Image.new("RGBA", (size, size), background)
            offset = ((size - mark_size) // 2, (size - mark_size) // 2)
            canvas.alpha_composite(mark, offset)
            mask = _mask(size, round_icon)
            alpha = ImageChops.multiply(canvas.getchannel("A"), mask)
            canvas.putalpha(alpha)
            outputs[f"android/app/src/main/res/mipmap-{density}/{filename}"] = (
                _save_webp_lossless(canvas)
            )

    outputs.update(generate_xml())
    return outputs


def generate_all() -> dict[str, bytes]:
    return generate_binary()


def check_sources() -> list[str]:
    errors = []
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


def _norm_colors(text: str) -> str:
    return text.lower()


def _has_banned_color(text: str) -> list[str]:
    lowered = _norm_colors(text)
    return [color for color in BANNED_OLD_COLORS if color in lowered]


def _xml_root(data: bytes) -> ET.Element:
    return ET.fromstring(data)


def check_invariants(outputs: dict[str, bytes]) -> list[str]:
    errors = []
    android = "{http://schemas.android.com/apk/res/android}"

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

    # --- XML invariants ---------------------------------------------------
    xml_names = [
        "android/app/src/main/res/drawable/ic_launcher_background.xml",
        "android/app/src/main/res/drawable/ic_launcher_foreground.xml",
        "android/app/src/main/res/drawable/ic_launcher_monochrome.xml",
        "android/app/src/main/res/drawable/ic_splash.xml",
    ]
    for rel in xml_names:
        path = ROOT / rel
        if not path.exists():
            errors.append(f"missing {rel}")
            continue
        text = path.read_text()
        try:
            root = _xml_root(text.encode())
        except ET.ParseError as exc:
            errors.append(f"{rel}: invalid XML: {exc}")
            continue
        if root.tag.split("}")[-1] != "vector":
            errors.append(f"{rel}: root must be <vector>")
            continue
        expected_dp = "96dp" if rel.endswith("ic_splash.xml") else "108dp"
        for attr in ("width", "height"):
            if root.attrib.get(android + attr) != expected_dp:
                errors.append(f"{rel}: {attr} must be {expected_dp}")
        viewport = "96" if rel.endswith("ic_splash.xml") else "108"
        for attr in ("viewportWidth", "viewportHeight"):
            if root.attrib.get(android + attr) != viewport:
                errors.append(f"{rel}: {attr} must be {viewport}")
        for banned in _has_banned_color(text):
            errors.append(f"{rel}: banned old brand color {banned}")
        if "M12,48" in text or OLD_PULSE_PATH in text:
            errors.append(f"{rel}: old pulse path still present")

    background_path = ROOT / xml_names[0]
    if background_path.exists():
        text = _norm_colors(background_path.read_text())
        if _hex_android(CREAM) not in background_path.read_text().upper():
            errors.append("ic_launcher_background.xml must use approved cream #fff0ce")
        if "gradient" in text:
            errors.append("ic_launcher_background.xml must be a solid approved color")

    mark = _parse_symbol_flat()
    for rel in (xml_names[1], xml_names[3]):
        path = ROOT / rel
        if not path.exists():
            continue
        text = path.read_text()
        for d in (mark["file"], mark["paper"], mark["record"], mark["pulse"]):
            if d not in text:
                errors.append(f"{rel}: approved symbol-flat path missing")
        lowered = _norm_colors(text)
        approved = [
            _hex_android(BLUE).lower(),
            _hex_android(CREAM).lower(),
            _hex_android(NAVY).lower(),
        ] + [_hex_android(color).lower() for _, color in SPECTRUM]
        for color in approved:
            if color not in lowered:
                errors.append(f"{rel}: approved color {color} missing")

    for rel in (xml_names[2],):
        path = ROOT / rel
        if not path.exists():
            continue
        text = path.read_text()
        for d in (mark["file"], mark["record"]):
            if d not in text:
                errors.append(f"{rel}: approved mono symbol path missing")

    mono_path = ROOT / xml_names[2]
    if mono_path.exists():
        mono_text = mono_path.read_text()
        mono_colors = set(re.findall(r"#(?:[0-9a-fA-F]{8}|[0-9a-fA-F]{6})", mono_text))
        mono_colors = {c.upper() for c in mono_colors}
        if mono_colors != {"#FFFFFFFF"}:
            errors.append(
                f"ic_launcher_monochrome.xml must use only #FFFFFFFF, got {sorted(mono_colors)}"
            )
        root = ET.fromstring(mono_text.encode())
        paths = [el for el in root.iter() if el.tag.split("}")[-1] == "path"]
        if len(paths) != 1:
            errors.append("ic_launcher_monochrome.xml must be one tintable path")
        elif paths[0].attrib.get(android + "fillType") != "nonZero":
            errors.append("ic_launcher_monochrome.xml must use nonZero fill")
        elif paths[0].attrib.get(android + "pathData", "").count("M") < 4:
            errors.append("ic_launcher_monochrome.xml expected outer + cutout subpaths")

    for rel in (
        "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml",
        "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml",
    ):
        path = ROOT / rel
        if not path.exists():
            errors.append(f"missing {rel}")
            continue
        text = path.read_text()
        for name in (
            "@drawable/ic_launcher_background",
            "@drawable/ic_launcher_foreground",
            "@drawable/ic_launcher_monochrome",
        ):
            if name not in text:
                errors.append(f"{rel}: missing {name}")

    colors_path = ROOT / "android/app/src/main/res/values/colors.xml"
    if colors_path.exists():
        colors_text = colors_path.read_text()
        if 'name="ha_splash_bg">#FFFFF0CE</color>' not in colors_text:
            errors.append("colors.xml ha_splash_bg must be approved cream #FFF0CE")

    readme = ROOT / "README.md"
    if readme.exists():
        readme_text = readme.read_text()
        if "mipmap-xxxhdpi/ic_launcher.webp" not in readme_text:
            errors.append("README top logo path missing")
        if "?v=2" in readme_text:
            errors.append("README still contains hub URL ?v=2")

    # Generated bytes must round-trip with the deterministic generator.
    for rel, expected in EXPECTED_OUTPUTS.items():
        path = ROOT / rel
        if not path.exists():
            errors.append(f"missing output {rel}")
            continue
        actual = path.read_bytes()
        if rel in outputs and actual != outputs[rel]:
            errors.append(f"{rel}: differs from deterministic generator output")
        if expected and sha256_bytes(actual) != expected:
            errors.append(f"{rel}: sha256 mismatch ({sha256_bytes(actual)} != {expected})")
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
            f"OK: {len(EXPECTED_SOURCES)} approved sources, "
            f"{len(EXPECTED_OUTPUTS)} generated Android resources validated"
        )
        return 0

    for rel, data in sorted(outputs.items()):
        path = ROOT / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        print(f"wrote {rel} ({len(data)} bytes, sha256 {sha256_bytes(data)})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
