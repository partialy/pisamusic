# 账号、网络与诊断

入口见[模块规范](../AGENTS.md)。源码路径沿用模块相对路径或显式仓库路径。

## 酷狗概念版

- KL 歌曲可收藏、加入自建歌单、分享和一起听。收藏、歌单、房间队列保留原 FileHash、毫秒时长及专辑标识。听歌足迹使用 KL 标签，查看歌手复用 KG 歌手主页，NFC 单曲使用 `kg-lite` 与原 FileHash。

- 搜索以 `KG_LITE` 独立显示 `KL` 标签。`network/repository/KgLiteRepository.kt` 请求专用服务；`player/KgLiteSinglePostResolver.kt` 使用系统取链代理单次提交，按响应头确认生效音质。播放缓存与标准酷狗隔离，音质面板按需读取四态，支持能力和字段见 [播放代理](../../server/apidoc/music/playbackProxy.md)。
- 下载按 Bootstrap 能力和可下载音质目录开放，`download/DownloadUrlResolver.kt` 复用预检与取链协议。下载任务库 V9 保留时长，复用现有扩展字段保存 `album_id`、`album_audio_id`，恢复或重新预检时一起传给 Server。
- 歌曲分享沿用 Pisa Music 扫码入口。`share/ShareModels.kt` 和 `activity/ShareDetailActivity.kt` 保留 `kg-lite`、曲目时长及专辑标识。播放歌词、下载逐字词和逐行词均按概念版 FileHash 复用标准酷狗歌词接口，本地缓存按歌曲源隔离。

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

- `SystemEncryptionInterceptor` 只用于 App 自有后端请求（`SystemApiService`、H5 代理、原生反馈与投稿提交链路），不得用于第三方音乐接口或文件资源直传。
- 系统服务端请求统一升级为 **V2 协议**（`x-pm-enc-ver: 2`、`x-pm-enc-platform: android`、`x-pm-random`、`x-pm-ts`、`x-pm-nonce`、`x-pm-sign`），全部 SHA-256 / HMAC-SHA256 / AES-128-GCM（含 AAD）加解密与签名下沉至纯 C++17 NDK 动态库 `pm/app/src/main/cpp/`（`libpm_crypto.so`，仅导出 `JNI_OnLoad`，通过 `NativeCryptoBridge` 动态注册）；主密钥由分段混淆 Pepper 与 Native 直接读取的 APK 签名证书 SHA-256 + 包名混合派生，并经 `x-pm-server-time` 响应头自动校准本地时钟偏移。Release 变体通过 `app/src/release/res/xml/network_security_config.xml` 保持仅信任系统 CA（禁用户自有 CA）且自家 `partialy.cn` 域名禁止明文降级。
- `NetworkModule` 的所有 HTTP 日志统一由 `createHttpLogger` 创建：Release 为 NONE，Debug 仅用于调试且必须隐藏 Authorization、x-pm-device-token、x-pm-random、x-pm-sign、x-pm-nonce、Cookie、Set-Cookie，禁止在日志中同时输出系统密文及其解密随机头。
- 服务端 V2 加解密、明文路径、时间戳校验、先验签后写 nonce 防重放及 V1 受控兼容逻辑位于 `../server/src/crypto/encryptionV2.ts` 与 `../server/src/middleware/encryption.ts`。
- `GatewaySignInterceptor`、`GatewaySigner` 与 `CookieRequest` 的第三方网关 SHA-256 / HMAC-SHA256 计算及默认兜底密钥均已下沉至 `libpm_crypto.so`（`NativeCryptoBridge.signGateway` / `sha256Base64`），Kotlin 层不再保留明文默认密钥。
- KG / WY / KW 第三方源 API 不使用系统 AES-GCM 客户端，但可能使用网关签名。

## 启动本地模式补充

- `SplashActivity` 启动检查遇到没网、服务不可用或服务端 `appAvailable=false` 时进入本地模式，由 `MainActivity` 以非阻塞提示告知用户；设备封禁仍必须阻止进入。
- 已接受协议的 Splash 启动 server bootstrap 总等待预算为 10 秒；页面停留超过 3 秒时显示原生“本地模式进入”按钮，点击后立即以本地模式进入，并继续保留冷启动扫码链接传递。
- 设置-关于页（`SettingAboutFragment`）通过 `GET /api/config/about` 一次性合并拉取应用信息、联系方式、服务协议与隐私政策，点击三项入口均复用 `PmBottomSheet` + `PmSheetLayout`（固定底栏、仅内容区滚动、85% 高度上限）弹出展示：联系我们复用 `AnnouncementContentRenderer`（支持加粗、颜色、换行、点击复制与图片，不再依赖动态配置 `pm-contact-us` 与 WebView），服务协议与隐私政策以纯文本带换行展示。Splash 的协议同意与软件不可用提示使用 `PmMinimalDialog`；更新提示仍保留现有 HTML sheet。

