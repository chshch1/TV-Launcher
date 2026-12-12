# 小米桌面（MiTV）：给 AI 代理的说明

tvOS 风格的 Android TV 桌面，Kotlin + Jetpack Compose。这一版只保留小米 / Redmi 电视与盒子的适配：
其他厂商的适配代码、`lite/` 模块、守护版（无障碍接管）、航拍影片都已删除，只有一个 `:app` 模块和一个 APK。

开始任何工作前先读 `local/TVS.md`（如果存在）：电视的 IP、每台电视上改过的设置、户主的数据。这些是本机信息，不要复制进版本库里的文件

## 命令

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17
./gradlew assembleRelease
adb connect $XIAOMI_TV:5555 && adb install -r app/build/outputs/apk/release/MiTV.apk
```

`tools/` 已删除（现在这台电视只用 MiTV 一个桌面，安装靠手动 adb）。

- 连电视的命令（adb、curl 访问电视）需要关闭沙箱。
- 在电视上测试一律用 release 版，装完跑一次 `adb shell cmd package compile -m speed -f com.csc.mitv`，看 `dumpsys package dexopt` 是 `speed`。debug 版在电视上会卡；小米 MFTR0 上不编译时是没编译的 `verify`。（APK 里的 .dm 与 baseline profile 已随 Android 6 专用化删除。）
- 没有 flavor：`assembleDebug` / `assembleRelease`，产物 `MiTV.apk`。

## 内置布局

`app/src/main/assets/layout.json` 是全新安装时的初始排列（`order` / `hidden` / `folders` / `app_names` / `source_looks`），
由 `apps/SeededLayout.kt` 读取，只在 layout prefs 还没有 `initialized` 时生效；装过再升级不会覆盖用户现在的排列。
从电视导出这份文件：手机或电脑打开 `http://<电视IP>:8790/api/layout/export`，下载后放进 `app/src/main/assets/`。

## 代码约定

- 注释和标识符用英文，界面文字放 `res/values`（英文）、`res/values-zh`（中文），两份都要加，占位符要一致（俄语、乌克兰语、哈萨克语三套已删除，只留中英）。手机设置页 `assets/web/index.html` 的文字在 `KEYS` / `TEXTS` 表里，同样只有中英两份，脚本里不要写死文字。
- 界面按 960×540dp 的画布设计（`MainActivity` 统一缩放），不要按真实 dpi 计算。
- 动效：使用 `ui/theme/Theme.kt` 里的 `Motion` 曲线；会被打断的动画（比如焦点）用 spring；不在空闲时跑持续动画；每帧最多一次全屏绘制。
- 遥控器可按的控件用 `ui/components/Pressable`，它只在「本控件上开始的按压」抬起时触发。
- 厂商的特殊处理写成按功能检测（看包是否存在、设置是否存在），并在注释里写明是哪台机型上验证的。

## 不要做

- 只安装这一个 App，这是项目的根本。不要加入任何会下载、安装或推荐其他 App 的代码或说明（应用商店、ADB 开启器、各种工具），也不要加第三方 SDK、在应用里连 adbd 的 shell 通道，或者内容不归我们管的第三方服务器。
- 不要为了抢主页键重新引入无障碍服务或通知监听；没有守护版是这一版的决定。
- 不要停用 `com.mitv.tvhome`，也不要卸载、停用任何系统应用，除非用户明确要求且清楚后果。
- 不要删除或改动户主的数据（上传的照片、选好的壁纸、电视里别人的 APK）；清理时只按自己创建时记下的 id 删。
- 不要提交 `local/` 目录（签名密钥、IP）。
- 没有在真机上验证过的功能，不要说「已完成」。
