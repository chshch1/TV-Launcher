# 小米桌面（MiTV）架构

Android 应用（`app/`），Kotlin + Jetpack Compose（不用 androidx.tv 和 Material，全部自绘）。包名 `com.csc.mitv`，应用名「小米桌面」，产物 `MiTV.apk`；minSdk 21（Android 5.0），targetSdk 34，compileSdk 36，Compose 固定 1.9.x（BOM 2025.11.01，1.10 起要求 Android 6.0）。比 minSdk 新的接口都要按 `Build.VERSION.SDK_INT` 判断，`./gradlew lintDebug` 的 NewApi 检查能找出漏掉的地方。

本仓库是上游 `pengchujin/aerial-tv` 的小米专用精简版：只保留小米电视 4 / 4A / 4X / 3S 与小米盒子 4（均为 Android 6）的适配，`lite/` 模块、守护版（无障碍接管）、航拍影片、峰米适配、儿童 / 长辈模式、家长密码都已删除，只有一个 `:app` 模块、一个 APK、一套构建任务，没有 flavor。

## 目录一览

```
app/src/main/java/com/csc/mitv/
├── MainActivity.kt          HOME Activity：960×540 画布、广播/网络监听、空闲计时与桌面内屏保
├── HomeViewModel.kt         首页状态：App 列表、浮层、系统状态、移动模式
├── apps/                    AppCatalog、AppNames、TileArt（磁贴图生成）、TileRecipes（精选配方）、
│                            IconLibrary/CustomIcons（图标库与用户换图）、TileDiskCache、TileSheet、
│                            LayoutStore（排序/文件夹/隐藏）、SourceLooks（信号源磁贴）、StandIn
├── ui/theme/                Palette、Motion、Inter、Type、Glyphs/GlyphPaths
├── ui/components/           Pressable、LiquidGlass、SmoothCorners、UhdCanvas、DiagLayers
├── ui/home/                 HomeScreen（几何/滚动/焦点）、HomeChrome（背景/时钟/状态胶囊）、
│                            AppTile、Overlays、FolderView、Screensaver、VideoSaver、
│                            VideoWallpaper、SourceWallpaper、FilmGlass、FilmAfterInput
├── ui/control/ControlCenter.kt   信号源、网络、设置、音量、亮度、个性化、升级提示
├── ui/wallpaper/WallpaperSheet.kt  个性化面板 + 手机扫码卡片
├── wallpaper/               Wallpapers（来源/选择/烘焙）、Placeholder（占位图）、Images、
│                            ScreensaverVideos、VideoFrames、PhoneServer（NanoHTTPD + 二维码）
├── settings/AerialSettings.kt  偏好（SharedPreferences "settings"）
├── update/                  检查、下载、安装、更新说明、自编译
├── weather/                 Weather（Open-Meteo）、Cities（assets/cities-cn.tsv）
└── system/                  SystemState、Brightness、DeviceProfile、MitvPanel、DiagLog、
                             Diagnostics、HomeReopen、BootOpen、CecSwitch、OutputDevice、
                             DeviceClass、SettingsLaunch、Sounds、SystemScreensaver、FrameStats

app/src/main/assets/  devices.json（只有小米电视 4 / 4A 的修正）、cities-cn.tsv、web/index.html（手机页）
app/src/test/         JVM 单元测试（172 项）
tools/                install.sh、restore.sh、report.sh（只读诊断）、perf.py（帧耗时）、图标导入脚本
```

## 首页

