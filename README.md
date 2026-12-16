<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="76" height="76" alt="MiTV Logo" />

# 小米桌面 · MiTV

<p align="center">
  <strong>给小米电视的一块干净桌面 · 无广告 / 无推荐流</strong>
</p>

<p align="center">
  <a href="https://github.com/chshch1/TV-Launcher/releases/latest">
    <img src="https://img.shields.io/github/v/release/chshch1/TV-Launcher?label=Release&color=006874&logo=github&style=flat" alt="Release" />
  </a>
  <a href="https://developer.android.com">
    <img src="https://img.shields.io/badge/Platform-Android%20TV-3DDC84?style=flat&logo=android" alt="Android TV" />
  </a>
  <a href="https://kotlinlang.org">
    <img src="https://img.shields.io/badge/Kotlin-2.2.10-7F52FF?style=flat&logo=kotlin" alt="Kotlin" />
  </a>
  <a href="https://github.com/chshch1/TV-Launcher/blob/main/LICENSE">
    <img src="https://img.shields.io/badge/License-MIT-E91E63?style=flat" alt="License" />
  </a>
</p>

</div>

---

## 📖 项目简介

**小米桌面（MiTV）** 是参照 Apple TV 做的 Android TV 桌面，只针对 **小米电视 4 / 4A / 4X / 3S** 与 **小米盒子 4** 做了适配。解决的是开机就是广告和推荐流、想看的 App 要翻好几层的问题。开机自动进入，没有广告，没有推荐，只有你的 App、壁纸和屏保。

- **Kotlin + Jetpack Compose**，单模块单 APK；minSdk 23、targetSdk 34，只打 32 位 ARM（armeabi-v7a），2 MB 出头。
- **小米专用瘦身版**：其他厂商的系统适配、`lite/` 旧界面模块、守护版（无障碍接管）、航拍影片、儿童 / 长辈模式、家长密码全部删除，包体 2.2 MB。
- **一个安装包**：没有 `standard` / `guard` 两个变体，包名 `com.csc.mitv`，产物 `TVLauncher_v<版本>_release.apk`，应用内更新直接读本仓库的 Release。

---

## ✨ 功能

### 桌面

- **首页**：常用的 App 放在屏幕下方的玻璃底板上，往下是全部 App；「应用中心」「米家」这类被藏起来的系统 App 也能显示。
- **整理**：长按 OK 键（或菜单键）移动、放进文件夹、隐藏、卸载，或设成「开机时打开」。HDMI 信号源可选设备类型、换图标、在手机上起名字。
- **控制中心**：在第一排按上键到右上角打开，有信号源、网络、设置、音量、亮度和个性化。

### 壁纸与屏保

- **壁纸**：必应每日精选、手机扫码传的照片和视频。
- **屏保**：照片、时钟，或从手机添加的本地视频。
- **个性化**：每排 4 / 5 / 6 个 App，单排或双排、时钟大小和位置、App 名称、焦点样式、按键声音（默认「电视」）。
- **排列随包带走**：`assets/layout.json` 可把一套排好的顺序、文件夹、隐藏项和改过的名字内置进去，全新安装直接就是这个样子；在电视上打开 `http://<电视IP>:8790/api/layout/export` 可取回当前这套。

### 手机端整理

- **局域网设置页**：扫电视上的二维码，手机上就是和电视一样的图标网格，拖动排序、改名、换图标、放进文件夹或隐藏。
- **图标库**：常用 App 直接用作好的 16:9 磁贴图，一个 App 可以有好几张，在手机上点开挑。

---

## 🏗️ 目录结构

```text
TV-Launcher/
├── app/                              Android 应用模块（唯一模块）
│   ├── src/main/java/com/csc/mitv/
│   │   ├── MainActivity.kt           入口，全屏按 960×540dp 画布统一缩放
│   │   ├── apps/                     App 列表、排序、图标库、隐藏与文件夹
│   │   ├── ui/                       首页、控制中心、屏保、设置、主题与动效
│   │   ├── wallpaper/                必应壁纸、本地照片 / 视频、手机设置页服务
│   │   ├── weather/                  固定沧州的天气（Open-Meteo）
│   │   ├── system/                   小米机型判定、系统设置、诊断日志
│   │   ├── settings/                 个性化项的持久化
│   │   └── update/                   读取本仓库 Release 的更新与安装
│   ├── src/main/assets/              devices.json、手机设置页 web/index.html
│   └── src/main/res/                 图标、按键音、字符串（中 / 英）
└── .github/workflows/
    └── build-release.yml             打 tag 构建 / 发布 Release
```

---

## 🛠️ 技术栈

