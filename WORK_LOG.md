# Work log

## 2026-12-20 · 1.6.0

- Reviewed the Android manifest, build scripts, browser, download history and audio handoff, media pipeline, dependencies and test coverage.
- Added offline navigation and history controls, tightened browser boundaries and improved audio speed and handoff. Replaced the startup sequence with a short app logo.
- Separated debug installs, pinned the Gradle distribution checksum and added host, build, lint and emulator jobs. Source archives for dependencies can be reproduced by checksum.
- Local host tests, debug and unsigned release builds, test APK compilation, debug signature and alignment passed. Lint reported 11 warnings and no errors. See [QA results](QA_RESULTS.md).
- Public source repository [Alainkay313/TubeBlock-Android](https://github.com/Alainkay313/TubeBlock-Android). No production-signed APK or store deployment. Live media and physical-device behavior remain unverified.
- CI follow-up. The initial runner lacked sdkmanager on PATH. Use its preinstalled API 35 and Build Tools 34.0.0 and expose the SDK tool directories explicitly.
- The offline emulator check timed out waiting for a WebView error. Check the active network before initial navigation and preserve the retry URL. The emulator now shuts off Wi-Fi and data and verifies disconnection. Added five boundary checks for the AAC preroll fix shared with Nella.
- [Android CI at 90d4d86](https://github.com/Alainkay313/TubeBlock-Android/actions/runs/50696925949) passed on 20 December 2026. The offline panel, Downloads and Retry controls, WebView access settings and the floating tools panel passed on a disconnected emulator.
- Published source on main. The reviewed Git tree excludes private media, font files, signing material, local metadata and APKs. The debug and unsigned release builds passed local package checks again after the fixes.