- **画布**：`MainActivity` 用 `LocalDensity` 把内容缩放到 960×540dp 设计画布（`density = 屏幕宽 / 960`），所有 dp/sp 按这个画布理解，与电视实际 dpi 无关。
- **分辨率**：界面多大就按多大画（1080p 界面 2、4K 界面 4），磁贴按聚焦放大后的实际像素画。绝大多数小米电视界面是 1080p（`config_maxUiWidth` = 1920）。
- **4K 画布**（可选，`UhdCanvas.kt`）：默认关，`--ez uhd_canvas true` 时把主页画进放大 2 倍的 RenderNode、由单独的 HardwareRenderer 画进 3840×2160 的 SurfaceView（media overlay）；图片按 2 倍解码。卡顿会自动退回 1080p。视频的 SurfaceView 不能放进离屏层，`FilmSlot` 把它留着垫在界面层下面。
- **刷新率**：Android 12 起，能无黑屏切到更高刷新率就选最高（最多 120Hz），会黑屏的一律不做。
- **网格**：5 列、16:9 磁贴，边距 56dp、间距 28dp。双排布局从下往上排，一块玻璃底板托住两排；`collapse`（首屏到网格的滚动距离）驱动时钟与底板淡出、网格玻璃淡入、影片停下。单排（`oneRowHome`，默认开）、第二排不露出（`peekNextRow`，默认关）时第一排贴底，给壁纸留出上半屏。
- **大时钟**：日期、时间、天气三行，Inter W700 104sp、字距 -0.04em；用 `capBox` 按大写字母高度排版。只在 GLES 2 的 GPU 上预先把时间画成图，避免大字号锯齿。
- **滚动**：不用 `verticalScroll`（会自动 bringIntoView），而是一个 `Animatable` 加内容 `offset`，目标由聚焦行决定，弹簧动画以便连按时平滑改变目标。
- **焦点**：每磁贴一个 `FocusRequester`（按包名存 map），方向键由磁贴自己处理，`moveFocus` 失败时边缘回弹；每行最后一个磁贴右键是 `Cancel`。浮层打开时磁贴 `focusable(false)`，关闭后回到原磁贴。
- **返回键**：网格里 → 回第一排；第一排 → 启动屏保（tvOS 行为）。
- **圆角**：全部用连续圆角（`SmoothCorners.kt`，Figma 平滑度 60%）。路径不交给 GPU：按尺寸在 CPU 上烘焙成位图，GPU 只画图片（小米 MFTR0 上直接描路径一帧 GPU 11 → 57 ms）。胶囊和圆形仍用 `RoundedCornerShape(50)`。
- **焦点样式**：`AppTile` 聚焦放大 1.15 倍（取整像素），加阴影、顶部高光和加粗名字，用临界阻尼弹簧。`Standard` 是默认，`HighContrast` 另在磁贴外 5dp 画 3dp 白色描边，带渐变和内部细光（壁纸花、坐得远时更好找）。国产电视都是方向键遥控器，没有放大以外的提示，用户会找不到焦点。
- **App 名称**：个性化里「只显示选中的 / 全部显示」。只显示选中时第一排不显示名称（tvOS 26 做法）；全部显示时名称放进底板（底板下沿多 28dp），聚焦时不跟着白框下移。
- **背景**：`Wallpapers.backdrop`（选中壁纸，压暗已烘焙）；「跟随 App」模式用聚焦 App 的 `TileArt.backdrop`。进入网格后整屏换成同一种乳白磨砂玻璃。玻璃不做实时模糊：320×180 的模糊版壁纸（`Images.frost`）由 BitmapShader 按屏幕坐标铺开，看到的正是身后那块壁纸；切换只在滚动中段（30%–70%）交叉淡化。
- **右上角状态胶囊**：只有网络和控制中心图标，进入网格、大时钟滚走后才加时间，屏幕上不会同时出现两个时间。
- **文件夹滚动**：聚焦哪一排就把整排连同名字与白框空间滚进来，用 `MutatePriority.UserInput`，焦点自带的那次滚动打断不了它。

### 性能约束（重要）

电视 GPU 弱，瓶颈是全屏填充率；第一版在小米上帧耗时中位数 65 ms，改完约 18 ms。

