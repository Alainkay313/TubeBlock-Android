#!/usr/bin/env bash
# Use a disposable API 35 emulator, never a personal device.
set -euo pipefail
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 ]]; then
  echo 'An Android emulator is required.' >&2
  exit 1
fi
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# Airplane mode alone can keep Wi-Fi connected. Preserve the original radio settings.
wifi="$(adb shell settings get global wifi_on | tr -d '\r')"
mobile="$(adb shell settings get global mobile_data | tr -d '\r')"
restore_network() {
  if [[ "$wifi" == 1 ]]; then adb shell svc wifi enable; fi
  if [[ "$mobile" != 0 ]]; then adb shell svc data enable; fi
}
trap restore_network EXIT
adb shell svc wifi disable
adb shell svc data disable
result="$(adb shell am instrument -w com.tubeblock.app.debug.test/com.tubeblock.app.BrowserInstrumentation)"
printf '%s\n' "$result"
grep -q 'PASS:' <<< "$result"
