# 小米桌面（MiTV）架构

Android 应用（`app/`），Kotlin + Jetpack Compose（没有用 androidx.tv 和 Material，全部自绘）。包名 `com.csc.mitv`（应用名「小米桌面」，产物 `MiTV.apk`），minSdk 21（Android 5.0），targetSdk 34，compileSdk 36。Compose 固定在 1.9.x（BOM 2025.11.01）：1.10 起要求 Android 6.0。比 Android 5.0 新的接口都要按 `Build.VERSION.SDK_INT` 判断，`./gradlew lintDebug` 的 NewApi 检查能找出漏掉的地方。上游原有的 `lite/` 模块（Android 4.x）、`guard` 守护版、航拍影片、峰米适配都已删除；文中提到它们的地方是上游的历史记录。

## 目录一览

```
app/src/main/java/com/csc/mitv/
├── MainActivity.kt          HOME Activity：960×540 画布、广播/网络监听、空闲计时与桌面内屏保、启动 App
├── HomeViewModel.kt         首页状态：App 列表、浮层（Overlay）、系统状态（网络/音量/亮度/信号源/桌面状态）、移动模式
├── apps/
│   ├── Apps.kt              AppCatalog：枚举 LEANBACK_LAUNCHER + LAUNCHER，按包去重，缓存磁贴图（按 lastUpdateTime）
│   ├── AppNames.kt          包名 → 显示名、认得的系统 App
│   ├── TileDiskCache.kt     磁贴图的磁盘缓存（cache/tiles/<包名>.tile）
│   ├── TileArt.kt           磁贴图生成：横幅 / 自适应图标双层 / 铺满底板 / 同色系底色；主色
│   ├── TileRecipes.kt       精选图标库：按包名给 App 指定重绘方式
│   ├── TileSheet.kt         把所有磁贴拼成一张图，对比改动前后
│   ├── IconLibrary.kt       一个 App 多张 16:9 磁贴图，手机上挑
│   ├── CustomIcons.kt       用户在手机页换的磁贴图（files/icons/<包名>.png）
│   ├── LayoutStore.kt       排序、文件夹与隐藏（SharedPreferences "layout"）
│   ├── SourceLooks.kt       信号源磁贴的样子（类型、图标、名字）
│   └── StandIn.kt           磁贴的占位与替换
├── ui/
│   ├── theme/Theme.kt       Palette、Motion、Inter 字体、Type；Glyphs.kt / GlyphPaths.kt 图标
│   ├── components/          Pressable、LiquidGlass、UhdCanvas、SmoothCorners、Dissolve、DiagLayers
│   ├── home/HomeScreen.kt   首页布局：网格几何、滚动、焦点管理、浮层挂载、返回键
│   ├── home/HomeChrome.kt   背景、大时钟、状态胶囊、时间格式；Lunar.kt 农历
│   ├── home/AppTile.kt      磁贴：聚焦弹簧、阴影、柔光、视差、长按、移动抖动
│   ├── home/Overlays.kt     长按菜单、隐藏的 App 面板；FolderView.kt 文件夹
│   ├── home/Screensaver.kt  屏保 UI：照片（Ken Burns）/ 时钟 / 本地视频（VideoSaver.kt）
│   ├── home/VideoWallpaper.kt、SourceWallpaper.kt、FilmGlass.kt、FilmAfterInput.kt  影片与信号源壁纸、玻璃底板
│   ├── control/ControlCenter.kt  控制中心：信号源、网络、设置、音量、亮度、个性化、升级提示
│   └── wallpaper/WallpaperSheet.kt  个性化面板 + 手机扫码卡片
├── wallpaper/
│   ├── Wallpapers.kt        壁纸单例：来源（每日/内置/照片/跟随 App/视频/信号源）、选择、背景烘焙
│   ├── Gradients.kt         14 张 Mac 风格原创内置壁纸
│   ├── Images.kt            解码裁剪、压暗烘焙、抖动、box blur；DailyDates.kt 必应每日
│   ├── ScreensaverVideos.kt 手机上传的屏保视频库；VideoFrames.kt / FilmKeyFrame.kt 取帧
│   └── PhoneServer.kt       NanoHTTPD 手机配置页 + 二维码
├── settings/AerialSettings.kt  偏好（SharedPreferences "settings"）
├── update/                  检查、下载、安装、更新说明（Updates.kt / UpdateCheck.kt / ReleaseNotes.kt / PackageCompile.kt）
├── weather/                 Weather.kt（Open-Meteo）、Cities.kt（assets/cities-cn.tsv）
└── system/                  SystemState.kt（网络/音量/桌面状态/信号源）、Brightness.kt、DeviceProfile.kt、
                             MitvPanel.kt、DiagLog.kt、Diagnostics.kt、HomeReopen.kt、BootOpen.kt、CecSwitch.kt、
                             OutputDevice.kt、DeviceClass.kt、SettingsLaunch.kt、Sounds.kt、SystemScreensaver.kt

app/src/main/assets/devices.json   机型修正表（只留小米 / Redmi）
app/src/main/assets/cities-cn.tsv  天气城市表（GeoNames）
app/src/main/assets/web/index.html 手机配置页（单文件，iOS 风格，深浅色）
app/src/test/                      JVM 单元测试
tools/install.sh / restore.sh      部署与还原
tools/report.sh                    收集诊断信息（只读），输出贴进 issue 的 Markdown
tools/perf.py                      用 ADB 按键读 dumpsys gfxinfo 的帧耗时
tools/icon-*.py、tools/icons/      磁贴图标库的导入与生成
```

## 首页

- **画布**：`MainActivity` 用 `LocalDensity` 把内容缩放到 960×540dp 的设计画布（`density = 屏幕宽 / 960`）。不同厂商的 1080p 屏幕 dpi 不同（小米 320，TCL 240），这样排版完全一致。Compose 里所有 dp/sp 都按这个画布理解。
- **分辨率**：系统给 App 的界面多大，就按多大画（`ui/theme/Theme.kt` 的 `canvasDensity`：1080p 界面是 2，4K 界面是 4）。预先画好的位图也按它算：磁贴图是「聚焦放大后的磁贴」的实际像素（1080p 时 352×198，4K 时 704×396），壁纸按屏幕像素解码，界面超过 1080p 时每日精选下载必应的 UHD 图。大部分 4K 电视的界面其实是 1080p（Android TV 的 `config_maxUiWidth` = 1920）；只有厂商放开这个限制的电视才会拿到 4K 界面，这条路径在 Android 15 的 4K 模拟器（`Aerial4KUI`，非 TV 镜像，没有这个限制）上验证过。界面是 1080p 时分两种：
  - 显示模式也是 1080p（家里三台：TCL MT5879、小米 MFTR0、MFFU1 都只报 1920×1080 的模式）：系统按 1080p 合成，由电视硬件放大，App 画得再细也没用。
  - 显示模式是 4K、界面被压到 1080p（诊断报告里的 TCL 85T5M Plus #483、Sony BRAVIA AE2 #433、红米投影仪 5 Pro #504、腾讯极光盒子 7S #269、创维 75A6E #365；Google TV 的标准做法）：4K 模式只说明屏幕和视频是 4K，大多数电视芯片（Sony X90K 的 MT5895、上一代国产主流的 MT9653）界面层仍是 1080p，由硬件放大，画成 4K 只会多 4 倍的绘制量。1.51 按「显示模式至少是界面 2 倍」自动打开，Sony X90K（#645）控制中心和 App 页下滑掉帧、4K 屏保缩在左上角。1.52 起只在芯片声明了 4K 界面层（`ro.feature.graphics_4kui=true`，MT9655 / Pentonic 800）时自动打开，但 TCL 75Q10L 上实测这一层是 GPU 合成后照样按 1080p 送到面板，没变清楚还多耗半个核（#607），另一台 MT9655 TCL 开着它每帧 51 ms（#736），所以现在**不再自动打开**，只有 `--ez uhd_canvas true` 强制时 `ui/components/UhdCanvas.kt` 才把主页画成 4K（Android 10+，面板至少是界面 2 倍）：Compose 照常在 1080p 窗口里排版，按键和焦点不变，只是绘制录进一个放大 2 倍的 RenderNode，由单独的 HardwareRenderer 画进 `setFixedSize(3840, 2160)` 的 SurfaceView（media overlay，窗口本身不画东西）。图片按 2 倍解码（`Wallpapers.screenW/H`、`TileArtFactory`），每日精选因此下载 UHD 图。视频的 SurfaceView 不能放进去（会按 4K 缓冲的像素放大两倍），`FilmSlot` 把它留在窗口里、垫在界面层下面，并在界面层上清出它那一块；不在 4K 画布时 `FilmSlot` 只是包了一层的 SurfaceView。航拍暂停时取的那一帧、控制中心背后的主页截图仍是 1080p。
  - 卡顿退回（`UhdCanvas.Pace`）：启动 10 秒后，看主页动起来的帧（相隔 100ms 以内）：比上一帧晚 1.5 个刷新周期以上、并且是渲染器拖住的（syncAndDraw 占了 1/4 周期以上；主线程别处忙不算），记为晚到。每 120 帧里晚到三分之一，就记下「太慢」，下次启动按 1080p 画。ConfigReceiver `--ez uhd_canvas true|false` 强制开或关（强制开时不看芯片属性，只看面板是否至少是界面 2 倍，面板尺寸取显示模式、TCL 的 `ro.odm.tcl.panel_resolution`、海信的 `vendor.display-size` 里最大的，#1461；Q10L #607 那类显示模式是 1080p、靠 TCL 自己 4K UI 机制的电视，HWC 是否 1:1 送显未实测），`--es uhd_canvas auto` 回到自动并清掉「太慢」。诊断日志的 `display` 行写着 `uhd 2.0 (auto: …)` 或关掉的原因。
  - 验证：4K Google TV 模拟器（`GoogleTV4K`：android-33 google-tv，3840×2160 / 640dpi，`config_maxUiWidth` 把界面压到 1920×1080）上开启（现在没有 `graphics_4kui`，要强制打开；模拟器没有独立的 1080p 界面层，所以它证明不了真电视画 4K 有用），文字、磁贴边框、壁纸明显更清楚，按键、焦点动画、屏保、控制中心正常；`-gpu host` 下 120 帧里晚到 2–8 帧，不退回；`-gpu swiftshader_indirect`（软件渲染）下 85/120 晚到，下次启动退回 1080p。还没在真电视上验证。
