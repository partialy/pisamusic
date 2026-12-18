# AGENTS.md

## 导航栏焕新 V2 与通用聚焦式功能引导 PmFeatureGuide V1（2026-12-15）

- **通用聚焦式功能引导（强制复用）**：位于 `pm/app/src/main/java/cn/partialy/pm/ui/guide/`（`PmFeatureGuide`、`PmFeatureGuideOverlay`、`FeatureGuideSpec`、`FeatureGuideMaskView`、`FeatureGuidePositioner`、`FeatureGuidePrefs`、`FeatureGuideCoordinator`、`FeatureGuideMotion`）。后续所有新功能聚焦式遮罩引导统一复用 `PmFeatureGuide.show()` / `complete()`，禁止在业务页面自行实现遮罩或截屏高亮。组件挂载于 Activity 根级 `decorView`，原生 Canvas + `EVEN_ODD` 真实 View 镂空（多目标 `Path.Op.UNION` 合并防重叠反色），支持 `BlockAll` / `PassThroughTarget` 真实手势透传、上/下/左/右/自动定位与指向箭头、Insets 安全区、昼夜主题及独立 `pm_feature_guides` 持久化（仅用户确认/关闭/返回/业务完成记录，切后台/销毁不误标）。Debug 页 `DevDebugActivity` 提供单目标透传预览、多目标拦截预览与引导记录重置入口。
- **导航栏焕新 V2**：`PmFloatingBottomNavView` + `MainBottomChromeController` + `BottomNavStyleSettingsBottomSheet` + `BottomNavFeatureGuide`。配置版本号 `bottom_nav_config_version = 2` 执行一次性迁移（老版本首次升级与全新安装均只迁移一次为：单岛、迷你播放器非常驻、封面长按打开播放界面、点击/长按/拖动触感全开；迁移完成后用户主动切回经典或改任意项均不再被重置）。经典/单岛/双岛底栏全部支持 300ms 长按呼出「导航栏设置」Sheet；设置内所有分段器采用「左标题 + 右分段器」布局，常驻开启时「打开播放界面」置灰且点击提示无需设置。底栏首次焕新引导（`bottom_nav_refresh_v2`）在 `MainStartupCoordinator.onStartupFinished` 且无启动弹窗/权限请求/跳转动作/侧栏遮挡时以 `PassThroughTarget` 展示，长按打开设置时调用 `BottomNavFeatureGuide.complete()` 永久收口。

## 原生快捷动作 V2（2026-12-13）

- 快捷动作模块位于 `pm/app/src/main/java/cn/partialy/pm/action/`：`PmActionSchema.kt` 由 `shared/pm-action/generate.mjs` 生成，`PmActionProtocol.kt` 校验 `paramConstraints` 与 `valuePlatforms`，`PmActionRegistry.kt` 统一收口 `supports()` 与 `execute()`，杜绝声明支持但无运行态实现。
- 路由按职责拆分：`PmPageActionRouter.kt` 覆盖 50+ 页面与合法 `tab`（核心导航经 `MainActivity.openNavigation()` + `MainNavigationRequest` 单次消费，兼容经典与焕新布局；独立 Activity 复用 `start()` 与 `AppActivityTransitions`）、`PmDialogActionRouter.kt` 覆盖 15 个 Sheet/弹窗、`PmSettingActionRouter.kt` 复用 `SettingsNavigator` 精准滚动高亮、`PmFaqActionRouter.kt` 直达指定 FAQ 详情。
- `PmActionOverlayCoordinator.kt` 统一管理公告 `AnnouncementDetailBottomSheet` 与问答 `QaDetailBottomSheet` 触发覆盖型弹窗时的临时隐藏、滚动位置保留、关闭后恢复，以及防重入；临时隐藏期间不自动确认公告已读。

## 酷狗概念版

- KL 歌曲可收藏、加入自建歌单、分享和一起听。收藏、歌单、房间队列保留原 FileHash、毫秒时长及专辑标识。听歌足迹使用 KL 标签，查看歌手复用 KG 歌手主页，NFC 单曲使用 `kg-lite` 与原 FileHash。

- 搜索以 `KG_LITE` 独立显示 `KL` 标签。`network/repository/KgLiteRepository.kt` 请求专用服务；`player/KgLiteSinglePostResolver.kt` 使用系统取链代理单次提交，按响应头确认生效音质。播放缓存与标准酷狗隔离，音质面板按需读取四态，支持能力和字段见 [播放代理](../server/apidoc/music/playbackProxy.md)。
- 下载按 Bootstrap 能力和可下载音质目录开放，`download/DownloadUrlResolver.kt` 复用预检与取链协议。下载任务库 V9 保留时长，复用现有扩展字段保存 `album_id`、`album_audio_id`，恢复或重新预检时一起传给 Server。
- 歌曲分享沿用 Pisa Music 扫码入口。`share/ShareModels.kt` 和 `activity/ShareDetailActivity.kt` 保留 `kg-lite`、曲目时长及专辑标识。播放歌词、下载逐字词和逐行词均按概念版 FileHash 复用标准酷狗歌词接口，本地缓存按歌曲源隔离。

## 规范导航与 UI 复用

- 通用线框图标使用 24dp / 24×24 视口，描边端点与连接处使用 round。向下折箭、云上传、加号、减号、圆圈警告、搜索分别复用 `ic_chevron_down_24`、`ic_cloud_upload_24`、`ic_add_24`、`ic_minus_24`、`ic_warning_24`、`ic_search_24`。按场景在控件上设置着色，搜索图标也用于焕新底栏。
- **图标响应式着色与 `tint` 规范（强制）**：通用单色矢量图标（`res/drawable/ic_*.xml`）统一使用响应式颜色 `@color/colorOnSurface`，禁止在图标 XML 中写死纯白（`#FFF` / `@android:color/white`）、纯黑或局部业务色。仅两类特例允许保留自有颜色：① 固有语义彩标/特殊状态色（如一起听绿色信号柱 `ic_listen_together_equalizer`、实心红心 `ic_love_fill_24`）；② 直接传给系统媒体通知 `CommandButton` 的图标（`ic_love_24`、`ic_notification_lyric_*`），因 `@color/colorOnSurface` 指向 `?attr/colorOnSurface` 无法脱离 App 主题被 SystemUI 解析，保留独立可加载的 `#FF000000`。所有需要特定颜色（如深色底纯白、品牌高亮、状态色）的引用处，**必须**在控件侧显式通过 `app:tint` / `imageTintList` / `setColorFilter` 着色，禁止依赖图标自带颜色省略 `tint`。
- 收藏空心与实心分别用 `ic_love_24` 和 `ic_love_fill_24`，媒体通知使用可独立加载的黑色空心图标。歌词开关统一复用两枚 `ic_notification_lyric_*`。通用音符统一用 `ic_music_note_24`，详情气泡使用 `ic_detail_24`，提示继续使用各状态图标。勾选和圆头叉号共用 `ic_check_24`、`ic_close_24dp`，聊天按发送、已读与失败状态着色。上下左右折箭分别使用对应方向的资源，锚点弹层直接切换开关状态的方向，房子轮廓和门复用 `ic_nav_home_24`。播放器主题「经典无底」使用现有 `ic_pm_icon`。

