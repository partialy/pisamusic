# 播放、歌词与音频

入口见[模块规范](../AGENTS.md)。源码路径沿用模块相对路径或显式仓库路径。

## 播放器规则

- 两个显示迷你播放器的 Activity 之间通过 `AppActivityTransitions.startMiniPlayerPage` 前进，返回由 `BaseActivity.finish()` 处理。旧卡片随页面切换以 170ms 下滑淡出。页面转场结束后，目标卡片以完全不透明的状态从窗口底边外用 500ms 滑入：主界面（含底部 4-Tab 导航栏、磨砂层及首页顶部 Tab 栏同步进退）采用无回弹顺滑曲线，内部二级页采用加强回弹曲线。返回时兼容系统只结束旧 Activity、未发送 `onEnterAnimationComplete()` 的情况，仍需等窗口退场走完再浮入。首页、发现、我的共用主界面卡片，切换时保持常驻。听歌足迹通过同一入口进退，发现页顶部栏/磨砂及主界面底部导航/磨砂随卡片联动，足迹页自身顶部栏与磨砂向上联动，沿用二级页卡片入场曲线。入场等待或入场中再次导航时，先取消旧动画、清除延迟回调并同步复位，再发起新转场；底栏、磨砂及顶栏使用显式静止坐标（默认 0），不得把动画中间坐标当作基准，退出中的重复导航不执行。主播放页继续使用封面转场，系统禁用动效时直接切页。
- 焕新布局模式下，主界面首页（推荐/云盘/歌单）、发现页（`DiscoverNativeFragment` 9 积木原生引擎）与「我的」容器均穿透延伸至屏幕底部，由 `MainBottomChromeController` + `PmBackdropObservingLayout` + `PmFeatheredGlassView(FeatherEdge.TOP)` 为底部导航栏提供官网同款实时磨砂（「底栏磨砂」开关控制）与上方羽化渐隐（复用「边缘羽化」与 `10–40dp`「羽化程度」），并向子页下发 `bottomContentInsetFlow` 补偿列表底部间距；`DiscoverNativeFragment` 顶部采用范式一 `PmTopAmbientBackdropView` + `PmFeatheredGlassView` 并在 `onResume()` 热同步外观设置（旧 WebView `DiscoverFragment` 仅作历史保留不再作为主入口）；经典布局模式保持约束在底栏上方不穿透。
- 本地音乐、收藏和歌单详情、各独立搜索页的迷你播放器悬浮在列表上方。列表底部预留卡片高度、底部间距与导航栏安全区，滚动时内容可以穿过卡片两侧。本地音乐的云盘编辑页隐藏卡片，只保留列表常规间距和安全区。

