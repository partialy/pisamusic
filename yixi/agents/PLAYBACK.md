# 播放、歌词与实时联动

入口见[模块规范](../AGENTS.md)。源码路径沿用模块相对路径或显式仓库路径。

## 一起听模块规则补充

- 一起听用于与 `pm/` Android 端进入同一房间、共享房主权威队列并同步播放状态；协议基线以 `server/src/realtime/listenTogether/` 与 `pm/app/.../listen/` 实际代码为准。
- 一起听二维码与邀请文案统一生成官网加入链接 `https://pisamusic.partialy.cn/scan?type=listen-together-join&roomId=<房间号>`；链接构造、官网链接和 `pisamusic://scan` Scheme 解析统一走 `src/listenTogether/listenTogetherShareLink.ts`，只接受 `listen-together-join` 与 4-8 位数字房间号。
- 桌面端深链由 Electron main 申请单实例锁并处理冷启动参数、`second-instance` 和 macOS `open-url`；renderer 未就绪或首次用户协议未确认时保留最新有效邀请，主窗口初始化完成后通过只读 `listen-together:invite` 事件投递，不允许 renderer 自行读取 `process.argv`。
- 外部邀请只由播放器栏默认 `ListenTogetherEntry` 消费：未登录时保留房间号并打开现有登录卡，登录后自动续接；同房只打开房间面板；异房必须二次确认，并按“查询目标房间 → 等待旧房间离开 ACK → 断开旧连接 → 加入目标房间”执行，离开失败不得清空当前房间。
- 模块目录与职责：
  - `electron/listenTogether/`：HTTP 客户端（config 明文、创建/查询房间走账号加密请求）、Socket.IO 客户端（单例、websocket-only、ACK 10s 超时、真实 RTT）、service（连接事件与广播经 `listen-together:connection/broadcast` 推送主窗口）；HTTP 与 Socket 连接只允许在 main，renderer 不持有服务端地址与 token。
  - `electron/ipc/listenTogetherIpc.ts`：`listen-together:*` IPC，emit 命令经联合类型白名单校验。
  - `src/types/listenTogether.ts`：两端共享协议类型（main 与 renderer 共同引用，禁止引入 Vue/Electron/Node 依赖）。
  - `src/listenTogether/`：纯规则（`listenTogetherRules/Queue/Song`，vitest 覆盖）、队列引擎（`listenTogetherQueueEngine`）、房间动作（`listenTogetherRoomActions`）与统一播放命令层（`playbackCommands`）。
  - `src/store/listenTogether.ts`：renderer 状态机（房间生命周期、广播/ACK 版本过滤、远端同步竞态保护、450ms 切歌防抖、6s 房主心跳、账号联动清理）。
  - `src/components/listenTogether/`：入口（双形态 chip）、未入房面板、房间面板。