## 全局异常处理补充

- Android 全局未捕获异常统一由 `cn.partialy.pm.utils.GlobalExceptionHandler` 处理，并在 `App.onCreate()` 中通过 `GlobalExceptionHandler.init(this, BuildConfig.DEBUG)` 初始化；不要在 `App` 或 Activity 中再次调用 `Thread.setDefaultUncaughtExceptionHandler` 覆盖它。
- Debug 与 Release 模式均启用主线程 `SafeLooper` 防闪退保护（对 `OutOfMemoryError`/`StackOverflowError` 或 2 秒内连续主线程抛错 >= 5 次触发熔断交还系统，避免死循环假死）。未捕获异常（`uncaught_main_crash` / `uncaught_bg_crash`）以统一 `eventId`/`traceId` 实时写入 `pm_logs.db`（`log_events`）并携带完整脱敏堆栈、线程与触发方法行号，同时同步写入 `CrashSpool` 兜底（同 `eventId` 主键去重）；`recordHandledException` 优先直写 `PmLogger`，仅未就绪时回退 `CrashSpool`。Debug 模式通过 `PmMinimalDialog` 展示可滚动、可选择、可复制的堆栈弹窗；Release 模式不暴露原始堆栈，仅在主线程异常恢复时以 5 秒冷却弹轻提示。
- `PmMinimalDialog` 的长文本、可选择文本和按钮点击后不关闭能力用于异常弹窗等特殊场景；普通确认弹窗继续保持默认居中短文案和点击按钮关闭的行为。

## 账号手机号与操作加载态补充

