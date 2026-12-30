<p align="center"><img src="docs/icon.png" width="96" alt="CrDynbar++"></p>

# CrDynbar++

[![License: MIT](https://img.shields.io/badge/license-MIT-yellow.svg)](LICENSE)
![Android](https://img.shields.io/badge/Android-14%2B-3DDC84?logo=android&logoColor=white)
![libXposed](https://img.shields.io/badge/libXposed-API%20102-3F51B5)
![Target](https://img.shields.io/badge/target-crDroid%20Dynamic%20Bar-6E56CF)

English | [简体中文](README.zh-CN.md)

**CrDynbar++** is an Xposed module for the crDroid Dynamic Bar (`com.android.systemui.axdynamicbar`). It adjusts the status-bar island, lock-screen island and expanded cards inside the SystemUI process, and ships a miuix-based Compose settings app. Configuration changes apply live — no SystemUI restart required.

## Features

- **Progress hiding**: swipe left/right on the collapsed island to switch events, and hide the media progress bar on the status-bar and lock-screen islands independently.
- **Gestures**: Press feedback is available on the compact island. Swipe expanded cards sideways to dismiss them or up to collapse the panel. Once the swipe-up passes 50 dp, releasing collapses the panel back into the island.
- **Media card**: always shows playback progress, with seek-by-drag, artwork flip and a dynamic gradient sampled from the album art.
- **Audio spectrum**: the compact island and expanded player display four frequency bands from the active media session. Pausing freezes the last frame across collapse and expansion.
- **Island motion**: iOS-style continuous morphing, camera fusion and content fades, with animation presets and custom spring parameters.
- **Pill icons**: detects dark notification icons in the pill and fixes their tint so they stay visible on the black island.

The interface and island card labels can use separate languages. Choose English, Simplified Chinese, Traditional Chinese, Japanese, Korean or the system default.

The module subscribes to configuration changes through libXposed RemotePreferences, so settings sync in real time once connected.

## Requirements

- Android 14 or newer (minSdk 34).
- An Xposed framework supporting libXposed API 102 (e.g. LSPosed).
- A crDroid build with `com.android.systemui.axdynamicbar`.

The module resolves ROM classes and R8 synthetic branches by string name. These names can change on ROM updates and may require re-adaptation.

## Installation

The package is `com.polariss.crdynbarpp`. Disable the old module before enabling this version and configure it again.

1. Install the APK, enable CrDynbar++ in your Xposed manager and select System UI (`com.android.systemui`) as the scope.
2. Restart SystemUI or reboot so the framework loads the module. The restart button in the settings app requires root.
3. Open CrDynbar++ and adjust the settings. If you see "Saved locally · Not synced", check the module-framework connection.

## Building

Requires JDK 17, Android SDK Platform 37 and the bundled Gradle Wrapper. Dependency versions are centralized in `gradle/libs.versions.toml`.

```sh
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

Release builds use R8 and sign with alias `key0` when `$GRADLE_USER_HOME/crdynbarpp/signing.properties` exists. The default Gradle user home is `~/.gradle`. Set `storeFile` to the absolute keystore path and supply `storePassword` and `keyPassword` in that local file. Use forward slashes in Windows paths.

The signed APK is written to `app/build/outputs/apk/release/app-release.apk`. Without the local file, Gradle produces `app-release-unsigned.apk`. Updates require matching signatures.

## Source layout

- `app/src/main/java/com/polariss/crdynbarpp/` — settings app, remote preferences and SystemUI hooks. Entry point: `DynbarModule.kt`.
- `app/src/main/resources/META-INF/xposed/` — module entry, scope and API version declarations.
- `app/src/test/` — JVM unit tests. Gesture and UI behavior needs verification on a target ROM.
- `ota-analysis/` — reference notes from static analysis of a MIUI island plugin (swipe thresholds, direction mapping, fade curves).

## Troubleshooting

Hook-side logging uses the `CrDynbar++` tag. On failure each hook degrades gracefully and disables itself, so SystemUI never crashes because of this module:

```sh
adb logcat -s CrDynbar++ LSPosedFramework
```

## License

Original project code is licensed under the [MIT license](LICENSE).

The media output switch button uses Google's [Material Icons Cast](https://github.com/google/material-design-icons/blob/master/src/hardware/cast/materialicons/24px.svg), licensed under the [Apache License 2.0](LICENSES/Apache-2.0.txt).