- 房间队列为房主权威：服务端只转发 `QUEUE_EVENT`（SNAPSHOT_REQUEST/SNAPSHOT_CHUNK/QUEUE_COMMAND/QUEUE_DELTA），不持久化队列；快照 200 项/块、块间 50ms；纯指针移动（NEXT/PREVIOUS/PLAY_ITEM）不 bump queueVersion、不发 DELTA，指针靠 `CHANGE_SONG` 的 `queueItemId` 对齐。
- 房主通过 `listenTogetherQueueEngine` 接收手机端拟真 CD 的 `SWAP_AND_PLAY`，按队列版本和当前、目标队列项 ID 校验，播放成功后交换两项并发布队列增量及切歌事件。
- 协议硬约束：`PLAY/PAUSE/SEEK/ENDED` 必须携带 `songRef`；`CHANGE_SONG` 携带 `transitionId` 与 `queueItemId`；只有匹配 pending 的 CHANGE_SONG 才能结束切歌防抖；ACK `applied=false` 不得当成功处理；广播不回发起方，发起方用 ACK 中的 room 更新状态；`QUEUE_EVENT.version` 恒为 0，队列排序只看 `queueVersion`。
- 本地歌曲（`source: "local"`）不支持一起听；云盘歌曲（`source: "cloud"`）以共享 UUID 参与房间与权威队列，`urlParam=id`，各设备经现有 main 云盘接口独立获取播放签名 URL，禁用歌曲（`playable=false`）不可加入。协议歌曲不携带 `filePath` 与真实播放 URL（`url` 发空串），远端播放时取链接口再次判断 active 状态。播放器 localStorage 兼容快照与 SQLite 队列统一使用持久化歌曲 DTO，禁止把运行中的签名播放 URL 写入快照。
- 一起听成员头像由 main 侧 `electron/listenTogether/listenTogetherAvatar.ts` 统一把服务端相对地址转为绝对地址，空值使用服务端默认账号头像；renderer 只展示图片并使用本地默认头像作为加载失败兜底，不要回退成姓名文字。
- 所有新增播放入口（按钮、托盘、快捷键、MediaSession、歌词点击、右键菜单、列表/队列操作、自动续播与失败跳过）必须经过 `src/listenTogether/playbackCommands.ts` 统一命令层，禁止直接调用 `useAudioStore` 的 play/next/prev/seek/switchPlayList/setPlaylist/nextPlay/removeFromPlaylist/reset；一起听权限守卫在命令层与 store，不允许只靠 disabled UI。
- 首页歌曲网格和“查看更多”歌曲页的右键、更多按钮统一复用 `src/components/common/ContextMenu.vue`；菜单至少包含播放、下一曲播放、分享、收藏、添加到歌单、添加到播放队列和详情，详情统一调用 `share/mediaDetailRoute.ts` 打开全局 `MediaDetailDialog`，不得在列表组件复制一套操作逻辑。
- 一起听 Socket 命令可能包含 Pinia/Vue 响应式队列项，调用 preload API 前必须经过 `src/listenTogether/listenTogetherIpcPayload.ts` 转为纯 JSON DTO；不能只依赖 preload 内克隆，因为 `contextBridge` 会在进入 preload 函数前先克隆参数。
- 一起听中“仅添加到队列/下一首播放/清空队列/整列表播放”因 PM 协议无对应命令而禁用或降级为单曲点播，不要自创 PM 不认识的队列命令。
- 验证命令：`pnpm --dir yixi test:listen-together`（纯规则单测）与 `pnpm --dir yixi build:t`；涉及协议字段或队列行为改动时，必须与 PM 真机做跨端联调（双向房主/成员、重复歌曲 queueItemId、快速连续切歌、30 秒断线重连、权限关闭旁路审计）。

## Electron IPC 与桌面歌词规则补充

