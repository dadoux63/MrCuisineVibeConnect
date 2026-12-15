#!/usr/bin/env bash
# Toque setup for the Monsieur Cuisine Connect (SKMC 1200, SKMC 1100 A1), step by step, from a Mac or a Linux PC.
# Written to be driven by an AI agent (see AGENTS.md) or by hand. Every step is safe to re-run.
#
#   tools/setup/toque-setup.sh status
#
# Steps, in order: status, prepare, backup, flash-twrp, root, flash-root, android, install, wifi.
# SKMC 1100 A1 only: one more step, own-twrp, right after backup (see AGENTS.md).
# 'unroot' puts the original boot and recovery back. Lines starting with "HUMAN:" are actions only a
# person can do (unscrewing, cables, power switch, a macOS prompt, one-time sudo commands on Linux,
# a tap on the robot's screen).
# A step that needs one stops and says so; run it again once the person is done.
#
# macOS port of toque-setup.ps1. SP Flash Tool and its Windows driver are replaced by mtkclient
# (github.com/bkerler/mtkclient, no driver needed), used only where the robot's MediaTek download
# mode is required: 'backup' and 'flash-twrp'. 'flash-root' and 'unroot' write from TWRP instead.
# Every write is read back and compared with its image. mtkclient runs through the macOS serial
# driver, with the fixes in tools/setup/mtkclient-macos-serial.patch ('prepare' applies them and
# the download-mode steps refuse to run without them).
#
# Linux: done end to end from Fedora 44 on a real spm188a robot (November 2026). 'prepare' prints the
# one-time sudo commands (package, udev rule). mtkclient goes through libusb by default there.
#
# Options: --work DIR (default ~/Toque), --apk FILE, --ip ROBOT_IP, --wait-seconds N (adb, default
# 180), --mtk-timeout N (download mode, default 1800), --libusb (mtkclient through libusb instead
# of the serial driver; --serial is the default on macOS, --libusb on Linux), --download-mode ('unroot'
# through download mode instead of TWRP).
set -u
set -o pipefail

STEPS="status prepare backup own-twrp flash-twrp root flash-root android install wifi unroot"
STEP=""
WORK="$HOME/Toque"
APK=""
IP=""
WAIT_SECONDS=180
MTK_TIMEOUT=1800
OS=$(uname -s)
if [ "$OS" = Darwin ]; then MTK_SERIAL=1; else MTK_SERIAL=0; fi   # macOS: serial driver is the only way that worked (libusb: handshake fails); Linux: libusb first, --serial as fallback
DOWNLOAD_MODE=0

usage() {
  echo "Usage: tools/setup/toque-setup.sh <step> [--work DIR] [--apk FILE] [--ip ROBOT_IP]"
  echo "       [--wait-seconds N] [--mtk-timeout N] [--libusb] [--download-mode]"
  echo "Steps: $STEPS"
}
opt_value() { [ $# -ge 2 ] && [ -n "$2" ] || { echo "Option $1 needs a value." >&2; usage >&2; exit 1; }; }
while [ $# -gt 0 ]; do
  case "$1" in
    --step) opt_value "$@"; STEP=$2; shift 2 ;;
    --work) opt_value "$@"; WORK=$2; shift 2 ;;
    --apk) opt_value "$@"; APK=$2; shift 2 ;;
    --ip) opt_value "$@"; IP=$2; shift 2 ;;
    --wait-seconds) opt_value "$@"; WAIT_SECONDS=$2; shift 2 ;;
    --mtk-timeout) opt_value "$@"; MTK_TIMEOUT=$2; shift 2 ;;
    --serial) MTK_SERIAL=1; shift ;;
    --libusb) MTK_SERIAL=0; shift ;;
    --download-mode) DOWNLOAD_MODE=1; shift ;;
    -h | --help) usage; exit 0 ;;
    -*) echo "Unknown option: $1" >&2; usage >&2; exit 1 ;;
    *)
      [ -z "$STEP" ] || { echo "Unexpected argument: $1" >&2; usage >&2; exit 1; }
      STEP=$1; shift ;;
  esac
done
STEP=${STEP:-status}
IP=${IP%:5555}
case " $STEPS " in *" $STEP "*) ;; *) echo "Unknown step: $STEP" >&2; usage >&2; exit 1 ;; esac
case "$WAIT_SECONDS$MTK_TIMEOUT" in *[!0-9]*) echo "--wait-seconds and --mtk-timeout take a number of seconds." >&2; exit 1 ;; esac

REPO=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd -P)
if [ -n "$APK" ] && [ -f "$APK" ]; then APK="$(cd "$(dirname "$APK")" && pwd -P)/$(basename "$APK")"; fi
DOWNLOADS="$WORK/downloads"
BACKUP="$WORK/backup"
HACK="$WORK/hack"
STATE_FILE="$WORK/state.txt"
LOG="$WORK/setup-log.txt"
MTK_SRC="$WORK/mtkclient/src"
MTK_VENV="$WORK/mtkclient/venv"
MTK_RUN="$WORK/mtkclient/run"
MTK_PATCH="$REPO/tools/setup/mtkclient-macos-serial.patch"
UDEV_RULE="$REPO/tools/setup/linux/51-toque-mtk.rules"

# Known-good files (SHA-256). The scatter and TWRP come from github.com/EliasKotlyar/Monsieur-Cuisine-Connect-Hack.
MAGISK_URL="https://github.com/topjohnwu/Magisk/releases/download/v31.0/Magisk-v31.0.apk"
MAGISK_SHA="2c8a488b9a5293e578e95ae4f07e3c57aba4feec4a52ca4dd852a2692d6dd4e8"
HACK_ZIP_URL="https://github.com/EliasKotlyar/Monsieur-Cuisine-Connect-Hack/archive/refs/heads/master.zip"
TWRP_SHA="fc9ac999fc3b0a6c0cb563f39359084a6fcc211aeb42e7b754990afa4b543d3e"
TWRP_SIZE=11452416
SCATTER_SHA="13b8260dba9e4efba874c09e35803af43cc69556ba0f1937226240b0ab318364"
case "$OS" in
  Darwin) TOOLS_URL="https://dl.google.com/android/repository/platform-tools-latest-darwin.zip" ;;
  Linux) TOOLS_URL="https://dl.google.com/android/repository/platform-tools-latest-linux.zip" ;;
  *) echo "Unsupported system: $OS (macOS and Linux only)." >&2; exit 1 ;;
esac
RELEASES_API="https://api.github.com/repos/Wuki60/MrCuisineVibeConnect/releases/latest"
# mtkclient: a tag, checked against its commit (a moved tag is refused).
MTK_URL="https://github.com/bkerler/mtkclient"
MTK_TAG="v2.1.4.1"
MTK_COMMIT="5a863eece86fcaa97cb8325cf747e0aae3c307e4"
PARTITION_SIZE=16777216      # boot and recovery: 16 MiB each
BOOT_OFFSET=0x1d20000        # in EMMC_USER, from the scatter file ('prepare' checks it)
RECOVERY_OFFSET=0x2d20000
BYNAME="/dev/block/platform/mtk-msdc.0/11120000.msdc0/by-name"

# ---------------------------------------------------------------- helpers

