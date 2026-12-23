#!/usr/bin/env bash
# Runs the journey of the e2e module on an emulator of the given API level.
# Usage: tools/run-on-emulator.sh <api> <dir of tools/fetch-test-data.sh>
set -euo pipefail
api="${1:?}" data="${2:?}"
sdk="${ANDROID_HOME:?}"
image="system-images;android-$api;default;x86_64"
export PATH="$sdk/platform-tools:$sdk/emulator:$sdk/cmdline-tools/latest/bin:$PATH"
export ANDROID_AVD_HOME="$HOME/.android/avd" # The tools do not agree on where it is
mkdir -p device-logs "$ANDROID_AVD_HOME"

# GitHub's machines have KVM, but not for everyone
if [ -e /dev/kvm ] && [ ! -w /dev/kvm ]; then
  echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules > /dev/null
  sudo udevadm control --reload-rules
  sudo udevadm trigger --name-match=kvm
  sleep 1
fi

(yes || true) | sdkmanager --install emulator platform-tools "$image" > /dev/null
echo no | avdmanager create avd --force --name journey --package "$image" --device pixel_6
{
  echo "hw.ramSize=4096"
  echo "vm.heapSize=512"
  echo "disk.dataPartition.size=6G"
  echo "hw.keyboard=yes"
} >> "$ANDROID_AVD_HOME/journey.avd/config.ini"

emulator -avd journey -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -cores 3 > device-logs/emulator.log 2>&1 &
trap 'adb logcat -d > device-logs/logcat.txt 2>/dev/null || true; adb emu kill > /dev/null 2>&1 || true' EXIT

timeout 300 adb wait-for-device
wait_for_boot() {
  for _ in $(seq 120); do
    [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && return
    sleep 3
  done
  echo "The emulator did not start"; tail -50 device-logs/emulator.log; exit 1
}
wait_for_boot
if [ "$api" -lt 30 ]; then
  # Older images learn the size of the heap while Android starts, and at times too late: apps then get
  # 16 MB, which no phone has. By now it is known, so starting Android once more settles it
  adb root > /dev/null
  timeout 60 adb wait-for-device
  adb shell getprop dalvik.vm.heapsize
  adb shell "stop; setprop sys.boot_completed 0; start"
  sleep 5
  wait_for_boot
fi

for scale in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $scale 0; done
adb shell settings put global verifier_verify_adb_installs 0
adb shell settings put global package_verifier_enable 0
adb shell svc power stayon true
adb install "$data/redreader.apk"
adb install engine/build/foreign/foreign.apk # The tests of the engine leave it there

./gradlew :e2e:connectedReleaseAndroidTest -PdebugSigned --console=plain
