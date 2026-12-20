# TubeBlock maintenance notes

The 1.6.0 source is public on [GitHub](https://github.com/Alainkay313/TubeBlock-Android). The [work log](WORK_LOG.md) and [QA results](QA_RESULTS.md) record what changed and what was checked. No production signing or store deployment took place.

## Where to start

`MainActivity` and `BrowserPolicy` handle navigation. Keep script injection scoped to supported pages. `AudioController` negotiates the handoff to `AudioPlaybackService`, which owns playback and audio focus. `DownloadService` validates media before exporting a document. `DownloadStore` keeps links to user-owned files.

## Ideas to evaluate with listeners

| Idea | User benefit | First acceptance check |
| --- | --- | --- |
| Travel check | Identify files that were moved, deleted or stored with an online provider before a trip. | In airplane mode, report which items open locally. Never delete an unavailable file automatically. |
| Private resume points | Continue long recordings after closing the app. | Save only local positions, let users turn the feature off, and erase the position when its history entry is removed. |
| A sleep timer | Stop an offline listening session without using the screen. | At expiry, pause the current session, release audio focus and keep the saved MP4 unchanged. |

These are proposals for later releases. Prioritize real-device audio focus, switching Bluetooth outputs and browser-to-native handoff tests before expanding playback features.
