# 曲库、下载与同步

入口见[模块规范](../AGENTS.md)。源码路径沿用模块相对路径或显式仓库路径。

## 本地数据

- 下载换源 V3：按启动配置 `downloadProtocolVersion` 协商预检与取链，任务持久化协议及实际资源身份（任务库 v8），仅详情显示实际音源标签与音质；传输按实际音源发请求，歌词、封面和标签仍使用原曲。旧任务继续 V2。共享规则见 [下载契约](../../server/apidoc/songDownloads/overview.md)。
- 下载任务以 `pm_download_tasks.db` 的 `download_tasks` 表为主存储，由 `DownloadTaskRepository` 管理；“我的 → 下载管理”分为下载中与已完成，支持搜索和批量删除。选择一并删除文件时，只删除任务精确记录的音频、`.part` 和同目录歌词文件；物理删除失败必须保留对应任务记录，便于用户重试。
- 自建本地歌单及其歌曲关系以 `pm_local_music.db` SQLite 数据库为主存储，由 `LocalPlaylistDbStore` 管理。
- 收藏歌曲以 `pm_local_music.db` 的 `favorite_songs` 表为主存储，由 `LoveManager` 管理；旧版 `loveList.json` 仅用于一次性读取迁移，ZIP 同名条目由权威数据即时生成，不再写备份镜像。
- `PlaylistCollectionManager` 仍是收藏/自建歌单的统一入口；网络歌单收藏写入 `favorite_playlists`，自建歌单写入本地歌单表。旧版 `collected_playlists.json` 与 `songs_<playlistId>.json` 会在加载时迁移到 SQLite。
- 本地歌单 JSON 文件仅用于导入导出兼容和备份镜像，收藏歌曲不再写 JSON 文件，不要再作为新的运行时主存储。
- “我的”页本地歌单分组头左侧管理图标进入 `LocalPlaylistManagementActivity`，右侧加号继续新建歌单。管理页只处理 `CollectedPlaylistType.LOCAL`：从 `playlistsFlow` 接收权威数据，搜索结果按 40 条分段展示；全选、反选和删除选择均以完整筛选快照为准，批量删除确认统一复用 `PlaylistDeleteConfirmation`。
- 酷狗 / 网易第三方登录态统一由 `MusicCookieManager` 管理，存储在 `pm_local_music.db` 的 `third_party_login_sessions` 表；Cookie 与第三方用户摘要（昵称、用户名、第三方 VIP、头像、背景图等）都从该入口读取，不要恢复 `kugou_cookie_user.json`、`wy_cookie_user.json` 或侧栏 profile JSON 缓存作为运行时来源。不得用该存储推断或展示 PisaMusic 系统账号 VIP。所有登录保存、用户态接口（`user/account`、`user/playlist`、`user/vip/detail`、`login/refresh`、`login/token`）、账号有效性校验与凭证投稿必须先通过 `ThirdPartyCookiePolicy` 强校验（WY 必须含有效 `MUSIC_U` 且无 `Set-Cookie` 属性污染，KG 必须含有效 `token` 与非 `0` `userid` 且 `/login/token` 返回 `userid` 一致），并统一附加 `timestamp` 查询参数与 `x-apicache-bypass: 1` 请求头绕过上游 `apicache` 2 分钟全路由缓存（防止酷狗 `apicache` 不按 Cookie 区分键导致跨账号串号）；`WyWebPlaylistLoginActivity` 网易云网页登录使用独立 WebView Profile 并在打开/关闭时清空残留 Cookie（支持多 Profile 但不可用时拒绝回退全局 CookieManager），未登录成功产生的游客 Cookie（如 `NMTID`）禁止落盘，也不得经 `CookieSessionHttp` 穿透到网关默认账号。
- `ThirdPartyAccountsActivity` / `ThirdPartyAccountsViewModel` 管理 KG、WY、QQ 等第三方音乐账号。KG/WY 歌单导入与批量清除使用原有入口。账号页进入或登录返回时对照本机凭证校验有效性，KG 查 `/user/vip/detail`，WY 查 `/user/account` 并比对本人 UID，再查 `/vip/info/v2` 的音乐会员期限。验证通过且具有音源 VIP 的昵称尾部显示 `VIP`。KG/WY/QQ 会员判断采用显式标记与有效期，未知以 nullable Boolean（数据库 -1）表示，不从 vip_type 或缺失字段推断非会员；KG/KL 的网关 `/user/vip/detail` 实际 HTTP 502 或明确业务错误 20017 判定凭证失效；未收到 HTTP 响应及其他接口的 502 不套用此规则。KLAUTO 查询失败不能当作空权益，领取后必须按最新成功查询结果展示。
- QQ 账号由 `QqMusicSessionStore` 按当前 PisaMusic 账号隔离加密保存。点击「导入 Cookie」立即走签名 music-service 的 QQ Python 子服务。先查 `/qq/login/check_expired`，用明确的 `data.expired` 判断过期。有效时并行读取 `/qq/user/get_vip_info` 与 `/qq/user/{euin}/homepage`，资料不全或缺少加密 UIN 时从同子服务 `/qq/user/{uin}/created_songlists` 的本人歌单补昵称和头像。验证成功才写本机并带会话标识返回三方账号页，返回时复用已获取结果。QQ 单账号、批量和自动刷新走 `/qq/login/refresh_credential`，新凭证经同账号和有效性检查后才写回。校验失败保留本机原凭证。所有 QQ 登录、扫码轮询、短信验证、过期检查、刷新及个人资料请求统一通过 `X-ApiCache-Bypass: 1` 与 `Cache-Control: no-store` 绕过缓存，禁止追加 `timestamp`/`pisa_login_nonce` 等防缓存 Query 参数。
- KG/WY/QQ 新登录返回且确认本人音源账号为 VIP 时，`ThirdPartyAccountsViewModel` 通过 `GET /api/config/get?id=ask_for_vip_account` 读取 Admin 动态配置。配置用字符串类型保存 JSON 对象 `{"text":"检测到您登录了VIP账号，是否参与投稿计划？","show":1}`。只有 `show=1` 显示，空文案使用默认提示。确认复用现有投稿并复核会话，取消关闭弹窗。普通进入页面或刷新凭证时不触发邀请。
- `MusicCookieManager` 提供会话快照与 changes Flow；校验结果保存于 `app_config` 的 `third_party_login.validity.<source>`，以会话指纹绑定、重启恢复，Cookie/账号更新或清除即失效。校验、清除及导入候选缓存写入必须在同一会话边界复核快照，禁止旧请求覆盖新登录；清除只删第三方会话/校验及候选缓存，不删已导入歌单或系统账号。
- 三方账号页的单账号/批量刷新统一由 `ThirdPartyAccountsRepository` 调度：KG 直连 `kg-service/login/token`，携带 token、userid、x-key、res-dec 查询参数及合成 Cookie 请求头，严格校验响应新 token/相同 userid；WY 直连 `wy-service/login/refresh`，附原 Cookie，仅以正文 `MUSIC_U` 更新原会话。请求失败保留原凭证；成功落库后重查有效性，明确过期同样算失败，查询网络异常不回滚已轮换的凭证。失败提示“KG刷新失败，请手动重新登录”或“WY刷新失败，请手动重新登录”，两者失败合并为“KG、WY刷新失败，请手动重新登录”；刷新写回仍受会话快照保护。列表顶部固定自动刷新开关及时间/结果；默认关闭，只在进入页面且距上次尝试超过 24 小时（或从未刷新）时自动刷新已有会话，不运行后台定时任务。开关和最近一轮尝试结果保存于 `app_config` 的 `third_party_login.refresh_settings` / `third_party_login.refresh_result`；批量有任一失败即记录失败，无登录或全部会话已变更不更新记录。
- 三方歌单导入候选缓存由 `ThirdPartyPlaylistCandidateStore` 和 `ThirdPartyPlaylistImportRepository` 管理，复用 `pm_local_music.db` 的 `third_party_playlist_candidates` 和 `third_party_playlist_cache_meta`。酷狗、网易沿用设备级缓存，QQ 按 Pisa 和 QQ 账号隔离，注销或更换 QQ 账号清理原候选，会话变化后拒绝旧结果。
- 三方红心收藏（KG / WY / QQ）由 `thirdpartyfav/`（`ThirdPartyFavoriteStore`、`ThirdPartyFavoritesRepository`、`ThirdPartyFavoriteMapper`）独立管理，使用 `pm_local_music.db` v31 新增的 `third_party_favorite_songs` 与 `third_party_favorite_meta`（远端只读镜像，严禁写入 `favorite_songs` 或 `sync_outbox`）。数据统一对接 `music-service` 的 `GET /api/v1/{source}/user/favorite/songs?offset=&limit=`（携带 `X-Music-Credential`、`Cache-Control: no-store`、`X-ApiCache-Bypass: 1`），`duration` 毫秒同步换算为秒、KG 剥离后缀并拆分纯歌名、QQ 空封面通过 `album_mid` 补全并保留 `songmid`/`song_id`/`media_mid`/`song_type`/`album_mid`。「我的」页将 KG / WY / QQ 三等分入口融合于「我的收藏」Rose 主卡底部（共用渐变背景与淡粉色横/竖分割线，左侧 `22dp` `KG`/`WY`/`QQ` 彩色字母标），未登录显示「未登录」并跳转三方账号页；退出或切号时同步清理对应平台红心缓存，落库前复核会话快照。详情页 `ThirdPartyFavoritesActivity` 复刻「我的收藏」布局，支持搜索、排序、播放、批量下载/收藏/添加到（`OnlinePlaylistBatchTrackLoader` 读取本地缓存），单曲红心仍操作本 App `LoveManager`。进入先读本地库，首次或距上次刷新满 24 小时执行后台增量比对刷新（无差异仅更新时间标记）；顶部「更多」菜单提供手动「刷新」。
- `QqAccountRepository` 使用已登录 QQ 凭据拉取自建列表（uin）和收藏列表（euin、`page/num`），按歌单 ID 合并，「我喜欢」沿用自建列表返回的歌单记录。导入沿用已有网络歌单收藏、来源筛选和增量判重。
- QQ 和网易云歌单曲目优先携带当前平台个人 Cookie。QQ 固定分页复用同一会话，分享链接的曲目快照也校验 QQ 会话。网易云已登录请求绕过公共缓存，连续分页校验会话。两源歌单拉取失败统一提示检查对应平台三方账号。
- 主界面侧拉栏只保留“导入歌单 + K/Y 状态标签 + 右箭头”整行入口，进入 `ThirdPartyAccountsActivity`；不再展示独立三方头像、账号双列或清除按钮。标签通过 `SongSourceTagBinder.active` 复用原音源外观，只有与当前会话绑定的校验结果为 VALID 时亮起，其他情况灰色；观察共享账号状态 Flow 自动更新。“定时关闭”由 `SleepTimerManager` 保存目标时间并在进程内倒计时，入口仅在启用或等待本曲结束时显示状态，点击通过 `SleepTimerBottomSheet` 设置、更新或取消。默认四个快捷档位为 5/15/30/60 分钟，必须保持四槽存储并允许在“设置 → 播放设置 → 定时配置”分别改为 1～1439 分钟；Sheet 不显示“快捷时间”标题，快捷项固定为等距 60dp 圆形双行按钮，上方为数字、下方为 `min`，未选中使用透明背景与中性色圆边框/文字，选中使用淡 primary 背景与 primary 边框/文字；“自定义时间”标题固定简化为“自定义”；“播完整首歌再停止”开关不得显示额外说明文案。开关开启后，倒计时结束时若仍在播放则进入等待态，`PlayerEngine` 只在自然自动切歌、单曲循环完成或列表末尾结束时通过 `MusicController.setSongEndedInterceptor` 同步阻止后续自动续播，再由定时管理器暂停并清理状态；手动切歌不得触发。
- 侧栏功能区使用可滚动容器保留顶部系统账号头；`ui/drawer/DrawerQuickActions` 在链接导入与定时关闭下方提供主题外观、意见反馈、系统公告、检查更新，使用 `ic_sider_*` 图标与设置页同款箭头。主题右侧以日/月/自动图标表示保存的 ThemeMode，复用通用选择器及 SettingsPrefs / AppCompatDelegate；检查更新显示 BuildConfig 版本。打开主题选项弹层前立即收起侧栏，销毁时取消选择任务与弹层。
- 酷狗手机验证码 / 扫码登录成功后，以登录响应里的 `token`、`userid` 作为主凭据调用 `/login/token` 补齐 `vip_type`、`vip_token`；`vip_token` 允许为空，最终合成 `KUGOU_API_PLATFORM=undefined; token=...; userid=...; vip_type=...; vip_token=...` 后仍统一写入 `MusicCookieManager`。三方账号管理页底部药丸按钮进入 `ThirdPartyPlaylistImportActivity`。支持 KG、WY、QQ，优先读取候选缓存，为缺缓存的已登录平台拉取歌单，支持刷新、搜索、来源筛选、全选/反选及已导入标记。“清除登录”须二次确认。
- 歌词和封面通过 `LocalMediaIndexDbStore` 写入 `pm_media_index.db`（V5）。词图匹配图和内嵌 WebP 存在 `filesDir/local_media/covers/`，有图和无图记录均按音频文件签名校验。内部封面 URI 交给 Coil，查内存缓存前在后台读取音频签名。同步及分享仍用 `getRawRemoteCover()`。本地歌词每次装载先检查匹配记录与同目录歌词，`__NONE__` 仅缓存当前音频无内嵌歌词。已完成下载先读上次核验的元数据，入场后合并验证请求，按 `task_id + reference + file_signature` 更新 `pm_local_music.db`（V33）的 `download_library_cache`。
- 歌词解析统一走 `cn.partialy.pm.lyric.LyricParser`，输出 `LyricContent` / `LyricLine` / `LyricWord`。封面紧凑歌词使用 `lineText`，完整歌词页和状态栏歌词在“使用逐字歌词”开关开启且存在逐字时间时使用 `words` 做精准颜色过渡。
- 主播放器「更多 → 解析器」使用设置图标和现有单选底部弹窗，可在跟随默认、酷狗、网易、QQ 之间切换。`PlaybackLyricParser` 复用当前原文及副词轨，解析失败保留现有歌词，`MusicController` 按播放轮次保留选择，切歌、重播和单曲循环恢复默认。选择仅用于主播放器歌词及其封面简略歌词，不写歌词缓存或偏好。
- 主播放器「更多 → 播放设置」紧接「解析器」，沿用设置首页在经典和焕新布局下的播放设置图标。`PlaybackSettingsSheet` 与 `PlaybackSettingsFragment` 共用 `PlaybackSettingsControls`，设置屏幕常亮、播放失败处理、无源自动下一曲及与其他应用同时播放。屏幕常亮默认关闭，在设置搜索中可定位，启用后由前台的全屏播放 Fragment 保持常亮，暂停播放时也生效，离开播放页或进入后台时清除窗口标志。
- 播放页切换到任意非空歌曲后先显示“正在加载歌词...”，歌词请求采用最新歌曲优先并用 `songIdentityKey(type + id)` 拒绝旧请求迟到结果；无歌词或加载失败继续落到“暂无歌词”。
- 「歌词样式」的 Accompanist-Lyric 位于默认下方，复用现有样式设置持久化。完整歌词页和样式 Sheet 预览通过 `AccompanistLyricsHost` 局部挂载 Compose，沿用 PM 解析结果及逐字开关。PM 的 `AccompanistLyricsViewport` 管理列表和当前行定位，逐字行继续使用上游测量、换行与绘制，横向居中按每个视觉行的宽度计算。Sheet 在显示前将 Dialog 自己的生命周期和保存状态宿主注册到窗口 DecorView。真实时间轴支持点击歌词并经过一起听的跳转入口，加载、无歌词和无真实时间轴仍由原生组件展示。渲染随歌词页或预览可见性暂停。依赖使用 lyrics-ui 1.0.19 及其配套 lyrics-core 0.4.5。独立参数保存于 `LyricEffectConfig.accompanist`，含横向左/中/右、字号、字重、当前行上/中/下、歌词颜色、叠加提亮、非当前行模糊（Android 12+）和前奏/间奏呼吸点参数，完整歌词与两级预览即时应用。参数 Sheet 与主歌词设置共用 `Widget.Pm.SettingsSwitch`、`Widget.Pm.LyricSettings.Segment` 和 `Widget.Pm.LyricSettings.SeekBar`，动态开关通过 XML 加载同款轨道与滑块。内置渲染帧率仅用于原渲染器。
- 播放页卡拉 OK View 支持用户上下滑动浏览歌词，浏览时中线行可点击跳转播放；用户无操作 3 秒后恢复自动滚动。歌词样式设置中包含“播放时候逐字放大”开关（默认关闭）与“歌词收尾特效”开关（默认开启，`LyricDisplayPrefs.isOutroEffectEnabled`），均仅影响自研 `KaraokeLyricsView`；开启收尾特效且播完最后一句（KRC/YRC 取最大人声 `endTime`，LRC 按末句 `startTime + 4s` 估算）剩余大于 5 秒时，由 `KaraokeOutroDisintegrationEngine` 追加「歌名 - 歌手」并在亮相 1.2s 后逐步像素瓦解飘散。
- 状态栏歌词由 `MusicService` 驱动，设置页原生实现，旧 WebView 资源已移除；悬浮歌词本体使用原生 `WindowManager` + 自绘 `StatusBarLyricView`；`StatusBarLyricOverlayController` 与 `StatusBarLyricView` 复用 `KaraokeInterlude` / `KaraokeInterludeDots`，在前奏或句间（>5s，LRC 仅前奏）期间单行居中展示 3 点呼吸间奏灯；设置页可临时显示真实悬浮窗预览，调整宽度时悬浮窗会短暂显示容器背景作为宽度提示；不要把常驻悬浮窗实现绑定到播放器 Activity 生命周期。
- 状态栏歌词支持默认及六款自研特效（不接入 Accompanist/Compose），使用独立 `StatusBarLyricEffectConfigRepository`（`status_bar_lyric.effect_config`）、30 FPS 默认帧率与共享色板；参数 Sheet 使用状态栏模式，弹跳/海浪高度固定 4dp、水墨位移限制 0–4dp，重置保留总开关。`StatusBarLyricView` 按单行排版、240ms 双层换行过渡、独立渲染缓存和 `StatusBarLyricMetrics` 基线锚定绘制；自然相邻换句才过渡，Seek/换歌/间奏直接更新，顶部不足优先裁切不移动基线。系统关闭动画时保留歌词进度与静态样式配色；`StatusBarLyricFrameScheduler` 按实际帧需求、可见性及时间边界调度。设置页优先展示真实播放歌词，未播放时使用独立动态样本，退出预览恢复服务生命周期。
- “我的”页统一使用 `MineRefreshedFragment`（通过 `MinePageHost` 接入 `MainActivity`，已移除经典 `MineFragment` 及其分支），保留 `CoordinatorLayout + AppBarLayout + CollapsingToolbarLayout` 推拉门开合与居中大头像，有头图时采用 22dp 顶部圆角上压衔接、支持无图「恢复默认淡蓝白」模式（取消圆角上压并铺设 `PmTopAmbientBackdropView`），接入 `PmFeatheredGlassView` 与吸顶歌单栏无缝融合磨砂，呈现 1+3 单层语义渐变资产矩阵（「我的收藏」支持第 1 首一键播放）与可左右滑动的「本地歌单 / 收藏歌单」双 Tab（含动画下拉搜索与按已有音源动态生成的筛选胶囊）。两个 Tab 各自使用页面级 RecyclerView 表达不同内容长度和独立滚动位置；ViewPager 视口保持等高，不得恢复 `wrap_content`、`UNSPECIFIED` 全量测量、外层 `NestedScrollView` 或按 Adapter 项目数动态修改页面高度。MainActivity 保存的当前顶层目的地是首页、发现页和我的页容器可见性及系统栏样式归属的唯一依据，隐藏 Fragment 不得写窗口级系统栏状态。
- 首页统一使用 `HomeRefreshedFragment`（已移除经典 `headerBar + ViewPager2` 及 `RecommendedSongsFragment`），结构为 `PmTopAmbientBackdropView` + 悬浮 `PmFeatheredGlassView` + `PmAnimatedTextTabs`「推荐 / 云盘 / 歌单」+ `ViewPager2`，推荐与云盘 Tab 走范式一（滚动 4–20dp 清透磨砂 + 底部羽化），歌单 Tab 走范式二（顶栏透明无磨砂 + `PmTopFadingRecyclerView` 顶部羽化）。焕新推荐页 `RecommendedSongsRefreshedFragment` 采用 1+2 焦点入口阵列（800:250 宽幅「每日推荐」14 套日夜双主题星期联动 Lottie 卡片配 `PmFeatheredGlassView` 无边框磨砂方形日期与动态渐变药丸按钮 + 「音乐空间」Sky 卡 + 「雷达歌单」Violet 卡），下方沿用 2 行横滑「今日推荐歌单」（查看更多切换至「歌单」Tab）与 6 行横滑「今日歌曲推荐」及 TopCard 分区（行内操作精简为收藏 + 更多，下载保留在更多菜单）。
- 「我的」页点击顶部背景可选择相册图片或使用网易云背景（焕新版额外支持「恢复默认淡蓝白」无图模式）。网易云选项以当前本机 WY 登录态为准，未登录或已知过期时隐藏。选用时用现有资料 `backgroundUrl`，图片加载成功后复核账号再替换。相册图片经 `ImageUploadController.Policy.MINE_BACKGROUND` 等比缩至最长边 1920 像素以内，编码为不超过 1MiB 的 WebP，确认新副本可解码后原子写入应用私有数据目录。旧 PNG 可继续读取，成功替换后清理。自定义图片优先，其次是可用网易云背景和内置头图（焕新版选择默认淡蓝白时隐藏头图）。选图返回和选用网易云背景共用 `PmLoadingDialog`，失败时保留旧背景。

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