- 每帧只允许一次全屏绘制：壁纸与压暗层在 CPU 上预合成，窗口背景设为 null；空闲时不能有任何持续动画。
- 模糊（`BlurEffect`）只在控制中心 / 隐藏 App 面板打开时用。面板一律用 `Modifier.liquidGlass`：取模糊壁纸里身后那一块，压一半亮度保证白字可读；玻璃录进 `CompositingStrategy.Offscreen` 的 `GraphicsLayer`，只在移动 / 尺寸变化时重画（小米个性化左右移动 53 → 25 ms）。
- 每帧都画的东西里不要用渐变：开关机时烘焙成 128×72 小图（`Images.homeShade`），每帧拉伸一次。
- 玻璃在后台烘焙，烘好前继续画上一块；控制中心和个性化各做一次「预热」（空闲 3 秒后以 1% 不透明度画 3 帧）。
- 不透明面板下面不画：个性化完全滑入后，首页与暗幕只画到 `SheetCovers`。
- 冷启动不在主线程做的事：App 列表与信号源同时查、磁贴面后台按 5 个一批做、字体由 `FontWarmup` 后台加载（58 → 4 ms）；先只读前 13 个磁贴的整图，其余先画纯色占位。`onTrimMemory` 时丢掉壁纸缩略图与聚焦尺寸的磁贴面。
- 改任何全屏效果前先测：`adb shell dumpsys gfxinfo com.csc.mitv framestats` 或 `tools/perf.py <serial> [row grid cc …]`；诊断报告 `Frames` 一行给出最近 600 帧的中位数 / p90 / p99（`FrameStats`）。
- 一律装 release 版：debug 的 Compose 在电视上明显卡顿。

## 磁贴图（TileArt）

优先级：手机页换的图（`CustomIcons`）> 固件自绘磁贴 > 图标库 > 精选配方 > TV 横幅 > 自适应图标 > 满底色方形图标 > 老式图标。

- **图标库**（`IconLibrary`）：官网按包名提供现成 16:9 磁贴图，一个 App 可有多张候选。电视后台按需下载（先写 `.part`、能解码才改名，存 `files/library/`），索引 12 小时读一次；卸载 App 与索引里消失的图会被删掉。手机页可逐 App 选「精选图 / App 自带 / 我换的图」。
- **固件自带 App**（设置、相册、天气、投屏、应用商店等）：自绘渐变底色 + 白色 Material Symbols 图标，按包名列在 `AppCatalog.SYSTEM_TILES`。
- **精选配方**（`TileRecipes`）：按包名决定怎么用 App 自己的图标（`top`/`bottom`/`white`/`useIcon`/`glyph`/`keepColors`），每条注明在哪台电视核对过，改完用 `TileSheet` 出图对比。
- **自适应图标**：背景层铺满、前景层单独裁切做视差；前景超出安全区或背景自带图形时当整张图处理。
- **满底色方形图标**：底色铺满、图标边缘渐隐；底色取上下边中位数，并要求六成以上边缘像素接近它。
- **统一风格**（`unified`，默认开）：上述几类画成「App 颜色的斜向渐变 + 白色 logo」，logo 按面积统一大小，按最终像素直接画。位图在后台生成，按包名 + `lastUpdateTime` + 像素宽度缓存。

## 个性化：壁纸、屏保、天气

控制中心的「个性化」打开 `WallpaperSheet`：壁纸、主屏幕（布局 / 第二排 / 底板 / 名称 / 时钟 / 焦点样式 / 按键声音 / 效果）、屏幕保护程序、天气（只读，城市在手机页设）、关于。每组下面一条说明跟着焦点所在行变，说明区固定两行高，焦点移动时面板不跳。