- **刷新率**：Android 12 起，如果面板能无黑屏地切到更高的刷新率（`Display.Mode.getAlternativeRefreshRates`），首页会选最高的那个（最高 120Hz），见 `MainActivity.preferSmoothestRefreshRate`。会黑屏的切换一律不做：桌面每次回来都黑一下是不可接受的。
- **网格**（`HomeScreen.GridMetrics`）：5 列，16:9 磁贴，边距 56dp、间距 28dp。双排（1.66 起）从下往上排：第二排下面有底板时留底板的边距和内边距（30 + 20dp，全部显示名称时再加 28dp 放第二排的名称），没底板时留 50dp 给名称（`RowNameRoom`，和有底板时一样高；以前 70dp，没底板的两排高出 20dp，每排 4 个时把时钟顶上去）。两排在同一块底板上、不显示名称时间距 30dp（`ShelfRowGap`）；有名称夹在中间时用网格的行距（以前底板上又加 28dp，两份名称空间叠在一起）。两排最高到大时钟的天气行下面（`LargeClockHeight` 152dp，从时钟顶算）；放不下（每排 4 个加全部名称）时大时钟往上挪到和状态按钮齐平（只在左边挪，右边会撞到按钮），还放不下的部分在聚焦第二排时整排上抬（`shelfLift`，其余情况为 0）。双排时一块底板托住两排，第二排也不显示名称（同第一排）；第三排起停在首屏时看不见，按滚动进度淡入（不看「第二排露出」）。进网格时双排少滚一行（`scrollFor(focusedRow - 1)`），和单排一样第一排完整地在最上面。`collapse`（首屏到网格的滚动距离：时钟和底板淡出、网格玻璃淡入、影片停下都按它算）不小于半个行距：每排 4 个的双排第一排在 `restY` 上方或同高，算成 0 或负数时一直当作已经滚进网格，航拍影片不播放。个性化里选「主屏幕：单排」（`AerialSettings.oneRowHome`，1.23 起默认开；选过「双排」的保持不变）时，第一行下移到底部（屏幕高减一个行距再减 12dp，第二行只露一条边；个性化「第二排：不露出」（`AerialSettings.peekNextRow` 关）时，第二排及以下按滚动进度淡入，停在第一排时完全看不见；第一排再往下放：有底板时底板离屏幕下沿 30dp，和离左右边一样（`PlateMarginBottom`），没底板时磁贴下面留 70dp 给聚焦 App 的名称），好让壁纸里的合照露出来，像 tvOS 全屏 Top Shelf 时那样；时钟大小选「小」（`AerialSettings.largeClock` 关）时，时间和天气是一行小字：时钟选「左上」在左上角（`HomeChrome.CornerClock`），选「右上」在右上角状态按钮的左边。选「大」时是锁屏那样的一块（`HomeChrome.ShelfClock`）：日期、大时钟、天气（当前温度、城市、天气、今天最高最低）三行，左右都和磁贴的边对齐（`AerialSettings.clockRight`）；不论单排还是双排，都固定在状态按钮下面（`GridMetrics.clockY` = 80dp，只有上面说的双排放不下时往上挪），不再挂在第一排上方（以前单排时浮在屏幕中间，双排时贴着底板）。时间用 Inter 粗体（W700，104sp，字距 -0.04em），日期和天气是 19sp、16sp 的半粗体，农历和天气详情用 72% 白。每行都用 `capBox` 只按大写字母高度排版（从字顶到基线），所以行间距就是看到的距离：日期离数字 16dp、天气离数字 18dp，`clockY` 是日期字顶的位置（80dp）。进网格后的位置和模糊背景不变。磁贴用绝对 `offset` 定位，没有用 Row，所以移动 App 时组件不会重建、焦点不会丢，位置变化由 `animateIntOffsetAsState` 做重排动画。
- **滚动**：不用 `verticalScroll`（它会自动 bringIntoView），而是一个 `Animatable` 加内容 `offset`，目标由聚焦行决定（`scrollFor`），用弹簧动画以便连按时平滑改变目标。
- **焦点**：每个磁贴一个 `FocusRequester`（按包名存在 map 里）。方向键由磁贴自己处理：`moveFocus` 失败时触发边缘回弹。每行最后一个磁贴（`rowEnd`）右键是 `FocusRequester.Cancel`，否则 Compose 会找到右上角的状态按钮（#211）。浮层打开时磁贴 `focusable(enabled=false)`，焦点不会逃出浮层；浮层关闭后恢复到原磁贴。HOME 键重置通过 `homeResetPending` 加「窗口重新获得焦点」两个条件触发（在别的 App 在前台时请求焦点会丢）。
- **返回键**：网格里 → 回第一行；第一行 → 启动屏保（tvOS 行为）。
- **圆角**：全部用 Apple 的连续圆角（`ui/components/SmoothCorners.kt`，Figma 平滑度 60%，#1003）。路径不交给 GPU：按尺寸在 CPU 上烘焙成位图，GPU 只画图片（小米 MFTR0 上直接裁剪/描边路径，一帧 GPU 11 → 57 ms）。纯色底用 `Modifier.smoothBackground`，边框用 `smoothBorder`，里面的图片用 `smoothCut` 在后台裁好（壁纸卡片、MiniTile），不要再写 `clip(RoundedCornerShape(…))` + `background`。胶囊和圆形（半径是高度一半）平滑后和普通的一样，照常用 `RoundedCornerShape(50)` / `CircleShape`。Lite 对应 `Shapes.mask` / `Shapes.band` + `Shapes.Tint`。小米 MFTR0 实测（release，speed 编译）：控制中心、个性化、长按菜单的帧耗时和 GPU 时间与 1.74 相同；每个尺寸第一次出现时在主线程烘焙一次。
- **焦点样式**：`AppTile` 聚焦时放大约 1.15 倍（宽高各自放大整数个像素，见 `focusedPx`；圆角图有静止和焦点两种尺寸，各自一个像素对一个像素，#307），加阴影、顶部高光和加粗的名字。放大用临界阻尼弹簧（`dampingRatio = 1`，和 Android TV 的 Leanback / Compose for TV 一样不回弹）：之前 0.66 的回弹在白框上会显得发抖。`FocusStyle.HighContrast`（默认）时，另在磁贴外 5dp 处画 3dp 白色描边（外加一圈淡黑边，保证在亮壁纸上也看得见），描边带玻璃那样左上和右下更亮的渐变，内侧一圈细光。描边有自己的透明度弹簧：出现时跟着放大从磁贴边缘长出来，消失得更快，所以左右移动时不会同时看到两个框。描边画在一个不裁剪的独立图层上，和磁贴共用放大、倾斜、推移、抖动这些变换。起因：国产电视都是方向键遥控器，没有 Siri 遥控器那种跟着手指的倾斜，只靠放大的话用户找不到焦点。
- **App 名称**：个性化里「App 名称：只显示选中的 / 全部显示」（`AerialSettings.showAllNames`）。只显示选中的时，第一排有玻璃底板就不显示名称（tvOS 26 的做法；以前试过只显示选中的那个，放在玻璃上很怪）；全部显示时，第一排的名称放在底板里面（不放在底板外：壁纸可能很亮，底板里是统一的磨砂底色，字更清楚），底板下沿多出 28dp（`PlateNameRoom`），底板上的名称聚焦时不跟着高对比度白框往下移（`AppTile.nameOnPlate`），否则会碰到底板下沿；其余名称稍暗。为了不让第二排顶到加高的底板，焦点在第一排时第二排及以下多往下 28dp（`GridMetrics.firstGap`），进网格后靠 `animateIntOffsetAsState` 收回，排距一致。
- **背景**（`HomeChrome.HomeBackground`）：`Wallpapers.backdrop`（选中壁纸，已烘焙压暗），否则（「跟随 App」模式）用聚焦 App 的 `TileArt.backdrop`。和 tvOS 26 一样分两种状态：焦点在第一排时显示清晰的壁纸，第一排下面垫一块 Liquid Glass 底板（比磁贴左右宽 26dp、上下宽 20dp，圆角 32dp，宽度跟第一排的 App 数走）；往下进入网格后，整屏换成和底板同一种乳白磨砂玻璃（模糊版壁纸加底板的 `PlateTint`，不再额外压暗；#727 用户觉得压暗像换了一张背景），底板像是化开铺满了整屏。试过网格里保留清晰壁纸、用颜色滤镜压暗，每帧拉伸全分辨率大图，小米 MFTR0 滚动中位 40 → 65 ms，没采用。网格滚上去时顶部不再盖黑色渐变（#727）。玻璃不做实时模糊：模糊版壁纸（`Wallpapers.frosted`，320×180）由 `Images.frost` 用压暗之前的原图预先做好，通过 BitmapShader 按屏幕坐标铺开，所以底板里看到的正是它身后那块壁纸。切换跟着滚动的弹簧走，没有单独的动画：底板跟着第一排移动，在滚动的前 55% 里淡出，同时最多放大 14dp，像从壁纸上浮起后化开；回到第一排时反过来，淡入并收回原位。两张全屏图只在滚动的中段（进度 30%–70%）交叉淡化，其余时间每帧只画一张。试过让底板一路长大、越过屏幕边缘变成整屏背景，往下时好看，但从网格回到第一排时整屏缩回一条，太夸张，所以没有保留。底板的边缘（顶部内侧的柔光、左上亮右下再亮一点的描边，`LiquidGlass.drawGlassEdge`）跟着底板一起淡出。小米 MFTR0 实测（整屏扩散的版本，同一组按键各测 2–3 次）：GPU 90 分位从 12–13ms 变成 15–16ms。以前没保留玻璃底板，是因为要给聚焦磁贴下面的名字留位置；现在第一排不显示名称，这个问题没有了。
- **右上角**（`HomeChrome.StatusPill`）：按钮里只有网络和控制中心图标，进入网格、大时钟滚走后才加上时间，所以屏幕上不会同时出现两个时间。单排加「时钟：右上」时，时间和天气是按钮左边的一行字（`CornerClock`），不放进按钮。
- **大时钟的数字在只有 OpenGL ES 2 的 GPU 上**（#1658，`HomeChrome.softwareText`，`DiagLog.softClock`）：中兴 W152D（Amlogic S905L4、Mali-450）上 GPU 画 104sp 的数字斜边和弧线有锯齿，`soft_layer` 整页改 CPU 画就平滑（但每帧 150 ms）。现在 `ActivityManager.deviceConfigurationInfo.reqGlEsVersion` 是 2.x 时，时间先在 CPU 上画成一张图（连阴影，图外留出阴影的边），GPU 只画这张图，每分钟换一次；移向屏保位置时（`toSaver` > 0，会缩到三分之一）仍画文字，免得缩小的图闪。`--ez soft_clock true|false` 强制，`--es soft_clock auto` 回到按 GPU 判断；启动日志的 display 行有 `soft_clock=… (gles N)`。Lite 的 `ClockView.drawTime` 同样只缓存大号时间（给整个视图设软件层会切掉阴影和日期上沿）。小米 MFTR0（GLES 3）上强制打开对比过位置、大小、阴影一致，进出屏保录屏没有跳动；锯齿本身没有在 GLES 2 真机上验证。
- **文件夹的滚动**（#1748，`FolderView.showRow`）：焦点自带的滚动只把磁贴本身的框滚进来，放大、白框和名字在框外，四排的文件夹最后一排被屏幕边缘切掉。现在聚焦哪一排，就按这一排相对文件夹窗口的位置，把整排连同下面 50dp 的名字空间、上面 20dp 的白框空间滚进来，回到第一排时滚回顶部露出文件夹名；用 `MutatePriority.UserInput` 滚，焦点自带的那次滚动打断不了它。先试过 `BringIntoViewRequester` 请求整排，安卓 9 模拟器上没起作用（只滚到磁贴的框）。Lite 的文件夹本来就按焦点所在行留出名字的空间。

### 性能约束（重要）