- 同步设置入口位于 `DataManagementFragment` 的“收藏与同步”，只展示账号同步摘要并进入 `FavoritesSyncSettingsFragment`；独立同步页展示登录状态、最近同步时间和错误状态，未登录时跳转 `LoginActivity`，已登录时执行 `SyncManager.syncNow()` 立即同步，不再提供同步码输入、同步码复制、同步码生成或解绑设备入口。
- `AuthInterceptor` 默认不自动注入系统账号 token；仅 `system_okhttp` 显式启用 `attachAccountToken = true`，普通音乐与播放代理 client 只补设备头，不向 KG/WY/KW 网关发送 PisaMusic 登录凭证。保留请求已有 `Authorization`，Content-Type 优先跟随 RequestBody 或显式请求头，避免误导应用层拦截器与日志。
- 听歌足迹封面：从 SongInfo 采集公开 coverUrl，经本地库 v28 两张听歌表和待传 DTO 上报，旧记录兼容 null；同歌曲封面变化不重启播放会话。常听榜使用真实封面或首字占位，音源短标签 KG/WY/KW/C/L。
- 听歌时长由 `listening/ListeningManager` 统一观察 Media3 播放快照，片段先写入 `pm_local_music.db` 的 `listening_active_checkpoint` / `listening_pending_fragments`，按 15 分钟批次经 `/api/listening/fragments/batch` 上报，并在 `MainActivity` 启动及账号登录成功后各尝试补传一次。V1 请求固定 `schemaVersion=1`、`platform=android`、必填 `x-pm-device-id`；只上报 `source + songId` 及歌曲标题/歌手/专辑等非路径元数据，不能上传本地文件路径或播放 URL。我的页面在 VIP 到期标签下显示服务端动态推导的 `Lv N  累计听歌 X 分钟/小时`，1000 分钟起按小时显示。
- 自有账号入口位于「我的」页大头像、折叠顶栏左侧和主界面侧拉栏账号头，读取 `AccountSessionStore`，未登录进入 `LoginActivity`，已登录进入 `AccountProfileActivity`。「我的」沿用标题显隐阈值，在折叠顶栏左侧显示头像与用户名，未登录显示 App Logo 与「Pisa Music」。侧拉栏未登录显示「立即登录」和右箭头。
- “我的”页头像、昵称和邮箱优先读取 `AccountSessionStore` 中服务端账号字段；账号头像使用服务端 `avatarKey/avatarUrl`，相对路径按 `SYSTEM_SERVICE_BASE_URL` 拼接，自定义头像的 `avatarUrl` 为七牛公开图片空间直链。仅 `session.vipActive=true` 且存在未来 `vipExpiresAt` 时，在邮箱下显示金色标签，画面只渲染设备本地时区的 `yyyy-M-d HH:mm:ss` 到期时间，不添加 VIP、等级或到期前缀。
- `LoginActivity`、`AccountAssistActivity` 和 `AccountProfileActivity` 使用原生 XML + ViewBinding 的 edge-to-edge 界面，账号登录、注册、找回密码输入框统一使用 Material `TextInputLayout`。资料修改使用 `/api/auth/profile/email-code`、`/api/auth/profile/phone-code` 与 `PATCH /api/auth/profile`。
- **强制图片上传规则**：IM 使用已登记的独立附件策略。其余用户图片上传及新增入口复用 `ui/imageupload/ImageUploadController` 的 `Policy`、`prepare`、`sourceFromUri` 或 `encode`，不得原图直传。按 90/82/74/65/55 质量阶梯及 0.75 尺寸阶梯压缩到目标，反馈再受下发上限约束；头像、反馈、投稿和背景为 WebP，歌单为 JPEG。`sourceFromUri` 有界读取，`ImageDecoder` 解码前校验像素、修正方向并转换 sRGB；本地导入在 IO 线程调用 `encode`。共用品牌加载层从「正在处理图片」切换为「正在上传」，失败抛出 `ProcessingException` 或明确错误，不申请凭证。
- `FeedbackFragment` 的经典和焕新版共用 `PmImageEditorContract`。相册选完后编辑本批，表单缩略图从对应位置打开当前整组，完成后按顺序使用返回的 `outputUri`。取消保留原附件，数量以服务端配置为准。原图开关关闭，编辑前按统一上传限制校验源图，提交前整批走 `Policy.FEEDBACK`。验收覆盖单图、多图切换和打码、继续编辑、取消、删图、上限变化及账号切换。
- `AccountProfileActivity` 的相册入口单选，`PmImageEditorContract` 只接收第 1 张并从该图打开。完成后仅上传第 1 个编辑结果，取消保留当前头像，账号变化时拒绝旧结果。相册、酷狗和网易云头像共用 `Policy.AVATAR`，最长边限制为 1024 像素、目标 300KiB，按压缩后的 WebP 文件名、MIME 和实际大小获取凭证后直传并保存资料。任务防重复触发，最长等待 90 秒。验收覆盖单选、编辑完成、取消编辑和切换账号；恢复默认头像沿用立即保存。

