# TubeBlock 1.6.0 verification

## Local checks, 20 December 2026

| Check | Outcome |
| --- | --- |
| Host regression tests | 3,339 checks passed. 3,071 URL and package checks, 74 transfer, 66 failure and transport and 128 playback and navigation checks. |
| Rhino compatibility | The interpreter passed with JavaBeans, JSR-223, dynamic linking and the JavaScript optimizer hidden from its class loader. |
| JavaScript | The filter, playback and launch suites passed in simulated environments. |
| Android build | JDK 17 and Gradle 8.9 produced a separate debug APK, a test APK and a shrunk, unsigned release APK. |
| Android lint | 0 errors, 11 warnings. Remaining findings include picture-in-picture transitions, text formatting, storage estimates and synchronous preference commits. |
| Debug package | Android Build Tools verified signing and alignment. Minimum API 26, target API 35. |

Reproduce the checks with the [build instructions](README.md#build-and-test). Debug signing proves package integrity only. Production signing and distribution are outside the workflow.

## Android 15 emulator results

[Android CI at 90d4d86](https://github.com/Alainkay313/TubeBlock-Android/actions/runs/50696925949) passed on 20 December 2026. The offline panel, Downloads and Retry controls, WebView access settings and the floating tools panel passed on a disconnected emulator.

The browser instrumentation runs on an offline API 35 emulator. It checks that the error panel exposes Downloads and Retry, that WebView permissions are restricted and that the tools panel opens and closes. With a disposable emulator, run `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest` followed by `bash tools/emulator-test.sh`. See [Android CI](https://github.com/Alainkay313/TubeBlock-Android/actions/workflows/android.yml) for the results of each commit.

## Device checks still needed

1. With an authorized recording, verify browser playback, background handoff, audio focus, headset removal and return to video.
2. Save a local MP4, switch to airplane mode and test playback, all six audio speeds and removing the history link.
3. Check the tools panel in portrait and landscape, with the keyboard, in Persian and in picture-in-picture.
4. Verify cancellation, a full destination, a read-only document provider and an interrupted export.

No physical device results or successful live YouTube transfers are claimed here.