电视 GPU 很弱，这里的瓶颈是全屏填充率。第一版在小米上帧耗时中位数 65ms，改完后约 18ms。
- 首页每帧只允许一次全屏绘制：壁纸和压暗层在 CPU 上预先合成；窗口背景设为 null。
- 空闲时不能有任何持续动画（测量结果是 0 帧）。
- 模糊（`BlurEffect`）只在控制中心 / 隐藏 App 面板打开时用。
- 面板（控制中心、个性化、长按菜单、隐藏的 App、移动提示）都用 `Modifier.liquidGlass`：同样取模糊版壁纸里面板身后的那一块，压到一半亮度保证白字可读，再加玻璃边缘。每个面板只填一次自己的面积，和原来的纯色一样；「跟随 App」模式没有模糊版壁纸，退回原来的深色 `Palette.Glass`。玻璃（轮廓遮罩、磨砂、边缘）录在一个 `CompositingStrategy.Offscreen` 的 `GraphicsLayer` 里，GPU 只在面板移动、尺寸变化或磨砂换图淡入时重画它，平时每帧只贴一次；以前每帧开一次面板大小的 `saveLayer` 再画遮罩、磨砂、边缘，overdraw 显示个性化面板整片 4 层以上。小米 MFTR0（静态壁纸，release，两轮 A/B）：个性化里左右移动壁纸卡片帧耗时中位 53 → 25 ms（GPU 约 29 → 14 ms），上下滚动 53 → 26 ms，重新打开中位 22 → 18 ms，但打开那一帧要建层，最慢一帧 89 → 101 ms；首页不变，控制中心中位 17 → 15–17 ms。试过个性化打开时把主页也放进离屏层，只再快约 3 ms，航拍的 SurfaceView 放进离屏层有风险，没采用。TCL MT5879 没装这一版（原版个性化左右移动中位 22 ms，这台跑 120Hz）。
- 加任何全屏效果前，先测：`adb shell dumpsys gfxinfo com.csc.mitv framestats`，或者用 `tools/perf.py <serial> [row grid cc wallpaper menu saver …]` 按操作测（见 [PERF-2026-10-28.md](PERF-2026-10-28.md)）。
- **影片不压暗**（户主 2026-10-29 决定）：我的视频壁纸，动着、停下、停下后的定格图，以及航拍屏保，都不画压暗。只有电视输入画面当壁纸时还压暗（`HomeBackground` 的 `shadeMoving`）。影片底板烟色改成 28% 黑，并且影片停下时也不换成静止玻璃（`Plate` 里 `film != null`），以前长按菜单时底板会从半透明变成整块磨砂。
- **每帧都画的东西里不要用渐变**（`Brush.*Gradient`、`LinearGradient`）。全屏渐变在电视 GPU 上很贵：影片上那两层压暗（上下 + 左侧）小米 MFTR0 每帧要 22 ms，首页移动中位 81 ms。现在开机时烘焙成 128×72 的小图（`Images.homeShade`），每帧拉伸画一次，GPU 30 → 13 ms，中位 81 → 31 ms。屏保文字压暗也一样（`Screensaver.labelShade`），而且只画上下两条带（透明的中间也要填充，一样花时间）。静态壁纸的压暗本来就烘焙在图里。
- **玻璃在后台烘焙**：底板的玻璃（静止底板和影片底板）都在 `Dispatchers.Default` 上烘焙，烘焙好之前继续画上一块。静止底板原来在绘制时烘焙，影片一停（打开菜单、控制中心、进网格）就占主线程约 37 ms；改到后台后，小米上这三个操作最慢一帧 99/146/135 → 83–90/66/59 ms。
- **个性化预热**：和控制中心一样，首页空闲 3 秒后把面板以 1% 不透明度画 3 帧、不拿焦点（`WallpaperSheet` 的 `warm`，`WallpaperRows(takeFocus = false)`）。进程重启后第一次打开，最慢一帧 316 → 181 ms。
- **逐层诊断**：`ConfigReceiver --es skip_layers …`（`ui/components/DiagLayers.kt`）让首页的某几层不画，用来在慢电视上找出最贵的那一层；`Frames` 行在 Android 12+ 带 GPU 时间。
- **不透明面板下面不要画**：个性化面板完全滑入后（`WallpaperSheet` 的 `onSettled`），首页和暗幕只画到 `SheetCovers`（面板高度减去顶部圆角）为止。以前面板下面每帧都在画壁纸、压暗、底板、磁贴和暗幕，过度绘制 4 层以上：小米个性化 GPU 40 → 12 ms，中位 90 → 38 ms。Lite 同样处理（`HomeView.coveredBelow`）。
- 一定要装 release 版，并执行 `cmd package compile -m speed -f com.csc.mitv`。debug 版的 Compose 在电视上明显卡顿。**要在 Aerial 启动过一次之后再编译**：小米 MFTR0（Android 14）把 `speed` 当成 `speed-profile`，装完立刻编译时还没有 profile，结果还是 `verify`（解释执行）。`install.sh` 已经改成先启动、等 5 秒再编译；2026-11-03 起在 Android 9 及以上直接连同 APK 自带的 .dm 一起装（`install-multiple`），安装时就编译好，等 5 秒那次编译只是给没装上 .dm 的电视兜底（5 秒时 profile 常常还是空的）。
- **Baseline Profile**（`app/src/main/baseline-prof.txt`）：Aerial 自己的代码和 Compose 全部标成热点。不经过 `install.sh` 的安装（控制中心升级、多屏互动推送、U 盘）不会立刻编译，系统要等后台编译任务（空闲且充电时）才按它编译；小米上实测不会在安装时用 APK 里的 profile（`assets/dexopt/` 和 `assets/art-profile/` 都试过）。编译前后：首页磁贴出来 0.8 秒 → 0.4 秒。诊断报告的 `Compiled` 一行：Android 9+（11 除外）显示 profile 状态，`odex` 大小在所有版本上都能看出编译了没有（只 verify 时几百 KB，`speed` 时约 11 MB）。
- **冷启动不在主线程做的事**：App 列表和信号源同时查（`HomeViewModel.reload`）；磁贴面（连续圆角 + 描边的位图）由 `TileFaces.prepare` 在后台按 5 个一批做，做好前磁贴先画原图（图层的圆角裁剪已经很接近），以前第一次绘制时整页一起在主线程做，小米上约 120 ms；第一排的聚焦尺寸随后也在后台做；字体（Inter 和系统的后备字体链）由 `FontWarmup` 在 `onCreate` 时在后台加载，以前第一次量文字时在主线程做，58 ms → 4 ms。DiagLog 的 `apps in` 一行把耗时拆成 wait / queries / tiles / main。
- **冷启动只先读前几排的磁贴**：磁贴缓存是每个 App 一个文件（PNG），52 个 App 共 23 MB 像素，TCL MT5879 上解码要 4 个线程合计 1.4–1.9 秒 CPU，墙钟 500–680 ms（改存压缩的原始像素只省约 10%，文件大 1.7 倍，没采用）。现在冷启动只把按保存顺序的前 13 个磁贴（文件夹算一个，读它里面的 App）整张读出来（`LayoutStore.leading`），其余只读文件开头的名字和颜色，先画成纯色占位（`TileArt.placeholder`，在屏幕外），首页出来后紧接着在后台全读（DiagLog「N more tiles in … ms」）。占位个数要从这次加载自己的列表里数：冷启动后按主页键，守护会再起一个 MainActivity，两个首页同时加载，起初把个数记在 `AppCatalog` 里，另一个首页的第二遍把它清零，这个首页就不补读，占位一直留在网格里（小米 MFTR0 上 3 次复现 2 次，改后 4 次都正常）。新装、升级后第一次启动（缓存键不匹配）照旧全读。TCL：tiles 约 530 → 165 ms，首页出来 688–790 → 360–600 ms（多数约 370 ms）。
- **控制中心预热**：每个进程一次，首页空闲 3 秒后把面板以 1% 不透明度画 3 帧、不拿焦点（`HomeScreen` 的 `ccWarm`），第一次打开就不再是第一次绘制。小米第一次打开帧耗时中位数 58 → 33 ms（最慢 95 → 38）；TCL 82 → 14–28 ms（最慢 309 → 36–67）。
- **效果（流畅模式）**：个性化 → 主屏幕 →「效果：自动 / 完整 / 流畅」（`AerialSettings.effects`）。流畅：面板用纯色（壁纸磨砂图的平均色，按玻璃的压暗算，不透明；不用每帧的离屏层），聚焦磁贴不画高光、视差和阴影，不切到更高刷新率。Android 7 以前控制中心背后没有主页截图（#466），每帧重画磁贴；1.48 起流畅模式下那里的时钟和磁贴随遮罩淡出，用户以为桌面没了（#823），已撤掉。「自动」在低端电视上是流畅（`DeviceClass`：固件 low-RAM 标志、内存小于 1.8 GB、Android 6 及以下、两核及以下），别的是完整。小米和 TCL 都不算低端。
- **内存**：`onTrimMemory`（RUNNING_LOW 及以上、后台级别，不含每次离开桌面的 UI_HIDDEN）丢掉壁纸缩略图和聚焦尺寸的磁贴面。
- **诊断报告的 `Frames` 一行**（Android 7+，`FrameStats`，FrameMetrics）：启动 5 秒后的最近 600 帧的中位数、p90、p99、最慢，用户报卡顿时带着自己电视的数字。

## 磁贴图（TileArt）

优先级：手机页换的图（`CustomIcons`）最先，其次是下面第 1 类；第 1 类之后、第 2 类之前是**图标库**（`IconLibrary`）。

**图标库**：官网上现成的 16:9 磁贴图，按包名，一个 App 可以有好几张（索引 v2，#706）。`https://aerial.qust.me/icons/index.json` 是 `{"v":2,"icons":{"<包名>":"p/…"},"choices":{"<包名>":[{"id":"le5inioo","p":"p/<包名>-<sha1 前 8 位>.png","by":"le5inioo"},…]},"credits":{"le5inioo":{"name":"le5inioo","url":"…"},"tvos":{"name":"tvOS app","zh":"tvOS 版",…},…},"names":{"<包名>":{"zh":"云视听小电视","en":"Bilibili","also":"哔哩哔哩 B站"}}}`：`choices` 第一张是默认，`by` 指向 `credits` 里的来源（`name` 加各语言的名字，手机页按语言取）；`icons` 只放默认那张，给 1.90 及以前的版本读。`names` 是 App 的中英文名和别的叫法（`tools/icons/names.tsv`，只收有图的 App、认不准的不写），电视原样记下（`IconLibrary.names`），`api/library/all` 每个 App 带上 `name`，手机页「从图标库选…」用它给没装的 App 写名字、供搜索（装了的用电视上的名字）。图片换了文件名就变，所以 `icons/p/*` 永久缓存、`index.json` 不缓存（`site/_headers`）。电视每次加载完 App 后在后台看一眼（`HomeViewModel.refreshIconLibrary`）：索引最多 12 小时读一次，失败 10 分钟内不重试；装了的 App 的**每一张**候选都下载（手机页要显示），先写 `.part`、能解码才改名，存在 `files/library/`；新图到了 `IconLibrary.version` 加 1，Home 重新加载。卸载的 App 和索引里不再有的图会删掉（只动 `files/library/`，户主自己换的图在 `files/icons/`，不受影响）。磁贴缓存的键里带着所用图片的修改时间、文件名和选择（`IconLibrary.stamp`）。手机页点开一个 App，图标库有它的图时多一组单选：每张候选（「精选图」，右边写来源）/ App 自带 /（换过图时）我换的图片，各带一张小图（`library/<包名>?c=<id>` 是下载的图，`tile/<包名>?art=own` 是 `AppCatalog.ownArt`：固件 App 是 Aerial 自己画的磁贴，其他 App 按自己的横幅或图标画）；`POST api/icon/pick`（`app`、`pick`=`library`|`own`、`choice`=候选 id）删掉手机传的图，记下选择（`icon_library` 偏好的 `use_library` / `use_own`，选的不是默认那张时再记 `choice:<包名>`）。固件 App（下面第 1 类）默认仍用 Aerial 自己画的磁贴，手机页选了「精选图」才换（`AppCatalog.usesLibrary`，手机页的勾也按它打）。选的那张没下载到或索引里没了时，用默认那张。图的来源列在 `tools/icon-sources.json`（按顺序，前面的做默认，`defaults` 可以按 App 另指定）：le5inioo 在 #706 分享的一套（`tools/icons/le5inioo.tsv` 记着每张图对应的包名，`tools/icon-import.py` 下载到 `local/icons/le5inioo/`）、App 自己的 tvOS 版图标（`tools/icon-tvos.py` 下载到 `local/icons/tvos/`）、Aerial 自己画的（`tools/icon-make.py` 按 `tools/icons/aerial.json` 画到 `local/icons/aerial/`：渐变底加白色 Material Symbols 图标，1280×720，只画第 1 类以外的固件 App，比如 TCL 的小T助手、搜索、消息盒子，它们按 App 自己的小图标画出来边角很难看）、当贝桌面 4.1.7 的「美化图标」（`local/dangbei-icons/`）。图片都在 `local/`，**不进版本库**；`tools/deploy-site.sh` 用 `tools/icon-library.py` 生成到 `site/icons/`（也不进版本库），缺任何一个来源目录时拒绝部署，免得把官网上的图删掉。

1. **固件自带的 App**（设置、相册、天气、投屏、应用商店、日历、媒体中心、安全中心、浏览器）用 Aerial 自己画的磁贴：渐变底色加白色实心图标，图标下面垫一层很淡的阴影（`SystemTile` + `Glyphs.kt`），像 tvOS 的系统 App；天气是黄色太阳加白云。图标用 Material Symbols Rounded：SF Symbols 的授权只允许用在苹果平台上，Material Symbols 是 Apache 2.0，风格最接近。这些 App 在小米和 TCL 上都没有声明标准的 App 分类，所以按包名列在 `AppCatalog.SYSTEM_TILES`，每个都注明在哪台机器上核对过；声明了标准分类（`CATEGORY_APP_GALLERY` 等）而且没有横幅的系统 App 也走这条。
2. **精选图标库**（`TileRecipes`）：按包名写的「重绘配方」，只决定怎么用 App 自己的图标，不打包别家的图：
   - `top`/`bottom`：磁贴用品牌色渐变，图标的底板去掉，只留 logo（`cutOut`）；
   - `white`：logo 画成白色，只适合单色 logo 配另一种颜色的底板（WPS、夸克、小米「桌面」）；和 `top`/`bottom` 一起用在整张图片式的图标上时，只按亮度取出图里的白色 logo（Z视介：蓝色晶格上的白色 Z）；
   - `useIcon`：有横幅也不用，横幅上文字太多的 App（当贝市场、阿里云盘TV）；
   - `glyph`：完全用 Aerial 自己画的线条图标，给图标和横幅都只有名字的 App（我的电视）；
   - `keepColors`：不走下面的统一风格，保留图标原来的颜色（当贝市场的浮雕字、T惠购的红丝带）。
   每条都注明在哪台电视的 App 上核对过。改完用 `TileSheet` 出图对比。
3. **TV 横幅**。不够宽的「横幅」（有的 App 把方形图标再声明一次，比如遥遥电视助手）不算横幅。
4. **自适应图标**：背景层铺满，前景层单独保存，倾斜时做视差。前景超出安全区，或背景层自己有图形（Google 时钟的蓝色圆盘），就当整张图标处理。
5. **满底色的方形图标**（大多数国内 App）：底色铺满磁贴，图标边缘渐隐进底色。底色取上下边的中位数，并要求 6 成以上的边缘像素接近它，所以角上的小标（WPS 的「TV」）、碰到边的 logo 不影响判断。上下颜色差太多的（小米视频头条：上白下红）不算底板。
6. **老式图标**（认不出底板的）：放在同色系的斜向渐变上（取图标主色，灰色图标用石墨色），和系统 App 的磁贴一个风格。实心方块（含圆角方块）的图标多半是一整张图（视频头条、HiFi音乐），放大 1.25 倍，让里面的 logo 和别的一样大；方块上下边各自基本是一种颜色、两者又差得不太远（`edgeColors`，渐变可以，黑配橙不行）时，把这两种颜色铺满磁贴，图标边缘的 18% 渐隐进去，看起来是整块磁贴而不是贴在上面的图标（HiFi音乐、华数TV、开唛K歌、Z视介）；否则裁成圆角放在同色系渐变上。1.16 之前垫的是图标自己放大模糊的毛玻璃，看起来像手机图标贴在一块污渍上，已去掉。