## 本地歌曲索引补充

## 在线歌单批量操作与下载队列

- 所有播放与下载取链统一走 Server，播放不扣次，每次成功下载取链独立扣次。新任务预检后持久化批次与任务标识；旧本地任务缺少批次时恢复前重新预检。不保留客户端直连回退。见[跨端契约](../../agents/CROSS_MODULE.md)。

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

## P3 账号歌单封面上传（2026-11-15）

- `pm_local_music.db` V16 仅新增 `playlist_cover_edits`，以账号/歌单复合键外联 V15 父表，保存私有编辑代次、预期封面、fallback、上传会话与资源标识、状态、尝试次数和真实文档时钟；不持久化七牛 token。未登录编辑保留本地图，不把旧账号任务转给新账号。
- `playlistcover/PlaylistCoverUploadManager` 通过已有系统加密请求层与用户 JWT 调用 `playlist-covers/upload-token`、`complete`、资源查询，再用无账号鉴权头的资源 client 按 Server 受控凭证直传七牛或 R2；严格复核账号、歌单、编辑代次与 uploadId。选择图片仅接受真实解码的 JPG/PNG/WebP、输入不超过 32MiB/3200 万像素，复用 `Policy.PLAYLIST_COVER`，最长边 1024、输出不超过 500KiB JPEG 去除 EXIF；先保存本机，再异步上传。
- `PlaylistCoverWork` 使用联网约束和指数退避，启动/账号切换恢复当前账号任务；未关联资料导入的统一入口在事务提交后主动唤醒队列，保证晚于启动任务排空的手动导入也会上传。每条任务最多五次自动尝试。token/上传/complete 都在 DB 事务外；READY 可在重启后继续建立引用。最终同事务复核代次和当前封面、写入资源/URL/outbox，再刷新 manager；删除、恢复默认、切模板、歌曲自动封面或真正远端改封面使迟到结果失效。
- 封面引用补写、重传与 seed 沿用最近真实整项编辑时钟，不用上传完成时间制造新编辑；同代次后续改名/简介更新该时钟，引用时重新读取最新元信息。编辑页只改名称/简介时沿用后台已完成的新封面，不能将打开页面时的旧本地图重新排队。同设备空 cover 快照回声保留当前代次本机 fallback；其他设备实际清空仍生效。
- 同步 400 后仅对资源查询明确确认失效的引用撤销：保留原 outbox opId/时间、清失效资源字段，避免阻塞整批；保留本机 fallback 与失败提示，封面原操作菜单提供手动重传、选图和恢复默认。远端图加载失败时详情公共 binder 可回退当前账号私有图片；自动换图、本机/远端删除及清空前保存原封面与 fallback 引用，提交后按全引用差集清理私有图，检查全部账号/未关联歌单和其他 fallback 共享引用，不能只按 HTTPS 公共 cover 清理。客户端不物理删除云对象，统一由 Server 七天延迟回收。

