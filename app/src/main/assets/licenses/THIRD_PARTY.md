# Third-party components

TubeBlock is GPL-3.0-or-later. The app uses these libraries. License texts are also packaged under assets/licenses/ in the APK; pinned build inputs and hashes are listed in tools/dependencies.json.

| Component | Version | License | Source |
|---|---|---|---|
| NewPipeExtractor | v0.26.5, commit f9e6bb808f82bf3e4dc1f2a29a16fd376931c8ef | GPL-3.0-or-later | https://github.com/TeamNewPipe/NewPipeExtractor |
| nanojson, TeamNewPipe fork | e9d656ddb49a412a5a0a5d5ef20ca7ef09549996 | Apache-2.0 | https://github.com/TeamNewPipe/nanojson |
| jsoup | 1.22.2 | MIT | https://github.com/jhy/jsoup |
| JSR-305 annotations | 3.0.2 | Apache-2.0 | https://github.com/findbugsproject/findbugs |
| Protocol Buffers Java lite | 4.35.1 | BSD-3-Clause | https://github.com/protocolbuffers/protobuf/tree/v35.1 |
| Mozilla Rhino | 1.8.1 | MPL-2.0 | https://github.com/mozilla/rhino/tree/Rhino1_8_1_Release |
| desugar_jdk_libs_nio | 2.1.5 | GPL-2.0 with Classpath Exception | https://github.com/google/desugar_jdk_libs |
| desugar_jdk_libs_configuration_nio | 2.1.5 | BSD-3-Clause | Original license included; https://r8.googlesource.com/r8/ |

To retrieve the matching source snapshots run `python3 tools/sources.py` from the project root. NewPipe extracts metadata; Android APIs manage foreground downloading, document storage and audio/video muxing. Rhino's optional JSR-223 engine artifact is not included. No affiliation with these projects or YouTube is implied.

The existing Gradle wrapper is Apache-2.0. SDK build tools are external prerequisites, not bundled in the APK/source archive.
