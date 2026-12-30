#!/usr/bin/env bash
# aeroroot - install the Tiramisu temp-root app on a Meta Quest headset.
# It downloads the official APK, checks its checksum, reads the headset
# build, and installs the app over USB with adb. It contains no exploit code.
set -euo pipefail

VERSION="v0.1.4"
APK_URL="https://github.com/justbytee/tiramisu/releases/download/q2/tiramisu.apk"
APK_SHA256="f4e03f80c19e58197d804127cb3053ff2be068a10fcc52c13a25059f26bf0ddc"
APK_DIR="dist"
APK="$APK_DIR/tiramisu-$VERSION.apk"

if [ -t 1 ]; then
  BOLD=$'\e[1m'; DIM=$'\e[2m'; GREEN=$'\e[32m'; YELLOW=$'\e[33m'
  RED=$'\e[31m'; CYAN=$'\e[36m'; RESET=$'\e[0m'
else
  BOLD=""; DIM=""; GREEN=""; YELLOW=""; RED=""; CYAN=""; RESET=""
fi

say()  { printf '%s\n' "$*"; }
step() { printf '%s==>%s %s\n' "$CYAN$BOLD" "$RESET" "$*"; }
ok()   { printf '%s[ok]%s %s\n' "$GREEN" "$RESET" "$*"; }
warn() { printf '%s[warn]%s %s\n' "$YELLOW" "$RESET" "$*"; }
die()  { printf '%s[error]%s %s\n' "$RED" "$RESET" "$*" >&2; exit 1; }

usage() {
  cat <<'EOF'
aeroroot - install the Tiramisu temp-root app on a Meta Quest headset

Usage:
  ./aeroroot.sh              find the headset, check its build, install the app
  ./aeroroot.sh --check      only read the headset and check its build
  ./aeroroot.sh --download   only download and verify the app
  ./aeroroot.sh --help       show this text

The root this app gives you is temporary. A reboot removes it.
EOF
}

need_python() {
  command -v python3 >/dev/null 2>&1 || die "python3 is needed. Install it and run again."
  command -v curl >/dev/null 2>&1 || die "curl is needed. Install it and run again."
}

sha256_of() {
  python3 - "$1" <<'PY'
import hashlib, sys
h = hashlib.sha256()
with open(sys.argv[1], "rb") as f:
    for chunk in iter(lambda: f.read(1 << 20), b""):
        h.update(chunk)
print(h.hexdigest())
PY
}

ensure_apk() {
  mkdir -p "$APK_DIR"
  if [ -f "$APK" ] && [ "$(sha256_of "$APK")" = "$APK_SHA256" ]; then
    ok "Tiramisu $VERSION is already in $APK"
    return 0
  fi
  step "Downloading Tiramisu $VERSION (about 126 MB)"
  local tmp="$APK.part"
  if ! curl -fL --retry 2 --progress-bar -o "$tmp" "$APK_URL"; then
    rm -f "$tmp"
    die "Download failed. Check your internet connection and run again."
  fi
  local got
  got="$(sha256_of "$tmp")"
  if [ "$got" != "$APK_SHA256" ]; then
    rm -f "$tmp"
    die "Checksum mismatch. The download is bad or the release changed. Stop here."
  fi
  mv "$tmp" "$APK"
  ok "Downloaded and verified $APK"
  say "${DIM}sha256 $APK_SHA256${RESET}"
}

require_adb() {
  command -v adb >/dev/null 2>&1 || die \
    "adb is not found. Install Android platform-tools, add adb to PATH, and run again."
}

read_device() {
  require_adb
  local state
  state="$(adb get-state 2>/dev/null | tr -d '\r' || true)"
  if [ "$state" != "device" ]; then
    say "${YELLOW}No ready headset found.${RESET} Check these:"
    say "  1. Developer Mode is on for this headset in the Meta Horizon app."
    say "  2. The USB cable is connected and the headset is awake and unlocked."
    say "  3. You tapped Allow on the USB debugging prompt in the headset."
    say ""
    say "adb currently sees:"
    adb devices -l || true
    exit 1
  fi
  DEV="$(adb shell getprop ro.product.device 2>/dev/null | tr -d '\r')"
  INC="$(adb shell getprop ro.build.version.incremental 2>/dev/null | tr -d '\r')"
  REL="$(adb shell getprop ro.build.version.release 2>/dev/null | tr -d '\r')"
  KERNEL="$(adb shell uname -r 2>/dev/null | tr -d '\r')"
  [ -n "$INC" ] || die "Could not read the headset build number over adb."
}