## 文件夹访问权限（2026-12-01）
- `DownloadSettingsFragment` 顶部文件夹访问权限为系统授权状态：Android 11+ 使用 `Environment.isExternalStorageManager()` 与全部文件访问设置，Android 10 使用读写存储运行时权限；`SubSettingsFragment.onResume` 刷新，系统管理型开关不乐观更新、不持久化偏好。Android 11+ 目录选择走 SAF，无需额外媒体读取权限；下载器继续使用原有 File 路径。

## 下载存储与重启恢复

- 下载默认 MediaStore，另支持 SAF 持久授权目录与兼容 File。设置与队列共用 `DownloadStorageRollout.enabled`。旧记录和路径保留，URI 通过专门访问层处理。
- `DownloadTaskRepository` 持久化执行代次、staging 清单、SHA-256 和发布日志。先保存歌词再保存音频，各步校验归属和可读性后提交，结果不明记录 UNKNOWN 并保留证据。工作目录不参与媒体扫描。
- `DownloadQueueCoordinator` 使用两个 worker。重启后普通中断恢复为 PAUSED，保存中断为 SAVE_FAILED。兼容 File 的 PROCESSING 已有可读目标时可归为 COMPLETED。保存失败优先按原引用重试，确认缺失才新建下载。
- `DownloadedMusicCatalog` 汇合历史任务与当前目录，按实际 URI、规范路径和可靠物理别名去重。权限不足、存储不可用或状态未知时保留记录。歌词使用已登记 sidecar。
- `DownloadReferenceLeases` 统一播放、修复、删除占用。同引用修复需归属、备份和事务，未知结果保留备份。删除按已登记引用和实际指纹核对，缓存管理走同一入口。
- 游客播放配额耗尽使用 `GuestPlaybackQuotaDialog` 引导登录，Media3 不重试或自动切歌。
- 系统账号认证复用 Device Token，只有设备身份失效才重领并重试一次。验证码倒计时使用 nextSendAt 或 retryAfterSeconds，普通密码错误不刷新设备。参见[账号防刷](../../server/apidoc/user/authGuard.md)。

