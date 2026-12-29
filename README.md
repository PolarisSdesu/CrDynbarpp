# Dynbar++

[![License: MIT](https://img.shields.io/badge/license-MIT-yellow.svg)](LICENSE)
![Android](https://img.shields.io/badge/Android-14%2B-3DDC84?logo=android&logoColor=white)
![libXposed](https://img.shields.io/badge/libXposed-API%20102-3F51B5)
![Target](https://img.shields.io/badge/target-crDroid%20Dynamic%20Bar-6E56CF)

English | [简体中文](README.zh-CN.md)

**Dynbar++** is an Xposed module for the crDroid Dynamic Bar (`com.android.systemui.axdynamicbar`). It adjusts the status-bar island, lock-screen island and expanded cards inside the SystemUI process, and ships a miuix-based Compose settings app. Configuration changes apply live — no SystemUI restart required.

> 中文说明见 [README.zh-CN.md](README.zh-CN.md)。

## Features

- **Progress hiding**: swipe left/right on the collapsed island to switch events, and hide the media progress bar on the status-bar and lock-screen islands independently.
- **Gestures**: expanded cards support press feedback, horizontal swipe dismissal and swipe-up collapse. Once the swipe-up passes 50 dp, releasing collapses the panel back into the island.
- **Media card**: always shows playback progress, with seek-by-drag, artwork flip and a dynamic gradient sampled from the album art.
- **Island motion**: iOS-style continuous morphing, camera fusion and content fades, with animation presets and custom spring parameters.
- **Pill icons**: detects dark notification icons in the pill and fixes their tint so they stay visible on the black island.

The module subscribes to configuration changes through libXposed RemotePreferences, so settings sync in real time once connected.

## Requirements

- Android 14 or newer (minSdk 34).
- An Xposed framework supporting libXposed API 102 (e.g. LSPosed).
- A crDroid build with `com.android.systemui.axdynamicbar`.

The module resolves ROM classes and R8 synthetic branches by string name. These names can change on ROM updates and may require re-adaptation.

## Installation

1. Install the APK, enable Dynbar++ in your Xposed manager and select System UI (`com.android.systemui`) as the scope.
2. Restart SystemUI or reboot so the framework loads the module. The restart button in the settings app requires root.
3. Open Dynbar++ and adjust the settings. If you see "Saved locally · Not synced", check the module-framework connection.

## Building

Requires JDK 17, Android SDK Platform 37 and the bundled Gradle Wrapper. Dependency versions are centralized in `gradle/libs.versions.toml`.

```sh
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`. Release builds enable R8 and are signed with a local debug key, suitable for local sideloading. Over-installing requires matching signatures.

## Source layout

- `app/src/main/java/com/polariss/dynbarpp/` — settings app, remote preferences and SystemUI hooks. Entry point: `DynbarModule.kt`.
- `app/src/main/resources/META-INF/xposed/` — module entry, scope and API version declarations.
- `app/src/test/` — JVM unit tests. Gesture and UI behavior needs verification on a target ROM.
- `ota-analysis/` — reference notes from static analysis of a MIUI island plugin (swipe thresholds, direction mapping, fade curves).

## Troubleshooting

Hook-side logging uses the `Dynbar++` tag. On failure each hook degrades gracefully and disables itself, so SystemUI never crashes because of this module:

```sh
adb logcat -s Dynbar++ LSPosedFramework
```

## License

Original project code is licensed under the [MIT license](LICENSE).

The media output switch button uses Google's [Material Icons Cast](https://github.com/google/material-design-icons/blob/master/src/hardware/cast/materialicons/24px.svg), licensed under the [Apache License 2.0](LICENSES/Apache-2.0.txt).
