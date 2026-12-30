<p align="center"><img src="docs/icon.png" width="96" alt="CrDynbar++"></p>

# CrDynbar++

[![License: MIT](https://img.shields.io/badge/license-MIT-yellow.svg)](LICENSE)
![Android](https://img.shields.io/badge/Android-14%2B-3DDC84?logo=android&logoColor=white)
![libXposed](https://img.shields.io/badge/libXposed-API%20102-3F51B5)
![Target](https://img.shields.io/badge/target-crDroid%20Dynamic%20Bar-6E56CF)

[English](README.md) | 简体中文

CrDynbar++ 是面向 crDroid Dynamic Bar（`com.android.systemui.axdynamicbar`）的 Xposed 模块。它在 SystemUI 进程内调整状态栏小岛、锁屏小岛及展开卡片的布局和交互，并提供基于 miuix 的设置界面，配置改动实时生效、无需重启 SystemUI。

## 功能

- **进度条隐藏**：折叠态左右滑动切换事件，可分别隐藏状态栏和锁屏小岛的媒体进度条。
- **手势**：折叠态小岛支持按压反馈，展开卡片支持横滑清理和上滑折叠。上滑超过 50 dp 后松手，面板回到小岛。
- **媒体卡片**：始终显示播放进度，支持拖动定位、封面翻面和随封面取色的动态渐变。
- **音频频谱**：折叠小岛和展开播放器显示当前媒体会话的四个频段。暂停后反复折叠、展开，频谱保持最后一帧。
- **小岛动效**：iOS 风格的连续形变、摄像头融合与内容淡入淡出，支持动画预设和自定义弹簧参数。
- **胶囊图标**：自动检测通知胶囊中的深色图标并修正着色，避免其在黑色小岛上不可见。

设置界面和灵动岛卡片文案可独立选择简体中文、繁体中文、英语、日语、韩语或跟随系统。

模块通过 libXposed RemotePreferences 订阅配置变化，连接后设置实时同步。

## 环境要求

- Android 14 或更高版本（minSdk 34）。
- 支持 libXposed API 102 的 Xposed 框架（如 LSPosed）。
- 带有 `com.android.systemui.axdynamicbar` 的 crDroid 系统。

模块通过字符串名称解析 ROM 中的类和 R8 合成分支，ROM 升级后这些名称可能变化，需要重新适配。

## 安装

应用包名为 `com.polariss.crdynbarpp`。请先停用旧模块，再启用新版并重新配置。

1. 安装 APK，在 Xposed 管理器中启用 CrDynbar++，作用域选择系统界面（`com.android.systemui`）。
2. 重启 SystemUI 或重启设备，让框架加载模块。设置页的重启按钮需要 Root 权限。
3. 打开 CrDynbar++ 调整设置。出现“仅本地保存 · 未同步”时，检查模块和框架的连接。

## 构建

使用 JDK 17、Android SDK Platform 37 和仓库内的 Gradle Wrapper。依赖版本集中在 `gradle/libs.versions.toml`。Windows 下将 `./gradlew` 换成 `.\gradlew.bat`。

```sh
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

Release 构建使用 R8。存在 `$GRADLE_USER_HOME/crdynbarpp/signing.properties` 时，Gradle 使用别名 `key0` 签名。Gradle 用户目录默认为 `~/.gradle`。在本地配置文件中填写密钥库绝对路径 `storeFile`、密钥库密码 `storePassword` 和私钥密码 `keyPassword`。Windows 路径请使用正斜杠。

签名后的 APK 位于 `app/build/outputs/apk/release/app-release.apk`。缺少本地配置时，Gradle 生成未签名的 `app-release-unsigned.apk`。覆盖安装要求签名一致。

## 源码结构

- `app/src/main/java/com/polariss/crdynbarpp/` — 设置页、远程配置和 SystemUI Hook，入口为 `DynbarModule.kt`。
- `app/src/main/resources/META-INF/xposed/` — 模块入口、作用域和 API 版本声明。
- `app/src/test/` — JVM 单元测试。手势和界面效果需要在目标 ROM 上验证。
- `ota-analysis/` — 对 MIUI 灵动岛插件静态分析的参考资料（滑动阈值、方向映射、淡入淡出曲线）。

## 排查

模块 Hook 侧日志使用 `CrDynbar++` 标签，失败时会自动降级并停用对应 Hook，不会导致 SystemUI 崩溃：

```sh
adb logcat -s CrDynbar++ LSPosedFramework
```

## 许可证

项目原创代码采用 [MIT 许可证](LICENSE)。

媒体输出切换按钮使用 Google [Material Icons Cast](https://github.com/google/material-design-icons/blob/master/src/hardware/cast/materialicons/24px.svg)，采用 [Apache License 2.0](LICENSES/Apache-2.0.txt)。