say() {
  printf '%s\n' "$*"
  { printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*" >> "$LOG"; } 2>/dev/null || true
}
human() { say "HUMAN: $*"; }
ok() { say "OK: $*"; }
fail() { say "STOP: $*"; exit 2; }
need_human() { human "$*"; say "Run this step again when it is done."; exit 3; }
now() { date '+%Y-%m-%dT%H:%M:%S'; }

state_has() { [ -f "$STATE_FILE" ] && grep -q "^$1=" "$STATE_FILE"; }
state_get() { [ -f "$STATE_FILE" ] && sed -n "s/^$1=//p" "$STATE_FILE" | tail -n 1; }
state_set() {
  { [ -f "$STATE_FILE" ] && grep -v "^$1=" "$STATE_FILE"; printf '%s=%s\n' "$1" "$2"; } > "$STATE_FILE.tmp"
  mv "$STATE_FILE.tmp" "$STATE_FILE"
}

if command -v sha256sum > /dev/null 2>&1; then sha() { sha256sum "$1" | awk '{print $1}'; }; else sha() { shasum -a 256 "$1" | awk '{print $1}'; }; fi
if [ "$OS" = Darwin ]; then fsize() { stat -f %z "$1"; }; else fsize() { stat -c %s "$1"; }; fi
hex() { printf '0x%x' "$1"; }

fetch() {
  say "Downloading $1"
  if ! curl -fsSL --retry 3 --proto '=https' -A toque-setup -o "$2.part" "$1"; then
    rm -f "$2.part"
    fail "Download failed: $1"
  fi
  mv "$2.part" "$2"
}

# adb: the one 'prepare' downloads, else the Android SDK's, else the PATH.
ADB=""
find_adb() {
  local c
  for c in "$WORK/platform-tools/adb" "${ANDROID_HOME:-}/platform-tools/adb" \
    "${ANDROID_SDK_ROOT:-}/platform-tools/adb" "$HOME/Library/Android/sdk/platform-tools/adb" \
    "$HOME/Android/Sdk/platform-tools/adb"; do
    [ -x "$c" ] && { printf '%s\n' "$c"; return 0; }
  done
  command -v adb
}
resolve_adb() {
  [ -n "$ADB" ] && return 0
  ADB=$(find_adb) || fail "adb not found: run the 'prepare' step first."
  if [ -n "$IP" ]; then "$ADB" connect "$IP:5555" > /dev/null 2>&1; fi
}
# Runs adb (on the robot at --ip when given); output without carriage returns.
adb_run() {
  if [ -n "$IP" ]; then "$ADB" -s "$IP:5555" "$@" 2>&1 | tr -d '\r'
  else "$ADB" "$@" 2>&1 | tr -d '\r'; fi
}

# First "adb devices" entry as "serial<TAB>state": with "usb" only the cable device (serial without
# ":"), else matching --ip if given, else any device.
adb_device() {
  local mode=${1:-}
  "$ADB" devices 2>/dev/null | tr -d '\r' |
    awk -F '\t' -v mode="$mode" -v ip="$IP" '
      NF >= 2 {
        if (mode == "usb") { if (index($1, ":") == 0) { print $1 "\t" $2; exit } }
        else if (ip == "" || index($1, ip) == 1) { print $1 "\t" $2; exit }
      }'
}

# State of the robot as adb sees it: "recovery" (TWRP), "device" (Android), "unauthorized", or "".
adb_state() {
  local entry
  entry=$(adb_device)
  [ -n "$entry" ] && printf '%s' "${entry#*	}"
}
wait_adb_state() { # wait_adb_state <seconds> <state>...
  local deadline st w
  deadline=$(($(date +%s) + $1)); shift
  while [ "$(date +%s)" -lt "$deadline" ]; do
    st=$(adb_state)
    for w in "$@"; do [ "$st" = "$w" ] && { printf '%s' "$st"; return 0; }; done
    sleep 3
  done
  adb_state
}

# Effective machine mode, read from Prefs: shared prefs "toque", key "mode" = demo, twin or
# hardware. A missing file or key means demo (Prefs.Mode.of). Prints "" when it cannot be read.
get_machine_mode() {
  local xml m
  xml=$(adb_run shell "su -c 'cat /data/data/app.toque/shared_prefs/toque.xml'")
  m=$(printf '%s\n' "$xml" | sed -n 's/.*<string name="mode">\([^<]*\)<\/string>.*/\1/p' | head -n 1 | tr -d '[:space:]')
  if [ -n "$m" ]; then
    case "$m" in
      demo | twin | hardware) printf '%s' "$m" ;;
      *) printf 'demo' ;;
    esac
    return 0
  fi
  case "$xml" in
    *"<map"* | *"No such file or directory"*) printf 'demo' ;;
    *) printf '' ;;
  esac
}

# This TWRP restarts by itself about 6 min 40 s after it started (watchdog): refuse to start a
# TWRP step when uptime is already past 5 minutes.
check_twrp_uptime() {
  local uptime
  uptime=$(adb_run shell "cat /proc/uptime" | awk '{print int($1)}')
  case "$uptime" in
    "" | *[!0-9]*) return 0 ;;
  esac
  if [ "$uptime" -gt 300 ]; then
    need_human "TWRP has been running for ${uptime} s and restarts by itself at about 400 s. Restart it now (off, unplug, on, plug in once TWRP shows; swipe 'Allow Modifications' if asked), then run '$STEP' again right away."
  fi
}

check_boot_image() { # check_boot_image <file> <name>
  [ -f "$1" ] || fail "$2 missing: $1"
  local len
  len=$(fsize "$1")
  [ "$len" = "$PARTITION_SIZE" ] || fail "$2 has the wrong size ($len bytes, expected $PARTITION_SIZE)."
  [ "$(LC_ALL=C head -c 8 "$1")" = "ANDROID!" ] || fail "$2 is not an Android boot image (no ANDROID! header): do not continue."
}

# The TWRP image the flash steps write: the guide's, or the one built by 'own-twrp'.
get_twrp_image() {
  local expected own twrp
  expected=$(state_get twrp-own-kernel-sha256)
  if [ -n "$expected" ]; then
    own="$WORK/twrp-own-kernel.img"
    [ -f "$own" ] || fail "twrp-own-kernel.img is missing: run 'own-twrp' again."
    [ "$(sha "$own")" = "$expected" ] || fail "twrp-own-kernel.img does not match the checksum recorded by 'own-twrp': run 'own-twrp' again."
    printf '%s' "$own"
    return 0
  fi
  twrp="$HACK/recovery.img"
  [ -f "$twrp" ] && [ "$(sha "$twrp")" = "$TWRP_SHA" ] ||
    fail "TWRP ($twrp) missing or checksum mismatch: run 'prepare'."
  printf '%s' "$twrp"
}

# boot and recovery offsets and sizes in the scatter file must be the ones this script writes to.
scatter_field() { # scatter_field <partition> <field>
  awk -v p="$1" -v f="$2:" '{ sub(/\r$/, "") } $1 == "partition_name:" { cur = $2 } cur == p && $1 == f { print $2; exit }' \
    "$HACK/l706_dfbh_v_695scatter.txt"
}
check_layout() {
  local part off
  [ -f "$HACK/l706_dfbh_v_695scatter.txt" ] && [ "$(sha "$HACK/l706_dfbh_v_695scatter.txt")" = "$SCATTER_SHA" ] ||
    fail "Scatter file missing or checksum mismatch: run 'prepare'. This guide is only for the SKMC 1200 / SKMC 1100 A1."
  for part in boot recovery; do
    off=$BOOT_OFFSET; [ "$part" = recovery ] && off=$RECOVERY_OFFSET
    [ "$(scatter_field $part region)" = EMMC_USER ] &&
      [ $(($(scatter_field $part linear_start_addr))) -eq $((off)) ] &&
      [ $(($(scatter_field $part partition_size))) -eq "$PARTITION_SIZE" ] ||
      fail "The scatter file does not place '$part' at $off ($PARTITION_SIZE bytes, EMMC_USER): do not flash."
  done
}

