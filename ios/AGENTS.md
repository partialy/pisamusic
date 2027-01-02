# Pisa Music手机端（iOS / iPadOS）维护入口

继承[根规范](../AGENTS.md)。本模块为原生 Swift / SwiftUI 工程，使用同一应用目标支持 iPhone、iPad，最低系统版本为 26.2。当前应用版本为 0.1.0。

## 工程结构

以下路径相对 `ios/PisaMusic/`。

| 目录 | 职责 |
| --- | --- |
| `PisaMusicApp.swift` | 应用入口、全局播放展示状态与外观设置注入 |
| `App/` | 原生四入口 Tab 导航、iPhone 布局预览、窗口级导航状态、类型化路由和二级页面分发 |
| `Core/Models/` | 跨业务共享的曲目、集合和目录数据模型 |
| `Core/Catalog/` | 音乐目录接口、首页多源推荐、`PublicPlaylistRepository` 公共歌单、`CatalogResource` 加载与曲目分页、模拟目录 |
| `Core/LocalMusic/` | 文档目录扫描、文件授权导入、音频元数据、封面及持久化本地索引 |
| `Core/Persistence/` | 类型化偏好、单键观察、SQLite 应用数据库与分表数据访问 |
| `Core/Cache/` | SQLite 媒体缓存索引、文件存储、可配置分类配额及过期淘汰、AVAsset 按需 Range 缓存 |
| `Core/Network/` | 系统 V2 加密与设备身份、启动配置 `BootstrapConfig` / `AppBootstrapStore`、`APIJSONValue` 异构响应、音乐网关与 `NativeMusic/` 官方直连底座 |
| `Core/Search/` | 搜索音源能力、签名请求、元数据映射及远程集合曲目 |
| `Core/Playback/` | 播放服务接口、AVPlayer 原生引擎、统一取链、播放 Session、媒体时钟、共享可观察播放状态、队列顺序与本地历史快照 |
| `Core/Playback/Quality/` | 音源档位及逐曲音质、权限和文件元数据查询 |
| `Core/Lyrics/` | 统一歌词仓库、音源协议适配、逐字/逐行解析和翻译音译对齐 |
| `Features/` | 按首页、FM、发现、我的音乐、搜索、音乐集合详情、播放器、设置拆分业务页面及其状态 |
| `Features/Player/Background/` | 封面主色提取缓存与原生 `MeshGradient` 流光封面动态底盘 |
| `Features/Player/Components/` | 弹性按压反馈、禁用点击跳转的胶囊滑条、封面倒影/卡片、标题横滑切歌与滚筒动效、播放暂停矢量形变与 5 键播控面板 |
| `Features/Player/Gallery/` | 3D 内凹弧面大封面画廊数学模型与交互切歌视图 |
| `Features/Player/Lyrics/` | 逐行与逐字歌词、歌词样式、渐隐视口、手动浏览与纯歌词模式 |
| `Features/Player/Queue/` | 播放页内嵌队列、原生分段器、曲目重排及历史队列预览和恢复 |
| `Features/Player/Sheets/` | 倍速调音、音质、定时关闭、流光背景调参与歌词设置弹层 |
| `Features/Player/Presentation/` | 窗口级展示状态、iPhone 果冻形变、iPad 整页滑入滑出及共用下拉手势 |
| `Shared/` | 可跨功能复用的自适应布局、工具栏和基础视图 |
| `Assets.xcassets/` | 应用资源、统一色彩与 `PisaIcons/` 规范 SVG 图标 |