## 本地歌曲手动歌词匹配（2026-12-03 更新）

- 本地歌曲无有效歌词时，完整歌词页提供查找入口；播放页更多操作支持重新匹配、解除匹配。已移除旧全屏 `LocalLyricMatchActivity`，改为在播放页直接弹出 `LocalLyricMatchBottomSheet`：顶栏左侧「匹配歌词」、右侧复用 `layout_search_source_dropdown.xml` 的音源下拉选择器（默认 `KG`，列出 `SongSearchRepository.lyricSources()` 全部支持源）、直接铺在 Sheet 上的关键词搜索框与搜索按钮。
- 每次只按当前选中音源懒加载前 3 条候选并并发拉取歌词（15 秒超时），同一关键词按音源做内存缓存；仅展示成功解析出有效歌词的候选（1~3 张），通过 `LyricMatchCardDeckView` 实现 iOS 后台风格纯阴影不透明卡片堆叠与弹性左右滑动切换（浅色/深色主蓝淡渐变实心卡片、3 卡默认第 1 候选居中、2 卡隐藏左侧、滑出/未入卡线性 30% 透明过渡、封面+歌名+缩放按钮+歌手+时长/模式、5 行歌词预览、底部无边框磨砂「使用此歌词」按钮及胶囊指示点），点击右上角 `ic_scale_max_24` 按钮后卡片以线性动画扩展覆盖搜索框至指示点区域（按钮切换为主蓝色 `ic_scale_min_24`），禁用左右滑动并支持滚动查看带开始时间（`mm:ss`）的全部歌词，点击经 `PmMinimalDialog` 确认后保存。搜索无结果或全部候选解析失败时展示统一的搜索空态插画；连接失败或超时用网络插画，保留切换音源的操作。
- `LocalMediaIndexDbStore` V3 新增 `local_lyric_match`，按 LOCAL 原始引用保存主词、翻译、音译和候选来源，手动记录优先于旧本地歌词索引、文件及缓存；不再自动按关键词匹配酷狗歌词。清普通歌词缓存不删除手动记录，解除匹配不删除原文件或旧缓存。
- `LocalLyricMatchRepository` 在数据库写入成功后发布按歌曲身份区分的变更版本，播放页与 `StatusBarLyricOverlayController` 同曲重读歌词，不 Seek、不重新取链。未改变播放器及歌词渲染算法。
- 在线歌曲在播放页更多操作中复用匹配歌词 Sheet，无词时也可从歌词页进入。手动匹配按原音源和歌曲 ID 保存在本机，优先用于主播放器、状态栏和蓝牙歌词。恢复原歌词仅删除对应手动记录并同曲重读，本地文件匹配的列表、统计及自动批处理仅处理 `LOCAL` 记录。