find_python() { # Python 3.10 or newer, for mtkclient
  local c
  for c in python3.14 python3.13 python3.12 python3.11 python3.10 python3; do
    command -v "$c" > /dev/null 2>&1 || continue
    if "$c" -c 'import sys; sys.exit(0 if sys.version_info >= (3, 10) else 1)' > /dev/null 2>&1; then
      command -v "$c"; return 0
    fi
  done
  return 1
}
find_libusb() { # macOS: folder holding libusb-1.0.dylib (Homebrew); Linux: libusb-1.0.so.0 known to the linker
  local d
  if [ "$OS" = Linux ]; then
    { ldconfig -p 2> /dev/null || /sbin/ldconfig -p 2> /dev/null; } | grep -q 'libusb-1\.0\.so' && { printf '%s\n' system; return 0; }
    for d in /usr/lib64 /usr/lib /usr/lib/x86_64-linux-gnu /usr/lib/aarch64-linux-gnu; do
      [ -e "$d/libusb-1.0.so.0" ] && { printf '%s\n' "$d"; return 0; }
    done
    return 1
  fi
  for d in "${HOMEBREW_PREFIX:-/opt/homebrew}/lib" /opt/homebrew/lib /usr/local/lib /opt/homebrew/opt/libusb/lib \
    /usr/local/opt/libusb/lib /opt/local/lib; do
    [ -f "$d/libusb-1.0.dylib" ] && { printf '%s\n' "$d"; return 0; }
  done
  return 1
}
mtk_pinned() { [ "$(git -C "$MTK_SRC" rev-parse HEAD 2> /dev/null)" = "$MTK_COMMIT" ]; }
# The pinned commit with exactly the macOS serial fixes: the patch is applied (it reverses
# cleanly) and no other tracked file differs.
mtk_patched() {
  git -C "$MTK_SRC" apply --reverse --check "$MTK_PATCH" 2> /dev/null &&
    [ "$(git -C "$MTK_SRC" diff --name-only | sort)" = "$(git -C "$MTK_SRC" apply --numstat "$MTK_PATCH" | awk '{print $3}' | sort)" ]
}
mtk_ready() {
  [ -x "$MTK_VENV/bin/python" ] && [ -f "$MTK_SRC/mtk.py" ] && mtk_pinned && mtk_patched
}
# mtkclient's own code looks for "libusb-1.0.so" on macOS; pyusb then finds Homebrew's libusb
# through DYLD_FALLBACK_LIBRARY_PATH. 'exec' so that the caller's $! is mtkclient itself.
mtk_exec() {
  local lib
  lib=$(find_libusb) || lib=""
  cd "$MTK_RUN" || exit 1
  if [ "$OS" = Darwin ]; then
    export DYLD_FALLBACK_LIBRARY_PATH="${lib:+$lib:}${DYLD_FALLBACK_LIBRARY_PATH:-$HOME/lib:/usr/local/lib:/lib:/usr/lib}"
  fi
  exec "$MTK_VENV/bin/python" -s "$MTK_SRC/mtk.py" "$@"
}

install_mtkclient() { # needs $PY, git and libusb
  [ -f "$MTK_PATCH" ] || fail "$MTK_PATCH missing: get the whole repository again."
  if ! { [ -f "$MTK_SRC/mtk.py" ] && mtk_pinned && mtk_patched; }; then
    # A clean clone of the pinned commit only needs the patch; anything else is downloaded again.
    if ! { [ -f "$MTK_SRC/mtk.py" ] && mtk_pinned &&
      [ -z "$(git -C "$MTK_SRC" status --porcelain --untracked-files=no 2> /dev/null)" ]; }; then
      rm -rf "$MTK_SRC"
      say "Downloading mtkclient $MTK_TAG"
      git -c advice.detachedHead=false clone -q --depth 1 --branch "$MTK_TAG" "$MTK_URL" "$MTK_SRC" ||
        fail "Could not download mtkclient from $MTK_URL"
      mtk_pinned || fail "mtkclient $MTK_TAG is not commit $MTK_COMMIT: do not use it."
    fi
    if ! git -C "$MTK_SRC" apply "$MTK_PATCH" || ! mtk_patched; then
      fail "Could not apply $(basename "$MTK_PATCH") to mtkclient: do not use download mode."
    fi
    ok "mtkclient: serial fixes applied ($(basename "$MTK_PATCH"))"
  fi
  if ! "$MTK_VENV/bin/python" -s -c 'import usb, serial, Cryptodome, colorama' > /dev/null 2>&1; then
    rm -rf "$MTK_VENV"
    "$PY" -m venv "$MTK_VENV" || fail "Could not create a Python environment with $PY"
    "$MTK_VENV/bin/python" -m pip install -q --disable-pip-version-check --require-hashes \
      --only-binary=:all: --no-deps -r "$REPO/tools/setup/mtkclient-requirements.txt" ||
      fail "Could not install mtkclient's Python packages (tools/setup/mtkclient-requirements.txt)."
  fi
  mkdir -p "$MTK_RUN"
  (mtk_exec --help) > "$WORK/mtkclient/help.txt" 2>&1 ||
    fail "mtkclient does not start: see $WORK/mtkclient/help.txt"
  ok "mtkclient $MTK_TAG ($MTK_COMMIT) + serial fixes"
}

# One mtkclient session: waits for the robot in download mode, then runs <commands> (separated by
# ';', relative file names in $MTK_RUN). Output in $WORK/mtk-<label>-out.txt.
MTK_OUT=""
run_mtk_session() { # run_mtk_session <label> <commands>
  local pid elapsed=0 tailpid
  MTK_OUT="$WORK/mtk-$1-out.txt"
  mkdir -p "$MTK_RUN"
  : > "$MTK_OUT"
  say "Running mtkclient ($1): $2"
  if [ "$MTK_SERIAL" = 1 ]; then
    say "(Through the serial driver, mtkclient prints 'Handshake failed, retrying...' about every 10 seconds while it waits for the robot: that is normal.)"
    (mtk_exec --serialport DETECT multi "$2") >> "$MTK_OUT" 2>&1 &
  else
    (mtk_exec multi "$2") >> "$MTK_OUT" 2>&1 &
  fi
  pid=$!
  tail -f "$MTK_OUT" &
  tailpid=$!
  trap 'kill "$pid" "$tailpid" 2> /dev/null; exit 130' INT TERM
  while kill -0 "$pid" 2> /dev/null; do
    if [ "$elapsed" -ge "$MTK_TIMEOUT" ]; then
      kill "$pid" 2> /dev/null
      say "mtkclient stopped after $MTK_TIMEOUT seconds."
      break
    fi
    sleep 2
    elapsed=$((elapsed + 2))
  done
  wait "$pid" 2> /dev/null
  sleep 1
  kill "$tailpid" 2> /dev/null
  wait "$tailpid" 2> /dev/null
  trap - INT TERM
  say "mtkclient finished (output: $MTK_OUT)"
}

usb_hint() {
  local pc="the Mac" extra="If macOS asks to allow the accessory to connect, click Allow, then switch the robot off and on again."
  [ "$OS" = Linux ] && { pc="the PC"; extra="If nothing happens, check 'toque-setup.sh status' (udev rule, ModemManager) and try --serial."; }
  human "Robot switched OFF with its rear switch, USB A-A cable in the right-hand port marked 'Android USB' and in $pc (only USB-C ports: through a USB-C to USB-A adapter or hub; a USB-C to USB-A cable does not work). Switch the robot ON as soon as mtkclient says it is waiting for the device (it waits up to $((MTK_TIMEOUT / 60)) minutes). $extra"
}