- 主导航采用首页 / FM / 发现 / 我的四个入口，紧凑窗口从顶栏进入当前导航栈的搜索页，iPad 宽窗口使用独立搜索 Tab。第一版 FM、发现展示明确占位，首页包含推荐、云盘、歌单，随听空间入口保留注释，供后续恢复。「我的」、FM、发现的左上角共用 `RootTitleToolbarItem` 原生工具栏按钮与系统共享背景，随原生返回按钮过渡；我的标题支持回到页面顶部。
- 首页推荐 / 云盘 / 歌单在顶部导航栏左侧共用 `AppRouter` 保存的窗口级栏目状态，宽窄导航容器切换时保留选择。手机和平板空间足够时均复用 `Shared/SectionTabs.swift` 的 SwiftUI 原生等宽分段器（`Picker(.segmented)`），空间不足或使用辅助字号时使用原生下拉菜单，iPad 窄窗口为系统窗口管理按钮预留空间。三张推荐卡片并排时，每日推荐优先分配宽度，窄窗口将每日推荐单列展示。每日推荐通过 `DailyLottieArtwork` 使用 Swift Package Manager 固定版本的原生 Lottie 4.6.1，复用 Android `pm/app/src/main/res/raw[-night]/pisa_daily_*.json` 的七日深浅色主题（800×250、30fps、4 秒循环）；主题资源随应用打包至 `Resources/DailyRecommendation/`，右侧品牌图案等比显示，静态图用于加载失败和减少动态效果，离开视口、后台或打开全屏播放器时暂停。
- 歌单详情的普通页头和沉浸侧拉背景复用同一远程封面引用；推荐歌单（网易与酷狗）曲目滚到列表末尾自动分页，失败时在列表内提供重试。「我的收藏」详情及入口卡片共用当前曲目排序的首曲封面（含远程引用和本地图），空收藏才使用收藏默认图。
- 首页「云盘」由 `Features/Home/CloudMusic/` 提供共享音乐空间概览、投稿、投稿记录及最近更新。常规窗口实际宽度达到 720pt 且使用常规字号时采用双栏和五条预览，iPhone、窄分屏及辅助字号使用单栏和三条预览。概览按账号隔离贡献统计，公开曲库走 `Core/CloudMusic/CloudMusicRepository.swift` 的当前环境 Server 接口；搜索、历史共用曲目分页状态与重试，普通歌曲复用云盘取链、歌词、播放队列及曲目菜单。浏览、投稿和历史复用手机导航栈与 iPad 详情抽屉。
- 云盘投稿从系统「文件」选音频及可选封面、歌词，校验账号身份后申请 V2 上传凭证，上传确认后可编辑元数据并提交审核。封面申请凭证之前通过 `UserImageCompression.Policy.cloudCover` 校验实际图片格式、32 MiB 文件上限、16384px 单边上限及 3200 万像素上限，修正方向并去元数据，输出最大 1024px／500 KiB，优先 WebP、回退 JPEG。验收覆盖正常图片、超限或非图片拒绝、取消和切号、凭证使用压缩产物的名称／MIME／字节数。头像和云盘共用 `Core/Storage/StorageObjectUploader.swift` 的对象存储上传，云盘支持 R2 分片并逐段读取文件。
- 首页由 `HomeCatalogRepository` 按启动配置接入多源推荐：明确配置 `direct` 时，网易推荐歌单、新歌、酷狗推荐歌单、KG/WY 歌单详情及酷狗主题推荐卡（`card_id` 3–5）使用 `NativeMusicClient` 直连公开 HTTPS 元数据接口；缺省或 `proxy` 模式使用自有签名网关，酷狗今日歌曲及 `card_id` 6 固定使用网关。推荐采用 KG/WY 交替混排（歌曲前 30 首），主推荐完成后每两个区块一组加载 TopCard 3–6。数据按上海日期及启动路由/音源能力变化作废，失败区块下次进入或刷新可重试。首页和搜索共用 `PublicPlaylistRepository`、`CatalogResource`、`CatalogTrackPage` 和 `PagedMusicCollectionView`，统一公开性、原始分页游标、单飞请求、去重及刷新作废旧页。首页长列表使用惰性布局。Debug 指定页预览保留模拟目录。
- 应用启动及前台超过五分钟通过加密 `POST /api/config/startup` 聚合获取 Bootstrap，下拉刷新支持强制更新，登录或退出后按新身份刷新。首页推荐和推荐歌单在启动快照就绪后并发加载，协议继续单独弹出并约束公告展示。冷启动连接或网关短暂失效、在途身份切换时自动重试配置一次，仍未完成时在首页显示可重试状态。正常读取与刷新共用在途配置任务，旧身份快照及路由作废的请求按取消处理；缺少合法音源能力时不访问对应线路。启动配置与异构响应共用 `APIJSONValue`，网关请求参数编码、签名及后台 JSON 解码集中在 `MusicGatewayClient`。本地曲库索引无变化时跳过重复落盘和列表发布，分组只在索引变化时重建，渲染曲目列表时共用一次筛选结果。
- 首页推荐区通过 `Features/Home/HomeRecommendationLayout.swift` 按实际视口计算横滑网格。`HomePlaylistStrip` 采用两行正方形封面（低高度横屏单行），`HomeSongStrip` 采用竖屏六行、横屏三行，辅助字号减少行数并放宽卡片；两者使用 SwiftUI 原生 `ScrollView` 与 `LazyHGrid`。推荐歌曲支持播放全部、收藏及更多操作，播放队列由 `PlaybackStore` 统一管理。首页推荐末尾保留歌曲推荐区域。`Core/Catalog/MockHomeRecommendationData.swift` 扩充推荐目录，个人歌单维持独立数据。
- 「我的」页面由 `Features/Library/LibraryDashboardLayout.swift` 根据实际内容宽度适配：宽窗口采用横向个人资料与统计、左侧收藏概览和右侧四个资产入口、最多五列正方形歌单网格；紧凑窗口自动折行与减少列数。歌单区由 `LibraryPlaylistSection` 管理本地/收藏筛选、网格/列表模式和管理选择，复用窗口级 `CollectionFavoritesStore`；`Core/Catalog/LibraryPlaylistStore.swift` 提供窗口内模拟新增、移除及详情目录，未接入持久化或后端。页面仍使用原生顶部工具栏及共享迷你播放器布局。
- 首页、FM、发现、我的及 iPad 搜索浏览态的 `RootToolbar` 共用 `Shared/RootSidebar/RootSidebarMenu.swift`，使用 SwiftUI 原生锚点 Popover（紧凑窗口保持浮动呈现），由系统负责展开和外部点按关闭；无 Metal 的模拟器使用圆角色面降级，保证列表文字可读。`RootSidebarPanel` 对照 Android `main_drawer_content.xml` 排列账号、四列快捷入口、功能行和底部工具，按视口限制弹层宽高，低高度及辅助字号支持滚动。图标沿用工作台及 Android 原始矢量、深浅色着色。选择后先关闭弹层再通过 `AppRouter` 进入既有页面或 `RootSidebarFeature` 模拟占位，导航保留发起菜单的 Tab 返回栈。各入口通过窗口级 `RootSidebarStore` 共享快捷入口模拟红点，通过 `AccountSessionStore` 共享账号展示资料；`TabNavigationStack` 统一提供根页面视口尺寸。
- 设置中心由 `Features/Settings/SettingsView.swift` 基于实际视口适配：`AppNavigationPresentationHost` 使用独立系统导航栈覆盖主 Tab 和迷你播放器，进入及退出采用水平过渡，底层原页面的原生导航和播放器持续存在并随退出动画露出；减少动态效果时淡入淡出。宽度达到 680pt 且常规字号时左侧独立圆角分类栏包含 Pisa Music 品牌、退出设置按钮、账号与搜索，右侧独立标题栏和滚动 Form 展示分类及子页；紧凑窗口复用单栏内容及原生玻璃返回按钮。`SettingsNavigationState` 保存分类与类型化详情栈，选择分类重置右侧历史，进入二级及更深页面只替换右侧区域，返回逐级出栈；左侧退出直接关闭设置展示层并回到进入前的 Tab 与详情状态，设置内的手机账号页面保存在独立的 `settingsPath`。分类、图标、深浅色及分组对照 Android `SettingsRegistry`，本地搜索按分类及实际设置项关键词过滤。默认外观分类，保留 iPhone 布局预览。播放音质、定时、倍速、升降调、流光配置复用 `PlaybackStore`，歌词预览及配置复用 `PlayerLyricSettingsContent` / `PlayerLyricPreferences`，主题复用 `AppAppearance`。未接入的下载与播放行为设置仅本地模拟，存储统计及服务入口明确标注模拟或待接入。
- 账号入口共用 `ContentView` 窗口级 `openAccount` 跳转能力。未登录时 iPad 原生 form sheet 居中展示 `Features/Account/AccountAuthView.swift`，iPhone 及比例预览通过 `AppRoute.login` 进入独立页面；已登录时 iPad 复用原生 form sheet 展示个人资料，iPhone 及比例预览通过 `AppRoute.account` 进入独立页面。密码、手机验证码、邮箱验证码三种登录方式和手机/邮箱注册、找回密码沿用 PM 布局与图标；聚焦表单时收起底部方式选择并提供「完成」收键盘入口，表单可滚动。`AccountAuthState` 负责表单校验及服务端验证码倒计时，`Core/Account/AccountAPI.swift` 接入真实密码/验证码登录、注册、找回密码、资料读取及令牌刷新。`Core/Account/AccountSessionStore.swift` 管理会话恢复及退出，Token 仅存于当前构建环境的 Keychain。`AccountProfileAPI` 接入昵称、登录名、性别、生日、签名、邮箱/手机验证码换绑、密码修改及受管头像上传，`AccountSessionStore` 校验账号代际并持久化服务端新 Token；三方登录仍使用现有模拟流程。「我的」、侧栏和设置账号同步展示会话状态。设置及紧凑登录页面由 `AppRouter.hidesMiniPlayer` 控制迷你播放器可见性与滚动留白。
- 联系作者由 `Features/ContactAuthor/` 对照 Android 大屏会话布局实现，侧栏及设置的反馈入口共用 `AppRouter.contactAuthorPresented`，由窗口展示宿主全页覆盖主导航及播放器，退出回到原入口。实际宽度 ≥ 680pt 且非辅助字号时左侧约 36% 会话列表、右侧聊天详情，紧凑窗口在同一展示层切换列表和聊天，宽窄变化保留当前会话。窗口级 `Core/ContactAuthor/ContactAuthorStore.swift` 维护模拟会话、未读、置顶、搜索、草稿及消息；归档仅可查看记录。聊天支持文本、表情、模拟图片/文件及查看、复制，沿用通用玻璃栏、对话框与 Toast，暂无真实 IM、设备附件读取或后端请求。
- 个人资料由 `Features/Account/AccountProfileView.swift` 对照 Android 的头像与昵称、收藏统计卡、个人资料、账号安全、账号信息布局；`AccountProfileComponents` 负责平铺资料行与统计卡（资料分组不加外框及条目分割线），`AccountProfileEditor` 负责单项编辑。窗口级 `AccountProfileDetails` 与草稿分离，保存后同步「我的」、侧栏和设置，联系人默认掩码显示，头像使用本地预设；密码与兑换码保持模拟交互，不进行后端请求或凭据持久化。手机资料页隐藏顶部 Tab 及迷你播放器，退出恢复。
- 账号子功能由 `App/AccountFeature.swift` 类型化路由与 `Features/Account/AccountFeatureView.swift` 共用展示；三方账号管理在 iPad 居中卡片、iPhone 独立导航页（隐藏底部播放器及 Tab）。兑换码中心从资料页进入，iPad 使用居中卡片、iPhone 使用底部 sheet，内嵌说明和记录，`Core/Account/RedemptionStore.swift` 管理本窗口模拟码（PISA-VIP7、PISA-QUOTA10）与防重复兑换。三方账号管理从侧栏导入歌单、我的平台标签及设置账号入口进入，布局对照 Android 七个平台、自动刷新、菜单及底部导入按钮；`ThirdPartyLoginState` / `ThirdPartyLoginView` 提供扫码、短信、网页登录兜底，iPad 居中弹窗、iPhone 底部 sheet；`ThirdPartyAccountStore` 统一登录、状态、刷新及清除，账号标签同步展示。真实账号和预览模拟隔离，歌单导入真实接口待接入。
- 通用展示组件位于 `Shared/Presentation/`：`PisaActionButton` 统一主次/危险操作与完整点击热区，`PisaInputRow` 统一输入框，`PisaModal` / `PisaModalHeader` 统一原生自适应卡片、底部 sheet 与关闭返回栏，`pisaPopoverSurface` 统一系统锚点弹层材质，`PisaMessageText` / `pisaToast` 统一表单反馈与短暂消息，`PisaDialog` / `pisaDialog` / `pisaTextPrompt` 统一原生确认及文本输入对话框。账号、兑换、第三方登录、播放器设置与队列、浮动侧栏、歌单管理及退出登录复用；iPhone 比例预览沿用实际 iPadOS 系统弹窗环境。
- 开始播放、取链失败及收藏操作统一用窗口级 `postMessage` 短提示。会话及需保留详情或操作的通知走 `PisaCardNotificationCenter`。
- `PisaCardNotificationCenter` 由 `ContentView` 按窗口持有，`pisaCardNotifications` 在主内容上方展示共用导航玻璃材质的卡片通知，支持四种消息语义、自动或手动关闭、可选操作及顺序队列。设置 → 开发者界面（`Features/Settings/Developer/`）集中验收弹层、对话框、Toast、卡片通知、按钮、输入与表单反馈，示例使用独立本地状态。
- 启动公告与游客播放配额共用应用级 `AppDialogQueue`，通过窗口的原生呈现控制器依次居中展示。协议关闭且首页无遮挡后展示 Server 排序中的首条有效公告，用户实际关闭时写入已读 ID。配额来自播放失败状态，当前提示期间的重复错误合并处理，取消、登录或恢复播放后旧事件失效。
- iPad 多窗口下，弹窗队列只交给前台活跃的关键窗口。同屏多个窗口都处于活跃状态时，根据窗口聚焦通知和最近触摸选择。窗口离开前台时关闭其原生弹窗，尚未确认且有效的请求交回应用队列。配额事件独立于播放时钟观察。
- 歌单及音乐集合详情使用 `Features/Collection/` 的原生滚动大封面、渐隐标题、吸顶曲目操作栏及自适应内容列（最大 680pt，低高度宽窗口压缩封面高度）。紧凑窗口独立绘制封面背景并延伸至顶部系统安全区，原生导航按钮浮于图片上；封面滚出后恢复与吸顶操作栏一致的普通导航背景，标题位于原生返回按钮右侧，显式按当前主题切换前景色，同步禁用顶部滚动边缘阴影。吸顶操作栏保持在导航安全区内。`CollectionDetailState` 管理歌单内搜索、默认/歌曲/歌手排序与多选；搜索时收起封面并保留标题，按当前显示顺序播放或插入下一曲。歌单收藏由窗口级 `CollectionFavoritesStore` 管理并与「我的歌单」合并去重，曲目播放及收藏复用 `PlaybackStore`。`Shared/CompactTrackRow.swift` 统一详情和搜索结果的密集曲目行。模拟歌单中补充长列表用于验证滚动，未接入后端。
- 本地音乐页由 `Features/LocalMusic/` 对照 Android 的双层导航实现，顶部原生「本地 / 云盘」分段器，下方带计数的全部、歌手、专辑、文件夹分类。歌手、专辑、文件夹详情使用类型化 `AppRoute.localMusicGroup`，沿用详情抽屉、渐显顶栏及吸顶滚动组件。正式运行时应用级 `LocalMusicStore` 从 `Core/LocalMusic/LocalMusicLibrary.swift` 读取真实文件索引并同步「我的」和设置统计；iPhone 保留原生迷你播放器，iPad 使用右侧抽屉。系统 Files 支持直接管理应用 Documents，文件选择器可授权歌曲及文件夹，导入复制至 Documents/音乐并保留子目录；已在应用 Documents 内的文件直接索引。扫描后台递归检查音轨及可播放性，读取标签、时长、格式、采样率、码率、嵌入封面及同目录 LRC，按文件属性增量复用元数据；同名导入通过内容校验去重，冲突保留独立副本。应用支持目录保存原子索引及缩略封面，队列保存相对路径，移除仅隐藏索引、保留原文件，重新导入可恢复。真实本地曲目由 AVPlayer 直接播放，音质面板展示原始文件信息；本地文件和封面不传服务器。私人云盘及下载管理仍待对接，指定预览保留模拟数据。
- `Shared/Detail/PisaDetailNavigation.swift` 和 `PisaDetailScroll.swift` 统一详情页左对齐原生标题、返回、滚动偏移、吸顶 Section、安全区与边缘效果。封面尾部 120pt 范围内随滚动以缓动曲线逐渐增加顶部背景不透明度并渐显标题，普通列表从顶部 88pt 内逐渐呈现底色。原生导航栏背景保持透明，由独立 SwiftUI 安全区背景层绘制，滚动时不再反复更换系统工具栏材质；业务提供自己的内容、工具栏及封面，顶部背景与吸顶工作条共用页面色面。
- iPad 常规宽度（实际视口 ≥ 680pt 且非辅助字号）下，音乐集合、每日推荐、歌单目录、我的/三方收藏、本地/云盘/下载/历史及其他普通详情使用 `Shared/Detail/DetailSideDrawer.swift` 的 430pt 右侧抽屉，由 `AppNavigationPresentationHost` 覆盖在主 Tab 上方；点遮罩、根层返回或右滑收起，抽屉子页使用原生返回逐级出栈，原生横向 Pan 识别后取消按钮触摸，短拖回弹，纵向列表独立滚动。面板复用紧凑沉浸封面和原生工具栏，使用底层页面的迷你播放器。`AppRouter` 独立管理抽屉根路由及子栈，统一由 `AppRouteDestination` 分发业务页面；嵌套打开详情保留上层返回，打开关闭时不修改主 Tab 导航栈，仅窗口宽窄切换时交接连续详情栈。专用搜索 Tab、账号与设置保留各自展示方式。KG/WY/QQ 三方收藏复用同一详情，已登录账号可查看本地模拟曲目与播放，其他状态进入三方账号管理。
- iPhone 锁定仅竖屏（`UIInterfaceOrientationPortrait`），iPad 支持四向旋转与分屏自适应。播放页通过 `PlayerPortraitLayoutMetrics`（竖屏/窄分屏封面与底部控件对齐居中 `maxWidth: 460pt`、歌词阅读列 `maxWidth: 640pt`）和 `PlayerWideLayoutMetrics`（iPad 大屏横屏双栏居中，封面靠上、控制区靠下，封面与左栏上限 `416pt`、歌词上限 `560pt`，按可用高度收敛封面尺寸及播控字号）适配多尺寸窗口，iPad 播放页完全展开时铺满窗口，滑动时顶部圆角随位移增加至 `24pt`；iPhone 果冻形变沿用 `44pt` 屏幕圆角。
- iPad「设置 → 布局预览」可启用 iPhone 比例预览。`App/PhoneLayoutPreview.swift` 限定 390×844 pt 的逻辑视口，注入紧凑横向、常规纵向尺寸分类，复现 iPhone 顶底安全区与播放器转场尺寸；按当前窗口等比缩小，退出预览恢复正常 iPad 布局。系统弹窗与键盘仍由实际 iPadOS 窗口管理。
- `App/AppTabNavigation.swift` 统一四个入口的独立 `NavigationStack`。iPhone / iPad 紧凑窗口使用原生 `TabView(.tabBarOnly)` 与 `tabViewBottomAccessory` 迷你播放器附件，由系统管理选中反馈、交互与安全区。`CompactAppTabNavigation` 持续挂载同一个原生 Tab 与迷你附件，根据活动路由通过独立的可见性状态和 0.36 秒缓入缓出事务切换底栏；进入二级页时系统收起 Tab 并下移同一个迷你附件，返回根页时反向恢复，遵循减少动态效果设置，账号页仍隐藏迷你播放器。播放器备用形变落点同步考虑底栏隐藏状态。宽屏 iPad 使用原生 `TabView(.sidebarAdaptable)` 居中顶部导航，可切换为系统侧边栏，搜索使用原生搜索 Tab 角色。窗口级 `AppRouter` 保存选择和路径，重复空路径重选及相同连续推入不写入导航状态。
- 宽窗口搜索先显示历史、热搜或现有结果。聚焦输入框时收起顶部导航，搜索栏上移，左侧显示音源菜单；收键盘（含 iPad 系统键盘收起键）恢复顶部导航，结果态的音源仍在搜索栏左侧。缩入紧凑窗口时保留当前搜索和详情返回栈，搜索根页提供返回上一个主 Tab 的按钮。
- 原生玻璃统一使用 `Shared/NativeGlassSurface.swift` 封装 SwiftUI `glassEffect`（支持可选 `interactive` 与 `tint`），模拟器无 Metal 设备时使用系统超薄磨砂降级。紧凑窗口的迷你播放器由系统附件提供玻璃背景与底部安全区，无 Metal 时迷你条使用局部磨砂；宽窗口迷你播放器以 `.overlay(alignment: .bottom)` 放置，滚动页面通过 `dockScrollMargin` 环境值统一处理宽窗口底部留白，使用 `.scrollEdgeEffectStyle(.soft, for: .bottom)`，保证内容穿至底栏下方产生玻璃折射。内容卡片优先使用普通色面和背景色。
- 桌面应用图标使用 `Assets.xcassets/AppIcon.appiconset/AppIcon.png`，1024×1024 不透明 PNG，统一复用现有品牌高清图案和 PM 自适应图标背景，明确配置普通、深色和灰度着色三种外观，圆角由系统裁剪。
- 自定义图标按 Android 同位置的布局和 drawable 对照，从 PisaMusic 24×24 圆头图标工作台按需提取 SVG（默认线宽 1.8、保留矢量数据、Template 着色）。工作台未收录的现行专用图标（`ic_nav_*`、`ic_apple_*`、`ic_notifications_24`、`ic_detail_24`）从 `pm/app/src/main/res/drawable/` 的 VectorDrawable 保留路径、填充与线宽转换；`ic_more_actions_24` 对应 Android `ic_more_24`，`ic_play_circle_24` 对应 Android `ic_play_24`，以区分工作台的同名造型。图标放在 `Assets.xcassets/PisaIcons/`，业务通过 `Shared/PisaIcon.swift` 统一调用（原生 Tab、菜单使用 `PisaIcon.image(for:)`）。未能匹配的系统语义可使用 SF Symbols。
- 播放界面仅保留「类 Apple Music 主题」，对照 PM 工作树实现流光背景（`MeshGradient`）、封面播停缩放与 7pt 镜像倒影、双击展开歌词 / 长按进入 3D 内凹弧面画廊切歌、标题区左右橡皮筋切歌与垂直滚筒交接、禁用点击跳转的胶囊进度/音量条、5 键播控、时间戳歌词（含音/译药丸与 5 秒自动纯歌词模式）、原生锚点更多菜单、倍速调音/音质/定时/流光背景调参及横屏/iPad 分栏。
- 歌名右侧更多操作统一使用 `PlayerMoreMenu` 原生 Menu，ControlGroup 横向快捷入口和分组菜单驱动既有操作；倍速、音质、定时与流光调参继续由播放页集中展示。播放队列与歌词互斥显示，宽窗口共用右栏，紧凑窗口共用小封面舞台，均使用原生「队列 / 历史」分段器，列表切换采用轻量横向滑移与淡入淡出，遵循减少动态效果设置。队列支持始终可见的重排把手、当前曲目定位及点击播放；全屏和迷你条弹层共用 `PlaybackQueueTrackList` 与 `QueueReorderSession`，拖动时显示贴合上下文的圆角浮层，边缘自动滚动，松手仅提交一次重排，队列变化或手势取消时恢复。队列区域的手势与收起播放器隔离。
- `Core/Playback/PlaybackQueueHistoryEntry.swift` 保存播放队列快照。换队列前归档完整曲目顺序、来源标题、当前索引、播放进度及模式；恢复时先归档当前队列，再切换至历史队列并恢复播放。真实播放按账号及构建环境保留最近 30 个历史队列；预览保留模拟历史，不写入真实记录。
- 迷你播放器跨 Tab 始终占位，滚动时不收起。`PlayerPresentationHost`、`PlayerPresentationCoordinator`、`PlayerJellySpringMath` 与 `PlayerMorphInertia`（60/120Hz `CADisplayLink`）驱动 iPhone 及 iPhone 比例预览的果冻弹簧连续形变及可中断下拉收回。展开和收起期间由覆盖层绘制共享封面与主歌名，首次展开先按当前布局估算，再使用实测位置。iPad 原生布局（含分屏）使用 `TabletPlayerSlideOverlay`：播放页等尺寸从窗口底部滑入、整块跟手下拉至窗口底部，迷你条留在原页面；独立滑动层使用固定视口和安全区度量，窗口尺寸变化时重新适配。松手根据位移和速度决定收起或回弹。播放队列、上一首、播放/暂停、下一首、进度、模式、收藏、音质与倍速统一调用 `PlaybackStore`。
- 迷你播放器的布局、按钮及形变落点共用 `MiniPlayerLayout` 和 `MiniPlayerControl`。iPhone、iPhone 布局预览与窄分屏使用紧凑条（60pt 目标高度、34pt 封面、44pt 按钮热区）。iPad 宽窗口由 `TabletMiniPlayerDock` 挂在原生 Tab 内容列底部，按该列可用宽度居中（最大 640pt），随系统侧栏展开和收起自动避让；胶囊可用宽度达到 560pt 时展示平板布局，左侧依次为收藏、上一首、播放/暂停、下一首、模式切换，中间为封面及两行歌曲信息，右侧为更多与播放队列。更多复用 `PlayerMoreMenu`，需使用播放页面板的操作在展开后执行；队列从按钮锚点弹出，共用「队列 / 历史」组件和状态。
- iPhone 形变覆盖层将迷你播放器量测转换为自己的本地坐标，收起使用临界阻尼并逐步消除靠近迷你条时的额外底边位移，到达落点即交接给迷你播放器。iPhone 由 `PlayerDismissGestureModifier` 处理下拉，iPad 由原生 Pan 接管，两者共用触摸起点和方向判断。顶部把手、封面及按钮旁的留白都可以起拖。歌词与队列在各自滚动视口内接收纵向手势，拖动滑条或横滑切歌时由当前控件接管。系统取消下拉手势后交由弹簧收尾。
- iPhone 果冻形变期间暂停页内歌词、流光和进度刷新。迷你条玻璃使用固定尺寸的材质层再缩放，共享标题用固定字号缩放，阴影只渲染卡片轮廓。Debug 和 Release 都为支持 ProMotion 的 iPhone 启用高刷请求。
- iPad 整页转场由 `TabletPlayerSlideController` 持有固定尺寸的 SwiftUI 播放页，原生拖动和弹簧只更新宿主位移、角半径及遮罩透明度。播放页首次布局后再开始入场，显示链接使用当前窗口的最高刷新率上限，入场、拖动及回弹期间暂停流光、歌词及进度刷新。
- 播放器横滑切歌按播放状态的切歌版本接收新标题，竖屏画廊退出时先收回侧封，再切换中央封面或歌词页。
- 横竖屏歌词由 `AppleLyricsListView` 托管原生歌词画布，独立处理纵向浏览和播放器下拉手势。右下角的音译／译文线框药丸按 Android 互斥切换，单副行使用圆形按钮。竖屏无操作五秒后播控滑出，点歌词恢复控件；横屏持续显示播控。
- `PlayerLyricCanvasLayout` 对照 Android `KaraokeLyricLayoutEngine`，按高亮字号确定折行断点，普通行与当前行共享折行，逐字逻辑以字素分割对齐音源时间戳。默认歌词根据行级软边扫光时间表计算高亮，700ms 二次缓出上浮，1s 长字素放大，1.2s 起增加辉光。副歌词默认使用整行透明度，其他特效分别按主行加权进度绘制。超过五秒的间奏使用 Android 的渐入、渐出和呼吸曲线。满足片尾时间窗时，`PlayerLyricOutro` 用当前排版采样歌名粒子，随播放时间从左往右消散。
- `PlayerLyricMotion` 移植 Android `LyricV2ScrollController` 的 700ms FastOutSlowIn 领跑曲线、连续切句速度继承、240Hz 耦合弹簧链及强调度弹簧。画布内手指跟随、惯性、边界回弹、三秒回跟和点按跳播按像素坐标计算。进度和音量条按下只做视觉反馈，水平拖动才调整数值。
- `Features/Player/Components/PlayerTransportIcons.swift` 统一迷你播放器、全屏播控、横屏布局和果冻转场的播放暂停图标，按 PM 矢量顶点连续弹簧插值，跟随播放状态可反向接续；上一首 / 下一首使用 Android 播放主题专用 `ic_apple_prev_24` / `ic_apple_next_24` 实心双三角 SVG。五键播放行左侧为收藏，右侧为播放模式，共用于横竖屏。复用原有按压缩放、禁用态及长按倍速入口。
- 正常启动使用原生播放引擎，账号收藏、自建歌单及真实搜索曲目共用取链、歌词、播放 Session 与队列状态。搜索由 `MusicSearchRepository` 按启动配置 `musicSources.apiRouteMode`（默认 `direct`）优先直连官方 HTTPS：KG/KL（`NativeMusicClient` 支持 `KGProtocolProfile.kg/.kl`）、WY（`NativeMusicClient` `eapi`）和 QQ（`QQNativeClient` `QIMEI`/`GetSession`/`musicu.fcg`）支持热搜、联想、单曲/歌单/歌手搜索及歌手热门曲目分页（KG/WY 歌单详情复用 `PublicPlaylistRepository`）；仅单曲搜索在直连遇网络失败、`408` 或 `5xx` 时按 `DIRECT_WITH_SEARCH_FALLBACK` 自动回退自有网关，`proxy` 模式、酷我旧搜索（`/api/music/v2/kw/song/search`）及其他 `music-service` 音源保持原路由。搜索历史使用 `Shared/FlowLayout.swift` 自适应流式胶囊并在尾部提供单条 `×` 删除。搜索不携带第三方 Cookie 或 Token，也不保存上游原始响应及临时链接。`SearchMappers` 统一映射 ID、封面和各音源取链字段。`SearchViewModel` 管理查询、音源、分类和分页，输入联想 220ms 防抖，切换查询、音源或分类作废旧请求，分页复用列表末尾组件并去重，失败支持重试。`SearchCollectionView` 共用歌单和歌手沉浸详情与分页。Debug 指定页及 Canvas 继续使用模拟目录。
- `Shared/TrackActionMenu.swift` 提供通用单曲原生锚点菜单，`TrackMenuAction` 集中定义分区、文案和规范 SVG 图标，`TrackMenuOptions` 按场景裁剪，`TrackActionAvailability` 根据启动配置和本地音源判断可用性。列表与播放器共用播放、下一首播放、队尾追加、添加到歌单、收藏、系统文字分享及 `TrackDetailContent` 元数据卡片。本地曲目隐藏纯在线操作，`extraActions` 支持移除本地曲库或歌单曲目。下载、一起听、查看歌手、查看评论及写入 NFC 保留明确的 Message 占位。
- `Features/Library/AddTracksSheet.swift` 复用 `PisaModal`，按播放队列、已有本地歌单、新建本地歌单的顺序提供目标，回报新增、重复和不可播放数量。列表、迷你播放器、播放页和批量操作复用同一流程；当前歌单从目标列表排除。追加队列和下一首均批量处理后保存一次 SQLite，追加置于队尾并保留当前曲目、播放进度及播停状态，空队列添加后保持暂停。云端收藏使用按音源及曲目 ID 建立的索引。
- `LibraryPlaylistStore` 在 App 级共享设备本地歌单；本地、已收藏和账号同步歌单分别展示。通过 `LocalPlaylistDatabase` 写入应用 SQLite v2 的 local_playlists 与 local_playlist_items，按曲目身份去重，保存歌单创建、改名、删除及歌曲添加、移除、重排。列表仅读取摘要和首曲封面，详情按需读取有序条目，写操作使用串行事务；删除歌单仅级联其条目。数据库升级保留原队列及本地曲库表。
- `Shared/TrackPlaybackArtwork.swift` 统一普通、紧凑歌曲行及播放队列的当前曲目封面蒙层、三线频谱和歌名／歌手高亮，播放时仅当前曲目驱动 700ms 错相动画，暂停或减少动态效果时静止。通过 `MusicCatalogRepository` 与 `PlaybackService` 约束数据读取和播放命令，业务组件不直接依赖模拟数据实现。后续按需替换成真实服务，将 URLSession 请求、DTO、鉴权、缓存和持久化归入 Core 或业务数据层。Server 接口以[接口文档](../server/apidoc/index.md)为准；账号、播放、下载等跨端业务阅读[跨模块契约](../agents/CROSS_MODULE.md)对应章节。
- 用户 Token、设备凭证及 P-256 安装私钥使用 Keychain 管理，普通外观偏好使用 AppStorage。图片上传接入时按根规范实现统一压缩策略。