## 本地音乐与目录扫描（2026-12-05）

- `LocalMusicActivity` 与纯本地模式的 `LocalLibraryFragment` 共用 `LocalMusicViewModel` 和 `LocalMusicLibrarySource`。曲库合并已导入歌曲与下载目录中由完成记录确认的可读文件，按可信物理引用去重。搜索、排序、分组与播放全部都读取合并结果。「下载管理」通过 `DownloadManagementActivity` 保留任务和历史操作。
- 两种模式的全部歌曲、搜索结果及分组详情共用「更多 → 删除歌曲」。确认后按曲库条目 ID 与本机引用重新核对，默认移除条目和对应的已完成下载记录。勾选后同时删除原始音频、下载记录登记的附属文件和该曲目的本机词图索引。无其他引用的应用封面文件随之清理。导入的音频遵循 Android 存储权限，取消系统确认时保留曲库条目。曲库刷新时保留当前筛选，已入库目录记住移除的曲目。
- 下载完成和曲库刷新时，`LocalMusicLibrarySource` 读取已发布文件的音质、内嵌歌词、登记的歌词文件和下载的逐字词索引。历史下载按同一路径补齐。同一个文件已导入时保留原条目和播放引用，补齐缺少的标签。SAF 和 MediaStore 下载按各自的保存目录分组。
- 批量词图的全部、搜索、分组、已选歌曲及任务详情都可查到已完成下载，后台按原条目 ID、文件引用和签名校验。个人云盘的本地选歌也使用合并曲库。已完成下载以下载任务库为依据，同一文件不重复写入导入库。
- 常规和纯本地曲库优先显示首屏歌曲，再在后台统计合并曲库的歌手、专辑和文件夹数量，统计完成即刷新三个标签。文件夹列表与详情使用渐变底上的白色文件夹图标。
- `LocalMusicScanActivity` 与 `LocalMusicScanViewModel` 复用同一个扫描及导入确认页。媒体库扫描单独申请系统音频读取权限，拒绝后可切换为文件夹扫描。`LocalMusicTreeScanner` 从系统目录选择器取得持久 SAF 读授权，按实际文档树递归扫描。直接导入文件夹保留短音频。扫描结果支持取消、搜索、全选和反选。只有确认导入才写库。
- `pm_local_music.db` V20 增量持久化真实 SAF 父目录、授权、歌曲关系、目录排除项和音质缓存。导入按文档身份和可验证的物理身份去重，保留既有歌曲播放 ID。文件夹刷新只读取对应目录的直接子项，权限失败或扫描不完整时保留已入库数据。移除只更新本地库，原音频、歌词和既有授权仍可访问。
- `LocalLyricFileAccess` 按实际父目录读取同名歌词，保留手动匹词优先。歌曲行标签前置，展示 `L`、已验证音质和蓝色「词」。封面按可见行读取，音质和歌词状态在后台分批补齐。
- 「我的」在后台预读「我的音乐」首批歌曲、排序和歌词标签，并把首屏已索引封面按歌曲行尺寸预解码进共享 Coil 内存缓存。入场可直接绑定仍有效的快照和内存缩略图，缺图读取与迟到的列表更新在转场完成后执行。下载校验合并更新时保留已显示的行和同一引用的封面。重新进入播放界面或重播本地曲目时重新核对同目录歌词。

