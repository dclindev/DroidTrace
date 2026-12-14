# DroidTrace

<p align="center"><img src="docs/icon.png" width="120" alt="DroidTrace icon" /></p>

给 Root 设备用的一键日志抓取工具：**Logcat / Dmesg / 系统快照 / 操作录屏 → 打包 ZIP → 系统分享**。

UI 基于 [Miuix](https://compose-miuix-ui.github.io/miuix/zh_CN/guide/getting-started)（MIUI / HyperOS 风格 Compose 组件库）。

| 首页 | 记录 | 设置 |
| --- | --- | --- |
| ![首页](docs/screenshots/home.png) | ![记录](docs/screenshots/history.png) | ![设置](docs/screenshots/settings.png) |

## 功能

- **一键抓取**：开始后自动持续收集日志，期间可以切到目标应用复现 Bug。
- **Logcat 全缓冲区**：`logcat -b all -v threadtime` 持续写入，启动时自动尝试扩大 ring buffer 到 16 MB。
- **Dmesg 内核日志**：`dmesg -w` 实时记录 + 结束时完整快照（需要 Root）。
- **完整 Dumpsys**：所有系统服务状态（文件较大，可关闭）。
- **系统快照**：getprop / ps / top / df / mount / `/proc` / ip / settings / SELinux 等。
- **崩溃现场**：复制 `/data/anr`、`/data/tombstones`、`/sys/fs/pstore`，可选 `/data/system/dropbox`（需要 Root）。
- **操作录屏**：MediaProjection + MediaRecorder，H.264 MP4，和日志一起打包；可选麦克风录音。
- **LSPosed 录屏增强**：同一 APK 内置 Xposed 模块，可对指定应用清除 `FLAG_SECURE` / `SurfaceView.setSecure`，避免安全层导致录屏黑屏。
- **ZIP 打包与分享**：生成 `DroidTrace_yyyyMMdd_HHmmss.zip`，通过 FileProvider 调起系统分享。
- **历史记录**：查看、分享、删除历史日志包。
- **GlassNavigationBar 底栏**：Miuix 0.9.5 的悬浮玻璃导航栏，带背景模糊采样、选中指示器和滑动切换。
- **无 Root 降级**：没有 Root 时仍可录屏 + 采集应用可见日志，UI 会提示采集能力受限。

## 使用

1. 安装 APK，打开 DroidTrace。
2. 按需勾选采集内容；首次启动会检测 Root（Magisk / KernelSU 请在弹窗中授权）。
3. 点击「开始抓取」，允许屏幕录制（可选通知、麦克风权限）。
4. 切换到目标应用复现问题。
5. 下拉通知栏，点击「停止并打包」。
6. 回到 DroidTrace 的「记录」页，点击「分享」发送 ZIP。

ZIP 结构：

```
DroidTrace_YYYYMMDD_HHmmss.zip
├── summary.txt                 # 设备信息、采集选项、时长、文件清单
├── meta/
│   ├── device.json             # Build / 电池 / 内存 / 存储信息
│   ├── options.json
│   └── session.json
├── logs/
│   ├── logcat.txt              # 会话期间持续日志
│   ├── logcat_presession.txt   # 开始前的缓冲区（崩溃前日志）
│   ├── logcat_final.txt
│   ├── dmesg_live.txt
│   ├── dmesg.txt
│   └── dumpsys.txt
├── system/                     # getprop/ps/top/proc/settings/网络等快照
├── crash/                      # anr / tombstones / pstore / dropbox
└── screen/
    └── recording.mp4
```

## LSPosed 录屏增强（可选）

DroidTrace 同时是一个 LSPosed 模块，适合录制设置了 `FLAG_SECURE` 的应用：

1. 设备已安装 LSPosed（Magisk / KernelSU 模块）。
2. 打开 LSPosed 管理器 → 模块 → 启用 **DroidTrace**。
3. 在「作用域」中勾选需要录屏的目标应用（不要全选；银行、支付、DRM 类应用请谨慎）。
4. 强制停止目标应用后重新打开，再用 DroidTrace 开始录屏。

模块入口：`com.rainy.droittrace.xposed.SecureFlagModule`，`assets/xposed_init` 已打包进 APK。

**边界**：Hook 只能清除应用层窗口/`SurfaceView` 安全标记；Widevine 等硬件 DRM、系统级安全 Surface、带反录屏检测的应用仍可能黑屏。请只对你拥有或获授权测试的应用使用。

## 构建

环境：JDK 17、Android SDK（platform 37.0 / build-tools 36）、Gradle 9.3.1。

```bash
export JAVA_HOME="C:/Users/RainySpring/.jdks/jdk-17.0.20.1+1"
export ANDROID_HOME="C:/Users/RainySpring/AppData/Local/Android/Sdk"
./gradlew assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`（仓库内已放置可直接安装的 `dist/DroidTrace-1.2.0.apk`）

## 已知限制

- 无 Root 时：logcat 只能看到本应用可见日志，`dmesg` / ANR / Tombstone / 完整 dumpsys 能力受限。
- 部分厂商 ROM 会额外限制 `su`、`dmesg` 或 `/data/anr` 的访问，以实际 Root 管理器授权结果为准。
- 屏幕录制每次开始都需要系统录屏授权；Android 14+ 的单次授权模型要求每次重新确认。
- LSPosed 增强无法突破硬件 DRM（Widevine L1 等）和系统级安全 Surface。
- ZIP 只保存在应用内部存储，通过系统分享面板导出；卸载应用会删除历史日志包。

## 调试

```bash
# 指定启动页（0=抓取 1=记录 2=设置），便于 adb 截图/自动化
adb shell am start -n com.rainy.droittrace/.MainActivity --ei tab 1
```

## 技术栈

- Kotlin Multiplatform (Android target) + Compose Multiplatform 1.13.0
- Miuix 0.9.5-rc06（`miuix-ui` / `miuix-preference` / `miuix-glass` / `miuix-blur`）
- AGP 9.1.0 / Gradle 9.3.1 / compileSdk 37.0 / minSdk 33 / targetSdk 36
- LSPosed 模块：Xposed API 82（compileOnly，运行时由 LSPosed 提供）

> Miuix 0.9.5 的 `miuix-blur` 要求 minSdk 33，因此本版本最低支持 Android 13。AGP 9 的 KMP 兼容开关为 `android.newDsl=false` 与 `android.builtInKotlin=false`，用于保留当前单模块 KMP 结构。

## 隐私提示

日志包可能包含设备标识、应用列表、网络信息、通知内容、录屏画面等敏感数据。分享前请自行确认接收方与内容范围。
