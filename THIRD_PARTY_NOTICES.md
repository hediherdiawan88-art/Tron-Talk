# Third-party notices / Pemberitahuan pihak ketiga

The [PolyForm Noncommercial 1.0.0](LICENSE) license applies prospectively to original TRON TALK code and documentation to the extent Hedi Herdiawan holds rights in them. Prior lawful MIT grants remain valid. It does not replace third-party licenses or transfer trademark rights. No third-party source reviewed in [REFERENCE_AUDIT.md](docs/REFERENCE_AUDIT.md) was imported.

## Bundled fonts (SIL Open Font License 1.1)

Font names, copyright and versions below are identified from the TTF name tables in `app/src/main/res/font/`.

| File | Attribution | License |
|---|---|---|
| `inter.ttf` (4.001) | Copyright 2016 The Inter Project Authors | [Inter OFL](app/src/main/assets/licenses/inter-OFL.txt) – [upstream](https://github.com/rsms/inter/blob/master/LICENSE.txt) |
| `jetbrains_mono.ttf` (2.211) | Copyright 2020 The JetBrains Mono Project Authors | [JetBrains Mono OFL](app/src/main/assets/licenses/jetbrainsmono-OFL.txt) – [upstream](https://github.com/JetBrains/JetBrainsMono) |
| `chakra_petch.ttf` (1.000) | Copyright 2018 The Chakra Petch Project Authors | [Chakra Petch OFL](app/src/main/assets/licenses/chakrapetch-OFL.txt) – [upstream](https://github.com/cadsondemak/Chakra-Petch/blob/master/OFL.txt) |

The original binaries and full OFL notices are retained. Redistributions containing these fonts must preserve their respective licenses; the TRON TALK noncommercial restriction is not applied to the font licenses themselves.

## Build tools and dependencies

This list identifies principal components, not a complete binary distribution manifest. Current versions are pinned in `gradle/libs.versions.toml`, `app/build.gradle.kts` and `server/package-lock.json`. License and notices belonging to any direct or transitive component remain in effect. Libraries must not be represented as relicensed by TRON TALK.

| Component | Upstream license or terms |
|---|---|
| Gradle Wrapper JAR and Gradle | The imported wrapper contains its own META-INF/LICENSE (Apache License 2.0); [Gradle](https://github.com/gradle/gradle/blob/master/LICENSE) |
| AndroidX libraries (including CameraX, Jetpack Compose/Material3, Lifecycle and DataStore) | [AndroidX](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt) – Apache License 2.0 |
| Kotlin and kotlinx.coroutines | [Kotlin](https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt), [coroutines](https://github.com/Kotlin/kotlinx.coroutines/blob/master/LICENSE.txt) – Apache License 2.0 |
| Coil | [Coil](https://github.com/coil-kt/coil/blob/main/LICENSE.txt) – Apache License 2.0 |
| OkHttp | [OkHttp](https://github.com/square/okhttp/blob/master/LICENSE.txt) – Apache License 2.0 |
| ZXing | [ZXing](https://github.com/zxing/zxing/blob/master/LICENSE) – Apache License 2.0 |
| Google Play Services Nearby Connections SDK (optional invitation transport) | [Google developer documentation](https://developers.google.com/nearby/connections/overview), applicable Google SDK/Service terms and embedded third-party notices. Do not assume the entire SDK is Apache/MIT. |
| Test dependencies (JUnit, Robolectric, org.json and AndroidX testing libraries) | Their upstream component-specific licenses apply; test-only dependencies are not a license grant from this project. |
| `ws` 8.18.3 (Node relay) | [ws](https://github.com/websockets/ws/blob/8.18.3/LICENSE) – MIT |

Before distributing a release APK, collect the resolved runtime dependency list and verify/include applicable notices and complete license text for its contents, including transitive Google Play Services libraries. Google's [open-source notices guide](https://developers.google.com/android/guides/opensource) describes tooling for this. Before redistributing a packaged relay, similarly preserve its dependencies' notices. This file alone does not certify that a complete APK notice/provenance audit has been finished.

## Visual assets

- `docs/screenshots/tron-talk-radio.jpg` was supplied by the project owner as documentation. Visually reviewed: offline/standby UI, with no visible invitation QR, SSID, passwords, IP address, or live location. It depicts the older UI. Do not replace it with a screenshot of an active private session.
- The original project imported `app/src/main/res/drawable/ic_trontalk_fg.jpg`, `img_chassis_texture.jpg`, `img_mesh_banner.jpg` and launcher/mipmap graphics from AI Studio. These have been preserved unchanged; independent provenance or rights verification for them has not been completed. Confirm they are owned/cleared for public redistribution or replace them with demonstrably cleared original artwork before making a public source/APK release. The root software license is not a grant for unknown third-party artwork.
- TRON TALK artwork, project identity and any third-party trademarks remain subject to their owners' rights. No affiliation with radio manufacturers, Android/Google or referenced projects is implied.