# Linux: what a normal user needs once, as sudo, before mtkclient can reach the robot.
install_hint() { # install_hint <package manager command>
  case "$(. /etc/os-release 2> /dev/null; printf '%s' "${ID_LIKE:-} ${ID:-}")" in
    *fedora* | *rhel*) printf '%s\n' "sudo dnf install -y libusb1 python3 git unzip curl android-tools" ;;
    *debian* | *ubuntu*) printf '%s\n' "sudo apt install -y libusb-1.0-0 python3 python3-venv git unzip curl adb" ;;
    *arch*) printf '%s\n' "sudo pacman -S --needed libusb python git unzip curl android-tools" ;;
    *) printf '%s\n' "(install libusb 1.0, Python 3.10+ with venv, git, unzip, curl)" ;;
  esac
}
# Our own rule (other packages ship 0e8d rules too: usb_modeswitch, ModemManager).
udev_rule_installed() { cmp -s "$UDEV_RULE" /etc/udev/rules.d/51-toque-mtk.rules 2> /dev/null; }
modemmanager_active() { command -v systemctl > /dev/null 2>&1 && systemctl is-active --quiet ModemManager 2> /dev/null; }
# Returns 1 (and says what to run) when the Linux USB access is not ready for download mode.
linux_usb_ready() {
  local rc=0
  [ "$OS" = Linux ] || return 0
  if ! udev_rule_installed; then
    rc=1
    say "MISSING: udev rule for MediaTek (0e8d). Run once:"
    say "  sudo cp $UDEV_RULE /etc/udev/rules.d/ && sudo udevadm control --reload-rules && sudo udevadm trigger"
  fi
  if modemmanager_active && ! udev_rule_installed; then
    say "NOTE: ModemManager is running and may grab the robot's port. The udev rule above tells it to ignore it; otherwise: sudo systemctl stop ModemManager (until the flash steps are done)."
  fi
  return $rc
}

# Writes images in download mode and reads each one back in the same session.
mtk_write_verified() { # mtk_write_verified <label> <partition> <image> [<partition> <image>]
  local label=$1 cmds="" part img off len
  shift
  mkdir -p "$MTK_RUN"
  rm -f "$MTK_RUN"/toque-*.img
  while [ $# -ge 2 ]; do
    part=$1; img=$2; shift 2
    off=$BOOT_OFFSET; [ "$part" = recovery ] && off=$RECOVERY_OFFSET
    len=$(fsize "$img")
    [ "$len" -gt 0 ] && [ "$len" -le "$PARTITION_SIZE" ] && [ $((len % 512)) -eq 0 ] ||
      fail "$img ($len bytes) cannot be written to $part."
    cp "$img" "$MTK_RUN/toque-$part.img"
    cmds="$cmds${cmds:+;}wo $off $(hex "$len") toque-$part.img --parttype user"
    cmds="$cmds;ro $off $(hex "$len") toque-$part-check.img --parttype user"
  done
  usb_hint
  run_mtk_session "$label" "$cmds"
}
mtk_check_written() { # mtk_check_written <partition> <image>
  local check="$MTK_RUN/toque-$1-check.img"
  [ -f "$check" ] && [ "$(sha "$check")" = "$(sha "$2")" ] ||
    fail "$1 could not be verified after writing $(basename "$2") (see $MTK_OUT). The robot's preloader is untouched, so download mode still works: switch the robot OFF, then run '$STEP' again."
  rm -f "$check" "$MTK_RUN/toque-$1.img"
  ok "$1 = $(basename "$2") (read back and verified)"
}

# Writes images from TWRP with tools/robot/twrp-flash.sh, which checks each partition first.
twrp_write() { # twrp_write <partition> <image> <allowed> [<partition> <image> <allowed>]...
  local bb="$WORK/busybox-armeabi-v7a" args="" out
  [ "$(sha "$DOWNLOADS/Magisk-v31.0.apk")" = "$MAGISK_SHA" ] || fail "Magisk-v31.0.apk missing or modified: run 'prepare'."
  unzip -p "$DOWNLOADS/Magisk-v31.0.apk" lib/armeabi-v7a/libbusybox.so > "$bb" && [ -s "$bb" ] ||
    fail "Could not extract busybox from Magisk-v31.0.apk."
  adb_run shell "rm -rf /tmp/toque-flash; mkdir -p /tmp/toque-flash" > /dev/null
  say "$(adb_run push "$bb" /tmp/toque-flash/busybox)"
  say "$(adb_run push "$REPO/tools/robot/twrp-flash.sh" /tmp/toque-flash/twrp-flash.sh)"
  adb_run shell "chmod 755 /tmp/toque-flash/busybox" > /dev/null
  while [ $# -ge 3 ]; do
    say "$(adb_run push "$2" "/tmp/toque-flash/$1.img")"
    args="$args $1 /tmp/toque-flash/$1.img $(sha "$2") $3"
    shift 3
  done
  human "Do not touch the robot until this step says OK."
  out=$(adb_run shell "sh /tmp/toque-flash/twrp-flash.sh$args")
  say "$out"
  case "$out" in
    *"== Done"*) adb_run shell "rm -rf /tmp/toque-flash" > /dev/null ;;
    *"== 2."*) fail "Writing from TWRP failed (output above). Do NOT switch the robot off: TWRP is still running, run '$STEP' again." ;;
    *"== 1."*ERROR*) fail "twrp-flash.sh refused to write (output above): nothing was written." ;;
    *) fail "twrp-flash.sh did not run to the end (output above). Do NOT switch the robot off: check that adb still sees TWRP, then run '$STEP' again." ;;
  esac
}

