#!/usr/bin/env bash
# Disable networking only on the disposable AOSP phone in the Without Play job.
set -euo pipefail

test_apk="${1:?Pass the phone test APK}"
adb="${ANDROID_HOME:?The Android SDK is needed}/platform-tools/adb"
package=com.host39.morpheus

fail() {
  echo "$1" >&2
  exit 1
}

[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted &&
  -f "${RUNNER_TEMP:?}/avd/phone-no-play.ini" ]] || fail 'Expected a disposable GitHub runner.'
serial="$("$adb" -e get-serialno)"
[[ $serial =~ ^emulator-[0-9]+$ ]] || fail 'Expected one emulator.'

device() {
  timeout 30 "$adb" -s "$serial" "$@"
}

[[ $(device shell getprop ro.boot.qemu) == 1 &&
  $(device emu avd name | sed -n '1s/\r$//p') == phone-no-play ]] ||
  fail 'Expected the disposable AOSP phone emulator.'

cleanup() {
  local result=$?
  device emu kill || result=1
  exit "$result"
}
trap cleanup EXIT

device install -t "$test_apk"
device reverse --remove-all
device shell cmd connectivity airplane-mode enable
device shell cmd wifi set-wifi-enabled disabled

midnight="$package.NightNotificationTest#keepsTheEveningDateWhenAScreenOffRecordingCrossesMidnight"
nap="$package.AppTest#recordsANapFromThePhone"
if ! result="$(timeout 210 "$adb" -s "$serial" shell am instrument -w \
  -e class "$midnight,$nap" -e morpheusOfflineRecording true \
  "$package.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r')"; then
  fail "$result"
fi
printf '%s\n' "$result"
grep -Fxq 'OK (2 tests)' <<< "$result" || fail 'The two offline recording tests did not pass.'