## 网络与鉴权

- `Core/Network/PisaNetworkServices.swift` 集中组装系统 API、设备身份、账号 API、音乐网关、启动配置仓库与官方直连客户端。`SystemAPIClient` 对自有业务实施 V2 全请求 HMAC-SHA256、AES-128-GCM AAD、时间戳和随机 Nonce 校验；`DeviceIdentityService` 使用 P-256 两阶段挑战签名及单飞续期，兼容现有设备上报字段。`AppBootstrapStore` 为 `MusicGatewayClient` 提供统一配置加载器，通过加密 `POST /api/config/startup` 上报带 iOS 平台标识的设备、复用 P-256 挑战、静默刷新账号并取得完整 Bootstrap、协议、公告及未读摘要。账号变更时废弃旧权限；停服或设备封锁清空快照并提示。协议版本与公告阅读标记走统一偏好；侧栏以真实未读摘要显示红点，并应用已支持内置入口的显隐与名称。聚合返回的 Android APK 更新不应用于 iOS；启动配置、签名和私有摘要只在内存持有；`GatewayBootstrap` 映射 `musicSources`、`userPermissions`、`playbackQuality`、`playbackSourceFallback`、`loggingPolicy`、`clientRequestCache`、`batchDownload`、`updater` 等已知字段，并通过 `rawFields` 无损保留顶层全部原始键值对。`GatewaySigner` 负责对配置授权的网关路径签名；`NativeMusic/` 封装匿名 HTTPS 官方直连（酷狗 Android MD5 签名、网易 weapi/eapi），不携带账号凭据或系统 JWT。协议见 [Server V2 文档](../server/apidoc/common/overview.md)。
- Debug 与 Release 使用独立派生密钥、Bundle ID 和凭据命名空间。Debug 默认使用 Mac 本地 `http://127.0.0.1:53380`，真机通过构建配置注入 Mac 局域网地址，Release 固定线上 `https://pm.hs.partialy.cn`。仅 Debug 允许局域网 HTTP。V2 需要服务端启用 `ios` 平台及对应密钥；缺少配置时禁止发送受保护业务请求。
- 构建前在本地受管配置中提供 `ENC_V2_IOS_DEBUG_PEPPER`、`ENC_V2_IOS_PEPPER`（各自独立随机 32 字节 HEX），执行 `python3 ios/scripts/configure-signing.py <配置文件> --debug-url http://<Mac局域网IP>:53380`，生成 `ios/build/signing/` 下的忽略配置。应用仅内置掩码形式的派生主密钥，该材料可随 IPA 被提取；服务端 Pepper 与真实账号凭据不进入版本库或 IPA。线上仅部署 Release Pepper。本地 SQLite 联调和验证码测试数据隔离于线上数据库。

