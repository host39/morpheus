#!/usr/bin/env bash
# Smoke-test the phone APK on a running AOSP emulator.
set -euo pipefail

apk_directory="${1:?Pass the directory containing the Android artifacts}"
adb="${ANDROID_HOME:?The Android SDK is needed}/platform-tools/adb"
package=com.host39.morpheus

packages="$("$adb" shell pm list packages | tr -d '\r')"
if grep -qxE 'package:(com\.android\.vending|com\.google\.android\.gms)' <<< "$packages"; then
  echo 'The emulator has Google Play Store or Play services installed.' >&2
  exit 1
fi

mapfile -d '' -t apks < <(find "$apk_directory" -type f -name app-debug.apk -print0)
if (( ${#apks[@]} != 1 )); then
  echo 'Expected exactly one app-debug.apk in the Android artifacts.' >&2
  exit 1
fi

open_app() {
  local result
  result="$("$adb" shell am start -W -n "$package/.MainActivity" | tr -d '\r')"
  printf '%s\n' "$result"
  grep -qx 'Status: ok' <<< "$result"
  "$adb" shell pidof "$package"
}

"$adb" install "${apks[0]}"
open_app
"$adb" shell am force-stop "$package"
"$adb" install -r "${apks[0]}"
open_app
