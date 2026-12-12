#!/usr/bin/env bash
# Install 小米桌面 (MiTV) on a Xiaomi TV over ADB and make it the TV's home screen.
#
#   TV=<tv-ip> tools/install.sh               # install, grant, and make it the default Home
#   KEEP_ADB=1 TV=<tv-ip> tools/install.sh    # also switch ADB back on whenever the TV turns it off
#
# The APK comes from the latest release, else this checkout's build.
#   BUILD=1        build it from this checkout instead (JDK 17 + Android SDK)
#   APK_FILE=<apk> install this file instead
#   STAY_CONNECTED=1  stay connected to the TV afterwards (otherwise adb lets go of it at the end)
#
# It is a plain launcher: Android's HOME role decides what Home opens, so nothing else is taken over
# and nothing of Xiaomi's is uninstalled or disabled. Where the firmware keeps Home on PatchWall in
# spite of the role (some MiTV builds do), the script says so and leaves the TV as it was.
#
# tools/restore.sh undoes all of it.
set -euo pipefail
cd "$(dirname "$0")/.."

: "${TV:?set TV to the TV IP address, e.g. TV=<tv-ip> $0}"
REPO=chshch1/TV-Launcher
command -v adb >/dev/null || { echo "adb not found. macOS: brew install android-platform-tools; Linux: install android-tools / adb." >&2; exit 1; }
PKG=com.csc.mitv
APK_NAME=MiTV.apk

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
if [ "${BUILD:-0}" = 1 ]; then
  export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 17 2>/dev/null || echo /opt/homebrew/opt/openjdk@17)}"
  [ -f local.properties ] || echo "sdk.dir=$ANDROID_HOME" > local.properties
fi

case "$TV" in *:*) SERIAL="$TV" ;; *) SERIAL="$TV:5555" ;; esac
export ANDROID_SERIAL="$SERIAL"
# Let go of the TV at the end unless it was connected before: some TVs take one computer at a time,
# and the phone apps the owner uses next (甲壳虫 and the like) could not connect until this
# computer's adb server dropped it (issue #764). STAY_CONNECTED=1 keeps it.
if [ "${STAY_CONNECTED:-0}" != 1 ] && ! adb devices 2>/dev/null | grep -q "^$SERIAL[[:space:]]"; then
  trap 'adb disconnect "$SERIAL" >/dev/null 2>&1 || true; [ -n "${MAIN_SERIAL:-}" ] && adb disconnect "$MAIN_SERIAL" >/dev/null 2>&1; true' EXIT