- `Core/Account/AccountLibraryAPI.swift` 通过协议 2 `/api/sync/changes` 完整分页拉取账号曲库，通过 `/api/listening/summary` 和 `/api/listening/tracks` 读取等级、累计时间及最近播放；`AccountLibraryStore` 按账号代际隔离快照，接入自建/收藏歌单、曲目收藏与删除，禁止把模拟曲目写入云端。真实账号的「我的」页和详情复用该快照，三方音源歌单的实时曲目、本地扫描和下载后续接入。
- 用户头像使用 `Core/Images/UserImageCompression.swift` 的统一图片策略，先校验源文件 ≤32MiB、单边 ≤16384px、像素 ≤3200 万，按方向等比缩小至 ≤1024px/300KiB，优先 WebP，支持 JPEG 回退，重编码清除元数据。压缩完成后才申请头像 V2 上传凭证，`UserImageUploader` 支持七牛 POST / R2 PUT，通过 `avatarSessionId` 确认归属；账号切换、失败、取消时停用旧上传。后续用户图片上传在同一模块注册策略。

- 持久化统一入口为 `Core/Persistence/PreferenceStore.swift` 与 `PreferenceKeys.swift`，小型设置采用原生 UserDefaults 类型化键，SwiftUI 使用 `StoredPreference` 单键观察。历史设置键及编码保持兼容，播放模式、倍速、音量、流光背景、音质偏好、搜索历史及协议版本统一持久化。结构化业务数据统一存入 Application Support/PisaMusic/state.sqlite，由 `SQLiteStateDatabase` 串行访问，公共 `SQLiteConnection` 统一参数绑定、WAL、事务与外键。队列摘要与有序歌曲分别使用 playback_queues / playback_queue_items（同 Android 使用行级歌曲 JSON 字段），当前队列和历史按账号、环境及类型隔离，换队列与更新历史在同一事务完成。当前队列启动时暂停恢复，播放期间每十秒更新进度，切歌、暂停、排序、跳播和后台时保存相应状态。本地曲库和排除路径分别使用关系表，增量事务写入。本阶段无需迁移旧队列和曲库数据。账号 JWT、设备私钥与凭据继续使用 Keychain；本地导入音频及曲库属于用户数据。
- 媒体缓存统一由 `Core/Cache/MediaCacheStore.swift` actor 管理，按 Debug／Release 隔离，内容文件和 SQLite 索引位于 Library/Caches/PisaMusic，键为 SHA256 摘要。音频默认 1 GiB（可选 1／2／4／8 GiB 或自定义，最低 1024 MiB）／7 天、图片默认 500 MiB（可选 500 MiB／1 GiB／2 GiB）／14 天、歌词 32 MiB／默认 7 天。容量由统一偏好持久化，启动即应用，调低容量即时执行分类 TTL 和 LRU 淘汰。SQLite 触发器维护分类字节总数，避免大容量分片缓存反复全表统计。清理使在途旧写入失效，磁盘失败回源。存储设置显示真实分类用量、支持调节容量、单类及全部清理和音频缓存开关。画布排版、模糊图层等短生命周期渲染缓存保留在渲染器。
- `Core/Cache/AudioCacheLoader.swift` 仅在 Server 成功签发当前播放链接后，对具备明确实际音质的非云盘 HTTPS 音频按需读取 256 KiB Range。经当前链接校验内容长度和 ETag／Last-Modified 后，按身份、曲目标识、实际音质、内容版本与偏移复用片段；无可靠校验信息时仅在当前播放项内缓冲，未支持 Range 或格式时回退直接 AVPlayer，保留 Session、进度、音质和播放状态。HTTP 禁止缓存指令优先，临时链接、私有云盘及用户凭据不落入媒体缓存，不预下载整首。
- 封面磁盘缓存仅接受具有公开音源标识、已知公开 CDN 的无敏感查询 HTTPS 图片；其他图片仍通过统一加载器按响应缓存控制使用短期内存缓存。图片和音频公共 HTTP 缓存规则集中在 `MediaCacheHTTPPolicy`。
- `Core/Playback/PlaybackLinkResolver.swift` 是统一播放取链入口，读取加密启动配置的音源能力及音质目录，使用 `SystemAPIClient.requestRaw` 调用 Server V2 播放代理并解析音源原始响应、实际音质头及错误。仅向系统 API 发送 JWT 和设备凭证；媒体 URL 只在当前播放任务内使用，不持久化或作为公共缓存。游客配额、权限错误由 Server 统一裁决；概念版单次降档由 Server 编排。
- `SongQualityRepository` 按需查询 KG/KL/WY/QQ 单曲音质，KL 通过设备绑定接口获取四态权益，其他动态音源按能力使用 Server 或自有签名网关读取元数据。音质面板展示启动目录映射、实际存在的档位、文件大小/码率及未知状态；查询失败可重试，其他音源使用配置档位。用户选择的具体音源档位和全局默认偏好本地持久化。当前播放切换先获取新链接，保留进度、播停和 Session，失败时保留或恢复原播放项；实际音质以 Server 响应头为准。
- `NativePlaybackService` 联合 `PlaybackQueueState` 与 `AVPlayerAudioEngine`，处理取消旧取链、账号代际切换、播放/暂停、切歌、进度、队列恢复、实际时长、倍速、音量、睡眠定时、系统音频中断和后台控制。播放器 UI 读取统一 `PlaybackStore` 快照；实际播放历史按账号环境隔离。本地文件通过受管相对路径解析直接播放，独立升降调和听歌统计上报尚待接入。
- `Core/Lyrics/LyricRepository.swift` 复用加密启动配置及音乐网关签名，按音源能力获取 KG/KL 的 KRC/LRC、WY 的 YRC/LRC 及各自副歌词、QQ QRC/LRC 结构化响应、其他已启用微服务歌词、云盘受管歌词文本。解析在后台任务完成，`LyricParser` 统一秒级绝对时间、LRC 偏移/多时间戳、KRC 内嵌语言、QQ XML、50ms 精确及 800ms 近邻副行匹配；只缓存当前能力允许的公开歌词文档（SQLite 文件缓存，默认 7 天，服从启动配置的全局／手机客户端开关、来源 TTL 与 epoch），云盘临时地址及歌词不写公共缓存、队列历史或账号数据。
- 原生播放每次选择曲目或自然重复建立独立 UUID Session，暂停、跳播、倍速及音质重载保留 Session，账号切换立即取消旧取链及歌词任务。AVPlayer 每 200ms 校准实际播放位置，使用单调系统时钟限幅 320ms 外推，缓冲和暂停时停止外推。高频时钟样本独立于可观察 UI 快照，歌词视口仅在当前行或间奏变化时更新跟随，高帧率动画限于活跃行，副歌词和间奏独立限帧。锁屏、控制中心和后台通过原生 AVAudioSession / MPRemoteCommandCenter 共用播放状态；当前 Session UUID 可供后续听歌片段上报使用。
- 八种歌词样式共用 `PlayerLyricCanvasViewport` 和 `PlayerLyricCanvasRenderer`。Android 色板、逐字开关、字号、透明度、对齐、模糊强度和帧率设置通过 `PlayerLyricPreferences` 接入 `PreferenceStore`，各样式特效参数由 `PlayerLyricStyleParameters` 管理。设置中心及播放器弹层与实际歌词共用渲染器。画布缓存折行、字素与模糊位图，仅绘制可见窗口，静态区间按下一时间边界唤醒，隐藏或后台时暂停渲染。无时间轴纯文本支持手动阅读，加载失败可重试。
- 通用歌词字号可调 18–64 pt。设置滑块拖动时将调整保留在本地预览，模糊和动效暂时停用，松手提交偏好并恢复动画。预览离开滚动视口时暂停，颜色和透明度变化复用已缓存的歌词排版。
- 非当前行的遮罩和模糊由 `PlayerLyricBlurRenderer` 在后台串行生成并复用位图。长歌词开始浏览时先使用可视行和已有行高，`PlayerLyricTypography` 在后台补齐行高，并保留当前浏览锚点。播放面板覆盖或场景失活时暂停画布及流光动画。
- 进度及音量控件各自更新。AVPlayer 的 200ms 时钟采样仅在连续播放时每两秒校准系统媒体信息，播停、切歌、跳播及倍速变更即时更新。
- `Shared/TrackSourceBadge.swift` 与 `TrackSourcePalette.swift` 共用 Android `SongSourceTagBinder` 的 15 种音源浅色、深色列表及播放页三组边框、背景、文字色。真实曲目优先使用同步音源键，历史及模拟短标统一解析。首页、歌单、搜索、播放、账号和本地曲库共用此组件，按窗口宽度显示普通或紧凑缩写。
- `Core/Playback/PlaybackAudioSession.swift` 在串行后台队列激活和释放系统音频会话。 仅释放本次实际成功激活的会话，冷启动恢复账号时尚未播放则直接跳过。普通暂停立即停止 AVPlayer、发布播放状态与进度，再延迟 350ms 释放 Session；快速恢复取消待释放任务，已经开始的释放与后续激活按顺序执行。切歌、暂停、跳播通过启动版本作废旧激活回调，防止暂停后异步恢复。
- `PlaybackStore` 在初始化时保存服务类型，服务的同步观察回调只接收快照与更新展示状态；执行 mutating 协议命令过程中不再次读取服务 existential，避免账号恢复及播控同步回调触发 Swift 独占访问异常。
- `Core/Models/ArtworkReference.swift` 统一解析同步封面的原始地址、尺寸模板、coverSize、相对地址和 CDN 尺寸，`Core/Images/ArtworkLoader.swift` 共享封面加载、候选回退、降采样、同地址在途请求及分级缓存；`ArtworkImage` / `MusicArtworkView` 在列表、详情、迷你条及全屏播放器共用。`MusicSource` 统一完整/短标签，遵循 [客户端音源标签](../agents/SOURCE_BADGES.md)，同步数据保留原协议键、播放标识和白名单扩展字段。

