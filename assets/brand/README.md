# Health Assistant Android brand sources

These files are exact copies of the approved Neuronection brand kit
(2026-12-16) for Health Assistant. They are the canonical editable sources for
the Android launcher, adaptive icon, splash, monochrome icon and in-app brand
icon:

| File | Approved kit source | Used by |
|---|---|---|
| `symbol-flat.svg` | `health-assistant/logos/symbol-flat.svg` | adaptive foreground + splash vector paths |
| `favicon.svg` | `health-assistant/web/favicon.svg` | small-size reference vector (32 px viewBox) |
| `health-512.png` | `health-assistant/logos/health-512.png` | `ha_brand_icon.png` and legacy launcher icons |
| `mono-on-light.svg` | `health-assistant/logos/mono-on-light.svg` | themed monochrome launcher icon |
| `mono-on-dark.svg` | `health-assistant/logos/mono-on-dark.svg` | dark-surface reference for the mono mark |

Regenerate the Android resources with `python3 scripts/gen-brand-android.py`
and validate them with `python3 scripts/gen-brand-android.py --check`. The
generator requires Python 3 and Pillow (`PIL`). See
`docs/dev/ui-patterns.md` for mapping and design notes.
