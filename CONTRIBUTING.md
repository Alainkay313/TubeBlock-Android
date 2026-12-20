# Contributing to TubeBlock

Open one focused pull request against `main`. Describe the user-visible change, include a regression test, and update both English and Persian labels. Run the [build and host checks](README.md#build-and-test) before submitting.

For a bug report include the app version, Android API, steps, expected behavior and actual result. Mention the WebView version for browser problems. Remove URLs, media titles, cookies, file paths and account details from reports. Do not post secrets or exploit details publicly.

## Build paths

Gradle builds debug and unsigned release variants. The optional standalone build uses Bash, JDK 17, Python 3, curl, zip/unzip and Node.js, Android platform 35 and Build Tools 35. Run `python3 tools/dependencies.py --fetch` first. The standalone script runs the same host tests before signing.

For local signing set `TUBEBLOCK_BUILD_TOOLS`, `TUBEBLOCK_ANDROID_JAR`, `TUBEBLOCK_KEYSTORE`, `TUBEBLOCK_STORE_PASSWORD` and `TUBEBLOCK_KEY_PASSWORD` outside Git and run `bash tools/build-apk.sh`. The default alias is `tubeblock`. Override it with `TUBEBLOCK_KEY_ALIAS`. Keep signing material private.

Use `python3 tools/sources.py` to fetch verified source snapshots for the runtime libraries. See [third-party notices](THIRD_PARTY.md) for versions and licenses. Generated files stay out of Git.