## 构建与验收

- 用支持 iOS 26.2 SDK 的 Xcode 打开 `PisaMusic.xcodeproj`，选择 `PisaMusic` Scheme 和 iPhone / iPad 模拟器运行。
- 真机打包使用 Xcode 的 `PisaMusic` Scheme，Release 配置由工程的 `MARKETING_VERSION` 管理版本。 供外部重签名的 Debug IPA 构建命令使用 `ENABLE_DEBUG_DYLIB=NO`，生成独立主可执行文件；打包去除 AppleDouble 文件，保留相同 Debug 环境与 Bundle ID。仓库 GitHub Actions 流程见 [GitHub Actions 流水线说明](../.github/workflows/README.md)。
- UI 调整时可打开 `PisaMusic/App/ContentView.swift` 的 SwiftUI Canvas（Option + Command + Return），选择横竖屏、轻量首页、搜索或搜索结果预览。使用 Canvas 设备选择器切换 iPhone / iPad，静态检查时使用 Selectable 模式。Debug 支持 `--preview-page=playlist` / `library` / `search` / `searchResults` / `player` / `radio` / `discover` / `settings` / `redemption` / `thirdPartyAccounts` / `localMusic` / `cloud` / `contactAuthor` 启动参数以便截图。iPad Debug 可追加 `--preview-phone-layout` 启用 iPhone 布局预览。
- 仓库根目录编译命令：

  ```sh
  xcodebuild -project ios/PisaMusic.xcodeproj -scheme PisaMusic -configuration Debug -destination 'generic/platform=iOS Simulator' -derivedDataPath ios/DerivedData CODE_SIGNING_ALLOWED=NO build
  ```