**统一风格**（`TileArtFactory.unified`，默认开）：3、5、6 三类从图标生成的磁贴，和系统 App 一样画成「App 颜色的斜向渐变 + 白色 logo」（`unify`），这样磁贴之间不会一块白底一块彩底、logo 有大有小。底板本身是彩色的，就用底板的颜色，但把饱和度和亮度拉到同一个范围；底板是白、黑、灰的，就用 logo 自己的颜色。多色 logo（Geekbench 眼镜上的柱子、阿里云盘气泡里的星星、时尚画报）变白会糊成一团，`multiColor` 按色相分组，有两组以上、每组超过 8% 的就保留原样；和底板同色系的像素是 logo 边缘的抗锯齿，不算一种颜色（小米红底上的白「mi」）。TV 横幅是 App 为电视设计的图，不改。

Logo 的大小统一：先在 256×256 的采样里找出 Logo 的范围，再按面积缩放（同面积正方形的边长 = 磁贴高的 0.5），高不超过 0.6、宽不超过磁贴宽的 0.62，放在正中。这样宽的文字标志和圆形图标看起来一样重，也都留在安全区里，聚焦放大和视差不会碰到边。图标直接按最终尺寸画（不缩放位图），画完再量一次，因为有的 `layer-list` 用的是固定 dp 尺寸，不随 bounds 缩放。图标和横幅都取 App 自带的最高密度（`getDrawableForDensity(XXXHIGH)`），否则 TCL 240dpi 上拿到的是 72px 的图标。

前景层会裁到只剩可见像素，记下它在磁贴里的位置（`TileArt.foreAt`）：磁贴每帧都要画，电视 GPU 的填充率很紧。同时算出主色和 64×36 的环境光背景。所有位图都在 `Dispatchers.Default` 上生成，按包名、`lastUpdateTime` 和磁贴像素宽度缓存。

## 个性化：壁纸、屏保、焦点样式、天气

控制中心的「个性化」打开 `WallpaperSheet`，按「看得到的效果」从上到下分组：壁纸（一行缩略图：航拍、每日一图、我的照片（两张以上时加「每天换」）、6 张内置图 `Wallpapers.FEATURED_BUILTINS`、跟随 App；以前的每日图和其余内置图只在被选中时出现；行下面一条说明跟着聚焦的卡片变）、主屏幕（三张卡片：布局/第二排/底板/App 名称/隐藏的 App；时钟位置和大小；焦点样式和按键声音）、屏幕保护程序（类型和立即开始、开始时间）、天气（只读）。每组卡片下面一条说明：焦点所在那一行的；一行里各选项意思不同的（焦点样式、按键声音、效果、屏保类型）说明跟着焦点所在的选项，不按已选的值（#1782，Lite 同样）。除壁纸外都是 tvOS 设置那样的分组卡片，一行一个设置，左边名称、右边选项；每组下面一条说明，跟着组里聚焦的那一行变（`Group` / `SettingRow`），说明区固定两行高，焦点移动时面板不跳。天气的城市在手机页设置。右边是手机扫码卡片。焦点移到最后一行「关于」时，面板滚到底，让它下面的说明也露出来。

「隐藏的 App」从控制中心挪到了这里：点开是原来的 `HiddenAppsSheet`，返回回到个性化。

## 按键声音

`system/Sounds.kt` 播放电视系统自带的按键音（`AudioManager.playSoundEffect`）：焦点移动和控制中心滑块（音量、亮度）每走一格按方向播 `FX_FOCUS_NAVIGATION_*`，确认和长按打开菜单播 `FX_KEY_CLICK`，返回播 `FX_BACK`（Android 13 以下用 `FX_KEY_CLICK`），在网格边上或滑块到头时播 `FX_KEYPRESS_INVALID`。每台电视听起来和它自己的菜单一样；系统设置里关了按键音（`sound_effects_enabled`）时也不响。小米 MFTR0 用的是 Android TV 那套（`/system/media/audio/ui/android_TV_*`）。1.26 及以前用的是自己合成的音效，用户反馈不好听，已删掉。`MainActivity.dispatchKeyEvent` 把每个按键先交给 `Sounds.onKey`：记下方向键按下的时间和方向，返回键直接出声。`AppTile` 和 `Pressable` 拿到焦点时调 `Sounds.focusMoved()`，只有 250ms 内按过方向键才响，一次按键只响一次，所以打开面板、HOME 复位这类程序给的焦点不出声；唤醒屏保的那一下也不出声。个性化里「按键声音」可以关（`AerialSettings.uiSounds`，默认开）。

- `Wallpapers` 是 Compose 状态单例，只在主线程写。来源：
  - `daily:<date>`：必应 HPImageArchive，`cn.bing.com`，最近 8 张，存在 `files/daily/`；
  - `daily:latest`：一直跟随最新一张；
  - `grad:<key>`：内置壁纸。照 Mac 壁纸的风格自己画的原创图（苹果的官方壁纸有版权，不能放进 MIT 项目）：山丘四张、沙丘两张、海两张、波浪三张、光晕三张，用 Canvas 的路径和渐变在电视上按屏幕实际分辨率生成，光晕先画小图再模糊放大，最后加抖动防色带。旧的 8 张光场改名后由 `Gradients.renamed` 映射到颜色最接近的新图，选过旧图的用户不会掉回默认；
  - `photo:<id>`：手机上传的照片，存在 `files/photos/`，id 是毫秒时间戳的 36 进制；
  - `auto`：跟随 App。
- 首页背景按屏幕实际像素解码，压暗层已经烘焙进去（`Images.shadeForHome`）；网格用的模糊版见「首页」一节。
- 屏保有两条路径：
  1. **桌面内**：`MainActivity` 空闲计时 5 分钟，或在第一行按返回、点「立即开始」→ `vm.screensaverVisible`，同时加 `FLAG_KEEP_SCREEN_ON`，用来压住厂商屏保（小米靠这条）。 空闲计时只在 Aerial resumed 时排、到点再查一次：打开 App 后、新窗口拿到焦点前的几百毫秒里按键仍送到 Aerial，以前会把计时器重新排上，屏保（TCL 上是系统 dream）盖在视频上（#974）。屏保显示时有别的窗口盖上来拿走焦点（厂商热键弹窗），屏保直接结束（#915）。系统 dream 打不开（`dreamCheck`）在同一固件上失败两次后记进 `system` 偏好（`dream_fails_on` / `dream_fails`），以后直接用自己的屏保；dream 出来一次就清零（#915）。「出来」按第一帧算：`SystemScreensaver.noteDreamAsked` / `noteHomeHidden` 记下请求和主页撤下的时刻，屏保第一帧时 `dreamFirstFrame` 算出黑了多久，超过 2 秒（`DREAM_BLACK_MS`）也算失败（`MainActivity.dreamShowedAfter`）。酷开 C10 每次 dream 都要冷启动 SystemUI、黑 1.2–2.7 秒，回到 Aerial 又晚于 1 秒的检查窗口，原来每次开机前 8 次进屏保都闪黑（#915，未真机验证）。
  2. **系统级**：系统自己的 Dream，由 `install.sh` 在使用标准屏保（`screensaver_enabled=1`）的电视上写入 `screensaver_components`（TCL 靠这条）。
- **Amlogic 上只在 App 内取帧**（`FilmFrames.inAppOnly`，#1759 #1485 #1517，2.18 之后）：系统的 codec 列表（`/vendor/etc`、`/odm/etc`、`/system/etc` 下的 `media_codecs*.xml`，按固件缓存在 `wallpaper_frames` 偏好的 `amlogic_decoder`，不用 MediaCodecList 免得在主线程等媒体服务）里有 `OMX.amlogic.` / `c2.amlogic.` 时，影片不用 PixelCopy、也不用媒体服务的 MediaMetadataRetriever，全部改成 `FilmKeyFrame` 在进程内软解关键帧：`fileFramesShut` / `fileFramesJam` 为真，底板走 `filmGlassless`（静止磨砂，进程内每 15 秒换一张），首页停下时取最近的关键帧（`!copySlow` 时；TCL MT5879 仍在安静后 PixelCopy 精确帧）。原因：红米 A85 Pro（ASTR0）和海信 T963D4 都是 Amlogic 安卓 11，「完整」效果下 PixelCopy 读黑、MediaMetadataRetriever 一帧 10–22 秒并报 `ACodec omxError 0x90000001`、SurfaceFlinger `DequeueBuffer time out`，首页画面停住而按键照收；「流畅」不取玻璃帧就不停（#1759 100% / 0%）。`--ez film_in_app true|false` 强制，`--es film_in_app auto` 恢复，下次启动生效；诊断「film glass」一行有 `in_app_only=`。小米 MFTR0 强制打开验证过（停下取帧约 0.5 s，c2.android.avc.decoder）；小米、TCL 自动判断为否（TCL 读到 12 份列表）。**没有 Amlogic 真机验证卡死是否解决。**

