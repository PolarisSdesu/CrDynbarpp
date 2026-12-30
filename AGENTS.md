# AGENTS.md

Xposed module (libXposed API 102, entry `DynbarModule` in `com.polariss.crdynbarpp`, scope `com.android.systemui`) that enhances crDroid Dynamic Bar ("axdynamicbar"): hides media progress bars, iOS-style island motion/swipe/camera panel. Ships a Compose settings app (miuix UI).

## Commands

- Build: `gradlew.bat :app:assembleRelease` (or `assembleDebug`)
- All unit tests: `gradlew.bat :app:testDebugUnitTest`
- One class: `gradlew.bat :app:testDebugUnitTest --tests "com.polariss.crdynbarpp.MotionConfigTest"`
- No CI. Lint release checks are disabled. Unit tests are the only automated gate.

Toolchain: Gradle 9.7.1 (wrapper), AGP 9.5.3, Kotlin 2.5.0 with compose plugin, Java 17, compileSdk 37 / minSdk 34 / targetSdk 36. Versions are centralized in `gradle/libs.versions.toml`. Repos are declared only in `settings.gradle.kts` (`FAIL_ON_PROJECT_REPOS`); Aliyun mirrors are listed first on purpose — don't remove them. Configuration cache and build cache are enabled in `gradle.properties`.

## Architecture

Two halves share config defined in `Prefs.kt` (`DynbarConfig`, `MotionPreset`, pref group `crdynbar_pp`):

- **Settings app**: `MainActivity` + miuix Compose; writes libXposed RemotePreferences.
- **Hook side**: runs inside SystemUI's process. `META-INF/xposed/java_init.list` names the entry class; `scope.list` pins the scope. The interface and island card labels can use separate languages. Choose English, Simplified Chinese, Traditional Chinese, Japanese, Korean or the system default.

The module subscribes to RemotePreferences and applies config changes live (no SystemUI restart).

Hooking rules the code depends on:

- Hooked classes are R8-obfuscated ROM classes resolved by string names — constants live in `DynbarModule`'s companion and each hook object. Synthetic lambdas are disambiguated via `$r8$classId` branch IDs (e.g. only branch 2 of `AxDynamicBarIslandKt$$ExternalSyntheticLambda0` is IslandPill). These names/branch IDs break on ROM updates; re-derive them from a new ROM dump.
- Every hook must fail soft: wrap in `runCatching`, log a WARN, and self-disable after failure (`AtomicBoolean` pattern) so SystemUI never crashes because of this module.
- `MotionHook` snapshots stock animation params on first apply so toggling off restores stock behavior immediately. Only config changes passing `requiresMotionUpdate` trigger a re-apply — independent hooks (progress hiding, swipe) never rebuild springs.

## Testing

Unit tests are pure JVM (JUnit 4, no Robolectric, no device). Android types are faked via `java.lang.reflect.Proxy` (`MotionConfigTest`); gesture/animation logic is extracted into pure functions (`IslandSwipe.preparationScale`, `PillMotion.panelFade`, `CompactSwipe.settleWidth`) precisely so tests can call them directly. Keep new decision logic in such pure JVM functions instead of inline in hooks.

## Reference material

`ota-analysis/analysis.md` (Chinese) is static analysis of a MIUI SystemUI island plugin — swipe thresholds, direction mapping, and fade curves used as the behavioral reference for the iOS-style motion. Consult it before changing swipe thresholds or easing curves.

## Gotchas

- Release builds use R8 and sign with alias `key0` via local `$GRADLE_USER_HOME/crdynbarpp/signing.properties`. Without that file the APK is unsigned. Keep signing credentials outside Git.
- Update user-facing strings in all five locale resource sets.
- Hook-side logs use tag `CrDynbar++`; filter logcat with it when verifying hooks on a device.