- 基础验收覆盖 iPhone 竖屏及横屏、iPad 横竖屏及分屏窗口，Tab 切换与各自返回栈、迷你播放器展开与队列弹层、浅色/深色和大字体。
- 迷你播放器验收覆盖 iPhone 封面与播控比例、iPad 宽窄窗口切换、平板按钮顺序与状态、更多菜单及队列弹层，以及 iPhone 果冻形变、iPad 整页位移、短拖回弹和快速下拉收起。
- 歌词页验收覆盖 iPhone 390×844 pt 预览及真机、iPad 分栏，逐个切换音译／译文并确认进度保持，检查歌词羽化底边与进度、播停、音量互不重叠。验证歌词区上下滚动、逐行点按跳播、三秒回跟、纯歌词点按恢复、从把手和分栏封面与播控留白下拉、逐字切歌与系统减少动态效果。
- iPad 搜索验收覆盖切换搜索 Tab 后键盘保持收起、聚焦与收键盘联动顶部导航、切换音源和分类、详情返回，以及搜索期间缩入窄分屏。
- `Core/Downloads/` 提供下载管理、`SongDownloadAPI`（V2/V3 预检与取链、409 配额快照解析）、`BatchDownloadPolicy` / `SongDownloadPrecheck` / `SongDownloadQuotaPresentation`（对齐 Android 的批量上限、游客登录引导、单日硬上限与常规/永久配额不足中文提示）、`DownloadAudioSniffer`（音频容器嗅探与安全文件名）、`DownloadStreamTransfer`（后台串行块级流式下载与节流进度）及 `DownloadManager`（2 并发 FIFO、Range/If-Range 断点续传、歌词旁路 LRC 写入与本地曲库刷新）；SQLite v3 新增 `download_tasks` 与 `local_music_links`，`SystemPlaybackLinkResolver` 在未显式指定在线音质时优先命中已下载本地副本离线播放（`LyricRepository` 在线取词失败时回退同目录 `.lrc`）。游客播放取链返回 403 `GUEST_PLAYBACK_QUOTA_EXCEEDED` 时由 `ContentView` 在前台弹出「播放次数已用完」引导登录对话框（后台切歌命中时缓存待回前台弹出一次），409 `GUEST_PLAYBACK_QUOTA_BUSY` 仅提示稍后重试。`Features/Downloads/` 提供 `DownloadsView`（`AppRoute.downloads`）、`DownloadRequestSheet`（单曲动态音质、批量预检与内嵌配额弹窗）及 `DownloadQuotaSheet`，统一接入单曲菜单、播放页、批量菜单与「我的」下载卡片。
- `DownloadStreamTransfer` 先核对 .part 文件校验标记、206 的字节范围和总长度，再追加正文，完成前校验字节数。暂停及删除等待旧执行退出后释放并发槽位，世代标识隔离进度回调。后台 `DownloadFilePublisher` 串行移动文件，同名音频和歌词使用独立名称，完成态和本地关联在同一 SQLite 事务提交。
- SQLite v4 为下载批次增加账号绑定并保留 v3 记录。换号暂停未完成的任务，继续时使用当前账号预检；旧批次失效后自动重建一次。下载管理按任务 ID 读取对应的本地音质及歌词，共享云盘下载亦可离线播放，同步收藏仍沿用音源及曲目 ID。
- `AccountLibraryAPI` / `AccountLibraryStore` 补全协议 2 `favorite_playlist` 收藏/取消、`user_playlist` 创建/改名/加歌（最后新增曲自动封面）/删歌/排序（`librarySort` 可用时推送 `library_sort`，否则更新 `sortOrder`）与 `baseVersion` 冲突基线；`AppRouteDestination` 将 `favorite_playlist` 分发至 `SearchCollectionView` 加载真实远程曲目；`AddTracksSheet` 与 `MusicCollectionView` 同步支持账号云端歌单与设备本地歌单。
- 云端歌单写入按操作 ID 核对服务端 `appliedItems` 和 `rejectedItems`，分块排序在最终回执确认后报成功，拒绝或部分成功时刷新当前账号快照。下载管理的滚动内容宽度上限为 680pt，随 iPhone 和 iPad 详情抽屉收窄。
- `Core/Account/ThirdParty/` 接入真实三方音乐账号（对齐 Android 7 个平台与存储隔离）：`ThirdPartyModels` / `ThirdPartyCookiePolicy` / `ThirdPartyVaultStore`（全部凭据与 KG/KL 设备绑定仅加密保存在当前环境 Keychain；KG/WY/KL 设备全局共享，QQ/咪咕/5sing/千千按 Pisa 系统账号隔离）；`KGNativeAuthClient` 直连官方 HTTPS 实现 KG/KL 扫码、短信（含 `34175` 多账号选择、风控提示）与 V3 设备注册（`dfid`）；`ThirdPartyProxyAuthClient` 复用 `GatewaySigner` v2 实现 WY/QQ 扫码与短信；`ThirdPartyAccountValidator` 提供 KG/KL/WY/QQ 在线校验、VIP 联合判定及 20~25天 / 30~170天 / 48~68h 续期（KL 不自动续期，微信登录仅校验不续期，网络异常保留原状态）；`ThirdPartyWebLoginSheet` 使用非持久 `WKWebView` 与 HTTPS 域名白名单提供 WY/QQ 兜底及咪咕/5sing/千千网页抓 Cookie（千千额外读取 `localStorage`）。「我的」平台标签实时展示三方登录状态，三方歌单导入在真实模式保留待接入提示。
- 三方账号仓库由 `PisaMusicApp` 统一持有。登录弹层使用独立 `ThirdPartyLoginAttempt`，同平台新登录、清除、切换账号同步作废旧请求，登录取消及切换方式取消当前任务。自动校验和手动刷新共用批次和逐平台任务；Keychain 读写由 `ThirdPartyVaultStore` 后台串行执行，成功后才发布账号状态，错误由界面提示。
- 使用 Xcode 文件系统同步组自动发现 `PisaMusic/` 下的 Swift 文件，构建产物不入库。