| 模块 | 方案 |
| :--- | :--- |
| 语言 | Kotlin 2.2.10，AGP 8.12.0 |
| 界面 | Jetpack Compose 1.9.5（BOM 2025.11.01，最后一个支持 Android 5.0 的版本），按 960×540dp 画布缩放 |
| 视频 | Media3 ExoPlayer 1.8.1（屏保与视频壁纸） |
| 手机设置页 | NanoHTTPD 2.3.1 局域网服务 + ZXing 3.5.3 二维码 |
| 天气 | Open-Meteo，位置固定沧州（38.3112, 116.8533） |
| 包体优化 | R8 + 资源压缩、去 core library desugaring、用系统字体（不再打包 Inter）、只留中英两套字符串 |
| 平台 | minSdk 23 / targetSdk 34 / compileSdk 36，armeabi-v7a，Android TV 与电视盒子 |
| 签名 | `CN=MiTV Release, O=CSC, C=CN`，SHA-256 `b0dd437d569369b6fdbb21ca7457fc2ce4f7eecaeb34a1b91af5b75a18061bc5` |
| CI | `build-release.yml`（构建 / Release APK） |

---

## 🚀 构建与运行

需要 JDK 17、Android SDK 36。

```bash
# 本机出包（release 需配置签名，否则回退到本机 debug 密钥）
./gradlew assembleRelease

# 产物
app/build/outputs/apk/release/MiTV.apk
```

正式包走 GitHub Actions：给 `main` 打 `v*` tag 即触发构建，APK 以 `TVLauncher_v<版本>_release.apk` 挂到 Release；应用内的「有新版本」读的就是本仓库的 `releases/latest`。项目约定见 [AGENTS.md](AGENTS.md)。

---

## 📥 安装

不用 root，不动系统应用，随时能还原。电脑和电视连同一个网络。

**1. 打开电视的 ADB 调试**：设置 → 关于 → 连续按「产品型号 / 产品类型」进入开发者模式，再到 设置 → 账号与安全，打开「ADB 调试」和「安装未知来源的应用」。电视 IP 在「设置 → 网络 → 已连接的网络」。

**2. 安装**

```bash
adb connect 192.168.1.20:5555
adb install -r TVLauncher_v0.1.0_release.apk
adb shell pm grant com.csc.mitv android.permission.WRITE_SECURE_SETTINGS
adb shell appops set com.csc.mitv SYSTEM_ALERT_WINDOW allow
adb shell appops set com.csc.mitv REQUEST_INSTALL_PACKAGES allow
adb shell am start -n com.csc.mitv/.MainActivity
adb shell cmd package compile -m speed -f com.csc.mitv
```

最后一条让桌面更流畅：等界面出来、过 5 秒再运行，要几十秒。

**3. 设成桌面**：按主页键，系统问「使用哪个应用」时选「小米桌面」再选「始终」。若固件把主页键锁在自带桌面上，先在电视设置里停用自带桌面，或

```bash
adb shell cmd role add-role-holder --user 0 android.app.role.HOME com.csc.mitv
```

还原：`adb shell cmd role remove-role-holder --user 0 android.app.role.HOME com.csc.mitv`，再用 `adb shell pm enable <自带桌面包名>` 把自带桌面重新启用。

升级同理：重新 `adb install -r` 一次，设置都保留；也可以在控制中心点「有新版本」直接装。

从 `0.1.6`（versionCode 7）换过来要注意：版本号已从头计数，`0.1.0` 的 versionCode 是 1，`adb install -r` 会报 `INSTALL_FAILED_VERSION_DOWNGRADE`。先卸载再装（设置会丢），或者加 `-d` 强行降级（不保证后续能正常升级）：

```bash
adb uninstall com.csc.mitv
```

---

## 📺 支持的机型

| 机型 | 系统 | 情况 |
| :--- | :--- | :--- |
| 小米电视 4（MiTV4-ANSM0 / MiTV4_ANSM0）、4A（MiTV4A） | Android 6 | ✅ |
| 小米电视 4X、3S | Android 6 | ✅ 与 4 / 4A 同一套信号源编号规则 |
| 小米盒子 4 | Android 6 | ✅ 盒子没有信号源映射，用框架默认 |

**只支持上面这五款。** 小米 2S、2、3、5、6、大师、OLED 以及 Redmi 电视等机型都已从机型表和代码里去掉，装上也只会是未验证的状态。Android 4.x 本来就装不了（界面框架要 5.0）。

---

## ⚠️ 免责声明

本项目与小米、Apple 公司无关，只换桌面、不改系统。**如果电视的自带桌面已被停用，装坏后可能没有可用桌面**，请先确认能按上面的命令把自带桌面重新启用再动手。开机广告是固件播的，去不掉。

## 📄 许可证

[MIT](LICENSE)。界面用系统字体。系统 App 的图标来自 [Material Symbols](https://github.com/google/material-design-icons)（Apache 2.0）。天气数据来自 [Open-Meteo](https://open-meteo.com)。

本项目基于 [pengchujin/aerial-tv](https://github.com/pengchujin/aerial-tv)（MIT）。

## 🔗 关联仓库

- [Csc-TV](https://github.com/chshch1/Csc-TV)：IPTV 播放列表、EPG 节目单与频道台标仓库。
- [TV-Store](https://github.com/chshch1/TV-Store)：同作者的 Android TV 侧载工具。
- [Csc-Bus](https://github.com/chshch1/Csc-Bus)：同作者的 Android 实时公交应用。