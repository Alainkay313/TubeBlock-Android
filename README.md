<p align="center"><img src="docs/icon.svg" width="88" alt=""></p>
<h1 align="center">TubeBlock</h1>
<p align="center">A focused YouTube browser for Android with offline MP4 and background audio.</p>
<p align="center">
  <a href="https://github.com/Alainkay313/TubeBlock-Android/actions/workflows/android.yml"><img alt="Android CI" src="https://github.com/Alainkay313/TubeBlock-Android/actions/workflows/android.yml/badge.svg"></a>
  <br>
  Android 8+ · Java 17 · English / فارسی · <a href="LICENSE">GPL-3.0-or-later</a>
</p>

[راهنمای فارسی](docs/FA.md) · [Build and test](#build-and-test) · [Change log](CHANGELOG.md) · [Verification](QA_RESULTS.md) · [Roadmap](PROJECT_HANDOFF.md)

## What it does

Use the blue **Tools** button to browse, save a recording, switch to background audio or enter picture-in-picture. Filtering applies to pages inside TubeBlock. It does not control other apps or change the official YouTube app.

| To do this | In TubeBlock |
| --- | --- |
| Save an MP4 | Open a supported video, choose **Tools → Download MP4**, select up to 360p or 720p, then create a file in a local folder. |
| Watch offline | Choose **Downloads → Play saved MP4**. A separate player opens the file. If the start page fails, **Open Downloads** is available on the error screen. |
| Listen offline | Choose a saved MP4 and **Listen with screen off**. Choose 0.75×, 1×, 1.25×, 1.5×, 1.75× or 2×. This preference leaves the file unchanged. |
| Listen online | Choose **Listen in background**. Use the notification or audio controls to pause, seek or return to the video. Online audio still needs a connection. |
| Tidy the list | **Remove from history** forgets the saved link. The MP4 stays in the folder you chose. |

Automatic background audio is enabled by default and can be turned off in **Audio options**. Switching apps or locking the device can transfer a playing video to the native audio service. Playback and notification behavior may vary with Android power settings.

## Privacy and limits

The WebView loads YouTube and supported consent pages. It can keep first-party site data. Third-party cookies are disabled. A tapped external HTTPS link prompts before leaving the browser. The app has no analytics service. Local history can contain titles and document references. The Android backup rules allow only audio options.

The downloader expects H.264 video with AAC sound and a new, empty, seekable local document. Leave roughly twice the final size free. There is one transfer at a time, a 2 GiB limit per input stream and a two-hour timeout. Interrupted transfers restart from the beginning. Check the destination for a partial file after an interruption. History lists up to 50 completed saves.

WebView sign-in, filtering and online playback depend on the site and installed Android WebView.

Only save media you own or have permission to download. [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) resolves supported public recordings. Live, restricted or incompatible videos can fail, and site changes can break extraction. This independent project has no affiliation with YouTube, Google or NewPipe.

## Build and test

Use JDK 17, the Android SDK with platform 35 and Build Tools 34.0.0, Python 3 and curl plus Node.js 22. Set `ANDROID_HOME` or open the repository in Android Studio. The wrapper pins Gradle 8.9.

```sh
python3 tools/test.py --fetch
./gradlew :app:assembleDebug :app:lintDebug :app:assembleRelease
```

On Windows use `python` and `.\gradlew.bat`. The first build needs network access to Google Maven, Maven Central and JitPack. The host tests check pinned inputs and run without a device. See [verification](QA_RESULTS.md) for emulator checks.

| Variant | Application ID | Output under `app/build/outputs/apk/` |
| --- | --- | --- |
| 1.6.0 debug | `com.tubeblock.app.debug` | `debug/app-debug.apk` |
| 1.6.0 release | `com.tubeblock.app` | `release/app-release-unsigned.apk` |

The debug app installs separately with its own data. An update to an existing release needs the original signing key. No production key or signed release APK is included.

[Contributing](CONTRIBUTING.md) · [Third-party notices](THIRD_PARTY.md) · [License](LICENSE)