show_device() {
  step "Headset"
  printf '  %-14s %s\n' "Codename:" "$DEV"
  printf '  %-14s %s\n' "Android:" "$REL"
  printf '  %-14s %s\n' "Build:" "$INC"
  printf '  %-14s %s\n' "Kernel:" "$KERNEL"
}

# Returns 0 when the build is in the app's target list, 1 when it is not,
# 3 when the target list cannot be read from the APK.
check_build() {
  local out rc
  set +e
  out="$(python3 - "$APK" "$INC" <<'PY'
import json, sys, zipfile
apk, inc = sys.argv[1], sys.argv[2]
try:
    with zipfile.ZipFile(apk) as z:
        targets = json.loads(z.read("assets/fugu/targets.json"))["targets"]
except Exception as exc:
    print("Could not read the target list from the app: %s" % exc)
    sys.exit(3)
for t in targets:
    if t["incremental"] == inc:
        print("%s|%s" % (t["name"], t["kernel"]))
        sys.exit(0)
sys.exit(1)
PY
)"
  rc=$?
  set -e
  if [ "$rc" -eq 0 ]; then
    ok "This build is in the app's target list: ${out%%|*}"
    say "     ${DIM}kernel ${out##*|}${RESET}"
    return 0
  fi
  if [ "$rc" -eq 3 ]; then
    warn "$out"
    return 3
  fi
  warn "This build is NOT in Tiramisu $VERSION's target list."
  say ""
  say "Newest builds the app covers:"
  python3 - "$APK" <<'PY'
import json, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    targets = json.loads(z.read("assets/fugu/targets.json"))["targets"]
families = [("Quest 2", "q2_"), ("Quest 3", "q3_"), ("Quest 3S", "q3s_"),
            ("Quest 3S (Xbox)", "q3sx_"), ("Quest Pro", "QPro_")]
for label, prefix in families:
    hit = [t for t in targets if t["name"].startswith(prefix)]
    if not hit:
        continue
    top = max(hit, key=lambda t: int(t["incremental"]))
    print("  %-16s %s  (kernel %s)" % (label, top["incremental"], top["kernel"]))
PY
  return 1
}

download_only() {
  need_python
  ensure_apk
  say ""
  ok "Ready: $APK"
  say "Install it on a Quest with: adb install -r -g \"$APK\""
}

main() {
  local mode="install"
  case "${1:-}" in
    "") ;;
    --check) mode="check" ;;
    --download) mode="download" ;;
    -h|--help) usage; exit 0 ;;
    *) usage; die "Unknown option: $1" ;;
  esac

  if [ "$mode" = "download" ]; then
    download_only
    exit 0
  fi

  need_python
  ensure_apk
  say ""
  read_device
  show_device
  say ""

  local rc=0
  check_build || rc=$?
  say ""

  if [ "$mode" = "check" ]; then
    exit 0
  fi

  if [ "$rc" -ne 0 ]; then
    die "App not installed. Tiramisu $VERSION does not list this build, so root will likely fail."
  fi

  step "Installing Tiramisu on the headset"
  if ! adb install -r -g "$APK"; then
    die "adb install failed. Keep the headset awake, unlock it, and run again."
  fi
  ok "Tiramisu is installed"
  say ""
  say "${BOLD}Next steps on the headset${RESET}"
  say "  1. Open Library > Unknown Sources > tiramisu."
  say "  2. In the app, open ADB & Boot Root, then turn on Wireless debugging"
  say "     in the headset and pair with the 6-digit code. The app's 'Open dev
     settings' button can help."
  say "  3. Go back and tap ROOT. Wait for 'All set'."
  say "  4. Leave 'Root on Boot' off. This keeps the root temporary."
  say ""
  say "${BOLD}Good to know${RESET}"
  say "  - Root lives in RAM only. A reboot removes it."
  say "  - Run the exploit only once per boot. A second run can restart VR."
  say "  - To remove the app and all traces, factory reset the headset."
}

main "$@"