# "size:sha256" of the possible contents of a partition (what twrp-flash.sh accepts).
content_of() { printf '%s:%s' "$(fsize "$1")" "$(sha "$1")"; }
twrp_content() {
  if [ $# -ge 1 ]; then content_of "$1"
  else printf '%s:%s' "$TWRP_SIZE" "$TWRP_SHA"; fi
}

# ---------------------------------------------------------------- steps

step_status() {
  local done_steps="" o py lib
  say "Work folder: $WORK"
  [ -f "$STATE_FILE" ] && done_steps=$(sed -n 's/^done-\([^=]*\)=.*/\1/p' "$STATE_FILE" | paste -sd ',' - | sed 's/,/, /g')
  say "Done steps: $done_steps"
  py=$(find_python) || py="missing"
  say "Python 3.10+: $py"
  lib=$(find_libusb) || lib="missing"
  say "libusb: $lib"
  if [ "$OS" = Linux ]; then
    if udev_rule_installed; then say "udev rule (0e8d): installed"; else say "udev rule (0e8d): missing: sudo cp $UDEV_RULE /etc/udev/rules.d/ && sudo udevadm control --reload-rules && sudo udevadm trigger"; fi
    if modemmanager_active; then say "ModemManager: running (can grab the robot's port; the udev rule makes it ignore it)"; else say "ModemManager: not running"; fi
  fi
  if mtk_ready; then say "mtkclient: $MTK_TAG + serial fixes"; else say "mtkclient: not installed or not patched ('prepare')"; fi
  if state_has twrp-own-kernel-sha256; then
    say "TWRP image for the flash steps: twrp-own-kernel.img (built by 'own-twrp' around this robot's kernel)"
  else
    say "TWRP image for the flash steps: hack/recovery.img (the guide's)"
  fi
  if ADB=$(find_adb); then say "adb state: $(adb_state)"; else ADB=""; say "adb: missing ('prepare')"; fi
  for o in prepare backup flash-twrp root flash-root android install wifi; do
    state_has "done-$o" || { say "Next step: $o"; return; }
  done
  say "Everything is done."
}

step_prepare() {
  local missing=0 zip tmp twrp scatter rel count i name url tag tool
  mkdir -p "$WORK" "$DOWNLOADS" "$BACKUP"

  # Android platform tools (adb)
  if [ ! -x "$WORK/platform-tools/adb" ]; then
    zip="$DOWNLOADS/platform-tools.zip"
    fetch "$TOOLS_URL" "$zip"
    unzip -q -o "$zip" -d "$WORK" || fail "Could not extract $zip"
  fi
  ADB=$(find_adb) || fail "adb missing after download."
  ok "adb: $ADB"

  # Magisk
  if [ ! -f "$DOWNLOADS/Magisk-v31.0.apk" ] || [ "$(sha "$DOWNLOADS/Magisk-v31.0.apk")" != "$MAGISK_SHA" ]; then
    fetch "$MAGISK_URL" "$DOWNLOADS/Magisk-v31.0.apk"
  fi
  [ "$(sha "$DOWNLOADS/Magisk-v31.0.apk")" = "$MAGISK_SHA" ] || fail "Magisk-v31.0.apk checksum mismatch."
  ok "Magisk v31.0"

  # Scatter file and TWRP
  twrp="$HACK/recovery.img"
  scatter="$HACK/l706_dfbh_v_695scatter.txt"
  if [ ! -f "$twrp" ] || [ ! -f "$scatter" ]; then
    zip="$DOWNLOADS/Monsieur-Cuisine-Connect-Hack.zip"
    fetch "$HACK_ZIP_URL" "$zip"
    tmp="$DOWNLOADS/hack-tmp"
    rm -rf "$tmp"
    unzip -q -o "$zip" -d "$tmp" || fail "Could not extract $zip"
    mkdir -p "$HACK"
    cp "$(find "$tmp" -name recovery.img -type f | head -n 1)" "$twrp" || fail "recovery.img not found in $zip"
    cp "$(find "$tmp" -name l706_dfbh_v_695scatter.txt -type f | head -n 1)" "$scatter" || fail "Scatter file not found in $zip"
    rm -rf "$tmp"
  fi
  [ "$(sha "$twrp")" = "$TWRP_SHA" ] || fail "TWRP (recovery.img) checksum mismatch: do not flash it."
  [ "$(sha "$scatter")" = "$SCATTER_SHA" ] || fail "Scatter file checksum mismatch: this guide is only for the SKMC 1200 / SKMC 1100 A1."
  check_layout
  ok "TWRP and scatter file (boot at $BOOT_OFFSET, recovery at $RECOVERY_OFFSET)"

  # Toque APK (latest release, Connect only: never Toque-smart-*)
  if [ -z "$APK" ]; then
    rel="$DOWNLOADS/latest-release.json"
    if curl -fsSL --proto '=https' -A toque-setup -o "$rel" "$RELEASES_API"; then
      tag=""; url=""; name=""
      if [ "$OS" = Darwin ] && command -v plutil > /dev/null 2>&1; then
        tag=$(plutil -extract tag_name raw "$rel" 2> /dev/null)
        count=$(plutil -extract assets raw "$rel" 2> /dev/null) || count=0
        i=0
        while [ "$i" -lt "$count" ]; do
          name=$(plutil -extract "assets.$i.name" raw "$rel" 2> /dev/null)
          case "$name" in Toque-smart-*) ;; Toque-*.apk)
            url=$(plutil -extract "assets.$i.browser_download_url" raw "$rel" 2> /dev/null)
            break ;;
          esac
          i=$((i + 1))
        done
      elif command -v python3 > /dev/null 2>&1; then
        # tag, asset name and download URL of the first Toque-*.apk, one per line
        { read -r tag; read -r name; read -r url; } < <(python3 -I -c '
import json, sys
r = json.load(open(sys.argv[1]))
a = next((x for x in r.get("assets", []) if x["name"].startswith("Toque-") and not x["name"].startswith("Toque-smart-") and x["name"].endswith(".apk")), None)
print(r.get("tag_name", ""))
print(a["name"] if a else "")
print(a["browser_download_url"] if a else "")' "$rel" 2> /dev/null)
      fi
      if [ -n "$url" ]; then
        [ -f "$DOWNLOADS/$name" ] || fetch "$url" "$DOWNLOADS/$name"
        ok "Toque $tag: $DOWNLOADS/$name"
      else
        say "No Toque APK in the latest release: build it (see README) or pass --apk later."
      fi
    else
      say "GitHub releases unreachable: build the APK (see README) or pass --apk later."
    fi
  fi

  # mtkclient, for the robot's download mode (replaces SP Flash Tool; no driver on macOS).
  if [ "$OS" = Linux ]; then
    PY=$(find_python) || missing=1
    find_libusb > /dev/null || missing=1
    for tool in git unzip curl; do command -v "$tool" > /dev/null 2>&1 || missing=1; done
    [ -n "${PY:-}" ] && ! "$PY" -c 'import venv, ensurepip' > /dev/null 2>&1 && missing=1
    if [ "$missing" = 1 ]; then
      say "MISSING: some of Python 3.10+ (with venv), libusb 1.0, git, unzip, curl. Run once: $(install_hint)"
    fi
  else
    PY=$(find_python) || { missing=1; say "MISSING: Python 3.10 or newer. Install it with Homebrew: brew install python"; }
    find_libusb > /dev/null || { missing=1; say "MISSING: libusb. Install it with Homebrew: brew install libusb"; }
    if ! { command -v git && git --version; } > /dev/null 2>&1; then
      missing=1; say "MISSING: git. Install Apple's command line tools: xcode-select --install"
    fi
  fi
  linux_usb_ready || missing=1
  if [ "$missing" = 1 ]; then say "Do the above, then run 'prepare' again."; exit 3; fi
  install_mtkclient
  state_set done-prepare "$(now)"
  ok "prepare done. Next: backup"
}

step_backup() {
  local boot="$BACKUP/boot-original.img" rec="$BACKUP/recovery-original.img"
  if [ ! -f "$boot" ] || [ ! -f "$rec" ]; then
    mtk_ready || fail "mtkclient missing or without its serial fixes: run 'prepare'."
    check_layout
    human "Switch the robot OFF with its rear switch (it can stay plugged into the mains). Unscrew the maintenance cover under the robot (small Torx). Plug the USB A-A cable into the RIGHT-HAND port marked 'Android USB' (never the other one: it can destroy the board) and into the computer."
    usb_hint
    rm -f "$MTK_RUN/boot-original.img" "$MTK_RUN/recovery-original.img"
    run_mtk_session backup "ro $BOOT_OFFSET $(hex $PARTITION_SIZE) boot-original.img --parttype user;ro $RECOVERY_OFFSET $(hex $PARTITION_SIZE) recovery-original.img --parttype user"
    [ -f "$MTK_RUN/boot-original.img" ] && [ -f "$MTK_RUN/recovery-original.img" ] ||
      fail "Readback produced no files (see $MTK_OUT). Nothing was written to the robot. Switch the robot OFF (after a failed session it stays in download mode, black screen), check the cable and port, then run 'backup' again (see AGENTS.md, 'When mtkclient does not reach the robot')."
    # Checked where mtkclient wrote them: a bad readback never lands in the backup folder.
    check_boot_image "$MTK_RUN/boot-original.img" "the boot readback"
    check_boot_image "$MTK_RUN/recovery-original.img" "the recovery readback"
    mkdir -p "$BACKUP"
    mv "$MTK_RUN/boot-original.img" "$boot"
    mv "$MTK_RUN/recovery-original.img" "$rec"
  fi
  check_boot_image "$boot" "boot-original.img"
  check_boot_image "$rec" "recovery-original.img"
  [ "$(sha "$boot")" != "$(sha "$rec")" ] || fail "boot and recovery backups are identical: the readback went wrong."
  chmod a-w "$boot" "$rec"
  state_set boot-original-sha256 "$(sha "$boot")"
  state_set recovery-original-sha256 "$(sha "$rec")"
  state_set done-backup "$(now)"
  ok "Backups verified (16 MiB Android boot images). Keep $BACKUP safe: it is the only way back."
  human "Copy the folder $BACKUP to a second place (USB stick, cloud)."
  ok "backup done. Next: flash-twrp"
}