- 取帧的三条保护（2026-11-11）：① PixelCopy 前在 `wallpaper_frames` 偏好里记 `copy_under_way`（commit），取完清掉；下个进程看到还在，说明上次死在取帧里，记 `copy_crashed`，这个固件以后不用 PixelCopy（海信 MTK9632 在厂商 YUV detile 里 SIGSEGV，1.92 每 30 秒崩一次，守护被系统推迟 4 小时重启，#1447）；诊断 `film glass` 行有 `copy_crashed=`。② 影片在放、retriever 连续两次两种方式（直接地址、App 分段读）都打不开文件，本进程按 `fileFramesShut` 处理，改在 App 内解码（TCL sugarcane 安卓 8 每次停都 RuntimeException，#1456）。③ `tclExtractor` 安卓 9 起查 `extractors/libmp4extractor.so`，之前查 `libstagefright.so`（插件目录安卓 9 才有，安卓 6–8 原来一律被当成 TCL 的，#1444），偏好键换成 `tcl_extractor_lib`。
- 进程内解关键帧（`wallpaper/FilmKeyFrame.kt`，2026-11-04，#1238）：取不到帧的电视（`fileFramesShut`）离开桌面 3 秒后，在 Aerial 进程里用 Media3 的 `Mp4Extractor` 从 1080p H.264 文件找到最近的关键帧，交给软件解码器（`c2.android.avc.decoder`，没有就用 `OMX.google.h264.decoder`，再没有就用列表里能解这个格式的其他 `OMX.google.*` / `c2.android.*` 软解，乐视 X4-50 安卓 6 只有 `OMX.google.ffh264.decoder`，#1945；只试 `MediaCodecList` 列出的，雷鸟 tcl_m7642 安卓 9 上要一个没有的解码器会让整个进程在系统库里崩掉，#1267）解成图，不经过 mediaserver 的取帧和 TCL 的解析器。读文件走影片缓存（`AerialStream.keyFrame`，不写缓存），同一部片子的索引留在内存里，之后每次只读关键帧（约 200–500 KB）；解帧线程是后台优先级；输出不大于影片本身。TCL MT5879：读 0.2–0.4 s、解码 0.2–0.5 s、转 RGB 0.1–0.15 s（两个像素共用一次色度、查表限幅）；小米 MFTR0 约 0.7–1 s。补上帧后回桌面就是离开时的画面；还没补上（离开不到约 4 秒、没网络）时不再黑屏等影片，影片改从静帧自己的时刻接着放（`goOnFromPicture`，代价是重放一小段）。存静帧（`Wallpapers.useLiveFrame`）改成先做 JPEG 和磨砂、最后一次性换上图和时刻，`wanted` 不再成立就丢弃，避免「时刻已更新、图还没换」时被看到。这类电视上影片播放时每 15 秒解一张 320×180 的小帧给玻璃（`IN_APP_GLASS_EVERY_MS`，掉帧保护照旧），第一排底板改成静止图片那种烘焙玻璃（`Plate(stillOverFilm)`），控制中心和个性化用最新的影片磨砂（`Wallpapers.filmFrost`），只在还没有任何静帧时才是纯色。
- 杜比视界等另一种格式的屏保回桌面（`SaverFrames`，2026-11-04，所有电视）：以前回来黑屏等影片（TCL MT5879 约 2.3 s，小米 MFTR0 约 1.1 s），因为静帧是屏保前的另一个镜头。现在屏保期间在进程内解屏保影片的帧（软件解码，不占屏保的杜比视界解码器；MFTR0 只有一条视频通道）：定时进屏保时在 `AerialStart.prepareAhead` 里提前解起始帧，按键进屏保时屏保一开始就解；之后固定每 5 秒解一张「当前位置 + 半拍 + 0.8 s」的关键帧（10 分钟后每 15 秒），屏保换片时立刻补一张。两张（起始帧、最新一张）连同磨砂留在内存里，回桌面时取同一部片子里离屏保位置最近的一张，用 `Wallpapers.applyLiveFrame` 立刻换上（JPEG 和烘焙之后另写），影片从这张关键帧的实际时刻接着放；都不合适时用屏保前的静帧接着放，也不黑屏。两台实测 8 次回来与屏保最后画面相差 -2.3 到 +1.2 s。代价：按键进屏保时屏保第一帧可能晚 0.5–1 s（解码在系统解码进程里，不受我们的优先级影响），屏保前 10 分钟每 5 秒约 450 KB 网络和 0.6–1 s 解码，内存约 16 MB。杜比视界和 SDR 本身看起来不一样，这个改不了。
- 壁纸影片不改显示刷新率（`VideoWallpaper` 的 `videoChangeFrameRateStrategy = OFF`，2026-11-03）：Media3 默认在能无缝切换时按片子的帧率投票，TCL MT5879 放 29.97 fps 的航拍时从 60 Hz 切到 120 Hz，首页每帧只剩 8.3 ms。屏保自己开的播放器（`Screensaver.kt`）照旧。
- 我的视频当壁纸（`Wallpapers.VIDEOS`，`ui/home/VideoWallpaper.kt`，#410 #583）：用手机页上传的屏保视频（`ScreensaverVideos`），静音、裁满全屏；`videos:mine` 依次轮播全部，`video:<id>` 只循环那一个（#762，壁纸行每个视频一张卡，两个以上才出「轮播」卡，手机页同）；播放规则同航拍壁纸。停下时和航拍一样分两种（#1251）：控制中心、个性化、首页长按菜单这类不模糊首页的面板下（`HomeScreen` 的 `filmStandsIn`），暂停的视频直接留着当背景，不取帧；到了文件夹这类磨砂面板、进 App、或 `KEEP_STOPPED_MS` 内没按键，才换成图片。取帧顺序（`VideoWallpaper.frameOf`）：PixelCopy（`copyFrame`）→ 在 App 里用软件解码器解最近的关键帧（`AerialStream.keyFrameOfFile` → `FilmKeyFrame`，只支持 MP4 里的 H.264 / HEVC，2026-11-18 起加 AV1，但要电视列出 AOSP 的 AV1 软件解码器，TCL MT5879 只有硬件的 `OMX.MS.AV1.Decoder`）→ 播放器已放开时才用 MediaMetadataRetriever 读文件（它也要占一个硬件解码器；TCL 的 extractor 上不用）→ 片子的封面图（海报：TCL 解析器或 `filmGlassless` 时也改用 `FilmKeyFrame` 读第一帧关键帧存成 `poster.jpg`，失败的片子这次运行里不再试；以前直接落到第一张内置渐变，#1622）。存成 `files/video-frame.jpg` 做壁纸图片，位置记在 `video_film`/`video_at`（`Wallpapers.videoSpot`）；关键帧用它自己的时间，视频从那里接着放。放开播放器（进 App、屏保）时如果图片的位置落后超过 1.5 秒，在 App 后面补一帧（`letGo`），回来时播放器最多等它 1.5 秒。播放出错先重试同一部，连续 3 次才换下一部，6 次后停在图片上；出错时遮罩立刻收起，露出图片而不是黑的视频层，再出画面时淡回来。以前出错就把这部片子从列表里删掉。上传或删除后 `Wallpapers.videosChanged` 刷新；取帧的那段视频被删时清掉帧文件；选中的那个被删时改成轮播，一个都不剩时改回每日精选。帧文件只有一份：选单个视频时，只有帧来自它才用（`videoFrameIsOf`），否则图片是它的开头一帧，播放也从头开始。 屏保也选「我的视频」时一镜到底，和航拍一样（`saverCarriesWallpaper`，`SaverCarry.Video`，`VideoWallpaper.hold`，2026-11-08）：焦点在第一排、没有浮层，或视频正在显示时，屏保不另开播放器（`VideoSaver`），壁纸的播放器接着放，磁贴淡出、时钟移到角上（按「屏保显示时间」决定留不留）；左右键在壁纸自己的列表里切（`HomeVideo.skip`，单个视频时从头再放）；唤醒后视频照常停在当前画面。画面保持壁纸的裁满，不在中途改成屏保的完整显示。TCL 这类 Aerial 是系统屏保的电视，`MainActivity.startScreensaver` 以前对视频壁纸会转去系统 Dream（新窗口、新播放器），现在和航拍一样留在主屏幕。不能接着放时（10 秒内没动起来、图片已接管且焦点不在第一排，比如打开了文件夹；或系统 Dream），`VideoSaver` 另开播放器，但仍是同一段：按壁纸的列表和顺序（不再打乱），从壁纸所在的视频和时刻开始（`HomeVideo.start`：Home 的播放器还在就读它，Dream 时 Home 已暂停就读 `letGo` 记下的 `Wallpapers.videoLeftSpot`，再不行用图片那一刻）；放的过程中像航拍的 `SaverFrames` 一样在 App 里软件解关键帧（`VideoSaverFrames`：1.5 秒后第一张，之后每 5 秒解「当前位置 + 半拍 + 0.8 秒」，10 分钟后每 15 秒，换片立刻补），屏保结束时把最后一张用 `Wallpapers.applyLiveFrame`（现在也收视频）换成壁纸图片，壁纸从这一帧的时刻接着放。换图的时机：主屏幕自己的屏保在开始淡出时（`leaving`）；Dream 的窗口在 Home 回来之后才销毁，所以壁纸重新打开播放器前、Home 回到视线时（`VideoWallpaper` 的 `keep`）先取这张，否则设成一直动的壁纸会先从屏保前的位置开播（TCL MT5879 实测：屏保到 38 秒，回来从 17 秒放）。解不出来（4K HEVC 超时、没有软件解码器）就和以前一样回到屏保前的画面。壁纸不是视频时，屏保照旧打乱顺序放全部视频。 带旋转的视频（手机竖拍，以横屏存、记 90°）画面视图按视频自己的比例放大到盖满屏幕、居中（`coverShape`、`FilmShape`），因为解码器自己的裁切会把它整帧压扁（小米 MFTR0、TCL MT5879）；其他视频照旧全屏视图加解码器裁切，因为视图比屏幕大时，系统任务快照会把整帧压扁。`FilmKeyFrame` 解出的帧也是先转正再居中裁，所以图片和画面对得上。
  - 进 App（`behindApp`，不是屏保）时和影片壁纸一样先暂停在当前帧、把这一帧变成图片再放手（`leaveOnPicture`，最多 2.5 秒，取不到照旧）：原来立刻放手，露出上次停下时的旧图，App 打开动画盖在上面像闪了一下（小米 MFFU0，#891）。
- 信号源画面当壁纸（`source:<TvInputInfo id>`，`ui/home/SourceWallpaper.kt`，#267，参考 @chikwok 的 tv-preview 分支）：只列 Android 自己列出的 HDMI/DP 输入（id 里有 `/`；TCL、创维等 Aerial 自己拼出来的信号源不行），`HomeViewModel.arrange` 调 `Wallpapers.setSources`。透传 TvView，挂上 0.8 秒后再 tune；`WEAK_SIGNAL`（机顶盒还在开机）按 3/5/10/15/20/30 秒重试，之后放弃；Aerial 不在前台或屏保出现时释放 TvView（屏保的影片和它抢同一条视频通道）。画面不能复制或模糊，图片和磨砂用深色内置图 `hills_night`；有画面时 `cover` = 1，第一排加压暗；进网格时和其他壁纸一样，随滚动盖上磨砂压暗的背景（直通画面是硬件图层，没法真的模糊）。壁纸行里排在最后（`WallpaperRows`），手机页单独一组「信号源」。没有声音（第三方 App 拿不到透传音频）。小米 MFTR0 上验证了无信号时的深色背景和重试；有画面的情况本仓库还没在真机上看到（Apple TV 在待机）。
- 天气开关（`AerialSettings.showWeather`，#472）：主屏两种时钟和时钟屏保都不画天气，天气照常获取。
- 屏保时间（`AerialSettings.screensaverClock`，#240）：照片屏保上的时间；航拍壁纸接着放成屏保时，主屏时钟移到屏保位置的过程中淡出（`toSaverClock`）。大时钟只有时间移过去：日期和天气按下返回就 400ms 淡掉（`ShelfClock` 的 `away`，`Motion.EaseOut`），这时 2 秒 EaseInOut 的时间才走了约 5%；唤醒时时间单独按 `CLOCK_BACK_MS`（1 秒 `Motion.EaseInOut`，`HomeScreen.clockToSaver`）回到原位，磁贴等仍是 650ms EaseOut；日期和天气等时间走完七成（700ms）再 400ms 淡入。这两行的淡入淡出用 `ModulateAlpha`：默认的离屏缓冲和 `capBox` 一样大，中文上下沿、天气图标和阴影超出盒子，淡的过程中被裁掉，淡完才「展开」，户主在电视上看到过（`screenrecord` 只抓到一两帧中间态，录屏里看不出）。时间以前跟着 650ms EaseOut 回来，唤醒时每帧 45–57ms，2–3 帧就回到原位，看着像跳回去。1.52 时它们跟着 `toSaver` 进度原地淡出，时间从日期中间升过去，加上小米 MFTR0 后台播 4K 影片时主页动画只有 8–10 fps（`gfxinfo` 每帧中位约 100ms，GPU 60–70ms；1.52 正式版、小时钟、不播时钟动画都一样），户主看着像日期和天气被一截截切掉。屏保文字防烧屏（#416）：时间和地名每 2 分钟换一个偏移（横向 ±24dp、纵向 ±14dp），6 秒缓动过去（`saverDrift`），主屏时钟接着当屏保时钟时也跟着偏移；时钟屏保本来每分钟换位置，不受影响。

## 手机配置（PhoneServer）

NanoHTTPD 监听 8790 端口，路径前缀是 8 位随机令牌（每次打开面板都重新生成，二维码里带着）。只在壁纸面板打开时运行，关闭后再保留 5 分钟。接口：`GET /` 页面、`GET api/state`、`GET thumb/<id>`、`POST api/wallpaper|screensaver|delete`（表单）、`POST api/upload`（multipart，可多张）；`GET tile/<包名>`（磁贴现在的样子）、`POST api/icon`（multipart：`app` 加一张图片）、`POST api/icon/reset`、`POST api/weather/city`（`name`）、`POST api/weather/auto`、`POST api/folder/name`（`id`、`name`，Home 活着时经 `AppCatalog.renameFolder` 改名）、`POST api/app/name`（`app`、`name`：App 存进 `AppNames`，信号源存进 `SourceLooks`）、`POST api/source/pin`（`id`、`pinned=1|0`，经 `AppCatalog.pinSource`）、`POST api/layout`（`op` = move / movein / hide / unhide / folder / unfolder / ungroup，加 `key`、`target`、`folder`，经 `AppCatalog.layout`）。页面底部四个标签（壁纸、屏保、主屏幕、更多），操作单张照片或单个磁贴用底部弹层。页面在 `assets/web/index.html`。