- main 侧 IPC 必须按职责模块化注册：窗口控制放在 `electron/ipc/windowIpc.ts`，日志放在 `electron/ipc/logIpc.ts`，音乐、持久化、system 继续使用各自 `ipc/*` 模块，不要再把新 IPC 堆回 `electron/main.ts`。
- preload 只暴露最小 typed API，不要恢复旧的 `store-get/store-set`、`get-request-url`、`open-kg-window`、cookie 读取等兼容入口；登录 Cookie 后续需要重新设计专用能力。
- 桌面歌词统一由 `electron/desktopLyric/desktopLyricManager.ts` 管理，窗口必须是透明、置顶、`skipTaskbar: true` 的悬浮层；打开窗口时必须推送最近歌词快照，不能依赖切歌后才刷新。
- 桌面歌词支持 `default`（`web/desktopLyric/DesktopDefaultDomRenderer.ts`，DOM 分词 + CSS `mask-image` 软边扫光 + WAAPI 上浮与长词强调，复用 `src/lyricStyles/amDefaultWordEngine.ts`；间奏三点呼吸灯与收尾吹散粒子复用底层 Canvas，无 DOM 环境回退 `LyricCanvasRenderer.ts`）及 `web/desktopLyric/styles/` 下 7 个独立 Canvas 特效样式（`typewriter`、`ink`、`bounce`、`spotlight`、`neon`、`ocean`、`particle`）。设置页 `DesktopLyricSettings.vue` 按样式将专属参数收纳在手风琴内，窗口尺寸/锁定/覆盖任务栏/通用字体/自动描边与渲染帧率放于通用设置；默认样式固定启用微浮与长词强调并隐藏旧「逐字放大」开关（保留 `wordScaleEnabled` 兼容字段）；切换 `style` 时若桌面歌词窗口已开启，由 `DesktopLyricManager` 自动重载窗口再下发完整快照。
- 桌面歌词状态用快照同步，包含当前歌曲、歌词、播放进度、播放状态、样式、锁定与低能耗状态；renderer 更新歌词时即使窗口未打开，也要把最新歌词送到 main 缓存。歌词跟随切歌拉取与进度同步通过 `src/desktopLyric/lyricPlaybackBridge.ts` 挂载于 `App.vue` 根级，不得放回 `PlayerBar.vue`，确保低能耗模式卸载主 UI 后切歌仍能正常更新桌面歌词。
- 桌面歌词渲染通过 `web/desktopLyric/frameScheduler.ts` 默认限制上限为 60FPS（通用设置支持切换 `30/60/90/120/0 无限制`）；`LyricCanvasRenderer` 在无歌词或前奏/句间静态留白期间自动停掉 `requestAnimationFrame` 并按需唤醒；低能耗模式下禁用桌面歌词控制条 `backdrop-filter`，并在悬浮栏提供返回主界面按钮。
- 低能耗模式由 main 侧 `electron/power/lowPowerManager.ts` + `electron/ipc/lowPowerIpc.ts` 统一管理，“自动低能耗”设置（`autoLowPowerOnMinimize`）写入 SQLite settings 的 `power-setting`。开启自动低能耗后，主窗口最小化或关闭到托盘 10 分钟无恢复则自动进入；托盘支持手动切换进入（隐藏窗口到托盘）/ 退出。进入低能耗不主动开关桌面歌词，保持进入前状态并支持托盘随时控制；`App.vue` 卸载背景层、路由视图、`PlayerBar`、`MainPlayer` 与弹窗宿主，同时暂停播放/空窗时清理 `audio.ts` 定时器（低能耗降频为 2500ms）、按需跳过非均衡器音频分析接入，并挂起 `PlayerControlsActivityTracker` 的 100ms 光标轮询。验证命令：`pnpm --dir yixi test:desktop-lyric`、`pnpm --dir yixi test:player-controls`、`pnpm --dir yixi test:power`。
- 桌面歌词样式和锁定状态持久化统一使用 SQLite settings 的 `desktop-lyric-setting`；设置页、托盘和歌词窗口必须通过同一份 main 快照同步，不要新增独立 localStorage 或 electron-store 设置来源。
- 全局歌词字体由 main 侧 `electron/lyricFonts/lyricFontService.ts` + `electron/ipc/lyricFontIpc.ts` 托管（受管目录 `<userData>/data/lyric-fonts/`，支持本地 `.ttf/.otf` 导入与从 `/api/client/lyric-fonts/catalog` 按需下载并校验魔数/SHA-256），经 `preload.ts` 与 `desktopLyric/preload.ts` 同步到 `useLyricFontStore` 和独立桌面歌词窗口（`web/lyric-window.ts` 通过 `FontFace` 动态注册），统一覆盖主播放器（`CommonLyric.vue`、`AMLyric.vue`）、底栏歌词（`PlayerBar.vue`）与桌面歌词窗口；设置入口位于 `src/components/setting/lyric/LyricFontManager.vue`（挂在 `LyricSetting.vue` 顶部）。
- renderer 捕获请求、收藏、播放、歌词等错误时，UI 只显示简洁提示，同时必须通过 `reportError()` / `electronAPI.reportError()` 写入 main 日志，便于查询堆栈和上下文。
- `electron/music/sourceFallback/` 负责酷狗在线歌曲自动换源 V2（懒加载 KG `/krm/audio`、精确 hash 搜索与按需 `/artist/detail` 官方别名补充；独立轻量 SQLite 库 `playback_source_metadata.db` 缓存曲目/歌手 7 天 LRU、失败 60s 内存节流、异常降级内存；`MATCHER_VERSION = 2` 匈牙利最大权重一对一歌手匹配、版本/Part 序号硬冲突拒绝与最多 2 轮查询规划）；全屏主播放器 `MainPlayer.vue` 支持点击「换」标弹窗说明与 `forceOriginalSource` 一键回源重播（底栏 `PlayerBar` 不显示）。验证命令：`pnpm --dir yixi test:source-fallback`。

## 音乐与播放规则

- 音源优先保持 `kg`、`wy`、`kw` 三源分组搜索，不做跨源去重。
- 普通模式主播放或换源续播取链失败（空 URL、取链异常及符合自动跳过条件的无可用源）按实际失败曲目推进队列，优先插播和 FM 下一曲，跳过已失败歌曲并服从顺序播放的队尾边界。取链失败计数仅存在内存中，连续前三次失败允许自动跳过，第四次失败暂停，合法取链成功立即清零；无其他可用歌曲时提前停止。无可用源仍受 `autoSkipNoSource`、原音源是否已尝试及网络状态约束。
- 播放器加载及播放失败统一提示“播放失败，可尝试切换其他音源”，连续失败最多尝试 3 首，成功播放后重置该计数；一起听模式不做本地自动切歌，游客配额耗尽和主动回原音源失败仍走各自的停止流程。
- 歌词可以先获取并进入 store，不要求首版展示歌词 UI。
- 需要保留 howler 作为播放引擎，避免后续再迁移。

## 听歌时长与等级规则补充