# SKMC 1100 A1: its kernel (2022) is newer than the one inside the guide's TWRP (2018). This step
# builds, on the Mac, a TWRP image made of the guide's TWRP (header and ramdisk, unchanged) and the
# robot's own kernel and device tree, taken from the boot backup. Nothing is sent to the robot;
# flash-twrp and flash-root then write this image instead of hack/recovery.img.
step_own_twrp() {
  local boot="$BACKUP/boot-original.img" twrp="$HACK/recovery.img" out="$WORK/twrp-own-kernel.img" py py_out rc size
  state_has done-backup || fail "Run 'backup' first: the image is built from the robot's own boot backup."
  check_boot_image "$boot" "boot-original.img"
  [ "$(sha "$boot")" = "$(state_get boot-original-sha256)" ] ||
    fail "boot-original.img no longer matches the checksum recorded by 'backup': do not continue."
  [ -f "$twrp" ] || fail "TWRP missing: run 'prepare'."
  [ "$(sha "$twrp")" = "$TWRP_SHA" ] || fail "TWRP checksum mismatch."
  py=$(find_python) || py=$(command -v python3) || fail "Python 3 is required to build twrp-own-kernel.img."

  py_out=$("$py" - "$boot" "$twrp" "$out" "$PARTITION_SIZE" << 'PYEOF' 2>&1
import hashlib, math, os, re, struct, sys, zlib

boot_path, twrp_path, out_path, part_size = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4])

def die(msg):
    print("FAIL: " + msg)
    sys.exit(2)

def sha256(data):
    return hashlib.sha256(data).hexdigest()

def read_boot_image(path, what):
    with open(path, "rb") as f:
        b = f.read()
    if len(b) < 4096 or b[:8] != b"ANDROID!":
        die(f"{what} is not an Android boot image: {path}")
    k_size, k_addr, r_size, r_addr, s_size, s_addr, tags_addr, page, dt_size = struct.unpack_from("<9I", b, 8)
    if page < 2048 or page > 16384 or (page & (page - 1)) != 0:
        die(f"{what} has an unexpected page size ({page}).")
    k_off = page
    r_off = k_off + int(math.ceil(k_size / page)) * page
    if k_size <= 0 or r_size <= 0 or (r_off + r_size) > len(b):
        die(f"{what} is truncated or its header is invalid.")
    return {
        "bytes": b,
        "page": page,
        "kernel_addr": k_addr,
        "ramdisk_addr": r_addr,
        "second_size": s_size,
        "second_addr": s_addr,
        "tags_addr": tags_addr,
        "dt_size": dt_size,
        "kernel": b[k_off:k_off + k_size],
        "ramdisk": b[r_off:r_off + r_size],
    }

def boot_image_id(kernel, ramdisk):
    h = hashlib.sha1()
    for part in (kernel, ramdisk, b""):
        if part:
            h.update(part)
        h.update(struct.pack("<I", len(part)))
    return h.digest()

def kernel_version(kernel):
    limit = min(len(kernel) - 3, 131072)
    i = 0
    while i < limit:
        idx = kernel.find(b"\x1f\x8b\x08", i, limit + 2)
        if idx < 0:
            break
        try:
            d = zlib.decompressobj(16 + zlib.MAX_WBITS)
            data = d.decompress(kernel[idx:], 32 * 1024 * 1024)
            m = re.search(rb"Linux version [\x20-\x7e]+", data)
            if m:
                return m.group(0).decode("ascii", errors="replace")
        except Exception:
            pass
        i = idx + 1
    return "(version not found)"

r = read_boot_image(boot_path, "boot-original.img")
t = read_boot_image(twrp_path, "TWRP")
print("Robot kernel: " + kernel_version(r["kernel"]))
print("TWRP kernel : " + kernel_version(t["kernel"]))
if sha256(r["kernel"]) == sha256(t["kernel"]):
    sys.exit(10)

for field, label in (("page", "PageSize"), ("kernel_addr", "KernelAddr"), ("ramdisk_addr", "RamdiskAddr"),
                     ("second_addr", "SecondAddr"), ("tags_addr", "TagsAddr")):
    if r[field] != t[field]:
        die(f"The robot's boot image and TWRP differ on {label} (0x{r[field]:x} / 0x{t[field]:x}): not building. Report this robot's model and image version.")
if r["second_size"] != 0 or t["second_size"] != 0 or r["dt_size"] != 0 or t["dt_size"] != 0:
    die("A second stage or a separate device tree is present: not handled, not building.")
for part in (r["kernel"], r["ramdisk"], t["kernel"], t["ramdisk"]):
    if len(part) >= 4 and struct.unpack_from("<I", part, 0)[0] == 0x58881688:
        die("MediaTek sub-header found in one of the images: not handled, not building.")
if len(r["kernel"]) < 0x28 or struct.unpack_from("<I", r["kernel"], 0x24)[0] != 0x016F2818:
    die("The robot's kernel is not an ARM zImage: not building.")
if len(t["ramdisk"]) < 2 or t["ramdisk"][0] != 0x1F or t["ramdisk"][1] != 0x8B:
    die("TWRP's ramdisk is not gzip: not building.")

page = t["page"]
k_pad = int(math.ceil(len(r["kernel"]) / page)) * page
r_pad = int(math.ceil(len(t["ramdisk"]) / page)) * page
size = page + k_pad + r_pad
if size > part_size:
    die(f"The result would be {size} bytes: larger than the partition.")

img = bytearray(size)
img[0:page] = t["bytes"][0:page]                                  # TWRP's header: command line, load addresses
struct.pack_into("<I", img, 8, len(r["kernel"]))                  # kernel_size
struct.pack_into("<I", img, 16, len(t["ramdisk"]))                # ramdisk_size
img[576:608] = b"\x00" * 32
img[576:596] = boot_image_id(r["kernel"], t["ramdisk"])           # id
img[page:page + len(r["kernel"])] = r["kernel"]                   # the robot's kernel and device tree
img[page + k_pad:page + k_pad + len(t["ramdisk"])] = t["ramdisk"] # TWRP itself

with open(out_path, "wb") as f:
    f.write(img)

o = read_boot_image(out_path, "twrp-own-kernel.img")
if sha256(o["kernel"]) != sha256(r["kernel"]) or sha256(o["ramdisk"]) != sha256(t["ramdisk"]):
    os.remove(out_path)
    die("The image written does not read back correctly: nothing to flash.")
PYEOF
  )
  rc=$?
  [ -n "$py_out" ] && say "$py_out"
  if [ "$rc" -eq 10 ]; then
    ok "The guide's TWRP already carries this robot's kernel: nothing to build. Next: flash-twrp"
    return 0
  fi
  [ "$rc" -eq 0 ] || fail "own-twrp failed (details above)."
  size=$(fsize "$out")
  state_set twrp-own-kernel-sha256 "$(sha "$out")"
  state_set done-own-twrp "$(now)"
  ok "TWRP with this robot's own kernel: $out ($size bytes). 'flash-twrp' and 'flash-root' will write it instead of hack/recovery.img."
  ok "own-twrp done. Next: flash-twrp"
}

# The project a boot image's kernel was built for (the board's source folder, kept in a driver's
# messages: .../camera_project/<project>/...), as toque-setup.ps1 reads it. Empty when not found.
robot_project() { # robot_project <boot image>
  local py
  py=$(find_python) || py=$(command -v python3) || return 0
  "$py" -I - "$1" << 'PYEOF' 2> /dev/null
import re, struct, sys, zlib
b = open(sys.argv[1], "rb").read()
ks, = struct.unpack("<I", b[8:12]); ps, = struct.unpack("<I", b[36:40])
k = b[ps:ps + ks]
for m in re.finditer(rb"\x1f\x8b\x08", k[:131072]):
    try:
        t = zlib.decompressobj(31).decompress(k[m.start():])
    except Exception:
        continue
    if b"Linux version " not in t:
        continue
    p = re.search(rb"/camera_project/([A-Za-z0-9_.-]{2,64})/", t)
    print(p.group(1).decode() if p else "")
    break
PYEOF
}

