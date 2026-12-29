# CrDynbarpp

CrDynbarpp 是面向 crDroid Dynamic Bar 的 Xposed 模块。它在 SystemUI 中调整状态栏小岛、锁屏小岛及展开卡片的布局和交互，并提供基于 miuix 的设置界面。

## 功能

- 折叠态左右滑动切换事件，可分别隐藏状态栏和锁屏的媒体进度条。
- 展开卡片支持按压反馈、横滑清理和上滑折叠。上滑超过 50 dp 后松手，面板回到小岛。
- 媒体卡片始终显示播放进度，支持拖动定位、封面翻面和随封面取色的动态渐变。
- 支持简体中文、繁体中文、英语、日语和韩语，以及动画预设和自定义弹簧参数。远程配置连接后，设置可实时同步。

## 安装和适配

应用包名为 `com.polariss.crdynbarpp`。从旧版 Dynbar++ 迁移时，请先停用旧模块，再启用 CrDynbarpp 并重新配置。

需要 Android 14 或更高版本、支持 libXposed API 102 的框架，以及带有 `com.android.systemui.axdynamicbar` 的 crDroid 系统。模块依赖 ROM 中的类名和 R8 合成分支，升级 ROM 后可能需要重新适配。

1. 安装 APK，在 Xposed 管理器中启用 CrDynbarpp，作用域选择系统界面（`com.android.systemui`）。
2. 重启 SystemUI 或重启设备，让框架加载模块。设置页的重启按钮需要 Root 权限。
3. 打开 CrDynbarpp 调整设置。出现“仅本地保存 · 未同步”时，检查模块和框架的连接。

## 构建

使用 JDK 17、Android SDK Platform 37 和仓库内的 Gradle Wrapper。依赖版本集中在 `gradle/libs.versions.toml`。Windows 下将 `./gradlew` 换成 `.\gradlew.bat`。

```sh
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

安装包位于 `app/build/outputs/apk/release/app-release.apk`。当前 Release 启用 R8 并使用本地调试密钥签名，适合本地侧载。覆盖安装要求签名一致。

## 源码结构

- `app/src/main/java/com/polariss/crdynbarpp/` 包含设置页、远程配置和 SystemUI Hook。入口为 `DynbarModule.kt`。
- `app/src/main/resources/META-INF/xposed/` 声明模块入口、作用域和 API 版本。
- `app/src/test/` 包含 JVM 单元测试。手势和界面效果需要在目标 ROM 上验证。

排查加载问题时可使用 `adb logcat -s CrDynbarpp LSPosedFramework`。

## 许可证

项目原创代码采用 [MIT 许可证](LICENSE)。

媒体输出切换按钮使用 Google [Material Icons Cast](https://github.com/google/material-design-icons/blob/master/src/hardware/cast/materialicons/24px.svg)，采用 [Apache License 2.0](LICENSES/Apache-2.0.txt)。
