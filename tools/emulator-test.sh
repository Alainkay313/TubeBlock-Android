#!/usr/bin/env bash
# Use a disposable API 35 emulator, never a personal device.
set -euo pipefail
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 ]]; then
  echo 'An Android emulator is required.' >&2
  exit 1
fi
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# Keep the browser offline before it starts. Restore connectivity on exit.
original="$(adb shell cmd connectivity airplane-mode | tr -d '\r')"
if [[ "$original" != *enabled* ]]; then
  trap 'adb shell cmd connectivity airplane-mode disable' EXIT
  adb shell cmd connectivity airplane-mode enable
fi
result="$(adb shell am instrument -w com.tubeblock.app.debug.test/com.tubeblock.app.BrowserInstrumentation)"
printf '%s\n' "$result"
grep -q 'PASS:' <<< "$result"