step_flash_twrp() {
  local twrp project
  state_has done-backup || fail "Run 'backup' first: never flash without the backups."
  # The guide's TWRP carries a kernel built for project l706_dfbh_v_695: on another board (spm188a:
  # SKMC 1100 A1, and SKMC 1200 D4 and E5 too) it starts without touch. Unlike the label, the backup knows.
  if ! state_has twrp-own-kernel-sha256; then
    project=$(robot_project "$BACKUP/boot-original.img")
    case "$project" in
      (l706_dfbh_v_695) say "Robot kernel built for project l706_dfbh_v_695 (SKMC 1200): the guide's TWRP suits it." ;;
      (spm188a) fail "This robot's kernel was built for project spm188a (SKMC 1100 A1, SKMC 1200 D4/E5): the guide's TWRP would start without touch. Nothing was written. Run 'own-twrp', then 'flash-twrp' again." ;;
      (*) fail "This robot's kernel was built for project '${project:-not found}', a board this guide does not know. Nothing was written. Check the label (a Smart is different hardware: stop). For another Monsieur Cuisine Connect, run 'own-twrp' (TWRP around the robot's own kernel), then 'flash-twrp' again, and report the model and the project in an issue." ;;
    esac
  fi
  twrp=$(get_twrp_image)
  mtk_ready || fail "mtkclient missing or without its serial fixes: run 'prepare'."
  check_layout
  mtk_write_verified flash-twrp boot "$twrp"
  mtk_check_written boot "$twrp"
  state_set done-flash-twrp "$(now)"
  human "Switch the robot OFF, UNPLUG the USB cable, switch it ON: TWRP (a blue/black recovery screen) appears. Then plug the cable back in. (Switched on with the cable in, the robot stops on a battery screen.)"
  ok "flash-twrp done. Next: root (with TWRP on the robot's screen)"
}

step_root() {
  local boot="$BACKUP/boot-original.img" st out patched="$WORK/boot-magisk.img"
  resolve_adb
  st=$(wait_adb_state "$WAIT_SECONDS" recovery)
  [ "$st" = recovery ] || need_human "adb does not see TWRP (state: '$st'). The robot must show TWRP and the cable must be plugged in AFTER it started."
  check_twrp_uptime
  check_boot_image "$boot" "boot-original.img"
  [ "$(sha "$DOWNLOADS/Magisk-v31.0.apk")" = "$MAGISK_SHA" ] || fail "Magisk-v31.0.apk checksum mismatch: run 'prepare'."
  say "$(adb_run shell "rm -rf /tmp/magisk /tmp/orig /tmp/twrp-root.sh")"
  say "$(adb_run push "$DOWNLOADS/Magisk-v31.0.apk" /tmp/magisk.apk)"
  say "$(adb_run push "$boot" /tmp/boot.img)"
  [ -f "$HOME/.android/adbkey.pub" ] && say "$(adb_run push "$HOME/.android/adbkey.pub" /tmp/adbkey.pub)"
  say "$(adb_run push "$REPO/tools/robot/twrp-root.sh" /tmp/twrp-root.sh)"
  out=$(adb_run shell "sh /tmp/twrp-root.sh")
  say "$out"
  case "$out" in *"== Done"*) ;; *) fail "twrp-root.sh did not finish: nothing was flashed. Read the output above." ;; esac
  rm -f "$patched"
  say "$(adb_run pull /tmp/magisk/new-boot.img "$patched")"
  check_boot_image "$patched" "boot-magisk.img"
  mkdir -p "$WORK/system-originals"
  say "$(adb_run pull /tmp/orig "$WORK/system-originals")"
  state_set boot-magisk-sha256 "$(sha "$patched")"
  state_set done-root "$(now)"
  ok "Magisk boot image ready: $patched. Next: flash-root (TWRP still on the robot's screen)"
}

step_flash_root() {
  local patched="$WORK/boot-magisk.img" rec="$BACKUP/recovery-original.img" twrp twrp_id st
  state_has done-root || fail "Run 'root' first."
  check_boot_image "$patched" "boot-magisk.img"
  [ "$(sha "$patched")" = "$(state_get boot-magisk-sha256)" ] || fail "boot-magisk.img changed since 'root': run 'root' again."
  check_boot_image "$rec" "recovery-original.img"
  twrp=$(get_twrp_image)
  twrp_id=$(twrp_content "$twrp")
  resolve_adb
  st=$(wait_adb_state "$WAIT_SECONDS" recovery)
  [ "$st" = recovery ] || need_human "adb does not see TWRP (state: '$st'). The robot must show TWRP and the cable must be plugged in AFTER it started."
  check_twrp_uptime
  # TWRP into recovery first, then the Magisk boot. Before: recovery is stock (or already TWRP),
  # boot is TWRP (or already the Magisk boot); anything else and nothing is written.
  twrp_write \
    recovery "$twrp" "$(content_of "$rec"),$twrp_id" \
    boot "$patched" "$twrp_id,$(content_of "$patched")"
  state_set done-flash-root "$(now)"
  human "Switch the robot OFF, UNPLUG the USB cable, switch it ON: the stock Monsieur Cuisine app starts. Then plug the cable back in."
  ok "flash-root done. Next: android"
}

step_android() {
  local st magisk_v pkgs id expected tmp local_check mib
  resolve_adb
  st=$(wait_adb_state "$WAIT_SECONDS" device unauthorized)
  [ "$st" = unauthorized ] && need_human "The robot asks to allow USB debugging: tick 'Always allow' and tap OK on its screen."
  [ "$st" = device ] || need_human "adb does not see Android (state: '$st'). The stock app must be on screen and the cable plugged in after start-up."
  magisk_v=$(adb_run shell "magisk -v")
  case "$magisk_v" in *MAGISK*) ;; *) fail "Magisk is not running: the boot partition is not the patched one. Check the flash-root step." ;; esac
  ok "Magisk $magisk_v"
  pkgs=$(adb_run shell "pm list packages com.topjohnwu.magisk")
  case "$pkgs" in *com.topjohnwu.magisk*) ;; *) say "$(adb_run install -r "$DOWNLOADS/Magisk-v31.0.apk")" ;; esac
  human "Watch the robot's screen: Magisk asks for superuser access for 'Shell' in a few seconds. Tap GRANT (Autoriser) within 10 seconds."
  sleep 8
  id=$(adb_run shell "su -c 'id -u'")
  [ "$id" = 0 ] || need_human "Root was not granted to 'Shell'. If the prompt was missed, Magisk now refuses for good: open the Magisk app > Superuser, switch 'Shell' on. Then run 'android' again."
  expected=$(state_get boot-magisk-sha256)
  if [ -n "$expected" ]; then
    # Read the partition back and hash it on the Mac: /data/adb/magisk/busybox only exists after
    # 'install' (setup-root.sh), and Android 6's toolbox has no sha256sum.
    tmp="/data/local/tmp/toque-boot-check.img"
    local_check="$WORK/boot-check.img"
    mib=$((PARTITION_SIZE / 1048576))
    say "$(adb_run shell "su -c 'dd if=$BYNAME/boot of=$tmp bs=1048576 count=$mib && chmod 644 $tmp'")"
    rm -f "$local_check"
    say "$(adb_run pull "$tmp" "$local_check")"
    say "$(adb_run shell "su -c 'rm -f $tmp'")"
    if [ ! -f "$local_check" ]; then
      say "WARNING: could not read the boot partition back to check it."
    elif [ "$(sha "$local_check")" != "$expected" ]; then
      say "WARNING: the boot partition differs from boot-magisk.img ($(sha "$local_check"))"
    else
      ok "boot partition = boot-magisk.img"
    fi
    rm -f "$local_check"
  fi
  state_set done-android "$(now)"
  ok "Root works (uid 0). Next: install"
}

