#!/usr/bin/env bash
# Only the disposable AOSP phone in the Direct Boot job may receive a PIN or reboot.
set -euo pipefail

apks="${1:?Pass the directory containing the Android artifacts}"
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
  $(device emu avd name | sed -n '1s/\r$//p') == phone-no-play &&
  $(device shell am get-started-user-state 0) == RUNNING_UNLOCKED ]] ||
  fail 'Expected a fresh, unlocked AOSP phone emulator.'

device install "$apks/app/build/outputs/apk/debug/app-debug.apk"
device install -t "$apks/app-debug-androidTest.apk"
app_uid="$(device shell pm list packages -U "$package" |
  awk -v app="package:$package" '$1 == app { sub(/^uid:/, "", $2); print $2 }')"
boots="$(device shell settings get global boot_count)"
[[ $app_uid =~ ^[0-9]+$ && $boots =~ ^[0-9]+$ ]] || fail 'Missing app UID or boot count.'

cleanup() {
  local result=$?
  if ! device shell locksettings clear --old "$pin" >/dev/null; then
    echo 'Could not clear the temporary PIN. Discarding the emulator.' >&2
    result=1
  fi
  device emu kill || result=1
  exit "$result"
}

pin=$((100000 + RANDOM))
device shell locksettings set-pin "$pin" >/dev/null
trap cleanup EXIT

# Schedule on the minute, with at least two minutes for the restart.
now="$(device shell date +%s)"
due=$(( (now / 60 + 3) * 60 ))
result="$(device shell am instrument -w -e class "$package.AlarmClockTest" \
  -e bootAlarmAtMs "${due}000" "$package.test/androidx.test.runner.AndroidJUnitRunner")"
grep -Fq 'OK (1 test)' <<< "$result" || fail "$result"
# Starting the app normally also clears any stopped state left by instrumentation.
device shell am start -W -n "$package/.MainActivity"
device reboot

# Ignore the old boot and the time when Android services are still coming up.
deadline=$((SECONDS + 110))
until [[ $(device shell settings get global boot_count 2>/dev/null) == "$((boots + 1))" &&
  $(device shell am get-started-user-state 0 2>/dev/null) == RUNNING_LOCKED ]] &&
  device shell dumpsys alarm | grep -F "RTC_WAKEUP #" | grep -F " origWhen ${due}000 " |
    grep -F " $package}" >/dev/null; do
  (( SECONDS < deadline )) || fail 'No matching alarm after a locked reboot.'
  sleep 2
done

now="$(device shell date +%s)"
remaining=$((due - now))
(( remaining > 0 && remaining <= 180 )) || fail 'The phone did not restore the alarm before its deadline.'
echo "Alarm restored before first unlock, due in $remaining seconds."
sleep "$remaining"

deadline=$((SECONDS + 15))
until device shell dumpsys activity services "$package/.alarm.RingService" |
  grep -F 'isForeground=true' >/dev/null &&
  device shell dumpsys audio |
  grep -E "AudioPlaybackConfiguration .* u/pid:$app_uid/[0-9]+ state:started .*usage=USAGE_ALARM " >/dev/null; do
  (( SECONDS < deadline )) || fail 'No foreground alarm service with active alarm playback.'
  sleep 1
done
now="$(device shell date +%s)"
(( now >= due && now <= due + 15 )) || fail 'Alarm playback missed the expected time.'
[[ $(device shell settings get global boot_count) == "$((boots + 1))" &&
  $(device shell am get-started-user-state 0) == RUNNING_LOCKED ]] ||
  fail 'The phone restarted again or unlocked before the alarm sounded.'
echo 'Morpheus started alarm playback while the user was still locked.'