- **自定义图标**：图片裁成 16:9、1280×720 存成 PNG，有这张图的 App 直接当横幅画（`AppCatalog.entry`，排在系统 App 自绘磁贴前面）。磁贴缓存的键里带着图片的修改时间；`CustomIcons.version` 给 Compose 用；`HomeViewModel` 用 `CustomIcons.onChange` 回调重新加载 App（PR #997：Compose 窗口停着时手机上传也要通知到；这个文件和 Lite 共用，不能用协程/StateFlow）。手机页的磁贴预览 `/tile/` 有自定义图时直接读保存的图，`Cache-Control: no-store`。电视上的长按菜单里有「恢复默认图标」。包名必须是已安装的 App，同时也保证它是一个合法的文件名。
- **文件夹**（像 tvOS）：长按菜单「移到文件夹」→ 选已有的文件夹或「新建文件夹」。新文件夹占这个 App 原来的位置，名字按 App 自动起（系统 App 叫「系统应用」，其他叫「文件夹」，重名加数字），可在文件夹的长按菜单里从预设名字（`folder_names`）中改；电视上没有好用的输入法，所以不做自由输入。文件夹在 `LayoutStore` 的排序里占一个 `folder:<id>` 键，里面的 App 不再出现在排序里；存成 JSON（`folders`），只记包名。文件夹磁贴是 `folderEntry`，画面是 `TileArtFactory.forFolder`：半透明底板上三乘三排最多九个 App 的缩略图，只在里面的 App 变了时重画。打开文件夹是全屏的 `FolderView`：主屏模糊变暗，上面是名字和同样大小的磁贴；在里面长按，菜单第一项是「移出文件夹」（放到文件夹后面）而不是「移动」，关掉菜单回到文件夹。最后一个 App 移出后文件夹自动消失；「解散文件夹」把里面的 App 按顺序放回文件夹的位置。浮层（菜单、文件夹）关闭时，Compose 会先把焦点交给浮层下面的磁贴，所以打开时记下要回到哪个磁贴（`focusAfterOverlay`、`FolderView` 的 `menuKey`）。小米 MFTR0 上验证过：新建、放入、打开、文件夹里的菜单、重命名、移出、解散，测完排列和原来一样。
- **天气**（`Weather`）：Open-Meteo 的实时天气接口和地名查询接口都不需要 Key，国内能访问。城市优先用手机页里设置的；没设置时用 ipinfo.io 按 IP 定位，每天最多一次。整个家庭网络走代理时 IP 定位会定到别的国家（家里的网络就会定到新加坡），所以手机页会显示定位结果，让用户改。回到主页时刷新，最多每小时一次；最近一次结果缓存 3 小时，开机后先显示缓存。老系统不信任 Let's Encrypt 的根证书，HTTPS 失败时改用 HTTP（`network_security_config.xml` 只对这几个域名放行明文）。

## 升级（update/Updates.kt）

版本检查由 `UpdateCheck` 管理（#912）：原有的主页／网络事件 3 小时、打开控制中心 10 分钟成功缓存不变，不新增成功后的周期轮询。失败后在桌面前台按 30 秒、2 分钟、10 分钟、30 分钟退避重试（封顶 30 分钟）；离开桌面暂停计时回调，返回时按单调时钟判断是否到期。网络恢复可提前失败重试，合并重复事件且两次请求开始至少相隔 5 秒；所有入口共用在途请求去重，强制检查也不叠加请求。失败或无效版本响应保留原有版本缓存和成功时间。`AerialUpdates`、`DiagLog` 和诊断报告记录检查结果、跳过原因及重试状态，只记录异常类型，不记录响应内容或异常中的地址。此项尚待真机验证，不代表已复现或修复报告人的全部漏提示情形。

控制中心「有新版本」→ 升级页：

- **更新内容**：`tools/deploy-site.sh` 用 `tools/release-notes.py` 把最近 12 个 GitHub Release 的说明整理成 `download/notes.json`（`{"releases":[{"v","zh":[…],"en":[…]}]}`，约 30 KB，新的在前）。发布说明有两种写法（「## 中文 / ## English」两节，或每条中文下面缩进一行英文），标题只有一种文字时按标题分，标题两种都有（「## 修复 / Fixes」）时按每行的文字分；只留列表项，去掉 Markdown 和以 `Aerial Lite` 开头的条目。电视发现新版本后读一次（`Updates.loadNotes`，和 version.txt 一样走 `LegacyUpdateTls`），连同版本号存在 `updates` 偏好里，以后从缓存读；文件里还没有这个版本（官网晚一次部署）就不存、不显示。升级页在状态文字下面列出这台电视的版本之后、到新版本为止的每一版（`ReleaseNotesParser.parse`），系统语言是中文显示中文，其他语言显示英文，某一版缺一种就用另一种。条目不是按钮：从「下载并安装」按下键聚焦整块（浅色底），上下键每次滚 64dp，到顶或到底再按就照常移走焦点；右边细条表示位置；内容放得下时不能聚焦。最高 164dp，二维码仍在下面。官网没有 notes.json（旧部署）或读失败时，页面和以前一样。小米 MFTR0 实测（临时把版本号设成 1.76、notes.json 从局域网读）：显示 1.77 的 16 条，Lite 那条已去掉，下键滚到底、上键回到按钮，重启后不再请求。

- **旧固件存储权限**：Android 6 上只有外部更新目录不可写、且缺少读或写存储权限时，才请求两项权限；允许后再点一次「下载并安装」。声明限制到 API 23，Android 7 及以后继续用内部缓存，不请求存储权限。MiTV4-ANSM0（Android 6.0.1）独立 release 测试工具验证：仅授予写权限仍无法创建目录，同时授予读、写权限后可写入官方 1.56 APK，系统安装器可解析并显示更新确认页；该安装器没有接收 `content://` APK 的入口，因此保留旧系统的外部缓存 + `file://` 路径。尚未用官方签名的新版本验证完整覆盖升级。

- **下载并安装**：先从官网 `download/MiTV.apk` 下载，失败再从 GitHub `releases/latest/download`（不用第三方 GitHub 代理）。下载后检查包名、签名（和这台电视上的 Aerial 比）和 versionCode，不对就不打开安装器，并在页上说明原因（`Updates.Failure`）。改过包名的版本（OPPO）不显示按钮。
- **旧系统更新 TLS**（#871）：Android 5.0–6.0 的版本检查和 APK 下载连接用 `LegacyUpdateTls`，在系统根证书之外额外信任随包的 ISRG Root X1（`raw/isrg_root_x1.pem`，来源 `https://letsencrypt.org/certs/isrgrootx1.pem`，DER SHA-256 `96bcec06264976f37460779acf28c5a7cfe8a3c0aae11a8ffcee05c0bddf08c6`）。只给这两个更新连接设置 socket factory，不改全局默认值、主机名校验或其他网络功能，Android 7 起沿用系统设置。MiTV4-ANSM0 / Android 6.0.1 上以 ADB shell 运行生产信任管理代码对比：官网版本地址两者均 HTTP 200；GitHub APK 跳到 `release-assets.githubusercontent.com` 后，系统信任库报缺少根证书，补充后 HTTP 200 并能读取 APK 数据。没有用本地签名覆盖电视上的官方 Aerial，完整应用内覆盖升级仍需官方签名版本验证。
- **安卓 9 及以上先用安装会话**（`Updates.installBySession`；#723 时从安卓 13 起，1.72 改成 9 起）：会话里除了 `aerial.apk`，还写入新包自带的 `assets/aerial-dm/28.dm`（安卓 9–11，profile 格式 010）或 `31.dm`（12 起，格式 015），作为 `aerial.dm`。系统安装时就按 Baseline Profile 编译（`speed-profile`，`install-dm`）。系统安装器不读 APK 里的 `assets/dexopt`，后台编译要等设备空闲，电视开着时等不到，所以不带 `.dm` 的升级会一直不编译，主线程慢约一倍（[PERF-2026-10-30.md](PERF-2026-10-30.md)）。两份 `.dm` 由 `app/build.gradle.kts` 的 `DexMetadataAssets` 从 AGP 的 `dex_metadata_directory` 拷来，并加上 `manifest.json`（小米安卓 14 没有它就报 `INSTALL_FAILED_BAD_DEX_METADATA`）。安卓 12 起 `setRequireUserAction(USER_ACTION_NOT_REQUIRED)` 加权限 `UPDATE_PACKAGES_WITHOUT_USER_ACTION`：自己更新自己时不弹确认页。小米 MFTR0 没有会话确认页（`CONFIRM_INSTALL` 找不到 Activity），不这样做就只能退回 `ACTION_VIEW`。安卓 13 起声明 `PACKAGE_SOURCE_OTHER`（#723：`ACTION_VIEW` 的安装记成本地文件，`ACCESS_RESTRICTED_SETTINGS` 变 deny，TCL T966D5 上守护随之被关；已经是 deny 的不会变回来）。失败时逐级退回：写会话出错或系统报 `DEX_METADATA`，只带 APK 再开一次会话；会话失败、或者没有确认页（#827），退回下面的 `ACTION_VIEW`。TCL MT5879（安卓 11）的会话会弹系统确认页，也能通过 TCL 的验证器。会话装过以后，安装来源变成 `com.csc.mitv`。
- **会话无响应兜底**（#1004、#1162；后者补丁未真机验证）：海信 VIDAA_TV 的安卓 9 / T963 和安卓 14 / MT9655 都有提交后既不回复、也不安装或弹确认页的报告。`Updates.awaitSession` 区分等待会话结果和等待确认页：安卓 9–11 等 8 秒，安卓 12+ 等 120 秒，给免确认安装和 dex 编译留时间，但只在 Aerial 自己是安装来源时（`mayInstallSilently`：别的安装来源下系统一定会问，也等 8 秒）；收到需要确认的回调后，改为等待确认页让主页 `onPause`，上限仍为 4 秒。确认页盖住主页后 1.5 秒内主页就回来、再过 1.5 秒会话没有任何答复，算确认页没起来（大眼橙 C3 Ultra 的安装器读确认页的 data 时 NPE，#1482），放弃会话走 `ACTION_VIEW`；正常取消或按返回，系统会答复 `STATUS_FAILURE_ABORTED`，不受影响。无响应超时只放弃本次会话，忽略它的迟到回调，再用缓存 APK 走 `ACTION_VIEW`。主页在后台时延后到 `onResume` 才执行超时兜底；此时收到的确认请求也保留到回桌面再打开，4 秒从实际启动确认页才开始计时。普通离开/返回、关闭升级页都不清掉等待中的会话，避免重复提交。提交后显示 `Install.Waiting`，只有启动系统安装器或请求确认后主页确实暂停，才显示 `Install.Opened`。120 秒是兼容性折中，不是所有固件完成安装的保证；要回归海信问题机型和正常免确认升级的电视，尤其留意 `ACTION_VIEW` 对守护授权的影响。
- **交给系统安装器**（安卓 8 及以下，以及会话不行时）：用 `ACTION_VIEW` + FileProvider（`res/xml/update_files.xml`，Android 7 以下用 `file://`）打开系统安装器。TCL 的安装校验原以为只放行由 `com.android.packageinstaller` 发起的安装（`ACTION_VIEW` 时发起者就是系统安装器，和当贝一样）；1.72 实测 MT5879 上会话安装也能通过。要 `REQUEST_INSTALL_PACKAGES`：小米有「安装未知应用」设置页，没开时跳过去；TCL 没有这个页面，靠 `install.sh` 用 `appops set … REQUEST_INSTALL_PACKAGES allow` 放行。
- **没编译时自己重装一次**（`update/SelfCompile.kt`，2026-10-30）：U 盘、当贝、多屏互动、手机 ADB 工具装的，以及 1.71 → 1.72 那次升级，装完都没编译（`base.odex` 约 50–95 KB，编译好约 8 MB）。安卓 9+ 上 Aerial 启动时读 `odex` 大小（`SelfCompile.odexBytes`，诊断 `Compiled` 行也用它），小于 1 MB、APK 里有 `.dm`、这个版本还没试过，就用同一个会话（`Updates.reinstallSelf` → `commitSession`）把正在运行的 APK（`applicationInfo.sourceDir`）带上自己的 `.dm` 再装一遍。同版本覆盖，数据和 ADB 授的权限都保留。不论成败每个版本只试一次（偏好 `self_compile` / `tried_version`），失败只记日志，不走 `ACTION_VIEW`（那样带不了 `.dm`）。没有 `odex` 文件时（`cmd package delete-dexopt` 后）当作不知道，不做。
  - 安卓 12+：自动。Aerial `onStop` 后 20 秒还没回到前台才做（`AUTO_DELAY_MS`），不弹确认；这次会话万一要确认，放弃，不在别的 App 上面弹框。小米的设置页是半透明的，Aerial 仍算可见，要等它真正被盖住。小米 MFTR0 实测：云视听极光、小米屏保在前台时重装约 8 秒，`speed-profile / install-dm`，8.4 MB，守护正常；重装中途按主页键，先进 PatchWall 约 5 秒，然后守护把 Aerial 拉回来。
  - 安卓 7–11（2026-11-03 起，先于下面那一行）：同样在 Aerial `onStop` 后 20 秒，直接请系统的 PackageManager 编译 Aerial 自己（`update/PackageCompile.kt`）：对 `package` 服务发 shell 命令事务（`IBinder.SHELL_COMMAND_TRANSACTION`，和 `cmd package compile` 同一个入口），参数 `compile -m speed-profile -f com.csc.mitv`，用 Aerial 自己的 uid、只编自己，profile 用 ProfileInstaller 首次启动时写好的那份；还是没编译就再用 `speed`。安卓 12 之前 `performDexOptMode` 只拦即时应用，12 起只认 system / root / shell（那里不走这条，用上面的重装）。不重装、不弹框、当前进程不受影响，下次启动用编译后的代码。每次安装只请求一次（偏好 `system_install` 存这次安装的 `lastUpdateTime`：多屏互动常推同一个版本，按版本记会漏），结果写进诊断 `Compiled` 行（`package manager: …`）。失败了 9–11 才出现下面那一行。为什么要它：1.73 之后的诊断报告里，系统安装器装的 9–11 电视 12 台里 10 台没编译，重装那一行在小米上走不通（MTEQ0 确认页拉不起来，`-1` = `STATUS_PENDING_USER_ACTION`；MFTP0 2 秒内被自动拒绝），创维 8R134_A7D 把第三方装包拉黑。网易云音乐在 12 以下也这么做。用隐藏接口这一点户主 2026-11-03 同意了。TCL MT5879（安卓 11）实测两次：多屏互动装完 93 KB，切到 AIDA64 20 秒后 9–10 秒编完，8.9–9.1 MB，没有任何提示；影片下首页移动，启动后第一组中位 20.5 → 11.0 ms（主线程 6.2 → 3.1 ms），控制中心 p99 150 → 69 ms，JIT 热起来以后差不多。安卓 9 模拟器（aerial28）上调用成功（`Success`，系统按 force 跑了 dexopt），但那个镜像连安装时都只编到 `extract`，看不出效果。测试：`ConfigReceiver --ez system_compile true` 立刻请求。
  - 2026-11-11 起 Aerial 自己的屏保开着 20 秒后也请求一次（`SelfCompile.onScreensaver`）：一直停在首页的电视没有「别的 App 在前台 20 秒」这个时机（TCL sugarcane 安卓 8，1.93 升级后首页加载 19.7 秒，#1456）。TCL MT5879 多屏互动装完 93 KB，屏保开 20 秒后 14 秒编完、9.2 MB。
  - 安卓 9–11：要确认，所以控制中心多一行「让 Aerial 更流畅」（`SelfCompile.offered`），点了弹系统安装确认页。TCL MT5879 实测：多屏互动推送装完 95 KB → 点这一行、确认 → TCL 桌面约 10 秒 → 回到 Aerial，`install-dm`，8.3 MB，TCL 的两个无障碍服务和守护都在。
  - 测试：`ConfigReceiver --ez self_compile true` 清掉「已试过」并立刻做。小米把 `compile -m verify` 改成 `speed-profile`，要模拟没编译就用不带编译的 `adb install -r`。
