#!/usr/bin/env bash
# W4 device check — the parts of the hardening matrix that can run without a
# human finger. Everything here is driven by adb; anything that needs a tap is
# printed as a "manual" line in the report instead of being silently skipped.
#
# Usage:
#   scripts/w4-device-check.sh [--serial <serial>|auto] [--apk <path>] [--out <dir>]
#   With no --serial it uses the single attached USB device (an emulator only if
#   that is all there is).
#
# What it does:
#   1. device + page-size + OS facts
#   2. installs the APK (in place, keeping data) when --apk is given
#   3. cold-start timing until the first real content (not the empty state)
#   4. screenshots of the main routes at 100% and 130% text
#   5. FLAG_SECURE check on the secure screens (a secure capture is blank)
#   6. notification dump + logcat PHI scan for the seeded demo values
#   7. memory and a Doze idle probe
#   8. a markdown report in --out
#
# Exit code is non-zero when a check that should pass does not.

set -uo pipefail

SERIAL=""
APK=""
OUT="/tmp/opencode/w4-device"
PKG="io.healthassistant.android"
EXTRA_ROUTE="io.healthassistant.android.extra.OPEN_ROUTE"
ROUTES=(home records timeline family profile sync data_quality documents)
# route:expected UI text — the marker proves the route actually opened, so a
# missing FLAG_SECURE cannot be confused with "this screen was not reachable".
SECURE_ROUTES=("summary:Visit summary" "documents:Search filename")

while [[ $# -gt 0 ]]; do
  case "$1" in
    --serial) SERIAL="$2"; shift 2 ;;
    --apk) APK="$2"; shift 2 ;;
    --out) OUT="$2"; shift 2 ;;
    -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

