#!/usr/bin/env bash
# Starts an Android emulator on a CI runner and returns once it has booted.
set -euo pipefail

sdk="${ANDROID_HOME:?The Android SDK is needed}"
image="system-images;android-36;google_apis;x86_64"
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
echo no | avdmanager create avd --force --name phone --device pixel_6 --package "$image"
nohup emulator -avd phone -no-window -no-audio -no-snapshot -no-boot-anim \
  -gpu swiftshader_indirect >>"$log" 2>&1 &

if ! timeout 300 bash -c '
  adb wait-for-device
  until [[ "$(adb shell getprop sys.boot_completed | tr -d "\r")" == 1 ]]; do sleep 2; done
'; then
  cat "$log"
  exit 1
fi
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
