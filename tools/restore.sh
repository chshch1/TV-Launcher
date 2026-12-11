#!/usr/bin/env bash
# Give Home back to the TV's own launcher.
#
#   TV=<tv-ip> tools/restore.sh              # stop being the home screen, keep 小米桌面 installed
#   TV=<tv-ip> tools/restore.sh --uninstall  # and remove it
# If you disabled the stock launcher by hand, also: adb shell pm enable <its package>
set -euo pipefail
: "${TV:?set TV to the TV IP address}"
PKG=com.csc.mitv
case "$TV" in *:*) SERIAL="$TV" ;; *) SERIAL="$TV:5555" ;; esac
export ANDROID_SERIAL="$SERIAL"
adb connect "$SERIAL" >/dev/null

# Take the HOME role away first, so nothing starts it again while the grants go.
adb shell cmd role remove-role-holder --user 0 android.app.role.HOME "$PKG" >/dev/null 2>&1 || true
adb shell pm revoke "$PKG" android.permission.WRITE_SECURE_SETTINGS >/dev/null 2>&1 || true
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW default >/dev/null 2>&1 || true
adb shell appops set "$PKG" REQUEST_INSTALL_PACKAGES default >/dev/null 2>&1 || true
adb shell appops set "$PKG" GET_USAGE_STATS default >/dev/null 2>&1 || true
adb shell appops set "$PKG" android:get_usage_stats default >/dev/null 2>&1 || true
adb shell am force-stop "$PKG"

# Xiaomi: Home goes back to PatchWall. A TV where install.sh set the role needs a reboot before
# PatchWall answers Home again.
if adb shell pm path com.mitv.tvhome 2>/dev/null | grep -q package:; then
  adb shell cmd package set-home-activity --user 0 com.mitv.tvhome/.MainActivityUserMode >/dev/null 2>&1 &&
    echo "Xiaomi: Home is PatchWall again; restart the TV once."
fi

if [ "${1:-}" = --uninstall ]; then
  adb shell pm path "$PKG" 2>/dev/null | grep -q package: && adb uninstall "$PKG"
fi
adb shell input keyevent KEYCODE_HOME
echo "Home now: $(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME -c android.intent.category.DEFAULT | tail -n 1 | tr -d '\r')"