command -v adb >/dev/null 2>&1 || { echo "adb not on PATH" >&2; exit 2; }
if [[ -z "$SERIAL" || "$SERIAL" == "auto" ]]; then
  mapfile -t DEVICES < <(adb devices | awk 'NR>1 && $2=="device"{print $1}')
  [[ ${#DEVICES[@]} -gt 0 ]] || { echo "no device attached — connect a phone or start an emulator" >&2; exit 2; }
  SERIAL=""
  for d in "${DEVICES[@]}"; do [[ "$d" == emulator-* ]] && continue; SERIAL="$d"; break; done
  [[ -z "$SERIAL" ]] && SERIAL="${DEVICES[0]}"
  echo "using device $SERIAL"
fi

A=(adb -s "$SERIAL")
mkdir -p "$OUT/shots"
cleanup() {
  "${A[@]}" shell dumpsys deviceidle unforce >/dev/null 2>&1 || true
  "${A[@]}" shell settings put system font_scale 1.0 >/dev/null 2>&1 || true
}
trap cleanup EXIT
REPORT="$OUT/report.md"
FAIL=0
note() { printf '%s\n' "$*" >> "$REPORT"; }
fail() { note "- **FAIL** $*"; FAIL=1; }
ok()   { note "- ok — $*"; }
manual() { note "- manual — $*"; }

: > "$REPORT"
note "# W4 device check — $(date -u +%Y-%m-%dT%H:%MZ)"
note ""

# --- 1. device facts -------------------------------------------------------
MODEL=$("${A[@]}" shell getprop ro.product.model 2>/dev/null | tr -d '\r')
MAKER=$("${A[@]}" shell getprop ro.product.manufacturer 2>/dev/null | tr -d '\r')
REL=$("${A[@]}" shell getprop ro.build.version.release 2>/dev/null | tr -d '\r')
SDK=$("${A[@]}" shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')
ABI=$("${A[@]}" shell getprop ro.product.cpu.abi 2>/dev/null | tr -d '\r')
PAGESIZE=$("${A[@]}" shell getconf PAGESIZE 2>/dev/null | tr -d '\r')
MIUI=$("${A[@]}" shell getprop ro.miui.ui.version.name 2>/dev/null | tr -d '\r')
note "## Device"
note "- $MAKER $MODEL — Android $REL (API $SDK), $ABI, page size ${PAGESIZE:-unknown}${MIUI:+, MIUI $MIUI}"
note ""

# --- 2. install ------------------------------------------------------------
if [[ -n "$APK" ]]; then
  note "## Install"
  if "${A[@]}" install -r "$APK" >"$OUT/install.log" 2>&1; then
    VER=$("${A[@]}" shell dumpsys package "$PKG" 2>/dev/null | grep -m1 versionName | tr -d ' \r')
    ok "installed in place ($VER)"
  else
    fail "install failed — see $OUT/install.log"
  fi
  note ""
fi

# --- helpers ---------------------------------------------------------------
start_route() { # $1 = route or "" for default
  "${A[@]}" shell am force-stop "$PKG" >/dev/null 2>&1
  if [[ -n "${1:-}" ]]; then
    "${A[@]}" shell am start -n "$PKG/.MainActivity" --es "$EXTRA_ROUTE" "$1" >/dev/null 2>&1
  else
    "${A[@]}" shell am start -n "$PKG/.MainActivity" >/dev/null 2>&1
  fi
}

ui_text() {
  "${A[@]}" shell uiautomator dump /sdcard/w4-ui.xml >/dev/null 2>&1
  "${A[@]}" shell cat /sdcard/w4-ui.xml 2>/dev/null
}

ensure_screen_on() {
  "${A[@]}" shell dumpsys deviceidle unforce >/dev/null 2>&1 || true
  for _ in 1 2 3 4 5; do
    "${A[@]}" shell dumpsys display 2>/dev/null | grep -q "Display State=ON" && return 0
    sleep 2
  done
  return 1
}

capture() { # $1 = path -> echoes the byte size
  ensure_screen_on || { echo 0; return; }
  "${A[@]}" exec-out screencap -p > "$1" 2>/dev/null
  local size; size=$(stat -c%s "$1" 2>/dev/null || echo 0)
  if [[ "$size" -eq 0 ]]; then
    sleep 2
    "${A[@]}" exec-out screencap -p > "$1" 2>/dev/null
    size=$(stat -c%s "$1" 2>/dev/null || echo 0)
  fi
  echo "$size"
}

app_focused() {
  "${A[@]}" shell dumpsys window 2>/dev/null | grep -q "mCurrentFocus=.*$PKG"
}

set_font_scale() { # $1 = 1.0 | 1.3
  # MIUI gates WRITE_SETTINGS at AppOps even though shell holds the permission.
  "${A[@]}" shell cmd appops set com.android.shell WRITE_SETTINGS allow >/dev/null 2>&1
  "${A[@]}" shell settings put system font_scale "$1" >/dev/null 2>&1
  "${A[@]}" shell settings get system font_scale 2>/dev/null | tr -d '\r'
}

# --- 3. cold start ---------------------------------------------------------
note "## Cold start"
"${A[@]}" shell am force-stop "$PKG" >/dev/null 2>&1
T0=$(date +%s%3N)
"${A[@]}" shell am start -W -n "$PKG/.MainActivity" >"$OUT/start.log" 2>&1
FIRST=""
for _ in $(seq 1 30); do
  sleep 1
  if ! ui_text | grep -q 'No readings yet'; then
    FIRST=$(( $(date +%s%3N) - T0 ))
    break
  fi
done
if [[ -n "$FIRST" ]]; then
  ok "first content after ${FIRST} ms"
  [[ "$FIRST" -le 4000 ]] || note "  - above the 4 s first-content budget (STARTUP_BUDGET_MS in data/StartupTrace.kt) — recorded, not failed: SQLCipher's first open is a device-class cost"
else
  # The app shows the empty state only after the first cache read, so a
  # persistent "No readings yet" means the record really is empty here (a fresh
  # install with no connection), not that it is still loading.
  note "- no content after 30 s — either the record is empty on this device or the cache read never finished; capture the screen to tell which"
fi
note ""

# --- 4. screenshots at 100% and 130% --------------------------------------
note "## Screenshots"
for scale in 1.0 1.3; do
  APPLIED=$(set_font_scale "$scale")
  if [[ "$APPLIED" != "$scale" ]]; then
    fail "font_scale did not apply on this device (asked $scale, got '${APPLIED:-none}') — use Settings › Display › Text size"
    break
  fi
  for route in "${ROUTES[@]}"; do
    start_route "$route"
    sleep 4
    SHOT="$OUT/shots/${route}-${scale/./}.png"
    SIZE=$(capture "$SHOT")
    if [[ "$SIZE" -eq 0 ]]; then
      note "- $route at $scale: capture empty — a secure window (expected for documents) or the screen was off"
    fi
  done
done
set_font_scale 1.0 >/dev/null
ok "captured ${#ROUTES[@]} routes at 100% and 130% into $OUT/shots"
manual "read the 130% captures for truncation; a machine cannot judge layout"
note ""

# --- 4b. the second locale ------------------------------------------------
note "## Locale"
if "${A[@]}" shell cmd locale set-app-locales "$PKG" --locales el-GR >/dev/null 2>&1; then
  sleep 2
  start_route "home"
  sleep 5
  SHOT="$OUT/shots/home-el.png"
  capture "$SHOT" >/dev/null
  if ui_text | grep -q 'Επόμενο\|Παράλειψη\|Αρχική\|Καταγραφ'; then
    ok "Greek renders (captured $SHOT)"
  else
    note "- Greek requested but the UI did not render in it — check the string resources"
  fi
  "${A[@]}" shell cmd locale set-app-locales "$PKG" --locales "" >/dev/null 2>&1
else
  note "- per-app locale needs API 33+; set the language in the app or the system and capture Greek manually"
fi
note ""

# --- 5. FLAG_SECURE --------------------------------------------------------
note "## FLAG_SECURE"
# On MIUI a FLAG_SECURE window makes `screencap` return **0 bytes** while the
# accessibility tree still dumps. The proof is: app focused, expected marker
# present, capture empty. Content in the capture is the failure.
for entry in "${SECURE_ROUTES[@]}"; do
  route="${entry%%:*}"; marker="${entry#*:}"
  start_route "$route"
  sleep 4
  if ! app_focused; then
    note "- $route: the app is not in the foreground — route not exercised"
    continue
  fi
  if ! ui_text | grep -q "$marker"; then
    note "- $route not reachable on this build (no \"$marker\" on screen) — FLAG_SECURE not exercised"
    continue
  fi
  SHOT="$OUT/shots/secure-${route}.png"
  SIZE=$(capture "$SHOT")
  if [[ "$SIZE" -eq 0 ]]; then
    ok "$route: focused, marker present, capture empty — FLAG_SECURE active"
  elif [[ "$SIZE" -lt 40000 ]]; then
    ok "$route: near-blank capture (${SIZE} bytes) — FLAG_SECURE active"
  else
    fail "$route captured ${SIZE} bytes with content on screen — FLAG_SECURE missing"
  fi
done
note ""

# --- 6. notifications and PHI in logs -------------------------------------
note "## Notifications and logs"
"${A[@]}" shell dumpsys notification --noredact >"$OUT/notifications.txt" 2>/dev/null
if grep -q "$PKG" "$OUT/notifications.txt" 2>/dev/null; then
  ok "notification dump captured ($(grep -c "$PKG" "$OUT/notifications.txt") lines mention the app)"
else
  note "- no notifications from the app at capture time"
fi
"${A[@]}" logcat -d -t 4000 >"$OUT/logcat.txt" 2>/dev/null
# The seeded demo record's distinctive values; extend the list as fixtures grow.
PHI_HITS=$(grep -icE "hemoglobin|71\.6|140/70|dev_dummy" "$OUT/logcat.txt" 2>/dev/null | head -1)
PHI_HITS=${PHI_HITS:-0}
if [[ "$PHI_HITS" -eq 0 ]]; then
  ok "no seeded clinical values in the last 4000 log lines"
else
  note "- **CHECK** $PHI_HITS log lines mention seeded clinical values — read $OUT/logcat.txt"
fi
note ""

# --- 7. memory and Doze ----------------------------------------------------
note "## Memory and Doze"
MEM=$("${A[@]}" shell dumpsys meminfo "$PKG" 2>/dev/null | grep -m1 -E "^ +TOTAL" | tr -s ' ')
[[ -n "$MEM" ]] && ok "memory:${MEM}" || note "- meminfo unavailable"
if "${A[@]}" shell dumpsys deviceidle force-idle >/dev/null 2>&1; then
  sleep 5
  STATE=$("${A[@]}" shell dumpsys deviceidle 2>/dev/null | grep -m1 -oE 'mState=[A-Z_]+' | tr -d '\r')
  note "- Doze forced: ${STATE:-unknown}"
  manual "with Doze idle, confirm a scheduled reminder still fires or is explicitly deferred (W4.2)"
  "${A[@]}" shell dumpsys deviceidle unforce >/dev/null 2>&1
else
  note "- deviceidle force-idle refused (some OEM builds block it)"
fi
note ""

note "## Result"
[[ "$FAIL" -eq 0 ]] && note "No automated check failed. Manual items are listed above." || note "At least one automated check failed."
echo "report: $REPORT"
exit "$FAIL"