- 本文件只维护手机端实现规则；PC、Admin、Server 规范见[根模块索引](../AGENTS.md)。
- 修改跨端接口、账号、同步、分享、一起听、发布等公共行为时，按需阅读[跨模块契约](../agents/CROSS_MODULE.md)对应章节；后端修改另读 [Server 入口](../server/AGENTS.md)。
- 手机端新页面与界面重构的视觉、配色、淡蓝白顶底渐变、双范式顶栏磨砂/边缘羽化及外观设置联动规范，以 [UI 设计规范](UI_DESIGN_SPEC.md)（`pm/UI_DESIGN_SPEC.md`）为准；「设置 → 外观设置」统一维护【布局模式】（`SettingsPrefs.LayoutMode`：经典 `Classic` / 焕新 `Refreshed`，默认焕新）、【启动页配色】（`SettingsPrefs.SplashColorScheme`：晴空蓝 `Sky`[默认] / 丁香紫 `Violet` / 翡翠绿 `Emerald` / 珊瑚红 `Rose`，仅焕新布局模式生效，经典模式置灰禁用）、「顶栏磨砂」开关、「底栏磨砂」开关（默认开，仅焕新主界面原生底栏生效）；「设置 → 播放器设置」维护【迷你播放器】独立分组（「迷你播放器底盘」4 模式：经典实底 / 纯毛玻璃 / 气泡水 + 毛玻璃[全新默认] / 气泡水纯底，兼容旧开关迁移；「气泡水色调」冰川气泡蓝 / 薄荷苏打 / 蜜桃汽水 / 跟随封面主色 / 自定义；「气泡水高级设置」含头部 52dp 模拟预览、色调与双色选取、6 项物理参数、30/60/90/120/不限渲染帧率（默认 30fps）及定时波纹频率（较快 3s / 推荐 5s / 较慢 8s / 关闭，仅实际播放时从封面位置定时扩散，暂停或缓冲时重置计时，手动点击水波不受影响））、「边缘羽化」开关与 `10–40dp`「羽化程度」设置。后续所有既有页面的焕新改造均须**保留原有经典布局实现**、**新建独立焕新实现**并按 `SettingsPrefs.getLayoutMode(context)` 路由且支持 `onResume()` 免重启热切换（复用 `PmFeatheredGlassView` / `PmTopAmbientBackdropView` 与 `SettingsPrefs`）。
- 新构建 `pm` UI 界面、弹窗、表单、列表行、按钮、开关、卡片等视觉或交互单元前，先查看 [组件索引](components.md)；有同款或近似 UI 时优先复用对应 layout、drawable、style、Kotlin 封装或交互模式，只有没有合适参考时才新建，新建可复用 UI 后同步补充该索引。
- 三方账号管理的未登录行在 48dp 头像区内居中显示 `FireflySourceSegments` 彩标。已登录行与账号菜单使用圆形账号头像，加载中、缺失或失败时使用 Pisa Music 品牌图标 `ic_pm_icon`，状态标签由 `SongSourceTagBinder` 绑定。
- 全页和内容区的状态统一复用 `PmStateIllustrationView`（纯插画）、`PmStateMessageView`（插画＋空态文案）、`PmPageErrorView`（页面错误＋操作）。列表成功无数据用 `LIST_EMPTY`，有效查询或主动筛选无匹配用 `SEARCH_EMPTY`，未筛选的收藏为空用 `FAVORITE_EMPTY`。明确网络断开、DNS、连接或超时失败用 `NETWORK`，业务、HTTP、配置和其余失败用 `ERROR`。首屏加载完成后才判断空态；有内容时保留内容，刷新失败或分页失败沿用轻提示或页脚。
- 五类插画使用同名 `res/raw` 与 `res/raw-night` Lottie JSON。画布透明，仅保留图形，文案和操作由原生控件渲染；列表内推荐 112dp，独立内容区 152dp，全页错误 184dp。可见才加载/循环，离屏暂停，关闭系统动画显示静帧。具体入口和保留的交互见[状态接入清单](components.md#pm-状态接入清单)。

本文件用于指导 Codex / Claude Code 在 `pm/` 手机端 App 项目内协作。外层总规则见 `../AGENTS.md`。

- 少量固定互斥选项需要滑动选中胶囊时必须复用 `PmSegmentedControl`；与横向独立筛选胶囊 `PmCapsuleStripView` 区分，尺寸及主题资源使用 `PmSegmentStyle` 配置，可选 `PmSegmentTagStyle` 彩色短标签，状态由业务单向驱动。萤火授权使用 44dp 全宽、明细筛选 32dp，KG/WY/QQ 标签及列表共用 `FireflySourceSegments`。统一使用 Compact 28dp、Standard 32dp、Large 44dp 样式；多项或大字体采用横向滚动自然宽度；禁止新增独立 MaterialButtonToggleGroup 或手动选中背景分段器，页面级 ViewPager2 文字 Tab 及独立筛选条继续使用原组件。

## BottomSheet 高度与确认交互（强制）
- 带固定确认、保存、取消等操作栏且内容可能超高的 Sheet 统一使用 `PmSheetLayout`，直接滚动子项标记 `android:tag="pm_sheet_body"`，其余直接子项先测量并保留自然高度；底部胶囊按钮保持 44dp。短内容仍 wrap_content，长内容只收缩滚动区。不得在 post/GlobalLayout 中读取已被裁切的底栏高度反推列表高度。
- Sheet 上限由 `PmBottomSheet.configureExpanded` / `PmBottomSheet.bindIme` 或现有窗口控制器按可用窗口高度动态处理，导航栏 Insets 不得重复设置监听或累计 padding。输入型 BottomSheet 必须显式通过 `PmBottomSheet.bindIme` 声明所有权：矮 / `wrap_content` 表单用 `SHEET_WHOLE_TRANSLATE`（整卡逐帧上移，禁止内部按钮再叠加平移），高 / 固定高带底部输入栏用 `SHEET_INTERNAL_COMPRESS`（在 `design_bottom_sheet` 层接管 Material 1.12.0 `DISPATCH_MODE_STOP` 回调，外壳仅扣状态栏、内部通过 `MAX_WITH_NAV` padding + `PmSheetLayout` 压缩 `pm_sheet_body`）。小屏、横屏、键盘、大字体和动态长内容需检查底栏可达性。强制启动弹窗不得因按钮裁切失去操作路径；动态多按钮底栏在物理高度不足时独立可滚动。
- 聊天长文编辑 `ImExpandedComposerBottomSheet` 通过 `PmBottomSheet.createDialog(dragHandle = expandedHeader)` 将拖动起点限定在头部，编辑区上下滑动交给输入框。收起入口为头部下拉、系统返回和顶栏收起按钮。
- 萤火计划和 KLAUTO 的短信登录共用两行表单，手机号独占一行，短信验证码与发送按钮同排。`PmSmsLoginSheet` 与兑换码中心共用 `PmBottomSheet.bindIme(..., SHEET_WHOLE_TRANSLATE, maxHeightFraction = 0.85f)` 整卡逐帧跟手避让（禁止内部确认区二次平移），并由 `PmImeActions` 收起键盘；`PmSheetLayout` 优先为确认按钮保留底部空间。手机号用下一项跳转验证码，验证码的完成键复用确认操作。
- 清空搜索历史使用通用 `PmMinimalDialog`，危险确认按钮使用 `pm_dialog_danger`，取消不修改历史。

## 品牌加载动画（强制）
- 所有 PM 原生业务等待态（首屏、列表、分页、投稿、登录、弹窗、请求、图片加载及按钮等待）统一复用 `ui/widget/PmLoadingAnimationView`，资源为昼夜同名 `raw/pisamusic_loading.json` / `raw-night/pisamusic_loading.json`。轻加载用 `PmMessage.loading()`，阻塞任务用 `PmLoadingDialog.show()`；不得再新增不确定进度的系统 ProgressBar、CircularProgressIndicator、旋转 loading 图标或自造普通转圈。
- 动画仅在可见时加载、循环；不可见、离屏、宿主销毁时停止，系统动画关闭或解析失败使用静态回退。列表保留原有空态、错误态与分页行为。真实百分比（下载、上传、配额、容量、播放进度）及播放控件自身状态不当作普通页面加载；下拉刷新必须使用 PmBrandSwipeRefreshLayout，保留系统手势及刷新位置契约。
- 换源解析使用 `PlaybackSourceStateStore.loading` + `MusicController.playbackSourceLoading` + `BaseActivity` 的 Message（正在获取数据...），延迟 200ms、请求 ID 隔离、finally 清理；不为启动静默恢复和后台缓存弹提示。
- 新增或重构加载 UI 后必须全局检索 ProgressBar、CircularProgressIndicator、ic_loading_loop_24、旋转动画及 CSS spinner，按用途确认是否为业务等待态；业务等待态不得引入非品牌转圈。Gradle preBuild 执行 verifyBrandLoadingUsage 检查原生普通进度圈。内置 H5 的 Message 加载统一使用 assets/shared/brand-loading.js 与离线 Lottie Web；更新原生品牌 JSON 时同步生成 brand-loading-data.js，不使用 CDN。

## App 介绍

`pm` 是 PisaMusic 的手机端 Android App，采用单模块 `:app`。项目以 Kotlin 为主，少量 Java，使用 MVVM、Hilt、ViewBinding、Media3 / ExoPlayer 构建音乐播放、搜索、下载、本地音乐、扫码入口、配置拉取、反馈、公告、更新检测等能力。

服务端已经迁移到外层 `../server/`。本项目内不再维护 `server/` 后端代码；凡是涉及系统配置、公告、更新、反馈、设备上报、管理后台、官网或服务端加密逻辑的改动，都应到 `../server/` 中处理，并同步检查 Android 端数据模型和接口调用。

## 项目规则

- 遵守外层 `../AGENTS.md` 的工作区规则，尤其是禁止未经批准批量删除工作区外文件。
- `pm/` 不再是独立 Git 仓库，版本管理统一使用外层根目录 monorepo。修改前在根目录或本目录查看 `git status --short`，不要回退用户已有的无关改动。
- 如果 App 新增功能、调整模块边界、改变构建方式、改变后端契约或迁移关键实现，需要同步更新本文件。
- 不要主动去 `../example/` 搜索参考代码。只有用户明确指定某个模块要参考 `example` 时，才允许读取对应内容。
- Android 端与服务端接口字段保持同步；涉及配置、更新、公告、反馈、设备上报、加密白名单时，同时检查 `../server/`。

## 构建与运行

- 图片压缩专项：`app/src/androidTest/java/cn/partialy/pm/ui/imageupload/ImageUploadControllerTest.kt`，覆盖实际编码尺寸/格式/目标体积、失败拒绝和投稿 RequestBody 压缩字节一致性；通过 `assembleDebugAndroidTest` 编译，设备上可运行对应 instrumentation class。

- Android 版本发布简述维护在 `RELEASE_NOTES.md`；版本号与构建号以 `app/build.gradle.kts` 的 `versionName` / `versionCode` 为准。
- Debug 构建：`.\gradlew.bat assembleDebug`
- Release 构建：`.\gradlew.bat assembleRelease`
- 安装 Debug：`.\gradlew.bat installDebug`
- 单元测试：`.\gradlew.bat testDebugUnitTest`
- 清理：`.\gradlew.bat clean`
- macOS / Linux 可使用 `./gradlew ...`
- Windows 下 `gradlew.bat` 的 Launcher 和 Daemon 均使用 `D:/Application/Java/JDK17`。Android Studio 的 Gradle JDK 选 `GRADLE_LOCAL_JAVA_HOME`，项目本地 `.gradle/config.properties` 的 `java.home` 也指向该目录。Gradle 设置脚本会校验实际运行的 JDK，避免以其他 JDK 编译。日常构建沿用 Wrapper 与项目 JVM 参数，以复用 Daemon。
- 构建使用 JDK 17、Gradle 8.13、AGP 8.13.2、Kotlin 2.3.10，`compileSdk = 36`。Hilt 注解处理走 KSP2，启用独立聚合任务以便增量处理，处理器类路径的 Kotlin 元数据读取器跟随编译器版本。Glide 使用常规 API，无需注解处理器。
- 构建资源默认在 `gradle.properties` 配置：Gradle / Kotlin daemon 堆上限各 4GB、Gradle Metaspace 上限 1GB，开启项目间并行、本地构建缓存与 Gradle 配置缓存（`org.gradle.configuration-cache=true`），关闭无用的 Jetifier（`android.enableJetifier=false`），worker 上限 8；这些是上限而非预分配。当前为单 `app` 模块，项目间并行收益有限；低内存设备可通过用户级 Gradle 配置覆盖，日常构建不要先执行 `clean`，以保留增量输出。
- Debug 包配置（`app/build.gradle.kts`）：`applicationIdSuffix = ".debug"`（包名 `cn.partialy.pm.debug`），显式关闭混淆、资源压缩与 PNG 压缩（`isMinifyEnabled = false`、`isShrinkResources = false`、`isCrunchPngs = false`、`isJniDebuggable = false`、`isPseudoLocalesEnabled = false`）以最大化构建速度；`release` 配置保持不变（包名 `cn.partialy.pm`，开启混淆与资源压缩）。

后端环境：

- 外层服务端目录：`../server/`
- 本地服务端默认端口：`53380`
- Android Debug 后端：`http://192.168.9.100:53380/`（Debug 模式跳过远程服务发现，直接使用 `SYSTEM_SERVICE_BASE_URL`）
- Android Release 后端：`https://pm.hs.partialy.cn/`（Release 模式通过远程服务发现文档与缓存解析服务端 origin）
- `SYSTEM_SERVICE_BASE_URL` 由 `app/build.gradle.kts` 按 build type 注入。

## Android 架构

- 首页和「我的」顶栏搜索右侧为带红点的三条杠菜单。`MainDrawerRevealLayout` 在主页面下方揭露现有右侧侧栏，同步缩放、左移、裁剪主页面及迷你播放器和底部导航。首页和经典「我的」仅顶栏右侧支持左滑打开；焕新「我的」额外允许个人背景与五入口容器可见区域左滑，排除吸顶歌单工具栏、底部播放器及导航遮挡。统一 ACTION_DOWN 屏幕坐标命中、原方向仲裁与线性进度，保留点击、纵滑、歌单横滑；起点避开系统手势边缘。侧栏展开后右滑、点击左侧页面露出区或按返回收起；点击任一侧栏功能入口时立即收起侧栏，再执行对应动作。

- 主界面侧栏底栏在主动本地模式下显示「重连」（反馈右侧，复用 ic_restart_24）；在线模式使用 GONE 不占位。重连防重复点击，重新进入 SplashActivity 冷启动服务发现及聚合请求，并结束旧 MainActivity，禁止杀进程或停止播放器服务；网络失败、超时、手动返回本地模式时立即失效并取消本轮启动任务，防止迟到配置覆盖本地模式。设备封禁和停服仍走既有拦截页；成功由新 MainActivity 消费启动快照。

- 首页推荐、云盘和歌单广场的手动下拉刷新同时请求 `POST /api/config/startup`，由 `MainStartupCoordinator` 合并并发刷新，沿用当前服务节点和运行时配置直至新配置生效。侧栏、音源能力和当前账号 VIP 状态随快照更新。协议、升级、专属消息和未读公告复用冷启动的呈现顺序，无需进入启动页。本地模式跳过请求，普通网络错误保留当前配置。

- 启动升级、网络异常 Sheet 和错误/协议弹窗禁止点击遮罩、返回或拖动关闭，只能通过按钮执行启动分支；页面销毁仍主动释放。`SplashActivity` 按 `SettingsPrefs.getLayoutMode(context)` 双轨路由：经典模式保留原 XML + Canvas 音柱（`SplashEqualizerView`）配合 `Theme.App.Splash` 渐变首帧；焕新模式采用 `activity_splash_refreshed.xml` 与 `RefreshedSplashViewController` 方案 A 防割裂构图（4 套日夜双 Lottie：两段式 0..36f 入场 + 36..144f 循环品牌主动画与 0.8s 书法轨迹手写字标、`SplashAmbientBackdropView` 三层椭圆柔光背景、静谧 Slogan 从左往右揭示、已登录态底部磨砂欢迎胶囊含 5 档时段问候与用户头像、底部无蓝点 `PisaMusic · Simple Pure` 标识行，正常启动设 1.4s 最短展示时长）；Release 下 `ServiceDiscoveryManager` 使用 SWR（优先读取 `ServiceDiscoveryPrefs` 缓存发起启动请求，失败或无缓存再同步拉取与探活，并在成功后后台刷新缓存），在 `SplashActivity.onCreate` 发起唯一 1 次加密 `POST /api/config/startup`（聚合设备上报、配置、更新、协议、公告、专属消息及账号静默刷新），完成后把快照暂存至 `StartupSnapshotStore` 并无延迟立即进入 `MainActivity`，由 `ui/home/MainStartupCoordinator` 优先消费内存快照零等待按需弹窗（快照缺失时自动回退单接口兜底）。遇到设备封禁或服务停用（`-233`）时不弹原生弹窗，立即带横向转场动画跳转全屏无返回按钮的 `ServiceInterceptActivity`（Edge-to-Edge 全屏、按 `insets / density` 注入 `--android-status-bar-height` / `--android-navigation-bar-height` CSS 变量、挂载 `window.AndroidIntercept` JSBridge，系统返回键仅通知 `window.onAndroidBackPressed` 且默认不关闭页面，当前默认加载占位 `https://example.com`）。通用阻塞加载层 `ui/dialog/PmLoadingDialog` 支持主动关闭，默认 15 秒超时并提示「加载超时」。计时和动画随关闭或宿主销毁清理，退出前台暂停动画，业务任务由调用方管理。调用约定见[组件索引](components.md)。
- 轮廓输入框统一引用 `pm_text_input_corner_radius`（12dp）并复用 `Widget.Pm.TextInput.Outlined.Material3` 或 `.MaterialComponents`。聚焦描边、浮动标签及光标使用日夜同名的 `@color/pm_text_input_highlight`。自定义描边的焦点态引用同一颜色，未聚焦和错误态沿用各自语义。原生输入框的光标由 `Theme.Pm` 的输入框样式统一。
- **全局键盘动画与 Insets V2（强制）**：所有 IME 避让按五种窗口所有权统一归口至 `ui/insets/`（`PmImeInsetsPolicy`、`PmImeAnimationController`、`PmImeActions`、`SystemBarsExt.bindImeInsets`），同一遮挡路径禁止叠加 padding 与 `translationY`：
  - `ROOT_IME_PADDING`：Edge-to-Edge Activity 根容器拥有避让所有权（子底栏已处理导航栏用 `EXTRA_OVER_NAV` 补 `max(0, ime - nav)`，根一并处理导航栏用 `MAX_WITH_NAV` 补 `max(nav, ime)`）；含重列表、`ViewPager2`、`PmFeatheredGlassView` 实时磨砂或不透明固定底栏页必须使用 `TRANSLATE_DEFERRED`（弹出延后根 padding，逐帧差值叠加目标 `translationY` 零重排，`onEnd` 同帧落盘；收起首帧释 padding 滑回），纯表单页使用 `ANIMATED_PADDING`（逐帧更新 `paddingBottom`）。旧 `applySystemBarsInsets(protectIme)` 保持源兼容并经同一控制器分发；对应输入 Activity 在 Manifest 声明 `adjustResize`。
  - `SHEET_WHOLE_TRANSLATE` / `SHEET_INTERNAL_COMPRESS`：输入型 `BottomSheetDialog` 经 `PmBottomSheet.bindIme` 在 `design_bottom_sheet` 层统一接管回调；居中非全屏输入弹窗（`PmSlotDialog`、`AccountPasswordDialog` 等）归为 `DIALOG_SYSTEM_RESIZE`，自动启用 `SOFT_INPUT_ADJUST_RESIZE` 沿用系统避让，不改全屏。
  - `OBSERVE_ONLY`：特殊预览窗口（`LyricSettingsSheetWindow`、`DynamicBackgroundSettingsWindow`、`MiniPlayerWaterSettingsBottomSheet`）与普通浏览页仅订阅状态不写几何；独立窗口 `PmMessageHost` 保持 `SOFT_INPUT_ADJUST_NOTHING` 与完整坐标系，按 `PmImeInsetsPolicy.computeUsableWindowHeightPx` 计算安全高度并只读订阅宿主状态（销毁解绑）；`PmNotificationBannerHost` 仅消费顶部状态栏与刘海，不介入 IME。普通浏览页 mini-player 行为保持不变。
  - **单根防覆盖与动作收口**：同一 root 在 `PmImeAnimationController.bind` / `bindImeInsets` 后禁止再单独调用 `ViewCompat.setOnApplyWindowInsetsListener`（避免破坏 API 29 `Impl21` 代理链）；软键盘显隐统一调用 `PmImeActions`，不保留散落的 `InputMethodManager` 手写调用。
  - **歌曲评论互动 V1 并行接入契约**：`SongCommentsActivity` 接入底部评论输入框时，在 Manifest 为其补齐 `android:windowSoftInputMode="adjustResize"`，并在根容器调用 `bindImeInsets(windowMode = ROOT_IME_PADDING, paddingMode = EXTRA_OVER_NAV, strategy = TRANSLATE_DEFERRED, targets = listOf(PmImeTarget(binding.commentComposer, FOLLOW_IME)))`（优先 `TRANSLATE_DEFERRED` 避免触发顶栏 `PmFeatheredGlassView` 逐帧重采样掉帧；无实时磨砂场景可选 `ANIMATED_PADDING`），输入框底栏自行消费 `navBarBottomPx`，列表底部保持 `navBarBottomPx + composerHeight()`，不得重复扣减 IME。
- `PmMessageHost` 的轻提示胶囊中心位于窗口可见区域顶部起 33%，保持 IME/状态栏/刘海安全区裁剪；单曲入队、重复、已完成和失败分别提示，批量维持数量汇总。
- `PmMessage.loading` 的轻提示胶囊在浅色模式使用结果提示的暗底与浅色文字、动效，在深色模式使用 `#BDC8D5` 灰底与深色文字、动效；静态回退跟随胶囊底色。
- Debug 包「设置 → 开发者调试」提供轻加载和全屏遮罩预览，点击后模拟 3 秒任务，离页自动清理。轻加载通过 `PmMessage.loading` 常驻并透传触摸，由句柄关闭，低于全部结果提示；全屏通过 `PmLoadingDialog.show()` 启用品牌动效，两者共用 `PmLoadingAnimationView` 及同名 `raw/raw-night` 资源，关闭系统动效或资源解析失败时显示静态图标。
- 歌单与我的收藏搜索页将 `searchHeaderBar` 和 `playAllBar` 放在同一个不透明 `searchTopContainer` 中，列表的顶部约束到容器底部，禁止使用孤立播放栏与 `bringToFront()` 补救穿透问题；工具条背景 `bg_playlist_search_play_all` 与搜索头部同色，无分割线，空结果保留 0 首但禁止播放，不改正常详情及云盘行为。
- “我的 → 歌单”Tab 的内容顶部固定显示搜索框、批量管理与加号导入按钮，独立于 RecyclerView，不作为列表项滚动；Tab 标题行不放操作图标。搜索以名称/简介实时筛选当前非本地歌单并恢复查询；离开页面或按键盘搜索键时清理输入焦点并收起键盘。导入直接进入 `ThirdPartyPlaylistImportActivity`。`PlaylistManagementActivity` 复用导入页行布局和来源筛选弹层 `PlaylistSourceFilterPopup`，只管理非本地收藏歌单、不提供刷新；`PlaylistManagementViewModel` 以 `playlistsFlow` 为权威，按规范来源 + ID 多选，支持名称/简介/来源搜索、全部/KG/WY 筛选、跨筛选保留选择和共享危险色二次确认删除。长按歌单 Tab 的行进入管理页并初选、定位，使用 `BatchLongPressGuard` 防重复，重建恢复查询、筛选、选择和滚动；本地歌单的单击/更多行为保持原约定。删除只移除 App 收藏并沿用原同步，不操作第三方平台歌单；底部删除图标和文字均标红，与本地歌单管理一致。
- “我的 → 歌单收藏”右上角为下载管理同款三点菜单，`FavoritePlaylistMenu` 复用 `PmAnchoredMenu`，依次提供搜索（`ic_search_24`，进入原独立搜索页）、多选（`ic_list_check_24`，进入 `PlaylistManagementActivity`）、导入（`ic_add_24`，进入三方导入页）；只在此 Activity 动态替换共享布局按钮，不改变其他歌单列表页。菜单收起卸载后导航，宿主销毁时调用 `dismissImmediate()` 释放。
- 全站锚点弹层统一使用 `ui/widget/anchoredmenu/`（`PmAnchoredMenu` 与 `PmAnchoredSelect`）：三态状态机（`expanded / mounted / closing`）支持连点反向与防重复触发，透明阴影画布独立绘制双层阴影（浅色 `#FFFFFF` / 深色 `#2A2D34`，按内容自然宽度自适应且不吃本体 alpha），行按压 `0.97` 缩放反馈；三点菜单在收起卸载后执行动作，下拉 Select（搜索音源、歌词匹配音源、三方歌单来源筛选、歌单广场平台/分类、歌单详情排序）换项轻触感即时生效后再播收起动画，触发器箭头同步切换上下方向。
- “我的 → 歌单”中的非本地歌单、本地歌单列表与歌单详情统一使用 `PlaylistActionBottomSheet`；列表入口传递收藏快照 `deleteTarget` 和 `PlaylistCollectionManager`，保留原删除确认逻辑，不再使用 `MinePlaylistMoreBottomSheet` 与其独立 XML。
- 歌词设置 Sheet 对齐一起听的紧凑边距：左右/顶部 16dp、标题 40dp、分区上边距 12dp、卡片内边距 12dp、圆形加减按钮 30dp；保留歌词独立滚动/预览/IME 行为，并同步更新预览的布局宽度测量。
- 一起听空闲时仅显示“一起听”标题，进入房间后直接以房间名为标题；房间成员分区显示“成员（X人）”、邀请分区显示“邀请朋友（房间号 X）”，不显示独立房间元信息、“当前同步”标签和底部同步正常提示。定时关闭小时/分钟复用一起听圆形步进器，时长 1～1439 分钟，输入完成后规范化并在底部展示预计停播时间及等待当前歌曲说明。
- “歌曲更多 → 添加到歌单 → 新建歌单”成功后必须等 SQLite 原子保存及弹窗关闭，再显示唯一“已创建歌单，添加成功”；取消、失败和 Activity 销毁不误报成功。


- 自建本地歌单创建弹窗 `LocalPlaylistCreateDialog` 统一用于“我的”与添加到歌单；仅输入名称（非空、最多 50 字符），默认描述为空，未指定封面时使用 `default_music_cover.webp` 按深浅色主题回退。用户主动新增歌曲时，以去重、校验后**最后一首实际新增歌曲**的合法 HTTP(S) 封面更新歌单；最后一首为本地音源或无有效封面则保留原封面，不回退更早歌曲。允许覆盖手动选择的封面，删除/排序/同步下行不触发；在线转本地继续采用原歌单封面。曲目、封面及同步 outbox 在 SQLite 同一事务内写入，成功后才清理不再引用的 App 私有旧封面。创建入口使用 `ic_new_local_playlist.webp`；编辑页仅保留相册上传、恢复默认及上传重试，不再提供内置封面选择，历史 `local_*` / `preset:local_*` 标识统一显示主题默认封面，不改历史同步协议。
- 普通本地歌单（含在线转本地副本）的更多菜单在详情下方提供“编辑”，进入 `PlaylistEditActivity`；系统“我的收藏”和 KG/WY 在线歌单不显示编辑。`ui/playlistedit/PlaylistEditViewModel` 使用 SavedStateHandle 保存名称、描述与封面草稿，复用 `updateLocalPlaylistMeta()` 和 playlistsFlow 刷新；名称必填最多 50 字符，描述可空最多 500 字符。封面支持模板、默认或系统图片选择，ImageDecoder 校正方向并规范化为最长边 1024px JPEG；临时图仅预览，提交时生成独立持久图，数据库成功后才清理无引用旧图，失败保留草稿。本地自建歌单支持本机保存并经 `PlaylistCoverUploadManager` 异步上传至账号空间，未登录或跨设备远端资源失效时回退本机副本或默认封面。分享详情页本地封面和网络封面统一复用 PlaylistCoverRequestBinder，公开分享不接受本地文件路径。

- 侧栏“链接导入”位于账号歌单导入与定时关闭之间，始终可用且不要求第三方账号登录；`PlaylistLinkImportDialog` 复用 `PmSlotDialog` 与 M3 多行输入框，仅主动点击尾部按钮时读取剪贴板最新文本并替换输入，不自动提交。`PlaylistShareLinkParser` 只解析网易 `music.163.com` 的普通、移动端及 hash 路由歌单链接（支持完整分享文案与转义链接），同时支持酷狗 `m.kugou.com` / `www.kugou.com` / `kugou.com` 的 `/songlist/gcid_...` 链接：按 z 分隔的 35 进制字段还原候选 `collection_*` ID（尾段首位还原末字段，其余两位不用于 ID），只取主链接的分享副本身份，不用 `src_cid` 替代；多链接按文本顺序只处理首个有效的受支持歌单，短链接暂不支持。打开前由 `WyCookieRepository.getPlaylistMetadata` / `KgRepository.getPlaylistMetadata` 获取元信息并校验精确身份与可访问性，成功进入原 `WyPlaylistDetailActivity` / `PlaylistDetailActivity`，不自动收藏或创建本地歌单；失败保留输入，关闭弹窗取消请求。

- 单模块：`:app`
- 主要语言：Kotlin，保留少量 Java
- UI：Activity / Fragment + ViewBinding
- 依赖注入：Hilt
- 播放：Media3 / ExoPlayer / MediaSession
- 状态：优先使用 `StateFlow` / `MutableStateFlow`
- 网络：Retrofit + OkHttp，系统服务端和第三方音乐源客户端分开维护
- 扫码：侧拉抽屉扫码入口使用 JourneyApps ZXing `ScanContract` 拉起自定义 `PortraitCaptureActivity` 扫码界面，结果先回传到 `MainActivity` 处理；播放器一起听扫码入口复用同一 Activity。扫码页保留 JourneyApps `DecoratedBarcodeView` / `CaptureManager` 内核，使用 `Theme.Pm.Scanner` 进入 edge-to-edge 并按真实状态栏/刘海高度下移顶部操作区；返回按钮与提示文案同一行，手电筒和相册按钮统一通过 AppCompat 加载 `ic_lighting_24` / `ic_image_24`。相册识别结果必须按 `SCAN_RESULT` 返回给 `ScanContract`，不要绕过现有业务分发。

重要目录：

- `activity/`：启动页、搜索、播放器、设置、本地音乐、歌单导入、WebView 等 Activity。
- `ui/`：Fragment、Adapter、BottomSheet、Dialog、Binder、ViewModel 等 UI 层代码。
- `network/`：Retrofit API、Repository、Cookie 登录、加密、网关签名、运行时配置、第三方音乐源。
- `player/`：播放器门面、播放列表、ExoPlayer / MediaSession 包装、播放状态持久化。
- `utils/` 和 `util/`：下载、本地音乐、设置、设备信息、歌词、封面、异常处理等工具。
- `model/`：歌曲、搜索行、系统 API 数据、设备上报、下载音质等模型。
- `service/`：`MusicService` 前台 `MediaLibraryService`。
- `assets/`：内置网页资源，例如发现页、本地设置、反馈、歌词颜色等页面。

## 播放器规则

- 两个显示迷你播放器的 Activity 之间通过 `AppActivityTransitions.startMiniPlayerPage` 前进，返回由 `BaseActivity.finish()` 处理。旧卡片随页面切换以 170ms 下滑淡出。页面转场结束后，目标卡片以完全不透明的状态从窗口底边外用 500ms 滑入：主界面（含底部 4-Tab 导航栏、磨砂层及首页顶部 Tab 栏同步进退）采用无回弹顺滑曲线，内部二级页采用加强回弹曲线。返回时兼容系统只结束旧 Activity、未发送 `onEnterAnimationComplete()` 的情况，仍需等窗口退场走完再浮入。首页、发现、我的共用主界面卡片，切换时保持常驻。听歌足迹通过同一入口进退，发现页顶部栏/磨砂及主界面底部导航/磨砂随卡片联动，足迹页自身顶部栏与磨砂向上联动，沿用二级页卡片入场曲线。入场等待或入场中再次导航时，先取消旧动画、清除延迟回调并同步复位，再发起新转场；底栏、磨砂及顶栏使用显式静止坐标（默认 0），不得把动画中间坐标当作基准，退出中的重复导航不执行。主播放页继续使用封面转场，系统禁用动效时直接切页。
- 焕新布局模式下，主界面首页（推荐/云盘/歌单）、发现页（`DiscoverNativeFragment` 9 积木原生引擎）与「我的」容器均穿透延伸至屏幕底部，由 `MainBottomChromeController` + `PmBackdropObservingLayout` + `PmFeatheredGlassView(FeatherEdge.TOP)` 为底部导航栏提供官网同款实时磨砂（「底栏磨砂」开关控制）与上方羽化渐隐（复用「边缘羽化」与 `10–40dp`「羽化程度」），并向子页下发 `bottomContentInsetFlow` 补偿列表底部间距；`DiscoverNativeFragment` 顶部采用范式一 `PmTopAmbientBackdropView` + `PmFeatheredGlassView` 并在 `onResume()` 热同步外观设置（旧 WebView `DiscoverFragment` 仅作历史保留不再作为主入口）；经典布局模式保持约束在底栏上方不穿透。
- 本地音乐、收藏和歌单详情、各独立搜索页的迷你播放器悬浮在列表上方。列表底部预留卡片高度、底部间距与导航栏安全区，滚动时内容可以穿过卡片两侧。本地音乐的云盘编辑页隐藏卡片，只保留列表常规间距和安全区。

- 播放器原下载位使用侧栏反馈矢量图标打开「查看评论」，原歌词设置位改为固定四列的 `PlayerActionGrid`，顶栏右上使用独立分享入口。宫格沿用现有收藏、一起听、添加、定时关闭、下载、音效、音质、详情、分享和歌词动作。变调保留占位，状态栏歌词格直接打开对应设置页。
- `SongCommentsActivity` 从播放器携带歌曲快照，使用 `SongCommentRepository` 直连 KG/KL/WY/QQ 官方评论接口，QQ 展示热评、最新评论和可分页的楼中楼。页面采用纯原生重构：歌曲信息卡片右侧展示音源标签，滚出后顶栏渐显迷你封面与歌名，评论数和胶囊排序栏吸顶。每条主评对应稳定槽位与内置柔和圆角卡片楼中楼（22dp 头像、`楼主` 徽章及底栏同行「展开更多回复 / 收起」），展开/收起与语音进度经 `DiffUtil` Payload 局部更新且头像/图片缓存守卫避免重绑闪图标，长楼中楼收起后自动锚定回主评顶部；楼中楼 `yyyyy//@xxxx:zzzzzz` 与 `beReplied` 由作者 ID 判断 `楼主` 徽章，通过回复目标的用户 ID 或评论 ID 判断是否省略称呼，再由 `CommentTextFormatter` 解析正文并渲染为「回复（次要色） xxxx：yyyy」，时间采用 4 档不带秒格式（今日 `HH:mm` / 昨日 `昨天 HH:mm` / 今年 `MM-dd HH:mm` / 非今年 `yyyy-MM-dd HH:mm`），中括号表情映射系统 Emoji + 平台专属贴纸淡底徽章（未知括号保留原文）；语音药丸使用 `CommentVoiceWaveView` 5 根动态声波、`00:05 / 00:16` 实时进度与转写卡片。全站图片预览（评论多图、云盘投稿封面、反馈历史图）统一复用 `ImagePreviewDialog` + `ZoomableImageView`（支持双指 1x–4x 缩放、双击放大/还原、拖拽及多图左右滑动）。KG 搜索与歌单保留 `kgMixSongId`，旧快照只用精确 Hash 匹配补齐。
- QQ 评论使用歌曲数字 ID，历史 MID 通过 `query_song` 精确匹配补齐。热评和最新评论按页码及字符串 `seq_no` 续页，楼中楼收起时只显示展开入口，点击「共 X 条回复」按主评 `cmid` 请求独立分页，沿用 `COMMENT_REPLIES` 缓存，以 `has_more` 和有效续页游标判断结束。加载失败时写入 comment_replies_failed 网络日志，记录页码及可用的 HTTP 状态或业务码。字段见[评论契约](../agents/CROSS_MODULE.md#歌曲评论契约)。

- 通用歌曲、歌单及播放器缺图统一使用 `R.drawable.default_music_cover`，`drawable-nodpi` 为白天草地披萨、`drawable-night-nodpi` 为黑夜窗台披萨，跟随 App 深浅色配置自动选择；只作为展示兜底，不写入歌曲/歌单数据，不替换用户已选模板、自定义封面、收藏特色图或品牌/头像图标。
- 播放页切歌请求不清空当前封面或 CD；新图成功后同步替换，720/480/240/原地址候选失败期间保留当前画面，全部失败或元数据无封面时才展示主题兜底。封面请求的开始、成功、错误与回退均受代次/释放守卫保护，背景加载期间也保留旧画面，避免短暂闪现 App 图标。
- 歌曲更多详情、分享歌曲详情和歌单详情的远程封面复用 `PlaylistCoverRequestBinder` 与 `requestablePlaylistCoverCandidates`，优先 1024，失败依次回退 720/480/240 和原始地址。KG 模板/已知 CDN 固定尺寸、WY 真实 query 中的 param/thumbnail 都按尺寸生成，编码参数及 fragment 保持；列表/搜索歌单列表仍独立按缩略图尺寸取用，不把大图 URL 写回 DTO。

- KG 歌曲/歌单从接口 DTO、搜索行到 SongInfo、收藏/同步、一起听和分享必须保留原始封面（含 `{size}` 模板），禁止在转换或播放入口固定为 120/240。显示、通知与封面下载时统一调用 `SongCoverUrl` 指定尺寸；播放封面首选 720，列表按 120/240 取图。历史固定尺寸封面仅对已知 KG CDN 的 `/stdmusic/<尺寸>/` 段按需替换，不改未知域名或任意数字路径，不批量改写历史数据库。

- 播放器中央采用 `ViewPager2` 固定双页：封面/CD/三行歌词与完整歌词；`PlayerPagesController` 管理视图，`PlayerActivity` 统一分发歌曲、歌词和媒体位置，两页不重复订阅或请求。顶部中央只显示分页指示器，现有功能栏、进度条和控制区保持独立。进入播放页默认显示封面页，不再持久化记忆歌词页，仅配置重建时优先恢复短期 Bundle，切歌不跳页；关闭播放页时在 `finish()` 与 `isFinishing` 的 `onPause()` 提前停帧，避免高刷歌词与动态背景在退场动画期间抢占 RenderThread。
- `PlayerActivity` 保留为生命周期与依赖注入宿主壳，业务职责已拆分至 `ui/player/controller/`：`PlayerListenTogetherController`（一起听胶囊、Sheet 与扫码切房）、`PlayerLyricsController`（歌词加载、三套渲染器、中线 Seek 与本地匹配入口）、`PlayerQueueSheetController` + `PlayerQueueAdapter`（底部队列 Sheet 与搜索）及 `PlayerControlsController`（控制栏、音质选择器与四列宫格）。
- 从迷你播放器（`HomeMiniPlayerBinder` → `PlayerActivity.startFromMiniCover`）进入播放页时，受「设置 → 播放器设置 → 封面联动」（`SettingsPrefs.isPlayerCoverLinkageEnabled`，默认开启）控制：开启时 `PlayerActivity` 使用透明窗体主题 `Theme.Pm.Player` 与 `PlayerCoverTransitionController`，启动时单封面隐身交棒并伴随迷你条整体轻沉微动、播放页封面从 1:1 正圆尺寸及实时旋转角按柔和线性曲线（进场 520ms / 退场 460ms）放大归位为 12dp 圆角方形，进场完成后静默复位迷你条；在封面页退出时迷你条整体保持静止，仅单封面纯透明淡入交叉接棒（无缩放裁切与闪动），关闭开关、非迷你入口进入或在完整歌词页退出时自动降级为原 `slide_up`/`slide_down` 转场。播放页左上角返回键移除点击涟漪。
- 封面页复用 `PlayerCoverStageLayout`：左侧方形封面在前，右侧 CD 直径为封面边长的 90%，CD 中心对齐封面右边缘，露出约半张盘；整体按实际组合宽度居中，并受剩余高度约束。`CompactDiscView` 管理旋转生命周期，`CompactDiscRenderer` 绘制亮色金属外圈、较宽间距的约 20 道同心纹、68% 半径的圆形封面、半透明黑色内圈和黑色中心孔。CD 与背景共用 `CoverFlowPaletteExtractor.extractColors()` 异步获取原始主色，外圈保留色相、降低饱和度并提高亮度，黑白封面接近白色；CD 取色不套用背景的深色/偏蓝规则。共用封面请求位图和切歌代次守卫，不重复请求；取色、Shader 和裁剪矩阵仅在封面/尺寸变化时计算，材质、高光与内层封面整盘同步旋转；暂停保留角度，隐藏或系统禁动画时停帧，detach 取消取色，释放时清除封面引用。
- 封面右侧中央通过 `PlayerCoverNotchEdge` 接入现有 ShapeableImageView 遮罩，内凹透明半圆直径为 CD 中心黑点的 1.125 倍，露出完整黑点及少量外侧遮罩。实际切换歌曲时封面向右、CD 向左，用 1 秒同时居中合拢，停留 1 秒，再用 1 秒展开，共 3 秒；缺口随合拢同步闭合以完全遮住 CD。首次绑定、同歌曲元信息刷新及隐藏页面不触发；动画内或相邻切歌间隔小于 2 秒的连切仅更新最新歌曲，不重启、排队或延长本轮动画，跨动画结束边界的连点也合并。切页、离开/销毁及视图隐藏时取消并恢复初始位置，系统禁动画时保持静态。
- 一起听胶囊仍位于原 `lyricsContainer` 顶部中央，坐标、大小和回调不变；两页歌名/歌手均位于顶部，入房统一设为 `INVISIBLE`（保留槽高度），退出恢复。封面页按顶部标题、封面、底部居中三行歌词的顺序布局；禁止移动胶囊解决重叠。
- 动态背景由 `FlowingCoverBackgroundView` 单 Canvas 绘制四个透明径向光场，不叠加模糊封面纹理；切歌只插值色板，保留轨迹相位。正常约 30fps，省电及预览约 15fps，禁动画显示静态渐变，离开页面停止。关闭动态时使用静态模糊封面，旧版模糊在线程池执行。
- 动态背景设置 Sheet 视觉复用歌词样式：歌词不透明度同款 `SeekBar` 轨道/滑块、三段 `MaterialButtonToggleGroup`、分组卡片与圆角预览；恢复默认固定为标题右侧 refresh 图标。`DynamicBackgroundSettingsWindow` 先保留标题和底部取消/保存区，再给滚动列表分配安全窗口内的剩余高度；空间不足时隐藏并暂停预览，保存按钮显式使用主题色背景。
- “播放设置 → 动态背景设置”使用 `DynamicBackgroundSettingsSheet` 独立草稿和当前歌曲色板预览；取消不写入，恢复默认只改草稿，保存通过 `SettingsPrefs` 单 JSON key 原子提交规范化参数，播放器 onResume 平滑应用。旧动态开关 key 保持不变。无歌曲预览直接使用默认色板，关闭 Sheet 必须释放预览请求及帧回调。
- `CompactLyricsView` 只接收统一媒体位置与现有 `LyricLine/LyricWord`，封面可见且播放/过渡时使用 `Choreographer` 逐帧推进。封面采用固定双行布局：有翻译/音译时第 1 行显示当前正文、第 2 行显示更小字号的翻译/音译；无翻译时第 1 行显示当前行、第 2 行显示更小字号的下一句预览。当前行超长延迟 350ms 后向左滚动、不循环；顺播切句时旧第 1 行支持由 `CompactLyricParticleEngine` 驱动的星尘粒子退场消散（配色跟随当前歌词高亮色+白色高光点缀，可在歌词设置「播放效果 → 封面歌词粒子」开关关闭，持久化至 `LyricDisplayPrefs`），无翻译时第 2 行平滑上移放大接棒，有翻译时旧翻译柔和淡出；暂停冻结、Seek 重算、禁动画静止但高亮继续更新，离开封面页、宿主停止或 View detach 立即停帧并释放采样位图。播放页封面优先请求 `SongCoverUrl.SIZE_PLAYER`（720px）；完整歌词页继续独立逐帧渲染。`PlayerSwipeDirectionPolicy` 仲裁中央横/纵手势，横滑不触发歌词浏览或 Seek。切换歌词内容须重置旧逐字行号/过渡状态；完整歌词隐藏或宿主停止时停帧但保留浏览恢复语义。
- `PlayerEngine` 在 `buildPlayer()` 中显式关闭 Media3 1.11.1 `experimentalSetDynamicSchedulingEnabled(false)`（规避 `androidx/media#3286` 导致的 `currentPosition` 休眠冻结回归）。引擎按既有 160ms 周期和 Media3 事件写入 `PlaybackClock`，各渲染端通过 `MusicController.playbackClockSnapshot` 或 `currentSmoothPositionMs()` 按需读时。快照携带媒体项代次、不连续跳转代次、单调采样时间、时长、播放态、倍速和可拖动状态。同曲采样在 15ms 死区外软校准，滞后或重复采样不能拉回位置或延长最多 320ms 的外推区间。Seek、切歌、播放态及倍速变化显式换锚点。封面、完整歌词与状态栏歌词共用该读口，设置预览沿用独立无声时钟。一起听与持久化继续使用播放器原始位置。
- `PlayerProgressController` 使用共享快照驱动主播放器原生 `SeekBar`，按毫秒展示和换算拖动位置，时间文案按秒更新。仅在播放页可见且播放时请求绘制帧，系统关闭动画时随快照更新。拖动期间采用控件本地预览，取消手势、切歌或退场时丢弃旧操作，提交统一走 `ListenTogetherManager.requestSeek()`。Canvas 特效与迷你播放器可直接复用 `playbackClockSnapshot.value.positionAt()`。

- 播放页歌词设置 Sheet 与一起听共用主题背景、卡片和圆形步进器，分显示、排版、颜色和效果四区；顶部固定深色渐变预览，下方单独滚动，Sheet 上限为可用窗口约 80%。显示设置区在“状态栏歌词”下方提供“歌词样式”（默认/Accompanist-Lyric/打字机/水墨流光/律动弹跳/聚光灯/星尘霓虹/海浪翻滚，复用 `showSettingsOptionPicker`）、“样式参数”（Accompanist-Lyric 和支持专属参数的内置特效显示，弹出 `LyricStyleParamsBottomSheet` 独立调节动效与专属色板并支持恢复默认）和“渲染帧率”（内置渲染器支持 30/60/90/120/无限制，默认无限制跟随屏幕刷新率，复用 `showSettingsOptionPicker`）。
- 歌词配色预设按样式和颜色设置项（Slot）独立维护：`ui/player/lyricstyle/LyricColorPresetRegistry` 按样式注册独立 Slot（非默认样式全部支持 Alpha `#AARRGGBB`，仅默认样式未高亮歌词保持 `#RRGGBB`）；`LyricStyleColorPresetsRepository` 复用 `LyricEffectConfigRepository.sharedStore` 并独立持久化至 `app_config`（键 `lyric.color_presets.<styleId>.<slotKey>`，默认样式代理至 `LyricDisplayPrefs`），播放器与状态栏共享六款特效色板、独立选色；编辑/删除只同步匹配旧颜色的激活色，恢复默认只重置发起端选色，保留另一端选色和非颜色参数；默认状态栏双色保持独立；`LyricColorPresetsActivity` 现为原生全屏 Edge-to-Edge 渐变页（无外层卡片，支持 3 列胶囊色板、右上角三点菜单展开「编辑 / 重置」及长按颜色进入编辑态显示删除图标、焦点分组定位高亮），并复用通用原生 `ColorPickerBottomSheet`（HSV 2D 面板 + 居中 RGBA 数值 + Hue/Alpha 滑条 + Hex 输入）编辑或新增颜色；状态栏歌词与歌词颜色管理均复用原生取色器，不再保留旧 H5 取色资源。
- 主歌词特效配置统一存入 `pm_local_music.db` v17 新增的通用 SQLite 配置表 `app_config`（由 `utils/localdata/AppConfigStore` 提供线程安全内存缓存、按 `namespace` 归类及 `migrateOnce` 迁移能力，供后续迁入其他设置项）；`ui/player/lyricstyle/LyricEffectConfigRepository` 管理 `lyric.effect_config` 的归一化读写与单样式重置。
- `KaraokeLyricsView` 已按职责拆分为 `ui/player/lyricstyle/` 下的 `KaraokeLyricLayoutEngine`（折行、字素级时间插值、视觉行 `RowSweepTimeline` 与相对基线 `EffectLineLayout` / `RowDualLayout` 缓存）、`KaraokeBrowseController`（手势/惯性/3 秒自动回弹）、`LyricV2ScrollController`（统一驱动默认及全部 6 款内置特效，移植自 Accompanist v2 的 650ms FastOutSlowIn + 三次多项式速度衔接 Retargeting + 240Hz 耦合弹簧链，焦点行领跑、上方已唱行按距离递减直推并向上耦合挤压传递（带防重叠护栏）、下方待唱行呈耦合波浪传导）、`LyricFrameRateLimiter`（Choreographer 限帧）、`SecondaryLyricCanvasDrawer`（为默认样式提供 V2 跨折行软边 `DST_IN` 推进与 1dp 微浮起，为其余 6 款特效分别实现对应风格的副歌词推进效果）及 7 款独立 Canvas 渲染器（含默认 `DefaultLyricLineRenderer`——采用 `RowSweepTimeline` 整行 `"M"` 宽度软边渐变遮罩 `DST_IN` 推进与 700ms 轻盈微浮起，以及打字机、水墨流光、律动弹跳、聚光灯离屏模糊缓存、星尘霓虹、海浪翻滚）。主播放页内置样式统一由 `KaraokeLyricsView` 渲染并共用 V2 滚动动画；`CompactLyricsView` 保持原实现不变；`onDraw` 使用单帧 $O(V)$ 前缀和排版，`LyricsFadeLayout` 使用原生硬件垂直边缘淡出替代全屏 `saveLayer`。
- 完整歌词页的默认和 6 款内置特效由 `KaraokeInterludeDots` 在严格大于 5 秒的前奏或 KRC/YRC 句间空档作为按需展开的独立视觉行（`KaraokeVisualTimeline`）参与级联弹簧滚动，绘制逐个渐亮至纯白的三点间奏灯并伴随 3 秒周期慢速呼吸缩放（0.88x～1.22x）。`PlayerActivity` 传入歌词格式，LRC 只判断前奏。Canvas 复用现有毫秒进度和级联滚动，暂停冻结、Seek 重算，浏览行号和跳转只对应歌词原行。Accompanist-Lyric 沿用其呼吸点组件与样式参数。
- 歌词设置预览由 `ui/player/LyricPreviewController` 管理独立 8 秒无声样本时钟，默认逐行复用 `LyricsAdapter`，默认逐字或内置特效复用 `KaraokeLyricsView`，Accompanist-Lyric 使用 `AccompanistLyricsHost`，禁止读取或修改真实播放器进度；样式/模式/参数更新保留模拟进度。`LyricSettingsSheetWindow` 负责宿主/IME 可见性、颜色管理返回刷新和尺寸分配；打开二级参数 Sheet 时暂停外层预览，关闭后恢复；暂停必须停止预览 tick 与渲染器帧，关闭必须释放。系统禁动画时静态高亮；大字号按实际换行高度扩展预览；小窗口先压缩预览，无法同时保留完整当前行与设置操作区时临时隐藏并暂停预览。
- 歌词设置继续使用 `LyricDisplayPrefs` 即时保存及原播放器刷新回调；`LyricSettingsStepper` 统一数字输入与长按，字号 12–30sp、放大增量 2–8sp，非法输入恢复最后有效值，失焦/完成/关闭提交，松手、边界或离开界面停止长按。


- `MusicController` 是 UI 和 Service 使用的统一播放器门面，也是 App 级播放单例；`MusicService` 只负责托管 `PlayerEngine` 的 `MediaSession`（`addSession()` + `setSessionActivity()` 指向 `PlayerActivity`）、发布系统媒体通知和状态栏歌词，不在 `onDestroy()` 中释放播放器。只有明确的应用级退出 / 进程级清理流程才调用 `MusicController.release()`。
- 媒体通知由 Media3 默认 `DefaultMediaNotificationProvider` 发布（沿用通知 id 13 与 `music_channel` 渠道、小图标 `ic_pm_icon`），标题/歌手/封面取自 `MediaItem.MediaMetadata`，上一首/下一首取自 `Player` 命令；禁止恢复手写 `PlayerNotificationManager` 或自行 `startForeground()`。会话 id 固定为 `PisamusicMusicSession`，播放器因音频渲染器策略重建时通过 `MediaSession.setPlayer()` 更换底层播放器，保留会话与共享缓存；媒体会话通知本身豁免 Android 13+ 的通知权限，工程内不要依赖通知权限保证播放通知可见。
- `PlaybackServiceCoordinator` 在界面进入、真实播放请求与实际播放状态变化时协调 `MusicService` 启动，服务实例令牌防止旧实例销毁覆盖新实例，启动失败记录诊断且限频；进程级播放期间每 30 秒检查服务实例令牌，正常不重复启动；不强行绕过系统后台启动限制。`MusicService` 使用 Media3 默认前台超时；Media3 1.11+ 通过 `onConnectAsync` 明确授予可信控制器/本进程读取时间线、当前媒体项、元数据及播放操作权限，连接时提供收藏和状态栏歌词两项 `SessionCommand` 与按钮布局，播放器重建及状态变化同步布局，仍禁止外部插入/替换任意业务队列。`MediaSessionWatchdog` 每 30 秒检查未受抑制的真实播放/缓冲状态，通知首次未发布或发布后丢失均以 30/60/120 秒退避重试，通知控制器断开时限频重建服务绑定；暂停、音频焦点抑制及通知渠道明确禁用时不强制重发，不绕过系统前台服务限制。健康日志记录控制器连接/断开、通知权限/渠道、前台服务状态和启动拒绝。正常检查不联网、不抢音频焦点。`PlayerEngine` 使用 `WAKE_MODE_LOCAL` 与 `WAKE_LOCK`；`MediaButtonReceiver` 和 `onPlaybackResumption` 复用已有冷启动队列恢复任务，不自动恢复普通冷启动播放；使用 `MediaLibraryService` / `MediaLibrarySession` 和平台 MediaBrowser 双入口；会话仍由 PlayerEngine 持有。普通媒体库仅空根，系统最近播放树交由 Media3；仅可信控制器或本进程接入，拒绝外部任意 URI、队列插入及替换。`isForPlayback=false` 只读取当前歌曲或本地持久化快照的标题与歌手，不触发恢复或取链；真实续播恢复队列并刷新当前媒体项（包括云盘临时地址），使用请求代次、暂停代次、播放器及队列身份防止迟到结果。普通主界面/播放页仍恢复队列但不自动播放。
- `PlaylistManager` 管理播放列表、当前下标、下一首队列和 `StateFlow`；主列表与“下一首播放”队列都按 `SongType + songId` 识别歌曲，同一音源同一歌曲不得重复入队，已有占位歌曲执行插播时应移动到目标位置而不是复制。
- `PlayerEngine` 管理 ExoPlayer、MediaSession、播放事件、进度、播放模式和状态持久化。媒体通知使用 Media3 1.11.1 的 `MediaSession.setMediaButtonPreferences` 只下发收藏切换和状态栏歌词开关两个 `SessionCommand` 按钮（自定义图标走 `setCustomIconResId`），上一曲/播放暂停/下一曲由 Media3 按 playerCommands 默认生成并进入紧凑视图，不再自行实现三大按钮，否则 action 超过系统显示上限会截断末尾按钮；收藏态由 `MusicController` 注入的 `LoveManager` 回调提供，歌词开关直接读写 `StatusBarLyricPrefs`（`StatusBarLyricOverlayController` 监听 prefs 自动生效），会话重建及后连接控制器都要重新下发按钮。
- 播放队列非空时，MediaSession 在队尾也发布 `COMMAND_SEEK_TO_NEXT` 和 `COMMAND_SEEK_TO_NEXT_MEDIA_ITEM`。两种命令都走 `PlayerEngine.next(manual = true)`，优先消费插播队列，单曲循环下手动下一曲可从队尾回到队首。系统保留下一曲的位置，收藏保持第一个自定义动作。
- `SongType.CLOUD` 使用稳定的 `source + uuid` 进入普通歌曲队列和播放状态；队列及持久化只保存稳定歌曲信息，实际播放、自动/手动切歌和恢复当前歌曲前由 `PlayerEngine` 重新请求临时播放地址并原子替换对应 MediaItem。Cloud 播放地址不得提前为整批队列签发，也不得写入收藏、歌单、分享或播放状态。
- 主播放页使用 `PlaybackButtonStateRenderer` 默认 `ROTATING_ICON` 模式（`STATE_BUFFERING` 显示 `ic_loading_loop_24` 并以 1.5 秒周期旋转）；全站 52dp 悬浮迷你播放器（`HomeMiniPlayerBinder`）使用 `EXTERNAL_RING` 模式，内部复用原生 500ms AVD 播放/暂停形变（缓冲期跟随 `playWhenReadyFlow`），外圈 42dp `MiniPlayerProgressRingView` 负责显示真实播放进度与 160ms 防抖的 195° 彗星缓冲流光。迷你播放器黑胶旋转（`MiniPlayerCoverMotion`）、进度环与气泡水底盘（`MiniPlayerSparklingWaterView`）受 `RESUMED` + `onVisibilityAggregated` 双门控，防止透明主题 `PlayerActivity` 打开时宿主页后台刷帧。
- 主播放页播放键使用 `bg_play_pause_circle.xml` 的半透明径向渐变、细边与圆形按压波纹，配白色图标。径向渐变在缓冲按钮旋转时保持圆底观感稳定。
- `PlayerEngine` 默认使用 Media3 原生音频渲染器；只有宽声场处理确实启用时才接入 `AudioEffectsRenderersFactory`，音频渲染异常时应回退到原生渲染器并对当前歌曲重试一次。
- `MediaItemFactory` 创建延迟解析的 `MediaItem`。
- `PlayUrlGetter` 负责 KG / WY / KW / LOCAL 播放地址解析和音质降级。
- `player/source/`（`PlaybackSourceResolver`、`PlaybackSourceMatcher` V2、`PlaybackSourceNormalizer`、`PlaybackSourceMetadataResolver`、`PlaybackSourceMetadataParser`、`PlaybackSourceMetadataGateway`、`PlaybackSourceMetadataCache`、`PlaybackSourceQueryPlanner`、`PlaybackSourceQualitySelector`、`PlaybackSourceMatchCache`、`PlaybackSourceStateStore`、`PlaybackSourceTraceCollector`）负责酷狗在线歌曲自动换源解析（V2 懒加载原曲 KRM/精确 hash 元数据校正、最多 2 条搜索词规划、按需歌手官方别名补充、最大权重一对一歌手匹配与版本硬冲突拒绝）、匹配映射持久化（`playback_source_match_cache` 按 `MATCHER_VERSION = 2` 隔离，不混入 Media3 物理缓存 key）及独立元数据缓存（`playback_source_metadata.db`，曲目/歌手 7 天 LRU、失败 60 秒内存节流、异常降级内存），受 `BootstrapPlaybackSourceFallback` 策略控制并在一起听房间中禁用；全屏播放页通过 `SongSourceTagBinder` 展示可点击「换」角标并支持一键回源重播。
- PisaMusic 系统账号 VIP 仅由外层 `server` 的公开 `vip` / `vipExpiresAt` / `vipLevel` 下发并由 `AccountSessionStore` 内部保存（`vipLevel` 仅用于内部本地权益匹配如批量下载上限）；它与 `MusicCookieManager` 管理的 KG / WY 第三方账号及其 VIP 完全分离。除“我的”页可在邮箱下为有效 VIP 显示金色纯到期时间标签外，Android 其他页面、侧拉栏、弹窗均不得展示系统 VIP 等级或标识。
- 播放与下载音质分离：取消系统会员档位限制，旧 Bootstrap nonVipQualityCount 仅兼容（固定 5）。前端音质选择器不锁定，允许保存高音质偏好并保持显示用户所选偏好；开启路由时实际播放取链与 Media3 本地缓存键强制按最低档位执行，VIP、本地音乐与网盘及下载目录保持独立。WY 统一优先使用下发的 `playbackQuality.wyRealIp`。服务端 `X-PM-Playback-Quality` 与请求不一致时（`wy-br` / `wy-level` 先做等价归一化避免误判）强制刷新权限并重绑有效档位而非混写，已有未知来源缓存使用新版本键隔离。**权限策略不再在播放期间或回到前台时定时/轮询刷新，统一仅由启动聚合、账号变化、主动刷新及服务端音质策略不一致纠偏驱动；听歌统计冷启动复用 batch 上报返回的 `summary` 且移除 `MineFragment.onResume` 自动请求；云盘与歌单广场改为首次真正可见时懒加载且云盘搜索不重复拉取 `summary`；`ConfigManager` 提供全局 Single-flight 账号/设备凭证刷新，进程回收直进 `MainActivity` 时统一走单次聚合 `POST /api/config/startup` 恢复快照。**
- 批量下载由启动配置 `bootstrap.batchDownload`（`ConfigManager.getBatchDownloadPolicy()`，持久化至 `BootstrapRuntimeCache`）结合 `BatchDownloadPolicy` 本地校验：未登录用户禁止批量下载，三类批量管理页操作菜单中的“下载”项置灰，点击提示“该功能需登录使用”并跳转 `LoginActivity`（单曲下载仍走游客下载配额）；已登录用户按过滤本地/不可播/去重后的实际需下载数（`plan.validCount`）校验上限（注册用户默认 10 首、VIP1 默认 100 首，高阶 VIP 按 `vipLevel` 匹配并向下回落），超出拦截并提示“为防止触发接口限流，单次下载最多n首！”，超过 100 首且未超当前 VIP 上限时保留二次确认。
- 播放设置页（`PlaybackSettingsActivity`）新增“默认播放音质”`[K]` / `[Y]`（标题旁复用 `SongSourceTagBinder`），与播放页切换音质共用 `SettingsPrefs.getPlaybackQualityKey / setPlaybackQualityKey`；下载设置页（`DownloadSettingsActivity`）新增“默认下载音质”`[K]` / `[Y]`（`SettingsPrefs.getDownloadQualityKey / setDownloadQualityKey`），选项首位额外提供“每次询问”且默认选中，设为固定音质时单曲与批量下载（`BaseDownloadActivity`）该音源直接按默认音质入队。
- `PlayerStateStore` 使用 SharedPreferences + kotlinx.serialization 持久化跨会话播放状态。
- 迷你播放器通过 `SongCoverUrl.getSongCoverData(...)` 使用歌曲已有封面。本地队列项缺少 `embeddedCoverArt` 时，由 `HomeMiniPlayerBinder` 在 IO 线程按歌曲的文件路径或 URI 补读内嵌封面，切歌取消旧请求，读取期间保留当前封面。读取不到或解码失败时显示默认封面。
- 搜索、收藏、本地/已下载、歌单详情、云盘和首页每日推荐的普通歌曲行统一使用 `item_song_list.xml`、`SongListItemBinder` 与 `SongListPlaybackStateObserver`；页面仅通过参数控制收藏/下载/更多按钮。当前歌曲按 `SongType + id` 识别，歌名和歌手使用 primary，封面显示三线频谱，播放时跳动、暂停时静止；按钮颜色不跟随当前态变化。本地/已下载行及其更多菜单均不展示下载、分享。
- 除主播放界面外，普通页面的可见内容统一以 `@dimen/pm_page_content_start`（12dp）作为页面左基线；返回箭头与三条杠菜单使用 `Widget.Pm.PageLeadingAction`。页面返回箭头直接使用 `ic_chevron_left_24`。嵌套 RecyclerView 必须按最终可见内容计算，不得把父容器 start padding 与歌曲/歌单 item 的 start padding 重复叠加。
- 酷狗、网易、自建歌单和“我的收藏”详情统一复用 `ui/playlistdetail/` 的 Header、歌曲内容、搜索和顶栏交互模块；搜索只过滤当前显示，播放仍按完整歌单以及 `type + id` 定位。Header 使用全宽大封面、顶部 scrim、底部羽化渐变、两行以内标题与描述，以及“播放全部 / 收藏”双按钮。禁止加入分享人、VIP、热播等非产品字段。
- 顶栏动作顺序固定为搜索、分享、更多；分享复用 `ShareBottomSheet`，更多复用 `PlaylistActionBottomSheet`。顶栏和播放横幅的空白区域必须消费点击，只有显式“播放全部”与播放图标可以开始播放。
- 歌单详情只保留 `activity_playlist_detail.xml` 中一份 52dp 紧凑工具条，并与“我的”页共用 `CoordinatorLayout + AppBarLayout + CollapsingToolbarLayout` 推拉门结构：封面、标题、描述和双按钮位于 `parallax` 折叠层，工具条作为无 `scrollFlags` 的 AppBar 直接子项向上推进并固定在 Header 下方，顶部 Header 按同一 200dp 折叠进度向下渐显，最终在封面前闭合。四类详情页统一使用静态 `PlaylistDetailHeaderController`、`PlaylistDetailContentAdapter` 和 `PlaylistDetailInteractionController`；不得恢复 RecyclerView Header、`playAllAnchor` 手动位移或 Header/外层两套工具条显隐切换。顶栏不放置批量操作按钮；本地歌单详情页（`LocalPlaylistDetailActivity`）通过粘性工具条右侧的 `batchPlaylistButton` 激活进入 `LocalPlaylistSongManagementActivity`；“我的收藏”详情页（`LovedSongsPlaylistActivity`）同样通过该按钮激活进入 `LovedSongsManagementActivity`，KG/WY 在线歌单详情通过同一按钮进入 `OnlinePlaylistBatchActivity`，不增加顶栏批量入口。
- 本地歌单歌曲批量管理页（`LocalPlaylistSongManagementActivity`）与我的收藏批量管理页（`LovedSongsManagementActivity`）均复用 `layout_pm_batch_selection.xml`、`item_pm_batch_song.xml` 及其规则（Edge-to-Edge、状态栏占位、搜索防抖过滤、40 条窗口滑动分页、全选、反选与危险色确认弹窗），分别以 `PlaylistCollectionManager.playlistsFlow`（删除本地歌单歌曲）与 `LoveManager.loveListFlow`（批量取消收藏）为权威数据源。
- 本地歌单和“我的收藏”不可重复收藏，Header 显示禁用的“已收藏”。“我的收藏”右上角搜索入口进入 `LovedSongsSearchActivity` 独立页面；独立搜索页按歌名或歌手实时过滤展示，但单击结果与“播放全部”都必须使用按当前排序排列的完整收藏列表作为播放队列。
- 2026-12-15 歌曲排序见 [跨端排序契约](../agents/CROSS_MODULE.md#歌曲列表排序2026-12-15)。自建歌单、我的收藏和本地音乐（全部及独立分组）共用 `librarysort/LibrarySortController`、`LibrarySort`。详情与批量页用同一排序菜单；仅这三类批量页接入 `BatchSongDrag`，按行尾手柄拖动，勾选保留。搜索过滤时禁拖，松手校验原列表和排序版本后按完整列表持久化；普通多选、云盘和在线歌单保持原行为。首次选择手动保存当前完整顺序，后续切换恢复上次手动记录。快捷播放及 NFC 收藏播放通过 `LoveManager.playbackSongs()` 读取当前顺序。
- `pm_local_music.db` V30 新增 `library_sort_preferences`、`library_sort_items`、`library_sort_bootstrap`。排序与原始顺序独立；本机曲库用 recordId，分组区分 groupKey，未登录与本机曲库不入 outbox。账号歌单/收藏经 `LibrarySortStore` 同事务保存排序和 outbox，`SyncManager` 按服务端能力独立发送，升级按账号完整对账；大列表用 `sync/LibrarySortUpload.kt` 分块，超时重试保留 opId。真实路径和 LOCAL 收藏位置不上传，不重排正在播放的队列。
- 播放页 3D 音效入口进入 `AudioEffectsActivity`；音效配置集中在 `audioeffect/` 模块，本地通过 SharedPreferences + kotlinx.serialization 保存，不同步到服务端。`AudioEffectsManager` 绑定 ExoPlayer `audioSessionId` 后使用系统 `DynamicsProcessing` / `Equalizer`、`BassBoost` 生效；宽声场由 Media3 `StereoWidenerAudioProcessor` 在 `DefaultAudioSink` 前做双声道 PCM Mid/Side 处理，处理器旁路时不能直接把同一个 `ByteBuffer` 作为源和目标复制。新增音效能力优先扩展该模块，不要把 AudioEffect 生命周期放进 Activity。
- 普通在线歌曲播放失败继续沿用“播放失败处理”（暂停或切换本地 / 已缓存 / 已下载列表）；播放行为分组新增默认开启的“无源自动下一曲”。仅在换源解析终态 NoAvailableSourceException 且原音源实际取链失败时保留原 Message 并自动下一曲；插播优先，遵循顺序/随机队列，单曲循环也跳过无源项，一轮失败曲目不重复尝试。用户手动操作或实际播放后重置；关闭开关、一起听、暂停恢复、过期请求、账号及配额终态错误不自动跳转。prefer 模式在原有 15 秒总预算内预留原源取链时间。
- 在线播放缓存只通过 `player/cache/PlaybackMediaCache` 门面访问：队列项先在 IO 登记 descriptor / catalog，再一次性交付 `pmcache://media/<cacheKey>` 逻辑 URI；Main 不得按歌曲写物理缓存目录或 prepare 占位 URI。缓存身份固定为规范化 `source + songId + qualityKey`，每个在线 `MediaItem` 绑定构造时冻结的实际音质，目录同步从当前 player item 校验，不得用之后变化的全局音质偏好推断。
- Cloud 音质固定为唯一的“默认”档（`cloud:default`），不参与 KG / WY / KW VIP 音质策略；是否可播放只看歌曲 `playable` 与 server 实时响应。Cloud 必须旁路 `PlaybackMediaCache`，每次播放、切歌和下载临近使用时重新取 URL，避免持久缓存或旧签名绕过后台禁用状态。
- 真实播放 URL 只存在进程内 TTL 注册表，不写入目录或持久化；LOCAL 的 `content://` / file URI 必须旁路播放缓存。仅已知总长、从字节 0 开始连续完整覆盖的 `READY` 项可进入已缓存回退，未知总长、缺口或部分字节一律排除。
- `Media3CacheStore` 独占 `SimpleCache`（统一使用 512KB `CacheDataSink` 分片以减少读写锁竞争），由 Media3 管理 Range、Span 和物理 LRU；统计和清理均通过 facade，清理仅移除资源且不得释放活跃 cache。目录索引继续写入 `pm_local_music.db`（v25）的 `cached_playback_records`，兼容列 `play_url` 不得恢复运行时读写。独立维护 `ExpectedContentLengthStore`（内存 + `expected_total_bytes` 列）记录可信资源总长；`RefreshingOriginDataSource` 校验 `Content-Range` / `Content-Length` 并在源站提前返回 EOF 时执行流内 Range 重连续读，仍未读满抛出 `PrematureEofIOException` 阻止 `CacheDataSource` 写坏截断长度；在线歌曲起播后由 `PlaybackFullCacheCoordinator` 在后台全速拉满整首剩余分片（暂停继续下完，切歌、切音质、清空或销毁时取消），`PlayerEngine` 在 `STATE_ENDED` 早于歌曲可信时长时自动修复/清理截断缓存并从断点续播。
- `PlaybackMediaCache.release()` 只用于 renderer / ExoPlayer 内部重建时释放可重开的缓存实例；播放器最终退出必须调用不可逆 `shutdown()`。所有 descriptor、catalog、cache store 和媒体项操作都受同一终止门禁保护，终止会等待在途操作，之后禁止迟到任务重新登记或惰性重开缓存。
- 播放页“动态歌词背景”默认开启：背景由封面取色流光层、低透明度原模糊封面纹理和既有黑色遮罩组成；关闭时必须完整恢复原静态模糊封面。流光与封面漂移动画只在页面可见且系统允许动画时运行，切歌必须拒绝旧封面/旧色板迟到结果，页面销毁时释放 Coil 请求与所有 Animator。
- “设置 - 播放设置 - 与其他应用同时播放”的最终策略由 Media3 与 `AudioCoexistenceController` 协同实现：Off 仅由 Media3 标准音频焦点处理普通外部媒体竞争（`handleAudioFocus=true`），明确的本机 PLAY（界面、媒体按钮、通知栏、MediaSession 或直接控制）会重新请求焦点；实际通话或采集期间系统、厂商仍可能拒绝焦点或静音。Partial 关闭 Media3 自动焦点，仅由 `AudioCoexistenceController` 对通信、录音/屏幕采集 CJ 的进入边沿暂停一次；明确本机 PLAY 只覆盖当前 CJ，离开后再次进入才重新评估。All/Never 关闭 Media3 自动焦点，也不由控制器策略暂停。noisy 处理始终保留。普通应用收到的 `AudioPlaybackConfiguration` 归属可能被匿名化，不要描述或承诺通过播放回调识别外部普通媒体，也不要引入隐藏 API、特殊权限或 Accessibility；系统或厂商的通话限制也不能描述为 App 可完全绕过。
- 仅 Partial 可自动恢复由 `AudioCoexistenceController` 自己创建并确认的 CJ 策略暂停；Off 的焦点丢失与恢复完全由 Media3 音频焦点处理，不具备控制器恢复资格。任何后续用户、系统、通知栏、耳机 noisy、睡眠定时器或一起听暂停都必须撤销自动恢复资格与异步待播放任务。
- 明确 PLAY/PAUSE 必须幂等，toggle 只用于真正的 PLAY_PAUSE 动作，并依据 playWhenReady 而不是 isPlaying 判断用户意图。
- 播放诊断事件保存在 pm_local_music.db 的 playback_diagnostic_events；只记录离散控制/状态、source+songId 和无敏感信息的设备状态，最多 300 条，不上传 URL、token、Cookie、歌词或本地路径。
- 通用二级设置页继承 `SubSettingsActivity`，使用 `SubSettingsSection` / `SubSettingsItem` 声明无图标的 Option、Navigation、Info 和 Switch 列表；下载、歌词、同步等新二级设置优先复用该模板，不要复制 Activity 外壳和列表绑定逻辑。
- “设置 - 下载设置”由 `DownloadSettingsActivity` 聚合下载位置、文件名命名规则、默认下载音质（KG / WY）、下载歌词、写入封面、写入标签和写入歌词；主设置页只保留一个“下载设置”入口。下载歌词是独立同目录文件选项，固定为关闭、逐字歌词、逐行歌词、全部四态：逐字模式无逐字时回退逐行，全部模式保存所有可用版本；KG 使用 KRC/LRC、WY 使用 YRC/LRC、云盘保留服务端 LRC/TXT，KW 当前无歌词来源。歌词文件使用音频实际 basename，下载后的本地读取顺序为 KRC/YRC、LRC、TXT；原“写入歌词”仅控制音频标签内嵌，二者不得混用。二级设置项的 `summary` 可选，不传时保持单行居中，传入时标题在上、较小且较淡的说明在下。
- 下载任务仓库在后台恢复 `pm_download_tasks.db`。下载管理「已完成」先从任务快照读取 30 条，冷启动时可经 SQLite 索引读取首批记录，恢复期间按最近一条记录续查，恢复后切换到完整任务快照。搜索、总数、批量选择、清理和播放全部基于完整任务结果，任务文件可用性继续随可见行检查。
- 歌曲下载统一先写入 `download/task/DownloadTaskRepository`，再由 `DownloadManager` / `DownloadTransferKernel` 执行；任务状态覆盖准备、下载、文件处理、完成、失败与取消，音频目标路径和实际歌词 sidecar 路径必须随任务持久化。下载管理读取同一仓库提供的首批记录与任务快照，批量下载复用同一任务入口。任务记录保存在独立 `pm_download_tasks.db`；进程重启后的未完成任务转为失败，避免永久卡在“下载中”。
- 歌曲下载入队前由 `DownloadQueueCoordinator` 联合 `download/quota/SongDownloadQuotaRepository` 统一门禁：先按本地已存在/活跃队列预过滤，仅对实际需新建任务的曲目按批次调用加密接口 `POST /api/song-downloads/v2/prepare` 预检配额（不扣次）；联网失败或配额不足时阻断入队，并由 `BaseDownloadActivity` 调用 `SongDownloadQuotaDialog`（复用 `PmMinimalDialog`）提示剩余配额。
- “设置 - 状态栏歌词”直接进入 StatusBarLyricSettingsActivity；普通歌词样式、颜色预设仅由播放页歌词设置 Sheet 调整。
- “设置 - 数据管理”由 `DataSettingsActivity` 聚合收藏与同步、缓存管理、导入与导出，顺序固定为“收藏与同步、缓存管理、导入与导出”；“收藏与同步”进入 `FavoritesSyncSettingsActivity`，展示登录状态、最近同步、错误状态并提供“立即同步 / 去登录”入口；原 `DataManagementActivity` 的页面标题改为“导入与导出”，继续负责本地收藏和歌单的备份、恢复及清除，并承载故障统计与上报。主设置页入口顺序为播放设置、状态栏歌词、下载设置、外观主题、数据管理、更多设置；Debug 构建中的开发者调试位于反馈之前。
- “导入与导出”页保留本地数据的收藏歌曲、歌单总数、数据占用三项指标；歌单与收藏、播放日志卡片采用图标加标题左侧、操作按钮右侧的左右布局，歌单与收藏使用同款“导入 / 导出”按钮，页面不展示额外说明文案；故障上报以同款卡片承载统计和上报按钮。前三张卡片标题左侧统一使用 `data_icon_local.webp`、`data_icon_playlist.webp`、`data_icon_diagnostics.webp` 渐变图标。

## 本地数据

- 下载换源 V3：按启动配置 `downloadProtocolVersion` 协商预检与取链，任务持久化协议及实际资源身份（任务库 v8），仅详情显示实际音源标签与音质；传输按实际音源发请求，歌词、封面和标签仍使用原曲。旧任务继续 V2。共享规则见 [下载契约](../server/apidoc/songDownloads/overview.md)。
- 下载任务以 `pm_download_tasks.db` 的 `download_tasks` 表为主存储，由 `DownloadTaskRepository` 管理；“我的 → 下载管理”分为下载中与已完成，支持搜索和批量删除。选择一并删除文件时，只删除任务精确记录的音频、`.part` 和同目录歌词文件；物理删除失败必须保留对应任务记录，便于用户重试。
- 自建本地歌单及其歌曲关系以 `pm_local_music.db` SQLite 数据库为主存储，由 `LocalPlaylistDbStore` 管理。
- 收藏歌曲以 `pm_local_music.db` 的 `favorite_songs` 表为主存储，由 `LoveManager` 管理；旧版 `loveList.json` 仅用于一次性读取迁移，ZIP 同名条目由权威数据即时生成，不再写备份镜像。
- `PlaylistCollectionManager` 仍是收藏/自建歌单的统一入口；网络歌单收藏写入 `favorite_playlists`，自建歌单写入本地歌单表。旧版 `collected_playlists.json` 与 `songs_<playlistId>.json` 会在加载时迁移到 SQLite。
- 本地歌单 JSON 文件仅用于导入导出兼容和备份镜像，收藏歌曲不再写 JSON 文件，不要再作为新的运行时主存储。
- “我的”页本地歌单分组头左侧管理图标进入 `LocalPlaylistManagementActivity`，右侧加号继续新建歌单。管理页只处理 `CollectedPlaylistType.LOCAL`：从 `playlistsFlow` 接收权威数据，搜索结果按 40 条分段展示；全选、反选和删除选择均以完整筛选快照为准，批量删除确认统一复用 `PlaylistDeleteConfirmation`。
- 酷狗 / 网易第三方登录态统一由 `MusicCookieManager` 管理，存储在 `pm_local_music.db` 的 `third_party_login_sessions` 表；Cookie 与第三方用户摘要（昵称、用户名、第三方 VIP、头像、背景图等）都从该入口读取，不要恢复 `kugou_cookie_user.json`、`wy_cookie_user.json` 或侧栏 profile JSON 缓存作为运行时来源。不得用该存储推断或展示 PisaMusic 系统账号 VIP。所有登录保存、用户态接口（`user/account`、`user/playlist`、`user/vip/detail`、`login/refresh`、`login/token`）、账号有效性校验与凭证投稿必须先通过 `ThirdPartyCookiePolicy` 强校验（WY 必须含有效 `MUSIC_U` 且无 `Set-Cookie` 属性污染，KG 必须含有效 `token` 与非 `0` `userid` 且 `/login/token` 返回 `userid` 一致），并统一附加 `timestamp` 查询参数与 `x-apicache-bypass: 1` 请求头绕过上游 `apicache` 2 分钟全路由缓存（防止酷狗 `apicache` 不按 Cookie 区分键导致跨账号串号）；`WyWebPlaylistLoginActivity` 网易云网页登录使用独立 WebView Profile 并在打开/关闭时清空残留 Cookie（支持多 Profile 但不可用时拒绝回退全局 CookieManager），未登录成功产生的游客 Cookie（如 `NMTID`）禁止落盘，也不得经 `CookieSessionHttp` 穿透到网关默认账号。
- `ThirdPartyAccountsActivity` / `ThirdPartyAccountsViewModel` 管理 KG、WY、QQ 等第三方音乐账号。KG/WY 歌单导入与批量清除使用原有入口。账号页进入或登录返回时对照本机凭证校验有效性，KG 查 `/user/vip/detail`，WY 查 `/user/account` 并比对本人 UID，再查 `/vip/info/v2` 的音乐会员期限。验证通过且具有音源 VIP 的昵称尾部显示 `VIP`。KG/WY/QQ 会员判断采用显式标记与有效期，未知以 nullable Boolean（数据库 -1）表示，不从 vip_type 或缺失字段推断非会员；KG/KL 的网关 `/user/vip/detail` 实际 HTTP 502 或明确业务错误 20017 判定凭证失效；未收到 HTTP 响应及其他接口的 502 不套用此规则。KLAUTO 查询失败不能当作空权益，领取后必须按最新成功查询结果展示。
- QQ 账号由 `QqMusicSessionStore` 按当前 PisaMusic 账号隔离加密保存。点击「导入 Cookie」立即走签名 music-service 的 QQ Python 子服务。先查 `/qq/login/check_expired`，用明确的 `data.expired` 判断过期。有效时并行读取 `/qq/user/get_vip_info` 与 `/qq/user/{euin}/homepage`，资料不全或缺少加密 UIN 时从同子服务 `/qq/user/{uin}/created_songlists` 的本人歌单补昵称和头像。验证成功才写本机并带会话标识返回三方账号页，返回时复用已获取结果。QQ 单账号、批量和自动刷新走 `/qq/login/refresh_credential`，新凭证经同账号和有效性检查后才写回。校验失败保留本机原凭证。
- KG/WY/QQ 新登录返回且确认本人音源账号为 VIP 时，`ThirdPartyAccountsViewModel` 通过 `GET /api/config/get?id=ask_for_vip_account` 读取 Admin 动态配置。配置用字符串类型保存 JSON 对象 `{"text":"检测到您登录了VIP账号，是否参与投稿计划？","show":1}`。只有 `show=1` 显示，空文案使用默认提示。确认复用现有投稿并复核会话，取消关闭弹窗。普通进入页面或刷新凭证时不触发邀请。
- `MusicCookieManager` 提供会话快照与 changes Flow；校验结果保存于 `app_config` 的 `third_party_login.validity.<source>`，以会话指纹绑定、重启恢复，Cookie/账号更新或清除即失效。校验、清除及导入候选缓存写入必须在同一会话边界复核快照，禁止旧请求覆盖新登录；清除只删第三方会话/校验及候选缓存，不删已导入歌单或系统账号。
- 三方账号页的单账号/批量刷新统一由 `ThirdPartyAccountsRepository` 调度：KG 直连 `kg-service/login/token`，携带 token、userid、x-key、res-dec 查询参数及合成 Cookie 请求头，严格校验响应新 token/相同 userid；WY 直连 `wy-service/login/refresh`，附原 Cookie，仅以正文 `MUSIC_U` 更新原会话。请求失败保留原凭证；成功落库后重查有效性，明确过期同样算失败，查询网络异常不回滚已轮换的凭证。失败提示“KG刷新失败，请手动重新登录”或“WY刷新失败，请手动重新登录”，两者失败合并为“KG、WY刷新失败，请手动重新登录”；刷新写回仍受会话快照保护。列表顶部固定自动刷新开关及时间/结果；默认关闭，只在进入页面且距上次尝试超过 24 小时（或从未刷新）时自动刷新已有会话，不运行后台定时任务。开关和最近一轮尝试结果保存于 `app_config` 的 `third_party_login.refresh_settings` / `third_party_login.refresh_result`；批量有任一失败即记录失败，无登录或全部会话已变更不更新记录。
- 三方歌单导入候选缓存存储于 `pm_local_music.db`（v19）的 `third_party_playlist_candidates` 与 `third_party_playlist_cache_meta` 表，由 `ThirdPartyPlaylistCandidateStore` 与 `ThirdPartyPlaylistImportRepository` 管理；`MusicCookieManager` 注销或切换三方账号 `userId` 时联动清理对应平台缓存。
- 主界面侧拉栏只保留“导入歌单 + K/Y 状态标签 + 右箭头”整行入口，进入 `ThirdPartyAccountsActivity`；不再展示独立三方头像、账号双列或清除按钮。标签通过 `SongSourceTagBinder.active` 复用原音源外观，只有与当前会话绑定的校验结果为 VALID 时亮起，其他情况灰色；观察共享账号状态 Flow 自动更新。“定时关闭”由 `SleepTimerManager` 保存目标时间并在进程内倒计时，入口仅在启用或等待本曲结束时显示状态，点击通过 `SleepTimerBottomSheet` 设置、更新或取消。默认四个快捷档位为 5/15/30/60 分钟，必须保持四槽存储并允许在“设置 → 播放设置 → 定时配置”分别改为 1～1439 分钟；Sheet 不显示“快捷时间”标题，快捷项固定为等距 60dp 圆形双行按钮，上方为数字、下方为 `min`，未选中使用透明背景与中性色圆边框/文字，选中使用淡 primary 背景与 primary 边框/文字；“自定义时间”标题固定简化为“自定义”；“播完整首歌再停止”开关不得显示额外说明文案。开关开启后，倒计时结束时若仍在播放则进入等待态，`PlayerEngine` 只在自然自动切歌、单曲循环完成或列表末尾结束时通过 `MusicController.setSongEndedInterceptor` 同步阻止后续自动续播，再由定时管理器暂停并清理状态；手动切歌不得触发。
- 侧栏功能区使用可滚动容器保留顶部系统账号头；`ui/drawer/DrawerQuickActions` 在链接导入与定时关闭下方提供主题外观、意见反馈、系统公告、检查更新，使用 `ic_sider_*` 图标与设置页同款箭头。主题右侧以日/月/自动图标表示保存的 ThemeMode，复用通用选择器及 SettingsPrefs / AppCompatDelegate；检查更新显示 BuildConfig 版本。打开主题选项弹层前立即收起侧栏，销毁时取消选择任务与弹层。
- 酷狗手机验证码 / 扫码登录成功后，以登录响应里的 `token`、`userid` 作为主凭据调用 `/login/token` 补齐 `vip_type`、`vip_token`；`vip_token` 允许为空，最终合成 `KUGOU_API_PLATFORM=undefined; token=...; userid=...; vip_type=...; vip_token=...` 后仍统一写入 `MusicCookieManager`。原侧栏导入功能已移至三方账号管理页底部药丸按钮，在任一第三方会话存在时进入 `ThirdPartyPlaylistImportActivity`（优先读取本地候选缓存，无缓存或新登录平台缺缓存时自动拉取，支持刷新、搜索与全部/KG/WY 药丸来源筛选、全选/反选及已导入标记跳过）；“清除登录”必须二次确认后才清除第三方会话与候选歌单缓存。
- 歌词与封面映射以 `pm_media_index.db` SQLite 数据库建索引，由 `LocalMediaIndexDbStore` 管理；歌词文本可入库，保存当前音源可用的最优原文歌词（KG 优先 KRC，WY 优先 YRC，失败再 LRC），封面大图/内嵌图仍保留在文件或音频标签中，数据库只记录来源和引用。
- 歌词解析统一走 `cn.partialy.pm.lyric.LyricParser`，输出 `LyricContent` / `LyricLine` / `LyricWord`。封面紧凑歌词使用 `lineText`，完整歌词页和状态栏歌词在“使用逐字歌词”开关开启且存在逐字时间时使用 `words` 做精准颜色过渡。
- 主播放器「更多 → 解析器」使用设置图标和现有单选底部弹窗，可在跟随默认、酷狗、网易、QQ 之间切换。`PlaybackLyricParser` 复用当前原文及副词轨，解析失败保留现有歌词，`MusicController` 按播放轮次保留选择，切歌、重播和单曲循环恢复默认。选择仅用于主播放器歌词及其封面简略歌词，不写歌词缓存或偏好。
- 主播放器「更多 → 播放设置」紧接「解析器」，沿用设置首页在经典和焕新布局下的播放设置图标。`PlaybackSettingsSheet` 与 `PlaybackSettingsActivity` 共用 `PlaybackSettingsControls`，设置屏幕常亮、播放失败处理、无源自动下一曲及与其他应用同时播放。屏幕常亮默认关闭，在设置搜索中可定位，启用后仅由前台 `PlayerActivity` 保持常亮，暂停播放时也生效，离开播放页或进入后台时清除窗口标志。
- 播放页切换到任意非空歌曲后先显示“正在加载歌词...”，歌词请求采用最新歌曲优先并用 `songIdentityKey(type + id)` 拒绝旧请求迟到结果；无歌词或加载失败继续落到“暂无歌词”。
- 「歌词样式」的 Accompanist-Lyric 位于默认下方，复用现有样式设置持久化。完整歌词页和样式 Sheet 预览通过 `AccompanistLyricsHost` 局部挂载 Compose，沿用 PM 解析结果及逐字开关。PM 的 `AccompanistLyricsViewport` 管理列表和当前行定位，逐字行继续使用上游测量、换行与绘制，横向居中按每个视觉行的宽度计算。Sheet 在显示前将 Dialog 自己的生命周期和保存状态宿主注册到窗口 DecorView。真实时间轴支持点击歌词并经过一起听的跳转入口，加载、无歌词和无真实时间轴仍由原生组件展示。渲染随歌词页或预览可见性暂停。依赖使用 lyrics-ui 1.0.19 及其配套 lyrics-core 0.4.5。独立参数保存于 `LyricEffectConfig.accompanist`，含横向左/中/右、字号、字重、当前行上/中/下、歌词颜色、叠加提亮、非当前行模糊（Android 12+）和前奏/间奏呼吸点参数，完整歌词与两级预览即时应用。参数 Sheet 与主歌词设置共用 `Widget.Pm.SettingsSwitch`、`Widget.Pm.LyricSettings.Segment` 和 `Widget.Pm.LyricSettings.SeekBar`，动态开关通过 XML 加载同款轨道与滑块。内置渲染帧率仅用于原渲染器。
- 播放页卡拉 OK View 支持用户上下滑动浏览歌词，浏览时中线行可点击跳转播放；用户无操作 3 秒后恢复自动滚动。歌词样式设置中包含“播放时候逐字放大”开关（默认关闭）与“歌词收尾特效”开关（默认开启，`LyricDisplayPrefs.isOutroEffectEnabled`），均仅影响自研 `KaraokeLyricsView`；开启收尾特效且播完最后一句（KRC/YRC 取最大人声 `endTime`，LRC 按末句 `startTime + 4s` 估算）剩余大于 5 秒时，由 `KaraokeOutroDisintegrationEngine` 追加「歌名 - 歌手」并在亮相 1.2s 后逐步像素瓦解飘散。
- 状态栏歌词由 `MusicService` 驱动，设置页原生实现，旧 WebView 资源已移除；悬浮歌词本体使用原生 `WindowManager` + 自绘 `StatusBarLyricView`；`StatusBarLyricOverlayController` 与 `StatusBarLyricView` 复用 `KaraokeInterlude` / `KaraokeInterludeDots`，在前奏或句间（>5s，LRC 仅前奏）期间单行居中展示 3 点呼吸间奏灯；设置页可临时显示真实悬浮窗预览，调整宽度时悬浮窗会短暂显示容器背景作为宽度提示；不要把常驻悬浮窗实现绑定到播放器 Activity 生命周期。
- 状态栏歌词支持默认及六款自研特效（不接入 Accompanist/Compose），使用独立 `StatusBarLyricEffectConfigRepository`（`status_bar_lyric.effect_config`）、30 FPS 默认帧率与共享色板；参数 Sheet 使用状态栏模式，弹跳/海浪高度固定 4dp、水墨位移限制 0–4dp，重置保留总开关。`StatusBarLyricView` 按单行排版、240ms 双层换行过渡、独立渲染缓存和 `StatusBarLyricMetrics` 基线锚定绘制；自然相邻换句才过渡，Seek/换歌/间奏直接更新，顶部不足优先裁切不移动基线。系统关闭动画时保留歌词进度与静态样式配色；`StatusBarLyricFrameScheduler` 按实际帧需求、可见性及时间边界调度。设置页优先展示真实播放歌词，未播放时使用独立动态样本，退出预览恢复服务生命周期。
- “我的”页按「设置 → 外观设置 → 布局模式」（`SettingsPrefs.LayoutMode`，默认焕新）通过 `MinePageHost` 在 `MainActivity` 中双套路由并支持 `onResume()` 免重启热切换：经典版原样保留 `MineFragment`（`CoordinatorLayout + AppBarLayout + 全高 ViewPager2`）；焕新版为独立 `MineRefreshedFragment`，保留 `CoordinatorLayout + AppBarLayout + CollapsingToolbarLayout` 推拉门开合与居中大头像，有头图时采用 22dp 顶部圆角上压衔接、支持无图「恢复默认淡蓝白」模式（取消圆角上压并铺设 `PmTopAmbientBackdropView`），接入 `PmFeatheredGlassView` 与吸顶歌单栏无缝融合磨砂，呈现 1+3 单层语义渐变资产矩阵（「我的收藏」支持第 1 首一键播放）与可左右滑动的「本地歌单 / 收藏歌单」双 Tab（含动画下拉搜索与按已有音源动态生成的筛选胶囊）。两个 Tab 各自使用页面级 RecyclerView 表达不同内容长度和独立滚动位置；ViewPager 视口保持等高，不得恢复 `wrap_content`、`UNSPECIFIED` 全量测量、外层 `NestedScrollView` 或按 Adapter 项目数动态修改页面高度。MainActivity 保存的当前顶层目的地是首页、发现页和我的页容器可见性及系统栏样式归属的唯一依据，隐藏 Fragment 不得写窗口级系统栏状态。
- 首页同样按 `SettingsPrefs.LayoutMode` 在 `MainActivity` 中双轨路由并支持 `onResume()` 免重启热切换：经典版保留原 `headerBar + ViewPager2`（`RecommendedSongsFragment`、`CloudMusicFragment`、`HomePlaylistSquareFragment`），按需挂载避免默认焕新启动时重复加载；焕新版为独立 `HomeRefreshedFragment`（`PmTopAmbientBackdropView` + 悬浮 `PmFeatheredGlassView` + `PmAnimatedTextTabs`「推荐 / 云盘 / 歌单」+ `ViewPager2`），推荐与云盘 Tab 走范式一（滚动 4–20dp 清透磨砂 + 底部羽化），歌单 Tab 走范式二（顶栏透明无磨砂 + `PmTopFadingRecyclerView` 顶部羽化）。焕新推荐页 `RecommendedSongsRefreshedFragment` 采用 1+2 焦点入口阵列（800:250 宽幅「每日推荐」14 套日夜双主题星期联动 Lottie 卡片配 `PmFeatheredGlassView` 无边框磨砂方形日期与动态渐变药丸按钮 + 「音乐空间」Sky 卡 + 「雷达歌单」Violet 卡），下方沿用 2 行横滑「今日推荐歌单」（查看更多切换至「歌单」Tab）与 6 行横滑「今日歌曲推荐」及 TopCard 分区（行内操作精简为收藏 + 更多，下载保留在更多菜单）。
- 「我的」页点击顶部背景可选择相册图片或使用网易云背景（焕新版额外支持「恢复默认淡蓝白」无图模式）。网易云选项以当前本机 WY 登录态为准，未登录或已知过期时隐藏。选用时用现有资料 `backgroundUrl`，图片加载成功后复核账号再替换。相册图片经 `ImageUploadController.Policy.MINE_BACKGROUND` 等比缩至最长边 1920 像素以内，编码为不超过 1MiB 的 WebP，确认新副本可解码后原子写入应用私有数据目录。旧 PNG 可继续读取，成功替换后清理。自定义图片优先，其次是可用网易云背景和内置头图（焕新版选择默认淡蓝白时隐藏头图）。选图返回和选用网易云背景共用 `PmLoadingDialog`，失败时保留旧背景。

## 网络与服务端契约

- KG：`KgApiService`、`KgRepository`（`ensureKgDfid(diagnostic)` 使用 `dfidMutex` 防并发重复注册并透传播放诊断头）、`DfidInterceptor`
- WY：`WyApiService`、`WyRepository`
- KW：`KwSearchApiService`、`KwUrlProxyApiService`、`KwRepository`
- Cloud：`SystemApiService` + `network/cloudmusic/CloudMusicRepository` / `CloudMusicSubmissionRepository`，只访问外层 server 的 `/api/cloud-music/*`。首页第二个 Tab 为“云盘”，空关键词展示全部可搜索曲目，搜索与投稿历史使用 `/api/cloud-music/v2/search` 和 `/api/cloud-music/v2/submit/my-history`，统一读取 `list` 并直接消费服务端 `hasMore`；`active` 可播放，`disabled` 可搜索但不可取播放地址。封面使用稳定 `/tracks/:uuid/cover`，歌词先获取临时 URL 再由仅允许 HTTPS 的资源 client 拉取。云盘投稿已复用 server `/api/cloud-music/submit/*` 接口，支持 URI 流式上传、投稿历史和 `rejected/pending_review` 重新提审；临时上传凭证与签名 URL 仅在内存中使用，不落库。
- 云盘投稿的歌词选择器使用 `*/*`，兼容系统文件提供方的 MIME 差异。封面选择后保留原 URI 供预览，首次投稿/补充/更换/重审在 `CloudMusicSubmissionRepository` 先用 `Policy.SUBMISSION_COVER` 压缩成 WebP，再按产物声明凭证；音频和歌词继续使用原始 URI 流式传输。播放优先使用取链接口内联的 KRC 文本，其余歌词通过 HTTPS 签名地址读取。
- `ConfigManager` 从外层系统服务端获取启动配置，并动态提供 KG / WY / KW / proxy 端点、歌曲 URL 端点和网关签名配置；`BootstrapRuntimeCache`（`BootstrapRuntimePrefs`）持久化最近一次在线成功下发的 `BootstrapConfigData` 及主动本地模式标记。
- App 启动访问系统服务前先由 `network/discovery/ServiceDiscoveryManager` 读取远程发现文档、缓存或 BuildConfig embedded origin；生产 discovery fetch/health 必须使用 OkHttp `enqueue` 接入协程取消并在取消时 `Call.cancel()`，不得恢复阻塞 `execute()`。`SystemApiService` 与一起听明文配置 Retrofit 固定使用 `system.runtime.invalid` 占位地址，并由 `SystemServiceEndpointInterceptor` 在请求发出前改写为当前 discovery API origin。bootstrap 必须使用发现快照中的相对 `bootstrapPath`，只有快照仍为 current 且响应有效时才发布音乐端点和网关签名；下发前音乐端点保持 `music-runtime.invalid` 不可路由。
- Splash 是正常冷启动 bootstrap 的入口（进入在线启动前调用 `ConfigManager.beginOnlineStartup()` 清除主动本地模式并等待最新配置）；任何自动降级或用户主动进入本地模式的路径必须调用 `ConfigManager.enterLocalMode()`，立即把音乐端点重置为 `music-runtime.invalid`、落盘主动本地模式标记并通过 generation 拒绝晚到的旧 bootstrap 响应。若 App 在后台被系统回收进程后跳过 `SplashActivity` 直接重建页面或 `MusicService`，在非主动本地模式下由 `App.onCreate`、`ConfigManager.restoreCachedRuntimeIfNeeded()` 与 `RuntimeEndpointInterceptor` 同步 0ms 恢复上次缓存的服务发现节点与 Bootstrap 端点（无缓存时加锁按需拉取），同时由 `BaseActivity.onResume` 后台静默调用 `revalidateRestoredRuntimeIfNeeded()` 校验最新配置及设备封禁/`-233` 停服状态。
- KG / WY / KW / proxy 的 Retrofit 使用不可路由占位地址，`RuntimeEndpointInterceptor` 在每次请求发送前按 `ConfigManager` 当前配置重写真实地址（若非本地模式仍遇占位地址会自动恢复或兜底拉取一次），并将当次 bootstrap state 通过 request tag 传给 `GatewaySignInterceptor`，保证同一请求的 endpoint 与签名来自同一快照；该拦截器必须位于签名、故障追踪和日志拦截器之前。动态绝对 `@Url` 必须由 `ConfigManager` 的 `RuntimeUrlTarget` 同时取得 URL 和 state，并通过 Retrofit `@Tag` 传入；KG/WY Cookie 请求同样传递同一 target，不得先取 URL 再由 CookieRequest 读取新 state。bootstrap 成功前与主动本地模式下音乐端点统一保持 `https://music-runtime.invalid/`，不得回退到系统服务地址、`127.0.0.1` 或在 Retrofit 创建时快照运行时端点。
- discovery 缓存（`ServiceDiscoveryPrefs`）只保存发现文档原文与版本，不混存 bootstrap 音源配置（由独立的 `BootstrapRuntimePrefs` 缓存）；远程文档版本低于当前快照时不得覆盖或降级。一起听 Socket 每次连接读取当前 realtime origin，反馈地址和账号相对头像统一按当前 API origin 解析；绝对头像仅接受合法 HTTPS URL。
- 首页推荐页由 `RecommendedSongsViewModel` 聚合 KG 每日推荐 / 推荐歌单与 WY `/personalized` 推荐歌单、`/personalized/newsong` 推荐新歌；新增首页推荐来源时需要补齐模型、Repository 映射、`SongType`/`CollectedPlaylistType` UI 分流和播放 URL 解析。
- 首页推荐顶部三张功能卡固定为云盘共享音乐空间、每日推荐、雷达歌单；第一张点击后切换到首页第二个“云盘”Tab，三张卡片使用无内嵌文字的简约底图并由布局统一叠字。卡片固定为 `128dp × 170dp`，横向间距 `10dp`，横向列表约露出半张第三卡；卡片 elevation 固定 `1dp`，底部使用 `80dp`、顶部全透明的渐变羽化层承载标题/描述，避免恢复为大面积硬黑遮罩；“今日推荐”左上使用动态 `M-d 周X` 日期标签，不得恢复为纯图片或静态日期。云盘 Hero 副标题统一为“宝藏歌曲&珍藏歌曲共享”。
- 一起听支持 `CLOUD`（`source=cloud`、`id/urlParam=UUID`）创建房间、共享队列、切歌、播放/暂停、进度同步与结束续播；仅拒绝 LOCAL。房间及队列只传稳定元数据、空 `url`，接收设备通过 `MusicController.playLatest` → `MediaItemFactory` → `CloudMusicRepository` 临播放签发自己的 URL，不共享或持久化签名地址。非房间播放拖动进度直接 Seek，不经过一起听协议检查。
- KG / WY 已登录且本地存在对应 Cookie 时，非播放 URL 的数据接口（搜索、推荐、歌单、歌词等）必须优先走 `KugouCookieRepository` / `WyCookieRepository` 的 Cookie 请求，失败后回退匿名 Retrofit；唯一例外是 KG `search/suggest` 搜索提示词，为保证输入变化时能取消底层 OkHttp Call，固定使用匿名 Retrofit `suspend` 接口。播放和下载 URL 仍只走Server 统一取链代理，不带 Cookie。
- 音源运行时以 `bootstrap.musicSources` 为准，读取启用、试运行、能力和逐源地址。旧 Server 缺该字段时继续读取 `bootstrap.endpoints.msBaseUrl` 和 `bootstrap.musicService.enabledSources`。地址和开关随启动快照缓存，PM 共用网关签名与 `res-dec=1`，保留地址路径前缀。
- PM 搜索、推荐、播放、歌曲操作与下载队列统一查询 `MusicSourceRuntime`。客户端本地内置各音源固有能力表，不再根据后端 `capabilities` 数组限制搜索、播放、歌词、收藏、歌单、歌单分享、QQ 登录等非下载能力，后端仅控制**启用**（`enabled`）、**试运行**（`trial` / `trialLabel`）与**下载**（`download`）。停用后保留已存歌曲和队列条目，在线操作按新状态重新校验。已受理的下载继续用已配置的取链路由。试运行标记独立于功能能力。仅开启该音源的试运行时显示 `音源字母 试运行文案`，`trialLabel` 可按源覆盖。`MusicSourceRuntime.can(..., MusicCapability.DOWNLOAD)` 同时受 `bootstrap.userPermissions.downloadEnabled` 约束：为 `false` 时覆盖所有音源（含 `CLOUD` 网盘），即使音源配置已开启下载也一律隐藏；账号登录、切换或退出时通过 `App.kt` 监听 `AccountSessionStore.onLibraryAccountChanged` 自动调用 `ConfigManager.refreshUserPermissionsInBackground()` 请求 `/api/config/user-permissions` 即时刷新权限与音源能力，无需重启 App。`ShareDetailActivity` 已适配全在线歌单源的标签与收藏动作。
- 主搜索的单曲和歌单统一每页 20 条；旧酷我搜索固定每页 10 条，PM 每次读取连续两页，任一页失败可重试同一批。云盘独立搜索同样每页 20 条。
- 播放和下载的选档、默认音质选择及下载记录名称优先读启动配置 `musicSources.qualities`。取链和历史任务继续使用稳定键，旧 Server 未下发目录时使用本地兼容档位。试听档可选播放。后台修改显示名称时保留音质键，修改取值后新选档使用新键，历史下载仍可按原键恢复。QQ 使用后端目录中的首档作为默认档，目录有多个档位且能力已开启时可选档。可播放、下载上游补录的档位，未定义降档排序的档位只尝试原取值。
- 酷我沿用 `SongType.KW` 和旧歌曲 ID。搜索选择器按配置分别显示 W（旧搜索）和 WN（music-service 搜索）。W 使用原搜索接口，WN 使用 music-service 搜索接口。两个入口的歌曲均由 WN 提供播放与下载地址。酷我封面取 `cover`；显示时按大小改写酷我 CDN 的 `/wmvpic/{尺寸}/` 路径段，保留原始地址和无封面占位。QQ 使用 `SongType.QQ` 和 MID，试运行播放使用普通档。
- 汽水和咪咕按 `soda`、`migu` 独立开启，标签为 S（绿色）和 M（淡红色）。两者保留原始 `cover`、歌曲与专辑信息。汽水取链使用字符串 `track_id`，咪咕保留复合 ID 和取链所需的版权、资源、歌曲、专辑字段。搜索、播放列表和播放页共用封面地址，保留上游尺寸与查询串。
- 千千和 5sing 通过独立音源配置启用，标签为千（蓝色）和 5（淡紫色）。千千保留原始封面及大小写敏感的 `tsid`，搜索可跨过一到两个被上游 VIP 过滤的空页。5sing 使用 `songid|songtype` 识别歌曲，列表无封面时经签名详情接口限时、限并发补创作者头像。详情地址仅用于补图，播放按档位另行取链。
- QQ、汽水、咪咕、千千和 5sing 支持单曲搜索、分页、播放、下载和歌曲收藏。汽水、咪咕、千千、5sing 播放默认优先标准档，显式换档取链成功后才替换当前媒体项。
- 下载走既有配额、批量上限与支持断点续传的队列。取链复用 music-service 播放地址接口，已受理任务在续传和刷新地址时沿用原音质。音质选择按音源完整音频档位提供，QQ 使用现有标准档。汽水试听片段只在播放页提供。
- 哔哩哔哩（B，粉色）保留原封面，以 `bvid|cid` 标识分 P 音轨，支持搜索、播放、标准／高／低档、下载和收藏。B 站 CDN 的播放和下载请求都带站点 Referer，已验证档位的 MPEG-4 音轨按 M4A 保存。Apple Music（A，红色）保留原封面，支持搜索、试听档及收藏，下载入口隐藏。Spotify 的搜索接口当前返回超时，PM 暂无入口。
- 歌曲收藏沿用 SQLite 与账号同步。咪咕的稳定取链字段随收藏快照和下载任务保存，任务库 v4 增量补列；地址在实际播放或下载时重新获取。试运行音源的歌词、添加到歌单、分享、一起听及听歌上报仍待接入。
- 修改 endpoint 字段时，检查 Android `SystemData.kt` / `ConfigManager.kt`，以及 `../server/` 中的配置存储、类型和管理后台表单。
- 修改发现页字段时，检查 Android `DiscoverInfo` / `DiscoverFragment`，以及 `../server/` 的 discover 配置和管理后台系统页。
- 系统账号 `LoginActivity` 复用动态配置接口，在登录标题上方展示 `login_page_notice`。第一条有效 `title="1"` 文案用于输入框浮动标签，默认「登录通知」。浮动标签和描边常驻蓝色高亮，正文只读、最多三行可视，超出时滚动。登录与注册/找回密码页的返回按钮按实际状态栏安全区和标准顶栏位置对齐。
- 发现页收到 businessH5=true 时，DiscoverH5Bridge 复用 WebHostDataBridge 的 PisaDiscoverHost 安全消息通道；按当前 HTTPS 主框架、Origin、页面生命周期和账号上下文校验。原生登录、脱敏资料与动态 API 权限独立；正式包不支持 WebMessage 时走发现页错误处理。

安全与加密：

- 原生反馈页请求 `/api/feedback/uploads` 和提交 `/api/feedback/v3` 时复用 `SystemEncryptionInterceptor`，并显式附加账号 `Authorization`。上传图片到对象存储时使用独立客户端并禁用重定向。

- `SystemEncryptionInterceptor` 只用于 App 自有后端请求（`SystemApiService` 与原生反馈的凭证、提交请求），不得用于第三方音乐接口或文件资源直传。
- 系统服务端请求会写入 `x-pm-random` / `x-pm-enc-ver`，把 JSON body 加密为 `{isEnc, encData}`，并解密加密响应。
- `NetworkModule` 的所有 HTTP 日志统一由 `createHttpLogger` 创建：Release 为 NONE，Debug 仅用于调试且必须隐藏 Authorization、x-pm-device-token、x-pm-random、Cookie、Set-Cookie，禁止在日志中同时输出系统密文及其解密随机头。
- 服务端 AES-GCM、明文路径、时间戳校验和 nonce 防重放逻辑位于 `../server/src/middleware/encryption.ts`。
- `GatewaySignInterceptor` 只签名匹配 `GatewaySignRuntime` 的第三方网关请求。
- KG / WY / KW 第三方源 API 不使用系统 AES-GCM 客户端，但可能使用网关签名。

## 开发规范

- 优先组件化、模块化，避免把业务堆进 Activity / Fragment。
- ViewModel 负责 UI 状态和调度，Repository 负责数据来源，播放器逻辑放在 `player/`。
- 提取重复逻辑，一个方法只做一件事。
- 中文注释保持可读性，避免无意义注释。
- 单文件尽量不超过 1000 行；大型 Activity、Fragment、Adapter、工具类要拆分。
- 新增音乐源时，需要同时包含模型、API、Repository、搜索映射、播放地址解析和 UI 来源标识。
- 搜索页联想与热词固定使用酷狗，所选音源用于提交后的搜索结果。`SearchViewModel` 每次输入先取消旧 `suggestionJob`，清空输入或提交时清空提示。`KgRepository.getLinkKeyword` 必须传播 `CancellationException`，不得恢复吞掉取消或阻塞式 Cookie 请求。搜索页音源当前项和下拉选项统一复用 `SongSourceTagBinder` 的 K / Y / W / WN / Q / S / M / 千 / 5 标签，不展示“小蓝 / 小红 / 小黄”。
- KG 联想通过 `KgSearchSuggestionResponse` 统一生成提示文本。新版使用未命名分组的 `RecordDatas[].HintInfo`，旧版使用 `data.lists` 的曲名，按上游顺序去空和去重。提交后的单曲搜索沿用原搜索模型。
- 搜索的单曲和歌单结果复用尾部药丸分页项。滚动到尾部与点按加载更多共用 ViewModel 的在途请求门闩，成功后推进页码，失败保留已见结果并由尾部按钮重试。实际向下滚动才触发自动分页，首屏内容不足时也可手动加载。
- 保持系统后端 Retrofit client 与第三方音乐源 client 分离，不要把系统 AES-GCM 拦截器混入 KG / WY / KW。

## 验证要求

- Android 构建：`.\gradlew.bat assembleDebug`
- Android 单元测试：`.\gradlew.bat testDebugUnitTest`
- 涉及 Release 配置或签名时再运行 `.\gradlew.bat assembleRelease`
- 涉及后端契约时，配合 `../server/` 验证 `/api/health`、`/api/config/check-update`、`/api/config/discover` 和加密配置接口。
- UI 密集流程仍需要真机或模拟器手动测试，例如播放、搜索、下载、发现页、反馈、更新弹窗。

## 同步字段模型补充

- 收藏歌曲、收藏歌单和自建歌单持久化需要同时写入与桌面端一致的 canonical 字段：歌曲使用 `id/source/urlParam/name/singer/album/cover/coverSize/duration/size/vip`，歌单使用 `id/source/name/desc/cover/coverSize/tags/song_count/play_count/collect_count`。
- `SongInfo`、`CollectedPlaylist` 可以作为 Android 播放和旧 UI 的兼容模型，但新增收藏、歌单和同步相关逻辑必须优先通过 `CanonicalSong` / `CanonicalPlaylist` 或对应转换方法处理，避免继续扩散 `artist`、`coverUrl`、`intro` 等旧字段名。
- `pm_local_music.db` 的收藏与自建歌单表已补齐 canonical 列和 `payload_json`；新增迁移时必须保持旧字段可读，确保历史数据升级后仍能显示和播放。

## 收藏与歌单同步

- 账号接口通过 `ConfigManager` / `SystemApiService` 访问外层服务端 `/api/auth/*`，继续走系统服务端 AES-GCM 加密链路；登录 token 由 `AccountSessionStore` 持久化并同步到 `TokenManager`。`LoginActivity` 支持用户名/邮箱/手机号密码登录及邮箱/手机号验证码登录；注册账号、找回密码由 `AccountAssistActivity` 的原生页面承载，支持邮箱/手机号切换并调用对应验证码、注册和 `reset_password` 接口。
- 同步接口通过外层服务端 `/api/sync/*` 拉取/推送增量，使用账号 `Authorization: Bearer <userToken>` 鉴权；旧同步码创建、加入、重置和解绑设备流程已移除。
- `SyncManager` 是手机端账号同步编排入口，负责按当前账号作用域 seed outbox、拉取/推送增量和应用远端 tombstone；未登录时只记录未关联 outbox，不主动推送；`pm_local_music.db` v18 新增 `sync_account_state`（取代 `pm_sync_prefs` 存水位/seeded/HLC 偏移）、`sync_entity_versions`（提供上行 `baseVersion`）与 `sync_op_history`（本地操作日志，保留最近 1000 条 / 30 天）；同账号登出与切号保留各账号 SQLite 水位与 `seeded` 标记不再重 seed，首次 seed 严格沿用持久化历史时间。
- 收藏歌曲以 SQLite 为权威：`loveList.json` 只首次迁移，已有 SQLite 收藏或收藏 outbox 时不再回灌镜像；显式备份导入仍允许追加。`LoveManager` 在同一锁内处理本机操作、首次 seed 和远端下行，同账号同歌曲有 pending 时保留本机最新操作；收藏增删与 outbox 同事务提交。
- 同步运行中新增请求必须补跑；outbox 分批排空。远端同步每页最多 1000 条，按实际处理的日志版本继续拉取至追平账号版本，空缺页报错且不跳游标；成功游标只推进到已拉取并应用的版本，不能用全局响应版本或 push 版本跳过未处理的变更。
- `sync_outbox` 表保存本地待推送 op，收藏歌曲、收藏歌单、自建歌单和自建歌单曲目变更必须写入 outbox；已登录账号时由 `SyncWorkRunner` 触发后台增量同步。
- `sync_outbox` 按账号 `account_id` 隔离读取和推送；账号切换、退出登录或 refresh 失效时保留各账号和未关联 pending，只有对应账号允许读取/推送；显式清空本机当前视图只删除该作用域 pending。
- 同步 payload 经 `SyncPayloads` 平铺白名单序列化；LOCAL 仅自建歌单曲目可同步逻辑占位，禁止播放 URL、filePath、歌词正文、内嵌封面。自建歌单本机 file/content/绝对路径封面不入云，另一端回退默认或可识别预设。

## 同步设置页补充

- 同步设置入口位于 `DataSettingsActivity` 的“收藏与同步”，只展示账号同步摘要并进入 `FavoritesSyncSettingsActivity`；独立同步页展示登录状态、最近同步时间和错误状态，未登录时跳转 `LoginActivity`，已登录时执行 `SyncManager.syncNow()` 立即同步，不再提供同步码输入、同步码复制、同步码生成或解绑设备入口。
- `AuthInterceptor` 默认不自动注入系统账号 token；仅 `system_okhttp` 显式启用 `attachAccountToken = true`，普通音乐与播放代理 client 只补设备头，不向 KG/WY/KW 网关发送 PisaMusic 登录凭证。保留请求已有 `Authorization`，Content-Type 优先跟随 RequestBody 或显式请求头，避免误导应用层拦截器与日志。
- 听歌足迹封面：从 SongInfo 采集公开 coverUrl，经本地库 v28 两张听歌表和待传 DTO 上报，旧记录兼容 null；同歌曲封面变化不重启播放会话。常听榜使用真实封面或首字占位，音源短标签 KG/WY/KW/C/L。
- 听歌时长由 `listening/ListeningManager` 统一观察 Media3 播放快照，片段先写入 `pm_local_music.db` 的 `listening_active_checkpoint` / `listening_pending_fragments`，按 15 分钟批次经 `/api/listening/fragments/batch` 上报，并在 `MainActivity` 启动及账号登录成功后各尝试补传一次。V1 请求固定 `schemaVersion=1`、`platform=android`、必填 `x-pm-device-id`；只上报 `source + songId` 及歌曲标题/歌手/专辑等非路径元数据，不能上传本地文件路径或播放 URL。我的页面在 VIP 到期标签下显示服务端动态推导的 `Lv N  累计听歌 X 分钟/小时`，1000 分钟起按小时显示。
- 自有账号入口位于「我的」页大头像、折叠顶栏左侧和主界面侧拉栏账号头，读取 `AccountSessionStore`，未登录进入 `LoginActivity`，已登录进入 `AccountProfileActivity`。「我的」沿用标题显隐阈值，在折叠顶栏左侧显示头像与用户名，未登录显示 App Logo 与「Pisa Music」。侧拉栏未登录显示「立即登录」和右箭头。
- “我的”页头像、昵称和邮箱优先读取 `AccountSessionStore` 中服务端账号字段；账号头像使用服务端 `avatarKey/avatarUrl`，相对路径按 `SYSTEM_SERVICE_BASE_URL` 拼接，自定义头像的 `avatarUrl` 为七牛公开图片空间直链。仅 `session.vipActive=true` 且存在未来 `vipExpiresAt` 时，在邮箱下显示金色标签，画面只渲染设备本地时区的 `yyyy-M-d HH:mm:ss` 到期时间，不添加 VIP、等级或到期前缀。
- `LoginActivity`、`AccountAssistActivity` 和 `AccountProfileActivity` 使用原生 XML + ViewBinding 的 edge-to-edge 界面，账号登录、注册、找回密码输入框统一使用 Material `TextInputLayout`。资料修改使用 `/api/auth/profile/email-code`、`/api/auth/profile/phone-code` 与 `PATCH /api/auth/profile`。
- **强制图片上传规则**：遵守根规范「客户端用户图片上传」，所有用户图片上传及新增入口复用 `ui/imageupload/ImageUploadController` 的 `Policy`、`prepare`、`sourceFromUri` 或 `encode`，不得原图直传。按 90/82/74/65/55 质量阶梯及 0.75 尺寸阶梯压缩到目标，反馈再受下发上限约束；头像、反馈、投稿和背景为 WebP，歌单为 JPEG。`sourceFromUri` 有界读取，`ImageDecoder` 解码前校验像素、修正方向并转换 sRGB；本地导入在 IO 线程调用 `encode`。共用品牌加载层从「正在处理图片」切换为「正在上传」，失败抛出 `ProcessingException` 或明确错误，不申请凭证。
- `FeedbackActivity` 的经典和焕新版共用 `PmImageEditorContract`。相册选完后编辑本批，表单缩略图从对应位置打开当前整组，完成后按顺序使用返回的 `outputUri`。取消保留原附件，数量以服务端配置为准。原图开关关闭，编辑前按统一上传限制校验源图，提交前整批走 `Policy.FEEDBACK`。验收覆盖单图、多图切换和打码、继续编辑、取消、删图、上限变化及账号切换。
- `AccountProfileActivity` 的相册入口单选，`PmImageEditorContract` 只接收第 1 张并从该图打开。完成后仅上传第 1 个编辑结果，取消保留当前头像，账号变化时拒绝旧结果。相册、酷狗和网易云头像共用 `Policy.AVATAR`，最长边限制为 1024 像素、目标 300KiB，按压缩后的 WebP 文件名、MIME 和实际大小获取凭证后直传并保存资料。任务防重复触发，最长等待 90 秒。验收覆盖单选、编辑完成、取消编辑和切换账号；恢复默认头像沿用立即保存。

## 启动本地模式补充

- `SplashActivity` 启动检查遇到没网、服务不可用或服务端 `appAvailable=false` 时进入本地模式，由 `MainActivity` 以非阻塞提示告知用户；设备封禁仍必须阻止进入。
- 已接受协议的 Splash 启动 server bootstrap 总等待预算为 10 秒；页面停留超过 3 秒时显示原生“本地模式进入”按钮，点击后立即以本地模式进入，并继续保留冷启动扫码链接传递。
- 设置-关于页（`SettingAboutActivity`）通过 `GET /api/config/about` 一次性合并拉取应用信息、联系方式、服务协议与隐私政策，点击三项入口均复用 `PmBottomSheet` + `PmSheetLayout`（固定底栏、仅内容区滚动、85% 高度上限）弹出展示：联系我们复用 `AnnouncementContentRenderer`（支持加粗、颜色、换行、点击复制与图片，不再依赖动态配置 `pm-contact-us` 与 WebView），服务协议与隐私政策以纯文本带换行展示。Splash 的协议同意与软件不可用提示使用 `PmMinimalDialog`；更新提示仍保留现有 HTML sheet。

## 播放故障上报

- `fault/` 模块负责播放取链诊断、应用崩溃留存、敏感字段脱敏、SQLite 持久化和故障批次上报；`playback_fault_logs` 位于 `pm_local_music.db`，记录 KG / WY / KW 取链失败、空/非法 URL、在线歌曲 ExoPlayer 播放失败，以及 `GlobalExceptionHandler` 同步落盘的未捕获崩溃/关键异常堆栈（`scene="app_crash"`，向旧服务端上报若遇 scene 拒绝则自动降级 `play_url` 保留堆栈），最多保留 300 条。
- `PlaylistCollectionManager.addNetworkPlaylist` 与 `FavoritePlaylistsDbStore` 将网络收藏与三方歌单导入统一按规范源类型（`KG` / `WY`）判重、落库与删除，并兼容历史 `IMPORT_KG` / `IMPORT_WY` 记录，避免类型不匹配触发 `NoSuchElementException`。
- 播放请求通过 `PlaybackTraceInterceptor` 在 Gateway 签名后采集真实请求地址、参数、`n` nonce 和限长响应；内部追踪头发出请求前必须移除。下载请求不启用追踪，成功取链的追踪信息随 URL 缓存以关联后续播放器错误。
- 设置页“播放设置”进入 `PlaybackSettingsActivity`，其中“播放切换”继续沿用原自动切换列表行为；“更多设置”当前只提示暂未开放；Debug 构建中的“开发者调试”位于“反馈”之前；故障上报已合并到 `DataManagementActivity` 的“导入与导出”页，展示当前总数、最近 7 天、待上报数、最近错误和上次上报时间。
- 故障上传走 `SystemApiService` 的 AES-GCM `POST /api/fault-reports`。未登录可匿名上报，登录时只携带 Bearer token 供服务端绑定用户 ID；成功后只能按本次提交的日志 UUID 更新 `is_upload=1`，不能全表无条件更新。

## 一起听补充

- Android 端一起听代码集中在 `listen/` 模块，包含 HTTP 仓库、Socket.IO 客户端、状态管理和服务端字段模型；播放器页只负责展示入口、房间面板和播放控制意图转发。
- 一起听二维码与扫码链接统一由 `ListenTogetherScanLink` 生成和解析：分享链接使用 `https://pisamusic.partialy.cn/scan?type=listen-together-join&roomId=<房间号>`，外部唤起使用 `pisamusic://scan`。侧栏扫码、播放器扫码和 Scheme 冷启动最终都交给 `PlayerActivity` 的同一加入流程；跨房间必须先确认、验证目标房间并等待旧房间离开 ACK。
- 播放器页一起听底部面板里的房间名、房间号、邀请码输入框使用 Material `TextInputLayout` 浮动标签样式；房间名默认值通过 `TextInputLayout.placeholderText` 承载，创建时空输入回退该占位值。
- 一起听 HTTP 接口沿用外层服务端地址；`GET /api/listen-together/config` 是明文接口，使用独立明文 Retrofit client；`POST /api/listen-together/rooms` 和 `GET /api/listen-together/rooms/:roomId` 继续走 `SystemApiService` 的 AES-GCM 加密链路。创建房间遇到 `USER_ALREADY_HAS_ROOM` 时先由播放器弹确认框，用户确认后才带 `replaceExisting=true` 重新创建。
- 一起听实时连接使用 `io.socket:socket.io-client`，连接时通过 Socket.IO `auth.token` 传 `Bearer <userToken>`；账号切换、退出房间、被踢出或房间销毁时必须断开 socket 并清空本地一起听状态。
- 一起听只支持在线歌曲，不支持 `SongType.LOCAL`；创建房间默认 `memberOperation=false`，房主可在房间面板切换“成员可操作”。成员未获授权时必须提示无权限并向服务端同步房间状态，不要本地抢控制权。
- 房主点击房间面板内其他成员的胶囊时，通过通用操作菜单执行“转让房主”或“移出成员”；自己的胶囊和普通成员看到的胶囊不可操作。两个动作必须二次确认，不做本地乐观更新，成员列表和房主身份继续以 Socket ACK 及 `MEMBER_KICKED` / `HOST_TRANSFERRED` 广播为准。
- 房主成功切换整张播放列表时，`PlaylistManager.onPlaylistReplaced` 在 Applied 提交边界同步通知 `MusicController` / `ListenTogetherManager`，替换权威房间队列并先广播完整 DELTA，再广播带新队列指针的 CHANGE_SONG；同曲跨歌单也必须触发。替换中不得由 currentSong collector 抢发旧指针；普通单曲播放、追加、恢复、失败/过期准备和同源定位不触发整列表替换。断连时保留最新房主队列，重连先发布再跟随房间；重试读取最新 playWhenReady，ACK 后补齐最新播放状态和进度。结构快照和 DELTA 仅接收当前房主，拒绝低版本分块覆盖新队列。
- 一起听歌曲转换必须兼容 `cover` 为空而 `coverSize` 有效的快照。播放页取图统一由 `SongCoverRequestBinder` 调用 `SongCoverUrl.getPlayerCoverCandidates`，保留 720px 首选、已知酷狗 CDN HTTPS 与较小尺寸失败回退；快速切歌以代次守卫丢弃旧回退，不改持久化封面原值。
- 搜索及首页推荐的单曲点击使用 `SongPlaybackSuccessNotifier`；播放事件确认目标歌曲实际起播后仅发一条 Success，快速点击只保留最新等待，错误、暂停或离页清理，不把提交播放请求立即当作成功。
- 一起听开启后播放器队列面板展示房间专属队列，不能再使用本地 `MusicController.playList` 作为上一首、下一首、点歌或删除依据。房间队列不落服务端，由房主设备维护权威队列；服务端 `listen:queue` / `QUEUE_EVENT` 只负责校验成员并转发快照、增量和成员命令。
- 新成员加入时由房主通过 `QUEUE_EVENT` 分片发送队列快照，单片默认 200 首；常规队列变更由房主广播 `QUEUE_DELTA`，自然播放结束只允许房主决定下一首并发送 `listen:change_song`。
- 一起听切歌采用 latest-wins：`MusicController.playLatest` 是可等待、可取消的同步播放入口，旧 URL 解析结果不得覆盖后发歌曲。歌曲与队列指针只跟随 `CHANGE_SONG`，切歌链路使用 `transitionId`，队列指针优先使用 `queueItemId`；只有 ID 匹配的 `CHANGE_SONG` 广播或 ACK 可以提前解除切歌锁，心跳及其他进度事件不能解除。
- 新版 Android 对 `PLAY`、`PAUSE`、`SEEK`、`ENDED` 始终发送 `songRef { source, id }`；房主本地切歌尚未完成时暂停 6 秒心跳，待目标歌曲确认并发出 `CHANGE_SONG` 后再恢复，避免旧歌曲心跳污染新歌曲进度。

## 分享补充

- 设置页“关于”下方的“分享App”使用独立 `appshare/AppShareRepository`、DTO 与 `ui/dialog/AppShareBottomSheet`。复用加密 `GET /api/config/app-share`，显式携带设备 `x-pm-device-token` 和当前账号 Bearer（游客不带账号），由服务端返回 `shareCode/trackingEnabled` 与完整二维码、文案；不创建歌曲/歌单分享记录。设备缺失/过期时复用设备上报，账号临近过期/认证失败时复用账号刷新，失败不能降级游客。SharedPreferences 以设备 ID + 账号 ID（或游客）隔离整份专属快照，旧单键配置不作为推广码；打开显示同身份缓存并刷新，首次加载禁用分享，失败可重试，仅网络不可达允许继续使用同身份离线码。账号/设备变化、关闭或宿主销毁取消旧任务，渲染及点击均复核身份；二维码与复制/系统分享原子使用同一快照。复用 ShareQrBitmapFactory、Coil 和 PmMessage，不引入第三方分享 SDK。

- Android 音乐分享代码集中在 `share/` 模块：`ShareLink` 解析 / 生成 `https://pisamusic.partialy.cn/scan?type=music-share&uuid=<uuid>` 与 `pisamusic://scan?type=music-share&uuid=<uuid>`，`ShareRepository` 通过 `SystemApiService` 访问 `/api/shares`，`ShareQrBitmapFactory` 统一生成二维码并被一起听二维码复用。
- 歌曲和歌单分享入口复用 `SongMoreMenu`、`PlaylistActionBottomSheet` 与 `ShareBottomSheet`。创建分享必须读取 `AccountSessionStore`，未登录时只提示“请先登录后再分享”，不得创建分享记录；同一账号重复分享同一 `source:id` 时由服务端复用既有 uuid。
- 分享 Sheet 使用 `bottom_sheet_share.xml` 与 `include_share_info_header.xml`：顶部封面 + 标题 / 描述，二维码居中，链接区域使用一起听同款蓝色描边 Material `TextInputLayout` 的“链接分享”标签和右侧复制图标。
- 分享详情页为 `ShareDetailActivity`，使用原生 XML + ViewBinding，不使用 WebView。外部链接继续由 `SplashActivity` / `MainActivity` 的 `pisamusic://scan` 分发处理：先尝试一起听，再尝试 `ShareLink`，命中分享后进入 `ShareDetailActivity`；歌曲 / 歌单更多菜单里的“详情”使用本地 canonical 快照启动同一个 Activity，不调用分享接口、不生成 uuid。
- 分享详情的歌单来源必须复用 `SongSourceTagBinder`，显示与歌曲歌手尾部一致的 K / Y / W / LOCAL 标签，不单独展示平台名称。点击本地“详情”进入时歌单右侧动作复用 `ShareBottomSheet` 分享；UUID 分享唤醒进入时右侧动作收藏或取消收藏 KG/WY 歌单，不再提供复制 ID 按钮。
- `PlaylistActionBottomSheet` 是歌单更多菜单入口，网络歌单显示“收藏 / 取消收藏”、详情和分享，KG/WY 详情另传入“转为本地歌单”回调；本地歌单不显示收藏或转换动作。收藏状态和写入必须走 `PlaylistCollectionManager`，不要另建收藏存储。菜单封面使用 `PlaylistCoverRequestBinder` 复用详情 URL 候选与回退，兼容本地模板和 `local_file:`，关闭菜单后释放请求。
- 分享 rawJson 只能使用 `CanonicalSong` / `CanonicalPlaylist` 快照，不要上传播放 URL、filePath、歌词正文、内嵌封面二进制；本地封面无法跨设备访问时应清空或显示默认封面。

## 通用 UI 组件补充

- 搜索结果页通过固定双页 ViewPager2 和 `PmAnimatedTextTabs` 切换单曲与歌单。首次滑入歌单页时按当前关键词、音源发起搜索，切回时保留各页结果和滚动位置。新查询或音源变更时重置对应结果。
- 居中确认类弹窗优先使用 `cn.partialy.pm.ui.dialog.PmMinimalDialog`；它是 280dp 简约卡片样式，支持单/双按钮、隐藏标题、确认按钮文字颜色和深浅色资源自动适配。
- 需要居中承载自定义表单、列表、封面选择等内容时，使用 `cn.partialy.pm.ui.dialog.PmSlotDialog`；它复用 `PmMinimalDialog` 的 280dp 卡片、深浅色资源、入退场动画和底部 T 形按钮区。默认 `content slot` 可滚动；需要固定歌曲信息、封面头部等场景时使用 `header slot + content slot + 底部按钮` 三段式，只让中间选项或表单内容滚动。
- 一起听房间二维码使用 `ListenTogetherQrDialog`，内容承载在 `PmSlotDialog` 中，二维码编码官网加入链接并提供房间号复制。
- 带头像/封面信息头部、左侧图标和右侧文案的操作菜单使用 `cn.partialy.pm.ui.dialog.ActionMenuBottomSheet`；菜单动作在 Sheet 关闭后执行，歌曲更多菜单和一起听成员管理菜单复用该容器。
- 已移除旧 `ModernDialog` 及其废弃布局，居中确认弹窗统一使用 `PmMinimalDialog` / `PmSlotDialog`，底部弹窗统一使用 `PmBottomSheet`。
- 原生业务轻提示统一使用 `ui/message/PmMessage.info/success/warning/error`，接收 Activity、Fragment 和文本/字符串资源；旧 `BaseActivity.showMessage` 已移除。四态图标配半透明黑色胶囊，安全区/IME 上方居中、最多三行、点击透传；同窗同类型同文本 800ms 去重，Error/Warning 优先于 Success/Info，低优先级直接丢弃，不排队。返回 `MessageHandle.dismiss()`，0ms 常驻也可被替换，旧 Handle 不会关闭新提示。
- Dialog/BottomSheet 在 `show()` 后调用 `PmMessage.register(dialog)`，通用弹窗封装已注册；独立窗口同样显式注册，detach 自动注销。消息仅在有效前台宿主展示，Activity 暂停、Fragment View 销毁、Dialog 关闭时清理，不跨页携带。WebView JS Message、确认 Dialog、带操作 Snackbar、后台通知保持各自职责。
- 所有 `BottomSheetDialog` 统一通过 `cn.partialy.pm.ui.dialog.PmBottomSheet` 与 `R.style.ThemeOverlay_Pm_BottomSheetDialog` 创建（已在 `Theme.Pm` 通过 `bottomSheetDialogTheme` 设成默认，并绑定 `Widget.Pm.BottomSheet.Modal` 透明外壳与 260ms/240ms 平移动画）；全站 Sheet 统一使用 `bg_bottom_sheet.xml`（24dp 顶部大圆角 + 1dp 顶描边，浅 `#FFFFFF` / 深 `#1A1D24`）。可下拉关闭的 Sheet 顶部居中显示 `include_pm_bottom_sheet_handle.xml`（`36dp × 4dp`）且不显示右上角 `×`；禁止关闭的 Sheet（`SplashActionBottomSheet`、`AnnouncementDetailBottomSheet(automatic = true)`）隐藏手柄并保留顶部留白；底部提交/关闭按钮统一使用 `44dp` 高度全圆角胶囊（`Widget.Pm.SheetButton.Primary` 固定 315° `#38BDF8 → #0077FF` 渐变 / `Widget.Pm.SheetButton.Secondary` 灰底）。单选 Sheet（`showSettingsOptionPicker`、播放/默认下载音质及头像选择）采用无确认按钮的即时单选样式（左对齐标题、`13dp` 圆角淡蓝选中底、紧跟名称后的胶囊 `badge`、右侧 `ic_check_24` 圆角对勾；点击已选直接关闭、未选立即应用）；下载歌曲前音质选择（`showDownloadQualityConfirmDialog`）采用底部 Sheet（歌曲头 + 新版选项行 + 底部 44dp 取消/渐变确认）。播放队列 Sheet 标题左对齐、搜索/清空按钮靠右。
- 保存/提交成功紧接关闭或导航时统一使用 `PmMessageFlow.showSuccessThenFinish/showSuccessThenNavigate`，成功提示后等待 800ms；STOP/DESTROY 取消、检查 finishing/destroyed/STARTED，调用方消费成功事件并禁止重复提交。登录必须等待 800ms 后再完成专属消息流程，最终有效时关闭。Android 13+ 复制使用系统反馈，低版本用 Success，失败仍 Error。
- `:app:verifyMessageUsage` 随 preBuild 检查旧消息入口和直接 Toast；唯一白名单为 `GlobalExceptionHandler.copyErrorStack` 调试故障降级的复制反馈，禁止新增普通 Toast。

## 全局异常处理补充

- Android 全局未捕获异常统一由 `cn.partialy.pm.utils.GlobalExceptionHandler` 处理，并在 `App.onCreate()` 中通过 `GlobalExceptionHandler.init(this, BuildConfig.DEBUG)` 初始化；不要在 `App` 或 Activity 中再次调用 `Thread.setDefaultUncaughtExceptionHandler` 覆盖它。
- Debug 模式下主线程异常使用 SafeLooper 风格保护并通过 `PmMinimalDialog` 展示可滚动、可选择、可复制的堆栈；后台线程异常也会记录日志并弹出同样的堆栈提示。Release 模式下主线程致命异常仍交给系统默认处理，避免强行继续运行导致黑屏或卡死。
- `PmMinimalDialog` 的长文本、可选择文本和按钮点击后不关闭能力用于异常弹窗等特殊场景；普通确认弹窗继续保持默认居中短文案和点击按钮关闭的行为。
## 本地歌曲索引补充

## 账号手机号与操作加载态补充

- `AccountProfileActivity` 支持选填或清空性别和生日，再用原资料页保存入口提交。请求省略未改字段，清除时传 JSON `null`。账号封禁的登录与启动提示按到期时间区分临时和永久封禁，启动时清理对应本机登录态。见[账号契约](../agents/CROSS_MODULE.md#账号权益与同步)。
- 资料页的个性签名沿用原保存入口，留空保存即清除。「修改密码」复用 `PmSlotDialog` 与现有账号改密接口，校验旧密码和两遍新密码，成功后清除本机登录态并返回。
- 「我的资料」按外观设置分流。经典模式使用 `activity_account_profile.xml` 与底部保存，焕新模式使用 `activity_account_profile_refreshed.xml` 的平铺布局、滚动磨砂顶栏和右上角保存。头像下方显示昵称及编辑入口，用户 ID 在「账号信息」中复制。性别选择复用 `showSettingsOptionPicker`，焕新签名使用页内 M3 输入框。昵称、性别、生日与签名按草稿统一保存，头像和邮箱、手机换绑独立生效，离开焕新页面前确认是否放弃未保存的草稿。上次登录时间从账号会话读取。

- 账号认证同时支持邮箱和 11 位大陆手机号：`/api/auth/email-code` 与 `/api/auth/phone-code` 用于获取验证码，`/api/auth/login/code`、`/api/auth/register`、`/api/auth/password/reset` 的邮箱/手机号字段二选一；验证码登录对未注册联系人执行自动注册。
- 注册、找回密码页面使用底部邮箱/手机号切换；登录页面保留密码、邮箱验证码、手机号验证码三种模式。登录、注册和找回密码共用资料页绑定手机号的「获取验证码」文字按钮样式。获取验证码和提交操作在等待期间显示品牌加载动画，结束后恢复按钮文案或显示倒计时。
- 本地账号 session 保存 `phone`；个人资料页邮箱和手机号均按前三位 + 六个星号 + 后两位展示，点击对应行进入换绑流程，手机号通过 `/api/auth/profile/phone-code` 与 `PATCH /api/auth/profile` 完成。

- 本地歌曲列表不再直接把 MediaStore 查询结果作为运行时唯一来源；`pm_local_music.db` 的 `local_songs` 表是本地歌曲索引，`origin=media_store` 表示系统媒体库扫描项，`origin=imported_uri` 表示用户通过文件选择器导入的外部文档引用。
- 本地库 v14 无损增加 `local_songs.album`；`LocalAudioMetadataReader` 对文件和 URI 统一逐字段读取 jaudiotagger / Android Retriever，保留毫秒时长。扫描、导入及已有索引读取均补齐歌名、歌手、专辑；空值不覆盖有效旧字段，刷新仅更新未删除的已导入记录，不重新导入移除项。页面加载取消旧请求，防止较晚返回的旧快照覆盖结果。
- 进入本地歌曲页或编辑页时只读取 `local_songs` 中未删除的已导入记录，不再自动同步 MediaStore 入库；系统媒体库歌曲必须通过“扫描歌曲”页预览、勾选并点击“导入”后才写入。
- “扫描歌曲”页支持全盘 MediaStore 扫描和自定义文件夹扫描，默认过滤 60s 以下歌曲；扫描结果先展示为可取消勾选的候选列表，已存在歌曲标记为“已存在”且不重复导入。系统库中已消失的 `media_store` 记录如需清理时标记 `is_deleted=1`，不要物理删除历史记录。
- “导入歌曲”只记录 `content://` 引用和元信息，并申请持久读取权限，不复制音频文件；重复过滤优先按 `content_uri`，其次按 `media_store_id`，再按 `display_name + size + duration` 兜底。
- 编辑列表删除默认只移除 SQLite 引用；用户勾选“一并删除本地文件”时再尝试删除原始文件。删除授权失败时仍保留列表移除结果，并提示原文件可能未删除。
- 本地歌曲 Tab 长按歌曲行进入原编辑页，按播放 ID 映射 `recordId` 初选并定位，防重复打开；底栏为全选 / 反选 / 删除，全选与反选作用于搜索结果全集并保留筛选外选择，旋转恢复搜索、选择和滚动。已下载 Tab 的管理入口打开下载管理，不编辑本地索引。

## 公告模块规范

- 冷启动声明 `announcementVersion=2`，首页和设置手动拉取同时携带 `appVersion` 与 `type=mobile`，契约见[公告与专属消息](../agents/CROSS_MODULE.md#公告与专属消息)。
- `AnnouncementContent`（`schemaVersion=1`）由 `AnnouncementContentRenderer` 原生渲染。文本块支持粗体、颜色、斜体叠加，图片由 Coil 异步加载。
- 前往支持系统浏览器、复用侧栏容器的应用内网页（可选顶栏）、发现与设置页。高亮块还支持复制和内置协议，导航类高亮带下划线，复制用独立图标。已发布的 `gotoUrl` 继续可读，外部网页使用 HTTPS。
- 启动仅弹出第一条未读或每次展示的公告，从 Sheet 显示起按单调时钟计算 `waitSeconds`，只限制确认按钮。前往立即可点，手动打开可立即关闭。成功前往或高亮跳 App 页执行确认，失败保留弹窗。
- `SystemRepository` 持久化启动自动弹出的非 `showEveryTime` 的确认 ID，并独立于页面生命周期调用加密已读接口。请求使用设备上报维护的 `messageToken` 作为 `x-pm-device-token`，未登录时保持匿名。

## 专属消息模块规范

- 专属消息代码集中在 `directmessage/`：`DirectMessageRepository` 只负责加密接口访问与身份快照，`DirectMessageCoordinator` 负责队列和触发时机，`DirectMessageAckDispatcher` 在后台异步回执；不要把消息业务堆回 Activity。
- `SplashActivity` 每次设备上报必须保存服务端 `id` 与 `messageToken`；设备消息只通过 `x-pm-device-token` 使用该 30 天凭证，不能传设备 UUID，也不能将凭证写进日志或 UI。
- 每个 App 进程只保存临时 dismissed 集合，不写本地永久已读。启动、登录、注册完成后读取 `/api/messages/unread`，账号与设备未读合并后按服务端创建时间依次弹出；点击“我知道了”必须立即切换下一条，再后台异步调用 `/api/messages/:id/read`。失败不阻塞、不提示，未确认消息下次启动仍会出现。
- 专属消息首条展示起共享 3 秒单调时钟截止时间；第一条等待结束后同一队列后续消息无需再次等待。启动弹窗顺序为专属消息优先，专属消息流程未结束前不得叠加系统公告。

## 在线歌单批量操作与下载队列

- 所有播放与下载取链统一走 Server，播放不扣次，每次成功下载取链独立扣次。新任务预检后持久化批次与任务标识；旧本地任务缺少批次时恢复前重新预检。不保留客户端直连回退。见[跨端契约](../agents/CROSS_MODULE.md)。

- KG/WY 在线歌单 Hero 封面通过 `PlaylistHeroCoverUrl` 生成 500px 优先、原 URL 回退候选；仅处理已识别的平台图片规则，不放大歌曲行缩略图，不把 Hero URL 写回收藏或分享。
- `OnlinePlaylistBatchActivity` 负责在线歌单歌曲多选，底部固定为“全选 / 反选 / 操作”，操作菜单提供下载、收藏、添加到；复用本地批量管理的歌曲行与选择规则，搜索防抖 150ms，40 条渲染窗口，全选和反选作用于过滤全集，保留筛选外选择。未完整加载时允许手选，禁用全量全选，失败可重试；Intent 只传来源、歌单 ID 和轻量会话引用，重建可重新加载。
- 单曲与批量添加目标共用 `AddToPlaylistBottomSheet`，支持当前队列、已有自建歌单及新建歌单；新建表单共用 `LocalPlaylistCreateDialog`。超过 100 首添加前确认一次；仅根据实际提交结果清除成功或已存在项的勾选，失败保留。队列追加走 `MusicController.appendSongsLazyWithResult`，保持原顺序且不自动播放。
- 本地歌单歌曲统一按 `SongType + songId` 识别，SQLite V13 主键为 `(playlist_id, song_type, song_id)`，V12 升级保留原数据、顺序与 payload。`createLocalPlaylistWithSongs` 与批量追加将歌单、歌曲和账号快照对应的 outbox 写在同一事务内，提交后才发布内存与 Flow；异步镜像和网络失败不撤销本地成功。启动时已有 SQLite 歌单不再合并旧 JSON 曲目；ZIP 恢复通过显式事务追加 API 合并歌曲，不依赖启动迁移。
- 在线转本地歌单由 `OnlinePlaylistToLocalViewModel` 持有会话、`OnlinePlaylistToLocalCoordinator` 展示确认和进度；旋转保留会话，进程重建不自动重新提交。加载阶段可取消，进入短事务保存阶段后不可取消或重复提交，成功结果消费后打开新 UUID 的本地歌单。当前详情没有可靠的全量快照标记，因此转换重新分页读取。WY 先通过 `/playlist/detail` 获取完整 `trackIds` 与 `trackCount`，分页结果必须逐页匹配权威歌曲身份与顺序，且明确存在 `songs` 数组（允许经校验的空数组），不能用旧 totalHint 截断。缺页、重复页、错误和超时不得保存为完整歌单；有效歌曲按来源+ID 保留首次记录与顺序，保留已知不可播放标记，汇总提示无效或重复跳过数量。转换封面保存合法远程原始 URL（保留 KG `{size}` 模板），展示时再按所需尺寸生成可请求 URL，不下载音频或修改原歌单。
- 批量收藏只通过 `LoveManager` 幂等添加未收藏歌曲，不得循环 toggle；仅新入库歌曲产生 UPSERT 同步。批量下载一次选择音质，超过 100 首先确认总量，操作结束保留筛选，只清除成功处理或已存在项目的选择。
- KG 歌单曲目通过 `KgPlaylistTrackAllData.tracks` 统一读取新版 `data.songs` 与旧版 `data.info`。`KgRepository` 在 Cookie 和匿名入口校验显式返回的 `begin_idx` 或 `page`。详情、批量和转本地复用此契约；曲目 `count` 用作展示参考，分页以实际短页或空页结束。
- 下载入口只负责音质选择和入队，不再弹出进度 Sheet。应用级 `DownloadQueueCoordinator` 以 FIFO 调度，最多 2 个任务覆盖准备、取链、下载和文件处理全流程；不持有 Activity，进程存活时离开页面继续执行，进程重启传输中任务安全转为 PAUSED，PROCESSING 经事务恢复和正式文件可读性核验后归类。
- 下载可在同来源、当前账号允许的较低音质回退，仓库记录实际音质；歌词是可选资产，获取失败不阻断音频，也不得报成音频取链失败。云盘临近执行才签发 URL，不持久化播放地址。
- 同曲同实际音质活跃或 PAUSED 任务、已完成且文件存在的任务跳过；失败、取消或文件丢失可以重新入队。目标文件名冲突必须唯一化，取消或删除后的迟到回调不得恢复任务状态。进度、失败、取消和重试在下载管理查看或操作，批量只提示一次汇总。

## 下载内核暂停与续传

- 下载和“修复信息”通过 `AudioMetadataEmbedder` 显式挂回新 Tag，并在同目录文件事务内写入、回读验证后替换；成功后 `AudioMediaScanner` 通知系统刷新正式文件。`LocalAudioMetadataReader` 同时用于已下载列表与下载详情，单字段异常不丢失整首歌曲。
- 下载封面与缺图修复共用 `DownloadCoverFetcher`，优先 1024，依次回退 720 / 480 / 240 / 原地址，校验响应确为图片，不放大小图；继续遵循写入封面开关，获取失败不阻断音频成功，已有封面不覆盖。
- `AudioSourceTag` 将独立 `pm-info` 字段写入支持的音频格式：`kg:<原ID>`、`wy:<原ID>`、`kw:<原ID>`、`cloud:<UUID>`；不受普通标签开关影响，LOCAL 或空 ID 不写。MP3 用 TXXX，FLAC/OGG 用 Vorbis 自定义键，M4A 用 `cn.partialy.pm` freeform，WAV/AIFF 用 ID3，WMA 用 ASF 自定义字段，不占用备注。KW 仅新增来源字段，维持原有普通标签/歌词/封面写入策略。
- 手动“修复信息”可根据可靠下载记录补写缺失来源字段，已有不同值保留并提示；不自动批量改写历史文件或猜测本地文件来源。格式不支持或附加字段失败应保留可读音频，并在下载管理报告元信息警告。

- `download/task` 仓库使用 v3 增量数据库，保存执行代次和续传验证器，不保存带凭证 URL。暂停先 PAUSING，内核关闭流并保存实际 `.part` 游标后才 PAUSED；PROCESSING 不接受暂停/取消。
- `DownloadQueueCoordinator.pause/resume/pauseAll/resumeAll` 是暂停恢复入口，恢复和失败重试沿用原 ID 并增加代次，FIFO 排队；恢复严格检查原实际音质权限和原目录，不自动降档。失败但正式音频有效时优先走原信息修复流程。
- HTTP 内核只对严格验证的 206 追加，200 受控重写，416 保守完整重取；普通失败保留 `.part`，主动取消清理专属临时文件。`DownloadResumePolicy` 承载纯规则，`DownloadFileLocks` 统一下载、文件事务、歌词写入和删除的 canonical 路径互斥。

## 下载管理双页（2026-11-07）

- `DownloadManagementActivity` + `DownloadTaskPageFragment` + `DownloadManagementViewModel`：下载中/已完成两个 ViewPager2 页面；已完成独立搜索，过滤外选择保留，长按进入编辑并选中，编辑锁页，返回优先退出编辑。
- `DownloadTaskAdapter`、`item_download_task.xml`、`DownloadProgressBackgroundDrawable`：40dp封面紧凑双行、标准音源/音质与单一优先级状态标签、局部进度更新、LOCAL当前歌曲频谱；进度高光仅页面可见且附着/传输中运行，遵循系统禁动画。
- `DownloadTaskRecyclerView` 只在列表内仲裁横纵方向，边缘触摸不交给Pager；更多菜单复用原紧凑菜单布局，无对象操作禁用。

- 下载终态动作统一使用 `DownloadTaskActionMenu`，详情使用 `DownloadTaskDetailDialog` 的 PmSlot 固定歌曲头与可滚动字段，歌名/歌手/专辑/路径整行复制；Android13+采用系统剪贴板反馈。`DownloadTaskFileReader` 在 IO 与共同文件锁内读取单文件标签/封面/时长，仅生成LOCAL快照，不导入本地库。已完成可读音频调用 MusicController.play 保留原队列；一起听时拒绝本地播放。
- `DeleteDownloadTasksUseCase` 统一单条/多选/全终态清除的去重大小预览与结果汇总；确认瞬间抓取ID，默认仅删记录，unfinished任务等待停止并同步清专属临时文件。文件删除在仓库canonical路径锁内按实体分组，保护当前LOCAL（含暂停）和未选共享引用，校验sidecar边界，失败保留记录。PROCESSING删除先等待完成及metadata回调，避免跳过后状态失真。


## 下载管理双页与断点续传补充（2026-11-07）

- `DownloadManagementActivity` 顶部为“下载中 / 已完成”双 Tab，内容采用 `ViewPager2 + DownloadTaskPageFragment`：下载中无搜索，已完成保留搜索；横滑与点击 Tab 同步，编辑时锁定翻页。双 Tab 均支持长按进入编辑并默认勾选当前项，筛选与选中独立。
- 下载任务显示复用歌曲列表的封面、双行文字、`SongSourceTagBinder`；状态 Tag 在歌名后，音质 Tag 独立格式化，不向用户展示 `kg:...` / `wy-br:...` 等内部 key。下载中以整行淡蓝色进度背景与低强度流光展示进度；暂停、离屏、禁动画时必须停帧；尾部仅取消 X 且必须二次确认。
- `DownloadTaskRepository` 任务状态包含 `PAUSING/PAUSED`，主状态和元数据状态分离；PAUSED 长期保留临时文件，两个 Worker FIFO 运行；不创建后台常驻下载服务。任务采用 `attemptGeneration` 防旧回调越权更新；暂停必须等到真实流和文件写入停下后才能标记 PAUSED。
- `DownloadQueueCoordinator` 控制单项/全部暂停与恢复；恢复必须保持原实际音质，原目录不可用或权限不符时保留暂停记录和部分文件，不静默改音质。过期 Channel 请求须从 `requests` 索引移除。`DownloadTransferKernel` 的 HTTP Range/If-Range 必须严格验证 ETag/Last-Modified/Content-Range，禁止将不一致内容直接追加到 .part；传输阶段拦截非音频 Content-Type 与 HTML/JSON 载荷，进入 `PROCESSING` 前经 `AudioContainerSniffer` 支持同目录同 basename 原子纠偏真实音频后缀，并通过 `AudioMetadataVerifier`（`jaudiotagger` + `MediaExtractor` 分级兜底）校验音频可读性。
- 已完成包含 COMPLETED/FAILED/CANCELLED 终态；可读音频单击通过 `MusicController.play(LOCAL SongInfo)` 加入或定位当前队列并立即播放，不调用 `setPlayListLazy` 替换队列；一起听房间不允许本地音频。单项操作菜单复用 `ActionMenuBottomSheet`，详情复用 `PmSlotDialog`，歌名/歌手/专辑/路径点击直接复制。
- 已完成菜单“清除全部”针对确认时所有终态任务 ID 快照，不受搜索影响；默认仅删记录，用户可选择连同音频/歌词文件删除。物理删除需核对规范路径、播放器占用和共享引用；文件删除失败保留对应记录与错误，不能误报成功。单条、多选与全部清除复用 `DeleteDownloadTasksUseCase`。
- 下载任务数据库 `pm_download_tasks.db` v3 采用无损迁移，不能破坏 v2 的已有任务、路径、元数据警告或用户文件。下载界面新组件索引应同步更新 `components.md`。

- LOCAL绝对文件的单曲异步准备使用 `DownloadFileLocks.reserveForPlayback` / `DownloadPlaybackReservations.Handle`：创建MediaItem前在共同canonical锁内验证文件并持有预留，直到currentSong发布或失败/取消finally释放；删除在同锁内同时检查短期预留与currentSong，content://导入路径维持原流程。预留句柄跨挂起但不跨挂起持有监视器。仅清记录也清理FAILED/CANCELLED遗留专属part/stage（共享/非法路径保留，失败保留记录），不触碰正式音频/歌词索引。

## 四类歌单详情长按与统一批量操作（2026-11-10）

- KG、WY 在线歌单、我的收藏和本地自建歌单详情统一通过 `PlaylistDetailContentAdapter.onSongLongClick` / `SongListItemBinder.onLongClick` 处理歌曲行主体长按；`BatchLongPressGuard` 避免连续打开重复页面。长按使用 `SongType + SongId` 初始选中，普通批量入口不预选；独立歌曲搜索页不启用长按。
- 三种歌曲批量 Activity 使用 `playlistSongKey` 稳定选择标识，保留搜索、筛选外选择、旋转恢复与自动定位。在线歌单分页过程中不能提前依据不完整列表清除初选，权威全量确认不存在才移除。
- 收藏与本地歌单歌曲批量页第三格统一“操作”，菜单为删除、下载、添加到；在线批量页保留下载、收藏、添加到。菜单与结果统一经 `PlaylistBatchActionCoordinator`，删除只移除所属歌单/收藏关系，不能删除磁盘音频或其他歌单曲目。
- `AddToPlaylistBottomSheet` 支持 `excludeLocalPlaylistId`（从当前歌单发起时隐藏自身），队列/其他歌单/新建入口保留；成功或已存在项才撤销选择。
- 混合源批量下载通过 `planPlaylistBatchDownload` 按首次出现的音源顺序分组，跳过 LOCAL、不可播放或无效 ID；`BaseDownloadActivity.startPlaylistBatchDownloadFlow` 每组选择匹配音质，超过 100 首有效项目总量先确认一次，整批只发一次结果汇总。取消后续组、Activity 不可见或销毁不回滚已进入进程级队列的任务。


## 收藏与账号同步（2026-11-12）

- 收藏歌曲只持久化 SQLite `favorite_songs`；`LoveManager` 保留内存索引及 Flow，批量收藏集中排序发布。旧 `loveList.json` 仅在未完成迁移时读取，迁移标记同步保存后删除；已迁移用户残留文件直接清理，不再写镜像。ZIP 备份直接从 SQLite 对应内存快照生成 `loveList.json` 字节条目，旧备份仍经 `importSongs` 合并；数据概览按歌曲数和共享 SQLite 文件整体体积统计。
- `CanonicalSong.favoritedAt` 是收藏关系毫秒时间戳；本机新增和 seed 使用数据库 `created_at`，下行更新歌曲元数据并保留原时间，远端带合法时间时覆盖。按收藏时间倒序展示，LOCAL 收藏不参与账号同步。
- `SyncManager` 编排拉取/推送，`FavoriteSongSyncApplier`、`PlaylistSyncApplier` 分别处理歌曲/歌单与曲目下行和 seed。outbox 按类型和 key 合并到最后操作，成功只删除本批合并的 opId，发送期间新增操作保留。push 后从原游标重新拉取；响应有 skipped 时强制全量快照，应用曾被 pending 遮挡且被服务端 LWW 拒绝的旧操作对应远端状态。
- GET 同步请求声明 `protocol=2`；快照以 `snapshotVersion` 和 `cursor` 固定分页，409 最多重新拉取三轮，失败交由后台退避重试。所有快照页完整到齐后才应用和缺失对账，游标只推进到完整快照版本；pending 和快照开始后新增数据保留，有 pending 子曲目的父歌单不可被缺失删除。普通 delta 才跳过同设备回声，快照必须恢复同设备已有云端项。
- 设备标识优先沿用 `ServerDevicePrefs`，为空时生成 UUID 并同步保存，不再使用厂商型号兜底。即时同步保持进程内合并触发，失败追加唯一 WorkManager 任务（联网约束、30 秒起指数退避）；标准 CoroutineWorker 通过现有 Hilt entry point 取得 SyncManager。
- 数据管理的清空操作只清当前账号或未关联视图的本机收藏和歌单，并丢弃该作用域 pending；和同步共用 Mutex 串行，清空后保留账号绑定、重置游标为 0，不生成云端 delete，也不重新 seed。下一次同步可恢复云端数据。
- Application 在 IO 预热收藏；启动页导航到主界面前异步等待预热完成，读取失败保留启动页提示。同步公开读取方法仍保证返回权威数据，不用空列表替代尚未加载状态；绕过启动页的直接调用仍保留同步加载兼容入口。

- 云盘歌词拉取及下载以内容检测 LRC/KRC/YRC 时间轴，兼容旧资源 TXT/LRC 扩展名错标；无真实时间轴时按纯文本展示、缓存并下载为 TXT，播放器合成的行展示区间不作为同步时间戳保存。云盘 API `durationMs` 转入 `SongInfo.duration` 时换算为秒，与房间毫秒 DTO 边界保持一致。
- `LyricParser` 自动识别增强 LRC 的 `<分:秒.小数>` 绝对逐字标签，缓存原文也走同一解析。保留混排的普通逐行歌词和词间空格，行尾标签结束末字。云盘下载按设置生成逐字 YRC 或无内嵌时间标签的逐行 LRC，音频内嵌使用逐行版本。
- 共享云盘增强 LRC 按行首时间戳归组，首行为原词，其后为可省略的音译和翻译。仅一条副词时，带逐字标签的是音译，纯文本是翻译。播放使用现有副歌词设置，下载转换使用归组后的原词。


## P1 账号关系与 LOCAL 跨端占位（2026-11-14）

- `pm_local_music.db` 源码版本 V15：`AccountLibrarySchema` 在 OpenHelper 升级事务内无损重建账号复合键，旧数据全部归未关联空账号，不推断历史归属。自建歌单主键 `(owner_account_id,id)`；曲目主键 `(account_id,playlist_id,song_type,song_id)`；收藏歌曲/歌单主键分别增加 `account_id`，关系与收藏时间互不覆盖。旧播放 ID、顺序、payload 及原关系保留，同 UUID 的未关联原件与云端账号歌单可共存。
- `LibraryAccountScope`、`AccountSessionStore.libraryBoundary/libraryGeneration` 统一账号切换与 manager 缓存刷新；账号 seed/reconcile/pending/Flow 均只处理该账号，A→B→A 的迟到同步结果不回写。普通登出不清其他账号数据；旧 JSON 只做一次迁移或显式备份，不再运行时写镜像回灌。
- 登录/注册后由 `UnassociatedLibraryImportPrompt` 明确确认，设置“收藏与同步”保留手动导入入口。`UnassociatedLibraryImporter` 在同一写事务内幂等合并收藏，并为未关联歌单创建新 UUID 账号副本与 outbox；原件保留，账号/代次变化拒绝确认结果，取消后不自动合并。
- `local_sync_track_map` 长期保存原播放引用到 `deviceScopeUuid:localSongUuid` 的私有映射；设备 scope 首次优先长期设备 UUID，非法时持久化别名，不随重注册或扫描删除重建。LOCAL `id/urlParam` 仅传 UUID:UUID；公开名称允许 AC/DC 等普通斜杠，真实路径/URI、播放链接、歌词、鉴权及本地封面不得发送；不按名字/时长匹配异机文件。
- LOCAL 明确时长字段为 `durationMs`；扫描和已下载读取等已知生产者同时生成毫秒字段与本机秒 `SongInfo.duration`。旧未知 LOCAL duration 不猜单位、不批量改写；解析优先明确毫秒并转换为秒，在线旧 duration 维持原语义。
- 接收 LOCAL 时按私有映射恢复播放引用并核验文件可读性；无映射保留逻辑 ID 占位，有映射但缺文件同样不可播。统一歌曲行灰态及“当前设备无文件”；`SongInfo.availableForPlayback` 贯通 MusicController、PlaylistManager、PlayUrlGetter、MediaItemFactory 的单曲/队列/批量入口，逻辑 UUID 不会被当文件地址。LOCAL 下载/一起听禁用规则保留。
- `sort_order` 保留既有顺序，新增 `sort_version/track_key` 按顺序、权威 change.version、稳定 key 排列；缺/null 不覆盖已存顺序。真实新增和显式替换才产生准确顺序事件，seed 不重报全量排序；同设备回声只确认权威排序版本，不覆盖本机元数据，曲目等量更新由本机 revision 通知 Flow。父删除与本机 tombstone 防迟到子项复活；create/add/update/remove/replace 的 DB 与 outbox 共用连接/事务，提交后发布内存与 Flow。
- `coverResource/coverPreset` 保留缺失与显式 null 的区别；修改名称/描述不清资源，切封面或最后真实新增的有效远程图显式清互斥扩展；LOCAL/重复/缺图不改封面。旧封面清理检查全部账号及未关联引用。P1 只保留资源字段，账号上传队列与资源生命周期接入见下方 P3 规范。

## P3 账号歌单封面上传（2026-11-15）

- `pm_local_music.db` V16 仅新增 `playlist_cover_edits`，以账号/歌单复合键外联 V15 父表，保存私有编辑代次、预期封面、fallback、上传会话与资源标识、状态、尝试次数和真实文档时钟；不持久化七牛 token。未登录编辑保留本地图，不把旧账号任务转给新账号。
- `playlistcover/PlaylistCoverUploadManager` 通过已有系统加密请求层与用户 JWT 调用 `playlist-covers/upload-token`、`complete`、资源查询，再用无账号鉴权头的资源 client 按 Server 受控凭证直传七牛或 R2；严格复核账号、歌单、编辑代次与 uploadId。选择图片仅接受真实解码的 JPG/PNG/WebP、输入不超过 32MiB/3200 万像素，复用 `Policy.PLAYLIST_COVER`，最长边 1024、输出不超过 500KiB JPEG 去除 EXIF；先保存本机，再异步上传。
- `PlaylistCoverWork` 使用联网约束和指数退避，启动/账号切换恢复当前账号任务；未关联资料导入的统一入口在事务提交后主动唤醒队列，保证晚于启动任务排空的手动导入也会上传。每条任务最多五次自动尝试。token/上传/complete 都在 DB 事务外；READY 可在重启后继续建立引用。最终同事务复核代次和当前封面、写入资源/URL/outbox，再刷新 manager；删除、恢复默认、切模板、歌曲自动封面或真正远端改封面使迟到结果失效。
- 封面引用补写、重传与 seed 沿用最近真实整项编辑时钟，不用上传完成时间制造新编辑；同代次后续改名/简介更新该时钟，引用时重新读取最新元信息。编辑页只改名称/简介时沿用后台已完成的新封面，不能将打开页面时的旧本地图重新排队。同设备空 cover 快照回声保留当前代次本机 fallback；其他设备实际清空仍生效。
- 同步 400 后仅对资源查询明确确认失效的引用撤销：保留原 outbox opId/时间、清失效资源字段，避免阻塞整批；保留本机 fallback 与失败提示，封面原操作菜单提供手动重传、选图和恢复默认。远端图加载失败时详情公共 binder 可回退当前账号私有图片；自动换图、本机/远端删除及清空前保存原封面与 fallback 引用，提交后按全引用差集清理私有图，检查全部账号/未关联歌单和其他 fallback 共享引用，不能只按 HTTPS 公共 cover 清理。客户端不物理删除云对象，统一由 Server 七天延迟回收。

## 文件夹访问权限（2026-12-01）
- `DownloadSettingsActivity` 顶部文件夹访问权限为系统授权状态：Android 11+ 使用 `Environment.isExternalStorageManager()` 与全部文件访问设置，Android 10 使用读写存储运行时权限；`SubSettingsActivity.onResume` 刷新，系统管理型开关不乐观更新、不持久化偏好。Android 11+ 目录选择走 SAF，无需额外媒体读取权限；下载器继续使用原有 File 路径。

## 意见反馈（2026-11-29 重构）

- 图片通过 `/api/feedback/uploads` 获取对象存储凭证，上传后由 `/api/feedback/v3` 绑定图片会话。头像、账号歌单封面与云盘投稿申领上传凭证时携带 `uploadProtocol=2`，客户端按返回的 POST、PUT 或分片协议处理；云盘音频分片从 Content URI 读取区间。见[对象存储协议](../server/apidoc/storage/overview.md)。

- 提交、记录页、未读红点与汇总弹窗全部要求登录：`FeedbackActivity` 与 `FeedbackHistoryActivity` 在 `onCreate` 用 `registerForActivityResult` 拉起 `LoginActivity`，登录成功后继续原意图，取消则 `finish`。新版 `FeedbackActivity` 上报 `/api/feedback/v3`，提交前再次复查 `AccountSessionStore.loggedIn`，401 提示重新登录并保留草稿。
- 表单由后端配置驱动（`GET /api/config/feedback-form`，内存缓存 + 默认值兜底见 `feedback/FeedbackFormRepository.kt`）。经典和焕新模式共用 `include_feedback_type_picker.xml`，在右侧通过 `PmAnchoredSelect` 选择反馈类型，下方显示选中类型的 `hint`。描述字数上限、图片数量与单张大小按配置动态生效。表单包含反馈类型、描述、图片、四行备注和可选的「附带日志」。提交返回 400 时强制刷新一次配置再提示重试。
- `FeedbackActivity` 在提交前批量处理所有已选图片，最长边限制为 1920 像素，WebP 输出不超过 1MiB 与服务端配置的较小值。按实际输出大小校验单张上限，整批通过后申请凭证并上传。转换失败使用统一提示，保留草稿和已选图片。
- 记录页 `FeedbackHistoryRepository` 仅使用账号 JWT（`GET /api/feedback`、`GET /api/feedback/:id`），遇到 401 刷新账号 Token 重试一次；仅实际打开已回复未读记录详情才提交 `POST /api/feedback/replies/mark-read { ids: [id] }`；独立进程协程合流，成功逐条更新，失败可重开重试，marked=0 查询详情对账。状态三态为 `pending`（未处理）/ `replied`（已回复）/ `processed`（已关闭），详情展示回复文字、回复图片、备注与回复时间。
- 未读来源：启动聚合 `unreadFeedbackReplies { total, limit, items }` 只对当前登录账号下发，`FeedbackUnreadStore` 是唯一状态源（`StateFlow<Int>`）。`FeedbackReplyCoordinator` 在专属消息流程之后、公告之前汇总弹一次（进程内只出示一次，热刷新不重复；展示、关闭、查看列表均不标读），点「查看」仅跳记录页；抽屉 `drawerFeedbackButton` 与动态菜单 `app_action=feedback` 项共用该状态渲染红点，未登录不显示。

## 侧栏动态菜单与网页容器（2026-11-24）

- KLAUTO 侧栏行由 `DrawerDynamicMenusController` 应用 `kl_auto` 的显隐、标题、图标及颜色。XML 和旧配置默认隐藏，本地模式回退也隐藏。见 [侧栏菜单契约](../server/apidoc/config/getSidebarMenu.md)。
- `SidebarMenuRepository` 通过 `POST /api/config/startup`（携带 `sidebarMenuSchemaVersion=3`）聚合字段 `sidebarMenu` 及兜底接口 `GET /api/config/sidebar-menu?schemaVersion=3` 同步配置，快照与已消除一次性红点（`"$id:$badgeVersion"`）持久化于 `AppConfigStore`（namespace `sidebar_menu`）；本地模式下内置项回退默认样式及显隐，动态区块与宫格隐藏。
- `main_drawer_content.xml` 内置固定顺序为「导入歌单 → 萤火计划 → KLAUTO → 链接导入 → 定时关闭 → 主题外观」（已移除原列表的检查更新与系统公告），头像区固定在滚动容器上方，右侧胶囊与吸底栏的「扫一扫」共用扫码入口。吸底栏按「扫一扫 / 反馈 / 设置」排列，本地模式额外显示「重连」。`DrawerQuickActions` 管理主题切换和 KLAUTO 入口点击；`DrawerDynamicMenusController`（`ui/drawer/`）负责：1）应用内置固定项的显示/隐藏、名称覆盖与自定义图标（`SidebarIconBinder.bindBuiltinIcon`）；2）在 `drawerDynamicListSectionContainer` 依次渲染多个有序动态横栏区块（有标题显示小字标题，无标题自动渲染 16dp 边距分割线）；3）根据 `gridSection.position` 在 `drawerGridTopContainer` / `drawerGridBottomContainer` 渲染后台配置的宫格，固定每行四列并随列表滚动，启用且有入口时才显示。`SidebarIconBinder` 支持 `default`/`none`/`image`/`svg`（替换 `currentColor` 适配主题色）/`preset`（`SidebarPresetIconRegistry`）；入口点击同时支持 `web`、`fullscreen_web` 与 13 项 `app_action` 原生页面/功能跳转（`discover`、`announcements`、`check_update`、`feedback`、`scan`、`settings`、`login`、`profile`、`about`、`share_app`、`data_management`、`download_settings`、`playback_settings`）。
- 首页（`MainActivity`）、发现页（`DiscoverFragment`）、我的页（`MineFragment`）的三条杠按钮外层叠加红点，由 `SidebarMenuUiState.hasUnreadOnceRedDot` 汇总横栏与宫格中存在任意按规则可见红点的入口（非本地模式）。
- **定时红点规则（2026-11-30）**：`model/SidebarBadgeRuleDto.kt` 与 `ui/drawer/SidebarBadgeRuleResolver.kt` 是 item 级 `badgeRule` 的唯一判定入口，显隐只依据 `mode`（`off` / `always` / `scheduled`）+ `period`（`hourly` / `daily` / `weekly` / `monthly`）+ 周期内分钟窗口 + UTC+8 当前周期（用 UTC `Calendar` 装载北京日历字段）+ 本周期是否已点击，与入口承载的业务无关；横栏与宫格共用 `SidebarMenuUiState.shouldShowRedDot()`。`scheduled` 从周期起点显示，点击后按 `$id:$badgeVersion:$period:$周期起点时间戳` 写入消除键、本周期隐藏，跨周期键失效自动重现；写入时清理同一 item 旧键，复用 `AppConfigStore` 的 `sidebar.dismissed_badges`，不新增持久化。`always` 恒显不受点击影响，`off` 回退旧 `dot_once` 消除逻辑。动态菜单不再叠加 `feedback` 等业务未读特判，固定抽屉反馈按钮的账号未读红点保留。`SidebarMenuRepository` 以 60 秒定时 + `MainActivity.onResume` 重发 `StateFlow`，不新增网络请求。字段说明见[侧栏菜单接口](../server/apidoc/config/getSidebarMenu.md)。
- WebContentActivity（原生顶栏）、FullscreenWebContentActivity（全屏安全区）和 WyWebPlaylistLoginActivity 使用 WebPageErrorOverlayController 在原生容器覆盖 PmPageErrorView，仅在主框架加载失败时出现，保留重试与关闭；DiscoverFragment 原生状态区保留重试与反馈。普通/全屏 H5 敏感数据方法统一使用 PisaHostData 消息通道，发现页使用 PisaDiscoverHost；AndroidWebHost 保留非敏感 UI 方法。WebHostApiPolicyManager 读取动态策略，WebHostSystemApiProxy 使用独立 h5_system_okhttp 客户端，复用服务发现及 AES-GCM，不自动注入凭证、禁止重定向，按授权规则设置凭证。账号变化通知仍使用 pmAuthChanged。契约见 ../server/apidoc/config/h5ApiProxy.md。
- 列表行采用类歌曲列表排布（`item_feedback_history.xml`）：左侧 40dp 缩略图（无图时使用反馈类型图标居中 + 浅色圆角底占位）、中间上类型下描述、右侧上时间（今日 `HH:mm`，非今日 `yyyy-MM-dd`）下线条药丸状态（未处理橙色 / 已处理绿色）。点击单条打开 `FeedbackDetailBottomSheet` 展示类型、状态、反馈时间、处理时间（已处理时）、联系方式（空显示「未填写」）、描述与图片附件（点击复用 `dialog_image_preview.xml` 全屏放大预览）。

## 歌词翻译与音译共用槽位（2026-11-27）

- 数据源与解析：`WyApiService` / `WyCookieRepository` 升级为 `lyric/new`，`WyLyricResponse` 补齐 `tlyric`、`romalrc`、`ytlrc`、`yromalrc`；`LyricParser` 与 `SecondaryLyricAligner` 统一解码 KG KRC 头部 `[language:<base64>]`（`type == 1` 翻译、`type == 0` 音译并清洗英文占位空格），对 WY 副歌词采用 `50ms` 精确优先 + `800ms` 不抢占相邻行的两阶段时间戳对齐（跳过 JSON 元信息行）。
- 本地缓存兼容：`LyricRepository` 为 `SongType.WY` 使用 `PM_WY_LYRIC_V1:` 前缀 JSON 打包（`source` 带 `_v2` 后缀）存入既有 `lyric_index` / 缓存文件，不动 SQLite 表结构；命中无 `_v2` 标记的旧 WY 缓存时自动联网刷新升级。
- 状态与切换入口：偏好持久化由 `LyricDisplayPrefs.getSecondaryLyricMode / setSecondaryLyricMode` 管理（`TRANSLATION` / `ROMANIZATION` / `OFF`，默认翻译；缺失所选项时智能回退，显式 `OFF` 跨歌保持）；设置面板 `LyricSettingsSheet` 与 preview 同步支持配置和预览；歌词页右下角 `SecondaryLyricToggleView` 提供线条态双轨竖向药丸（上 `音`/下 `译`）或单轨圆形开关（关闭呈 `60%` 次级色，激活呈 `100%` 纯白，无副歌词自动隐藏）。
- 多视图对齐：副歌词统一比主词小 `1sp`（下限 `11sp`）、保留宽松垂直间距，非当前行保持未唱色，当前行跟随主词进度平滑染色且不叠加弹跳/海浪/打字机等主词动效。完整歌词页 `AccompanistLyricsHost`（`AccompanistAlignedLine`）、自绘 `KaraokeLyricsView`（默认 + 6 款特效，由 `KaraokeLyricLayoutEngine.measureRowDualLayout` 与 `SecondaryLyricCanvasDrawer` 协同）、`LyricsAdapter` 全部适配；封面页 `CompactLyricsView` 在开启且存在可用副歌词时切换为单组「主词 + 副词」（类桌面歌词），关闭或无副歌词保持 3 行主词滚动；状态栏歌词 `StatusBarLyricView` 保持单行主词不变。

## 评论富媒体（2026-11-30）

- 原生评论页 `SongCommentsActivity`、`SongCommentAdapter` 支持 KG 图片缩略图与全屏预览、WY 语音药丸及转写。字段、Cookie 与行为规则遵循[跨端契约](../agents/CROSS_MODULE.md)；`SongCommentRepository` 使用 `CookieSessionHttp.extraCookies` 发起 WY 主列表请求，不回写音源 Cookie。
- `CommentMedia` 使用独立无 Cookie、禁重定向的 OkHttp 客户端，限制传输和图片解码尺寸；语音使用内存 ByteArrayDataSource，不使用歌曲缓存或 MediaSession。`CommentVoicePlayer` 持有独立 ExoPlayer 和回调代次；`CommentVoiceTakeover` / `PlayerEngine` / `MusicController` 持有主曲接管权与专用暂停、恢复路径，不走普通手动播放意图。
- 切歌、主动 seek、切音质、定时关闭与系统媒体控制取消接管；应用后台或关闭评论按条件恢复；音频焦点丢失、耳机拔出和共存阻塞不强制恢复。一起听启用/加入时拒绝或停止语音。实际焦点及交互需真机验收。

- 酷我 W 搜索使用 SystemApiService.searchKuwoLegacy + KwRepository，直接请求 Pisa Server 的 offset/limit 分页接口；不再创建旧 KW proxy Retrofit。WN 仍走 music-service；重复页无新增曲目即停止加载，保留现有统一取链与下载配额。

## 下载存储架构改造（2026-12-01，实施中）

- 最终计划为 `docs/spec-plans/2026-12-01-pm-download-storage.md`。默认 MediaStore、SAF 自定义目录、旧 File 兼容模式；保持原 URI 修复及历史下载记录并集策略。
- 第一批新增 `download/storage/` 的目的地与实际引用模型、三种后端、SAF 持久授权、目录探针、任务专属 staging 及 SHA-256 产物清单、发布日志与独立保存器；`pm_download_tasks.db` 仅增量升级 V6，旧记录和旧路径列保留。新配置 API 与保存器尚未接入活跃下载队列；不得先单独启用新存储设置 UI，也不得将 URI 强转 File。
- 发布器按歌词先、音频后逐件登记和校验；不确定的创建/重命名结果保留 UNKNOWN 日志，不猜测归属或模糊删除。完整任务的原子提交、重试代次衔接、取消清理、恢复与 URI 消费者须在后续实现，完成前不切换新流程。

- 第二批接入 SAVE_QUEUED / SAVING / SAVE_FAILED、同一两个 worker 的仅保存重试分支、事务完成提交、重启索引/清理重放与取消归属校验。下载内核对 .nomedia 工作目录不扫描。当前 stagedDownloadsEnabled=false；旧下载入口仍有效，URI 消费者、历史迁移与安全删除未全部适配前禁止打开该开关。

- 第三批：本地音乐已下载与播放自动切换共用 `DownloadedMusicCatalog`，采用历史任务＋当前目录可见音频，依据实际 URI、规范路径、可验证 inode 去重。只读 URI/路径统一由 `DownloadReadAccess` 处理；列表异步探测，权限不足/存储不可用/状态未知不视为丢失，重复下载仅在已确认文件不存在时放行。歌词使用 `LocalLyricFileAccess` 及已登记 sidecar，LOCAL id 保持真实引用。URI 写回、删除与播放占用保护未完成前不得启用新版下载入口。

- 游客播放配额耗尽通过 `GuestPlaybackQuotaException` 与 `GuestPlaybackQuotaDialog` 统一处理；Media3 不重试或自动切歌，后台事件在 Activity 恢复时展示，登录入口复用 LoginActivity。
- 第四批：下载设置与队列共用 `DownloadStorageRollout.enabled`（仍 false）。三种模式、持久化 SAF 授权、带日志目录探针、保存失败换目录、旧断点复制校验及 PROCESSING 中断的本地保存恢复已接入。旧来源/发布对象无法确认时保留记录，不猜测删除；修复器暂拒绝新记录，待 URI 修复/删除/占用锁与缓存清理闭合后统一切流。

- 第五批：`DownloadReferenceLeases` 覆盖 File/URI 和可确认物理别名，Media3 实际读取期间持有共享租约；修复仅对可校验归属的 MediaStore/兼容 File 执行，保持原引用，写回前完整备份并记录修复事务。重启匹配完整原/新 hash 可收敛，未知内容保留备份，SAF 安全写回未验证则禁用。新记录删除以 CLEANED→DELETING→DELETED 持久化并校验指纹；缓存管理通过统一删除入口，禁止递归清空下载目录或删除无归属文件。新版下载切流仍关闭，待最后边界及验收闭合。

- 第六批：`DownloadStorageRollout.enabled=true`，默认 MediaStore 与 SAF/兼容设置及队列同步切流。探针覆盖真实发布/重命名，保存中断只按已验证引用恢复，确认缺失的重下新建任务，残留清理可手动重试。Kotlin/Java/Hilt 编译与 15 项下载相关单元测试通过；SAF 同 URI 修复及实际设备、provider 兼容性仍待验证，不能将不明状态当作文件丢失。未发版。

- 账号认证发送、注册、登录与重置接口使用 ConfigManager 管理现有 Device Token（缺少时自动上报，仅设备身份失效时重试一次）；验证码倒计时读取服务端 nextSendAt 或 retryAfterSeconds，普通密码错误不刷新设备。服务端契约见 [账号防刷](../server/apidoc/user/authGuard.md)。

- QQ 歌词独立请求 Music Service /api/v1/lib/song/lyric/qq，由 QQLyricParser 将分轨 QRC 转为现有 YRC/LRC 与副歌词，QQ 缓存以 network_music_service_qq_v2 标识；旧合并歌词仅保守保留主轨，404/501 时回退旧接口，非 QQ 的取数与缓存保持原逻辑。下载逐字用 YRC，逐行及内嵌用标准 LRC。

## 本地歌曲手动歌词匹配（2026-12-03 更新）

- 本地歌曲无有效歌词时，完整歌词页提供查找入口；播放页更多操作支持重新匹配、解除匹配。已移除旧全屏 `LocalLyricMatchActivity`，改为在 `PlayerActivity` 直接弹出 `LocalLyricMatchBottomSheet`：顶栏左侧「匹配歌词」、右侧复用 `layout_search_source_dropdown.xml` 的音源下拉选择器（默认 `KG`，列出 `SongSearchRepository.lyricSources()` 全部支持源）、直接铺在 Sheet 上的关键词搜索框与搜索按钮。
- 每次只按当前选中音源懒加载前 3 条候选并并发拉取歌词（15 秒超时），同一关键词按音源做内存缓存；仅展示成功解析出有效歌词的候选（1~3 张），通过 `LyricMatchCardDeckView` 实现 iOS 后台风格纯阴影不透明卡片堆叠与弹性左右滑动切换（浅色/深色主蓝淡渐变实心卡片、3 卡默认第 1 候选居中、2 卡隐藏左侧、滑出/未入卡线性 30% 透明过渡、封面+歌名+缩放按钮+歌手+时长/模式、5 行歌词预览、底部无边框磨砂「使用此歌词」按钮及胶囊指示点），点击右上角 `ic_scale_max_24` 按钮后卡片以线性动画扩展覆盖搜索框至指示点区域（按钮切换为主蓝色 `ic_scale_min_24`），禁用左右滑动并支持滚动查看带开始时间（`mm:ss`）的全部歌词，点击经 `PmMinimalDialog` 确认后保存。搜索无结果或全部候选解析失败时展示统一的搜索空态插画；连接失败或超时用网络插画，保留切换音源的操作。
- `LocalMediaIndexDbStore` V3 新增 `local_lyric_match`，按 LOCAL 原始引用保存主词、翻译、音译和候选来源，手动记录优先于旧本地歌词索引、文件及缓存；不再自动按关键词匹配酷狗歌词。清普通歌词缓存不删除手动记录，解除匹配不删除原文件或旧缓存。
- `LocalLyricMatchRepository` 在数据库写入成功后发布按歌曲身份区分的变更版本，`PlayerActivity` 与 `StatusBarLyricOverlayController` 同曲重读歌词，不 Seek、不重新取链。未改变播放器及歌词渲染算法。
- 在线歌曲在播放页更多操作中复用匹配歌词 Sheet，无词时也可从歌词页进入。手动匹配按原音源和歌曲 ID 保存在本机，优先用于主播放器、状态栏和蓝牙歌词。恢复原歌词仅删除对应手动记录并同曲重读，本地文件匹配的列表、统计及自动批处理仅处理 `LOCAL` 记录。

## 本地音乐与目录扫描（2026-12-05）

- `LocalMusicActivity` 使用固定顶栏和独立羽化列表。默认进入「本地」的「全部」，按默认顺序从 SQLite 取首批 30 首，滚近列表末尾追加 30 首。曲库总数独立查询，分组快照在首次进入歌手、专辑或文件夹时生成。搜索和指定排序在后台计算全库结果后分页渲染，播放全部和编辑仍按完整结果处理。KG/WY 使用空数据界面与「编辑列表」占位，已下载管理从缓存页进入 `DownloadManagementActivity`。
- `LocalMusicScanActivity` 与 `LocalMusicScanViewModel` 复用同一个扫描及导入确认页。媒体库扫描单独申请系统音频读取权限，拒绝后可切换为文件夹扫描。`LocalMusicTreeScanner` 从系统目录选择器取得持久 SAF 读授权，按实际文档树递归扫描。直接导入文件夹保留短音频。扫描结果支持取消、搜索、全选和反选。只有确认导入才写库。
- `pm_local_music.db` V20 增量持久化真实 SAF 父目录、授权、歌曲关系、目录排除项和音质缓存。导入按文档身份和可验证的物理身份去重，保留既有歌曲播放 ID。文件夹刷新只读取对应目录的直接子项，权限失败或扫描不完整时保留已入库数据。移除只更新本地库，原音频、歌词和既有授权仍可访问。
- `LocalLyricFileAccess` 按实际父目录读取同名歌词，保留手动匹词优先。歌曲行标签前置，展示 `L`、已验证音质和蓝色「词」。封面按可见行读取，音质和歌词状态在后台分批补齐。

## 本地页面个人云盘（2026-12-06）

- `LocalMusicActivity` 的「云盘」一级 Tab 接入 KG / WY 个人云盘（不经过 `server`，复用 `MusicCookieManager` / `CookieSessionHttp` 与流式 POST 封装直连 `kgBaseUrl` / `wyBaseUrl`）。
- 未登录态展示双主题 Lottie 动画（`PmStateKind.CLOUD_KG_UNAUTH` / `CLOUD_WY_UNAUTH`）、「登录后可管理网盘」文案及平台配色无框药丸「去登录」按钮（KG 蓝 / WY 红），登录成功或切号自动刷新。
- 已登录态采用每页 30 首分页加载与下拉刷新；无框直铺容量区（`CloudCapacityRingView` + 歌曲总数 + 容量 + 实心蓝「上传」胶囊）随列表滚走，下方播放全部/搜索/排序/多选工具栏吸顶并联动 `PmFeatheredGlassView` 清透磨砂与底部羽化；列表展示 `KC` / `YC` 标签及可靠扩展名音质标签（不显示「词」标，不误判 KG `bitrate=4` 或 WY `bitrate=999000` 为无损）。
- 支持直连取链播放（`PlayUrlGetter` / `MediaItemFactory` / `PlayerEngine` 按 `SongInfo.isPersonalCloud` 隔离路由）、单曲更多菜单全操作及删除、以及内置同 Activity 右推入/滑出「上传列表」与「批量管理/本地选择上传」子页（`PersonalCloudUploadManager` 串行队列 + `LocalCloudUploadQueueController` + `LocalCloudBatchController`）。

## 多音源歌曲分享与一起听（2026-12-01）

- `MusicSourceRuntime.canShareSong()` 以已实现在线音源、有效 ID、整体启用及在线模式判断单曲分享，不再依赖 SHARE 或试运行标记；歌单分享继续沿用原规则。`ShareRepository` 同样校验源，空歌名/歌手采用中文占位。Spotify 尚无取链实现，不纳入。
- `ListenTogetherModels` 支持 14 个在线源（含 cloud 和 KL），按 canonical source 恢复房间歌曲。扩展字段按协议白名单传递，房间和队列各设备独立取链。与 Server 和 Pisa Music桌面端同步升级。
- 音质仅下载标签仅次级色文字居中。

## 投稿人身份与三方账号投稿（2026-12-06）

- `PublicUser.isContributor` 仅作为纯投稿人身份展示（不授予或修改 VIP 权限、音质及配额）；`MineRefreshedFragment`、`MineFragment` 与 `FavoritesSyncSettingsActivity` 在有效状态旁展示「投稿人」徽章。
- `ThirdPartyAccountsActivity` 与 `MusicCredentialContributionRepository` 接入 `/api/music-credentials/precheck` 预查、UUID 幂等键投稿、撤回及 `mine` 列表；账号卡片展示轻量投稿状态，我的投稿弹窗支持查看近期奖励明细。

- 网关签名拦截器与 CookieRequest 统一使用 HTTP 请求头 `res-dec: 1`，签名前移除 URL 中的同名协议参数，防止 Python 原生接口严格参数校验返回 422。

## 独立日志数据库与全链路诊断（PM Logger V1，2026-12-07）

- 新增独立 SQLite 数据库 `pm_logs.db`（`logging/db/LogDbOpenHelper.kt` V1，WAL + `foreign_keys=ON`）与统一异步批写引擎（`logging/PmLogger.kt` + `LogDispatcher.kt` 2048 有界队列 / 256 高优保留 / 50 条或 1s 批写），严格 best-effort 不阻塞主线程与音视频回调；崩溃通过 `CrashSpool` 原子落盘并在下次启动幂等导入。
- 既有四张诊断表（`playback_fault_logs`、`playback_fault_state`、`playback_diagnostic_events`、`playback_source_traces`）由 `LegacyLogMigrator` 在后台按主键分批幂等迁移至 `pm_logs.db` 并保持原 DTO 与接口兼容，业务主库旧表本版本保留只读（下个独立版本再删表）。`backup_rules.xml` 与 `data_extraction_rules.xml` 已排除日志库与应急目录。
- 隐私与访客边界：`LogSanitizer` / `LogFieldPolicy` 强制脱敏凭据、签名、搜索原词、本地路径与非法 JSON，不保存未经脱敏的正文；未登录访客仅本地采集查看、导出与清理，严禁自动或手动上报；已登录事件按本地不透明 `account_scope` 隔离，切号/登出立即取消未发批次并清空自动上报未来窗口。
- 全链路埋点覆盖搜索（`SearchActivity`/`SearchViewModel`/`SongSearchRepository`/`KgRepository`/`KugouCookieRepository`，不记原词）、全量 OkHttp 客户端（`NetworkLogInterceptor` 含 `FeedbackActivity` 独立 client，自动跳过 `/api/client-logs`、`/api/fault-reports`、`/api/playback-source-traces` 防递归）、下载与播放链路。
- 入口整合在「设置 → 日志与诊断」与独立 `LogCenterActivity`（按 `SettingsPrefs.LayoutMode` 双轨路由经典与方案 A 无框直铺焕新布局 `activity_log_center_refreshed.xml` / `item_log_entry_refreshed.xml`，Keyset 分页、分类/等级/Trace 筛选、基于 `PmSheetLayout` 固定底栏的 `LogDetailBottomSheet` 链路详情、单链路上报、SAF ZIP 导出与分类清理）；`FeedbackActivity` 新增默认关闭的「附带近期脱敏诊断日志」开关，仅关联脱敏批次 `batchId` 且失败不阻塞反馈提交。
- `BootstrapConfigData.loggingPolicy` 随启动配置持久化至 `BootstrapRuntimePrefs` 并映射到 `ConfigManager.RuntimeBootstrapState`，由 `App.kt` 订阅并原子更新 `LogPolicyStore`（强制钳制编译期硬上限、正式包禁止持久 DEBUG），同步驱动 `LogUploadScheduler`（WorkManager 周期 + 15s 防抖错误触发，严格校验过期时间、未来事件窗口与 UTC 每日条数/流量预算）。事件字典见 `../docs/2026-12-07/PM日志事件字典V1.md`。


### PM Logger V2（2026-12-11）

- 网络诊断统一使用 HttpFailureDetails、NetworkLogInterceptor 和 DiagnosticClient；失败才保存有界脱敏详情，成功只存摘要。公开 API 允许结构化技术字段，私有接口及媒体禁止保存正文。保留 res-dec: 1，不修改签名协议。系统持久诊断位于 AES 外层，现有日志上报策略与 8 KiB 限额不变。
- 业务协程使用 diagnosticScope 或 withPlaybackDiagnosticScope；OkHttp Call 创建时固定账号、TraceId、独立 SpanId 和 parentSpanId，禁止普通 ThreadLocal 或全局可变 Trace 跨协程。独立执行器必须传不可变 LogTraceTag；公共请求缓存的合并请求只归属实际发起者。
- LogDetailBottomSheet 支持复制当前 JSON/完整 Trace JSON 数组和 Trace ID，时间线点击切换，复制不关闭，Android 13+ 不重复弹提示。
- P0/P1 已合并：MediaItemFactory 准备媒体项建立诊断根链路，PlaybackSourceResolver 的独立协程继承不可变 Trace 上下文，OriginUrlRegistry 在业务层捕获诊断 Tag，RefreshingOriginDataSource 使用该 Tag 关联真实 CDN 请求和源站地址刷新；缓存读取回调使用显式 Tag，切号后不复用旧账号 Trace。五个 media_cache_* 事件仍由物理缓存模块触发。

### 播放队列历史与排序
- 统一使用 QueuePanelController；主队列与插播队列分别排序，拖拽提交时校验 queueRevision，主队列通过 Media3 moveMediaItem 保留播放状态。
- QueueHistoryRepository 独立 SQLite 保存最多 100 个本地队列快照；切换或清空前捕获旧队列，成功后归档；恢复按歌曲身份、进度和插播顺序还原。一起听期间禁止本地排序及历史恢复，房间队列不归档。

- 萤火计划独立原生页面 CredentialContributionLoginActivity（三栏贡献榜、我的、明细）；授权先明确同意用途，扫码、相册保存及可选短信登录使用 Server 专用会话，禁止访问本机三方 Cookie、保存登录二维码到普通图片缓存或记录授权接口日志。三方账号不再提供投稿按钮/邀请。

## 设置中心焕新（2026-12-07）

- SettingsActivity、SubSettingsActivity 与缓存/同步/导入导出/歌词颜色/状态栏歌词页面按 SettingsPrefs.LayoutMode 双轨加载原经典 XML 和独立 *_refreshed.xml；布局切换后原业务配置、入口、权限检查、数据与播放行为保持不变。设置首页焕新为共享页内搜索、账号信息、无独立底色的全宽分组，顶栏按「我的」三层磨砂叠加与滚动策略；二级页共享 SubSettingsItem 与 SubSettingsAdapter，SettingsSectionGrouping 对经典与焕新统一展示功能分组，未知设置项原样保留。复杂页使用现有通栏控件、灰底说明及与首页统一的三层磨砂顶栏。
- 设置搜索仅本地，SettingsSearchIndex 维护真实标题、稳定 item ID、路径及深层 View ID；新增或删除设置项时同步索引和可见性条件。音源质量/下载能力及 Debug 专属入口分别过滤。搜索只导航和高亮，不触发开关、清理或其他副作用。
- SettingsHeaderController 复用 PmTopAmbientBackdropView、PmFeatheredGlassView 和现有 Insets 扩展，支持实时外观设置；SettingsBandController 复用同一 SettingsHeaderController；SettingsTargetPulse 采用 overlay 高亮避免覆盖控件背景。状态栏歌词采用原生经典/焕新布局与共享控件，不再使用 H5 或 JSBridge。
- 焕新设置所有层使用 pm_glass_fallback_surface，与氛围渐变终点一致；首次布局前预留顶栏空间，RecyclerView 短列表保持透明顶栏，实际滚动以首条装饰边界为准。

- 手动检查更新统一使用 ManualUpdateChecker（设置、pm:// check_update），复用全屏 PmLoadingDialog、SplashActionBottomSheet.showUpdate 与 AppUpdateInstaller；进程内单飞、120s 冷却使用单调时钟，冷却期不请求直接 Message「已是最新版本」。删除独立检查更新 Activity 与 HTML，启动自动检查不受影响。

## DSP V2 音效核心（2026-12-07，MVP 代码已接入，待真机验收）

- 音效以 AudioEffectsManager 的不可变 DspSnapshot 为唯一运行配置；V1 与自定义预设迁移至 V2，旧数据保留，未知版本不覆盖；变更合并延时写入，A/B 旁路不持久化。
- PlayerEngine 常驻 AudioEffectsRenderersFactory / DspAudioSink，每个 Sink 独立 PisaDspAudioProcessor；PCM16 Mono/Stereo 处理，其他声道旁路，禁用浮点输出、offload、压缩 passthrough 和 tunneling；OFF/A/B 稳态逐字节透传，不因音效参数重建播放器。真实渲染异常沿既有原生 Renderer 降级，不重新启用系统 EQ/BassBoost。
- DspEngine 两条预分配路径，增益/平衡 20ms 平滑、滤波器等拓扑 30ms 交叉淡化；PEQ、音色、空间、增益、限幅统一软件处理，不增加 PCM 帧数。ReverbStage 独立实现阻尼反馈延迟与全通扩散，六种环境、干湿比、预延迟、阻尼可调；混响在限幅前运行，seek/flush 清尾音，切换配置沿用双路径淡化（不保留完整旧混响尾音）。
- Media3 1.11.1 源码核查：onProcessedStreamChange → handleDiscontinuity → drainToEndOfStream → AudioProcessingPipeline.flush，Processor.onFlush 清历史；已测试 Processor drain/flush，不等于实际 gapless 设备验收。
- 音效页保留原 UI，使用 DspAdvancedControls 分页面板（A/B、PEQ A/B/C 存档、音色、空间、输出、环境混响及实际运行状态）；新增清透 HiFi、耳机自然声场、音乐大厅、温暖模拟四套独立调校，保留旧预设 ID。MVP 不含频响图、更多目标曲线、高精度输出、车载及节奏遥测。真机格式、听感、切歌/seek、蓝牙/后台、降级恢复和性能 P95 门槛尚未验收；频响/系数重算目前发生在配置切换缓冲边界，后续按实测优化。仅统计 Processor 格式和近期 buffer P50/P95/max 等基础指标，完整降级原因/次数诊断尚待补齐。


## PM 设置中心 V2（2026-12-08）

- 一级入口顺序：个人账号、播放设置、音效设置、状态栏歌词、下载设置、外观设置、播放器设置、数据管理、存储与缓存、日志与诊断、实验室（NFC 音乐贴纸）、问题反馈、公告、检查更新、分享应用、关于我们；开发者调试仅 Debug，设备 ID 固定底部。经典与焕新首页共同消费 SettingsRegistry，搜索由 SettingsSearchIndex 与 SettingsNavigator 负责，保留稳定 item ID 及 View ID。
- 个人资料与账号安全同页分组；播放失败处理保留原业务逻辑；主题归入外观设置，动态背景、封面联动及迷你播放器归入 PlayerSettingsActivity。非气泡水模式不展示色调和高级参数，不清空保存值。
- 音效首页保留总开关、预设、运行状态、A/B；基础调音和 PEQ、音色增强、空间音效、环境混响、输出与保护分别由 AudioEffectModuleActivity 展示，共享 AudioEffectsManager，不重建音频链。普通歌词设置仅保留播放器快捷 Sheet 与 LyricSettingsContentBinder。状态栏歌词使用 StatusBarLyricControls、StatusBarLyricPrefs 与 ColorPickerBottomSheet，保持位置、宽度、五档字号、十套配色、权限及悬浮预览契约，新增独立样式、参数、换行动画与帧率设置；默认样式显示原双色区，其他样式通过参数 Sheet 配色，重置不关闭总开关。
- 数据管理保留收藏同步入口、备份与概览；CacheManagementActivity 提升一级；DiagnosticsSettingsActivity 独立承载日志中心、故障上报与诊断导出。关于我们不再重复提供检查更新。
- 原配置 Key、数据库、服务端协议不变。设置搜索支持模块导航、原生控件及背景/气泡水 Sheet 定位；设备及 DSP 播放连续性仍需真机验收。

## NFC 音乐贴纸 V1（2026-12-08）
- 独立协议 pm://action/nfc/play_song、play_playlist、play_favorites，支持 KG/WY/QQ/KW 在线音源、本机收藏及 KL 单曲。KW 单曲必须含 songname，只走 W（KwRepository）第一页 20 条精确 RID。标签保存稳定标识。
- NFC 中心单曲/歌单选择复用 SearchActivity；搜索结果和详情更多菜单通过统一 Launcher 回到已有 NFC 中心或创建中心，再进入写入页，不维护专用搜索页面。
- nfc/protocol、nfc/playback、nfc/hardware、nfc/ui 负责协议校验、解析、写入校验与 NDEF/AAR 读写；单曲校验强制回源，不取播放链接、不扣次数；未校验时写入前自动校验。读写页前台拦截标签、覆盖确认校验同一标签、写后回读，格式化后可能需要重新贴近验证。`NfcCenterActivity` 焕新模式挂载单层顶部硬件状态卡（`view_nfc_center_header_refreshed.xml`，复用 `ic_nfc_24`），`NfcWriteActivity` 按 `SettingsPrefs.LayoutMode` 双轨路由（经典布局与 `activity_nfc_write_refreshed.xml` 焕新布局，支持 `onResume` 热切换）。
- NfcEntryActivity 仅处理 NDEF_DISCOVERED；MainStartupCoordinator 通过启动强制检查后消费待执行动作；NfcActionCoordinator 去重、取消旧动作、校验账号代次及一起听状态；MusicController 使用现有播放路径和队列提交边界，成功进入 PlayerActivity。冷/热启动、实体标签兼容性与四音源真机实际播放待验收。

### 本地词图（V1）

- 发布开关：根包 `ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH`、`ReleaseFeatures.PERSONAL_CLOUD_UPLOAD` 当前均为 `true`（Debug/Release 一致）；关闭时隐藏相应入口并限制任务执行，保留已有数据、单曲手动匹配及云盘浏览、播放、删除、共享云盘投稿。Yixi 打包版仍默认关闭两项能力，正式发布策略变更须独立确认。
- `localmedia/LocalSourceTag.kt`、`LocalSourceTagResolver.kt` 与 `utils/LocalAudioMetadataReader.kt` 只读识别 `pm-info`；主库 v26 持久化来源、读取状态和文件签名，旧记录惰性补读，不改变 LOCAL 播放 ID 或原音频。文件签名不可靠时不得复用缓存标签。
- `pm_media_index.db` v4 由 `localmedia/LocalMediaMatchSchema.kt` 维护迁移，历史歌词匹配保留为 MANUAL；自动歌词写入事务内禁止覆盖手动记录，读取时校验文件签名。本地原有逐字词优先于自动逐字词，自动逐字词优先于普通词。词图任务表由任务调度及任务中心共同使用。

- 精确歌曲详情统一通过 `network/metadata/ExactSongMetadataRepository.kt`（KG/WY/QQ/KW；KW 复用前20条 RID 过滤）；NFC 保留原 PLAY 能力与快照校验，词图使用 SEARCH 能力，不取链。`localmedia/LocalMediaSourceResolver.kt` 优先标签精确元数据、失败兜底 KG，网络/429 交由任务层退避；`LocalMediaMatcher.kt` 复用 `PlaybackSourceNormalizer`、`PlaybackSourceMatcher` 相似度，词图独立权重、版本与时长约束、同 mix ID 去重及低置信度待确认。

- 词图资源层：`localmedia/LocalMediaLyricFetcher.kt` 复用 `LyricRepository.fetchMatchCandidate`、`validMatch` 和现有歌词版本通知；`LocalMediaResourcePolicy.kt` 区分缺词、逐字词升级和无需处理，自动更新不能降级有效逐字词。`LocalMediaCoverFetcher.kt` 复用 `DownloadCoverFetcher` 的封面候选、Referer、大小及图片校验；严格模式传播网络错误/429，使用无认证 CDN client。`LocalMediaCoverStore.kt` 将图压缩为长边最多500px、WebP最高200KiB的内容寻址私有文件，原子移动后写入 `cover_index`。`LocalMediaCoverRepository.kt` 提供手动/内嵌/自动顺序读取及版本流；旧播放封面索引写入不能覆盖匹配图。提交前校验文件签名及任务代次条件，原始音频只读。

- 批量词图任务层：`LocalMediaMatchTaskStore` 复用 `pm_media_index.db` v4 已建表；创建时以稳定本地 recordId 及播放 key 固化完整任务范围，单曲词/图状态独立，资源索引与成功检查点同事务写入。`LocalMediaMatchCoordinator` 默认3首并发，标签直接取词、缺图精确查询，资源缺失按 KG 匹配兜底，临时网络/429/5xx 统一退避（每项最多2次重试、尊重可取得的 Retry-After），低置信度保存最多5个候选并释放 Worker。`LocalMediaMatchScheduler` 复用标准 CoroutineWorker + Hilt EntryPoint、联网约束、唯一 WorkManager 任务，每段最多6分钟后追加续跑；App 启动恢复可运行任务，暂停/取消通过 generation 阻断旧提交且保留成功资源；人工确认及失败重试在当前活动任务结束后重新入队。文件签名不可确认时保守跳过，不误关联；不新增常驻服务或通知权限。新增 JVM 策略测试和独立 SQLite androidTest（已编译，尚未安装执行）。

- 本地词图 UI：本地页/分组详情三点菜单新增“批量词图/词图任务”，多选操作菜单接入已选记录；范围以 DB 完整快照为准，云盘不显示。配置/人工确认/历史共用 `layout_local_media_match_sheet.xml`（PmSheetLayout + PmBottomSheet）；候选复用多选歌曲行、音源标签和现有歌词解析，预览按需加载，允许 KG 人工重搜、独立确认缺失资源，未选资源跳过。任务中心 `LocalMediaMatchActivity` 使用真实进度、分页/筛选/历史与暂停继续取消重试；确认任务在当前活动任务结束后重新入队。真机 UI 验收待执行。

- 本地词图展示：`LocalMediaCoverRepository` 统一手动图/内嵌图/自动图读取，按本地引用、文件签名、封面版本共享 6MiB LRU（含空图），匹配成功后逐曲失效；`LocalCoverLoader` 订阅对应引用，`LocalCoverViewBinding` 负责普通歌曲行 attach/detach 与生命周期，收藏/歌单歌曲行复用 `SongListItemBinder`，分组及多选复用原加载器。`LocalSongStore` 复用同一 Repository，不修改原文件和 LOCAL 身份。歌词版本沿用 `LocalLyricMatchRepository.versions`，本地页/编辑页“词”标识按有效签名判断，全屏与状态栏沿既有版本重载。迷你播放器按当前曲版本更新，刷新代次屏蔽迟到图；全屏以 displaySong 副本及封面版本刷新 CD/动态色板，同曲不触发切歌动效。`PlayerEngine` 通过 `LocalNotificationArtwork` 仅更新当前匹配 MediaItem 的 MediaMetadata（<=200KiB artworkData），不主动 prepare、seek、重建队列、取链；真实设备的 Media3 无中断及通知显示仍待验证。现有纯文本队列和歌单封面规则不变，避免擅自改布局和覆盖用户自定义歌单封面。资源清理须主动发对应版本通知，不能仅删数据库。

- 本地词图维护：`localmedia/LocalMediaMaintenance.kt` 单独统计匹配歌词 UTF-8 负载字节、引用封面去重文件大小、孤儿/临时文件和任务记录；存储与缓存经典/新版复用既有分类卡片及选择/确认组件。普通歌词缓存不删除匹配资源。自动清理仅删除 TAG/SEARCH，保留 MANUAL、原始音频和外挂词；活动任务（含暂停）必须结束或取消后才能执行，事务内再次检查。图片发布至映射提交和孤儿回收共用 `LocalMediaCoverStore` publication lock，先锁后 SQLite，禁止反向锁序；仅遍历模块拥有的合法哈希文件与临时文件，不跟随符号链接，保留所有仍被引用的共享文件。启动时回收超过24小时的孤儿，手动回收无宽限期。清理发对应歌词/封面版本通知；历史保留当时状态，重试时重新检查被清除的资源。历史清理保留活动及待确认任务，不删已存词图。日志复用 SOURCE_MATCH，记录任务状态/耗时/错误码，不记录原始路径、歌词、Cookie、上游链接或异常正文。统计是资源逻辑字节，不含 SQLite 页/WAL 开销，不保证等量物理空间即时释放。Android 清理专项测试已编译，待设备执行。

- V1 收尾：任务创建时读取实际文件签名作为范围快照，资源索引、成功检查点及匹配摘要在同一媒体库事务提交；设置搜索接入本地词图入口，普通歌词缓存统计按 UTF-8 字节计算并计入逐字索引。新增主库 v25→v26、媒体库 v3→v4 独立迁移 fixture 测试。详细功能与限制见 pm/docs/local-media-match-v1.md。

## 播放器变速变调 V1（2026-12-08）
- 全屏播放/暂停长按和九宫格「变速变调」统一打开 PlaybackTuningSheet（PmBottomSheet、PmSwitch、PmSpeedScaleView、SeekBar），拖动仅预览，松手提交，取消手势不保存；中间刻度独立复位。速度 0.5–1.5x/0.1，音高 -5–+5 半音/1。
- player/tuning/PlaybackTuningController 由 PlayerEngine 持有，SettingsPrefs 全局原子保存 enabled、speedStep、pitchSemitones；关开关、一起听均用正常参数旁路，保留原始配置；房间退出恢复，外部 MediaSession 不授予变速命令。Media3 PlaybackParameters 原生软件 Sonic 在 DSP 后工作，不新增处理器/依赖、主动 seek/prepare 或重建；播放器重建时重应用。PlaybackClock 使用实际速度校准，歌词与进度保持媒体时间。设备音质、房间与 DSP 组合及 UI 需真机验收。


## 音频分析 V1

- 音频分析位于 `audioanalysis/`，与 `audioeffect/` 平级；通过 DSP V2 的 `DspAudioSink` 旁路获取 DSP 前 PCM，不改变原始音频字节、ByteBuffer 的消费语义或播放流程。仅在有效消费者存在时采样，分析线程不可阻塞播放器。
- `PcmAudioTap` 按底层实际消费范围采样，支持跨帧重试，保留 PTS、格式和流代次；`PcmRingBuffer` 为固定容量 SPSC，溢出报告序号断点；旧 Sink 与新 Sink 隔离。原生渲染器回退禁用分析。
- 频谱使用 JTransforms 3.2（含 JLargeArrays 1.7），BeatSense 节奏核心按 MIT 许可适配；版权声明位于 `app/src/main/assets/licenses/`。分析用重采样不改变播放音质；双声道功率聚合不因反相消失；支持单/双声道 PCM8/16/24/32 和 Float32，不支持格式安全降级。
- 三档配置、只读 `AudioAnalysisFrame`、`AudioAnalysisManager` 订阅和媒体时钟对齐为统一契约。切歌、Seek、暂停、时钟过期使旧帧失效；FFT 与节奏功能分别安全降级。诊断页入口为设置/实验室/音频分析，保留 NFC，复用经典/焕新设置规范；页面不可见或锁屏释放订阅，严禁无消费者时后台 FFT。
- `audioanalysis/reactive/` 提供 V1 主题联动数据源、白名单绑定和生命周期订阅协议；本期不修改现有主题渲染器或执行主题任意代码。详细契约、测试命令及验证边界见 `pm/docs/player/audio-analysis-v1.md`。

## 播放器主题 V1.1

- 新初始化的 player.theme.profile 默认 REFRESHED / winter-snow；旧动态歌词背景仍保留在 classic.background，已有 Profile 不覆盖，损坏配置安全回退经典。播放器主题独立于全局布局模式。
- 经典、黑胶封面点击共用 PlayerThemeQuickSheet；简略歌词及左右滑动继续进入歌词页。快捷面板展示内置、三个经典背景、已安装兼容主题、自定义主题，点击即保存并保持面板；更多关闭后进入 PlayerThemeActivity。
- 主题预览由 ThemeThumbnailResolver / ThemeThumbnailBinder 统一加载静态截图，支持 thumbnailAsset、约定 assets/preview.webp 及可选 thumbnailUrl，缺失或失败回退 Canvas。气泡水暂用冬雪截图，默认 classic-disc，水环资源仍可供自定义黑胶使用。
- SongCoverRequestBinder 使用独立 Coil 请求和显式尺寸（256–1024px），不依赖隐藏经典舞台的测量；保留候选回退、generation、禁止硬件位图、显示层 crossfade。舞台共享最终 Drawable，不重复请求封面。

## 播放器主题中心 V1.2

- 焕新/经典/自定义一级面板继续复用 PmAnimatedTextTabs + ViewPager2 + PmRetainedViewPagerAdapter；自定义工坊 V2 按实测可用宽高（含系统 Insets、联动条、底栏）自适应：紧凑窗口使用预览两侧七入口（左背景/封面/粒子/图标，右按钮/进度条/性能），高度足够时预览顶对齐且保留相近尺寸，同一批入口移至预览与立即使用之间按 5+2 两行展示；底部始终仅立即使用。分类设置统一 ThemeEditorOptionsSheet（PmBottomSheet + PmSheetLayout），关闭保留草稿，立即使用一次性保存主题及全局性能。星球 12 形态复用真实渲染，图标/底壳着色独立；旧主题光晕默认 1.0，星空配色未声明则兼容旧值。
- 进入创建/编辑工坊时底部当前使用条只按实际高度 translationY 下滑，退回上滑，无 alpha 动画；隐藏态阻断点击与无障碍焦点，配置流更新不得恢复显隐。焕新主题馆与自定义海报点击统一 ThemePreviewSheet，复用 PmBottomSheet、PmSheetLayout、ThemeLivePreviewCanvasView，模拟预览与真实播放隔离，按钮固定底部，退出及宿主后台暂停/释放对应渲染。自定义更多仍提供直接编辑、使用、重命名、复制、删除。主题存储、渲染器、快捷面板和远程包契约不变。
- 黑胶舞台盘心由 VinylCenterHoleRenderer 复用经典 CD 的 6.5% 孔径半径、20.5% 内圈半径与 #78000000 色值；独立碟盘图层挖孔（包含投影），不清除背景或唱臂。实时预览及 Canvas 海报共用，经典方封和静态截图不变。

## 播放器在线主题包 V2
- ThemeCatalogCodec 支持统一响应和旧裸目录，非法目录不覆盖缓存；查询 catalogProtocol=2，同时校验 App/引擎版本、ZIP 长度、SHA-256 与声明版本。已安装主题不因下架或回滚强制卸载/降级。自定义更多菜单导出 ZIP，使用 SAF 保存、手动指定 ID 和版本，打包引用资源与静态预览，不输出本机路径。


## 萤火计划音源凭证刷新（2026-12-10）
- Server 确认可用后安排托管凭证任务。授权结果可选 refreshScheduled，「我的」读取账号可选 refresh_next_run_at 并区分已失效和已停用。旧 Server 仍显示复检信息。客户端只接收状态和时间。

## 萤火计划奖励记录（2026-12-08）
- 萤火计划「明细」Tab 查看已发放奖励；MusicCredentialContributionRepository.rewards 调用 /api/music-credentials/rewards/history，offset/limit=20，校验账号世代，不将旧 /mine 的奖励草稿当作已发放记录。

## 歌手模块约束（2026-12-09）
- `network/artist` 仅经已有 KG/WY/QQ 普通全量转发读取公开数据；不使用托管凭据、不修改 music-service 白名单。歌手身份为 source + 真实 ID/MID，旧快照按详情/精确名称解析。公开请求复用 RequestCacheManager。
- `favorite_artists` 隶属 pm_local_music.db V27，以 account_id/source/artist_id 隔离，纯本地、不进入同步 outbox。歌手/专辑分开建模，播放队列按会话和版本分页补全，页内搜索只筛选已加载数据、不触发回源。

## KG/WY 客户端原生协议 V1
- 批量词图及个人云盘（列表、容量、取链、上传、下载、删除）仅直连官方音源，使用用户自己的会话；普通歌曲搜索直连优先，可按既有逻辑远程兜底。其他播放、下载取链及权益流程保持原样。
- 不将 Cookie、授权签名、临时 URL 等写入公开日志或测试夹具；账号切换后中止旧会话操作，写请求不自动重试。协议参考 kg-wy-service/upstream，保留上游 MIT 许可。
- 原生层位于 `network/nativeapi`，复用 OkHttp、JCA 与公共请求缓存；个人云盘文件通过 SAF 单首保存。

- 普通下载单日硬上限遵循[跨端配额契约](../agents/CROSS_MODULE.md#歌曲下载统计与配额)，`SongDownloadQuotaDialog` 复用原弹窗；取链 409 独立原因命中后暂停当前及尚未开始的队列任务，已取得链接的传输不受影响。

- 萤火计划 V2 贡献榜优先 `/api/music-credentials/v2/leaderboard`（仅 404 回退 V1），数量、显示开关、脱敏字段及差距由 Server 控制；不在客户端推算其他人隐藏次数或恢复匿名头像。规则和授权说明分离，提交授权前重读版本并要求重新确认变化的正文。

- 设备凭证存入不可备份的 pm_device_identity，安装实例以 noBackupFilesDir 标记校验；不迁移 splash_prefs 中旧凭证，不影响协议同意状态。上报安装实例 UUID、首次安装与最近更新时间，不作为硬件唯一身份。

- 下载配额 V2：配额快照可选 `deviceQuota` 展示设备共享周期余量及单日硬上限，动态跟随当前有效档位（或后台固定设备配置），不因切换账号清空；普通次数取账号及设备余量最小值，永久次数只受余额和单日硬上限，服务端取链权威裁决。旧 Server 省略该字段时兼容原界面。

- 设备实例 V2：DeviceIdentityKey 用 Android Keystore P-256；DeviceInfoCollector 上报公钥及安装 UUID，ConfigManager 对挑战签名并二次请求，401 复用单飞凭证刷新。协议见 [设备实例 V2](../server/apidoc/device/deviceInstanceV2.md)。

## 原生签到记录与永久额外配额（2026-12-10）

- `DiscoverCheckinSubFragment` 永久额外配额入口打开 `ExtraQuotaHistorySheet`，复用 `bottom_sheet_checkin_history.xml` / `item_checkin_history_row.xml`，独立读取当前账号配额快照，显示来源、北京时间、正负变动及变动后余额，20 条分页、滚动/点击加载、空态与重试；`SongDownloadQuotaRepository` 通过 `DeviceBoundSystemRequest` 查询现有 `GET /api/song-downloads/extra-logs`，仅登录账号，按账号 ID/代次隔离，退出或切换账号关闭流水，不持久化记录。签到记录取消全部/VIP/下载三态筛选，保留汇总与奖励胶囊；日历日期水平居中，已签勾缩小并放到奖励文字后方，七列等宽避免窄屏越界。

## 原生兑换码中心 V1（2026-12-10）

- `RedemptionCodeBottomSheet` / `RedemptionRepository` 使用现有系统加密接口及账号身份校验；兑换码 trim/大写，防重复提交，401 单次刷新重试，成功后刷新账号权益，配额由原有业务按需查询，不为无配额展示的兑换 Sheet 单独拉取。游客登录回流保留输入，不自动消耗兑换码。
- 兑换入口统一打开原生 Sheet；输入框内粘贴/清空，兑换按钮下说明及记录；不展示账号摘要和配额。说明独立复用公告长文本 Sheet，兑换记录复用签到记录容器与分页布局（左奖励类型/脱敏码、右奖励/时间，账号变更关闭并丢弃旧响应）；规则 HTML 仅转为文本，不执行脚本；加载态复用品牌动画。配额弹窗、个人资料及 `open_page?page=redemption` 为原生入口。

## 权限管理与顶部通知卡片 V1（2026-12-10）
- Debug 包开发者调试提供独立模拟预览，复用生产 Banner API；不调用权限申请或真实消息接口。
- 权限统一使用 `permission/PermissionRegistry` / `PmPermissionManager` 查询，`PermissionRequestController` 串行申请；首次引导只申请通知、音乐访问，全文件访问、相机、附近设备（车载蓝牙歌词）、悬浮窗、安装更新等按需由用户主动申请。照片选择器不扩大图库授权；已授权项只读，不在 App 内主动撤销。
- `FirstLaunchPermissionCoordinator` 在启动阻塞检查和通知流程结束且 Main RESUMED、有窗口焦点后推进。V1 不可备份 AtomicFile 仅记录引导尝试和关闭，不记录真实授权。旧版升级缺少权限亦引导一次；拒绝不阻断在线播放或重复弹系统框，全部满足自动收起，上滑可永久关闭本轮引导。
- 顶部通知统一使用 `ui/banner/PmNotificationBanner`（Activity 内按需挂载，与 PmMessage 互不替代）。16dp 无边框独立磨砂复用 PmFeatheredGlassView.NONE，卡片外触摸透传，队列去重、优先级与常驻挂起恢复，按前台可见时间计时；宿主销毁清理。不得为 App 内通知申请系统悬浮窗或新建后台服务。未来 App 消息复用 BannerSpec，业务已读状态不由卡片关闭事件自动变更。详见 [实施记录](docs/2026-12-10-pm-permission-banner-v1-plan.md)。
## 车载蓝牙歌词 V1（2026-12-10）
- 设置 → 歌词设置 → 车载蓝牙歌词；默认关闭。bluetoothlyric/ 独立负责指定设备/自动/手动激活、A2DP 路由、时间轴、限频及配置，MusicService 生命周期管理；不新增服务、不依赖状态栏歌词。
- PlayerEngine 仅在现有 PlaybackIntentForwardingPlayer 外包装 BluetoothLyricSessionPlayer，使用原 Timeline、Tracks 和当前元数据进行 Session 视图覆盖，禁止为歌词修改真实 MediaItem、缓存键、播放队列或重建 Session。切歌、失去明确蓝牙路由、关闭时恢复原始元数据；旧系统不能确认路由则保守停止。
- 设备 ID 仅本机保存，排除 Android 备份和迁移，不记录 MAC 或每句歌词。普通行更新默认 500ms 限频、边界调度；LRC 不猜测间奏。诊断明确仅确认媒体会话输出，实际车机必须手工验收。见 [实施计划](docs/player/2026-12-10-bluetooth-lyric-v1-plan.md)。

## 发现页原生 FAQ V2（2026-12-11）

- `DiscoverNativeFragment` 使用「发现 / 签到 / FAQ」三页。常见问题摘要的「全部」打开 FAQ Tab，带 `sourceFaqId` 的摘要直接打开原生详情。
- `ui/discover/qa/` 提供搜索、详情、提问与本人历史，详情 Sheet 展示答案、评论和楼中楼，输入栏固定在底部。行内 `ActionBinding` 走已有分发器，兑换码 Sheet 关闭后恢复问答。
- `network/qa/` 复用系统加密请求与账号会话。内容、评论权限及分页契约见 [FAQ V2](../server/apidoc/faq/overview.md#原生问答接口)。

## 播放物理缓存优先 V2（2026-12-11）
- `MediaItemFactory` 通过 `PlaybackCacheFirstSelector` 在换源/取链前检查原源当前音质完整物理缓存，再检查同源实际音质与允许的历史换源映射；仅自动音质允许查询旧版同源音质目录，不以试听缓存替代整曲。`PlayerEngine` 激活已准备的队列媒体项时仅做本地缓存复核，未命中保留当前有效 MediaItem。强制原源、一起听、排除候选、音质授权、路由指纹及音源能力继续生效。完整性由 Media3 Span 实时复核，部分/丢失缓存不作为完整命中。
- 本地库 v29 新增 `playback_cache_aliases`，保存请求缓存键和实际物理键，不保存 URL，不依赖换源匹配 TTL；每个请求键最多 32 条历史映射，物理目录删除触发映射清理。旧索引不搬迁、不删除；无法还原的历史换源映射仍沿用现有匹配缓存及正常网络回退。路由变化不绕过原资源身份校验。
- `CacheManagementActivity` 歌曲缓存新增查看入口，`PlaybackCacheSongsActivity` 原生列表支持本地分页、歌曲/歌手/专辑/音源/ID 搜索、完整/部分筛选、详情及缓存键复制；以 Media3 快照复核状态和字节数，不读取源站 URL，不请求封面/元数据网络接口。诊断通过 `PlaybackCacheDiagnostics` 记录 `media_cache_hit`、`media_cache_miss`、`media_cache_alias_hit`、`media_cache_range_hit`、`media_cache_invalid`；分片事件由 Media3 实际读取回调产生，保留音源、音质、缓存键摘要和实际读取字节。

- 2026-12-12：KG 搜索联想仅走 NativeMusicClient /v2/getSearchTip（searchtip.kugou.com 路由），使用匿名原生签名与独立公共缓存命名空间 kg|native-v1|suggest；失败不回退网关，普通歌曲搜索策略不变。

- 音乐接口路由由 MusicApiRoutePolicy 统一选择。启动和推荐首页手动刷新时更新代理模式及版本，账户与下载权限刷新保留当前模式。搜索、联想词、热词、评论、歌词及音质查询只读本地路由快照。缓存按路由代次隔离并拒收迟到结果。

- KG 搜索热词：NativeMusicClient.hotSearchKg /api/v3/search/hot_tab，KgRepository.getHotSongs 统一服务搜索页与发现页；正常仅官方匿名直连，应急代理恢复旧路径，HOT_SEARCH 缓存按模式版本隔离。

- 萤火计划授权、投稿列表和奖励明细支持 KL，复用 Server 授权能力和既有彩色音源标签；不在本机保存投稿凭据。
- 2026-12-13 公共 KG/KL 原生协议与萤火本地登录 V1：`network/nativeapi/auth/` 与 `network/nativeapi/kg/` 抽取 KG（`1005/20489`）与 KL（`3116/11440`）无状态直连登录、多账号短信（`34175`）与 V3 设备注册能力，供概念会员与萤火共同复用；`network/credentialcontribution/` 新增 `LocalContributionLoginEngine`、`RemoteContributionLoginEngine`、`ContributionSubmitRepository`（独立脱敏加密通道）；`ContributionAuthBottomSheet` 每次打开默认本地模式（仅 KG/KL 可选，WY/QQ 置灰提示切换远程），遇多账号短信时弹出 `ContributionSmsAccountPickerSheet` 选择账号。

- 2026-12-13 客户端音源直连 V3：
  - `MusicApiRoutePolicy` 扩展 `MusicApiRouteDecision`，分离音源身份与 `protocolSource`：KL 评论/歌词/热词/联想词复用 `kg` 协议，KL 搜索与下载音质保持 `kg-lite` 独立协议与缓存命名空间；`MusicSourceRuntime` 解耦 `KGL` 的 `SEARCH`/`LYRICS`/`QUALITY` 与 `kgLiteServiceBaseUrl` 强绑定。
  - `network/nativeapi/qq/` 新增 `QqNativeCrypto`（含 `zzc` 签名与 QRC 自定义 3DES-ECB + Zlib 解密）、`QqDeviceSessionStore` 与 `QqNativeClient`，接入 QQ 搜索、详情、评论/楼中楼、逐字 QRC 歌词与下载音质直连，并接入 KL 官方搜索直连；`SongCommentsActivity` 开放 `KGL` 评论入口。
  - `LyricRepository` 与 `DownloadLyricResolver` 统一播放/下载/手动匹配歌词入口；`SongDownloadQualityRepository` 对 `KG`/`KGL`/`WY`/`QQ` 接入官方动态音质查询直连（`downloadCatalogForDynamicQuery`），其中 KG/KL 调用 `/v2/get_res_privilege/lite` 显式携带 12 档 `qualities` 数组（含 `viper_atmos`、`viper_clear`、`viper_tape`、`viper_hifi`、`dolby`、`multichannel`、`acappella`、`super`），公共缓存命名空间使用 `native-v2|quality-info`；`KGL` 播放 4 态权益查询仍走 Server。
  - `LocalMediaSourceResolver`、`LocalMediaMatcher` 与 `LocalMediaMatchConfirmSheet` 接入 QQ 本地批量词图匹配（仅 KG/WY/QQ，KL 不加入），并修复 `LocalMediaMatcher.rank` 过滤掉 WY 的问题及跨源去重键前缀。

## KLAUTO（原概念会员 V1）

- 本地 KLAUTO（原“概念会员”）凭据按设备和三方 userid 独立存储，不绑定 Pisa Music 登录态，不写明文、日志或通用同步；已有 DFID 与设备字段在刷新中保留，不自动轮换。KLAUTO 与萤火计划完全独立，不接入萤火投稿或服务端同步。
- 扫码登录、短信验证码登录（`ConceptVipSmsLogin`）、Token 续票（`ConceptVipTokenRefresher` + 独立状态库 `ConceptVipRefreshStore`）、V3 设备注册与官方直连领取（`conceptvip/api/ConceptVipCheckinApi.kt`、`conceptvip/checkin/ConceptVipCheckinRunner.kt`）统一采用概念版 `3116/11440` HTTPS 直连协议（不走 Pisa Server），复用账号 `KUGOU_API_MID`、`uuid="-"`、酷狗网关请求头与概念版签名/RSA 公钥：`dfid` 补齐（V3 优先、V1 回退）→ `get_my_info` 验活（支持当日最多 1 次失效自愈续票）→ 听歌上报 → 最多 8 次广告上报（每次成功随机延迟 25～34 秒，`30002` 提前终止）→ `get_union_vip` 决策 → 领一天概念 VIP（`source_id=90139` + `receive_day`）→ 升级超级 VIP → 刷新权益并落库。
- 本地领取历史存放在 `noBackupFilesDir/concept-vip-records.db`（`ConceptVipHistoryStore`），支持从官方 `get_month_vip_record` 按月补缺且过滤未来日期；执行日志按北京时间分天存放在 `noBackupFilesDir/concept-vip-logs/`（`ConceptVipLogArchive`，保留 30 天，无凭据），通过 `ConceptVipRunLock` 与 `ConceptVipLogBus` 实现进程级互斥与实时日志流。
- 后台调度与手动后台执行统一由 `AlarmManager` 精确闹钟（`ConceptVipAlarmScheduler` 支持时间窗口每日随机抽签与固定时刻，抽定时刻持久化、Android 12+ 精确闹钟自动降级）+ `ConceptVipBootReceiver` 开机重排 + `ConceptVipCheckinService`（`dataSync` 前台服务，承接手动点击领取 `startManual` 与定时/启动补领，带 `PARTIAL_WAKE_LOCK`、60 秒等网、进度取消通知、周日/超 6 天自动续票及 `NonCancellable` 续排）+ `ConceptVipStartupCoordinator` 协作；手动领取默认发送系统结果通知（不受自动设置通知开关限制），并由 `ConceptVipBannerDispatcher` 在 App 前台或系统通知未开启时弹出 `PmNotificationBanner` 结果卡片（点击直达 `ConceptVipActivity`）。
- UI 由 `activity/ConceptVipActivity.kt`、`conceptvip/ui/ConceptVipLoginSheet.kt`、`conceptvip/ui/ConceptVipAutoSettingsSheet.kt`、`conceptvip/ui/ConceptVipCalendarSheet.kt` 承载（页面只负责派发指令与订阅 `ConceptVipRunLock` / 带递增序号的 `ConceptVipLogBus.sequencedEvents`，返回首页不取消后台领取，重进自动展开日志并无缝衔接）；当前进度与联调记录见 [概念会员 V1 开发与对接记录](../docs/2026-12-12/概念会员V1开发与对接记录.md)。


### V4 公共查询首批（2026-12-14）
- KG/WY 歌单搜索、分类查询已接入 V4 统一路由（PLAYLIST_SEARCH、PLAYLIST_CATEGORIES），正常模式仅官方，Proxy 模式使用匿名旧代理；路由代次与缓存隔离，不自动回退。其他歌单业务按逐项验证迁移，KW/W/WN 保持原路径。
- 新增公共官方查询必须先保存脱敏的真实接口成功及失败/空结果证据，未验证的能力不提前登记为直连。普通搜索仅明确网络或可恢复 HTTP 错误允许兜底，未知异常不兜底；评论、歌词、下载音质请求返回时核验路由代次。

### V4 公共查询收口（2026-12-14）
- `ExactSongMetadataRepository` 的 KG/KL Hash-only 元数据走 `NativeMusicClient.exactKgHash`：先用 KG 官方 HTTPS Hash 查询确认音频身份，再用官方搜索精确 Hash 补全专辑与 MixSongID；`KgExactHashMapper` 拒绝不匹配或歧义，KL 保留 source、Hash 和 album_id/album_audio_id。Proxy 模式使用既有详情接口，缓存按源与路由代次隔离。
- KG/WY/QQ 公开歌单搜索、分类、推荐、详情/曲目与歌手专辑已按验证子路径接入；QQ 数字专辑 ID 先通过详情核验 MID，再读取曲目。匿名首页 KG 卡片 3/4/5 和 WY 每日公开新歌按路由切换；会员卡片、个人推荐、账号和取链不迁移。KG 每日推荐匿名官方未通过（200103）、WY 匿名相似歌手未通过（301），保留原入口。未发现独立音乐榜单页面，不新增。KW 全部原样。
- 真实接口样本、剩余边界和测试见 V4 实施记录；当前实机与最终 Android 构建待验收。

- V4 收尾：公开歌单 publicOnly 贯穿详情、批量曲目加载与转本地歌单，不持久化为私人歌单属性；KG 歌单广场使用上游 has_next，不按单页条数推断分页结束。

## 原生歌曲评论交互 V1

- 四源评论读取、楼中楼及歌曲 ID 解析固定官方原生直连，KL 匿名读取复用 KG、认证读取使用独立个人概念账号。认证请求跳过公共缓存和普通 HTTP 诊断；拒绝账号世代变化及资源失效前的迟到响应。
- `CommentTextFormatter` 用同一楼层已加载的作者资料按用户 ID 或评论 ID 解析回帖称呼，追加分页时重新解析。楼主判断继续沿用 ID，正文引用中的旧昵称不参与称呼渲染。缺少作者资料时使用结构化目标昵称或「该用户」。
- 楼中楼已加载的回复按点赞数降序展示，同赞保留加载顺序，分页按源端游标继续获取。
- `network/comment/CommentEvidence.kt` 记录同账号、歌曲、根 ID、评论 ID 的直接读取证据，有界且十分钟过期；`CommentWriteCoordinator.kt` 从证据重建写入目标，拒绝 UI 自报归属。发送、回复、删除走 `network/nativeapi/NativeCommentWriteClient.kt`，禁止代理、换源及自动重发；成功或结果未知按歌曲更新持久化缓存世代，KG/KL 共享公开池。
- `SongCommentsActivity` 在 Debug 和 Release 均显示底部输入栏，登录个人账号后支持发表评论、回复及删除本人评论。写入协调层校验账号世代和目标证据，提交中互斥，结果未知要求用户核对后解锁；不因刷新失败重复发送。点赞数仅展示。KG 设备字段兼容 mid/KUGOU_API_MID/kg_mid 与 dfid/kg_dfid，字段冲突时拒绝写入。
- 评论登录复用侧栏「导入歌单」进入的个人三方账号：KG/WY 使用 MusicCookieManager，QQ 使用 QqMusicSessionStore，KL 使用本机 ConceptVipAccountStore；禁止公共凭据。未登录允许匿名阅读，点击评论输入栏或回复入口会引导进入三方账号页。返回后重新加载评论；已知过期的同世代会话不可用于评论写入。
- 侧栏「导入歌单」右侧固定 K / Y / L / Q 四个登录状态标签，复用 SongSourceTagBinder 的 accountStatus 模式（不受音源试用标签影响）。本地已保存且未明确过期的三方会话点亮；KL 以独立个人账号存储非空为准；侧栏打开、回前台与三方状态变化刷新。三方账号页新增 KL 管理入口，不改歌单导入支持范围。

## KL 三方账号与 KLAUTO 双向导入

- KL 三方账号独立使用 noBackupFilesDir/kl-personal-accounts-v1.enc、独立 Android Keystore alias、kl-personal-refresh-state.json；KLAUTO 保留原加密库及状态库。扫码/短信登录、刷新、删除、补绑均只作用当前库。禁止将两库加入通用 Cookie 同步或萤火投稿。
- 三方账号页 KL 入口打开 ConceptVipActivity 的 personal 账号管理模式；KLAUTO 保留领取、日志、日历和调度。两页均可显式从另一库选择账号导入。按 userid 匹配并提示覆盖；来源与目标凭据世代均需匹配，完整复制 Token/DFID/MID/UUID 等凭据，不混用设备字段，保持目标账号的自动设置与历史记录，不自动启用新账号的领取。
- 评论与侧栏 L 登录状态仅使用 KL 三方个人库，已知过期排除；旧 KLAUTO 账号须用户手动导入，不自动迁移。KLAUTO 运行中拒绝导入到 KLAUTO。


### 2026-12-14：V4 个人凭据与账号级设备绑定
- 合入 client-native-comment-write-v1（1dc99c7e），当时评论写入仅供 Debug 联调。
- KG/KL 设备绑定唯一键为 source + upstream userid；同源同账号复用首个有效 DFID/MID/GUID 元组，不同账号及 KG/KL 之间禁止复用 DFID。设备库仅保存设备身份，不保存 Token；并发注册串行/合并。已有两套 KL 账号库先检查旧绑定；历史注册顺序未知时采用首个有效旧绑定。账号冲突拒绝复用。
- PM 三方登录、原生查询、评论、云盘、萤火本地登录投稿及 KLAUTO 接入统一绑定；Yixi 个人账号及 KLAUTO 接入。Yixi 萤火当前仍为 Server 登录模式，其服务器设备注册不属于客户端设备库。
- KG/WY/QQ/KL 原生业务请求复用对应个人登录凭据，不使用投稿池或 KLAUTO 的 Token。KL 通用读取选择稳定的有效个人账号，评论支持显式账号选择。公共请求缓存不依赖登录状态，按现有音源、资源、路由代次与 TTL 规则复用；登录态评论、个人推荐等账号专属数据不进入公共缓存，账号变化由相关业务拒绝旧结果。匿名请求保持原有协议；CDN 不转发个人 Cookie。WY 推荐已登录分支改走原生。
- KG 每日推荐既有匿名 200103 阻塞尚未消除，仍按原边界保留；真实登录态官方验证及双端完整构建待集中验收。新增合成账号隔离与并发复用测试，不使用真实凭据。

- 自定义音源 V1（主业务入口已接入，待验收）：customsource/ 负责注册表、预览确认、musicInfo 严格转换和 Provider 路由；UI 注入 CustomSourceManager 单例，订阅 registry StateFlow，test(id) 仅验证初始化能力；脚本仅在非导出 isolatedProcess Service 执行，网络由安全代理处理，禁止主进程 eval 或直接播放返回 URL。实际播放/下载已接入独立安全媒体传输，真实音源、实际计次及真机验收待完成。PM 脚本下载、单次运行及本地取链总预算统一为 30 秒；脚本显式 HTTP 超时仍遵守其指定值（上限 30 秒）。初始化以有效 LX inited 为准，取得可信结果后取消剩余异步任务，不等待无关更新检查或定时器；网络超时回传 HTTP_TIMEOUT，外部取消保持取消语义。见 ../shared/custom-source/README.md。
- 自定义音源计次：本地脚本播放与下载不计次，仅 Server 代理取链沿用现有成功计次。下载模式独立，默认 builtin；混合批次在 worker 中逐首按设置串行取链，仅 Server 候选进入预检，纯内置批次沿用旧预检。自定义资源身份锁定，保留权限校验，不复用代理缓存/断点，恢复从零下载；不开发自定义下载断点续传，不保留其续传校验器；本地播放暂不写物理缓存。