- **壁纸来源**：`daily:<date>`（必应 HPImageArchive）、`daily:latest`、`photo:<id>`（手机上传）、`video:<id>`、`source:<TvInputInfo id>`（信号源画面）、`auto`（跟随 App）。内置渐变壁纸已删除，剩下的空位由 `Placeholder`（一张中性深色竖渐变图）顶上；旧偏好里的 `grad:*` 在启动时归到每日精选。
- **屏保**：桌面内屏保（默认「从不」自动开始，第一排按返回也不进；要靠「立即开始」），同时加 `FLAG_KEEP_SCREEN_ON` 压住厂商屏保；也可以交给系统 Dream，打不开的固件失败两次后记住，以后直接用自己的。照片屏保是 Ken Burns 推近 + 左右键切换，字幕位置每 2 分钟偏移防烧屏；视频屏保见 [SCREENSAVER_VIDEOS.md](SCREENSAVER_VIDEOS.md)。
- **我的视频当壁纸**（`VideoWallpaper`）：静音、裁满全屏；停下时若面板不模糊首页就留暂停画面，否则换静帧（取帧顺序 PixelCopy → 进程内软解关键帧 → 封面图，存 `files/video-frame.jpg`）。壁纸影片不改显示刷新率，否则 29.97 fps 的片子会拉满 120Hz。取帧失败会记住（`copy_crashed` / `fileFramesShut`），以后不再走那条路。
- **信号源壁纸**（`SourceWallpaper`）：只列系统自己列出的 HDMI / DP，透传 `TvView`，挂上 0.8 秒后再 tune，`WEAK_SIGNAL` 按 3/5/10/15/20/30 秒重试；不在前台或屏保出现时释放。
- **天气**：Open-Meteo 不需要 Key。城市优先手机页设置的，没设置就按 IP（ipinfo.io）定位，每天最多一次；回主页刷新，最多每小时一次，缓存 3 小时。老系统不信任 Let's Encrypt 根证书，HTTPS 失败改用 HTTP（`network_security_config.xml` 只对这几个域名放行明文）。
- **按键声音**（`Sounds.kt`）：播系统自带按键音，焦点移动 / 确认 / 返回各对应 FX，到头播 `FX_KEYPRESS_INVALID`；只有 250ms 内按过方向键才响，程序给的焦点不出声。

## 手机配置（PhoneServer）

NanoHTTPD 监听 8790 端口，路径前缀是 8 位随机令牌（每次打开面板重新生成，二维码里带着）；只在壁纸面板打开时运行，关闭后保留 5 分钟。

接口：`GET api/state`、`GET thumb/<id>`、`POST api/wallpaper|screensaver|delete|upload`、`GET tile/<包名>`、`POST api/icon|icon/reset|icon/pick`、`POST api/weather/city|weather/auto`、`POST api/folder/name|app/name|source/name|source/pin`、`POST api/layout`（move / movein / hide / unhide / folder / unfolder / ungroup）、`POST api/videos/send`、`GET api/diagnostics`。

- **自定义图标**：裁成 16:9、1280×720 存 PNG 到 `files/icons/`，有图就直接当横幅画。电视长按菜单里可恢复默认图标。
- **文件夹**：长按「移到文件夹」，在 `LayoutStore` 排序里占一个 `folder:<id>` 键，只记包名；名字从预设里选（电视上没有好用的输入法，不做自由输入），最后一项移出后自动消失。
- **手机页**：单文件 `assets/web/index.html`，四个标签（壁纸、屏保、主屏幕、更多）。`KEYS` 与五语言 `TEXTS` 按位置对齐，加删文案必须五语言同索引一起改。

## 升级（update/）

- **检查**：读 GitHub 的 `releases/latest` API（tag 去掉 `v` 即版本），匿名调用每小时 60 次用完时改用 `/releases/latest` 的 302 跳转读 tag（不计入限流），主页 / 网络事件触发 3 小时一次，打开控制中心 10 分钟内不打；失败按 30 秒 / 2 分钟 / 10 分钟 / 30 分钟退避，离开桌面暂停计时，网络恢复可提前重试，所有入口共用在途请求去重。
- **更新内容**：`ReleaseNotes` 解析官网 `notes.json`，列出这台电视版本之后每一版的中英条目，聚焦整块后上下键滚动。
- **下载并安装**：从本仓库 `releases/latest/download/MiTV_v<版本>_release.apk` 取（CI 每个 tag 只挂这一个 APK，命名与 CzBus / TV-Store 一致）；校验包名、签名、versionCode 不对就不打开安装器。
- **安卓 9+ 走安装会话**：会话里除 APK 还写入 `.dm`（Baseline Profile），系统安装时即编译成 `speed-profile`；安卓 12 起 `USER_ACTION_NOT_REQUIRED` 免确认，失败逐级退回「只带 APK 的会话」→ `ACTION_VIEW`。安卓 8 及以下直接用 `ACTION_VIEW` + FileProvider，需要 `REQUEST_INSTALL_PACKAGES`。
- **没编译时自己重装**（`SelfCompile`）：安卓 9+ 启动时读 odex 大小，小于 1 MB 且 APK 带 `.dm`、该版本还没试过，就用同一个会话把自己再装一遍（同版本覆盖，数据与授权保留），每版本只试一次。安卓 7–11 的另一条路是请求系统编译自己（`PackageCompile`，`compile -m speed-profile -f com.csc.mitv`）。
- **旧系统 TLS**（Android 5–6）：版本检查与 APK 下载额外信任随包的 ISRG Root X1（`raw/isrg_root_x1.pem`），只作用于这两个连接。
- **二维码**：升级页底部给二维码，指向本仓库的 releases 页，装不上或想手动下载时用。