- **装完回到 Aerial**：安装会杀掉 Aerial 的任务，露出底下的东西（小米上是 PatchWall 的详情页，不是原桌面的 HOME Activity，守护原来的规则不管）。所以打开安装器前记下时间（`GuardSetup.noteInstallerOpened`，用 commit 立刻写盘），新进程的守护在 15 分钟内看到原桌面的任意页面就拉回 Aerial；在安装器里取消、回到 Aerial 时清掉这个记录。
- **二维码**：装不上的电视（以及 1.31 及以前的版本）还是要再运行一次安装命令。升级页不再显示长命令，而是一个二维码，打开 `https://aerial.qust.me/update/#v=…&f=…&tv=<局域网IP>`（参数放在 `#` 后面，浏览器不会发给服务器），页面上先是 Agent 提示词，再是电视上的按钮说明和可复制的安装命令。
- 测试：`ConfigReceiver --ez check_update true` 立刻检查新版本；`--ez update_test true` 让「下载并安装」改用 `Android/data/com.csc.mitv/files/update-test.apk`（到 Aerial 重启为止），发版前就能测整条流程。做法：装一个只把 `versionName` 改低的包，推一个带新代码的包当 update-test.apk。shell 写不了 `Android/data` 的电视（TCL MT5879）用 `--ez update_test_self true`：重装 Aerial 自己正在运行的 APK。

## 诊断报告（system/Diagnostics.kt）

给维护者没有的电视用：机型、固件指纹、屏幕和内存、HOME 解析和所有候选、守护看着的原桌面、守护和通知监听的状态、各项授权、屏保和按键音设置、TCL 的开机进入（`boot_app_*`，有这两项或 `install.sh` 记过原值时才打印；App 自己写不了这两项私有系统设置，#1781）、亮度、`TvInputManager` 的输入和 Aerial 显示的信号源、Aerial 认识的厂商包（只列这些，不列全部 App）、天气状态（`Weather.diagnostics`：有没有显示、上次取到和尝试的时间、结果、是否还在请求，不含城市和坐标，#1506）、DiagLog 最近 150 行、本进程 Aerial 各 tag 的 logcat（不含 AerialWeather，里面有城市）。日志里的 IP、MAC、手机页令牌打码。不收集账号、序列号、Wi-Fi 名称、天气城市。

三个出口：手机页 `GET api/diagnostics`（页面最下面「反馈问题」，可复制，局域网 HTTP 没有 `navigator.clipboard`，用 `execCommand`）；`adb shell dumpsys activity com.csc.mitv/.MainActivity report`；`tools/report.sh` 在它前面再加只有 shell 能读的：getprop、包信息和 appops、HOME 候选和 role、相关 settings、无障碍绑定、tv_input 硬件、系统服务里关于 Aerial 的 logcat（只按 tag 取：小米应用商店会在日志里打印已装 App 列表）。

首页不在、拿不到 MainActivity 的 dump 时：`adb shell dumpsys activity service com.csc.mitv/.system.DiagLog` 之类由 `Diagnostics.kt` 自己注册的入口，或直接用 `tools/report.sh`。

## 机型修正（system/DeviceProfile.kt）

框架看不出来、只能按机型写的修正，以数据形式放在 `assets/devices.json`：按 `ro.product.model` 匹配，第一条命中的生效，`buildMajorBelow` 限定 `Build.DISPLAY` 第一个数字低于它的固件。字段：`hidden`（不显示的硬件编号）、`labels`（改名）、`xiaomiSources` / `xiaomiFallbackSources`（小米播放器的信号源编号，后者只在固件没有 `hdmiN_order` 时用）、`ignoresPictureBacklight`（有 `picture_backlight` 但不跟着变，亮度交给电视自己的滑块；`Brightness` 和 `MitvPanel` 都看它）。信号源按 TvInputInfo id 末尾的 `HWn` 编号。每条的 `note` 写明是哪台电视、哪个 issue 验证的。Lite 构建时复制 `DeviceProfile.kt` 和 `devices.json`。

**这台电视自己的修正**（`system` prefs 里的 `device_profile`）整段替换内置的那一条，所以 Agent 在电视上试出来的 JSON 原样就是要加进 `devices.json` 的内容。电视上没有修改它的界面：1.59 有过控制中心里的「校正信号源」，用户在上面不知道该选哪个编号，户主决定去掉（2026-10-27），适配只走 Agent 和提交诊断，不改变日常使用。

- ADB：`ConfigReceiver --es device_profile '<json>'`（`default` 回到内置），`--ez list_sources true` 以 JSON 列出信号源（含隐藏的、硬件编号、固件名、小米编号），`--es open_source <id>` 按磁贴的方式打开一个信号源（passthrough 没有 Activity 接时和磁贴一样退到 `openInputPicker`，#1483）。通过 `adb shell` 传带空格的 JSON 时，整条命令要放进一对引号里（`adb shell "am broadcast … --es device_profile '{\"6\":…}'"`），否则远端 shell 会吃掉引号。
- 诊断报告末尾的 **Device profile** 一节输出当前生效的 JSON 和来源（`BuiltIn` / `ThisTv` / `None`）；手机页「去 GitHub 反馈」预填型号、版本，来源是 `ThisTv` 时把那段 JSON 填进 issue 表单的 `profile` 字段（GitHub 表单支持按字段 id 用 URL 参数预填），诊断全文复制到剪贴板。

`bootStockMs`（#902，微鲸 WTV43K1J）：开机时守护先让原厂桌面在前台露出来，从它的窗口事件算起这么多毫秒后再接管（没有窗口事件时等 20 秒和这个值里较大的，上限 45 秒，#1071），给要靠原厂桌面露脸才结束开机的固件用。

`filterHomeAlways`（#684，红米投影仪 4 mt5873）：守护在屏幕亮着时一直过滤按键、自己处理主页键，不管前台是谁（不受安卓 12+ 只在 Aerial 前台时过滤、小米 `backOnPause` 的限制；手柄、鼠标、海信的例外照旧）。给按主页键会强停前台 App 的固件用，代价是按住音量只走一格，所以不内置进 `devices.json`，只在户主同意时用 ADB 写进这台电视。2026-11-11 起 Aerial 是默认桌面时也过滤（原来被「默认桌面不过滤」挡掉，酷开 8R39_K5C 写了无效，#1462）；2026-11-12 起 `onKeyEvent` 在默认桌面时也不再把 Home 交还系统（1.94 只开了过滤，Home 照样交回去，酷开照样闪）。

`neverFilterKeys`（#115，乐视 X4-40 安卓 6）：守护完全不过滤按键（报告人对比：一次方向键跳 2–5 格，连系统设置的列表也跳，去掉过滤后正常），默认关、不进 devices.json，要户主同意后用 ADB 写。代价：主页键交给系统，先露一下原桌面，部分电视回 Aerial 要 5 秒。

`ignoresScreenBrightness`（#895，酷开 5S09_A3）：`screen_brightness` 写得进、`mActualBacklight` 也跟着变，但面板不变；控制中心不画亮度条，改为打开电视的图像设置（`openPictureSettings`，老酷开是 `com.tianci.setting` 的图像与声音）。

小米播放器兜底（框架没列 HDMI 的小米电视）的编号顺序：机型档案里 `labels` 写成「HDMI n」且有 `xiaomiSources` 的，先用它；然后才是 `hdmiN_order`；都没有就 22 + n。小米电视 4 固件 22.8 起 `hdmiN_order` 按 droidlogic 编号，和面板上的是反的（#923）。框架列出的 droidlogic HDMI（`com.droidlogic.tvinput/…/HWn`，标签「HDMI n」）也先看固件自己的 `hdmiN_order`（23–25），源号和名字都按它，再看机型档案的 `xiaomiSources`：小米 4A（MiTV4-ANSM0 22.10.20）这块板 HW5 就是面板 HDMI 1、`hdmi1_order` 23，型号表按反过来的板子写的，HDMI 1 被叫成 HDMI 3、打不开（#1906，`SystemProbe.droidlogicSource`）。

守护每秒查用量统计（`foregroundCheck`）的条件：Android 6 及以下，或原桌面里有不发窗口事件的桌面（`INVISIBLE_LAUNCHERS`：海信聚好看、腾讯极光 `com.ktcp.launcher`，#928）。唤醒和开机后的接管都会查「Aerial 被原桌面静默盖住」（`coveredAerial`：Aerial 没在前台，用量统计里最后到前台的是原桌面）。

控制中心的「是不是默认桌面」单独读、先显示，不和亮度一起等（#892：小米盒子上亮度探测 TvService 卡住，状态一直是初值）。`MitvPanel` 在机顶盒上不探测，同一时间只探一个。`getAccessoryService` 的事务号因固件而异（80 或 81，#1707），按返回 binder 的描述符认 `ITvSettingManager`。

屏保（主屏）收到「没见过按下的抬起」也退出（#915：酷开 C10 的热键服务吃掉按下、只给抬起）。AerialDream 开始 3 秒内来自无设备（`deviceId` ≤ 0）的返回键不退出（海信 VIDAA 启动屏保时自己发一个，#1599）；adb 的 `input keyevent` 也算无设备。

收到这类 issue：把 JSON 加进 `devices.json`（`models` 填上同型号的两种写法，比如 `MiTV-XXXX0` 和 `MiTV_XXXX0`，`note` 写 issue 号），`DeviceProfileTest` 跑一遍。

适配流程给 Agent 的说明在 `site/adapt.md`（英文 `site/en/adapt.md`）：`tools/report.sh` 收集、`tools/selftest.sh` 实测（主页键、从别的 App 回来，可选待机、重启、逐个打开信号源并截图，最后一段 JSON 结果），按失败项试开关，整理成报告，用户同意后用 `gh issue create` 或预填表单提交。

## 信号源磁贴

控制中心 → 信号源 → 信号源设置里「显示在主屏幕」的信号源和 App 一起排在网格里（`sourceEntry`）。长按菜单「接入的设备」可以选 Apple TV、PlayStation、Nintendo Switch、Xbox、游戏机、电脑、机顶盒、回音壁（`apps/SourceLooks.kt`，#172 #210）：磁贴换成设备的颜色和标志，大字是设备名，小字是端口（HDMI 1）。Apple TV、PlayStation 的标志是 Simple Icons（CC0）的路径；任天堂和微软让 Simple Icons 撤掉了自己的标志，Switch 和 Xbox 画的是掌机和手柄的轮廓。自己起的名字在手机配置页输入（`POST api/source/name`，最多 24 个字，太长先缩小字号再截断）；手机页也能给信号源磁贴传图片，文件名用键的 SHA-1（键里有 `/`）。名字和设备存在 `settings` 的 `source_looks`（JSON，按 TvInputInfo id）。控制中心的信号源页右边也显示起的名字。

## USB