## 本地页面个人云盘（2026-12-06）

- `LocalMusicActivity` 的「云盘」一级 Tab 接入 KG / WY 个人云盘（不经过 `server`，复用 `MusicCookieManager` / `CookieSessionHttp` 与流式 POST 封装直连 `kgBaseUrl` / `wyBaseUrl`）。
- 未登录态展示双主题 Lottie 动画（`PmStateKind.CLOUD_KG_UNAUTH` / `CLOUD_WY_UNAUTH`）、「登录后可管理网盘」文案及平台配色无框药丸「去登录」按钮（KG 蓝 / WY 红），登录成功或切号自动刷新。
- 已登录态采用每页 30 首分页加载与下拉刷新；无框直铺容量区（`CloudCapacityRingView` + 歌曲总数 + 容量 + 实心蓝「上传」胶囊）随列表滚走，下方播放全部/搜索/排序/多选工具栏吸顶并联动 `PmFeatheredGlassView` 清透磨砂与底部羽化；列表展示 `KC` / `YC` 标签及可靠扩展名音质标签（不显示「词」标，不误判 KG `bitrate=4` 或 WY `bitrate=999000` 为无损）。
- 支持直连取链播放（`PlayUrlGetter` / `MediaItemFactory` / `PlayerEngine` 按 `SongInfo.isPersonalCloud` 隔离路由）、单曲更多菜单全操作及删除、以及内置同 Activity 右推入/滑出「上传列表」与「批量管理/本地选择上传」子页（`PersonalCloudUploadManager` 串行队列 + `LocalCloudUploadQueueController` + `LocalCloudBatchController`）。

## 歌手模块约束（2026-12-09）
- `network/artist` 按音源策略选择已接入的公开直连或现有转发，复用 RequestCacheManager。歌手身份为 source + 真实 ID/MID，旧快照按详情或精确名称解析。
- 网易云歌手歌曲和专辑曲目兼容 `ar` / `artists` 与 `al` / `album` 两套字段，保留歌曲原有的多个歌手及专辑封面。两类歌曲列表使用更新后的缓存键，旧版缺字段的缓存会自然过期。
- `favorite_artists` 隶属 pm_local_music.db V27，以 account_id/source/artist_id 隔离，纯本地、不进入同步 outbox。歌手/专辑分开建模，播放队列按会话和版本分页补全，页内搜索只筛选已加载数据、不触发回源。
