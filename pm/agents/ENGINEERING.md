# 工程结构与构建说明

入口见[模块规范](../AGENTS.md)。源码路径沿用模块相对路径或显式仓库路径。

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
- GitHub Actions 的 Android 构建入口为 `.github/workflows/build-android.yml`。通过既有 `PM_RELEASE_*` 环境变量签名，APK 签名和版本校验通过后创建 `android-v<version>` Tag 及草稿 Release。Secrets 与触发方式详见[流水线说明](../../.github/workflows/README.md)。
- Debug 构建：`.\gradlew.bat assembleDebug`
- Release 构建：`.\gradlew.bat assembleRelease`
- Debug（含 Android Studio Run）的原生构建固定使用 CMake 内置联调密钥。Release 原生构建读取 `PM_ENC_V2_PEPPER_HEX`，GitHub Actions 从同名 Secret 注入并在编译前校验格式。
- 安装 Debug：`.\gradlew.bat installDebug`
- 单元测试：`.\gradlew.bat testDebugUnitTest`
- 清理：`.\gradlew.bat clean`
- macOS / Linux 可使用 `./gradlew ...`
- Windows 下 `gradlew.bat` 的 Launcher 和 Daemon 均使用 `D:/Application/Java/JDK17`。Android Studio 的 Gradle JDK 选 `GRADLE_LOCAL_JAVA_HOME`，项目本地 `.gradle/config.properties` 的 `java.home` 也指向该目录。Gradle 设置脚本会校验实际运行的 JDK，避免以其他 JDK 编译。日常构建沿用 Wrapper 与项目 JVM 参数，以复用 Daemon。
- 构建版本以 [Gradle Wrapper](../gradle/wrapper/gradle-wrapper.properties)、[依赖版本表](../gradle/libs.versions.toml)和[应用构建配置](../app/build.gradle.kts)为准。Hilt 聚合走 KSP2。
- 并发和 JVM 参数见 [gradle.properties](../gradle.properties)。日常构建复用 Daemon 和增量输出。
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

- 启动升级、网络异常 Sheet 和错误/协议弹窗禁止点击遮罩、返回或拖动关闭，只能通过按钮执行启动分支；页面销毁仍主动释放。`SplashActivity` 固定使用焕新布局 `activity_splash_refreshed.xml` 与 `RefreshedSplashViewController` 方案 A 防割裂构图（4 套日夜双 Lottie：两段式 0..36f 入场 + 36..144f 循环品牌主动画与 0.8s 书法轨迹手写字标、`SplashAmbientBackdropView` 三层椭圆柔光背景、静谧 Slogan 从左往右揭示、已登录态底部磨砂欢迎胶囊含 5 档时段问候与用户头像、底部无蓝点 `PisaMusic · Simple Pure` 标识行，正常启动设 1.4s 最短展示时长）；Release 下 `ServiceDiscoveryManager` 使用 SWR（优先读取 `ServiceDiscoveryPrefs` 缓存发起启动请求，失败或无缓存再同步拉取与探活，并在成功后后台刷新缓存），在 `SplashActivity.onCreate` 发起唯一 1 次加密 `POST /api/config/startup`（聚合设备上报、配置、更新、协议、公告、专属消息及账号静默刷新），完成后把快照暂存至 `StartupSnapshotStore` 并无延迟立即进入 `MainActivity`，由 `ui/home/MainStartupCoordinator` 优先消费内存快照零等待按需弹窗（快照缺失时自动回退单接口兜底）。遇到设备封禁或服务停用（`-233`）时不弹原生弹窗，立即带横向转场动画跳转全屏无返回按钮的 `ServiceInterceptActivity`（Edge-to-Edge 全屏、按 `insets / density` 注入 `--android-status-bar-height` / `--android-navigation-bar-height` CSS 变量、挂载 `window.AndroidIntercept` JSBridge，系统返回键仅通知 `window.onAndroidBackPressed` 且默认不关闭页面，当前默认加载占位 `https://example.com`）。通用阻塞加载层 `ui/dialog/PmLoadingDialog` 支持主动关闭，默认 15 秒超时并提示「加载超时」。计时和动画随关闭或宿主销毁清理，退出前台暂停动画，业务任务由调用方管理。调用约定见[组件索引](../components.md)。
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

- 侧栏“链接导入”复用 `PlaylistLinkImportDialog`，支持粘贴公开歌单链接或完整分享文案。酷狗、网易沿用 `PlaylistShareLinkParser` 的白名单规则及详情页，其中酷狗 `gcid` 还原分享副本身份。`MusicServicePlaylistLinkParser` 支持 QQ 的 `y.qq.com/n/ryqq/playlist/{id}` 和 `y.qq.com/n3/other/pages/details/playlist.html?id={id}`，只保留唯一正整数 ID。QQ 校验详情身份，按固定页大小载入曲目并打开在线详情。入口支持匿名访问，短链接暂不支持，导入失败保留输入，关闭弹窗取消请求。
- 三方账号管理页的自动刷新周期说明单独占第二行。打开 KG/KL/WY/QQ 登录底部弹窗时，在标题下方以次要小字副标题展示对应平台的限流与登录方式说明（不再弹出轻提示）。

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

## KG/WY 客户端原生协议 V1
- 批量词图及个人云盘（列表、容量、取链、上传、下载、删除）仅直连官方音源，使用用户自己的会话；普通歌曲搜索直连优先，可按既有逻辑远程兜底。其他播放、下载取链及权益流程保持原样。
- 不将 Cookie、授权签名、临时 URL 等写入公开日志或测试夹具；账号切换后中止旧会话操作，写请求不自动重试。协议参考 kg-wy-service/upstream，保留上游 MIT 许可。
- 原生层位于 `network/nativeapi`，复用 OkHttp、JCA 与公共请求缓存；个人云盘文件通过 SAF 单首保存。

- 普通下载单日硬上限遵循[跨端配额契约](../../agents/CROSS_MODULE.md#歌曲下载统计与配额)，`SongDownloadQuotaDialog` 复用原弹窗；取链 409 独立原因命中后暂停当前及尚未开始的队列任务，已取得链接的传输不受影响。

- 萤火计划 V2 贡献榜优先 `/api/music-credentials/v2/leaderboard`（仅 404 回退 V1），数量、显示开关、脱敏字段及差距由 Server 控制；不在客户端推算其他人隐藏次数或恢复匿名头像。规则和授权说明分离，提交授权前重读版本并要求重新确认变化的正文。

- 设备凭证存入不可备份的 pm_device_identity，安装实例以 noBackupFilesDir 标记校验；不迁移 splash_prefs 中旧凭证，不影响协议同意状态。上报安装实例 UUID、首次安装与最近更新时间，不作为硬件唯一身份。

- 下载配额 V2：配额快照可选 `deviceQuota` 展示设备共享周期余量及单日硬上限，动态跟随当前有效档位（或后台固定设备配置），不因切换账号清空；普通次数取账号及设备余量最小值，永久次数只受余额和单日硬上限，服务端取链权威裁决。旧 Server 省略该字段时兼容原界面。

- 设备实例 V2：DeviceIdentityKey 用 Android Keystore P-256；DeviceInfoCollector 上报公钥及安装 UUID，ConfigManager 对挑战签名并二次请求，401 复用单飞凭证刷新。协议见 [设备实例 V2](../../server/apidoc/device/deviceInstanceV2.md)。