step_install() {
  local apk=$APK ver f mode
  if [ -z "$apk" ]; then
    # The highest version, not the newest file (an older release downloaded later must not win);
    # never a Toque-smart-* APK on a Connect.
    apk=$(for f in "$DOWNLOADS"/Toque-*.apk; do
      [ -f "$f" ] || continue
      case "$(basename "$f")" in (Toque-smart-*) continue ;; esac
      v=$(basename "$f" .apk); v=${v#Toque-}
      printf '%s\t%s\n' "$v" "$f"
    done | awk -F'\t' '{ split($1, n, /[.-]/); printf "%06d%06d%06d\t%s\n", n[1], n[2], n[3], $2 }' | sort | tail -n 1 | cut -f 2-)
  fi
  [ -n "$apk" ] && [ -f "$apk" ] || fail "No Toque APK: run 'prepare' (downloads the latest release) or pass --apk <file>."
  resolve_adb
  say "Installing $(basename "$apk")"
  if [ -n "$IP" ]; then ADB="$ADB" "$REPO/tools/install-robot.sh" --apk "$apk" --ip "$IP"
  else ADB="$ADB" "$REPO/tools/install-robot.sh" --apk "$apk"; fi || fail "install-robot.sh stopped (see above): fix that, then run 'install' again."
  ver=$(adb_run shell "dumpsys package app.toque | grep versionName")
  case "$ver" in *versionName*) ;; *) fail "Toque is not installed." ;; esac
  mode=$(get_machine_mode)
  if [ -n "$mode" ] && [ "$mode" != "hardware" ]; then
    need_human "Toque is in '$mode' mode, so the motor is not driven. On the robot, EMPTY bowl, lid closed, hand near the main switch: Toque > Settings > Advanced > Machine > Real machine > Apply (in demo mode, a dot marks 'Advanced' in the menu on the left of Settings), then run the install step again so the mode can be verified. Success: the badge reads Ready/« Base prête » with no Demo or Twin marker AND the journal must show the real link, e.g. 'liaison ouverte : Base moteur (/dev/ttyMT...)'; the simulated-base line means the mode was not applied."
  fi
  if [ "$mode" = "hardware" ]; then
    ok "Toque machine mode: hardware (real machine)."
  elif [ -z "$mode" ]; then
    say "WARNING: Toque machine mode could not be verified (su or prefs unreadable). On the robot, Settings > Advanced > Machine > Real machine must be applied before the motor can run."
  fi
  state_set done-install "$(now)"
  ok "Toque installed: $(printf '%s' "$ver" | tr -s ' ' | sed 's/^ //')"
  ok "install done. Next: wifi (optional)"
}

step_wifi() {
  local entry serial st robot_ip check
  resolve_adb
  # --ip is the Wi-Fi address ("10.0.0.5" or "10.0.0.5:5555"). Before the switch the robot is on
  # the cable, with a serial; already on Wi-Fi it is the TCP device only, and the cable is not
  # needed, so fall back to any device. setprop/tcpip are harmless over the TCP serial.
  entry=$(adb_device usb)
  if [ -z "$entry" ] || [ "${entry#*	}" != "device" ]; then entry=$(adb_device); fi
  [ -n "$entry" ] || need_human "Connect the robot with the USB cable (Android started), then run 'wifi' again."
  serial=${entry%%	*}
  st=${entry#*	}
  [ "$st" = "device" ] || need_human "adb sees the robot as '$st': accept the ADB prompt on the robot (or unplug/replug) and run 'wifi' again."
  robot_ip=$IP
  if [ -z "$robot_ip" ]; then
    robot_ip=$("$ADB" -s "$serial" shell "ip -f inet addr show wlan0" 2>&1 | tr -d '\r' | sed -n 's/.*inet \([0-9][0-9.]*\).*/\1/p' | head -n 1)
    [ -n "$robot_ip" ] || need_human "The robot is not on Wi-Fi. In Toque, tap the clock at the top right 5 times quickly to open the Android settings, join the home Wi-Fi, come back with the 'Back to Toque' button."
  fi
  say "$("$ADB" -s "$serial" shell "su -c 'setprop persist.adb.tcp.port 5555'" 2>&1 | tr -d '\r')"
  say "$("$ADB" -s "$serial" tcpip 5555 2>&1 | tr -d '\r')"
  sleep 5
  say "$("$ADB" connect "$robot_ip:5555" 2>&1 | tr -d '\r')"
  check=$("$ADB" -s "$robot_ip:5555" shell "su -c 'id -u'" 2>&1 | tr -d '\r')
  [ "$check" = 0 ] || fail "Wi-Fi adb does not answer as root yet: unplug and replug the cable, then run 'wifi' again."
  state_set robot-ip "$robot_ip"
  state_set done-wifi "$(now)"
  ok "ADB over Wi-Fi: $robot_ip:5555, until the robot restarts (Toque turns it off at every start). Home network only."
  human "After a restart of the robot, turn ADB over Wi-Fi on again from its screen before using adb: Toque > Settings > Advanced > ADB over Wi-Fi."
  human "The cable is no longer needed: screw the maintenance cover back on."
}

# Puts the original boot and recovery back (no more root, no more TWRP). From TWRP by default;
# with --download-mode through mtkclient, which works even when nothing boots any more.
step_unroot() {
  local boot="$BACKUP/boot-original.img" rec="$BACKUP/recovery-original.img" st twrp twrp_ok boot_ok patched="$WORK/boot-magisk.img"
  check_boot_image "$boot" "boot-original.img"
  check_boot_image "$rec" "recovery-original.img"
  if [ -n "$(state_get boot-original-sha256)" ]; then
    [ "$(sha "$boot")" = "$(state_get boot-original-sha256)" ] && [ "$(sha "$rec")" = "$(state_get recovery-original-sha256)" ] ||
      fail "The backups differ from the ones verified by 'backup': restore them from your second copy."
  fi
  if [ "$DOWNLOAD_MODE" = 1 ]; then
    mtk_ready || fail "mtkclient missing or without its serial fixes: run 'prepare'."
    check_layout
    mtk_write_verified unroot boot "$boot" recovery "$rec"
    mtk_check_written boot "$boot"
    mtk_check_written recovery "$rec"
  else
    twrp=$(get_twrp_image)
    twrp_ok=$(twrp_content "$twrp")
    [ "$twrp_ok" != "$(twrp_content)" ] && twrp_ok="$twrp_ok,$(twrp_content)"
    resolve_adb
    st=$(adb_state)
    if [ "$st" = device ]; then
      case "$(adb_run shell "pm list packages app.toque")" in
        *app.toque*) fail "Toque is still installed: run tools/restore-robot.sh --uninstall first (it gives the motor back to the stock app, which needs root)." ;;
      esac
      say "Restarting the robot into TWRP (recovery)."
      adb_run reboot recovery > /dev/null
      sleep 10
    fi
    st=$(wait_adb_state "$WAIT_SECONDS" recovery)
    [ "$st" = recovery ] || need_human "adb does not see TWRP (state: '$st'). If the robot shows a battery screen: switch it off, unplug the cable, switch it on, plug the cable in. If nothing boots, use 'unroot --download-mode'."
    boot_ok="$(content_of "$boot"),$twrp_ok"
    [ -f "$patched" ] && boot_ok="$boot_ok,$(content_of "$patched")"
    twrp_write \
      boot "$boot" "$boot_ok" \
      recovery "$rec" "$(content_of "$rec"),$twrp_ok"
  fi
  state_set done-unroot "$(now)"
  human "Switch the robot OFF, UNPLUG the USB cable, switch it ON: the stock Monsieur Cuisine app starts, without root and without TWRP."
  ok "unroot done: original boot and recovery are back."
}

# Sourcing ("source toque-setup.sh") only loads the functions, for tests.
if [ "${BASH_SOURCE[0]}" != "$0" ]; then return 0; fi
mkdir -p "$WORK"
case "$STEP" in
  status) step_status ;;
  prepare) step_prepare ;;
  backup) step_backup ;;
  own-twrp) step_own_twrp ;;
  flash-twrp) step_flash_twrp ;;
  root) step_root ;;
  flash-root) step_flash_root ;;
  android) step_android ;;
  install) step_install ;;
  wifi) step_wifi ;;
  unroot) step_unroot ;;
esac