fi
adb connect "$SERIAL" >/dev/null
STATE=$(adb get-state 2>&1 || true)
if [ "$STATE" != device ]; then
  case "$STATE" in
    *unauthorized*) echo "The TV is asking \"Allow USB debugging?\". Choose Allow (and Always allow) on the TV, then run again." ; exit 1 ;;
  esac
  # Android 11+ "Wireless debugging" never answers on 5555: adbd speaks TLS on ports that change
  # every visit, and the first connection needs a 6-digit pairing code (TCL Q9M / Q10L and other
  # 2026 firmwares only expose this mode, issue #31). Pair once, then put adbd back on 5555 so
  # the runs after this one (and KEEP_ADB) work the usual way. Some TCL firmwares (Q10M, 鹤 7 Pro)
  # have no pairing-code entry at all; the only way in there is a USB cable, then adb tcpip 5555.
  # Android 11+ TVs with only wireless debugging use a TLS port of their own and refuse an
  # unpaired computer's certificate (TCL 85T7L Ultra, issue #480).
  PAIRED=0
  if [ -n "${ADB_PAIR:-}" ] && [ -n "${ADB_CODE:-}" ] && [ -n "${ADB_CONNECT:-}" ]; then
    adb pair "$ADB_PAIR" "$ADB_CODE" || echo "Pairing failed: check the code, it expires quickly." >&2
    if adb connect "$ADB_CONNECT" >/dev/null && [ "$(adb get-state 2>/dev/null)" = device ]; then
      PAIRED=1; MAIN_SERIAL="$ADB_CONNECT"
    fi
  elif [ -t 0 ]; then
    echo "The TV did not accept $SERIAL. On Android 11+ it may be on wireless debugging, which pairs first:"
    echo "on the TV open Developer options → Wireless debugging → Pair device with pairing code."
    printf "IP:port shown on the pairing screen (blank to skip): "; read -r PAIR
    if [ -n "$PAIR" ]; then
      printf "6-digit pairing code: "; read -r CODE
      adb pair "$PAIR" "$CODE" || echo "Pairing failed: check the code, it expires quickly." >&2
      echo "The main wireless-debugging screen shows another IP:port (it changes every time)."
      printf "IP:port to connect to: "; read -r MAIN
      if [ -n "$MAIN" ] && adb connect "$MAIN" >/dev/null && [ "$(adb get-state 2>/dev/null)" = device ]; then
        PAIRED=1; MAIN_SERIAL="$MAIN"
      else
        echo "Connecting to $MAIN did not work; read the IP:port on the wireless-debugging screen again." >&2
      fi
    fi
  else
    echo "Could not connect to $SERIAL. Check that ADB debugging is on and the IP is right. A TV that offers only wireless debugging (Android 11+) needs pairing first: adb pair <IP>:<pairing port> with the code the TV shows, then run again with TV=<IP>:<port the TV shows>." >&2
    echo "Or rerun with ADB_PAIR=<pair-screen ip:port> ADB_CODE=<6-digit code> ADB_CONNECT=<main-screen ip:port> set." >&2
  fi
  if [ "$PAIRED" = 1 ]; then
    # Plaintext 5555 keeps working without pairing again; the pairing only authorizes this key.
    if adb tcpip 5555 >/dev/null 2>&1; then sleep 2; adb connect "$SERIAL" >/dev/null; fi
    if [ "$(adb get-state 2>/dev/null)" = device ]; then
      echo "Paired; adbd is back on 5555. The usual IP works for later runs."
    else
      export ANDROID_SERIAL="$MAIN_SERIAL"; echo "Staying on $MAIN_SERIAL for this run; the next run pairs again." >&2
    fi
  else
    # Pairing was tried and did not get through; without a terminal the hint above says it all.
    if [ -n "${ADB_PAIR:-}" ] || [ -t 0 ]; then
      echo "Still not connected. Read the IP:port and code on the TV's wireless-debugging screen again, then run again." >&2
    fi
    exit 1
  fi
fi

restart_home() {
  adb shell am force-stop "$PKG"
  sleep 2
  adb shell am start -W -n "$PKG/.MainActivity" >/dev/null 2>&1 || true
}

# Grants only ADB can give; the app never asks for them on screen.
grant() {
  adb shell pm grant "$PKG" android.permission.ACCESS_FINE_LOCATION 2>/dev/null || true   # Wi-Fi name
  adb shell pm grant "$PKG" android.permission.WRITE_SECURE_SETTINGS 2>/dev/null || true  # brightness on TVs that keep it there
  adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow 2>/dev/null || true             # open at power-on
  adb shell appops set "$PKG" WRITE_SETTINGS allow 2>/dev/null || true                  # brightness
  adb shell appops set "$PKG" REQUEST_INSTALL_PACKAGES allow 2>/dev/null || true        # update from Control Center
}