- 播放器原下载位使用侧栏反馈矢量图标打开「查看评论」，原歌词设置位改为固定四列的 `PlayerActionGrid`，顶栏右上使用独立分享入口。宫格沿用现有收藏、一起听、添加、定时关闭、下载、音效、音质、详情、分享和歌词动作。变调保留占位，状态栏歌词格直接打开对应设置页。
- `SongCommentsActivity` 从播放器携带歌曲快照，使用 `SongCommentRepository` 直连 KG/KL/WY/QQ 官方评论接口，QQ 展示热评、最新评论和可分页的楼中楼。页面采用纯原生重构：歌曲信息卡片右侧展示音源标签，滚出后顶栏渐显迷你封面与歌名，评论数和胶囊排序栏吸顶。每条主评对应稳定槽位与内置柔和圆角卡片楼中楼（22dp 头像、`楼主` 徽章及底栏同行「展开更多回复 / 收起」），展开/收起与语音进度经 `DiffUtil` Payload 局部更新且头像/图片缓存守卫避免重绑闪图标，长楼中楼收起后自动锚定回主评顶部；楼中楼 `yyyyy//@xxxx:zzzzzz` 与 `beReplied` 由作者 ID 判断 `楼主` 徽章，通过回复目标的用户 ID 或评论 ID 判断是否省略称呼，再由 `CommentTextFormatter` 解析正文并渲染为「回复（次要色） xxxx：yyyy」，时间采用 4 档不带秒格式（今日 `HH:mm` / 昨日 `昨天 HH:mm` / 今年 `MM-dd HH:mm` / 非今年 `yyyy-MM-dd HH:mm`），中括号表情映射系统 Emoji + 平台专属贴纸淡底徽章（未知括号保留原文）；语音药丸使用 `CommentVoiceWaveView` 5 根动态声波、`00:05 / 00:16` 实时进度与转写卡片。全站图片预览（评论多图、云盘投稿封面、反馈历史图）统一复用 `ImagePreviewDialog` + `ZoomableImageView`（支持双指 1x–4x 缩放、双击放大/还原、拖拽及多图左右滑动）。KG 搜索与歌单保留 `kgMixSongId`，旧快照只用精确 Hash 匹配补齐。
- QQ 评论使用歌曲数字 ID，历史 MID 通过 `query_song` 精确匹配补齐。热评和最新评论按页码及字符串 `seq_no` 续页，楼中楼收起时只显示展开入口，点击「共 X 条回复」按主评 `cmid` 请求独立分页，沿用 `COMMENT_REPLIES` 缓存，以 `has_more` 和有效续页游标判断结束。加载失败时写入 comment_replies_failed 网络日志，记录页码及可用的 HTTP 状态或业务码。字段见[评论契约](../../agents/CROSS_MODULE.md#歌曲评论契约)。

- 通用歌曲、歌单及播放器缺图统一使用 `R.drawable.default_music_cover`，`drawable-nodpi` 为白天草地披萨、`drawable-night-nodpi` 为黑夜窗台披萨，跟随 App 深浅色配置自动选择；只作为展示兜底，不写入歌曲/歌单数据，不替换用户已选模板、自定义封面、收藏特色图或品牌/头像图标。
- 播放页切歌请求不清空当前封面或 CD；新图成功后同步替换，720/480/240/原地址候选失败期间保留当前画面，全部失败或元数据无封面时才展示主题兜底。封面请求的开始、成功、错误与回退均受代次/释放守卫保护，背景加载期间也保留旧画面，避免短暂闪现 App 图标。
- 歌曲更多详情、分享歌曲详情和歌单详情的远程封面复用 `PlaylistCoverRequestBinder` 与 `requestablePlaylistCoverCandidates`，优先 1024，失败依次回退 720/480/240 和原始地址。KG 模板/已知 CDN 固定尺寸、WY 真实 query 中的 param/thumbnail 都按尺寸生成，编码参数及 fragment 保持；列表/搜索歌单列表仍独立按缩略图尺寸取用，不把大图 URL 写回 DTO。

- KG 歌曲/歌单从接口 DTO、搜索行到 SongInfo、收藏/同步、一起听和分享必须保留原始封面（含 `{size}` 模板），禁止在转换或播放入口固定为 120/240。显示、通知与封面下载时统一调用 `SongCoverUrl` 指定尺寸；播放封面首选 720，列表按 120/240 取图。历史固定尺寸封面仅对已知 KG CDN 的 `/stdmusic/<尺寸>/` 段按需替换，不改未知域名或任意数字路径，不批量改写历史数据库。

## 歌曲详情

- `ShareDetailActivity` 复用应用内与分享入口。本地详情按本机引用或同步映射查询曲库，展示文件属性、音频规格、嵌入标签和词图状态。移出曲库复用单曲删除确认，关联原曲通过现有来源解析。
- `LocalSongMetadataEditCoordinator` 在应用进程内完成标签和封面写回。编辑标签时回读核对标题、歌手、专辑，保留曲库中显式清空的字段。导入条目保留手动标签，已完成下载按任务代次与文件引用持久化本地展示字段。仅在实际保存成功后联动红心收藏及本地自建歌单。
- 音频路径使用 `AudioFileTransaction`。MediaStore、可核验的 SAF 文件与受管下载复用 `UriAudioRepairTransaction`，先备份和校验，再写入并回读验证。受管下载同时更新文件摘要与大小。不可安全写入时保存到曲库或封面缓存。写入中断且尚未恢复时保留备份并阻止播放和再次写回。
- 写入授权、选图和裁剪流程重建后按已保存的曲库条目与文件引用继续。播放中的歌曲在存在下一首候选时尝试切歌，文件仍被占用时按不可写处理。
- 在线歌曲详情展示封面、歌手、曲目档案和按音源能力开放的操作。应用内与公开分享共用界面。公开歌曲数据只进入在线详情，查看本机文件须经 `OfflineSongIndex` 验证副本。远程封面复用 `PlaylistCoverRequestBinder`。
- `ui/songdetail/SongDetailColumns.kt` 根据可用宽度和横屏窗口高度切换整页滚动与双栏独立滚动。歌曲详情抽屉可按内容加宽，歌单详情沿用常规抽屉。

## 播放界面入口

- 系统媒体通知的 PendingIntent 由 `service/MusicService.kt` 创建，经 `activity/PlayerLaunchRequest.kt` 直达 `MainActivity`。主界面复用已有任务，在恢复到前台后消费请求并挂载内嵌播放页。纯本地模式交给 `LocalMainActivity` 承载，收起回到当前曲库界面。
- 应用内入口优先在当前宿主展开 `PlayerOverlayFragment`。NFC、深链及一起听需要跨宿主时复用主界面入口，房间号由播放 Fragment 转发至加入流程。返回键、下拉和收起按钮沿用同窗口形变，收起后显示宿主页面。
- 验收覆盖播放通知冷、热启动，从非主界面或纯本地曲库唤起，连续点击通知后只展开一层，收起、旋转重建和一起听切房。

## 播放器界面与交互

- 播放器中央采用 `ViewPager2` 固定双页：封面/CD/三行歌词与完整歌词；`PlayerPagesController` 管理视图，播放页子 Fragment 统一分发歌曲、歌词和媒体位置，两页不重复订阅或请求。顶部中央只显示分页指示器，现有功能栏、进度条和控制区保持独立。进入播放页默认显示封面页，不再持久化记忆歌词页，仅配置重建时优先恢复短期 Bundle，切歌不跳页；全屏覆盖层收起或进入后台后暂停歌词与动态背景渲染。
- `PlayerOverlayFragment` 向两套播放器提供宿主能力，播放页控制器位于 `ui/player/controller/`：`PlayerListenTogetherController`（一起听胶囊、Sheet 与扫码切房）、`PlayerLyricsController`（歌词加载、三套渲染器、中线 Seek 与本地匹配入口）、`PlayerQueueSheetController` + `PlayerQueueAdapter`（底部队列 Sheet 与搜索）及 `PlayerControlsController`（控制栏、音质选择器与四列宫格）。
- 从迷你播放器或系统通知进入时使用同一套[连续形变转场](UI.md#全屏播放-fragment-与连续形变转场)。
- 封面页复用 `PlayerCoverStageLayout`：左侧方形封面在前，右侧 CD 直径为封面边长的 90%，CD 中心对齐封面右边缘，露出约半张盘；整体按实际组合宽度居中，并受剩余高度约束。`CompactDiscView` 管理旋转生命周期，`CompactDiscRenderer` 绘制亮色金属外圈、较宽间距的约 20 道同心纹、68% 半径的圆形封面、半透明黑色内圈和黑色中心孔。CD 与背景共用 `CoverFlowPaletteExtractor.extractColors()` 异步获取原始主色，外圈保留色相、降低饱和度并提高亮度，黑白封面接近白色；CD 取色不套用背景的深色/偏蓝规则。共用封面请求位图和切歌代次守卫，不重复请求；取色、Shader 和裁剪矩阵仅在封面/尺寸变化时计算，材质、高光与内层封面整盘同步旋转；暂停保留角度，隐藏或系统禁动画时停帧，detach 取消取色，释放时清除封面引用。
- 封面右侧中央通过 `PlayerCoverNotchEdge` 接入现有 ShapeableImageView 遮罩，内凹透明半圆直径为 CD 中心黑点的 1.125 倍，露出完整黑点及少量外侧遮罩。实际切换歌曲时封面向右、CD 向左，用 1 秒同时居中合拢，停留 1 秒，再用 1 秒展开，共 3 秒；缺口随合拢同步闭合以完全遮住 CD。首次绑定、同歌曲元信息刷新及隐藏页面不触发；动画内或相邻切歌间隔小于 2 秒的连切仅更新最新歌曲，不重启、排队或延长本轮动画，跨动画结束边界的连点也合并。切页、离开/销毁及视图隐藏时取消并恢复初始位置，系统禁动画时保持静态。
- 播放设置「拟真CD机」默认关闭。开启后经典竖屏长按封面的 `ClassicCoverCdSwitcherController` 从轮播移除当前播放项，新盘吞入时旧盘经圆角遮罩向上飞离窗口，交换成功后旧盘从窗口底部缓出回到原选中槽位（自动收起时省略归位）。`ClassicCdEjectionAnimation` 独立管理旧盘渲染和取消；本机播放列表由播放器在准备成功后交换两项位置，一起听使用房主权威队列和精确队列项 ID，等待确认后恢复轮播。系统禁动画时仍执行交换；取消、超时或拒绝由实际队列恢复。
- 一起听胶囊仍位于原 `lyricsContainer` 顶部中央，坐标、大小和回调不变；两页歌名/歌手均位于顶部，入房统一设为 `INVISIBLE`（保留槽高度），退出恢复。封面页按顶部标题、封面、底部居中三行歌词的顺序布局；禁止移动胶囊解决重叠。
- 动态背景由 `FlowingCoverBackgroundView` 单 Canvas 绘制四个透明径向光场，不叠加模糊封面纹理；切歌只插值色板，保留轨迹相位。正常约 30fps，省电及预览约 15fps，禁动画显示静态渐变，离开页面停止。关闭动态时使用静态模糊封面，旧版模糊在线程池执行。
- 动态背景设置 Sheet 视觉复用歌词样式：歌词不透明度同款 `SeekBar` 轨道/滑块、三段 `MaterialButtonToggleGroup`、分组卡片与圆角预览；恢复默认固定为标题右侧 refresh 图标。`DynamicBackgroundSettingsWindow` 先保留标题和底部取消/保存区，再给滚动列表分配安全窗口内的剩余高度；空间不足时隐藏并暂停预览，保存按钮显式使用主题色背景。
- “播放设置 → 动态背景设置”使用 `DynamicBackgroundSettingsSheet` 独立草稿和当前歌曲色板预览；取消不写入，恢复默认只改草稿，保存通过 `SettingsPrefs` 单 JSON key 原子提交规范化参数，播放器 onResume 平滑应用。旧动态开关 key 保持不变。无歌曲预览直接使用默认色板，关闭 Sheet 必须释放预览请求及帧回调。
- `CompactLyricsView` 只接收统一媒体位置与现有 `LyricLine/LyricWord`，封面可见且播放/过渡时使用 `Choreographer` 逐帧推进。封面采用固定双行布局：有翻译/音译时第 1 行显示当前正文、第 2 行显示更小字号的翻译/音译；无翻译时第 1 行显示当前行、第 2 行显示更小字号的下一句预览。当前行超长延迟 350ms 后向左滚动、不循环；顺播切句时旧第 1 行支持由 `CompactLyricParticleEngine` 驱动的星尘粒子退场消散（配色跟随当前歌词高亮色+白色高光点缀，可在歌词设置「播放效果 → 封面歌词粒子」开关关闭，持久化至 `LyricDisplayPrefs`），无翻译时第 2 行平滑上移放大接棒，有翻译时旧翻译柔和淡出；暂停冻结、Seek 重算、禁动画静止但高亮继续更新，离开封面页、宿主停止或 View detach 立即停帧并释放采样位图。播放页封面优先请求 `SongCoverUrl.SIZE_PLAYER`（720px）；完整歌词页继续独立逐帧渲染。`PlayerSwipeDirectionPolicy` 仲裁中央横/纵手势，横滑不触发歌词浏览或 Seek。切换歌词内容须重置旧逐字行号/过渡状态；完整歌词隐藏或宿主停止时停帧但保留浏览恢复语义。
- `PlayerEngine` 在 `buildPlayer()` 中显式关闭 Media3 1.11.1 `experimentalSetDynamicSchedulingEnabled(false)`（规避 `androidx/media#3286` 导致的 `currentPosition` 休眠冻结回归）。引擎按既有 160ms 周期和 Media3 事件写入 `PlaybackClock`，各渲染端通过 `MusicController.playbackClockSnapshot` 或 `currentSmoothPositionMs()` 按需读时。快照携带媒体项代次、不连续跳转代次、单调采样时间、时长、播放态、倍速和可拖动状态。同曲采样在 15ms 死区外软校准，滞后或重复采样不能拉回位置或延长最多 320ms 的外推区间。Seek、切歌、播放态及倍速变化显式换锚点。封面、完整歌词与状态栏歌词共用该读口，设置预览沿用独立无声时钟。一起听与持久化继续使用播放器原始位置。
- `PlayerProgressController` 使用共享快照驱动主播放器原生 `SeekBar`，按毫秒展示和换算拖动位置，时间文案按秒更新。仅在播放页可见且播放时请求绘制帧，系统关闭动画时随快照更新。拖动期间采用控件本地预览，取消手势、切歌或退场时丢弃旧操作，提交统一走 `ListenTogetherManager.requestSeek()`。Canvas 特效与迷你播放器可直接复用 `playbackClockSnapshot.value.positionAt()`。

- 播放页歌词设置 Sheet 与一起听共用主题背景、卡片和圆形步进器，分显示、排版、颜色和效果四区；顶部固定深色渐变预览，下方单独滚动，Sheet 上限为可用窗口约 80%。显示设置区在“状态栏歌词”下方提供“歌词样式”（默认/Accompanist-Lyric/打字机/水墨流光/律动弹跳/聚光灯/星尘霓虹/海浪翻滚，复用 `showSettingsOptionPicker`）、“样式参数”（Accompanist-Lyric 和支持专属参数的内置特效显示，弹出 `LyricStyleParamsBottomSheet` 独立调节动效与专属色板并支持恢复默认）和“渲染帧率”（内置渲染器支持 30/60/90/120/无限制，默认无限制跟随屏幕刷新率，复用 `showSettingsOptionPicker`）。
- 歌词配色预设按样式和颜色设置项（Slot）独立维护：`ui/player/lyricstyle/LyricColorPresetRegistry` 按样式注册独立 Slot（非默认样式全部支持 Alpha `#AARRGGBB`，仅默认样式未高亮歌词保持 `#RRGGBB`）；`LyricStyleColorPresetsRepository` 复用 `LyricEffectConfigRepository.sharedStore` 并独立持久化至 `app_config`（键 `lyric.color_presets.<styleId>.<slotKey>`，默认样式代理至 `LyricDisplayPrefs`），播放器与状态栏共享六款特效色板、独立选色；编辑/删除只同步匹配旧颜色的激活色，恢复默认只重置发起端选色，保留另一端选色和非颜色参数；默认状态栏双色保持独立；`LyricColorPresetsFragment` 现为原生全屏 Edge-to-Edge 渐变页（无外层卡片，支持 3 列胶囊色板、右上角三点菜单展开「编辑 / 重置」及长按颜色进入编辑态显示删除图标、焦点分组定位高亮），并复用通用原生 `ColorPickerBottomSheet`（HSV 2D 面板 + 居中 RGBA 数值 + Hue/Alpha 滑条 + Hex 输入）编辑或新增颜色；状态栏歌词与歌词颜色管理均复用原生取色器，不再保留旧 H5 取色资源。
- 主歌词特效配置统一存入 `pm_local_music.db` v17 新增的通用 SQLite 配置表 `app_config`（由 `utils/localdata/AppConfigStore` 提供线程安全内存缓存、按 `namespace` 归类及 `migrateOnce` 迁移能力，供后续迁入其他设置项）；`ui/player/lyricstyle/LyricEffectConfigRepository` 管理 `lyric.effect_config` 的归一化读写与单样式重置。
- `KaraokeLyricsView` 已按职责拆分为 `ui/player/lyricstyle/` 下的 `KaraokeLyricLayoutEngine`（折行、字素级时间插值、视觉行 `RowSweepTimeline` 与相对基线 `EffectLineLayout` / `RowDualLayout` 缓存）、`KaraokeBrowseController`（手势/惯性/3 秒自动回弹）、`LyricV2ScrollController`（统一驱动默认及全部 6 款内置特效，移植自 Accompanist v2 的 650ms FastOutSlowIn + 三次多项式速度衔接 Retargeting + 240Hz 耦合弹簧链，焦点行领跑、上方已唱行按距离递减直推并向上耦合挤压传递（带防重叠护栏）、下方待唱行呈耦合波浪传导）、`LyricFrameRateLimiter`（Choreographer 限帧）、`SecondaryLyricCanvasDrawer`（为默认样式提供 V2 跨折行软边 `DST_IN` 推进与 1dp 微浮起，为其余 6 款特效分别实现对应风格的副歌词推进效果）及 7 款独立 Canvas 渲染器（含默认 `DefaultLyricLineRenderer`——采用 `RowSweepTimeline` 整行 `"M"` 宽度软边渐变遮罩 `DST_IN` 推进与 700ms 轻盈微浮起，以及打字机、水墨流光、律动弹跳、聚光灯离屏模糊缓存、星尘霓虹、海浪翻滚）。主播放页内置样式统一由 `KaraokeLyricsView` 渲染并共用 V2 滚动动画；`CompactLyricsView` 保持原实现不变；`onDraw` 使用单帧 $O(V)$ 前缀和排版，`LyricsFadeLayout` 使用原生硬件垂直边缘淡出替代全屏 `saveLayer`。
- 完整歌词页的默认和 6 款内置特效由 `KaraokeInterludeDots` 在严格大于 5 秒的前奏或 KRC/YRC 句间空档作为按需展开的独立视觉行（`KaraokeVisualTimeline`）参与级联弹簧滚动，绘制逐个渐亮至纯白的三点间奏灯并伴随 3 秒周期慢速呼吸缩放（0.88x～1.22x）。播放页歌词控制器传入歌词格式，LRC 只判断前奏。Canvas 复用现有毫秒进度和级联滚动，暂停冻结、Seek 重算，浏览行号和跳转只对应歌词原行。Accompanist-Lyric 沿用其呼吸点组件与样式参数。
- 歌词设置预览由 `ui/player/LyricPreviewController` 管理独立 8 秒无声样本时钟，默认逐行复用 `LyricsAdapter`，默认逐字或内置特效复用 `KaraokeLyricsView`，Accompanist-Lyric 使用 `AccompanistLyricsHost`，禁止读取或修改真实播放器进度；样式/模式/参数更新保留模拟进度。`LyricSettingsSheetWindow` 负责宿主/IME 可见性、颜色管理返回刷新和尺寸分配；打开二级参数 Sheet 时暂停外层预览，关闭后恢复；暂停必须停止预览 tick 与渲染器帧，关闭必须释放。系统禁动画时静态高亮；大字号按实际换行高度扩展预览；小窗口先压缩预览，无法同时保留完整当前行与设置操作区时临时隐藏并暂停预览。
- 歌词设置继续使用 `LyricDisplayPrefs` 即时保存及原播放器刷新回调；`LyricSettingsStepper` 统一数字输入与长按，字号 12–30sp、放大增量 2–8sp，非法输入恢复最后有效值，失焦/完成/关闭提交，松手、边界或离开界面停止长按。

- `MusicController` 是 UI 和 Service 使用的统一播放器门面，也是 App 级播放单例；`MusicService` 只负责托管 `PlayerEngine` 的 `MediaSession`（`addSession()` + `setSessionActivity()` 指向播放页唤起请求）、发布系统媒体通知和状态栏歌词，不在 `onDestroy()` 中释放播放器。只有明确的应用级退出 / 进程级清理流程才调用 `MusicController.release()`。
- 媒体通知由 Media3 默认 `DefaultMediaNotificationProvider` 发布（沿用通知 id 13 与 `music_channel` 渠道、小图标 `ic_pm_icon`），标题/歌手/封面取自 `MediaItem.MediaMetadata`，上一首/下一首取自 `Player` 命令；禁止恢复手写 `PlayerNotificationManager` 或自行 `startForeground()`。会话 id 固定为 `PisamusicMusicSession`，播放器因音频渲染器策略重建时通过 `MediaSession.setPlayer()` 更换底层播放器，保留会话与共享缓存；媒体会话通知本身豁免 Android 13+ 的通知权限，工程内不要依赖通知权限保证播放通知可见。
- `PlaybackServiceCoordinator` 在界面进入、真实播放请求与实际播放状态变化时协调 `MusicService` 启动，服务实例令牌防止旧实例销毁覆盖新实例，启动失败记录诊断且限频；进程级播放期间每 30 秒检查服务实例令牌，正常不重复启动；不强行绕过系统后台启动限制。`MusicService` 使用 Media3 默认前台超时；Media3 1.11+ 通过 `onConnectAsync` 明确授予可信控制器/本进程读取时间线、当前媒体项、元数据及播放操作权限，连接时提供收藏和状态栏歌词两项 `SessionCommand` 与按钮布局，播放器重建及状态变化同步布局，仍禁止外部插入/替换任意业务队列。`MediaSessionWatchdog` 每 30 秒检查未受抑制的真实播放/缓冲状态，通知首次未发布或发布后丢失均以 30/60/120 秒退避重试，通知控制器断开时限频重建服务绑定；暂停、音频焦点抑制及通知渠道明确禁用时不强制重发，不绕过系统前台服务限制。健康日志记录控制器连接/断开、通知权限/渠道、前台服务状态和启动拒绝。正常检查不联网、不抢音频焦点。`PlayerEngine` 使用 `WAKE_MODE_LOCAL` 与 `WAKE_LOCK`；`MediaButtonReceiver` 和 `onPlaybackResumption` 复用已有冷启动队列恢复任务，不自动恢复普通冷启动播放；使用 `MediaLibraryService` / `MediaLibrarySession` 和平台 MediaBrowser 双入口；会话仍由 PlayerEngine 持有。普通媒体库仅空根，系统最近播放树交由 Media3；仅可信控制器或本进程接入，拒绝外部任意 URI、队列插入及替换。`isForPlayback=false` 只读取当前歌曲或本地持久化快照的标题与歌手，不触发恢复或取链；真实续播恢复队列并刷新当前媒体项（包括云盘临时地址），使用请求代次、暂停代次、播放器及队列身份防止迟到结果。普通主界面/播放页仍恢复队列但不自动播放。
- `PlaylistManager` 管理播放列表、当前下标、下一首队列和 `StateFlow`；主列表与“下一首播放”队列都按 `SongType + songId` 识别歌曲，同一音源同一歌曲不得重复入队，已有占位歌曲执行插播时应移动到目标位置而不是复制。
- `PlayerEngine` 管理 ExoPlayer、MediaSession、播放事件、进度、播放模式和状态持久化。媒体通知使用 Media3 1.11.1 的 `MediaSession.setMediaButtonPreferences` 只下发收藏切换和状态栏歌词开关两个 `SessionCommand` 按钮（自定义图标走 `setCustomIconResId`），上一曲/播放暂停/下一曲由 Media3 按 playerCommands 默认生成并进入紧凑视图，不再自行实现三大按钮，否则 action 超过系统显示上限会截断末尾按钮；收藏态由 `MusicController` 注入的 `LoveManager` 回调提供，歌词开关直接读写 `StatusBarLyricPrefs`（`StatusBarLyricOverlayController` 监听 prefs 自动生效），会话重建及后连接控制器都要重新下发按钮。
- 播放队列非空时，MediaSession 在队尾也发布 `COMMAND_SEEK_TO_NEXT` 和 `COMMAND_SEEK_TO_NEXT_MEDIA_ITEM`。两种命令都走 `PlayerEngine.next(manual = true)`，优先消费插播队列，单曲循环下手动下一曲可从队尾回到队首。系统保留下一曲的位置，收藏保持第一个自定义动作。
- `SongType.CLOUD` 使用稳定的 `source + uuid` 进入普通歌曲队列和播放状态；队列及持久化只保存稳定歌曲信息，实际播放、自动/手动切歌和恢复当前歌曲前由 `PlayerEngine` 重新请求临时播放地址并原子替换对应 MediaItem。Cloud 播放地址不得提前为整批队列签发，也不得写入收藏、歌单、分享或播放状态。
- 主播放页使用 `PlaybackButtonStateRenderer` 默认 `ROTATING_ICON` 模式（`STATE_BUFFERING` 显示 `ic_loading_loop_24` 并以 1.5 秒周期旋转）；全站 52dp 悬浮迷你播放器（`HomeMiniPlayerBinder`）使用 `EXTERNAL_RING` 模式，内部复用原生 500ms AVD 播放/暂停形变（缓冲期跟随 `playWhenReadyFlow`），外圈 42dp `MiniPlayerProgressRingView` 负责显示真实播放进度与 160ms 防抖的 195° 彗星缓冲流光。迷你播放器黑胶旋转（`MiniPlayerCoverMotion`）、进度环与气泡水底盘（`MiniPlayerSparklingWaterView`）受 `RESUMED` + `onVisibilityAggregated` 双门控，全屏播放页覆盖时由宿主暂停迷你播放器渲染。
- 主播放页播放键使用 `bg_play_pause_circle.xml` 的半透明径向渐变、细边与圆形按压波纹，配白色图标。径向渐变在缓冲按钮旋转时保持圆底观感稳定。
- `PlayerEngine` 默认使用 Media3 原生音频渲染器；只有宽声场处理确实启用时才接入 `AudioEffectsRenderersFactory`，音频渲染异常时应回退到原生渲染器并对当前歌曲重试一次。
- `MediaItemFactory` 创建延迟解析的 `MediaItem`。
- `PlayUrlGetter` 负责 KG / WY / KW / LOCAL 播放地址解析和音质降级。
- `player/source/`（`PlaybackSourceResolver`、`PlaybackSourceMatcher` V2、`PlaybackSourceNormalizer`、`PlaybackSourceMetadataResolver`、`PlaybackSourceMetadataParser`、`PlaybackSourceMetadataGateway`、`PlaybackSourceMetadataCache`、`PlaybackSourceQueryPlanner`、`PlaybackSourceQualitySelector`、`PlaybackSourceMatchCache`、`PlaybackSourceStateStore`、`PlaybackSourceTraceCollector`）负责酷狗在线歌曲自动换源解析（V2 懒加载原曲 KRM/精确 hash 元数据校正、最多 2 条搜索词规划、按需歌手官方别名补充、最大权重一对一歌手匹配与版本硬冲突拒绝）、匹配映射持久化（`playback_source_match_cache` 按 `MATCHER_VERSION = 2` 隔离，不混入 Media3 物理缓存 key）及独立元数据缓存（`playback_source_metadata.db`，曲目/歌手 7 天 LRU、失败 60 秒内存节流、异常降级内存），受 `BootstrapPlaybackSourceFallback` 策略控制并在一起听房间中禁用；全屏播放页通过 `SongSourceTagBinder` 展示可点击「换」角标并支持一键回源重播。
- PisaMusic 系统账号 VIP 仅由外层 `server` 的公开 `vip` / `vipExpiresAt` / `vipLevel` 下发并由 `AccountSessionStore` 内部保存（`vipLevel` 仅用于内部本地权益匹配如批量下载上限）；它与 `MusicCookieManager` 管理的 KG / WY 第三方账号及其 VIP 完全分离。除“我的”页可在邮箱下为有效 VIP 显示金色纯到期时间标签外，Android 其他页面、侧拉栏、弹窗均不得展示系统 VIP 等级或标识。
- 播放与下载音质分离：取消系统会员档位限制，旧 Bootstrap nonVipQualityCount 仅兼容（固定 5）。前端音质选择器不锁定，允许保存高音质偏好并保持显示用户所选偏好；开启路由时实际播放取链与 Media3 本地缓存键强制按最低档位执行，VIP、本地音乐与网盘及下载目录保持独立。WY 统一优先使用下发的 `playbackQuality.wyRealIp`。服务端 `X-PM-Playback-Quality` 与请求不一致时（`wy-br` / `wy-level` 先做等价归一化避免误判）强制刷新权限并重绑有效档位而非混写，已有未知来源缓存使用新版本键隔离。**权限策略不再在播放期间或回到前台时定时/轮询刷新，统一仅由启动聚合、账号变化、主动刷新及服务端音质策略不一致纠偏驱动；听歌统计冷启动复用 batch 上报返回的 `summary` 且移除 `MineFragment.onResume` 自动请求；云盘与歌单广场改为首次真正可见时懒加载且云盘搜索不重复拉取 `summary`；`ConfigManager` 提供全局 Single-flight 账号/设备凭证刷新，进程回收直进 `MainActivity` 时统一走单次聚合 `POST /api/config/startup` 恢复快照。**
- 批量下载由启动配置 `bootstrap.batchDownload`（`ConfigManager.getBatchDownloadPolicy()`，持久化至 `BootstrapRuntimeCache`）结合 `BatchDownloadPolicy` 本地校验：未登录用户禁止批量下载，三类批量管理页操作菜单中的“下载”项置灰，点击提示“该功能需登录使用”并跳转 `LoginActivity`（单曲下载仍走游客下载配额）；已登录用户按过滤本地/不可播/去重后的实际需下载数（`plan.validCount`）校验上限（注册用户默认 10 首、VIP1 默认 100 首，高阶 VIP 按 `vipLevel` 匹配并向下回落），超出拦截并提示“为防止触发接口限流，单次下载最多n首！”，超过 100 首且未超当前 VIP 上限时保留二次确认。
- 播放设置页（`PlaybackSettingsFragment`）新增“默认播放音质”`[K]` / `[Y]`（标题旁复用 `SongSourceTagBinder`），与播放页切换音质共用 `SettingsPrefs.getPlaybackQualityKey / setPlaybackQualityKey`；下载设置页（`DownloadSettingsFragment`）新增“默认下载音质”`[K]` / `[Y]`（`SettingsPrefs.getDownloadQualityKey / setDownloadQualityKey`），选项首位额外提供“每次询问”且默认选中，设为固定音质时单曲与批量下载（`BaseDownloadActivity`）该音源直接按默认音质入队。
- `PlayerStateStore` 使用 SharedPreferences + kotlinx.serialization 持久化跨会话播放状态。
- 迷你播放器通过 `SongCoverUrl.getSongCoverData(...)` 使用歌曲已有封面。本地队列项缺少 `embeddedCoverArt` 时，由 `HomeMiniPlayerBinder` 在 IO 线程按歌曲的文件路径或 URI 补读内嵌封面，切歌取消旧请求，读取期间保留当前封面。读取不到或解码失败时显示默认封面。
- 搜索、收藏、本地/已下载、歌单详情、云盘和首页每日推荐的普通歌曲行统一使用 `item_song_list.xml`、`SongListItemBinder` 与 `SongListPlaybackStateObserver`；页面仅通过参数控制收藏/下载/更多按钮。当前歌曲按 `SongType + id` 识别，歌名和歌手使用 primary，封面显示三线频谱，播放时跳动、暂停时静止；按钮颜色不跟随当前态变化。本地行的原曲操作集中在「更多」菜单，按识别结果和音源能力显示。
- 除主播放界面外，普通页面的可见内容统一以 `@dimen/pm_page_content_start`（12dp）作为页面左基线；返回箭头与三条杠菜单使用 `Widget.Pm.PageLeadingAction`。页面返回箭头直接使用 `ic_chevron_left_24`。嵌套 RecyclerView 必须按最终可见内容计算，不得把父容器 start padding 与歌曲/歌单 item 的 start padding 重复叠加。
- 酷狗、网易、自建歌单和“我的收藏”详情统一复用 `ui/playlistdetail/` 的 Header、歌曲内容、搜索和顶栏交互模块；搜索只过滤当前显示，播放仍按完整歌单以及 `type + id` 定位。Header 使用全宽大封面、顶部 scrim、底部羽化渐变、两行以内标题与描述，以及“播放全部 / 收藏”双按钮。禁止加入分享人、VIP、热播等非产品字段。
- 顶栏动作顺序固定为搜索、分享、更多；分享复用 `ShareBottomSheet`，更多复用 `PlaylistActionBottomSheet`。顶栏和播放横幅的空白区域必须消费点击，只有显式“播放全部”与播放图标可以开始播放。
- 歌单详情只保留 `activity_playlist_detail.xml` 中一份 52dp 紧凑工具条，并与“我的”页共用 `CoordinatorLayout + AppBarLayout + CollapsingToolbarLayout` 推拉门结构：封面、标题、描述和双按钮位于 `parallax` 折叠层，工具条作为无 `scrollFlags` 的 AppBar 直接子项向上推进并固定在 Header 下方，顶部 Header 按同一 200dp 折叠进度向下渐显，最终在封面前闭合。四类详情页统一使用静态 `PlaylistDetailHeaderController`、`PlaylistDetailContentAdapter` 和 `PlaylistDetailInteractionController`；不得恢复 RecyclerView Header、`playAllAnchor` 手动位移或 Header/外层两套工具条显隐切换。顶栏不放置批量操作按钮；本地歌单详情页（`LocalPlaylistDetailActivity`）通过粘性工具条右侧的 `batchPlaylistButton` 激活进入 `LocalPlaylistSongManagementActivity`；“我的收藏”详情页（`LovedSongsPlaylistActivity`）同样通过该按钮激活进入 `LovedSongsManagementActivity`，KG/WY 在线歌单详情通过同一按钮进入 `OnlinePlaylistBatchActivity`，不增加顶栏批量入口。
- 本地歌单歌曲批量管理页（`LocalPlaylistSongManagementActivity`）与我的收藏批量管理页（`LovedSongsManagementActivity`）均复用 `layout_pm_batch_selection.xml`、`item_pm_batch_song.xml` 及其规则（Edge-to-Edge、状态栏占位、搜索防抖过滤、40 条窗口滑动分页、全选、反选与危险色确认弹窗），分别以 `PlaylistCollectionManager.playlistsFlow`（删除本地歌单歌曲）与 `LoveManager.loveListFlow`（批量取消收藏）为权威数据源。
- 本地歌单和“我的收藏”不可重复收藏，Header 显示禁用的“已收藏”。“我的收藏”右上角搜索入口进入 `LovedSongsSearchActivity` 独立页面；独立搜索页按歌名或歌手实时过滤展示，但单击结果与“播放全部”都必须使用按当前排序排列的完整收藏列表作为播放队列。
- 2026-12-15 歌曲排序见 [跨端排序契约](../../agents/CROSS_MODULE.md#歌曲列表排序2026-12-15)。自建歌单、我的收藏和本地音乐（全部及独立分组）共用 `librarysort/LibrarySortController`、`LibrarySort`。详情与批量页用同一排序菜单；仅这三类批量页接入 `BatchSongDrag`，按行尾手柄拖动，勾选保留。搜索过滤时禁拖，松手校验原列表和排序版本后按完整列表持久化；普通多选、云盘和在线歌单保持原行为。首次选择手动保存当前完整顺序，后续切换恢复上次手动记录。快捷播放及 NFC 收藏播放通过 `LoveManager.playbackSongs()` 读取当前顺序。
- `pm_local_music.db` V30 新增 `library_sort_preferences`、`library_sort_items`、`library_sort_bootstrap`。排序与原始顺序独立；本机曲库用 recordId，分组区分 groupKey，未登录与本机曲库不入 outbox。账号歌单/收藏经 `LibrarySortStore` 同事务保存排序和 outbox，`SyncManager` 按服务端能力独立发送，升级按账号完整对账；大列表用 `sync/LibrarySortUpload.kt` 分块，超时重试保留 opId。真实路径和 LOCAL 收藏位置不上传，不重排正在播放的队列。
- 播放页 3D 音效入口进入 `AudioEffectsFragment`；音效配置集中在 `audioeffect/` 模块，本地通过 SharedPreferences + kotlinx.serialization 保存，不同步到服务端。`AudioEffectsManager` 绑定 ExoPlayer `audioSessionId` 后使用系统 `DynamicsProcessing` / `Equalizer`、`BassBoost` 生效；宽声场由 Media3 `StereoWidenerAudioProcessor` 在 `DefaultAudioSink` 前做双声道 PCM Mid/Side 处理，处理器旁路时不能直接把同一个 `ByteBuffer` 作为源和目标复制。新增音效能力优先扩展该模块，不要把 AudioEffect 生命周期放进 Activity。
- 普通在线歌曲播放失败继续沿用“播放失败处理”（暂停或切换本地 / 已缓存 / 已下载列表）；播放行为分组新增默认开启的“无源自动下一曲”。仅在换源解析终态 NoAvailableSourceException 且原音源实际取链失败时保留原 Message 并自动下一曲；插播优先，遵循顺序/随机队列，单曲循环也跳过无源项，一轮失败曲目不重复尝试。用户手动操作或实际播放后重置；关闭开关、一起听、暂停恢复、过期请求、账号及配额终态错误不自动跳转。prefer 模式在原有 15 秒总预算内预留原源取链时间。
- `BaseActivity` 的取链失败暂停弹窗提供「知道了」和「打开设置」。打开设置后复用 `SubSettingsFragment` 的设置项定位与 `SettingsTargetPulse`，滚动并闪烁高亮「播放失败处理」。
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
- 通用二级设置页继承 `SubSettingsFragment`，使用 `SubSettingsSection` / `SubSettingsItem` 声明无图标的 Option、Navigation、Info 和 Switch 列表；下载、歌词、同步等新二级设置优先复用该模板，不要复制 Activity 外壳和列表绑定逻辑。
- “设置 - 下载设置”由 `DownloadSettingsFragment` 聚合下载位置、文件名命名规则、默认下载音质（KG / WY）、下载歌词、写入封面、写入标签和写入歌词；主设置页只保留一个“下载设置”入口。下载歌词是独立同目录文件选项，固定为关闭、逐字歌词、逐行歌词、全部四态：逐字模式无逐字时回退逐行，全部模式保存所有可用版本；KG 使用 KRC/LRC、WY 使用 YRC/LRC、云盘保留服务端 LRC/TXT，KW 当前无歌词来源。歌词文件使用音频实际 basename，下载后的本地读取顺序为 KRC/YRC、LRC、TXT；原“写入歌词”仅控制音频标签内嵌，二者不得混用。二级设置项的 `summary` 可选，不传时保持单行居中，传入时标题在上、较小且较淡的说明在下。
- 下载任务仓库在后台恢复 `pm_download_tasks.db`。下载管理「已完成」先从任务快照读取 30 条，冷启动时可经 SQLite 索引读取首批记录，恢复期间按最近一条记录续查，恢复后切换到完整任务快照。搜索、总数、批量选择、清理和播放全部基于完整任务结果，任务文件可用性继续随可见行检查。
- 歌曲下载统一先写入 `download/task/DownloadTaskRepository`，再由 `DownloadManager` / `DownloadTransferKernel` 执行；任务状态覆盖准备、下载、文件处理、完成、失败与取消，音频目标路径和实际歌词 sidecar 路径必须随任务持久化。下载管理读取同一仓库提供的首批记录与任务快照，批量下载复用同一任务入口。任务记录保存在独立 `pm_download_tasks.db`；重启后按任务状态与已验证的文件恢复，传输中断暂停，保存中断可仅重试保存。
- 歌曲下载入队前由 `DownloadQueueCoordinator` 联合 `download/quota/SongDownloadQuotaRepository` 统一门禁：先按本地已存在/活跃队列预过滤，仅对实际需新建任务的曲目按批次调用加密接口 `POST /api/song-downloads/v2/prepare` 预检配额（不扣次）；联网失败或配额不足时阻断入队，并由 `BaseDownloadActivity` 调用 `SongDownloadQuotaDialog`（复用 `PmMinimalDialog`）提示剩余配额。
- “设置 - 状态栏歌词”直接进入 StatusBarLyricSettingsFragment；普通歌词样式、颜色预设仅由播放页歌词设置 Sheet 调整。
- 全局歌词字体由 `ui/player/font/`（`LyricFontModels`、`LyricFontStore`、`LyricFontManager`）统一托管，支持系统默认、SAF 本地导入 `.ttf/.otf` 与从 `/api/client/lyric-fonts/catalog` 按需下载（≤25 MiB、魔数/SHA-256/`Typeface.createFromFile` 校验与损坏回退）；入口位于歌词设置「歌词字体」（`LyricFontPickerFragment`，支持大屏右侧抽屉）。所选字体全局同步生效于主播放器 `KaraokeLyricsView`、`LyricsAdapter`、`AccompanistLyricsHost`、设置预览 `LyricPreviewController`、封面双行歌词 `CompactLyricsView` 及状态栏歌词 `StatusBarLyricView`（含动态高度重算与热刷新）。
- “设置 - 数据管理”由 `DataManagementFragment` 聚合收藏与同步、缓存管理、导入与导出，顺序固定为“收藏与同步、缓存管理、导入与导出”；“收藏与同步”进入 `FavoritesSyncSettingsFragment`，展示登录状态、最近同步、错误状态并提供“立即同步 / 去登录”入口；原 `DataManagementFragment` 的页面标题改为“导入与导出”，继续负责本地收藏和歌单的备份、恢复及清除，并承载故障统计与上报。主设置页入口顺序为播放设置、状态栏歌词、下载设置、外观主题、数据管理、更多设置；Debug 构建中的开发者调试位于反馈之前。
- “导入与导出”页保留本地数据的收藏歌曲、歌单总数、数据占用三项指标；歌单与收藏、播放日志卡片采用图标加标题左侧、操作按钮右侧的左右布局，歌单与收藏使用同款“导入 / 导出”按钮，页面不展示额外说明文案；故障上报以同款卡片承载统计和上报按钮。前三张卡片标题左侧统一使用 `data_icon_local.webp`、`data_icon_playlist.webp`、`data_icon_diagnostics.webp` 渐变图标。

## 自定义音源取链提示

- `MediaItemFactory` 在本机副本和完整播放缓存均未命中、进入自定义音源播放路由后，通过 `PlaybackSourceStateStore` 跟踪取链。搜索、歌单、播放队列与手动换音质共用该流程。队列占位、离线恢复和后台预热不弹提示。
- `App` 在取链超过 200ms 时显示「正在加载中」，成功、失败、取消或达到 30 秒时关闭。30 秒为轻提示上限，音源回退继续遵循原取链规则。临时消息结束后，仍在取链且未达上限时恢复加载提示。

## 播放故障上报

- `fault/` 模块负责播放取链诊断、应用崩溃留存、敏感字段脱敏、SQLite 持久化和故障批次上报；`playback_fault_logs` 位于 `pm_local_music.db`，记录 KG / WY / KW 取链失败、空/非法 URL、在线歌曲 ExoPlayer 播放失败，以及 `GlobalExceptionHandler` 同步落盘的未捕获崩溃/关键异常堆栈（`scene="app_crash"`，向旧服务端上报若遇 scene 拒绝则自动降级 `play_url` 保留堆栈），最多保留 300 条。
- `PlaylistCollectionManager.addNetworkPlaylist` 与 `FavoritePlaylistsDbStore` 将网络收藏与三方歌单导入统一按规范源类型（`KG` / `WY`）判重、落库与删除，并兼容历史 `IMPORT_KG` / `IMPORT_WY` 记录，避免类型不匹配触发 `NoSuchElementException`。
- 播放请求通过 `PlaybackTraceInterceptor` 在 Gateway 签名后采集真实请求地址、参数、`n` nonce 和限长响应；内部追踪头发出请求前必须移除。下载请求不启用追踪，成功取链的追踪信息随 URL 缓存以关联后续播放器错误。
- 设置页“播放设置”进入 `PlaybackSettingsFragment`，其中“播放切换”继续沿用原自动切换列表行为；“更多设置”当前只提示暂未开放；Debug 构建中的“开发者调试”位于“反馈”之前；故障上报已合并到 `DataManagementFragment` 的“导入与导出”页，展示当前总数、最近 7 天、待上报数、最近错误和上次上报时间。
- 故障上传走 `SystemApiService` 的 AES-GCM `POST /api/fault-reports`。未登录可匿名上报，登录时只携带 Bearer token 供服务端绑定用户 ID；成功后只能按本次提交的日志 UUID 更新 `is_upload=1`，不能全表无条件更新。

## 一起听补充

- Android 端一起听代码集中在 `listen/` 模块，包含 HTTP 仓库、Socket.IO 客户端、状态管理和服务端字段模型；播放器页只负责展示入口、房间面板和播放控制意图转发。
- 一起听二维码与扫码链接统一由 `ListenTogetherScanLink` 生成和解析：分享链接使用 `https://pisamusic.partialy.cn/scan?type=listen-together-join&roomId=<房间号>`，外部唤起使用 `pisamusic://scan`。侧栏扫码、播放器扫码和 Scheme 冷启动最终都交给播放 Fragment 的同一加入流程；跨房间必须先确认、验证目标房间并等待旧房间离开 ACK。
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

## 歌词翻译与音译共用槽位（2026-11-27）

- 数据源与解析：`WyApiService` / `WyCookieRepository` 升级为 `lyric/new`，`WyLyricResponse` 补齐 `tlyric`、`romalrc`、`ytlrc`、`yromalrc`；`LyricParser` 与 `SecondaryLyricAligner` 统一解码 KG KRC 头部 `[language:<base64>]`（`type == 1` 翻译、`type == 0` 音译并清洗英文占位空格），对 WY 副歌词采用 `50ms` 精确优先 + `800ms` 不抢占相邻行的两阶段时间戳对齐（跳过 JSON 元信息行）。
- 本地缓存兼容：`LyricRepository` 为 `SongType.WY` 使用 `PM_WY_LYRIC_V1:` 前缀 JSON 打包（`source` 带 `_v2` 后缀）存入既有 `lyric_index` / 缓存文件，不动 SQLite 表结构；命中无 `_v2` 标记的旧 WY 缓存时自动联网刷新升级。
- 状态与切换入口：偏好持久化由 `LyricDisplayPrefs.getSecondaryLyricMode / setSecondaryLyricMode` 管理（`TRANSLATION` / `ROMANIZATION` / `OFF`，默认翻译；缺失所选项时智能回退，显式 `OFF` 跨歌保持）；设置面板 `LyricSettingsSheet` 与 preview 同步支持配置和预览；歌词页右下角 `SecondaryLyricToggleView` 提供线条态双轨竖向药丸（上 `音`/下 `译`）或单轨圆形开关（关闭呈 `60%` 次级色，激活呈 `100%` 纯白，无副歌词自动隐藏）。
- 多视图对齐：副歌词统一比主词小 `1sp`（下限 `11sp`）、保留宽松垂直间距，非当前行保持未唱色，当前行跟随主词进度平滑染色且不叠加弹跳/海浪/打字机等主词动效。完整歌词页 `AccompanistLyricsHost`（`AccompanistAlignedLine`）、自绘 `KaraokeLyricsView`（默认 + 6 款特效，由 `KaraokeLyricLayoutEngine.measureRowDualLayout` 与 `SecondaryLyricCanvasDrawer` 协同）、`LyricsAdapter` 全部适配；封面页 `CompactLyricsView` 在开启且存在可用副歌词时切换为单组「主词 + 副词」（类桌面歌词），关闭或无副歌词保持 3 行主词滚动；状态栏歌词 `StatusBarLyricView` 保持单行主词不变。

## 评论富媒体（2026-11-30）

- 原生评论页 `SongCommentsActivity`、`SongCommentAdapter` 支持 KG 图片缩略图与全屏预览、WY 语音药丸及转写。字段、Cookie 与行为规则遵循[跨端契约](../../agents/CROSS_MODULE.md)；`SongCommentRepository` 使用 `CookieSessionHttp.extraCookies` 发起 WY 主列表请求，不回写音源 Cookie。
- `CommentMedia` 使用独立无 Cookie、禁重定向的 OkHttp 客户端，限制传输和图片解码尺寸；语音使用内存 ByteArrayDataSource，不使用歌曲缓存或 MediaSession。`CommentVoicePlayer` 持有独立 ExoPlayer 和回调代次；`CommentVoiceTakeover` / `PlayerEngine` / `MusicController` 持有主曲接管权与专用暂停、恢复路径，不走普通手动播放意图。
- 切歌、主动 seek、切音质、定时关闭与系统媒体控制取消接管；应用后台或关闭评论按条件恢复；音频焦点丢失、耳机拔出和共存阻塞不强制恢复。一起听启用/加入时拒绝或停止语音。实际焦点及交互需真机验收。

- 酷我 W 搜索使用 SystemApiService.searchKuwoLegacy + KwRepository，直接请求 Pisa Server 的 offset/limit 分页接口；不再创建旧 KW proxy Retrofit。WN 仍走 music-service；重复页无新增曲目即停止加载，保留现有统一取链与下载配额。

## 多音源歌曲分享与一起听（2026-12-01）

- `MusicSourceRuntime.canShareSong()` 以已实现在线音源、有效 ID、整体启用及在线模式判断单曲分享，不再依赖 SHARE 或试运行标记；歌单分享继续沿用原规则。`ShareRepository` 同样校验源，空歌名/歌手采用中文占位。Spotify 尚无取链实现，不纳入。
- `ListenTogetherModels` 支持 14 个在线源（含 cloud 和 KL），按 canonical source 恢复房间歌曲。扩展字段按协议白名单传递，房间和队列各设备独立取链。与 Server 和 Pisa Music桌面端同步升级。
- 音质仅下载标签仅次级色文字居中。

## DSP V2 音效核心（2026-12-07，MVP 代码已接入，待真机验收）

- 音效以 AudioEffectsManager 的不可变 DspSnapshot 为唯一运行配置；V1 与自定义预设迁移至 V2，旧数据保留，未知版本不覆盖；变更合并延时写入，A/B 旁路不持久化。
- PlayerEngine 常驻 AudioEffectsRenderersFactory / DspAudioSink，每个 Sink 独立 PisaDspAudioProcessor；PCM16 Mono/Stereo 处理，其他声道旁路，禁用浮点输出、offload、压缩 passthrough 和 tunneling；OFF/A/B 稳态逐字节透传，不因音效参数重建播放器。真实渲染异常沿既有原生 Renderer 降级，不重新启用系统 EQ/BassBoost。
- DspEngine 两条预分配路径，增益/平衡 20ms 平滑、滤波器等拓扑 30ms 交叉淡化；PEQ、音色、空间、增益、限幅统一软件处理，不增加 PCM 帧数。ReverbStage 独立实现阻尼反馈延迟与全通扩散，六种环境、干湿比、预延迟、阻尼可调；混响在限幅前运行，seek/flush 清尾音，切换配置沿用双路径淡化（不保留完整旧混响尾音）。
- Media3 1.11.1 源码核查：onProcessedStreamChange → handleDiscontinuity → drainToEndOfStream → AudioProcessingPipeline.flush，Processor.onFlush 清历史；已测试 Processor drain/flush，不等于实际 gapless 设备验收。
- 音效页保留原 UI，使用 DspAdvancedControls 分页面板（A/B、PEQ A/B/C 存档、音色、空间、输出、环境混响及实际运行状态）；新增清透 HiFi、耳机自然声场、音乐大厅、温暖模拟四套独立调校，保留旧预设 ID。MVP 不含频响图、更多目标曲线、高精度输出、车载及节奏遥测。真机格式、听感、切歌/seek、蓝牙/后台、降级恢复和性能 P95 门槛尚未验收；频响/系数重算目前发生在配置切换缓冲边界，后续按实测优化。仅统计 Processor 格式和近期 buffer P50/P95/max 等基础指标，完整降级原因/次数诊断尚待补齐。

## NFC 音乐贴纸 V1（2026-12-08）

- 独立协议 pm://action/nfc/play_song、play_playlist、play_favorites，支持 KG/WY/QQ/KW 在线音源、本机收藏及 KL 单曲。KW 单曲必须含 songname，只走 W（KwRepository）第一页 20 条精确 RID。标签保存稳定标识。
- NFC 中心的单曲和歌单入口复用 `SearchActivity`。搜索结果和详情的更多菜单通过 `NfcUiLauncher.write` 直接启动 `NfcWriteActivity`，关闭写入页回到调用页面。从 NFC 中心发起搜索时，搜索返回原来的 `NfcCenterFragment`。中心的「播放收藏」和「读取标签」直接打开同一读写 Activity。
- nfc/protocol、nfc/playback、nfc/hardware、nfc/ui 负责协议校验、解析、写入校验与 NDEF/AAR 读写；单曲校验强制回源，不取播放链接、不扣次数；未校验时写入前自动校验。读写页前台拦截标签、覆盖确认校验同一标签、写后回读，格式化后可能需要重新贴近验证。`NfcCenterFragment` 挂载单层顶部硬件状态卡（`view_nfc_center_header_refreshed.xml`，复用 `ic_nfc_24`），`NfcWriteActivity` 统一使用焕新布局 `activity_nfc_write_refreshed.xml`。
- NfcEntryActivity 仅处理 NDEF_DISCOVERED；MainStartupCoordinator 通过启动强制检查后消费待执行动作；NfcActionCoordinator 去重、取消旧动作、校验账号代次及一起听状态；MusicController 使用现有播放路径和队列提交边界，成功后展开播放 Fragment。冷/热启动、实体标签兼容性与四音源真机实际播放待验收。

### 本地词图（V1）

- 发布开关：根包 `ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH`、`ReleaseFeatures.PERSONAL_CLOUD_UPLOAD` 当前均为 `true`（Debug/Release 一致）；关闭时隐藏相应入口并限制任务执行，保留已有数据、单曲手动匹配及云盘浏览、播放、删除、共享云盘投稿。Yixi 打包版仍默认关闭两项能力，正式发布策略变更须独立确认。
- `localmedia/LocalSourceTag.kt`、`LocalSourceTagResolver.kt` 与 `utils/LocalAudioMetadataReader.kt` 只读识别 `pm-info`；主库 v26 持久化来源、读取状态和文件签名，旧记录惰性补读，不改变 LOCAL 播放 ID 或原音频。文件签名不可靠时不得复用缓存标签。
- `pm_media_index.db` v4 由 `localmedia/LocalMediaMatchSchema.kt` 维护迁移，历史歌词匹配保留为 MANUAL；自动歌词写入事务内禁止覆盖手动记录，读取时校验文件签名。本地原有逐字词优先于自动逐字词，自动逐字词优先于普通词。词图任务表由任务调度及任务中心共同使用。

- 精确歌曲详情统一通过 `network/metadata/ExactSongMetadataRepository.kt`（KG/WY/QQ/KW；KW 复用前20条 RID 过滤）；NFC 保留原 PLAY 能力与快照校验，词图使用 SEARCH 能力，不取链。`localmedia/LocalMediaSourceResolver.kt` 优先标签精确元数据、失败兜底 KG，网络/429 交由任务层退避；`LocalMediaMatcher.kt` 复用 `PlaybackSourceNormalizer`、`PlaybackSourceMatcher` 相似度，词图独立权重、版本与时长约束、同 mix ID 去重及低置信度待确认。

- 词图资源层：`localmedia/LocalMediaLyricFetcher.kt` 复用 `LyricRepository.fetchMatchCandidate`、`validMatch` 和现有歌词版本通知；`LocalMediaResourcePolicy.kt` 区分缺词、逐字词升级和无需处理，自动更新不能降级有效逐字词。`LocalMediaCoverFetcher.kt` 复用 `DownloadCoverFetcher` 的封面候选、Referer、大小及图片校验；严格模式传播网络错误/429，使用无认证 CDN client。`LocalMediaCoverStore.kt` 将图压缩为长边最多500px、WebP最高200KiB的内容寻址私有文件，原子移动后写入 `cover_index`。`LocalMediaCoverRepository.kt` 提供手动/内嵌/自动顺序读取及版本流；旧播放封面索引写入不能覆盖匹配图。提交前校验文件签名及任务代次条件，原始音频只读。

- 批量词图任务层：`LocalMediaMatchTaskStore` 复用 `pm_media_index.db` v4 已建表；创建时以稳定本地 recordId 及播放 key 固化完整任务范围，单曲词/图状态独立，资源索引与成功检查点同事务写入。`LocalMediaMatchCoordinator` 默认3首并发，标签直接取词、缺图精确查询，资源缺失按 KG 匹配兜底，临时网络/429/5xx 统一退避（每项最多2次重试、尊重可取得的 Retry-After），低置信度保存最多5个候选并释放 Worker。`LocalMediaMatchScheduler` 复用标准 CoroutineWorker + Hilt EntryPoint、联网约束、唯一 WorkManager 任务，每段最多6分钟后追加续跑；App 启动恢复可运行任务，暂停/取消通过 generation 阻断旧提交且保留成功资源；人工确认及失败重试在当前活动任务结束后重新入队。文件签名不可确认时保守跳过，不误关联；不新增常驻服务或通知权限。新增 JVM 策略测试和独立 SQLite androidTest（已编译，尚未安装执行）。

- 本地词图 UI：本地页/分组详情三点菜单新增“批量词图/词图任务”，多选操作菜单接入已选记录；范围以 DB 完整快照为准，云盘不显示。配置/人工确认/历史共用 `layout_local_media_match_sheet.xml`（PmSheetLayout + PmBottomSheet）；候选复用多选歌曲行、音源标签和现有歌词解析，预览按需加载，允许 KG 人工重搜、独立确认缺失资源，未选资源跳过。任务中心 `LocalMediaMatchActivity` 使用真实进度、分页/筛选/历史与暂停继续取消重试；确认任务在当前活动任务结束后重新入队。真机 UI 验收待执行。

- 本地词图展示：`LocalMediaCoverRepository` 统一手动图/内嵌图/自动图读取，按本地引用、文件签名、封面版本共享 6MiB LRU（含空图），匹配成功后逐曲失效；`LocalCoverLoader` 订阅对应引用，`LocalCoverViewBinding` 负责普通歌曲行 attach/detach 与生命周期，收藏/歌单歌曲行复用 `SongListItemBinder`，分组及多选复用原加载器。`LocalSongStore` 复用同一 Repository，不修改原文件和 LOCAL 身份。歌词版本沿用 `LocalLyricMatchRepository.versions`，本地页/编辑页“词”标识按有效签名判断，全屏与状态栏沿既有版本重载。迷你播放器按当前曲版本更新，刷新代次屏蔽迟到图；全屏以 displaySong 副本及封面版本刷新 CD/动态色板，同曲不触发切歌动效。`PlayerEngine` 通过 `LocalNotificationArtwork` 仅更新当前匹配 MediaItem 的 MediaMetadata（<=200KiB artworkData），不主动 prepare、seek、重建队列、取链；真实设备的 Media3 无中断及通知显示仍待验证。迷你播放器的队列弹窗与历史详情显式绑定宿主生命周期，和全屏队列共享 SongListItemBinder。本地歌曲行优先读取本机封面，随后使用队列已有内嵌图或缓存缩略图，最后显示占位图。离线模式下队列封面仅使用本地数据和图片缓存。资源清理须主动发对应版本通知，不能仅删数据库。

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
- 经典、黑胶封面点击共用 PlayerThemeQuickSheet；简略歌词及左右滑动继续进入歌词页。快捷面板展示内置、三个经典背景、已安装兼容主题、自定义主题，点击即保存并保持面板；更多关闭后进入 PlayerThemeFragment。
- 主题预览由 ThemeThumbnailResolver / ThemeThumbnailBinder 统一加载静态截图，支持 thumbnailAsset、约定 assets/preview.webp 及可选 thumbnailUrl，缺失或失败回退 Canvas。气泡水暂用冬雪截图，默认 classic-disc，水环资源仍可供自定义黑胶使用。
- SongCoverRequestBinder 使用独立 Coil 请求和显式尺寸（256–1024px），不依赖隐藏经典舞台的测量；保留候选回退、generation、禁止硬件位图、显示层 crossfade。舞台共享最终 Drawable，不重复请求封面。

## 播放器主题中心 V1.2

- 焕新/经典/自定义一级面板继续复用 PmAnimatedTextTabs + ViewPager2 + PmRetainedViewPagerAdapter；自定义工坊 V2 按实测可用宽高（含系统 Insets、联动条、底栏）自适应：紧凑窗口使用预览两侧七入口（左背景/封面/粒子/图标，右按钮/进度条/性能），高度足够时预览顶对齐且保留相近尺寸，同一批入口移至预览与立即使用之间按 5+2 两行展示；底部始终仅立即使用。分类设置统一 ThemeEditorOptionsSheet（PmBottomSheet + PmSheetLayout），关闭保留草稿，立即使用一次性保存主题及全局性能。星球 12 形态复用真实渲染，图标/底壳着色独立；旧主题光晕默认 1.0，星空配色未声明则兼容旧值。
- 进入创建/编辑工坊时底部当前使用条只按实际高度 translationY 下滑，退回上滑，无 alpha 动画；隐藏态阻断点击与无障碍焦点，配置流更新不得恢复显隐。焕新主题馆与自定义海报点击统一 ThemePreviewSheet，复用 PmBottomSheet、PmSheetLayout、ThemeLivePreviewCanvasView，模拟预览与真实播放隔离，按钮固定底部，退出及宿主后台暂停/释放对应渲染。自定义更多仍提供直接编辑、使用、重命名、复制、删除。主题存储、渲染器、快捷面板和远程包契约不变。
- 黑胶舞台盘心由 VinylCenterHoleRenderer 复用经典 CD 的 6.5% 孔径半径、20.5% 内圈半径与 #78000000 色值；独立碟盘图层挖孔（包含投影），不清除背景或唱臂。实时预览及 Canvas 海报共用，经典方封和静态截图不变。

## 播放器在线主题包 V2
- ThemeCatalogCodec 支持统一响应和旧裸目录，非法目录不覆盖缓存；查询 catalogProtocol=2，同时校验 App/引擎版本、ZIP 长度、SHA-256 与声明版本。已安装主题不因下架或回滚强制卸载/降级。自定义更多菜单导出 ZIP，使用 SAF 保存、手动指定 ID 和版本，打包引用资源与静态预览，不输出本机路径。

## 车载蓝牙歌词 V1（2026-12-10）
- 设置 → 歌词设置 → 车载蓝牙歌词；默认关闭。bluetoothlyric/ 独立负责指定设备/自动/手动激活、A2DP 路由、时间轴、限频及配置，MusicService 生命周期管理；不新增服务、不依赖状态栏歌词。
- PlayerEngine 仅在现有 PlaybackIntentForwardingPlayer 外包装 BluetoothLyricSessionPlayer，使用原 Timeline、Tracks 和当前元数据进行 Session 视图覆盖，禁止为歌词修改真实 MediaItem、缓存键、播放队列或重建 Session。切歌、失去明确蓝牙路由、关闭时恢复原始元数据；旧系统不能确认路由则保守停止。
- 设备 ID 仅本机保存，排除 Android 备份和迁移，不记录 MAC 或每句歌词。普通行更新默认 500ms 限频、边界调度；LRC 不猜测间奏。诊断明确仅确认媒体会话输出，实际车机必须手工验收。见 [实施计划](../docs/player/2026-12-10-bluetooth-lyric-v1-plan.md)。

## 在线歌曲优先使用本机文件

- `OfflineSongIndex` 通过完成下载记录和有效 `pm-info` 建立原曲关联，`MediaItemFactory` 优先选择可读本机副本，`SongListItemBinder` 在歌手名前展示下载图标。遇到文件缺失、不可读或读取失败时回到缓存和在线流程。
- 已关联副本通过本地文件引用及现有读锁参与播放和删除保护。歌曲原身份继续用于队列和歌词，手动音质与一起听遵循原播放规则。
- `LocalOnlineSongResolver` 读取当前本机文件的 `pm-info`，历史下载可通过可信完成记录补足原曲身份。本地列表、经典播放器和类 Apple Music 播放器按原曲能力复用评论页、下载音质面板和分享面板。原曲快照只用于这三项操作，本地路径和内嵌资源留在设备上，切歌后丢弃迟到操作。
- 从本地副本下载原曲总是打开音质选择。按可读任务的实际音源和音质标记「已下载」，发生换源或降档时另外标记已有的请求档位。只有文件格式可辨时显示本地格式，由用户选择在线档位。酷狗评论缺少混合歌曲 ID 时沿用精确 Hash 核对。

## 播放物理缓存优先 V2（2026-12-11）
- `MediaItemFactory` 通过 `PlaybackCacheFirstSelector` 在换源/取链前检查原源当前音质完整物理缓存，再检查同源实际音质与允许的历史换源映射；仅自动音质允许查询旧版同源音质目录，不以试听缓存替代整曲。`PlayerEngine` 激活已准备的队列媒体项时仅做本地缓存复核，未命中保留当前有效 MediaItem。强制原源、一起听、排除候选、音质授权、路由指纹及音源能力继续生效。完整性由 Media3 Span 实时复核，部分/丢失缓存不作为完整命中。
- 本地库 v29 新增 `playback_cache_aliases`，保存请求缓存键和实际物理键，不保存 URL，不依赖换源匹配 TTL；每个请求键最多 32 条历史映射，物理目录删除触发映射清理。旧索引不搬迁、不删除；无法还原的历史换源映射仍沿用现有匹配缓存及正常网络回退。路由变化不绕过原资源身份校验。
- `CacheManagementFragment` 歌曲缓存新增查看入口，`PlaybackCacheSongsFragment` 原生列表支持本地分页、歌曲/歌手/专辑/音源/ID 搜索、完整/部分筛选、详情及缓存键复制；以 Media3 快照复核状态和字节数，不读取源站 URL，不请求封面/元数据网络接口。诊断通过 `PlaybackCacheDiagnostics` 记录 `media_cache_hit`、`media_cache_miss`、`media_cache_alias_hit`、`media_cache_range_hit`、`media_cache_invalid`；分片事件由 Media3 实际读取回调产生，保留音源、音质、缓存键摘要和实际读取字节。

- 2026-12-12：KG 搜索联想仅走 NativeMusicClient /v2/getSearchTip（searchtip.kugou.com 路由），使用匿名原生签名与独立公共缓存命名空间 kg|native-v1|suggest；失败不回退网关，普通歌曲搜索策略不变。

- 音乐接口路由由 MusicApiRoutePolicy 统一选择。启动和推荐首页手动刷新时更新代理模式及版本，账户与下载权限刷新保留当前模式。搜索、联想词、热词、评论、歌词及音质查询只读本地路由快照。缓存按路由代次隔离并拒收迟到结果。

- KG 搜索热词：NativeMusicClient.hotSearchKg /api/v3/search/hot_tab，KgRepository.getHotSongs 统一服务搜索页与发现页；正常仅官方匿名直连，应急代理恢复旧路径，HOT_SEARCH 缓存按模式版本隔离。

- 萤火计划授权、投稿列表和奖励明细支持 KL，复用 Server 授权能力和既有彩色音源标签；不在本机保存投稿凭据。
- 2026-12-13 公共 KG/KL 原生协议与萤火本地登录 V1：`network/nativeapi/auth/` 与 `network/nativeapi/kg/` 抽取 KG（`1005/20489`）与 KL（`3116/11440`）无状态直连登录、多账号短信（`34175`）与 V3 设备注册能力，供概念会员与萤火共同复用；`network/credentialcontribution/` 新增 `LocalContributionLoginEngine`、`RemoteContributionLoginEngine`、`ContributionSubmitRepository`（独立脱敏加密通道）；`ContributionAuthBottomSheet` 每次打开默认本地模式（仅 KG/KL 可选，WY/QQ 置灰提示切换远程），遇多账号短信时弹出 `ContributionSmsAccountPickerSheet` 选择账号。

- 2026-12-13 客户端音源直连 V3：
  - `MusicApiRoutePolicy` 扩展 `MusicApiRouteDecision`，分离音源身份与 `protocolSource`：KL 评论/歌词/热词/联想词复用 `kg` 协议，KL 搜索与下载音质保持 `kg-lite` 独立协议与缓存命名空间；`MusicSourceRuntime` 解耦 `KGL` 的 `SEARCH`/`LYRICS`/`QUALITY` 与 `kgLiteServiceBaseUrl` 强绑定。
  - `network/nativeapi/qq/` 新增 `QqNativeCrypto`（含 `zzc` 签名与 QRC 自定义 3DES-ECB + Zlib 解密）、`QqDeviceSessionStore` 与 `QqNativeClient`，接入 QQ 搜索、详情、评论/楼中楼、逐字 QRC 歌词与下载音质直连，并接入 KL 官方搜索直连；`SongCommentsActivity` 开放 `KGL` 评论入口。
  - `LyricRepository` 与 `DownloadLyricResolver` 统一播放/下载/手动匹配歌词入口；`SongDownloadQualityRepository` 对 `KG`/`KGL`/`WY`/`QQ` 接入官方动态音质查询直连（`downloadCatalogForDynamicQuery`），其中 KG/KL 调用 `/v2/get_res_privilege/lite` 显式携带 12 档 `qualities` 数组（含 `viper_atmos`、`viper_clear`、`viper_tape`、`viper_hifi`、`dolby`、`multichannel`、`acappella`、`super`），公共缓存命名空间使用 `native-v2|quality-info`；`KGL` 播放 4 态权益查询仍走 Server。
  - QQ 歌词由 `QQLyricParser` 将 XML 的 `LyricContent` 属性内的字面换行转为字符引用，再用 Android XML 解析器读取，保留原词、译词与音译的行边界。`QQLyricXmlTest` 覆盖播放解析与手动匹配候选校验。
  - `LocalMediaSourceResolver`、`LocalMediaMatcher` 与 `LocalMediaMatchConfirmSheet` 接入 QQ 本地批量词图匹配（仅 KG/WY/QQ，KL 不加入），并修复 `LocalMediaMatcher.rank` 过滤掉 WY 的问题及跨源去重键前缀。

## 原生歌曲评论交互 V1

- 四源评论读取、楼中楼及歌曲 ID 解析固定官方原生直连，KL 匿名读取复用 KG、认证读取使用独立个人概念账号。认证请求跳过公共缓存和普通 HTTP 诊断；拒绝账号世代变化及资源失效前的迟到响应。
- `CommentTextFormatter` 用同一楼层已加载的作者资料按用户 ID 或评论 ID 解析回帖称呼，追加分页时重新解析。楼主判断继续沿用 ID，正文引用中的旧昵称不参与称呼渲染。缺少作者资料时使用结构化目标昵称或「该用户」。
- 楼中楼已加载的回复按点赞数降序展示，同赞保留加载顺序，分页按源端游标继续获取。
- `network/comment/CommentEvidence.kt` 记录同账号、歌曲、根 ID、评论 ID 的直接读取证据，有界且十分钟过期；`CommentWriteCoordinator.kt` 从证据重建写入目标，拒绝 UI 自报归属。发送、回复、删除走 `network/nativeapi/NativeCommentWriteClient.kt`，禁止代理、换源及自动重发；成功或结果未知按歌曲更新持久化缓存世代，KG/KL 共享公开池。
- `SongCommentsActivity` 在 Debug 和 Release 均显示底部输入栏，登录个人账号后支持发表评论、回复及删除本人评论。写入协调层校验账号世代和目标证据，提交中互斥，结果未知要求用户核对后解锁；不因刷新失败重复发送。点赞数仅展示。KG 设备字段兼容 mid/KUGOU_API_MID/kg_mid 与 dfid/kg_dfid，字段冲突时拒绝写入。
- 评论登录复用侧栏「导入歌单」进入的个人三方账号：KG/WY 使用 MusicCookieManager，QQ 使用 QqMusicSessionStore，KL 使用本机 ConceptVipAccountStore；禁止公共凭据。未登录允许匿名阅读，点击评论输入栏或回复入口会引导进入三方账号页。返回后重新加载评论；已知过期的同世代会话不可用于评论写入。
- 侧栏「导入歌单」右侧固定 K / Y / L / Q 四个登录状态标签，复用 SongSourceTagBinder 的 accountStatus 模式（不受音源试用标签影响）。本地已保存且未明确过期的三方会话点亮；KL 以独立个人账号存储非空为准；侧栏打开、回前台与三方状态变化刷新。三方账号页新增 KL 管理入口，不改歌单导入支持范围。

## 歌词渲染与帧调度性能优化（2026-12-20）

- `DefaultLyricLineRenderer` 改为单 Pass 双色 `LinearGradient` Shader（消除 `canvas.saveLayer` 与 `DST_IN` 双遍绘制），补充未唱/已落位整段单次 `drawText` 快路径与长词强调（≥1s 轻微放大、≥1.2s 柔和辉光）；`SecondaryLyricCanvasDrawer` 默认样式（`DEFAULT`、`ACCOMPANIST`）改为纯透明度整段绘制（零 `saveLayer`），缓存改为先做原始字段比对消除每帧 Key 分配。
- `KaraokeLyricLayoutEngine` 多行排版统一采用 `paint.getTextWidths` $O(N)$ 前缀和测宽，并对 `buildCurrentLineEffectLayout` 增加原始字段快路径；`LyricFrameRateLimiter` 抖动容差改为自适应 `min(1.2, interval * 0.08)`，防止 144Hz 屏幕下 120 FPS 目标误放行。
- `LyricIdleFramePolicy` 统一托管空闲停帧与防饿死边界唤醒（`shouldKeepExistingWake` 避免 160ms 周期 `bind()` 反复重置定时器漏切 `0:01` 首句）；`KaraokeLyricsView` 在 LRC 逐行与逐字句间空档停掉 `Choreographer` 并按边界唤醒，且快路径推进当前行索引。
- `CompactLyricsView` 增加主行/词宽、副行与下一句截断文本测量缓存，接入限帧器与静止停帧/防饿死边界唤醒，并将超长行 `saveLayer` 垂直区域收缩至单行高度。
- `Accompanist-Lyric`（Compose 版）：`AccompanistAlignedLine` 仅聚焦行读取每帧 `currentPosition()`，副歌词改为纯透明 `BasicText` 柔和过渡；`AccompanistLyricsViewport` 仅在模糊或非 `SrcOver` 混合时开启 `CompositingStrategy.Offscreen`；`AccompanistLyricsHost` 在纯 LRC 逐行模式改为行边界 `delay` 唤醒，停止 120Hz `withFrameNanos` 空转。
- 状态栏歌词（2026-12-21）：`StatusBarLyricEffectConfigRepository` 默认帧率由 30 升至 60 FPS，并通过 `status_bar_lyric.fps_default_60_migrated` 对旧默认 30 做一次性迁移（用户后续改回 30 仍保留）；`StatusBarDefaultLyricRenderer` 改为单 Pass 双色 `LinearGradient` Shader（消除内层 `saveLayer` 与 `DST_IN` 遮罩），补齐整行快路径、700ms 微浮起、长词强调（≥1s 呼吸放大、≥1.2s 柔和辉光）及零 `saveLayer` 层透明度合成；`StatusBarLineTransition` 升级为 320ms 柔和缓出曲线与进退场透明度分离；`StatusBarLyricFrameScheduler` 统一 VSync 单调 `nanoTime` 时基与边界唤醒防抖；`StatusBarLyricView` 改为双槽预分配渲染器复用并将超长句镜头焦点对齐 `RowSweepTimeline`；`StatusBarLyricOverlayController` 将持续播放期 160ms 进度心跳拆为轻量 `refreshOverlayPlayback()`，跳过重复系统服务查询。
- 类 Apple Music 歌词页极致功耗优化（2026-12-21）：新增 `KaraokeInactiveBlurCache`（API 31+），将非当前行硬件高斯模糊从全视口 `RenderNode` 每帧重录重构为「单行紧致包围盒 + 0.5px 量化 `RenderEffect` 复用池 + 双层 `RenderNode` 持久 GPU 纹理烘焙 LRU 缓存（≤24 条 / ≤16MiB）」，软件降级同步复用 `BlurMaskFilter`；`LyricsFadeLayout` 动态裁剪改为单次 `RenderNode` 录制 + 上半区直绘 + 仅底部 28dp 羽化窄带 `saveLayer`；`AppleCapsuleSliderView` 修复 `scrubbingEnabled` setter 去重并复用 `clipPath`；`AppleMusicPlayerFragment` 进度条从 120Hz 改为 80ms 定时并在纯歌词隐藏控制栏后自动停刷；`KaraokeLyricLayoutEngine` 对 `START` 对齐跳过 `measureText` 并以原始字段分组缓存 `RowDualLayout`；`OceanWaveLyricRenderer` 缓存单位宽 `LinearGradient` 复用 `Matrix`；`FlowingCoverBackgroundView` 在硬件加速下以 1/4 分辨率 `RenderNode` 绘制径向光场再缩放贴屏。
