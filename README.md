<div align="center">

<img src="docs/brand/icon.png" width="96" alt="小米桌面图标">

# 小米桌面（MiTV）

**给小米 / Redmi 电视的一块干净桌面。**

参照 Apple TV 做的 Android TV 桌面：没有广告，没有推荐流，只有你的 App、壁纸和屏保。<br>
只保留小米 / Redmi 的适配，开机自动进入，待机不会被清理。

</div>

## 这一版做了什么

本仓库是 [pengchujin/aerial-tv](https://github.com/pengchujin/aerial-tv) 的小米专用精简版，改动只有删：

- **只留小米 / Redmi**：TCL、海信、创维、长虹、康佳、索尼、极米、当贝等品牌的系统适配类与机型表全部删除，`SystemState` / `Brightness` 改写为小米专用。
- **删掉 Lite 模块**（Android 4.x 的旧界面），只剩 `:app` 一个模块。
- **没有守护版**：无障碍接管、通知复活、同步适配器、开机自启接收器、`GuardSetup` 全部删除，也没有 `standard` / `guard` 两个构建变体，只有一个包。
- **没有航拍**：Apple 航拍影片的串流、屏保、桌面影片壁纸、缓存与相关设置在代码里整套删除；屏保只剩照片、时钟、本地视频三种，壁纸只剩必应、内置图、自己传的照片和视频。
- **不保留峰米**（FengOS / 峰米投影）的适配与文档。
- **没有儿童 / 长辈模式**：模式切换、使用计时、限额与提示整套删除，个性化里不再有这一项。
- **没有家长密码**：四位数密码的界面、校验、加锁与解锁逻辑和五语言文案全部删除；「锁定主屏幕」仍保留为一个普通开关。
- 包名 `com.csc.mitv`，应用名「小米桌面」，产物 `MiTV.apk`。

## 功能

- **首页**：常用的一排 App 放在屏幕下方的玻璃底板上，往下是全部 App。小米「应用中心」「米家」这类藏起来的系统 App 也在。
- **整理**：长按 OK 键（或按菜单键）可以移动、放进文件夹、隐藏、卸载，或者设成「开机时打开」。固定到主屏幕的 HDMI 可以选接的设备类型、换图标、在手机上起名字。
- **用手机整理**：扫电视上的二维码，手机上就是和电视一样的图标网格，拖动排序、改名、换图标、放进文件夹或隐藏。
- **图标库**：常用 App 直接用作好的 16:9 磁贴图，一个 App 可以有好几张，在手机上点开挑。
- **控制中心**：在第一排按上键到右上角打开，有信号源、网络、设置、音量、亮度和个性化。
- **屏保**：照片、时钟，或从手机添加的本地视频（[说明](docs/SCREENSAVER_VIDEOS.md)）。
- **壁纸**：必应每日精选、内置壁纸、用手机扫码传的照片和视频。
- **个性化**：每排 4、5 或 6 个 App，单排或双排、时钟大小和位置、App 名称、焦点样式、按键声音。

## 安装

不用 root，不动系统应用，随时能还原。电脑和电视连同一个网络。

**1. 打开电视的 ADB 调试**：设置 → 关于 → 连续按「产品型号 / 产品类型」进入开发者模式，再到 设置 → 账号与安全，打开「ADB 调试」和「安装未知来源的应用」。电视的 IP 在「设置 → 网络 → 已连接的网络」。

**2. 安装**

```bash
adb connect 192.168.1.20:5555
adb install -r MiTV.apk
adb shell pm grant com.csc.mitv android.permission.WRITE_SECURE_SETTINGS
adb shell appops set com.csc.mitv SYSTEM_ALERT_WINDOW allow
adb shell appops set com.csc.mitv REQUEST_INSTALL_PACKAGES allow
adb shell am start -n com.csc.mitv/.MainActivity
adb shell cmd package compile -m speed -f com.csc.mitv
```

最后一条让桌面在电视上更流畅：等它显示出来、过 5 秒再运行，要几十秒。

或者用脚本，连接、安装、授权、设为桌面一次做完：

```bash
TV=192.168.1.20 APK_FILE=MiTV.apk tools/install.sh
```

**3. 设成桌面**：装好后按主页键，系统问「使用哪个应用」时选「小米桌面」再选「始终」。多数小米电视的主页键被固件锁在 PatchWall 上，`install.sh` 会检查：PatchWall 在的机器不抢 HOME 角色（强设会让小米的电源键短按失灵，只提示在电视设置里换桌面），没有 PatchWall 的机器直接把 HOME 角色给它。

**还原**：`TV=192.168.1.20 tools/restore.sh`（加 `--uninstall` 顺便卸载）。这台电视若被设过 HOME 角色，重启一次回 PatchWall。

## 支持的机型

| 机型 | 系统 | 情况 |
|---|---|---|
| MiTV-MFTR0（Redmi X65 2026）、MFFU0、MTSU0 | Android 14 | ✅ 日常使用 |
| MiTV-ASTR0、ASTP0、ASTP1、NSOP0、MFTP0 | Android 9 / 11 / 14 | ✅ |
| 小米电视 4 / 4A / 4X / 3S、小米盒子 4 | Android 6 | ✅ |
| 小米电视 2S | Android 5.1 | ✅ |
| MiTV-MTTP0（低内存） | Android 9 | ✅ 内存紧时回桌面要几秒 |
| 小米电视 2（MiTV2-49） | Android 4.3 | ❌ 系统版本太低（界面框架要 5.0） |

非小米 / Redmi 的机型不在这一版的适配范围内；Android 4.x 装不了。

## 常见问题

- **按主页键还是回到 PatchWall**：小米固件把主页锁在 PatchWall，`install.sh` 不强行改（#848 会弄坏电源键短按）。在电视自己的「设置 → 通用设置 → 桌面」里看有没有可选项。
- **原来的桌面、会员、小爱、账号和有线电视还在吗**：都在。只换桌面，原来的桌面在 App 列表里，小爱同学、小米账号、有线电视照常。开机广告是固件播的，去不掉。
- **升级**：控制中心出现「有新版本」时点进去安装，或在电脑上重跑一次安装命令，设置都保留。

## 开发

需要 JDK 17、Android SDK 36。

```bash
./gradlew assembleRelease
BUILD=1 TV=<电视IP> tools/install.sh
```

代码结构见 [ARCHITECTURE.md](docs/ARCHITECTURE.md)，项目规则见 [AGENTS.md](AGENTS.md)。

## 许可

[MIT](LICENSE)。Inter 字体使用 [SIL Open Font License](FONT-LICENSE-OFL.txt)。系统 App 的图标用的是 [Material Symbols](https://github.com/google/material-design-icons)（Apache 2.0）。天气用的国内城市表来自 [GeoNames](https://www.geonames.org)（CC BY 4.0），天气数据来自 [Open-Meteo](https://open-meteo.com)。

本项目基于 [pengchujin/aerial-tv](https://github.com/pengchujin/aerial-tv)（MIT），与 Apple、小米公司无关。