信号源列表最后一项「USB」打开电视自带的 U 盘播放器（`SystemProbe.usbSource`）：小米是高清播放器 `com.xiaomi.mitv.mediaexplorer/.NewScraperMainEntryActivity`（MFTR0 实测，打开就是「设备」页，插着的 U 盘列在这里），TCL 是媒体中心 `com.tcl.ui_mediaCenter/.main.MainActivity`（MT5879 用 adb 打开过，默认停在「影视墙」，左边第三项是「U盘」）。两个都没装的电视不显示这一项。和其他信号源一样可以显示在主屏幕、设成开机时打开。不跟踪 U 盘插拔，所以不显示「已连接」。

## 开机信号源

控制中心 → 信号源 → 信号源设置 →「开机时打开」（`AerialSettings.bootSource`，issue #25）。也可以开机打开一个 App（`AerialSettings.bootApp`，按包名，比如直播 App，一般会接着播上次的频道）：在主屏幕长按 App 或信号源磁贴，选「开机时打开」，再选一次是「开机时不再打开」；两者只能有一个，信号源设置页里选了 App 时显示在列表里，选「不打开」清除。设了开机打开的对象时，控制中心主页「个性化」下面多一行「开机时打开 ……›」，点进信号源设置。每次选择、更换、取消，屏幕顶部都出现一条玻璃提示，4 秒后消失（`HomeViewModel.chooseBootTarget` / `notify`，`Overlays.NoticeBanner`），更换时写明换掉的是哪个。国内电视的「开机」大多是从待机唤醒，所以三条路径都会触发 `MainActivity.openBootSource`：真重启后第一次启动（按 `Settings.Global.BOOT_COUNT` 每次开机只开一次）；守护在亮屏、复活或开机后把 Aerial 拉回前台时带上 `EXTRA_WOKE`（Aerial 被杀掉的小米）；Aerial 本来就在前台时自己收到的亮屏广播（TCL）。15 秒内重复触发只开一次。另外每次开机、每次唤醒（中间屏幕关过）最多开一次（`system/BootOpen.kt`，#766）：打开的时间和最近一次息屏（MainActivity 和守护都记）存在 `system` 偏好里，按开机时刻（墙钟 − elapsedRealtime，允许 2 分钟误差）区分是不是这次开机；酷开杀掉 Aerial 后从 App 回来是冷启动，守护又当成唤醒，以前会再开一次，形成循环。Lite 只按开机记。如果唤醒时 CEC 已经切到了某个信号源，守护不会拉回 Aerial，这一次也就不再打开设定的信号源。 另外两条补充（#963 #964）：开机目标打开 60 秒内被原桌面的任意界面盖住（PatchWall 的 `BootActivity`，或先于它出现的主页 Activity）时，守护带 `EXTRA_REOPEN_BOOT` 拉回 Aerial，Aerial 跳过「只开一次」再开一次（`HomeGuardService.bootTargetCovered`，开机窗口内、最近 5 秒没按过主页键才算；按主页键要的是 Aerial）；进程启动 3 分钟内第一次 resume 时，如果上次打开之后电视睡过（`BootOpen.dueAfterColdWake`，内核休眠时间），也打开一次——小米待机时结束 Aerial，唤醒是冷启动，亮屏广播和 `EXTRA_WOKE` 都会错过。守护在屏幕关着时被绑定（待机中被复活）就记一次息屏（`BootOpen.noteStartedInStandby`），这一条和「上次打开后有过息屏」也算唤醒：小米 ASTP0（安卓 9）从桌面待机时，小米在 Aerial 收到息屏广播前就结束了它，45 秒待机内核又没睡够 30 秒，6 次唤醒都没打开（#964，未真机验证）。

守护看到原桌面盖在刚打开的开机对象上时会再打开一次（`bootTargetCovered`，#963）。一次打开最多补开一次（`BootOpen.noteOpened(again)` 记下这次是补开），开机对象打开之后守护的按键过滤见过按键也不补开：酷开 8A001_J3 上从开机 App 按返回，露出的是 Aerial 被强停后留下的酷开桌面，被当成「盖住」，一分钟里重开四次（#1855）。

「每次开机 / 每次唤醒打开一次」由 `BootOpen` 判断：打开时记下 elapsed 时间和「这次开机累计休眠了多久」（elapsedRealtime − uptimeMillis）。之后关过屏（收到 SCREEN_OFF），或者累计休眠多了 30 秒以上（深度待机，小米 MFTR0 待机时 Aerial 被结束、收不到关屏广播，PR #881），就算又到期了。

## 遥控器按键

- 方向键、确认键由磁贴自己处理；长按确认键打开长按菜单。
- 菜单键：焦点在 App 磁贴上时打开这个 App 的长按菜单（老遥控器长按确认键识别不出来，issue #28），其他时候开关控制中心。和长按一样，只在本磁贴上按下、抬起时才触发，抬起不会误选菜单的第一项。
- `KEYCODE_TV_INPUT` 打开控制中心的信号源页；固件自己有信号源面板、又把键放给 Aerial 的电视上不接（TCL 面板、酷开 Quick Panel、装有 `com.tianci.system` 的天赐固件，#1468），免得两个面板一起出来。
- 主页键 intent：带 HOME category、或 action 是 MAIN、或没有 action 且目标是 Aerial 自己（创维 7S77_M2 按 `persist.service.homepage.*` 直接启动首页，#1508；Aerial 自己启动首页都带 MAIN），都按「首页上按主页键」处理（两段式：从 App 回来先保持焦点，再按回第一个磁贴）。Lite 同。

## 触屏和鼠标（issue #60）

给带触摸屏的商用大屏和平板用，遥控器的逻辑不变。

- `Pressable` 和 `AppTile` 用 `detectTapGestures`：点一下先把焦点移过去再触发；磁贴长按打开长按菜单。触摸事件只发给按下时所在的控件，所以长按后抬起手指不会选中菜单第一项，和遥控器「只在本控件上开始的按压」一致。拖动一旦变成滚动，点按就取消。
- 网格用 `draggable` 拖动 `HomeScreen` 里同一个 `scroll`（不用 `verticalScroll`/`scrollable`，它们会响应焦点的 bringIntoView），松手按速度惯性滑动。拖过之后 `dragged` 为真，滚动不再跟随焦点行；按任意遥控器键（返回键除外）恢复。返回键在拖过的网格上先回第一排。
- 浮层：面板加 `consumeTaps()`，外面的遮罩加 `dismissOnTap()`，点外面等于按返回。没显示的浮层不能挂 pointerInput，否则会挡住首页的所有触摸。
- 移动模式下点某个磁贴把 App 移到那里，点这个 App 本身或空白处完成。提示文字按 `Configuration.touchscreen` 显示带触屏的版本。
- 音量、亮度滑块：左右拖动按步数调（音量按最大值分步，亮度 20 步）。小米 MFTR0 接 HDMI ARC 功放时，音量每一步都要等功放回应，快速拖动会丢步。
- 外接音响掌握音量（索尼 + eARC 回音壁的「系统音频控制」）：每一步被转成 CEC 音量键，`STREAM_MUSIC` 停在原值。`SystemProbe.adjustVolume` 前后各读一次，连续两步「不在两端、没静音、数值没变」（`stuckStep`，单测 `ExternalVolumeTest`）就标成 `external`，音量行不画进度、写「由音响控制」，步进照发；哪一步动了就恢复。诊断 `volume_external=`（#1562）。
- 状态读取（`HomeViewModel.refreshSystem`）：信号源、首页状态、亮度在后台读；网络和音量在赋值的那一刻在主线程读。原来先在后台读、等慢的几项读完才赋值，中间广播或回调设的新值会被旧值盖掉：索尼 VH21 开机后图标一直静音（系统早已 `Muted: false`，#1530），小米 4A 安卓 6 插网线开机一直显示 Wi-Fi 禁用（#1889）。控制中心打开时和开着时每 3 秒（`refreshPanel`）也重读音量。
- `MainActivity.dispatchTouchEvent` 重置空闲计时；屏保显示时，这次触摸从按下到抬起只用来关屏保。

## 系统能力（system/）

- **信号源**：`TvInputManager` 列出直通输入和调谐器（调谐器只认系统包的：VLC 给预览频道注册的调谐器类输入不算，#882）。小米电视（不含 `ro.build.characteristics` 带 stb / mbx 的盒子）系统一个 HDMI 都没列时，用小米播放器补 HDMI 1–3（MiTV4C 两个），编号先读 `hdmiN_order`，没有就 22 + 口号，id 仍是 `xiaomi:<编号>`（#874 #599）。装了 `com.xiaomi.mitv.tvplayer` 的走小米的 Intent（HDMI 的 `input = HW 编号 + 18`，AV=2，ATV/DTMB 各自的 Activity），否则走 `TvContract` 的通用 URI。CEC 子输入的名字用于显示设备名，`Playback_1` 这类通用名会被过滤。`DeviceProfile` 存放按机型的修正，见下面「机型修正」。
- **网络设置入口**：海信的 `com.android.tv.settings/com.hisense.systemsettings.MainActivity`
  存在、启用且导出时，优先用固件声明的 `android.settings.NETWORK_SETTINGS` 打开海信网络分类，
  显示左侧菜单并选中网络，不直接进入 Wi-Fi 列表，同时避开固件残留的 Android TV 网络页
  （#760，H55E9A / Android 8 上普通应用权限实测）。其他电视的原有候选顺序和完整版的失败回退不变，
  Lite 同步这个入口；验证边界见 `docs/devices/hisense-vidaa.md`。
- **音量**：`AudioManager` 的 STREAM_MUSIC；TCL 必须加 `FLAG_SHOW_UI`（否则不会写入功放）。
- **亮度**：见 `Brightness.kt` 的注释（小米 / 海信激光 / 标准 / TCL 面板几种）。海信激光
  （`HisenseLaserPanel`）走固件 `PictureManager` 的 0–10 档，只在 `getLaserOverLapOrCL0Mode`
  存在时接管；写入前先切「自定义」画质模式，否则预设模式会把档位盖回去。其余海信 VIDAA
  （装有 `com.jamdeo.tv.vod` 或 `com.hisense.vidaaassistant`）和 TCL、索尼一样不显示滑块、
  打开电视自己的设置：`screen_brightness` 写进去面板不变（#1025 #1130 #1133 #1141）。
- **设置入口**：优先厂商自己的设置（小米 `com.xiaomi.mitv.settings`）。有的厂商的完整设置是服务弹出的面板，先按服务启动：极米 `SettingService`、康佳 `com.konka.service.SettingService` + `SETTING_MAIN_VIEW`（#771，只在服务导出时用，失败退回 Activity）。
- **没有信号源时**：`TvInputManager` 一个都不列，先试厂商自己的列表（极米 MStar、小米播放器编号：MiTV4C 和 MiTV3 的 HDMI 1/2 = 23/24、海信、康佳、TCL），还是空的，控制中心「信号源」和首页的遥控器信号源键（固件自己不弹面板的电视，#1580）就打开固件自己的信号源面板（`openInputPicker`：极米设置服务、海信 InputsUIService、TCL 面板、酷开 `SOURCE_DIALOG`、酷开 C10 的 `coocaa.intent.aigc.home.tvsource` 和 SkyMovie 的 `LaunchSourceReceiver` 广播，#779）。最后是乐视 EUI 的 `com.stv.signalsourcemanager/.MainActivity`（X3-55，安卓 5.0.1，没有 tv_input 服务；只能回到上次用的口，不认端口参数，#818 #998，未真机验证；打开前先反射写 `letv.desktop.DesktopManager.setEnabledDesktopTags(["signal"])`，否则它在 `enableSignalDesktop()` 里空指针，X3-50 作者实测，PR #1540）。Lite 的 `SystemIntents` 同样两条。再往后是夏普 Foxconn 面板、创维 42X5 的 `com.android.sky.SendHotKey` 广播（发给 ccosservice 导出的 HotKeyReceiver，带信号源键的 `EXTRA_KEY_EVENT`，排在老酷开 HomeService 前面，因为 42X5 上 HomeService 在但不理这个键，#1419，未真机验证）、老酷开 HomeService（#1272）、MStar tvsetting 的 `.hotkey.InputSourceListViewActivity`（飞利浦 TV838 的信号源面板；那台的 `SOURCE_INFO` 只是一行横幅，#1580）、MStar `SOURCE_INFO`（#1342）。Lite 同样。

## 资源与第三方

- 字体：Inter 可变字体（OFL，许可证在 `FONT-LICENSE-OFL.txt`）。
- 依赖：Compose BOM 2026.02.01、activity-compose、lifecycle-viewmodel-compose、core-ktx、NanoHTTPD 2.3.1、ZXing core 3.5.3。
- 信号源磁贴的 Apple TV、PlayStation 标志：Simple Icons 16.35.0（CC0），只用来标明接的是什么设备。