- `AccountProfileActivity` 支持选填或清空性别和生日，再用原资料页保存入口提交。请求省略未改字段，清除时传 JSON `null`。账号封禁的登录与启动提示按到期时间区分临时和永久封禁，启动时清理对应本机登录态。见[账号契约](../../agents/CROSS_MODULE.md#账号权益与同步)。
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

## P1 账号关系与 LOCAL 跨端占位（2026-11-14）

- `pm_local_music.db` 源码版本 V15：`AccountLibrarySchema` 在 OpenHelper 升级事务内无损重建账号复合键，旧数据全部归未关联空账号，不推断历史归属。自建歌单主键 `(owner_account_id,id)`；曲目主键 `(account_id,playlist_id,song_type,song_id)`；收藏歌曲/歌单主键分别增加 `account_id`，关系与收藏时间互不覆盖。旧播放 ID、顺序、payload 及原关系保留，同 UUID 的未关联原件与云端账号歌单可共存。
- `LibraryAccountScope`、`AccountSessionStore.libraryBoundary/libraryGeneration` 统一账号切换与 manager 缓存刷新；账号 seed/reconcile/pending/Flow 均只处理该账号，A→B→A 的迟到同步结果不回写。普通登出不清其他账号数据；旧 JSON 只做一次迁移或显式备份，不再运行时写镜像回灌。
- 登录/注册后由 `UnassociatedLibraryImportPrompt` 明确确认，设置“收藏与同步”保留手动导入入口。`UnassociatedLibraryImporter` 在同一写事务内幂等合并收藏，并为未关联歌单创建新 UUID 账号副本与 outbox；原件保留，账号/代次变化拒绝确认结果，取消后不自动合并。
- `local_sync_track_map` 长期保存原播放引用到 `deviceScopeUuid:localSongUuid` 的私有映射；设备 scope 首次优先长期设备 UUID，非法时持久化别名，不随重注册或扫描删除重建。LOCAL `id/urlParam` 仅传 UUID:UUID；公开名称允许 AC/DC 等普通斜杠，真实路径/URI、播放链接、歌词、鉴权及本地封面不得发送；不按名字/时长匹配异机文件。
- LOCAL 明确时长字段为 `durationMs`；扫描和已下载读取等已知生产者同时生成毫秒字段与本机秒 `SongInfo.duration`。旧未知 LOCAL duration 不猜单位、不批量改写；解析优先明确毫秒并转换为秒，在线旧 duration 维持原语义。
- 接收 LOCAL 时按私有映射恢复播放引用并核验文件可读性；无映射保留逻辑 ID 占位，有映射但缺文件同样不可播。统一歌曲行灰态及“当前设备无文件”；`SongInfo.availableForPlayback` 贯通 MusicController、PlaylistManager、PlayUrlGetter、MediaItemFactory 的单曲/队列/批量入口，逻辑 UUID 不会被当文件地址。LOCAL 下载/一起听禁用规则保留。
- `sort_order` 保留既有顺序，新增 `sort_version/track_key` 按顺序、权威 change.version、稳定 key 排列；缺/null 不覆盖已存顺序。真实新增和显式替换才产生准确顺序事件，seed 不重报全量排序；同设备回声只确认权威排序版本，不覆盖本机元数据，曲目等量更新由本机 revision 通知 Flow。父删除与本机 tombstone 防迟到子项复活；create/add/update/remove/replace 的 DB 与 outbox 共用连接/事务，提交后发布内存与 Flow。
- `coverResource/coverPreset` 保留缺失与显式 null 的区别；修改名称/描述不清资源，切封面或最后真实新增的有效远程图显式清互斥扩展；LOCAL/重复/缺图不改封面。旧封面清理检查全部账号及未关联引用。P1 只保留资源字段，账号上传队列与资源生命周期接入见下方 P3 规范。

## 投稿人身份与三方账号投稿（2026-12-06）

- `PublicUser.isContributor` 仅作为纯投稿人身份展示（不授予或修改 VIP 权限、音质及配额）；`MineRefreshedFragment`、`MineFragment` 与 `FavoritesSyncSettingsFragment` 在有效状态旁展示「投稿人」徽章。
- `ThirdPartyAccountsActivity` 与 `MusicCredentialContributionRepository` 接入 `/api/music-credentials/precheck` 预查、UUID 幂等键投稿、撤回及 `mine` 列表；账号卡片展示轻量投稿状态，我的投稿弹窗支持查看近期奖励明细。

- 网关签名拦截器与 CookieRequest 统一使用 HTTP 请求头 `res-dec: 1`，签名前移除 URL 中的同名协议参数，防止 Python 原生接口严格参数校验返回 422。

## 独立日志数据库与全链路诊断（PM Logger V1，2026-12-07）

- 2026-12-22 调整采集：日志中心固定展示网络请求、代码报错、播放错误、下载错误，兼容既有数据库和旧分类。业务 HTTP 只在统一拦截器记录，INFO 保存实际请求摘要，ERROR 只保存 HTTP >=400，图片、CDN 音频和文件传输绕过。清理通过单写线程丢弃待写队列、取消进行中的通用上报并清除所有诊断表、旧库日志表和崩溃缓存，逐表计数归零后才算成功。
- 2026-12-27 日志体系对齐与门禁收口：全部日志仅落库 `pm_logs.db`（不额外写本地 `.log` 文件）；`PmLogger` 放开 `SYSTEM`（`WARN`+）并将单事件 `payloadJson` 上限提升至 32 KiB、堆栈采集上限提升至 12 KiB。`LogFieldPolicy` / `LogSanitizer` 扩展敏感凭据脱敏（`authorization`/`Bearer`/`Basic`/`cookie`/`MUSIC_U`/`token`/`password`/`secret`/`signature`/`dfid` 等保留字段名并打码为 `[REDACTED]`），保留异常类名、业务码与完整调用堆栈。`LogQueryRepository` 修复 `log_events` 的 `uploaded` 状态关联查询，并为历史崩溃补查 `stack_trace`、移除 `requestUrl` 透出。`LogDisplayFormatter` 彻底去除日志中心 URL/域名/IP/路径暴露且不误杀 Java/Kotlin 异常类名。`LogCenterFragment` / `LogCenterViewModel` / `LogDetailBottomSheet` 彻底移除日志导出按钮，且仅 `BuildConfig.DEBUG` 允许查看日志列表与详情（程序报错展示完整堆栈并支持复制堆栈）；Release 发行版不查询也不展示任何日志明细，仅显示容量环与总条数/待上报数统计并保留「清理」与「上报」操作。

- 新增独立 SQLite 数据库 `pm_logs.db`（`logging/db/LogDbOpenHelper.kt` V1，WAL + `foreign_keys=ON`）与统一异步批写引擎（`logging/PmLogger.kt` + `LogDispatcher.kt` 2048 有界队列 / 256 高优保留 / 50 条或 1s 批写），严格 best-effort 不阻塞主线程与音视频回调；崩溃通过 `CrashSpool` 原子落盘并在下次启动幂等导入。
- 既有四张诊断表（`playback_fault_logs`、`playback_fault_state`、`playback_diagnostic_events`、`playback_source_traces`）由 `LegacyLogMigrator` 在后台按主键分批幂等迁移至 `pm_logs.db` 并保持原 DTO 与接口兼容，日常迁移只读业务主库的旧诊断表，手动全量清理时清空旧表记录。`backup_rules.xml` 与 `data_extraction_rules.xml` 已排除日志库与应急目录。
- 网络日志只写方法、域名、路径、状态和耗时等摘要字段。业务错误与代码报错按现有脱敏策略保存诊断字段。访客仅可本地查看、导出、清理，账号日志按 `account_scope` 隔离，切号或登出取消旧批次。
- 搜索、账号和取链等业务 HTTP 共用 `NetworkLogInterceptor`，独立客户端也从请求层接入。上报请求绕过采集，防止上报递归。
- 入口整合在「设置 → 日志与诊断」与独立 `LogCenterFragment`（统一使用方案 A 无框直铺焕新布局 `activity_log_center_refreshed.xml` / `item_log_entry_refreshed.xml`，Keyset 分页、分类/等级/Trace 筛选、基于 `PmSheetLayout` 固定底栏的 `LogDetailBottomSheet` 链路详情、单链路上报、SAF ZIP 导出与全量清理）；`FeedbackFragment` 新增默认关闭的「附带近期脱敏诊断日志」开关，仅关联脱敏批次 `batchId` 且失败不阻塞反馈提交。
- `BootstrapConfigData.loggingPolicy` 随启动配置持久化至 `BootstrapRuntimePrefs` 并映射到 `ConfigManager.RuntimeBootstrapState`，由 `App.kt` 订阅并原子更新 `LogPolicyStore`（强制钳制编译期硬上限、正式包禁止持久 DEBUG），同步驱动 `LogUploadScheduler`（WorkManager 周期 + 15s 防抖错误触发，严格校验过期时间、未来事件窗口与 UTC 每日条数/流量预算）。事件字典见 `../docs/2026-12-07/PM日志事件字典V1.md`。

### PM Logger V2（2026-12-11）

- 网络诊断统一使用 NetworkLogInterceptor 和 DiagnosticClient，按 HTTP 状态码记录轻量摘要，禁止保存请求和响应正文。保留 res-dec: 1，系统持久诊断位于 AES 外层。
- 业务协程使用 diagnosticScope 或 withPlaybackDiagnosticScope；OkHttp Call 创建时固定账号、TraceId、独立 SpanId 和 parentSpanId，禁止普通 ThreadLocal 或全局可变 Trace 跨协程。独立执行器必须传不可变 LogTraceTag；公共请求缓存的合并请求只归属实际发起者。
- LogDetailBottomSheet 支持复制当前 JSON/完整 Trace JSON 数组和 Trace ID，时间线点击切换，复制不关闭，Android 13+ 不重复弹提示。
- P0/P1 已合并：MediaItemFactory 准备媒体项建立诊断根链路，PlaybackSourceResolver 的独立协程继承不可变 Trace 上下文，OriginUrlRegistry 在业务层捕获诊断 Tag，RefreshingOriginDataSource 使用该 Tag 关联真实 CDN 请求和源站地址刷新；缓存读取回调使用显式 Tag，切号后不复用旧账号 Trace。五个 media_cache_* 事件仍由物理缓存模块触发。

### 播放队列历史与排序
- 统一使用 QueuePanelController；主队列与插播队列分别排序，拖拽提交时校验 queueRevision，主队列通过 Media3 moveMediaItem 保留播放状态。
- QueueHistoryRepository 独立 SQLite 保存最多 100 个本地队列快照；切换或清空前捕获旧队列，成功后归档；恢复按歌曲身份、进度和插播顺序还原。一起听期间禁止本地排序及历史恢复，房间队列不归档。

- 萤火计划独立原生页面 CredentialContributionLoginActivity（三栏贡献榜、我的、明细）；授权先明确同意用途，扫码、相册保存及可选短信登录使用 Server 专用会话，禁止访问本机三方 Cookie、保存登录二维码到普通图片缓存或记录授权接口日志。三方账号不再提供投稿按钮/邀请。

## 萤火计划音源凭证刷新（2026-12-10）
- Server 确认可用后安排托管凭证任务。授权结果可选 refreshScheduled，「我的」读取账号可选 refresh_next_run_at 并区分已失效和已停用。旧 Server 仍显示复检信息。客户端只接收状态和时间。

## 萤火计划奖励记录（2026-12-08）
- 萤火计划「明细」Tab 查看已发放奖励；MusicCredentialContributionRepository.rewards 调用 /api/music-credentials/rewards/history，offset/limit=20，校验账号世代，不将旧 /mine 的奖励草稿当作已发放记录。

## 原生签到记录与永久额外配额（2026-12-10）

- `DiscoverCheckinSubFragment` 永久额外配额入口打开 `ExtraQuotaHistorySheet`，复用 `bottom_sheet_checkin_history.xml` / `item_checkin_history_row.xml`，独立读取当前账号配额快照，显示来源、北京时间、正负变动及变动后余额，20 条分页、滚动/点击加载、空态与重试；`SongDownloadQuotaRepository` 通过 `DeviceBoundSystemRequest` 查询现有 `GET /api/song-downloads/extra-logs`，仅登录账号，按账号 ID/代次隔离，退出或切换账号关闭流水，不持久化记录。签到记录取消全部/VIP/下载三态筛选，保留汇总与奖励胶囊；日历日期水平居中，已签勾缩小并放到奖励文字后方，七列等宽避免窄屏越界。

## 原生兑换码中心 V1（2026-12-10）

- `RedemptionCodeBottomSheet` / `RedemptionRepository` 使用现有系统加密接口及账号身份校验；兑换码 trim/大写，防重复提交，401 单次刷新重试，成功后刷新账号权益，配额由原有业务按需查询，不为无配额展示的兑换 Sheet 单独拉取。游客登录回流保留输入，不自动消耗兑换码。
- 兑换入口统一打开原生 Sheet；输入框内粘贴/清空，兑换按钮下说明及记录；不展示账号摘要和配额。说明独立复用公告长文本 Sheet，兑换记录复用签到记录容器与分页布局（左奖励类型/脱敏码、右奖励/时间，账号变更关闭并丢弃旧响应）；规则 HTML 仅转为文本，不执行脚本；加载态复用品牌动画。配额弹窗、个人资料及 `open_page?page=redemption` 为原生入口。

## KLAUTO（原概念会员 V1）

- 本地 KLAUTO（原“概念会员”）凭据按设备和三方 userid 独立存储，不绑定 Pisa Music 登录态，不写明文、日志或通用同步；已有 DFID 与设备字段在刷新中保留，不自动轮换。KLAUTO 与萤火计划完全独立，不接入萤火投稿或服务端同步。
- 扫码登录、短信验证码登录（`ConceptVipSmsLogin`）、Token 续票（`ConceptVipTokenRefresher` + 独立状态库 `ConceptVipRefreshStore`）、V3 设备注册与官方直连领取（`conceptvip/api/ConceptVipCheckinApi.kt`、`conceptvip/checkin/ConceptVipCheckinRunner.kt`）统一采用概念版 `3116/11440` HTTPS 直连协议（不走 Pisa Server），复用账号 `KUGOU_API_MID`、`uuid="-"`、酷狗网关请求头与概念版签名/RSA 公钥：`dfid` 补齐（V3 优先、V1 回退）→ `get_my_info` 验活（支持当日最多 1 次失效自愈续票）→ 听歌上报 → 最多 8 次广告上报（每次成功随机延迟 25～34 秒，`30002` 提前终止）→ `get_union_vip` 决策 → 领一天概念 VIP（`source_id=90139` + `receive_day`）→ 升级超级 VIP → 刷新权益并落库。
- 本地领取历史存放在 `noBackupFilesDir/concept-vip-records.db`（`ConceptVipHistoryStore`），支持从官方 `get_month_vip_record` 按月补缺且过滤未来日期；执行日志按北京时间分天存放在 `noBackupFilesDir/concept-vip-logs/`（`ConceptVipLogArchive`，保留 30 天，无凭据），通过 `ConceptVipRunLock` 与 `ConceptVipLogBus` 实现进程级互斥与实时日志流。
- 后台调度与手动后台执行统一由 `AlarmManager` 精确闹钟（`ConceptVipAlarmScheduler` 支持时间窗口每日随机抽签与固定时刻，抽定时刻持久化、Android 12+ 精确闹钟自动降级）+ `ConceptVipBootReceiver` 开机重排 + `ConceptVipCheckinService`（`dataSync` 前台服务，承接手动点击领取 `startManual` 与定时/启动补领，带 `PARTIAL_WAKE_LOCK`、60 秒等网、进度取消通知、周日/超 6 天自动续票及 `NonCancellable` 续排）+ `ConceptVipStartupCoordinator` 协作；手动领取默认发送系统结果通知（不受自动设置通知开关限制），并由 `ConceptVipBannerDispatcher` 在 App 前台或系统通知未开启时弹出 `PmNotificationBanner` 结果卡片（点击直达 `ConceptVipActivity`）。
- UI 由 `activity/ConceptVipActivity.kt`、`conceptvip/ui/ConceptVipLoginSheet.kt`、`conceptvip/ui/ConceptVipAutoSettingsSheet.kt`、`conceptvip/ui/ConceptVipCalendarSheet.kt` 承载（页面只负责派发指令与订阅 `ConceptVipRunLock` / 带递增序号的 `ConceptVipLogBus.sequencedEvents`，返回首页不取消后台领取，重进自动展开日志并无缝衔接）；当前进度与联调记录见 [概念会员 V1 开发与对接记录](../../docs/2026-12-12/概念会员V1开发与对接记录.md)。

### V4 公共查询首批（2026-12-14）
- KG/WY 歌单搜索、分类查询已接入 V4 统一路由（PLAYLIST_SEARCH、PLAYLIST_CATEGORIES），正常模式仅官方，Proxy 模式使用匿名旧代理；路由代次与缓存隔离，不自动回退。其他歌单业务按逐项验证迁移，KW/W/WN 保持原路径。
- 新增公共官方查询必须先保存脱敏的真实接口成功及失败/空结果证据，未验证的能力不提前登记为直连。普通搜索仅明确网络或可恢复 HTTP 错误允许兜底，未知异常不兜底；评论、歌词、下载音质请求返回时核验路由代次。

### V4 公共查询收口（2026-12-14）
- `ExactSongMetadataRepository` 的 KG/KL Hash-only 元数据走 `NativeMusicClient.exactKgHash`：先用 KG 官方 HTTPS Hash 查询确认音频身份，再用官方搜索精确 Hash 补全专辑与 MixSongID；`KgExactHashMapper` 拒绝不匹配或歧义，KL 保留 source、Hash 和 album_id/album_audio_id。Proxy 模式使用既有详情接口，缓存按源与路由代次隔离。
- KG/WY/QQ 公开歌单搜索、分类、推荐、详情/曲目与歌手专辑已按验证子路径接入；QQ 数字专辑 ID 先通过详情核验 MID，再读取曲目。匿名首页 KG 卡片 3/4/5 和 WY 每日公开新歌按路由切换；会员卡片、个人推荐、账号和取链不迁移。KG 每日推荐匿名官方未通过（200103）、WY 匿名相似歌手未通过（301），保留原入口。未发现独立音乐榜单页面，不新增。KW 全部原样。
- 真实接口样本、剩余边界和测试见 V4 实施记录；当前实机与最终 Android 构建待验收。

- V4 收尾：公开歌单 publicOnly 贯穿详情、批量曲目加载与转本地歌单，不持久化为私人歌单属性；KG 歌单广场使用上游 has_next，不按单页条数推断分页结束。

## KL 三方账号与 KLAUTO 双向导入

- KL 三方账号独立使用 noBackupFilesDir/kl-personal-accounts-v1.enc、独立 Android Keystore alias、kl-personal-refresh-state.json；KLAUTO 保留原加密库及状态库。扫码/短信登录、刷新、删除、补绑均只作用当前库。禁止将两库加入通用 Cookie 同步或萤火投稿。
- 三方账号页 KL 入口打开 ConceptVipActivity 的 personal 账号管理模式；KLAUTO 保留领取、日志、日历和调度。两页均可显式从另一库选择账号导入。按 userid 匹配并提示覆盖；来源与目标凭据世代均需匹配，完整复制 Token/DFID/MID/UUID 等凭据，不混用设备字段，保持目标账号的自动设置与历史记录，不自动启用新账号的领取。
- 评论与侧栏 L 登录状态仅使用 KL 三方个人库，已知过期排除；旧 KLAUTO 账号须用户手动导入，不自动迁移。KLAUTO 运行中拒绝导入到 KLAUTO。

### 2026-12-14：V4 个人凭据与账号级设备绑定
- 合入 client-native-comment-write-v1（1dc99c7e），当时评论写入仅供 Debug 联调。
- KG/KL 设备绑定唯一键为 source + upstream userid；同源同账号复用首个有效 DFID/MID/GUID 元组，不同账号及 KG/KL 之间禁止复用 DFID。设备库仅保存设备身份，不保存 Token；并发注册串行/合并。已有两套 KL 账号库先检查旧绑定；历史注册顺序未知时采用首个有效旧绑定。账号冲突拒绝复用。
- PM 三方登录、原生查询、评论、云盘、萤火本地登录投稿及 KLAUTO 接入统一绑定；Yixi 个人账号及 KLAUTO 接入。Yixi 萤火当前仍为 Server 登录模式，其服务器设备注册不属于客户端设备库。
- 网易云主评论的推荐按数字偏移分页，热评使用 `normalHot#` 加偏移，最新使用时间游标，缺失时取上一页末条评论时间。楼中楼沿用独立的回复时间游标。实现见 `network/nativeapi/NativeMusicClient.kt` 和 `network/comment/SongCommentRepository.kt`。
- KG/WY/QQ/KL 原生业务请求复用对应个人登录凭据，不使用投稿池或 KLAUTO 的 Token。KL 通用读取选择稳定的有效个人账号，评论支持显式账号选择。公共请求缓存不依赖登录状态，按现有音源、资源、路由代次与 TTL 规则复用；登录态评论、个人推荐等账号专属数据不进入公共缓存，账号变化由相关业务拒绝旧结果。匿名请求保持原有协议；CDN 不转发个人 Cookie。WY 推荐已登录分支改走原生。
- KG 每日推荐既有匿名 200103 阻塞尚未消除，仍按原边界保留；真实登录态官方验证及双端完整构建待集中验收。新增合成账号隔离与并发复用测试，不使用真实凭据。

## 自定义音源取链探测

- `customsource/` 负责注册表、预览确认、musicInfo 严格转换和 Provider 路由。引入脚本时通过隔离初始化记录声明能力。脚本仅在非导出隔离 Service 执行，网络由安全代理处理。播放和下载使用独立安全媒体传输。
- 新脚本确认导入后自动发起一次检测，详情页也可手动发起。`CustomSourceTestCoordinator` 在应用进程内串行调度，同一脚本版本在排队或运行时不重复启动。退出页面后继续执行，重开详情可见进度与结果。更新或删除前一个版本后不展示旧结果。结束后前台发通知卡片，应用在后台时走系统通知权限和渠道。可用数按成功的平台计，平均耗时按各可用平台成功那次的耗时计算。
- 测试逐个处理已声明平台，使用最低声明音质，从三首固定样本随机抽取两首不同的歌。第一首取链成功即结束该平台，失败则试第二首。KG、QQ、MG 按精确 ID 尝试补充协议字段，元数据查询失败仍使用已有样本字段执行。检测结束后，`CustomSourceStore` 按脚本 ID 和版本原子保存结果到应用私有目录，重启后异步读取当前版本。保留可回滚版本的结果，删除脚本或淘汰旧版本时清理。结果不含媒体地址，不写入音源熔断状态。
- 每次探测使用现有 30 秒隔离运行预算。结果中的 TTL 是成功那次隔离取链耗时。探测在取得合规格式的链接后结束，不读取媒体流。超时、网络失败和脚本错误以中文显示，外部取消保持取消语义。协议见 [自定义音源说明](../../shared/custom-source/README.md)。
- 自定义音源计次：本地脚本播放与下载不计次，仅 Server 代理取链沿用现有成功计次。下载模式独立，默认 builtin；混合批次在 worker 中逐首按设置串行取链，仅 Server 候选进入预检，纯内置批次沿用旧预检。自定义资源身份锁定，保留权限校验，不复用代理缓存/断点，恢复从零下载；不开发自定义下载断点续传，不保留其续传校验器；本地播放暂不写物理缓存。
