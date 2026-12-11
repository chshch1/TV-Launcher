<div align="center">

<img src="docs/brand/icon.png" width="96" alt="MiTV icon">

# MiTV (小米桌面)

**A clean home screen for Xiaomi / Redmi TVs.**

An Android TV launcher in the spirit of Apple TV: no ads, no recommendation feed, just your apps,
wallpapers and screensaver. Xiaomi / Redmi only.

</div>

## What this version is

A Xiaomi-only, pruned build of [pengchujin/aerial-tv](https://github.com/pengchujin/aerial-tv).
The changes are all removals:

- **Xiaomi / Redmi only**: the vendor-specific system classes and the model table for TCL, Hisense,
  Skyworth, Changhong, Konka, Sony, XGIMI, Dangbei and the rest are gone; `SystemState` and
  `Brightness` are rewritten for Xiaomi.
- **No Lite module**: the Android 4.x UI is gone; `:app` is the only module.
- **No guard build**: the accessibility takeover, notification-listener revival, sync adapter, boot
  receiver and `GuardSetup` are deleted, and the `standard` / `guard` product flavors with them. One
  APK is built.
- **No aerials**: Apple's aerial streams, the aerial screensaver, the aerial wallpaper, its cache and
  settings are removed. The screensaver offers photos, a clock and local videos; wallpapers are Bing,
  the built-in images and your own photos and videos.
- **No Fengmi** (FengOS projectors) support or documentation.
- Package `com.csc.mitv`, app name 小米桌面, artifact `MiTV.apk`.

## Features

- **Home**: everyday apps on a glass shelf at the bottom, everything else below. Xiaomi's hidden
  system apps show up too.
- **Arranging**: long-press OK to move, put in a folder, hide, uninstall, or "open at power-on".
  HDMI inputs pinned to Home can be given a device type, an icon and a name.
- **From the phone**: scan the QR code on the TV and get the same grid on the phone — drag to sort,
  tap to rename, change the icon, file into a folder or hide.
- **Tile art**: ready-made 16:9 tiles per app, several to choose from.
- **Control center**: up from the first row — inputs, network, settings, volume, brightness,
  personalization.
- **Screensaver**: photos, a clock, or local videos added from the phone
  ([notes](docs/SCREENSAVER_VIDEOS.md)).
- **Wallpapers**: Bing's daily picture, the built-in set, and photos or videos sent from the phone.
- **Personalization**: 4, 5 or 6 apps per row, one or two rows, clock size and position, app names,
  focus style, key sounds.

## Install

No root, no system apps touched, undoable at any time. Computer and TV on the same network.

**1. Turn on ADB on the TV**: 设置 → 关于 → press 产品型号 repeatedly for developer mode, then
设置 → 账号与安全 → ADB 调试 and 安装未知来源的应用. The IP is under 设置 → 网络 → 已连接的网络.

**2. Install**

```bash
adb connect 192.168.1.20:5555
adb install -r MiTV.apk
adb shell pm grant com.csc.mitv android.permission.WRITE_SECURE_SETTINGS
adb shell appops set com.csc.mitv SYSTEM_ALERT_WINDOW allow
adb shell appops set com.csc.mitv REQUEST_INSTALL_PACKAGES allow
adb shell am start -n com.csc.mitv/.MainActivity
adb shell cmd package compile -m speed -f com.csc.mitv
```

The last line compiles it ahead of time: run it a few seconds after Home shows up and give it a
minute. Or let the script do connect, install, grants and the home check in one go:

```bash
TV=192.168.1.20 APK_FILE=MiTV.apk tools/install.sh
```

**3. Make it the home screen**: press Home and pick 小米桌面, then 始终. Most Xiaomi TVs pin Home to
PatchWall, so `install.sh` takes the HOME role only where PatchWall is not installed (forcing it left
the short press of the power key broken, #848) and otherwise points you at the TV's own setting.

**Undo**: `TV=192.168.1.20 tools/restore.sh` (add `--uninstall` to remove the app). If the HOME role
was set, restart the TV once to get PatchWall back.

## Supported models

| Model | System | Status |
|---|---|---|
| MiTV-MFTR0 (Redmi X65 2026), MFFU0, MTSU0 | Android 14 | ✅ daily use |
| MiTV-ASTR0, ASTP0, ASTP1, NSOP0, MFTP0 | Android 9 / 11 / 14 | ✅ |
| 小米电视 4 / 4A / 4X / 3S, 小米盒子 4 | Android 6 | ✅ |
| 小米电视 2S | Android 5.1 | ✅ |
| MiTV-MTTP0 (low memory) | Android 9 | ✅ a few seconds to come back when memory is tight |
| 小米电视 2 (MiTV2-49) | Android 4.3 | ❌ too old (the UI needs 5.0) |

Other brands are out of scope in this version; Android 4.x cannot run it.

## Development

JDK 17 and Android SDK 36.

```bash
./gradlew assembleRelease
BUILD=1 TV=<tv-ip> tools/install.sh
```

See [ARCHITECTURE.md](docs/ARCHITECTURE.md) for the code and [AGENTS.md](AGENTS.md) for the rules.

## License

[MIT](LICENSE). Inter is under the [SIL Open Font License](FONT-LICENSE-OFL.txt). System app icons
come from [Material Symbols](https://github.com/google/material-design-icons) (Apache 2.0). The city
table for weather comes from [GeoNames](https://www.geonames.org) (CC BY 4.0), the weather itself
from [Open-Meteo](https://open-meteo.com).

Built on [pengchujin/aerial-tv](https://github.com/pengchujin/aerial-tv) (MIT). Not affiliated with
Apple or Xiaomi.