download_apk() (
  local out="${TMPDIR:-/tmp}/MiTV.apk" partial url
  command -v unzip >/dev/null || { echo "unzip is required to check downloaded APKs. Install unzip and run again." >&2; return 1; }
  partial=$(mktemp "${TMPDIR:-/tmp}/MiTV.XXXXXX") || return 1
  trap 'rm -f "$partial"' EXIT
  local base="https://github.com/$REPO/releases/latest/download" ver tag
  tag=$(curl -fsSL --connect-timeout 10 "https://api.github.com/repos/$REPO/releases/latest" 2>/dev/null \
        | sed -n 's/.*"tag_name": *"\([^"]*\)".*/\1/p') || tag=
  [ -n "$tag" ] || { echo "Could not ask GitHub for the latest release" >&2; return 1; }
  ver=${tag#v}
  for url in "$base/MiTV_v${ver}_release.apk"; do
    echo "Downloading $url" >&2
    if curl -fL --progress-bar --connect-timeout 10 -o "$partial" "$url"; then
      if unzip -tq "$partial" </dev/null >/dev/null 2>&1; then
        mv -f "$partial" "$out" || return 1
        echo "$out"
        return 0
      fi
      echo "Downloaded APK is incomplete or corrupt: $url" >&2
    fi
  done
  echo "Could not download a complete $APK_NAME" >&2
  return 1
)

SDK=$(adb shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')
if [ -n "$SDK" ] && [ "$SDK" -lt 21 ] 2>/dev/null; then
  echo "This TV runs Android $(adb shell getprop ro.build.version.release | tr -d '\r'), and 小米桌面 needs 5.0 or newer." >&2
  exit 1
fi

apk() {
  if [ -n "${APK_FILE:-}" ]; then
    echo "$APK_FILE"
  elif [ "${BUILD:-0}" = 1 ]; then
    ./gradlew -q --console=plain assembleRelease || return $?
    echo "app/build/outputs/apk/release/MiTV.apk"
  else
    download_apk
  fi
}

# From Android 9 the APK goes with its own dex metadata (assets/aerial-dm in release builds, as
# Control Center's updates do), so Android compiles it as it installs. Any failure falls back to
# the APK alone.
install_apk() {
  local file=$1 tmp out
  if [ "${SDK:-0}" -ge 28 ] 2>/dev/null && command -v unzip >/dev/null; then
    tmp=$(mktemp -d)
    if unzip -p "$file" "assets/aerial-dm/$([ "$SDK" -ge 31 ] && echo 31 || echo 28).dm" >"$tmp/aerial.dm" 2>/dev/null && [ -s "$tmp/aerial.dm" ]; then
      cp "$file" "$tmp/app.apk"
      if out=$(adb install-multiple -r "$tmp/app.apk" "$tmp/aerial.dm" 2>&1) && printf '%s\n' "$out" | grep -q Success; then
        rm -rf "$tmp"
        printf '%s\n' "$out"
        return 0
      fi
    fi
    rm -rf "$tmp"
  fi
  adb install -r "$file" 2>&1
}

FILE=$(apk)
echo "Installing $FILE"
RC=0
OUT=$(install_apk "$FILE") || RC=$?
if [ "$RC" -ne 0 ] || ! printf '%s\n' "$OUT" | grep -q Success; then
  echo "$OUT" >&2
  case "$OUT" in
    *INCONSISTENT_CERTIFICATES*|*UPDATE_INCOMPATIBLE*)
      echo "The 小米桌面 on this TV is signed with another key, so it cannot be updated in place." >&2
      echo "Uninstall it first (this drops its settings, wallpapers and videos): adb uninstall $PKG" >&2
      ;;
    *) echo "The install failed; nothing on the TV was changed." >&2 ;;
  esac
  exit 1
fi

grant

if [ "${KEEP_ADB:-0}" = 1 ]; then
  echo "Note: with no background service there is nothing to switch ADB back on; turn it on in"
  echo "Developer options when the TV turns it off."
fi

if ! adb shell am start -W -n "$PKG/.MainActivity" | grep -q "Status: ok"; then
  echo "小米桌面 did not start; Home was left untouched." >&2
  exit 1
fi

# Compose runs much smoother ahead-of-time compiled on TV chips. After the first start, not before:
# some firmwares compile "speed" as "speed-profile", which needs the profile written as it starts.
sleep 5
adb shell cmd package compile -m speed -f "$PKG" >/dev/null 2>&1 || true

# With CATEGORY_DEFAULT, as Home itself is resolved.
resolve_home() {
  adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME -c android.intent.category.DEFAULT \
    | tail -n 1 | tr -d '\r'
}

# Not on Xiaomi: PatchWall (com.mitv.tvhome) is the firmware's home screen, and making an ordinary
# app the role holder made short presses of the power key crash Xiaomi's settings app and never
# sleep the TV (#848). The role is set only where PatchWall is not installed at all.
if adb shell pm path com.mitv.tvhome 2>/dev/null | grep -q package:; then
  echo
  echo "This TV's Home is PatchWall (com.mitv.tvhome), and the firmware keeps it. To use 小米桌面 as"
  echo "the home screen, open it once and choose it in the TV's own launcher setting"
  echo "(设置 → 通用设置 → 桌面), which some MiTV builds do not offer."
else
  adb shell cmd role add-role-holder --user 0 android.app.role.HOME "$PKG" >/dev/null 2>&1 \
    || adb shell cmd package set-home-activity --user 0 "$PKG/.MainActivity" >/dev/null 2>&1 || true
fi

HOME_NOW=$(resolve_home)
case "$HOME_NOW" in
  "$PKG"/*) echo "小米桌面 is the home screen ($HOME_NOW). Press Home on the remote." ; exit 0 ;;
esac
echo "Home still opens ${HOME_NOW:-the TV built-in launcher}. 小米桌面 is installed and granted;"
echo "press Home there once and allow it when the TV asks."