## 诊断报告（system/Diagnostics.kt）

给维护者没有的电视用：机型、固件指纹、屏幕与内存、HOME 解析与所有候选、各项授权、屏保与按键音设置、亮度、`TvInputManager` 的输入与 Aerial 显示的信号源、认得的厂商包、天气状态（不含城市和坐标）、`DiagLog` 最近 150 行、本进程各 tag 的 logcat。IP、MAC、手机页令牌打码；不收集账号、序列号、Wi-Fi 名称、天气城市。

出口：手机页 `GET api/diagnostics`、`dumpsys activity com.csc.mitv/.MainActivity report`、`tools/report.sh`（另补只有 shell 能读的 getprop、包信息、appops、HOME 候选与 role、相关 settings）。

## 机型修正（system/DeviceProfile.kt）

框架看不出来、只能按机型写的修正以数据形式放在 `assets/devices.json`，现在只剩小米电视 4 / 4A 的两条（按固件 22.8 分界）：按 `ro.product.model` 匹配，第一条命中生效，`buildMajorBelow` / `buildAtLeast` 限定固件大版本。4X 与 3S 同一套编号规则、不需要单独一条，盒子没有要修的信号源。字段：`hidden`（不显示的硬件编号）、`labels`（改名）、`xiaomiSources` / `xiaomiFallbackSources`（小米播放器信号源编号，后者只在固件没有 `hdmiN_order` 时用）、`ignoresPictureBacklight`（有 `picture_backlight` 但不跟着变，亮度交给电视自己）。每条的 `note` 写明哪台电视、哪个 issue 验证的。

这台电视自己的修正（`system` 偏好里的 `device_profile`）整段替换内置那一条，所以 Agent 在电视上试出来的 JSON 原样就是要加进 `devices.json` 的内容。ADB 入口：`--es device_profile '<json>'`（`default` 恢复内置）、`--ez list_sources true`、`--es open_source <id>`。诊断报告末尾的 **Device profile** 一节输出生效的 JSON 与来源（`BuiltIn` / `ThisTv` / `None`）。

信号源编号规则：优先固件自己的 `hdmiN_order`，再看机型档案的 `xiaomiSources`，都没有就 22 + n（小米电视 4 固件 22.8 起 `hdmiN_order` 按 droidlogic 编号，和面板上的相反）。

## 信号源磁贴、USB、开机信号源

- **磁贴**：控制中心 → 信号源 → 信号源设置里「显示在主屏幕」的信号源和 App 一起排在网格里（`sourceEntry`）。长按菜单「接入的设备」可选 Apple TV、PlayStation、Switch、Xbox、游戏机、电脑、机顶盒、回音壁（`SourceLooks.kt`）：换成设备颜色与标志，大字设备名、小字端口。设置存在 `settings` 的 `source_looks`（JSON，按 TvInputInfo id），手机页也能改名和传图。
- **USB**：信号源列表最后一项打开电视自带的 U 盘播放器（小米是高清播放器 `com.xiaomi.mitv.mediaexplorer`），没装就不显示；不跟踪插拔。
- **开机信号源**（`AerialSettings.bootSource` / `bootApp`）：主屏长按磁贴选「开机时打开」，再选一次取消；设了之后控制中心「个性化」下面多一行入口。国内电视的「开机」多是待机唤醒，所以三条路径都会触发 `MainActivity.openBootSource`：真重启后第一次启动（按 `BOOT_COUNT` 每次只开一次）、在前台时收到亮屏广播、冷启动后第一次 resume 发现上次打开之后电视睡过。`BootOpen` 按开机时刻（墙钟 − elapsedRealtime，容差 2 分钟）与累计休眠时间判断是不是新的一次开机 / 唤醒，15 秒内重复触发只开一次。

