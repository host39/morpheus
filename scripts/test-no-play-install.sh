#!/usr/bin/env bash
# Smoke-test the phone APK on a running AOSP emulator.
set -euo pipefail

apk_directory="${1:?Pass the directory containing the Android artifacts}"
upgrade_apk="${2:-}"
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

version_code() {
  "$adb" shell dumpsys package "$package" | sed -nE 's/^[[:space:]]*versionCode=([0-9]+).*/\1/p'
}

if [[ -n "$upgrade_apk" ]]; then
  bash "$(dirname "${BASH_SOURCE[0]}")/check-apk-signers.sh" "${apks[0]}" "$upgrade_apk"
fi

"$adb" install "${apks[0]}"
open_app
"$adb" shell am force-stop "$package"
"$adb" install -r "${apks[0]}"
open_app

if [[ -n "$upgrade_apk" ]]; then
  before="$(version_code)"
  "$adb" shell "run-as $package sh -c 'mkdir -p files && echo upgrade-smoke > files/upgrade-smoke'"
  "$adb" shell am force-stop "$package"
  "$adb" install -r "$upgrade_apk"
  after="$(version_code)"
  if ! [[ "$before" =~ ^[0-9]+$ && "$after" =~ ^[0-9]+$ ]] || (( after <= before )); then
    echo "Expected a higher version code after the upgrade, got $before -> $after." >&2
    exit 1
  fi
  printf 'Upgraded version code %s -> %s\n' "$before" "$after"
  open_app
  if [[ "$("$adb" shell run-as "$package" cat files/upgrade-smoke | tr -d '\r')" != upgrade-smoke ]]; then
    echo 'The file in private app storage did not survive the upgrade.' >&2
    exit 1
  fi
fi