- 桌面端听歌时长统计与等级遵循外层 `server` 不可变播放片段协议（`/api/listening/fragments/batch`、`/api/listening/summary`），通信走 main 侧 `electron/listening/listeningClient.ts` 和系统加密信封。
- 请求固定参数：`schemaVersion: 1`，`platform: "desktop"`，Header 携带持久化稳定 `x-pm-device-id`（SQLite settings 的 `desktop-device-client-id`）。
- 允许统计音源限定为 `kg`、`wy`、`kw`、`cloud`、`local`（`qq` 源忽略不上报）；本地歌曲（`local`）的 `songId` 仅使用规范化标识，严格禁止泄漏 `file:`、`content:`、`/` 或 `\` 等任何本地路径。
- 状态机机制：真实播放片段基于 `performance.now()` 精确计时，本地每 60 秒检查点暂存到 SQLite `listening_active_checkpoint`，单段超 15 分钟自动切片；时长 >= 1000ms 的片段写入 SQLite `listening_pending_fragments`；每 15 分钟或每次启动/登录 session ready 时触发最多 200 条批量补传，支持断网重试与崩溃恢复。
- 用户界面：用户头像下拉菜单前两项展示只读“等级：Lv N”与“累计听歌：n分钟”（按 `floor(totalMs / 60000)` 计算），在菜单展开与账号切换时即时刷新，账号未登录时保持重置。

## 桌面歌词 Canvas 架构与维护规则

- 模块架构与职责分层：
  - `electron/desktopLyric/`：负责 main 进程歌词窗口生命周期管理、SQLite settings repository（`desktop-lyric-setting` version 2 为唯一权威来源）、多屏/跨屏 bounds 校验和最小 IPC。
  - `web/desktopLyric/`：负责默认样式 DOM + CSS Mask + WAAPI 渲染、7 款特效 Canvas 绘制、`AnalyticSpring` 闭式解析弹簧切行与横向镜头、浮点防回拉平滑时钟（`playbackClock.ts`，小漂移温和吸收、负漂移不倒退、硬跳转同步 WAAPI）及全样式副歌词动效（6 款共享特效复用 `secondaryLyricEffects.ts`，其余走软边扫光）。桌面歌词 8 款样式（`default` + 7 款特效）统一接入 `interludeDots.ts` 间奏灯（圆点直径约字号 1/3、距歌词垂直间距 12px）：超过 5 秒前奏/句间（逐行仅前奏）直接切至下一句未唱态并在其顶部开头绘制 3 点呼吸间奏灯，结束后隐藏；同步支持 `outro` 收尾像素粒子吹散。不访问 Node/Electron API。
  - `web/lyric-window.html` / `web/lyric-window.ts` / `web/lyric-window.css`：悬浮交互窗口外壳。Canvas 仅负责渲染歌词，控制栏与调整区域为语义化 DOM 浮层，使用 pointer capture 保证拖拽与缩放不丢帧。
  - `src/desktopLyric/` 与 `src/store/desktopLyric.ts`：renderer 侧主应用通过专用 Pinia store 驱动，`desktopLyricBridge.ts` 监听播放与切歌并向 main 进程广播权威毫秒时间戳与归一化歌词。
- 配置持久化：
  - 桌面歌词配置只持久化到 SQLite `settings` 表的 `desktop-lyric-setting`，格式固定为 `DesktopLyricSettingV2`（`version: 2`）。
  - 旧 `electron-store` 仅用于冷启动一次性只读迁移，严禁回写或恢复旧 schema。
  - 设置变更通过 Pinia store 单一入口 `patchSetting` 提交；`DesktopLyricSettingPatch` 允许仅提交部分 bounds，main 按当前原生窗口补齐，禁止设置页用旧 x/y 覆盖拖拽位置。设置页使用独立编辑草稿，禁止 deep watch 反馈链；数字/颜色通过 300ms 防抖合并 patch，开关/锁定立即提交，切换分区和卸载时发送末次待保存修改。
  - main 将归一、落库后的完整配置通过 `desktop-lyric:setting-changed` 推给主应用，桌面窗口同步接收 setting。主应用 store 持有唯一配置/显隐订阅，先订阅再初始化快照，以内存代次防止迟到快照覆盖新事件，dispose 统一清理；不得用乐观配置替代 main 权威状态。
  - 桌面窗口字号按钮仅通过 `adjustFontSize(-2 | 2)` 提交增量，main 校验 sender 并从当前权威字号计算、归一和保存，然后广播两端；禁止只修改 Canvas 本地设置。字号默认 40、范围 10–64；字重默认 600、范围 100–900，与设置页一致。
- 时钟与动画规范：
  - 所有音频播放进度字段必须统一为毫秒并以 `Ms` 结尾（如 `positionMs`、`durationMs`、`receivedAtMs`），严禁使用浮点秒。
  - KRC 与 YRC 格式且带有真实字级时间跨度时才启用逐字进度与正弦缩放；普通 LRC 仅执行整行平滑变色与行过渡位移，禁止伪造逐字时间戳。
  - 逐帧渲染路径（RAF loop）内严格禁止 DOM 尺寸测量（如 `offsetWidth` / `getBoundingClientRect`）、DOM 插入/删除与 IPC 跨进程调用。
  - 窗口尺寸范围限定在 `500×100` 至 `1600×200`，字号范围限定在 `10` 至 `64`。
- 验证命令：
  - 单元测试：`pnpm --dir yixi test:desktop-lyric`（覆盖 DTO 归一化、SQLite Repository、多屏边界、时钟同步、Canvas 渲染与排版几何）。
  - 编译与全量检查：`pnpm --dir yixi build:t`。

## 评论富媒体（2026-11-30）

- `electron/music/songComments.ts` 负责 KG/WY/QQ 签名读请求，`songCommentMappers.ts` 映射稳定作者与回复目标 ID、昵称和富媒体。QQ 歌曲数字 ID 缺失时通过 `music:qq-comment-id` 按 MID 精确补齐。点击「共 X 条回复」后按主评论 ID 分页加载，按回复 ID 去重，依据 `has_more` 结束。楼层加载记录 `comment_replies` 网络诊断。WY 版本 Cookie 复用现有临时签名通道，字段见[评论契约](../../agents/CROSS_MODULE.md#歌曲评论契约)。
- `SongCommentsDrawer.vue` / `SongCommentItem.vue` / `CommentMediaImage.vue` 统一走 `src/utils/commentFormatter.ts`：顶部歌曲卡片在滚动后使顶栏淡显迷你封面歌名；楼中楼采用柔和半透明圆角卡片、22px 头像与 `楼主` 徽章；作者 ID 控制 `楼主` 徽章，只有回复目标的用户 ID 或评论 ID 匹配楼主时才省略称呼；其余按 `回复 xxxx：yyyy` 展示；时间采用 4 档不带秒格式；中括号表情通过结构化 token 安全渲染为系统 Emoji + 淡底贴纸徽章（禁止 `v-html`）；`useCommentVoice.ts` 提供播放中整秒进度 `elapsedFor()`，配合 5 根动态声波条与 `00:05 / 00:16` 实时计时；图片沿用 `n-image-group` 原生多图左右切换与缩放，单图尺寸对齐 `152×114px`、`commentMedia.ts` 保持匿名 fetch 与 Blob URL 回收。
- `useCommentVoice.ts` 持有独立 Howl，主播放器 `store/audio.ts` / `listenTogether/playbackCommands.ts` 使用接管令牌和主动播放意图失效；恢复原 Howl，不重建歌曲播放器。禁止一起听语音；窗口隐藏和 `window:minimized` 只读事件用于停止语音并条件恢复，退出不恢复，普通失焦不触发。未验证的桌面交互需手动验收。

- 酷我 W 搜索由 main 的 musicService.ts 使用 requestSystem 请求 /api/music/v2/kw/song/search；不再初始化旧 KW Direct/Proxy API。KWConvertor 使用服务端 cover，时长固定秒转毫秒；WN 保留 music-service，重复页停止加载，统一取链不变。

- 游客播放配额错误通过 Electron IPC 结构化传递，`useGuestPlaybackQuota` 与 `GuestPlaybackQuotaModal` 全局展示；缓存缺口取链也执行限制，完整音频缓存无需取链时不扣次，耗尽不自动切歌。

- 账号认证受保护接口由 Electron main 的 systemClient 补齐现有 Device Token，缺失时先上报，设备身份失效时单次刷新。验证码发送的限流结果通过 IPC 返回实际下次发送时间，登录/安全弹窗使用该时间倒计时；不向 renderer 暴露 Device Token。契约见 [账号防刷](../../server/apidoc/user/authGuard.md)。

- QQ 在线歌词优先走原生 /qq/song/{mid}/lyric（qrc=true，再逐行歌词），数字 ID 通过 query_song 精确解析，Main 使用 xml2js 安全提取 LyricContent，拒绝 DTD/ENTITY；QQLyricParser 转为 MusicLyricResult（YRC 放 krc，音译与翻译独立），无有效原生歌词时兼容旧接口。下载继续使用 YRC/LRC，旧合并数据不作为副轨显示。

## 多音源歌曲分享与一起听（2026-12-01）

- `musicSourceRuntime.canShareOnlineSong` / runtimeConfig `canShareSong` 统一单曲分享判定：实际实现的在线源、有 ID、整体启用、在线模式，独立于旧 share 能力开关或试运行标签；歌单分享保持原规则。`shareModels` 保留咪咕白名单取链字段。
- `LISTEN_TOGETHER_ALLOWED_SOURCES` 从实际已实现在线源集合派生（13 个，排除 LOCAL 与未实现 Spotify）；协议 `ListenTogetherSongSource` 与 Server/PM 对齐，`listenTogetherSong` 双向恢复源和必要咪咕参数，不传真实 URL、本地路径或凭据。原有取链、音质及房间权限不变。

## Web Audio 软件 DSP V2（2026-12-09）
- 配置唯一数据源为 `src/utils/dspConfig.ts` 的深度不可变 V2 状态/快照，`equalizerStore` 串行发布；保留旧 `pisa_equalizer_settings` localStorage 原文，首次迁移使用独立 `pisa_dsp_settings_v2`，不新增 SQLite 表。旧 10 段增益、前级、开关、内置 ID 及首尾 shelf 语义保留；未知 schema 或坏原文只读回退，禁止覆盖。350ms 防抖保存，关闭面板/pagehide flush；A/B 仅运行态，关闭面板恢复音效，不写盘。
- PEQ 固定 10 段，支持独立频率、增益、Q、类型、开关和 A/B/C 槽位（PEQ、HPF/LPF、前级）；切槽保存当前槽，复制不更改其他模块或总开关。自定义预设全配置保存/删除，选预设保留总开关；重置不删除其他槽位和自定义预设。原 shelf 保留 Web Audio 固定斜率，Q 只用于支持 Q 的滤波器。
- 图谱由 `equalizerService.ts` + `dspGraph.ts` 唯一负责：Source → 条件 PitchShift → Preamp/响度 → HPF/LPF → PEQ → 音色 → M/S 声场与 Balance → 算法卷积混响 → Compressor/sample-peak 保护 → Analyser → Destination。总开关/A-B 以 25ms 线性淡变切换 Pitch 后的独立干声直通，不改变变速变调设置、不重建 Howl。连续调参只自动化 AudioParam；结构/IR 变更合并最新快照并最多两条湿路径淡化。低能耗继续按需跳过未挂载元素，已创建 MediaElementSource 的 Howler 池复用元素必须确保路由接通；释放的 source 改接原声 Destination，避免影响评论语音。
- `seeking` 与音乐播放器销毁/切流时断开旧湿路径、取消迟到房型更新并清理卷积/延迟历史，保持干声可用。DSP 创建失败回退干声。运行状态只表示当前图谱接入情况，不等价于实测音质或正在播放；采样峰值保护非 True Peak、RMS 动态响度非 LUFS、A/B 稳态直通非端到端 Bit Perfect。不同平台的 Web Audio 和 PM DSP 实现不要求逐样本等价。
- 验证：`test:dsp`（14 项，包括迁移、钳制、槽位、临时 A/B、IR 及边界）、`test:playback-tuning`、`test:desktop-lyric`、`test:listen-together`、`test:theme`、`build:t`。隔离 Electron 48kHz 离线信号检查及 560px 窄窗模块/滚动检查已通过；真实歌曲、设备输出听感、长期性能与一起听真机联调仍需人工验收。

## 独立音频分析 V1（2026-12-10）
- `src/audioAnalysis/` 独立采样与第三方音频算法；从 equalizerService 输入总线只读旁路，优先 AudioWorklet，自动/手动降级 Analyser；不替换原播放页 SpectrumVisualizer。零订阅、暂停、低功耗和页面隐藏停采样；切歌/Seek 清空历史，拒绝旧代次。
- `/audio-analysis-lab` 与 `src/components/audioAnalysis/AudioAnalysisLab.vue` 提供 Canvas 实验室；设置中心 V2 实验室入口，支持搜索定位，不持久化 PCM 与历史，不修改播放命令或 DSP 图谱。详见 [音频分析 V1](../docs/audio-analysis-v1.md)。
- 验证：test:audio-analysis、test:dsp、test:theme、build:t；实际歌曲及桌面音频设备仍需验收。
- 音频分析核心使用固定版本 Meyda 5.6.3 + @audio/beat 3.2.0（MIT），默认 Worker 计算、Renderer 兼容后备，保留 PCM 旁路及订阅生命周期；禁止在 AudioWorklet 内执行重型 FFT/节拍算法或恢复自研核心算法。依赖许可随 public/third-party-licenses/audio-analysis.txt 分发。

## 在线歌曲优先使用本机文件

- `electron/localLibrary/localPlaybackLibrary.ts` 从已完成下载及本地扫描索引查询原曲，并在主进程持有文件读锁后交付临时播放地址。普通播放先查本机文件，再走媒体缓存和取链。当前曲目仍使用原音源与 ID，播放 URL 和预留令牌仅在本次播放使用。
- 文件不可读或播放报错时按原流程尝试缓存及在线。手动切换音质和一起听沿用各自的播放约束。下载状态、扫描完成和窗口回到前台时刷新共享列表的歌手前下载图标。
- `electron/localLibrary/localSourceTag.ts` 提供 `pm-info` 三态解析（`present` / `absent` / `invalid`），并对 `kg` / `kg-lite`（兼容 `kgl`）hash 统一小写归一化；`localSongOrigin.ts` 在 `invalid` 时直接拒绝、不回退下载记录，仅 `absent` 时回退唯一可读的已完成下载记录。`songComments.ts` 的 `resolveKgCommentId` 补齐 `ResFileHash` 与 `/v1/audio/audio` 精确 hash 查名兜底。
- `SongList`（覆盖本地歌曲、收藏与自建歌单）、`PlayerBar`、`ControlPanel`、`MainPlayer` 与 `MediaDetailDialog` 均通过 `useLocalSongOrigin` / `ContextMenu`（本地解析完成后弹出，不触发网络请求）接入「查看原曲评论 / 下载其他音质 / 分享原曲」并受评论支持、下载权限与纯本地模式门控；`DownloadSongDialog` 复用 `src/musicQuality/localDownloadQualities.ts` 标注本机已有音质（「已下载 / 已下载其他版本」）并禁用重复项，全部可用音质均已下载时提示「已下载全部可用音质」，其余音质仍可单独下载。

## 播放物理缓存优先与查询（2026-12-11）
- 在线曲目播放入口先验证原源完整物理缓存，再检查持久化已播放映射的完整缓存（同源实际音质/换源）；命中直接注册 pisacache 描述符，不发起取链或搜索。保留当前账号音质授权、音源能力、路由指纹、一起听、强制原源及排除候选的约束，损坏/缺失/不完整缓存继续原网络回退流程。
- media-cache-index.db 增加元数据与已播放映射表，随物理缓存删除自动级联。存储设置提供分页本地缓存列表（歌曲、歌手、专辑、音源、ID 搜索），旧记录尽力通过本地播放历史补齐，不联网。诊断中心记录完整缓存命中、原源未命中及分片命中，支持复制选中事件和整条 Trace。

- 2026-12-12：KG 搜索联想由 electron/music/native/operations.ts 归口，仅调用官方 /v2/getSearchTip（searchtip.kugou.com 路由）；匿名签名、公共缓存 kg|native-v1|suggest、失败不代理兜底；普通歌曲搜索策略不变。

- 音乐接口路由由主进程 routePolicy.ts 统一选择。冷启动及首页刷新复用聚合启动接口更新模式和版本，账户与下载权限刷新保留当前模式。音乐交互读取本地路由快照，缓存按代次隔离并拒收迟到结果。

- KG 搜索热词：nativeKgHotSearch /api/v3/search/hot_tab，getKgHotSearch 统一服务发现页；正常仅官方匿名直连，应急代理恢复旧路径，hotSearch 缓存按模式版本隔离。

- 萤火计划支持 KL 授权及投稿、奖励明细，沿用 Server 能力开关、会话隔离及短码标签，不在本机保存投稿凭据。

- 2026-12-13 客户端音源直连 V3：
  - `electron/music/native/routePolicy.ts` 引入 `resolveMusicApiRouteDecision` 与 `protocolMusicSource`，分离歌曲音源与 `protocolSource`：KL 评论/歌词/热词/联想词复用 `kg` 协议并保持 `kg-lite` 身份与独立缓存命名空间；`musicSourceRuntime.ts` 解耦 `kg-lite` 的 `search`/`lyrics`/`quality` 与 `kgLiteServiceBaseUrl`。
  - 新增 `electron/music/native/qq/{qqCrypto.ts, qqSession.ts, qqClient.ts}`，接入 QQ 官方搜索、详情、评论/楼中楼（含 `SongCommentsDrawer.vue` 开放 `kg-lite` 评论）、QRC 自定义 3DES 解密歌词与下载音质直连；同时接入 KL 搜索直连并修正换源搜索网关 `preview: true`。
  - `musicService.ts` 与 `operations.ts` 统一歌词及 KG/KL/WY/QQ 下载音质直连查询（`nativeKgDownloadQualities` 请求 `/v2/get_res_privilege/lite` 显式携带 12 档 `qualities` 数组，`operations.ts` 公共缓存升至 `native-v2|quality-info`，`songDownloadQualities.ts` 动态合并非常规档位并放开 `isKnownQualityKey(..., forDownload=true)` 校验）；`kg-lite` 4 态播放权益查询仍走 Server。
  - `batchMediaMatch.ts`、`matchedCover.ts`（补充 `y.gtimg.cn`）与 `operations.ts` 接入 QQ 本地批量词图匹配（仅 KG/WY/QQ）。
  - `electron/core/releaseFeatures.ts` 已正式开放 `{ batchLocalMediaMatch: true, personalCloudUpload: true }`（打包环境手工验收后随分支合入）。

## 原生歌曲评论交互 V1（开发联调）

- `electron/music/songComments.ts` 四源公开和个人认证读取、楼中楼及歌曲 ID 解析固定官方原生直连；认证请求不进公共缓存或普通 HTTP 诊断。WY 使用官方账号接口确认本人 ID；QQ 使用本人请求 IsSelf，KG/KL 使用个人 userid。
- `SongCommentsDrawer` 通过 `commentFormatter` 按用户 ID 或评论 ID 解析同一楼层已加载的作者昵称，续页后自动更新称呼。回复楼主仍按 ID 省略称呼；正文中的旧昵称仅属于引用，缺少作者资料时使用结构化目标昵称或「该用户」。
- 楼中楼已加载的回复按点赞数降序展示，同赞保留加载顺序，分页按源端游标继续获取。
- `songCommentEvidence.ts` 保存 main-only 有界、短期目标证据，`songCommentWrites.ts` 经 typed IPC 接收仅标识与期望账号世代，不接受 renderer 自报归属、Cookie 或请求 URL。成功/未知结果通过歌曲级持久化 epoch 定向失效主评与楼层缓存，KG/KL 共用公开池；不自动重试、代理或换源。
- `SongCommentsDrawer.vue` / `SongCommentItem.vue` 提供固定输入栏、回复、本人删除确认与 KL 账号选择。写入 IPC 与 UI 均限制开发运行环境，正式包保持只读；真实账号写入仍待验证。V1 不支持点赞或取消点赞，点赞数仅展示；KG 设备字段兼容 mid/KUGOU_API_MID/kg_mid 与 dfid/kg_dfid，字段冲突时拒绝写入。
- 评论未登录时保留匿名阅读，开发联调输入栏禁用编辑并提供「去登录」；KG/WY/QQ 打开现有设置-个人账号-三方账号，KL 打开独立概念账号管理。退出播放器后导航，重新进入评论时读取个人本地会话。首页推荐不在本专项范围。

## 主播放器默认歌词与滚动引擎（对齐 AMLL，2026-12-20）

- `src/components/player/CommonLyric.vue` 统一改为绝对定位 + 缓存行高（读写分离批量测量）+ `src/lyricStyles/amLyricSpring.ts` 闭式解析弹簧波浪滚动 + 视口外 `display: none` 裁剪（带脏检查）；保持与 `AMLyric.vue` 共存，并完整保留滚轮/触摸自由浏览、悬停时间、居中模式、对齐锚点、间奏灯、`PlayerOutroLyricLine` 收尾吹散与 6 款 Canvas 特效样式。
- `src/components/player/PlayerDefaultLyricLine.vue` + `src/lyricStyles/amDefaultWordEngine.ts`：默认样式（`default`）彻底移除双 Canvas 2D 每帧重绘，改为 DOM 分词 + CSS `mask-image` 软边扫光 + WAAPI (`element.animate`) 上浮与长词强调特效（≥1s 且 1–7 字触发 `matrix3d` 缩放与辉光）；支持同色单层与异色双层，并提前 1 行 `prewarm` 预建。默认样式副歌词改为纯 CSS `opacity` 过渡（零 Canvas）。
- 智能 rAF 调度：仅在弹簧活跃或 `clockBus.subscriberCount > 0`（6 款特效/间奏灯/收尾特效）且播放中时启动 `requestAnimationFrame`；默认样式正常吟唱且弹簧静止时自动停掉 rAF 并通过单个精准定时器预约下一行/间奏/收尾边界。`src/utils/frameRateLimiter.ts` 抖动容差改为按目标帧间隔自适应（`min(1.2, interval * 0.08)`），避免 144Hz 显示器下 120 FPS 目标误放行跑满；播放中 `< 80ms` 时钟漂移温和吸收，消除逐字回拉抖动。
- 验证：`pnpm --dir yixi test:desktop-lyric`、`pnpm --dir yixi test:theme`、`pnpm --dir yixi build:t`。
