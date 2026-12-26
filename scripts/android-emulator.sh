#!/usr/bin/env bash
# Starts an Android emulator on a CI runner and returns once it has booted.
# Usage: android-emulator.sh [phone|phone-no-play|headphones|watch] [back-camera-image]
set -euo pipefail

sdk="${ANDROID_HOME:?The Android SDK is needed}"
kind="${1:-phone}"
case "$kind" in
  phone)
    image="system-images;android-36;google_apis;x86_64"
    device=pixel_6
    ;;
  phone-no-play)
    image="system-images;android-36;default;x86_64"
    device=pixel_6
    ;;
  headphones)
    # This stock image routes media to wired headphones. The API 36 emulator lacks that output.
    image="system-images;android-28;default;x86_64"
    device=pixel_2
    ;;
  watch)
    image="system-images;android-36;android-wear-signed;x86_64"
    device=wearos_small_round
    ;;
  *)
    echo "Unknown emulator: $kind" >&2
    exit 1
    ;;
esac
camera=()
if [[ $# -ge 2 ]]; then
  camera=(-camera-back "imagefile:$(realpath -e -- "$2")")
fi
log="$RUNNER_TEMP/emulator.log"
tools="$(find "$sdk/cmdline-tools" -maxdepth 2 -type d -name bin | sort -V | tail -1)"
export PATH="$tools:$sdk/emulator:$sdk/platform-tools:$PATH"
export ANDROID_AVD_HOME="$RUNNER_TEMP/avd"
mkdir -p "$ANDROID_AVD_HOME"

echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' |
  sudo tee /etc/udev/rules.d/99-kvm.rules
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=kvm

# `yes` ends with a broken pipe once the licenses are accepted.
(yes || true) | sdkmanager --sdk_root="$sdk" emulator "$image" >"$log"
echo no | avdmanager create avd --force --name "$kind" --device "$device" --package "$image"
# Creates the key of adb. The emulator only trusts one that exists when it starts.
adb start-server
nohup emulator -avd "$kind" -no-window -no-audio -no-snapshot -no-boot-anim \
  -gpu swiftshader_indirect "${camera[@]}" >>"$log" 2>&1 &

if ! timeout 300 bash -c '
  adb wait-for-device
  until [[ "$(adb shell getprop sys.boot_completed | tr -d "\r")" == 1 ]]; do sleep 2; done
'; then
  cat "$log"
  exit 1
fi

if [[ "$kind" == watch ]]; then
  # A battery reset during tests should restore an unplugged watch, without a charging overlay.
  adb emu power ac off
  if ! timeout 30 bash -c '
    for source in ac usb wireless dock; do
      until [[ "$(adb shell cmd battery get "$source" | tr -d "\r")" == false ]]; do sleep 1; done
    done
  '; then
    echo 'The Wear emulator did not report an unplugged battery.' >&2
    adb shell dumpsys battery >&2 || true
    exit 1
  fi
fi

# The server for the sync tests has the same address on the phone as here.
adb reverse tcp:3000 tcp:3000
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
