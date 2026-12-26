#!/usr/bin/env bash
# The new phone emulator has no other media players or previously installed app data.
set -euo pipefail

adb="${ANDROID_HOME:?The Android SDK is needed}/platform-tools/adb"
apks="${1:?Pass the directory containing the Android artifacts}"
package=com.host39.morpheus

fail() {
  echo "$1" >&2
  exit 1
}

[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted &&
  -f "${RUNNER_TEMP:?}/avd/headphones.ini" ]] || fail 'Expected a disposable GitHub runner.'
serial="$("$adb" -e get-serialno)"
[[ $serial =~ ^emulator-[0-9]+$ ]] || fail 'Expected one emulator.'

device() {
  timeout 30 "$adb" -s "$serial" "$@" </dev/null
}

[[ $(device shell getprop ro.kernel.qemu) == 1 &&
  $(device shell getprop ro.build.version.sdk) == 28 &&
  $(device emu avd name | sed -n '1s/\r$//p') == headphones ]] ||
  fail 'Expected the disposable Android 9 phone emulator.'

switch_headphones() {
  local result
  result="$(device emu event send "EV_SW:SW_HEADPHONE_INSERT:$1" EV_SYN:0:0)" || return 1
  if [[ $result == *KO* ]]; then
    echo "$result" >&2
    return 1
  fi
}

cleanup() {
  local result=$?
  switch_headphones 0 || result=1
  device uninstall "$package.test" || result=1
  device uninstall "$package" || result=1
  exit "$result"
}

device install "$apks/app/build/outputs/apk/debug/app-debug.apk"
trap cleanup EXIT
device install -t "$apks/app-debug-androidTest.apk"
app_uid="$(device shell pm list packages -U "$package" |
  awk -v app="package:$package" '$1 == app { sub(/^uid:/, "", $2); print $2 }')"
[[ $app_uid =~ ^[0-9]+$ ]] || fail 'Missing app UID.'

# Android 9 reports the player UID and PID in audio, and the output for each track in AudioFlinger.
verify_route() {
  local deadline=$((SECONDS + 8)) pid player
  pid="$(device shell pidof "$package")"
  [[ $pid =~ ^[0-9]+$ ]] || fail 'Expected one Morpheus process.'
  player="^[[:space:]]*ID:[0-9]+ -- type:android.media.MediaPlayer -- u/pid:$app_uid/$pid -- state:started -- attr:.*usage=USAGE_MEDIA "
  until device shell dumpsys audio | grep -E "$player" >/dev/null &&
    device shell dumpsys media.audio_flinger | awk -v pid="$pid" '
      /^(Input|Output) thread / { output = $1 == "Output"; wired = tracks = 0 }
      # AUDIO_DEVICE_OUT_WIRED_HEADPHONE alone, with no simultaneous speaker output.
      output && $1 == "Output" && $2 == "device:" { wired = $3 == "0x8" }
      output && /Name +Active +Client +Session/ { tracks = 1 }
      tracks {
        # Active, Client PID and ST (STREAM_MUSIC) follow a variable-width track name.
        for (i = 1; i + 8 <= NF; i++) {
          if ($i == "yes" && $(i+1) == pid && $(i+8) == 3) {
            count++
            if (wired) matched++
          }
        }
      }
      END { exit !(count == 1 && matched == 1) }
    '; do
    (( SECONDS < deadline )) || fail 'The wired output did not carry Morpheus media.'
    sleep 0.25
  done
  echo "Morpheus UID $app_uid, PID $pid has one active media track on wired headphones."
}

# Instrumentation reports each request as it happens. A skipped test cannot pass this handshake.
timeout 80 "$adb" -s "$serial" shell am instrument -w -r \
  -e class "$package.LullabyHeadphonesTest" -e headphoneSwitch true \
  "$package.test/androidx.test.runner.AndroidJUnitRunner" | {
  phase=start
  while IFS= read -r line; do
    line="${line%$'\r'}"
    echo "$line"
    case "$line" in
      'INSTRUMENTATION_STATUS: headphones=insert')
        [[ $phase == start ]] || fail 'Unexpected insertion request.'
        switch_headphones 1
        phase=connected
        ;;
      'INSTRUMENTATION_STATUS: headphones=remove')
        [[ $phase == connected ]] || fail 'Unexpected removal request.'
        verify_route
        switch_headphones 0
        phase=removed
        ;;
      'OK (1 test)')
        [[ $phase == removed ]] || fail 'Missing headphone switch events.'
        phase=verified
        ;;
      'INSTRUMENTATION_CODE: -1')
        [[ $phase == verified ]] || fail 'Missing headphone test result.'
        phase=passed
        ;;
    esac
  done
  [[ $phase == passed ]] || fail 'The headphone test did not complete.'
}