## 遥控器按键

- 方向键、确认键由磁贴自己处理；长按确认打开长按菜单。
- 菜单键：焦点在磁贴上时打开该 App 的长按菜单（老遥控器长按确认识别不出来），其他时候开关控制中心；只在本磁贴上按下、抬起时触发。
- `KEYCODE_TV_INPUT` 打开控制中心的信号源页。
- 带 HOME category、action 是 MAIN、或没有 action 且目标是自己的 intent 都按「首页上按主页键」处理（两段式：从 App 回来先保持焦点，再按回第一个磁贴）。

## 触屏和鼠标

带触摸屏的商用大屏与平板也能用，遥控器逻辑不变。

- `Pressable` 与 `AppTile` 用 `detectTapGestures`：点一下先移焦点再触发，长按打开长按菜单；触摸只发给按下时所在的控件，所以长按后抬手不会选中菜单第一项。
- 网格用 `draggable` 拖动同一个 `scroll`，松手按速度惯性滑；拖过之后滚动不再跟随焦点行，按任意遥控器键（返回键除外）恢复。
- 浮层：面板 `consumeTaps()`、遮罩 `dismissOnTap()`；没显示的浮层不能挂 pointerInput，否则会挡住首页所有触摸。
- 滑块左右拖动按步数调；接 HDMI ARC 功放时每步都要等功放回应，快速拖动会丢步。外接音响掌握音量时（连续两步没变化 → `external`）不画进度，写「由音响控制」。

## 系统能力（system/）

- **信号源**：`TvInputManager` 列出直通输入与调谐器（只认系统包）。小米电视（不含 `ro.build.characteristics` 带 stb / mbx 的盒子）系统一个 HDMI 都没列时，用小米播放器补 HDMI 1–3（MiTV4C 两个），id 仍是 `xiaomi:<编号>`；装了 `com.xiaomi.mitv.tvplayer` 的走小米的 Intent（`EXTSRC_PLAY`，HDMI 的 `input = HW 编号 + 18`，AV = 2），否则走 `TvContract` 的通用 URI。
- **音量**：`AudioManager` 的 `STREAM_MUSIC`；**亮度**：小米走 `picture_backlight`（有 `xiaomi_picture_backlight` 时读它、两个都写），机型标了 `ignoresPictureBacklight` 的不画滑块、改为打开电视自己的图像设置。
- **设置入口**：优先 `com.xiaomi.mitv.settings`，打不开退回 `ACTION_SETTINGS`。
- **没有信号源时**：先试厂商自己的列表，还是空的就打开固件自己的信号源面板（`openInputPicker`）。
- **默认桌面状态**：控制中心的「是不是默认桌面」单独读、先显示，不和亮度一起等（小米盒子上亮度探测会卡住）；`MitvPanel` 在机顶盒上不探测，同一时间只探一个。
- **其余**：`HomeReopen` 处理回到桌面时把首页拉回前台并复位，`BootOpen` 处理开机 / 唤醒后的开机对象，`CecSwitch` 处理 CEC 开关与输入切换，`OutputDevice` 决定音频输出，`DeviceClass` 判断低端机型（低内存、Android 6 及以下、两核及以下 → 默认「流畅」效果），`SystemScreensaver` 管系统 Dream 的失败记忆。

## 资源与第三方

- 字体：Inter 可变字体（OFL，许可证在 `FONT-LICENSE-OFL.txt`）。
- 依赖：Compose BOM、activity-compose、lifecycle-viewmodel-compose、core-ktx、Media3（播放与取帧）、NanoHTTPD 2.3.1、ZXing core 3.5.3。
- 图标：Material Symbols Rounded（Apache 2.0，系统 App 磁贴）；信号源磁贴的 Apple TV、PlayStation 标志来自 Simple Icons 16.35.0（CC0）。
- 数据：GeoNames（CC BY 4.0）城市表、Open-Meteo 天气、必应 HPImageArchive 每日图。