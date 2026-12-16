# Health Assistant Android brand sources

These files are exact copies of the approved Neuronection brand kit
(2026-12-16) **matte PNG renders** for Health Assistant. They are the canonical
sources for the Android launcher, adaptive icon, splash, monochrome icon and
in-app brand icon. Only approved 3D matte PNG renders are vendored or exposed
here — no vector/logo path artwork or SVG sources are kept in this app.

| File | Approved kit source | Used by |
|---|---|---|
| `health-512.png` | `health-assistant/logos/health-512.png` | `ha_brand_icon.png`, legacy launcher WebPs, adaptive foreground PNGs and splash PNGs |
| `mono-on-light.png` | `health-assistant/logos/mono-on-light.png` | adaptive monochrome PNG layer (alpha mask, tinted white) |
| `mono-on-dark.png` | `health-assistant/logos/mono-on-dark.png` | dark-surface reference for the mono mark (not used for resource generation) |

Regenerate the Android resources with `python3 scripts/gen-brand-android.py`
and validate them with `python3 scripts/gen-brand-android.py --check`. The
generator requires Python 3 and Pillow (`PIL`). See `docs/dev/ui-patterns.md`
for mapping and design notes.
