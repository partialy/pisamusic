# AGENTS.md

## 原生快捷动作 V2（2026-12-13）

- 快捷动作模块位于 `yixi/src/action/`：`protocol.ts` 由 `shared/pm-action/generate.mjs` 生成，`desktopActionRegistry.ts` 维护桌面端真实可执行的页面/弹窗注册表并与 `qaContent.ts` 共享，`desktopDispatcher.ts` 统一分发 `open_page`、`open_dialog`、`open_setting`、`open_faq`。
- `pageActionRouter.ts` 修复 `downloads` 至 `/mine?tab=download` 并支持首页/发现/我的/萤火计划/设置的路由与 `tab` 定位；`settingActionRouter.ts` 依托 `yixi/src/settings/registry.ts` 中的 `SETTING_PROTOCOL_MAP` 实现 `section + item` 滚动高亮；`dialogActionRouter.ts` 联合 `actionDialogs.ts` 与 `MainLayout.vue` 全局弹窗实现 14 个桌面弹窗直达。
- `actionOverlayCoordinator.ts` 统一协调公告 `HomeAnnouncementDetailModal.vue` 与问答 `QaDetailDrawer.vue` 触发覆盖型弹窗时的 `suspended` 挂起保留（不误标公告已读）与关闭恢复。

## 酷狗概念版

- KL 歌曲支持收藏、自建歌单、单曲分享和一起听。收藏、歌单、分享与房间队列使用 `kg-lite` 和原 FileHash，保留毫秒时长及专辑标识。听歌足迹使用 KL 标签，查看歌手复用 KG 歌手主页。

- 搜索与播放器支持 `kg-lite`，资源使用 `KL` 标签和独立缓存键。`electron/music/kgLiteClient.ts` 承接独立搜索和按需音质，播放通过 `playbackLinkClient.ts` 调用系统取链代理并使用实际生效档位。协议见 [播放代理](../server/apidoc/music/playbackProxy.md)。
- 下载、歌词和歌曲分享受 `kg-lite` 能力矩阵控制。下载复用现有队列与配额预检，保留 `album_id`、`album_audio_id` 和时长，详情显示实际档位。分享沿用歌曲分享协议，保留 `kg-lite`、原始 FileHash、专辑标识和 `durationMs`。在线歌词以 FileHash 匿名复用标准酷狗 KRC/LRC 接口，使用概念版独立缓存键，下载歌词和内嵌歌词沿用现有处理。

## 规范导航与服务发现文档维护

- 前端改动运行对应构建；视觉或交互改动检查 Electron 窗口。纯文档调整只检查链接、内容与差异。
- 本文件只维护 PC 桌面端实现规则；手机、Admin、Server 规范见[根模块索引](../AGENTS.md)。
- 修改跨端接口、账号、同步、分享、一起听、发布等公共行为时，按需阅读[跨模块契约](../agents/CROSS_MODULE.md)对应章节；后端修改另读 [Server 入口](../server/AGENTS.md)。
- 本文件中的 `yixi/`、`server/` 等源码路径以及 `pnpm --dir yixi ...` 命令均相对仓库根目录；主题详细规范见 [THEME.md](THEME.md)。
- 正式包先读取第 0 层服务发现文件 `https://pisamusic.partialy.cn/pm-config/config-v1.json`；维护该 JSON 时先修改地址，再递增 `configVersion`，最后更新 `publishedAt`，`configVersion` 只能单调递增，不能通过恢复旧数字回滚。
- 发现文档的 `serviceOrigins` 按 `priority` 从小到大选择，客户端按 `environment/development → remote → cache → embedded` 解析；缓存只存 main-only SQLite `service_discovery_cache` 表，不得放入 renderer 可通过 settings IPC 访问的通用 key，更低版本远程文档不得覆盖缓存或内存快照。
- `serviceOrigins[].apiBaseUrl`、`realtimeBaseUrl` 和开发环境变量覆盖必须是纯 origin：仅 HTTPS（开发 localhost 可用 HTTP），且不得包含认证信息、路径、query 或 hash；自动更新 feed 允许路径，但仍只允许不含认证信息、query、hash 的 HTTPS URL，后台保存时执行同样校验。
- 远程发现或业务 API 故障进入本地模式时，自动更新仍可使用发现快照中的更新 feed；`minimumSupportedVersion` 目前仅是发现元数据，不强制升级。

## 播放界面控制面板显隐规则补充

- 播放界面控制面板的鼠标位置与空闲判断由 main 侧 `PlayerControlsActivityTracker` 统一负责。
- main 使用 `screen.getCursorScreenPoint()` 与主窗口 `getBounds()` 按 100ms 采样；移出窗口隐藏，窗口内 3000ms 无移动隐藏，重新移动显示。
- renderer 只订阅 `player-controls:visibility`，不得恢复 `document.mousemove` / `clientX` / `clientY` 的并行计时器。
- 顶部 `-webkit-app-region: drag` 会屏蔽 pointer 事件，不能再把 renderer DOM 鼠标事件作为唯一活动来源。

## 主题架构与语义化 Token 规则补充

- 主题体系统一遵循“两个大类（背景模式）”与各自亮暗子类（共四个子类）：
  - 纯色大类（`data-bg-mode="color"`）：浅色子类（`color-light`，`data-theme="light"`）、深色子类（`color-dark`，`data-theme="dark"`）。
  - 图片大类（`data-bg-mode="image"`）：亮色图片子类（`image-light`，`data-image-tone="light"`）与暗色图片子类（`image-dark`，`data-image-tone="dark"`），两套中性通透毛玻璃风格，不使用壁纸主色混洗污染面板底色。
  - 状态轴正交分离：`data-theme` 纯粹承载用户设置的主题偏好（`light`/`dark`），图片样式选择完全由 `data-image-tone` 驱动，互不覆盖。
- 组件样式禁止使用 `.is-image-mode` 类或 `[data-bg-mode]` 选择器分支；组件样式一律仅依赖语义化 CSS 变量（`--surface-*`, `--border-*`, `--text-*`, `--shadow-*`, `--glass-*`, `--app-bg-*`）。
- 壁纸主色（accent）只用于文字高亮（`--text-accent`）、选中指示条与当前播放动画等点睛交互，严禁用于面板或行大面积底色。
- 主题详细契约、Token 规范与架构测试见 `yixi/THEME.md`。静态架构守护测试通过 `pnpm --dir yixi test:theme` 执行。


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
- 协议硬约束：`PLAY/PAUSE/SEEK/ENDED` 必须携带 `songRef`；`CHANGE_SONG` 携带 `transitionId` 与 `queueItemId`；只有匹配 pending 的 CHANGE_SONG 才能结束切歌防抖；ACK `applied=false` 不得当成功处理；广播不回发起方，发起方用 ACK 中的 room 更新状态；`QUEUE_EVENT.version` 恒为 0，队列排序只看 `queueVersion`。
- 本地歌曲（`source: "local"`）不支持一起听；云盘歌曲（`source: "cloud"`）以共享 UUID 参与房间与权威队列，`urlParam=id`，各设备经现有 main 云盘接口独立获取播放签名 URL，禁用歌曲（`playable=false`）不可加入。协议歌曲不携带 `filePath` 与真实播放 URL（`url` 发空串），远端播放时取链接口再次判断 active 状态。播放器 localStorage 兼容快照与 SQLite 队列统一使用持久化歌曲 DTO，禁止把运行中的签名播放 URL 写入快照。
- 一起听成员头像由 main 侧 `electron/listenTogether/listenTogetherAvatar.ts` 统一把服务端相对地址转为绝对地址，空值使用服务端默认账号头像；renderer 只展示图片并使用本地默认头像作为加载失败兜底，不要回退成姓名文字。
- 所有新增播放入口（按钮、托盘、快捷键、MediaSession、歌词点击、右键菜单、列表/队列操作、自动续播与失败跳过）必须经过 `src/listenTogether/playbackCommands.ts` 统一命令层，禁止直接调用 `useAudioStore` 的 play/next/prev/seek/switchPlayList/setPlaylist/nextPlay/removeFromPlaylist/reset；一起听权限守卫在命令层与 store，不允许只靠 disabled UI。
- 首页歌曲网格和“查看更多”歌曲页的右键、更多按钮统一复用 `src/components/common/ContextMenu.vue`；菜单至少包含播放、下一曲播放、分享、收藏、添加到歌单、添加到播放队列和详情，详情统一调用 `share/mediaDetailRoute.ts` 打开全局 `MediaDetailDialog`，不得在列表组件复制一套操作逻辑。
- 一起听 Socket 命令可能包含 Pinia/Vue 响应式队列项，调用 preload API 前必须经过 `src/listenTogether/listenTogetherIpcPayload.ts` 转为纯 JSON DTO；不能只依赖 preload 内克隆，因为 `contextBridge` 会在进入 preload 函数前先克隆参数。
- 一起听中“仅添加到队列/下一首播放/清空队列/整列表播放”因 PM 协议无对应命令而禁用或降级为单曲点播，不要自创 PM 不认识的队列命令。
- 验证命令：`pnpm --dir yixi test:listen-together`（纯规则单测）与 `pnpm --dir yixi build:t`；涉及协议字段或队列行为改动时，必须与 PM 真机做跨端联调（双向房主/成员、重复歌曲 queueItemId、快速连续切歌、30 秒断线重连、权限关闭旁路审计）。

## 关于页、协议与反馈规则补充

- `src/components/setting/about/AboutSetting.vue` 负责桌面端关于内容，并嵌入设置页“关于”Tab；设置页 Tab 由 `/setting?tab=<name>` 驱动，右上角“设置 → 关于”和旧 `/about` 地址必须统一进入 `/setting?tab=about`，不得恢复独立关于页。当前版本通过 main 侧 `system:get-app-version` 读取 Electron `app.getVersion()`，服务端关于信息通过 `system:get-about-info` 请求 `/api/config/about`；renderer 不直接拼接或请求 server 地址。
- 开发环境的“模拟检查更新”走 `updater:simulate-check`，只用于未打包运行时触发有更新提示，不影响正式 `electron-updater` 下载和安装流程。
- 联系我们、用户协议、隐私政策和意见反馈入口固定放在关于页内；联系方式（复用公告 v2 内容块，支持加粗、颜色、一键复制与图片）、服务协议与隐私政策（纯文本带换行）统一随 `system:get-about-info`（`GET /api/config/about`）合并下发并在 `AboutContentDialog.vue` 弹窗展示，桌面端不再调用旧独立协议 IPC。反馈提交走 `system:submit-feedback`，主进程直传图片后通过 `POST /api/feedback/v3` 提交，表单类型/字数/图片限制由 `system:get-feedback-form`（`GET /api/config/feedback-form`）下发，字段固定为「类型 / 描述 / 图片 / 备注」，已移除联系方式。
- 反馈提交与记录查询都要求登录：`useFeedbackLoginGate` 在提交、顶栏入口与关于页记录入口统一用 `openAccountLogin()` 登录后继续原意图；main 侧 `requireFeedbackAuthorization()` 负责读取账号 token，renderer 不接触 baseURL/token。
- 反馈图片由 renderer 读取有界二进制，main 复用统一图片压缩模块处理全部图片（WebP，最多 1920px，1MiB 与后台限制取小值），校验数量和实际格式，全部成功后申请凭证并直传。头像、歌单封面和云盘投稿携带 `uploadProtocol=2`。R2 云盘 PUT 及分片在 main 侧获取签名并上传；应用自动更新使用 Server 托管 feed 时逐段发起单 Range。见[对象存储协议](../server/apidoc/storage/overview.md)。

## 歌曲/歌单详情与分享规则补充

- App 推广与歌曲/歌单分享独立：Header 设置菜单和关于页通过 `useAppShareDialog` 共用 Header 持有的 `common/AppShareDialog.vue` / `AppModal`。二维码和复制文案只用 Server 最终返回值，不在 renderer 构造统计身份或分享链接。
- `system:get-app-share` typed IPC 经 main `system/appShareService.ts` 请求原 `/api/config/app-share`；设备消息 Token 与 JWT 留在 main。首次缺设备 Token 先重上报；401 最多一次设备重上报及已登录会话刷新后重试，始终携带捕获身份，失败不得去凭据降游客。账号刷新发布新身份世代后，旧弹窗结果作废，用户重新获取。
- 推广缓存仅 main 内存、按长期设备 ID + 账号 ID/guest 隔离，不存任何凭据；响应须校验设备和账号 revision，同键迟到请求不能覆盖更新缓存。每次打开/重新获取都联网校验；失败仅可展示当前同身份缓存并明确未校验，禁止复制且不展示可扫描二维码。未启用 tracking（含旧 Server）明确提示，不能当作 guest 授权或专属分享成功。
- 弹窗关闭、销毁、身份变化都会递增 renderer 请求代次并清空旧内容；身份变化后需重新获取，复制前再查 main 权威 revision。离线缓存随进程退出释放；本功能未新增持久化表或通用设置键。

- Header 设置菜单的“链接导入歌单”复用 `playList/PlaylistLinkImportDialog.vue`；`utils/playlistShareLinkParser.ts` 只解析 KG/WY 公开白名单 URL，不解析短链、不请求网页、不以酷狗 `src_cid` 替代分享副本。导入只打开在线详情，不自动创建自建歌单。
- 在线详情的“转为本地歌单”使用 `playlist/onlinePlaylistBatchLoader.ts` 固定页大小读取全集，核对身份、原始数量、首尾版本与可用曲目 ID，再调用 `onlinePlaylistConversion.ts` 单次组合事务。加载可取消、保存不可中断；每次转换产生新 UUID，携带加载开始的账号世代，禁止晚响应保存到新账号。歌曲去重，明确空歌单可保存，部分加载不能转存；转换只保存曲目信息。

- 桌面端歌曲/歌单详情统一使用 `common/MediaDetailDialog.vue` / `AppModal`，由 `MainLayout` 常驻挂载；`share/mediaDetailRoute.ts` 在 renderer 内存传递详情对象，不把本地路径与大对象写进路由。分享邀请只传 UUID，再由 main 读取公开分享接口。旧 `/media/detail` 仅消费历史 query 后回到来源页或首页，不再提供独立详情页面。
- 分享创建和公开读取只走 main/preload 暴露的 `share:*` IPC：`electron/system/systemClient.ts` 访问外层 `server` 的 `/api/shares` 和 `/api/shares/public/:uuid`，renderer 不直接拼接 server 地址、账号 token 或加密请求。
- 分享链接继续复用官网扫码入口 `https://pisamusic.partialy.cn/scan?type=music-share&uuid=<uuid>` 与 `pisamusic://scan?type=music-share&uuid=<uuid>`；解析规则集中在 `src/share/shareLink.ts`，不要新增 `pisamusic://share` 或顶层 `/share`。
- 分享 payload 必须通过 `src/share/shareModels.ts` 白名单裁剪；不得包含本地 `filePath`、播放 URL、歌词正文、内嵌封面二进制或 renderer 响应式对象。
- 详情弹窗的分享态不展示或强调音源：歌曲展示歌手、歌名、专辑、时长和访问次数；歌单展示描述、分享人和访问次数。本地 payload 详情仍可保留来源及本地统计信息。
- 详情弹窗同时承载本地歌曲/歌单与接收分享，保留播放、收藏、下载和分享操作；请求结果按打开代次隔离，关闭后不接受迟到响应。本地元信息可点击复制。歌单详情（含在线与自建）头部统一使用胶囊分段按钮组，默认显示文字：播放全部（主色背景）、多选（整组胶囊平滑变形为批量操作栏）、更多（下拉菜单统一容纳收藏/取消收藏、转换/编辑/删除、详情、分享，菜单项左侧配对应图标，收藏状态统一使用红心/灰心 `CollectIcon`）。
- 歌单歌曲分页拉取统一使用 `src/utils/playlistTracks.ts` 的 `resolveDynamicBatchSize(totalCount)` 动态计算单批大小（平摊约 3 批并限制在 `[50, 200]` 区间：`total <= 150` 取 50，`301` 取 101，`>= 600` 取 200）。歌单详情首屏以计算出的 `batchSize` 直接拉取第 1 页，无重复数据；流式后台加载与全量拉取全过程必须保持同一恒定 `pageSize`，尾页不缩小，规避酷狗服务端分页偏移错位。
- `fetchPlaylistTrackPageResult` 兼容 KG 曲目的新版 `data.songs` 与旧版 `data.info`，校验显式的 `begin_idx` 或 `page`，并将响应 `count` 用作展示及进度提示。分页以实际短页或空页结束，已知加载失败的 KG 部分曲目不可转存。
- Electron 外部扫码动作由 main 侧协调器缓冲冷启动/二次启动参数：一起听继续投递 `listen-together:invite`，音乐分享投递 `share:invite`，renderer 只消费只读事件并打开详情弹窗。

## 服务端地址与冷启动聚合规则补充

- 正式包通过 `https://pisamusic.partialy.cn/pm-config/config-v1.json` 做第 0 层服务发现；`systemClient`、一起听 Socket、账号相对头像和 updater 只能读取 `serviceDiscovery` 快照。
- 服务发现采用 SWR 缓存优先：生产包启动若命中不低于内嵌版本的有效 `service_discovery_cache`，立即采用首个高优先级 origin 并跳过 `/api/health` 探测，后台静默拉取最新文档更新缓存；无有效缓存再走 remote → cache → embedded，若聚合启动因缓存节点报错，触发一次带健康探测的强制刷新切节点重试。
- 桌面端冷启动对齐移动端聚合架构：启动即根据本地 `startup-user-agreement` 打开 `StartupWindow` 并行预加载隐藏主窗口，同时发起单次加密请求 `POST /api/config/desktop-startup`（10s 总预算，3s 后在 loading 页显露“以本地模式进入”，超时自动降级读取 SQLite `desktop-bootstrap-cache` 与本地会话）；`-233` 停服维护或 `device.locked` 封禁在启动窗严格拦截且禁止本地模式跳过。若服务端返回 `agreement.acceptedUpToDate === false`，在显露主窗口前切换至 `agreement` 模式确认最新版本。
- 启动快照复用与首屏解耦：`systemClient` 在单次启动窗口（5 分钟 TTL，并在显窗时延续消费窗口）内缓冲聚合下发的 `bootstrap`、`releases.desktop`、公告列表与一次性 `unreadMessages`，供 `runtimeConfig`、`userStore`、`updaterService`、`directMessageManager`、`getAnnouncements`（含并发合流回填）及首页公告卡片/自动弹窗共享消费（设置页等显式操作传 `forceRefresh` 直连最新接口）。`App.vue` 首屏仅同步必要主题配置、缓存端点、账号会话与播放器状态即通知显窗，`collector`/`mineLibrary`/`shortcutStore`、壁纸亮度异步采样、本地扫描、酷狗刷新、自动更新调度与云同步统一放在显窗后执行；生产环境冷启动不再主动外网拉取 KG/WY Cookie 资料。账号身份事件区分实质身份/VIP 变更与同账号 Token 静默续期（`token-refresh` 不再级联触发权限刷新与云同步），`refreshAccountSession` 采用全局 Single-flight 合并并发 401 刷新；听歌统计优先复用 `listeningManager` 进程内缓存与 batch 上传推送结果，不再在每次打开头像菜单时强制请求。
- 本地模式仍允许手动检查自动更新，避免 API 故障时失去客户端恢复通道；自动启动检查仅在在线模式下于 `startupDelayMs` 后执行。
- 首屏防白屏品牌联动过渡：主进程 `revealMainWindowIfReady()` 显窗后发送 `startup:window-revealed`（并提供 `startup:is-window-revealed` 跳过页面刷新重播）；`App.vue` 同步挂载 `StartupBrandSplash.vue`，遮罩覆盖底部 `PlayerBar` 上方主区域并居中展示 1.42x Logo + `PisaMusic`，待 `MainLayout.vue` 首个路由视图挂载并完成首帧绘制后，驻留 200ms 再通过 FLIP 动画（560ms）平滑飞向左上角真实 `.brand-anchor` 无痕交棒并淡出底板（支持 `prefers-reduced-motion` 与 2500ms 兜底超时）。左上角品牌文字统一采用 `AuroraBrandTitle.vue`（衬线斜体 + 白色镜面斜线扫光，3s 扫过 / 9s 间隔），受「设置 → 主题与外观 → logo动画」（`themeStore.logoAnimation`）开关控制。
- 开发环境变量 `PISA_SERVER_URL` / `PM_SERVER_URL` 仍可覆盖本地服务地址。
- API、realtime 与环境变量覆盖必须是纯 origin，不得包含路径、认证信息、query 或 hash；自动更新 feed 可包含路径，但必须是无认证信息、query、hash 的 HTTPS URL。
- renderer 不持有或拼接服务端 baseURL；不再暴露 `system:get-base-url` 或 `getSystemBaseUrl` 兼容接口。

## 本地与下载补充

- 本地/下载歌曲封面展示优先通过 `library:local:cover` 在 main 侧读取音频元数据图片并缓存；renderer 不直接读磁盘，元数据无封面时才使用默认封面。
- 本地/下载歌曲右键移除统一走 `library:local:songs:remove`：普通“移除”只删除 SQLite 可见记录，“彻底删除”才删除磁盘文件；本地扫描歌曲下次重建曲库可以重新出现。
- 文件操作统一由 `electron/download/downloadFileService.ts` 按可信 `fileId/taskId`（本地扫描按 main 索引 `localId`）执行；旧 renderer 路径只作索引查找提示，未知路径拒绝。下载删除先冻结 main 预览，默认只移除记录，实体删除必须 `deleteFiles=true` 且二次 `confirmed=true`；清除全部读取 main 全集合，processing 不可中断，未终结任务需先取消。成功同事务删除对应 legacy 原行，避免旧 read model 复活；不删除 LOCAL 稳定同步 UUID 映射。
- 真实删除/修复复用 canonical path + dev/ino 锁、逐段 symlink/junction 拒绝及最终身份核验；其他文件/扫描实体、未完成候选、播放或暂停引用保护物理文件。实体删除共享/占用/失败时保留可重试记录；只移除记录可保留物理文件。仅准确记录、同目录同 basename 且无其他引用的 lrc/krc/yrc 可清理；未知候选/目录/缓存不扫描、不清除。
- LOCAL 取链在 main 可信解析后预留共享锁，瞬时 file URL 携带 main 随机 token；renderer commit 后再加载、卸载旧播放器后发布当前曲目完成锁交接。准备取消/失败按 token 释放，未提交预留 60 秒过期；暂停不释放。token 不写持久化歌曲 DTO，renderer 任意路径不能生成播放引用。
- `downloadRepairService.ts` 采用入队开关快照补缺，现存有效标签/图片/歌词不覆盖；复用歌词解析与 1024 封面候选。同目录排它副本写后验证可读性与已有字段、硬链接备份后原子替换，DB 同事务更新真实大小/时长/候选 identity。失败恢复原音频；无法安全回滚时保留备份路径与错误，不覆盖外部新文件。修复不触发重新下载或修改公共设置。
- 删除预览只向 renderer 返回 ID，main 私下冻结每个音频的 canonical path、identity、size、缺失/不可核验状态；实体删除在同一锁内比对，缺失后出现或同大小替换也拒绝。legacy 首次查看文件详情建立候选身份基线，无基线不接受直接修复；修复同时核验原生标签逐项多重计数，未映射的 FLAC 私有多值被折叠也拒绝副本。
- `retryDownload` 对 cancelled 明确生成新 UUID 任务并保留原取消终态，原配置不变、零字节重新授权入队，同源同质活跃任务仍复用；普通 resume 不恢复 cancelled。暂停任务可通过 `selectDownloadTaskDirectory(taskId)` 系统选择器重选目录，取消返回 null；选定后只重置传输与路径检查点，保留配置、旧候选归档，仍暂停待手动继续，不接受 renderer 提交目录路径。

## 播放音质与下载规则补充

- 播放和下载由 main 统一通过 Server 取链代理，下载预检后保存批次及任务 ID，每次成功下载取链独立扣次。旧本地任务缺少批次时重新预检，不保留直连回退。renderer 不接触凭证。见[跨端契约](../agents/CROSS_MODULE.md)。

- 播放/下载音质偏好统一写入 SQLite settings 的 `playback-quality-preference`，按来源保存 `kg:*`、`wy-br:*`、`wy-level:*`、`kw:*` 这类 qualityKey；不要再新增 localStorage 音质记忆。
- 播放与下载音质分离：取消系统会员档位限制，旧 Bootstrap nonVipQualityCount 仅兼容（固定 5）。前端音质选择器不锁定，允许保存高音质偏好并保持显示用户所选偏好；开启路由时主进程取链与本地媒体缓存键直接映射到最低档位，VIP、下载、本地及网盘维持各自原有规则，播放自动回退不覆盖偏好。Electron 主进程在缓存读、源站取链、流式传输及缓存持久化前校验音质与路由；使用 `X-PM-Playback-Quality`（比对前对 `wy-br` / `wy-level` 做等价归一化，自动音质不触发误刷）确定缓存键及生效档位，新版本键隔离旧缓存，降档重新绑定不混写；**权限刷新由主进程统一管理（启动聚合、账号实质变化、手动刷新及服务端音质策略不一致时纠偏），移除播放期间 60s 轮询、窗口 `focus` 刷新以及 `pisacache://` Range 请求刷权限。** 即使关闭媒体缓存也通过受控协议在线播放，不写入缓存。WY 播放取链统一读取下发的 `playbackQuality.wyRealIp`（默认 `116.25.146.177`）。
- PisaMusic VIP 只允许在桌面端 Header 昵称尾部显示金色斜体方块 `V`，并在 `/user/profile` 为有效 VIP 显示“特权到期时间”；不得扩展为等级名称、会员中心或其他 VIP 标识。有效性统一实时判断 `vip === true && vipExpiresAt > Date.now()`，`vipLevel` 仅在内部持久化供批量下载上限等本地权益匹配使用。
- 批量下载由启动配置 `bootstrap.batchDownload`（经 `useRuntimeConfigStore.batchDownloadPolicy` 同步）结合 `src/batch/batchDownloadPolicy.ts` 本地校验：`BatchActionBar.vue` 中未登录用户的“下载”按钮置灰（`.is-dimmed` 且保持可点击），点击提示“该功能需登录使用”并打开登录弹窗（单曲下载仍允许走游客配额）；已登录用户按实际需下载数（`planBatchDownloads(songs).count`）校验上限（注册用户默认 10 首、VIP1 默认 100 首，高阶 VIP 按 `vipLevel` 匹配并向下回落），超出时提示“为防止触发接口限流，单次下载最多n首！”并阻断打开弹窗/入队；超过 100 首且未超当前 VIP 上限时保留二次确认复选框。
- `music:resolve-playable-url` 支持 `qualityKey`；KG/WY 播放取链统一使用对应 proxy 地址且不注入 Cookie（无论是否登录第三方账号）；renderer 不直接持有 service URL 或 Cookie。
- 下载能力集中在 `electron/download/` 和 `download:*` IPC，renderer 只能传规范化歌曲、qualityKey 和下载目录；不要在页面组件里直接写文件或嵌入音频标签。
- 下载任务由 main `electron/download/downloadService.ts` 和 AppDatabase 私有下载仓库持久化管理，单曲 `download:start` 也包装同一批量 `download:enqueue`；renderer 不另建执行器。FIFO 默认并发 2，`local-setting.downloadConcurrency` 支持 1–5；新任务锁定目录、命名及标签/封面/内嵌和外置歌词配置。
- 入队前由 `enqueueBatch` 先做本地查重与权限过滤，再对实际新增曲目调用 `electron/system/songDownloadQuotaClient.ts` 请求加密 `POST /api/song-downloads/v2/prepare` 预检配额（不扣次）；联网失败或配额不足时阻断落库，由 `DownloadSongDialog.vue` / `BatchDownloadDialog.vue` 挂载 `DownloadQuotaExceededModal.vue`（基于 `AppModal.vue`）展示剩余配额。
- schema 10 新建 `download_tasks`（UUID 任务/完整检查点）与 `download_files`（独立 fileId 文件实体），保留 `download_records`，只按现存 legacy id 幂等导入；旧单键已覆盖的历史不扫描或臆造。启动不联网，未完成任务统一暂停；迁移记录的缺失文件保留失败原因，不改旧表或用户音频。
- `download:enqueue` 支持可选 main 权威 `identityRevision` 检查；`tasks/files/detail/pause/resume/pause-all/resume-all/cancel/retry` 通过 typed preload。暂停等待句柄关闭和实际字节检查点；PROCESSING 不接受暂停/取消；有限网络重试最多 2 次，迟到回调按 generation 丢弃。
- 下载换源 V3：启动配置协商协议，新任务在 JSON 检查点持久化协议及实际音源/音质/资源身份，不保存 URL；传输按实际音源设置请求头，原曲标签和歌词不变，仅详情展示实际源。旧任务继续 V2。共享规则见 [下载契约](../server/apidoc/songDownloads/overview.md)。
- `downloadTransfer.ts` 的受管 `downloads/tasks/<taskId>.part` 与播放 mediaCache 完全分离；不持久播放 URL，每次恢复重新授权取链。仅实际 part 长度、严格 206/Content-Range/总长及强 ETag 或 Last-Modified 一致才追加；200/416/缺失或变化校验器从零重取。未知总长、错误内容、空文件或不可读音频不能完成。
- 完整音频排它复制后才后处理，所有音频/歌词/sidecar 不覆盖既有文件；candidate file identity 和资产 journal 记录恢复证据，未知同名文件保留并另取名字。既有下载歌词解析、元数据写入及高清封面降档由 `downloadAssets.ts` 复用。新文件实体纳入下载歌曲读取，旧 records 仅作兼容 read model，新增文件操作应使用 fileId。
- `downloadFileLocks.ts` 按 canonical realpath 与 dev/ino 提供 shared/exclusive lease，拒绝路径中的 symlink/junction；下载、修复、统一删除和 main 播放预留共用该锁。旧本地路径删除入口已改为可信索引查找，暂停播放仍保留引用；具体文件行为仍待用户运行验收。
- `before-quit` 先禁止入队、暂停网络、等待句柄/检查点和后处理，正常完成后才关闭数据库；重复退出有保护，30 秒异常超时直接结束进程且不提前显式关闭 DB，下次启动保守恢复。
- 原“本地与下载”已并入 `我的` 页（`/local-download` 重定向至 `/mine?tab=local`），拆分为 `本地歌曲`（`MineLocalSongsPanel.vue`）与 `下载`（`MineDownloadPanel.vue`，内含已下载歌曲、正在下载、下载记录三个二级切换）；`DownloadTaskList.vue` 采用紧凑双行 + 40px 封面 + 整行进度底色，行尾仅保留极简控制图标（进行中：暂停/继续 + 取消；终态可播：播放 + 更多），其余操作（修复信息、详情、定位文件、换目录、重试、删除等）收进右键/更多菜单，多选栏支持批量修复信息。本地歌曲合并扫描曲库与已下载歌曲，下载歌曲读取 `download_files` 完成实体及未映射的旧 `download_records` 兼容记录，不重复计数。
- 下载歌曲优先用 `@yortyrh/tagpilot-lib` 写入标题、歌手、专辑、封面等音频标签；外置歌词按下载模式保存真实 `.krc/.yrc/.lrc`，内嵌歌词使用标准 LRC，标签写入失败保留缓存资产并在文件实体标记 `sidecar`。

## 登录 Cookie 模块规则补充

- KG / WY 登录 Cookie 能力统一放在 `electron/cookie/` 与 `electron/ipc/cookieIpc.ts`，IPC 前缀使用 `cookie:*`；不要把登录 Cookie 逻辑写回 `music:*`、`proxyAPI` 或页面组件。
- Cookie 持久化使用 `app.getPath("userData")/data` 下的 JSON 文件：`kugou_cookie_user.json`、`wy_cookie_user.json`，结构为 `{ "cookies": [{ "name", "value", "path", "expires" }] }`。
- WY Cookie JSON 只允许保存 `MUSIC_U`；登录窗口、接口响应或旧文件里出现的其它网易 Cookie 都要在 main 侧过滤掉。
- Cookie 存储采用内存优先：首次访问从 JSON 文件加载到 main 进程 Map，后续请求读取内存；只有登录、退出、Cookie 更新、过期/非法项清理时写盘。
- KG Cookie 刷新由 main 侧 `refreshKgCookieIfNeeded()` 统一处理，刷新时间戳写入 SQLite settings 的 `cookie-kg-refresh-state`；12 小时内不要重复请求 `/login/token`，启动时可静默检查一次。
- renderer 只能通过 preload 暴露的 typed API 和 `src/utils/api/cookieMusicAPI.ts` 访问登录、Cookie、账号资料与用户歌单；不要再用 localStorage 保存 KG/WY 登录态。
- 需要 Cookie 的 KG/WY 请求直接访问 runtime endpoints 中的 `kgServer` / `wyServer`，并在 main 端通过 `requestSignedGatewayWithCookie()` 追加 Cookie 与签名；不要走 `proxy-service`。
- 侧边栏 KG / WY 入口是登录态动态菜单：renderer 统一通过 `src/composables/useCookieAccountStatus.ts` 读取账号资料并共享状态；只有对应 Cookie 账号已登录时才显示 `/kg`、`/wy` 入口。
- `我的` 页使用类似收藏页的标题 + tab 结构，顶层 tab 固定为 `本地歌曲`（默认）、`歌单`、`下载`、`云盘`（仅 WY 已登录时显示）、`账号`（支持 `/mine?tab=<key>` 同步）；`MineCloudPanel.vue` 仅保留已适配的 WY 云盘歌曲列表与刷新；`MinePlaylistPanel.vue` 复用 `PlaylistCollect`（`KGRecommendPlaylist` 在 `source === "local"` 时左下角显示 `n首`，自建歌单编辑/删除通过右键菜单及歌单详情更多菜单处理）。设置页不再展示账号设置 tab，只保留应用配置与调试能力。
- WY 云盘歌曲通过 `cookie:wy-cloud-songs` IPC 调用 `/user/cloud`，renderer 转成 `Song[]` 后复用 `SongList`；云盘歌曲本身不带播放 URL，播放时仍交给现有 WY 取链逻辑处理。

## Electron IPC 与桌面歌词规则补充

- main 侧 IPC 必须按职责模块化注册：窗口控制放在 `electron/ipc/windowIpc.ts`，日志放在 `electron/ipc/logIpc.ts`，音乐、持久化、system 继续使用各自 `ipc/*` 模块，不要再把新 IPC 堆回 `electron/main.ts`。
- preload 只暴露最小 typed API，不要恢复旧的 `store-get/store-set`、`get-request-url`、`open-kg-window`、cookie 读取等兼容入口；登录 Cookie 后续需要重新设计专用能力。
- 桌面歌词统一由 `electron/desktopLyric/desktopLyricManager.ts` 管理，窗口必须是透明、置顶、`skipTaskbar: true` 的悬浮层；打开窗口时必须推送最近歌词快照，不能依赖切歌后才刷新。
- 桌面歌词支持 `default`（现有 `web/desktopLyric/LyricCanvasRenderer.ts`）及 `web/desktopLyric/styles/` 下 7 个独立 Canvas 特效样式（`typewriter`、`ink`、`bounce`、`spotlight`、`neon`、`ocean`、`particle`）。设置页 `DesktopLyricSettings.vue` 按样式将专属参数收纳在手风琴内，窗口尺寸/锁定/覆盖任务栏/通用字体/自动描边与渲染帧率放于通用设置；切换 `style` 时若桌面歌词窗口已开启，由 `DesktopLyricManager` 自动重载窗口再下发完整快照。
- 桌面歌词状态用快照同步，包含当前歌曲、歌词、播放进度、播放状态、样式、锁定与低能耗状态；renderer 更新歌词时即使窗口未打开，也要把最新歌词送到 main 缓存。歌词跟随切歌拉取与进度同步通过 `src/desktopLyric/lyricPlaybackBridge.ts` 挂载于 `App.vue` 根级，不得放回 `PlayerBar.vue`，确保低能耗模式卸载主 UI 后切歌仍能正常更新桌面歌词。
- 桌面歌词渲染通过 `web/desktopLyric/frameScheduler.ts` 默认限制上限为 60FPS（通用设置支持切换 `30/60/90/120/0 无限制`）；`LyricCanvasRenderer` 在无歌词或前奏/句间静态留白期间自动停掉 `requestAnimationFrame` 并按需唤醒；低能耗模式下禁用桌面歌词控制条 `backdrop-filter`，并在悬浮栏提供返回主界面按钮。
- 低能耗模式由 main 侧 `electron/power/lowPowerManager.ts` + `electron/ipc/lowPowerIpc.ts` 统一管理，“自动低能耗”设置（`autoLowPowerOnMinimize`）写入 SQLite settings 的 `power-setting`。开启自动低能耗后，主窗口最小化或关闭到托盘 10 分钟无恢复则自动进入；托盘支持手动切换进入（隐藏窗口到托盘）/ 退出。进入低能耗不主动开关桌面歌词，保持进入前状态并支持托盘随时控制；`App.vue` 卸载背景层、路由视图、`PlayerBar`、`MainPlayer` 与弹窗宿主，同时暂停播放/空窗时清理 `audio.ts` 定时器（低能耗降频为 2500ms）、按需跳过非均衡器音频分析接入，并挂起 `PlayerControlsActivityTracker` 的 100ms 光标轮询。验证命令：`pnpm --dir yixi test:desktop-lyric`、`pnpm --dir yixi test:player-controls`、`pnpm --dir yixi test:power`。
- 桌面歌词样式和锁定状态持久化统一使用 SQLite settings 的 `desktop-lyric-setting`；设置页、托盘和歌词窗口必须通过同一份 main 快照同步，不要新增独立 localStorage 或 electron-store 设置来源。
- renderer 捕获请求、收藏、播放、歌词等错误时，UI 只显示简洁提示，同时必须通过 `reportError()` / `electronAPI.reportError()` 写入 main 日志，便于查询堆栈和上下文。
- `electron/music/sourceFallback/` 负责酷狗在线歌曲自动换源 V2（懒加载 KG `/krm/audio`、精确 hash 搜索与按需 `/artist/detail` 官方别名补充；独立轻量 SQLite 库 `playback_source_metadata.db` 缓存曲目/歌手 7 天 LRU、失败 60s 内存节流、异常降级内存；`MATCHER_VERSION = 2` 匈牙利最大权重一对一歌手匹配、版本/Part 序号硬冲突拒绝与最多 2 轮查询规划）；全屏主播放器 `MainPlayer.vue` 支持点击「换」标弹窗说明与 `forceOriginalSource` 一键回源重播（底栏 `PlayerBar` 不显示）。验证命令：`pnpm --dir yixi test:source-fallback`。

## 歌曲列表排序（2026-12-15）

- 自建歌单、收藏单曲、设备本地歌曲在详情和多选工具栏共用 `LibrarySortMenu.vue` 与 `useLibrarySort.ts`。分组、在线歌单和云盘不接入此入口。多选时 `CommonSongItem.vue` 右侧手柄由 `AnimatedSortableList.vue` 统一接入 `vue-virtual-sortable@3.2.0`，150ms 让位、边缘自动滚动，搜索或操作忙碌时隐藏手柄，拖动期间列表变化则拒绝提交。放手确实移动后才按完整列表保存手动顺序，不直接变更当前播放队列。播放队列和插播列表由 `PlaySequence.vue` 工具栏的「排序 / 完成」切换同一虚拟排序组件；一起听、搜索及不足两首时禁用，切换队列退出排序，继续通过原播放命令提交绝对索引。普通浏览保留 VirtList，切换时恢复滚动位置。
- `src/utils/librarySort.ts` 只排序副本。收藏与自建歌单在 `persistenceIpc.ts` 的统一列表读取入口排序，使搜索、详情和新队列使用相同顺序。扫描与下载合并的本地歌曲在 `MineLocalSongsPanel.vue` 仅对本机结果排序。
- `library:sort:get/set` 由 main 捕获账号并校验身份代次、排序修订号、列表成员。SQLite `account_library_items` 复用独立 `library_sort` 行，键为 `favorites`、`local:<playlistId>`，设备本地歌曲为无账号的 `device`。顺序和模式由 `electron/database/librarySortStore.ts` 在事务内保存，保留原始曲目位置及收藏时间；切换自动排序仍保留历史手动顺序。删除曲目、歌单及清空本机库时清理对应记录。
- 同步遵循[歌曲列表排序契约](../agents/CROSS_MODULE.md#歌曲列表排序2026-12-15)。`syncService.ts` 首次识别服务端能力后按账号补拉快照，旧服务端跳过排序推送、保留本机 outbox。未确认的手动顺序与后续模式变更合并，`librarySortUpload.ts` 负责大列表分块。收藏中的 LOCAL 键仅在当前设备保留，自建歌单使用逻辑 UUID 映射，禁止向外发送私有路径、设备曲库或未登录顺序。

## 收藏与侧栏规则补充

- 收藏歌曲、收藏歌单统一写入 SQLite schema 9 的账号关系 `account_library_items`，renderer 通过 `library:favorites:*` IPC 和 `useCollectStore` 访问，不再新增文件式 `collect/*.json` 收藏持久化。
- 旧收藏 IPC（如 `collect-song`、`collected-songs`、`collect-list`）和旧 `/mine/collect*` 收藏页已经移除，不要恢复或新增兼容调用。
- 收藏键使用 `source:id`，组件判断收藏状态必须调用 `containsSong(song)` / `containsPlaylist(playlist)`，不要直接用裸 `id` 查询 `songMap` 或 `playlistMap`。
- 歌曲收藏只能传递规范化后的 `Song` 纯 DTO；进入 IPC / SQLite 前必须经过 `normalizeSong()`，避免 Vue Proxy、嵌套响应式对象或运行时 `url` 字段进入收藏持久化。
- 歌单收藏只能传递规范化后的 `CommonPlaylist` 纯 DTO；进入 IPC / SQLite 前必须经过 `normalizePlaylist()`，禁止把 Vue Proxy、原始接口对象、函数字段或裸 `id` 直接传入收藏链路。
- 左侧固定菜单保持扁平结构：推荐、歌单、收藏、云盘、我的、设置、发现；不要恢复旧的自建歌单/收藏歌单侧栏区、独立的“本地与下载”侧栏入口或 Netease 分组入口。
- `MainLayout.vue` 从 `kl_auto` 配置读取 KLAUTO 侧栏入口的显隐、名称、图标及颜色。旧配置缺省或本地模式时隐藏。见 [侧栏菜单契约](../server/apidoc/config/getSidebarMenu.md)。
- 左侧动态菜单与顶栏宫格由 `useSidebarMenuStore`（`src/store/sidebarMenu.ts`）从 `desktop-startup` / `/api/config/sidebar-menu?schemaVersion=3` 拉取并消费同一份后台配置（`builtinItems` 在对应入口消费：`firefly`、`kl_auto` 左侧栏，`import_playlists` 我的歌单，`link_import` / `theme` 顶栏设置下拉，`sleep_timer` 顶栏定时关闭；统一解析名称、图标、颜色和显隐。运行中的定时器保留取消入口；本地模式隐藏萤火、KLAUTO 及动态菜单，四项本地快捷功能回退默认配置。PC 端自动过滤 `scan`、`data_management`、`playback_settings` 等不适用动态动作）：
  - `listSections` 由 `src/components/sidebar/SidebarDynamicSections.vue` 追加渲染在左侧 `n-menu` 下方，标题/分割线分隔、副标题紧跟标题后且不显示右箭头，已消除红点键（`${id}:${badgeVersion}`）持久化至 SQLite settings `sidebar-menu-dismissed-badges`。
  - `gridSection` 存在有效项时在 `Header.vue` 定时关闭左侧展示「田」字入口按钮（`src/components/sidebar/HeaderGridMenuEntry.vue`），点击以 `n-popover` 展开宫格，按 `gridSection.columns` 排列，新版服务端统一下发四列，旧服务端仍可下发三列；所有条目通过 `src/sidebar/sidebarMenuActions.ts` 分发原生动作或跳转 `/web`（`check_update` 跳 `/setting?tab=about&autoCheckUpdate=...` 自动触发检查，`feedback` 经 `useFeedbackDialog` 拉起全局 `AboutFeedbackDialog`）。
- **定时红点规则（2026-11-30）**：`src/utils/sidebarBadgeRule.ts` 是 item 级 `badgeRule` 的唯一判定入口，显隐只依据 `mode`（`off` / `always` / `scheduled`）+ `period`（`hourly` / `daily` / `weekly` / `monthly`）+ 周期内分钟窗口 + UTC+8 当前周期 + 本周期是否已点击，与入口承载的业务无关；横栏与宫格共用 `useSidebarMenuStore.shouldShowRedDot()` / `gridRedDotCount`。`scheduled` 从周期起点（整点 / 0 点 / 周一 0 点 / 1 号 0 点）显示，点击后按 `${id}:${badgeVersion}:${period}:${周期起点时间戳}` 写入消除键、本周期隐藏，跨周期键失效自动重现；写入时清理同一 item 旧键，复用 SQLite settings `sidebar-menu-dismissed-badges`，不新增持久化。`always` 恒显不受点击影响，`off` 回退旧 `${id}:${badgeVersion}` 的 `dot_once` 消除逻辑。store 内 `nowMs` 由 60 秒时钟及 `focus` / `visibilitychange` / `online` 事件刷新，`App.vue` 负责启停；不新增 IPC。字段说明见[侧栏菜单接口](../server/apidoc/config/getSidebarMenu.md)。
- 内嵌网页容器 /web（WebPage.vue，partition=pisa-webhost）使用沙箱 preload（PisaDesktopHost）与 Main IPC，动态代理按当前 HTTPS 主 Frame、Origin、页面与账号上下文授权；策略缓存和凭证模式与 PM 一致。原生操作、脱敏账号、主题、安全区、返回与关闭仍独立校验，不能因 API 规则而获得额外权限。详见 ../server/apidoc/config/h5ApiProxy.md。
- 受信任业务 H5 的 header/no_header 动作均进入主窗口 /web；显式 browser 仍走系统浏览器，其他独立动作窗口不暴露业务数据桥接。原生发现页服务端配置的内嵌 H5 动作沿用侧栏可信业务源登记规则，旧直达业务路径在可信校验后转换为 HashRouter 路由（faq → docs）。回归命令：`pnpm --dir yixi test:webhost`。
- `WebPage.vue` 与 `<webview>` 保持透明背景以透出 `yixi` 渐变/壁纸；`systemClient.ts` 在 `desktop-startup`、`getSidebarMenu`、`getAnnouncements` 拉取后自动将服务端配置的 `/h5/` origin 注册为可信源；公告与 `window:open-url` 命中受信任 `/h5/` 链接时分流主窗口 `/web` 打开；`Header.vue` 后退按钮通过 `src/composables/useWebHostNavigation.ts` 优先回退 H5 内部路由与 webview 历史；`DownloadQuotaExceededModal.vue` 通过 `webhost:resolve-h5-url` 为游客提供「查看说明」（`/quota-rules`）、为登录用户提供「提升配额」（`/boost`）入口（本地模式隐藏）。

## 请求与配置规则补充

- `electron/system/systemClient.ts` 是桌面端访问外层 `server/` 的统一入口：bootstrap/runtime endpoints 默认只做内存缓存，只有缓存为空时才拉取；需要强制刷新时才调用 `refreshBootstrap()` 或带 `fresh=true` 的 `system:get-runtime-endpoints`。
- `requestSystem()` 的账号鉴权统一使用 `RequestOptions.token` 或当前 `account-session` 自动注入；业务调用不得在 `headers` 中手写 `Authorization`。基础 Header 与调用方 Header 必须按名称大小写不敏感地合并，避免 Fetch 把 `authorization` / `Authorization` 拼成非法的逗号分隔 JWT。
- system API 请求需要对齐Pisa Music手机端 的加解密规则：main 侧统一添加 `x-pm-random`、`x-pm-enc-ver`，JSON 请求体使用 `{ isEnc, encData }` 信封，响应如果返回加密信封必须在 main 侧解密后再交给 renderer。
- renderer 不要在页面、store 或 API 工具中直接向 `server` 获取 baseURL，也不要持有 AES 派生逻辑、网关签名密钥或真实音源端点；音源请求统一走 main 侧 `music:*` IPC。
- 发现页为原生动态积木架构（签到固定独立入口，不依赖后台 `checkin_quota`，其余模块遵循布局）（`src/views/Discover.vue` + `src/components/discover/*` + `src/store/discover.ts`）：移除 `<webview>`，通过 `discover:get-layout` 请求 `/api/config/discover` 下发的 `nativeLayout` 并保留进程内存缓存与默认骨架兜底；补齐原生签到（`checkin:*`）、只读下载配额（`download:get-quota`）、听歌曲目统计（`listening:tracks`）与酷狗热搜（`music:kg-hot-search`）IPC；全部发现页组件严格使用 `THEME.md` 语义 CSS 变量，新歌播放全部走 `playbackCommands.ts`，右键与更多菜单复用 `ContextMenu.vue`。（旧 `discover:get-page` 仅作历史保留）。
- 发现页「跨源新歌速递」与首页「推荐音乐」共用 `HomeSectionTitle`、`HomeSongGrid` 和歌曲卡片，沿用歌曲来源短标。发现页保留音源筛选、单击按当前筛选列表播放、播放全部及右键下载。
- 系统账号 `LoginCard.vue` 顶部通过 `loginNoticeService.ts` 读取公开动态配置 `login_page_notice`，展示最多三行的只读可滚动通知。第一条有效 `title="1"` 文案用于左上角标题，默认「登录通知」。

## 当前补充规则

- 顶栏刷新按钮只允许由 `MainLayout` 重建当前子路由内容，不得调用 `window.location.reload()` 或 Electron 窗口重载；刷新过程中必须保留 App 级 PlayerBar、播放状态和一起听连接。
- `electron/music/` 封装 KG / WY / KW（含 W 旧源与 WN 新源）及 7 个试运行音源的歌曲搜索、搜索建议、播放地址解析、歌词获取，以及主页推荐、KG/WY 歌单搜索、列表、详情、歌曲列表、动态封面等基础接口，renderer 通过 `music:*` IPC 调用；验签、运行端点和后续加密逻辑保留在 main 侧。
- 顶栏搜索联想经 `music:search-suggest` 固定使用酷狗，默认由 main 请求官方匿名接口，应急代理走旧 `/search/suggest`。顶栏按请求代次丢弃旧结果，空输入或请求失败时可继续使用搜索历史。
- 顶栏搜索历史卡片和搜索结果页共用 `useSearchOrigins.ts` 的音源选项与标签。两个入口通过路由 `tab`、`type` 同步，按类别及运行时能力过滤可选音源。用户主动切换时保存 SQLite `basic-setting.defaultSearchOrigin`，结果页从顶部重新搜索当前关键词。选中项和下拉列表仅显示音源标签，千千使用 `QIAN`。
- `music:playlist-tracks` 支持 `page/pageSize` 旧分页参数，也支持可选 `offset` 精确偏移；歌单详情页首屏固定快速加载 30 首，后台按最大 1000 首一批继续补齐，避免大量小分页请求。
- renderer 侧 `src/utils/api/musicAPI.ts` 是音乐搜索、取链、歌词获取、歌单基础接口和动态封面的过渡入口，旧 `directAPI` / `proxyAPI` 仅用于尚未迁移的登录、账号等模块或失败兜底。
- WY 歌词获取统一只调用 `/lyric/new`，该接口响应中的 `yrc.lyric`、`lrc.lyric` 与 `tlyric`/`romalrc`/`ytlrc`/`yromalrc` 分别作为逐字/普通原文与翻译/音译来源；不要再为同一首歌额外请求 `/lyric`。
- 歌词翻译与音译共用主歌词下方槽位（互斥展示 `translation` / `romanization` / `off`，缺失所选项时自动回退到可用项）：KG 从 KRC 头部 `[language:<base64>]` 解码 `type === 1`（翻译）与 `type === 0`（音译）并按原始计时行同步，WY 通过时间戳（50ms 精确优先 + 800ms 回退）对齐；主播放器全样式（`AMLyric`、`default` 及 6 款特效样式）与桌面歌词全样式（`default` 及 7 款特效样式）均已适配（副歌词字号比主词小 `1px`、宽松间距；主播放器 7 款自研样式当前行副歌词通过 `PlayerSecondaryLyricLine.vue` + `secondaryLyricEffects.ts` 接入与 `pm/` 对齐的 Canvas2D 逐风格推进动效：默认 V2 软边遮罩、打字机弹出与光标、水墨三色羽化、弹跳、聚光灯、霓虹流光软边与海浪余弦起伏，不叠加底部丝带），播放页右侧与桌面歌词悬浮窗顶部控制栏均提供药丸/圆形快捷切换按钮；底栏 `PlayerBar` 保持仅显示主词。
- Naive UI `2.42.0` 中 `n-tabs` 仅作分段切换且无面板内容时，必须使用 `<n-tab>` 插槽文本，禁止使用自闭合 `<n-tab-pane tab="..." />`（会触发 `normalizeSlots(undefined)` 导致标签文字消失）。
- Electron 主进程网络请求失败统一写入 SQLite `network_error_records`，当前覆盖 `systemClient.ts` 内的系统接口、反馈提交和签名网关请求；默认只保留最近 1000 条。`electron/faultReport/` 为正式故障上报边界，负责递归脱敏、DTO 映射、最多 300 条批次提交和按 `client_log_id` 精确回写；上报使用 `scene=desktop_network` 的加密 `/api/fault-reports`，不得上传完整应用日志、Cookie、本地文件或主机名，上报请求自身失败也不得再次写入错误记录。
- “高级设置”在开发和打包环境都显示，故障汇总与上报入口始终可用；Cookie 调试、原始网络错误列表、详情和导出只允许未打包环境展示。`debug:network-errors:*` 除 renderer 条件渲染外，还必须由 main IPC 检查 `app.isPackaged` 并拒绝正式版调用；正式 IPC 只允许 `fault-report:stats` 和 `fault-report:submit-pending`，不得向 renderer 暴露原始错误明细。

## 用户错误提示

- Electron 调用失败时，普通界面通过 `src/utils/userErrorMessage.ts` 读取业务消息并移除 IPC 方法名及异常前缀。无可展示消息时统一提示「发生未知错误，请前往设置-高级设置上报！」，调试日志和故障记录保留原始错误。
- PisaMusic 邮箱验证码限流沿用服务端等待时间。酷狗短信发送按上游 `status` 确认发送成功，HTTP 或业务失败显示响应中的错误文案，发送失败不启动成功倒计时。

## 设置与目录选择规则补充

- “跟随歌曲自动换色”属于主题设置的一部分，统一写入 SQLite settings 的 `app-theme.followSongAccent`，默认关闭；renderer 监听当前歌曲时必须先判断该开关，再决定是否根据封面更新强调色。
- “彩色进度条”开关与三色流光色值写入 `app-theme.colorfulProgressBar`（默认关闭）与 `app-theme.colorfulProgressColors`（默认 `["#20b46b", "#38bdf8", "#a78bfa"]`），由 `applyThemeRuntime.ts` 同步到 `--progress-colorful-1..3`，开启后底栏 `PlayerBar.vue` 已走过进度条启用无缝三色流光与前沿高光锋。
- “启动动画”样式同样写入 `app-theme.startupAnimation`（默认 `default`，可选 `aurora-sweep`、`vinyl-wave`、`fluid-aurora`、`star-orbit`、`ripple-field`、`aurora-horizon`）。设置页手风琴预览（`StartupAnimationPreview.vue`）与独立启动窗口（`web/startup-window.html` / `web/startup-window.ts`）共用 `src/startup/startupAnimations.css`、`src/startup/startupAnimationOptions.ts` 与 `src/startup/startupAnimationTemplates.ts`，由 main `StartupWindowManager` 读取后在首帧下发渲染。
- “本地设置”统一通过 `src/store/settingStore.ts` 管理，并写入 SQLite settings 的 `local-setting`；当前字段包含本地扫描目录、缓存目录、缓存大小上限、下载目录和歌曲命名方式。
- 窗口关闭行为（“每次询问 / 隐藏到托盘 / 关闭App”，`ask` / `tray` / `quit`）同样通过 `src/store/settingStore.ts` 写入 SQLite settings 的 `basic-setting.closeAppAction`（首次初始化兼容迁移旧 `localStorage("closeType")`），由 `BasicSetting.vue` 与 `ElectronOperation.vue` 双向同步，不要再直接写入 `localStorage`。
- 目录选择能力统一走 `dialog:select-directory` IPC，由 `electron/ipc/dialogIpc.ts` 注册、preload 暴露 typed API；不要在 renderer 侧直接接触 Electron 原始 `dialog` 对象。
- 在线歌曲播放缓存统一由 main 侧 `electron/mediaCache/` 管理：`music:resolve-playable-url` 返回 `pisacache://media/<cacheKey>`，协议层负责 Range、本地分片命中和远端流式落盘；renderer 不得取得源站 URL、真实缓存文件路径或索引数据库。
- 播放缓存键固定使用 `source + songId + qualityKey`，索引独立存放在 `media-cache-index.db`，分片只允许写入缓存目录下的 `.pisamusic-cache/v1`；用户未配置目录时使用 `userData/data/media-cache` 默认目录。
- `cacheLimitGb=0` 表示关闭播放缓存；超限按 LRU 清理到上限的 90%。`media-cache:clear` 只允许清理受管播放缓存，不能删除下载歌曲、Chromium Cache、收藏、账号或主业务数据库。
- 播放缓存、下载中间文件和 Chromium `Cache` 是三套独立数据；不要复用 `download_records.cache_path` 或尝试通过移动 `userData/sessionData` 实现播放缓存。
- 媒体缓存验证命令为 `pnpm --dir yixi test:media-cache` 和 `pnpm --dir yixi build:t`；Range 拖动、断网完整命中、目录切换和 LRU 需要安装包手测。

## 主题规则补充

- 桌面端主题统一由 `src/store/theme.ts` 管理，持久化写入 SQLite settings 的 `app-theme`，不要在组件里直接读写 `localStorage("pisa-theme")` 或 `localStorage("theme")`。
- Naive UI 主题只通过 `NConfigProvider` 绑定 `useThemeStore().naiveTheme` 和 `naiveThemeOverrides`，不要在单个组件里硬编码 Naive UI 默认绿色或重复覆盖 primary token。
- 项目自有视觉变量集中写在 `src/base.css`，浅色/深色分别使用 `:root[data-theme="light"]` 与 `:root[data-theme="dark"]`；新增变量时写中文注释，方便后续调整颜色。
- 强调色通过 `--color-primary` 等运行时变量和 Naive UI overrides 同步，新增播放控件、选中态、进度条时优先使用这些变量。
- 主题背景渐变由 `src/store/theme.ts` 统一管理并写入 `--color-bg-track`；自动背景开启时根据主题色生成，关闭后才允许自定义渐变方向和最多 5 个颜色，不要在组件里直接硬编码应用轨道背景。

本文件用于指导 `yixi/` 桌面端 App 的开发。根目录规则仍然有效；本文件只补充桌面端自己的边界和约定。

## 项目定位

- `yixi/` 是 PisaMusic 当前 PC 桌面端 App 的主开发目录，旧 `pm-electron/` 不再继续作为桌面端实现目标。
- 项目源自早期一夕音乐代码，目前目标是整理结构、接入外层 `server/`、补齐 SQLite 本地数据、验签、加密和后端配置能力。
- 产品形态优先 Windows，后续兼容 macOS / Linux；打包使用 electron-builder。
- UI 可以保留已有设计资产和交互思路，但代码需要逐步工程化、模块化，避免把旧逻辑继续堆在单个大文件里。

## 技术栈

- 框架：Electron + Vue 3 + TypeScript + electron-vite。
- UI：Naive UI、Vue 组件、Pinia 状态管理；Tailwind CSS 已接入但关闭 preflight，并使用 `tw-` 前缀避免影响旧样式。
- 播放：howler 放在 renderer 播放层封装。
- 数据：SQLite 由 main 进程统一管理，renderer 通过 preload 暴露的安全 IPC 调用。
- 构建：electron-builder，优先保障 Windows 构建。

## 架构规则

- 大播放器下载右侧的评论入口打开 `SongCommentsDrawer.vue`。抽屉从左进入，共享播放器背景，使用带阴影的浅色文字并裁掉透过吸顶栏的滚动正文，保留右侧歌词和封面，打开期间保持鼠标及控制区可见，关闭后恢复 3 秒闲置隐藏。歌曲快照保持到本次抽屉关闭。渲染进程经 `music:comments` / `music:kg-comment-id` 获取裁剪后的评论与楼层，签名由主进程处理。KG 保留默认顺序，WY 提供推荐、最热及最新。搜索和歌单保留 `kgMixSongId`，旧歌曲只按精确 Hash 补齐。

- main 负责系统能力、SQLite、服务端配置拉取、验签、加密、音源请求、托盘、窗口管理。
- preload 只暴露稳定、最小化的 typed API，不暴露 Node、Electron 原始对象或内部密钥。
- renderer 负责 UI、交互状态和播放控制，不直接读取真实 baseURL、密钥、文件系统或数据库。
- shared 类型应抽离到明确目录，IPC 入参和返回值必须有统一类型。
- 旧代码里从 IPC 获取 baseURL、读取本地 `data/electronConfig.json` 或在 renderer 硬编码网关地址的逻辑，必须迁移为 main 侧读取 `serviceDiscovery` 快照；不得在调用方重新硬编码业务域名。
- 配置、公告、反馈复用外层 `server/` 接口；第 0 层发现文档按 `environment/development → remote → cache → embedded` 解析，SQLite 仅在 main-only `service_discovery_cache` 独立表缓存发现文档，不得使用 renderer 可访问的通用 settings key，也不把 bootstrap/runtime 作为持久化替代。
- system 能力通过最小化 `system:*` IPC 暴露，包括 bootstrap、runtime endpoints、公告、反馈；不得重新新增 renderer 可见的 baseURL 获取接口。
- 服务端加密、网关验签只允许在 main 侧封装，renderer 不直接持有 `gatewaySign.secret` 或 AES 派生逻辑。
- main 侧音源请求统一使用 `requestSignedGateway()`，它会从外层 `server` 每次拉取的 bootstrap 中读取 `gatewaySign`，并按 Android 端一致规则添加 请求头 `res-dec: 1`（不放入 URL query）、`t`、`n`、`s` 签名信息。
- renderer 启动后通过 `src/store/runtimeConfig.ts` 拉取 bootstrap/runtime endpoints，并统一应用到现有 `directAPI` / `proxyAPI` 实例；不要在页面里散落硬编码音源 URL。

## 数据规则

- SQLite 保存用户设置、主题设置、搜索历史、播放历史、队列快照等本地数据。
- 关键业务数据不要继续使用 localStorage 作为唯一持久化来源；迁移时可保留兼容读取，但写入目标应转向 SQLite。
- renderer 侧通用历史/队列读写统一经过 `src/store/library.ts`；本地扫描曲库读写统一经过 `src/store/localLibrary.ts` 和 `library:local:*` IPC。
- 搜索历史、播放历史、队列快照已经接入 SQLite；新增同类数据不要再新增散落的 localStorage key。
- 数据库、日志、运行目录、打包产物不纳入 Git。
- Electron 运行数据统一写入 `app.getPath("userData")/data`，不要依赖源码目录下被忽略的 `yixi/data/`。
- 迁移脚本必须幂等，重复启动不能重复建表或重复写入默认数据。

## 音乐与播放规则

- 音源优先保持 `kg`、`wy`、`kw` 三源分组搜索，不做跨源去重。
- 播放失败统一提示“播放失败，可尝试切换其他音源”；普通模式连续失败最多尝试 3 首，之后保持停止，只有成功播放后才重置失败熔断，避免无限切歌和重复提示；一起听模式不做本地自动切歌。
- 歌词可以先获取并进入 store，不要求首版展示歌词 UI。
- 需要保留 howler 作为播放引擎，避免后续再迁移。

## 代码整理规则

- 新增或重构代码优先按 `main / preload / renderer / shared` 边界拆分。
- 大型 Vue 组件要拆成页面、业务组件、基础组件和 hooks / store，不继续扩大单文件。
- 新增 Tailwind 样式类时使用 `tw-` 前缀，例如 `tw-flex`、`tw-gap-2`；不要改回无前缀或开启 preflight，避免冲突 Naive UI 和旧全局样式。
- 旧的无用代码、调试接口、废弃 API 和硬编码配置要在确认无依赖后清理。
- 涉及后端请求、加密、验签、音源解析的逻辑要集中封装，避免散落在组件里。
- 修改项目框架、持久化方案、IPC 契约或服务端契约时，必须同步更新本文件。

## 常用命令

- 依赖管理与锁文件：`yixi/` 统一使用 `pnpm` 管理依赖并维护唯一锁文件 `yixi/pnpm-lock.yaml`，禁止提交或保留 `yixi/package-lock.json`；`yixi/.npmrc` 固定配置 `node-linker=hoisted`，`yixi/package.json` 通过 `pnpm.onlyBuiltDependencies` 放行 `electron` / `esbuild` / `electron-winstaller` 安装脚本，确保 `electron-builder` 完整收集所有传递依赖。
- 安装依赖：`pnpm --dir yixi install`
- 开发：`pnpm --dir yixi dev`
- 构建：`pnpm --dir yixi build`
- 类型检查加构建：`pnpm --dir yixi build:t`
- Windows 打包：`pnpm --dir yixi build:win`（打包后自动运行 `pnpm --dir yixi verify:asar`，即 `scripts/verify-asar-deps.mjs`，校验 `app.asar` 主进程与 preload 外部及传递依赖闭环）
- Windows 应用图标固定使用 `yixi/public/icon.ico`，同步自 `data/images/pisamusic-icon-light/pisamusic-icon-light.ico`（该目录提供 16～1024 全套 PNG / WebP / ICO；`data/` 被根 `.gitignore` 忽略，属本地设计资产，交付副本必须落在 `yixi/public/`）。由 `electron-builder.config.js` 的 `win.icon` 显式指定；electron-builder 对 `.ico` 源直接采用、不再做 PNG→ICO 转换（`yixi/build/` 被根 `.gitignore` 的 `**/build/` 忽略，图标资源不要放该目录）。图标 PNG（`public/pisamusic_icon_1024.png` 等）只用于窗口与渲染层，**不得携带异常 `pHYs` / `iCCP` / `eXIf` 元数据**：2026-11-29 的 v3.0.0 因源 PNG 的 `pHYs x=0` 被转换工具写进 ICO 全部 7 个尺寸条目，Windows `ExtractIconEx` / `CreateIconFromResourceEx` 无法解码，安装包与应用显示通用空白图标。更换图标时保证 ICO 包含 16/24/32/48/64/128/256 全套尺寸且逐尺寸验证可加载；已打好的安装包图标资源无法追溯修复，必须重新打包。
## 本地曲库与下载页规则补充

- 本地与下载能力已合并至 `src/views/mine/index.vue`（`/local-download` 重定向至 `/mine?tab=local`），由 `src/composables/useLocalDownloadLibrary.ts` 管理共享状态、`MineLocalSongsPanel.vue` 承载本地曲库、`MineDownloadPanel.vue` 承载已下载歌曲/正在下载/下载记录三个子切换；下载通过 main 侧真实落盘与 `download_files` / `download_records` 展示，支持 KG/WY/KW、共享云盘（`cloud`）及能力矩阵允许的试运行音源，并受 `userPermissions.downloadEnabled` 门控。
- 本地扫描目录统一存入 SQLite settings 的 `local-setting.scanDirectories`，最多 10 个；旧 `scanDirectory` 读取时只能作为兼容迁移来源，不要继续写入旧字段。
- 本地曲库扫描只允许在 main 侧实现，入口集中在 `electron/localLibrary/localLibraryService.ts` 和 `library:local:*` IPC；renderer 不直接访问文件系统或 SQLite。
- 本地歌曲写入 SQLite `local_songs`，扫描指纹写入 `local_library_scan_meta`；启动时智能扫描，设置变更和页面“立即刷新”强制重建。扫描失败必须保留旧库，不要先清空旧数据。
- 本地歌曲来源使用 `source: "local"`，播放时通过 `music:resolve-playable-url` 直接转换本地文件路径，不要走 KG/WY/KW 在线取链。

## 我的页、自建歌单与云盘缓存补充
- `我的` 页顶层入口顺序为 `本地歌曲`（默认）、`歌单`、`下载`、`云盘`（仅 WY 已登录时显示）、`账号`：账号卡片保留，各子模块分别拆到 `src/components/mine/MineLocalSongsPanel.vue`、`MinePlaylistPanel.vue`、`MineDownloadPanel.vue`、`MineCloudPanel.vue`、`MineAccountCards.vue` 内，不要再把大量业务逻辑堆回 `src/views/mine/index.vue`。
- 歌单右侧下拉过滤包含 `全部 / 自建 / KG / WY`，左侧为 `添加 / 导入歌单 / 多选` 胶囊组；云盘页已收敛为 WY 单源。
- 自建歌单使用 `source: "local"`，与已导入的 KG/WY 歌单统一写入 SQLite `user_playlists`（其中仅 `local` 歌单写入 `sync_outbox` 参与跨端同步）；自建歌单歌曲写入 `user_playlist_tracks`，云盘歌曲缓存写入 `user_cloud_songs`。
- `useMineLibraryStore` 负责我的页歌单、三方候选歌单缓存与云盘缓存：启动时优先读取 SQLite（不自动覆盖拉取三方歌单）。点击「导入歌单」时先检查 SQLite settings `mine-third-party-playlist-candidates` 候选缓存，有缓存直接打开 `ThirdPartyPlaylistImportModal.vue`，无缓存则按 KG（`page=1..500, pageSize=30` + `data.list_count`）/ WY（`offset, limit=30` + `more`）分页拉取已登录三方账号歌单并持久化缓存后弹出；弹窗支持搜索、分音源过滤（`全部 / KG / WY`）、刷新数据、多选导入与全部导入（经 `library:playlists:import` 增量写入并跳过已存在项），主列表支持右键及多选移除已导入的 KG/WY 歌单。
- 自建歌单标签存入 `payload_json.tags`，最多 3 个，保存前需要过滤空标签并去重。
- 歌曲右键 `添加到歌单` 只允许添加到自建歌单；无自建歌单时从弹窗内引导新建，创建完成后继续执行添加。
- 自建歌单封面通过 `dialog:select-playlist-cover` 选择并缓存到 `app.getPath("userData")/data/covers/playlists`；renderer 不直接读写文件系统。
- 歌单播放全部/添加到播放列表统一走 `src/utils/playlistTracks.ts`：自建歌单从 SQLite 读取，KG/WY 从网络分页获取，QQ/KW 等未支持来源需要明确提示暂不支持。

## 启动页与首次协议规则补充

- 桌面端启动页由 `electron/startup/startupWindowManager.ts` 和 `web/startup-window.html` 管理，使用独立 Electron HTML 窗口，不要改回 Vue 页面内覆盖层。
- 首次用户协议状态统一写入 SQLite settings 的 `startup-user-agreement`，记录当前服务协议 `version`，协议版本变化时重新展示；不要使用 localStorage 或 electron-store 另存一份协议状态。启动页协议正文按纯文本保留换行。
- 主窗口默认隐藏加载；renderer 完成关键初始化后通过 preload 暴露的 `startup:renderer-ready` 通知 main，再由 main 关闭启动页并显示主窗口。
- main 进程启动阶段先完成第 0 层服务发现，再检查外层服务可用性、刷新 bootstrap 并上报 PC 设备；没网、服务不可用或 `appAvailable=false` 时才设置本地模式继续打开主窗口，renderer 只读取 `system:get-startup-service-state` 并用 `window.$notification` 提示。PC 设备封禁必须阻止进入。
- 本地模式下右上角设置下拉显示“重新连接”，通过 main 进程单飞强制服务发现并重新执行 desktop-startup；成功后恢复在线配置、账号、同步等服务，不重启 App 或 renderer，也不调用播放状态恢复。失败保留本地模式和播放状态，可再次尝试；协议更新须正常启动确认，不允许借重连绕过。
- PC 设备上报走 `/api/device/desktop/report`，服务端存储在 `desktop_device_info`，不要复用 Android 设备表。
- PC 在线升级走 `electron-updater`，main 进程只能从 `serviceDiscovery` 快照和 bootstrap 的 `updater.desktop.feedBaseUrl` 组合候选 feed；候选必须逐个校验，非法 bootstrap feed 不得阻断有效 discovery fallback；开发模式、未打包运行不检查更新，本地模式仍允许检查更新以保留恢复通道。
- 更新通知与关于页共用 `src/utils/updaterDownload.ts`。点击下载时立即显示加载消息并锁定重复点击，随后用同一条消息显示进度和结果。

## 数据库模块拆分补充

- `electron/database/appDatabase.ts` 只保留 SQLite 连接生命周期与对外读写 API；公共类型放在 `types.ts`，建表与迁移放在 `schema.ts`，JSON / limit 工具放在 `json.ts`，DTO 归一化放在 `normalizers.ts`，数据库行到业务对象的映射放在 `mappers.ts`。
- 服务发现缓存只能通过 `AppDatabase.getServiceDiscoveryCache()` / `setServiceDiscoveryCache()` 在 main 进程访问；写入必须以 `configVersion` 条件更新，禁止通过 settings IPC 暴露。
- 后续新增 SQLite 表、字段或本地持久化能力时，按职责更新上述模块，不要把 schema、row type、mapper、normalizer 重新堆回 `appDatabase.ts`。

## 快捷键设置规则补充

- “快捷键设置”位于 `src/components/setting/shortcut/ShortcutSetting.vue`，由 `src/store/shortcut.ts` 统一管理配置、重复校验、App 内按键监听和动作分发，不要把快捷键业务逻辑直接堆到设置页组件里。
- 快捷键配置统一写入 SQLite settings 的 `app-shortcut-setting`，字段为 `enabled`、`global` 和各动作 `bindings`；不要新增 localStorage 或 electron-store 作为快捷键配置来源。
- 全局快捷键只在 main 进程 `electron/ipc/shortcutIpc.ts` 中通过 Electron `globalShortcut` 注册；renderer 只通过 preload 的 `applyShortcutSetting` 应用配置，通过 `onShortcutTrigger` 接收动作。
- 快捷键动作必须复用现有 store：播放控制走 `useAudioStore`，歌词锁定走 `useLyricStore().setDesktopLocked()`，收藏当前歌曲走 `useCollectStore().collectSong()`；不要新建并行的播放、歌词或收藏状态。

## 首页公告与热门歌曲规则补充

- 首页公告位于 `src/components/home/HomeAnnouncementCard.vue`，通过 preload 暴露的 `system:get-announcements` 读取外层 `server/` 公告，不要恢复旧的 `mainAPI.getHomeData()` 公告占位接口；`AppAnnouncementAutoPopup.vue` 在 `MainLayout` 级别负责每次 App 会话的最新公告自动弹窗，主界面加载后等待 2 秒再请求和展示。
- 公告使用 `content.schemaVersion=1` 的结构化内容；文字块支持独立颜色、粗体、斜体，首页展示服务端返回的最新 3 条文字摘要，图片以 `【图片】` 占位，完整正文通过 `HomeAnnouncementDetailModal.vue` 查看。详情弹窗使用不透明 `NModal/NCard`，无右上角关闭按钮，禁止遮罩和 ESC 关闭，底部只显示“我知道了”和条件性的“前往”，正文滚动条隐藏但滚动保留；显示状态必须复用一起听的 `NModal` 默认居中缩放与遮罩淡入淡出过渡：组件常驻挂载并从 `show=false` 切至 `true`，且显式传 `internal-appear=true` 以覆盖设置 Tab 的首次挂载时机，关闭时等 `after-leave` 后再清空公告数据，确保入场、离场和遮罩动画完整。
- 设置页 `/setting?tab=announcements` 提供全部公告列表和同一详情弹窗；右上角设置下拉菜单的“查看公告”必须进入该地址。普通查看列表不改变已读状态；每条显示已读/未读，有未读时提供“全部已读”，仅处理系统公告，失败条目保留未读并可重试。
- 公告确认状态写入 SQLite settings 的 `home-announcement-confirmed-ids`；只有“我知道了”、成功“前往”或高亮的 App 页面跳转执行确认，IPC 写入必须传普通字符串数组，不得把 Vue `ref`/Proxy 直接传给 preload；`showEveryTime=false` 的公告确认后不再自动弹出，`showEveryTime=true` 不写入长期已读，并在新的 App 会话再次自动弹出。
- 公告确认或成功前往后，renderer 通过 `system:mark-announcement-read` 请求 main 侧异步提交加密已读回执；main 侧只使用设备上报维护的 30 天 `messageToken` 作为 `x-pm-device-token`，未登录时保持匿名，回执成功且普通公告本地确认持久化成功后才更新已读，重复确认合并同一请求，持久化串行合并避免丢失 ID；showEveryTime 仅记录本会话已读，不改变原弹出规则。自动弹窗回执失败可继续使用应用并在设置重试，手动确认失败保留详情。公告列表、预览和关闭弹窗不改变服务端已读状态。
- 公告协议版本通过 `announcementVersion=2` 声明。启动快照从设备上报取得本机版本，独立请求带上 `appVersion`、`type=pc`，兼容历史 V1 公告。自动弹窗按 `waitSeconds` 显示确认倒计时，“前往”和手动打开的详情可立即操作。
- 公告 HTTPS 链接和 `pisamusic://` 协议动作走 main 侧 preload IPC。V2 支持系统浏览器和独立应用网页窗口，后者可隐藏顶栏，按 Esc 可关闭无顶栏窗口。V1 的 `gotoUrl` 走原网页窗口。App 页面动作只允许发现和设置，通过 renderer 路由执行。
- 左侧菜单末尾的「发现」与公告发现动作均进入 `/discover`。main 从 `/api/config/discover` 获取地址，`USE_LOCAL_FILE` 复用 Android 内置 HTML。沙箱来宾视图通过一次性地址校验和独立会话隔离，页面离开时卸载，加载失败可重试。
- 首页热门歌曲通过 `music:top-songs` 调用 KG `/top/song`，由 main 侧读取 runtime `kgServer` 并使用 `requestSignedGateway()`；renderer 使用 `src/utils/api/musicAPI.ts` 的 `getTopSongs()`，不要直接持有服务端地址。
- 首页右侧热门歌曲卡片展示热门歌曲预览并提供“查看更多”进入 `/recommend/songs?type=kg-top`；底部“热门歌曲”节点复用推荐音乐的 `HomeSongGrid` / `KGRecommendSong` 模式，默认展示前 12 首。
- 首页 WY 内容包括“网友精选碟”(`/top/playlist`)、“WY推荐歌曲”(`/personalized/newsong`) 和 “WY推荐歌单”(`/personalized`)；统一在 main 侧读取 runtime `wyServer` 并通过 `music:*` IPC 暴露，renderer 不直接请求真实服务地址。
- 首页歌单类节点使用 `PlaylistCollect`，需要限制最多 4 行并在 `HomeSectionTitle` 右侧显示“查看更多>”；按钮进入 `/recommend/playlists`，通过 `type` 区分 `kg-top`、`wy-top`、`wy-personalized` 数据源。
- 首页歌曲类节点的“查看更多>”进入 `/recommend/songs`，通过 `type` 区分 `kg-daily`、`kg-top`、`wy-new` 数据源；推荐详情页标题优先使用入口 query `title`，否则使用内置映射。
- `/recommend/playlists` 和 `/recommend/songs` 属于推荐模块详情页，`MainLayout.routeToMenuKey()` 必须保持左侧菜单选中“推荐”；点击左侧“推荐”返回首页，现有 `/playlist/detail` 不改成推荐菜单选中。
- 推荐详情页数据源映射集中放在 `src/views/recommend/recommendSources.ts`，后续新增入口时优先扩展映射和页面内 fetch 分支，不要在首页散落硬编码接口逻辑。
- 首页向下滚动内容的进入动画统一使用 `HomeReveal`，通过 `IntersectionObserver` 做一次性轻微上浮淡入，并尊重 `prefers-reduced-motion`。
 
## 收藏与歌单同步

- 桌面端账号登录由 main 侧 `electron/system/systemClient.ts` 统一访问外层 `server/` 的 `/api/auth/*`，renderer 只能通过 preload 暴露的账号 IPC 发送验证码、注册、登录、刷新和退出；不要在页面、store 或旧 `mainAPI` 中直接持有 server baseURL、token 加密细节或 `/api/system/login/register` 旧接口。
- 账号登录状态持久化到 main 侧 SQLite settings 的 `account-session`，启动后由 `useUserStore().init()` 通过 IPC 刷新 7 天账号 token；刷新失败必须清理账号态但不阻塞本地播放。
- 用户资料页面固定为 `/user/profile` 和 `/user/editProfile`；资料读写走 main 侧账号 IPC，支持昵称、邮箱验证码换绑、上传自定义头像和恢复默认头像。自定义头像由 main 侧选择本地图片、请求 `/api/auth/avatar/upload-token`、直传七牛公开图片空间后再写入服务端资料；renderer 不直接拼 server baseURL、不持有七牛 token，也不要恢复旧的多张内置头像自选功能。
- `ProfileView.vue` 支持复制用户 ID、显示账号返回的 `lastLoginAt` 以及绑定或换绑手机号。资料页手机号脱敏展示。绑定通过现有 `/api/auth/profile/phone-code` 和 `PATCH /api/auth/profile` 完成并应用新会话。资料页与登录卡共用 `AccountSecurityDialog.vue`，重置密码可选邮箱或手机验证码，手机号走 `/api/auth/phone-code` 与 `/api/auth/password/reset`，由 main 统一处理设备鉴权和验证码限流响应。
- 桌面端同步能力由 main 侧 `electron/sync/syncService.ts` 统一编排，使用账号 token 调用服务端 `/api/sync/changes`，按账号 `user_id` 隔离数据；renderer 只能通过 preload 暴露的 `sync:state`、`sync:now`、`sync:clear-state` typed IPC 查看状态、手动同步和清理本地同步状态，不再提供同步码创建、加入或重置流程；本地同步游标必须按账号隔离，账号切换时重新 seed 本地 outbox。
- `sync_outbox` 是本地待推送队列，SQLite Schema v11 新增 `sync_account_state`（取代 `settings` 的 `sync-state:<accountId>`）、`sync_entity_versions`（上行 `baseVersion`）与 `sync_op_history`（本地操作日志）；退出账号仅清理内存定时器和代次（`onAccountLogout()`），保留 SQLite 按账号隔离的 `sync_account_state` 与 `sync_outbox`，避免重登误 re-seed 复活云端删除；断网后通过指数退避及 `online` / `powerMonitor.resume` 触发补传。
- 同步状态保存到 SQLite `sync_account_state`，本地待推送变更保存到 SQLite `sync_outbox`，本地操作历史记录到 `sync_op_history`；收藏歌曲、收藏歌单、自建歌单和自建歌单曲目变更后需要同事务写入 outbox 与操作日志并触发后台增量同步。
- 同步 payload 只使用 `Song` / `CommonPlaylist` canonical 字段；不推送 `source=local` 歌曲，不推送播放 URL、filePath、歌词正文、内嵌封面；自建歌单本地文件封面同步时置空。
- 远端 tombstone 应在 main 侧应用到 SQLite 后通知 renderer 刷新 `favorites:changed` / `mine-library:changed`，不要让页面组件直接写同步状态或数据库。
- `favorite_song.payload.favoritedAt` 为正毫秒时间戳；本地收藏及 seed 从 SQLite `created_at` 取值，下行存在合法时间时覆盖该字段，缺失时保留已收藏时间，新记录回退当前时间；收藏查询按 `created_at DESC, favorite_key ASC` 排序。
- 拉取使用 `protocol=2&limit=1000`。`mode=snapshot` 按 `snapshotVersion/cursor` 收齐分页，409 最多重启 3 次；只在完整快照到达后于单次 SQLite 事务内对收藏歌曲、收藏歌单、自建歌单及曲目全量对账，空快照同样具有删除权威。同设备快照仍须应用；只有 delta 可过滤本设备回声。
- 快照/增量应用前读取全部 SQLite outbox key，保留未推送本地新增、删除与元数据；未推送歌单曲目同时保护父歌单免于级联删除。快照收集中途失败或账号/token 变化时不应用旧快照；退出/清理同步状态通过 generation 防止旧请求回写。
- 增量游标只推进至实际收到的最大 `change.version`，不使用服务端全局版本或推送返回版本；旧服务端没有分页标记时拉到空页。outbox 按 200 条连续排空，推送完成后从本轮原始游标重新拉取，恢复此前因 pending 保护而跳过的远端权威数据。
- 推送任何一批返回 `skipped > 0` 时，排空后改为 `since=0` 拉完整权威快照，恢复因 LWW 过期而被拒绝、且远端胜出版本已落在起始游标之前的本地状态。
- 同步聚焦检查：`pnpm --dir yixi exec vitest run --config vitest.sync.config.ts`；main 类型检查：`pnpm --dir yixi exec tsc -p tsconfig.node.json --noEmit`。

## 共享云盘模块规则补充

- 桌面端左侧导航在“收藏”与“我的”之间固定包含“云盘”Tab，主路由为 `/cloud`，投稿路由为 `/cloud/submit`。新增投稿、编辑和重审共用封面与歌词选择范围，歌词支持 LRC、TXT、KRC、YRC。音频/歌词缺少 MIME 时按原有协议提交；用户选择的投稿封面必须通过 `cloudSubmitAPI.ts` 的 `createAndUploadSubmission` 或 `replaceSubmitCover` 调用 `image:compress-cover`，在申请凭证之前生成 WebP File，并用同一产物提交文件名、大小、MIME 和实际字节。
- 云盘数据通信统一走 main 侧 `electron/cloudMusic/cloudMusicClient.ts` 和 `cloud-music:*` IPC（`cloud-music:summary`、`cloud-music:search`、`cloud-music:detail`）；renderer 不直接持有服务端地址或加密请求细节。
- 搜索与分页固定每页 20 条，支持最新优先（latest-wins）与 300ms 防抖；歌曲来源为独立 `source: "cloud"`，标签显示青绿色方块 `C`（`--color-source-cloud: #10b981` / `#34d399`），音质固定为唯一默认档 `cloud:default`。
- 播放取链与歌词获取由 main 侧 `musicService.ts` 直接请求 `/api/music/v2/cloud/song/url?purpose=play` 与 `/api/cloud-music/tracks/:uuid/lyrics-url` 签名 URL；每次播放与下载即时获取，不写入持久媒体缓存（`PlaybackMediaCache`），确保服务端禁用后立即不可播。
- KRC 播放优先读取取链接口返回的解码文本，KRC/YRC 交给现有逐字歌词解析器。
- `musicService.ts` 通过 `LyricParser.parseEnhancedLrc` 按内容识别 `<分:秒.小数>` 绝对逐字标签，保留混排逐行歌词和词间空格，使用行尾标签结束末字。播放和下载共用转换后的逐字 YRC 与普通逐行 LRC。
- 共享云盘增强 LRC 按行首时间戳归组，原词之后依次是可省略的音译和翻译。仅一条副词时按是否带逐字标签识别音译或翻译。主进程用 `romalrc` 和 `tlyric` 传递副词，播放器优先匹配相同时间戳，逐字与逐行模式共用副词。
- 禁用歌曲（`playable: false`）允许搜索、收藏、加入歌单、分享与查看详情，但双击、播放按钮、下一首、加入队列与下载均被禁用并提示“已禁用/不可播”；批量“播放全部”与“添加到播放列表”自动过滤禁用项并提示跳过数量。
- 一起听支持 `cloud` 音源，以共享 UUID 为身份，各设备独立获取签名 URL，房间不传真实播放链接；禁用云盘歌曲和 LOCAL 均由统一播放命令层及房间动作守卫拦截。共享云盘下载支持按即时签名直链落盘（`cloud:default`，受 `userPermissions.downloadEnabled` 门控）。

## 开发环境与打包环境数据隔离补充

- 未打包的开发模式（`pnpm dev`，`!app.isPackaged`）由 `electron/core/appPaths.ts` 在主进程启动最早期自动将 `userData` 路径重定向至 `${appData}/PisaMusic-Dev`，并将 `appName` 设为 `PisaMusic-Dev`。
- 打包正式版继续使用默认 `%APPDATA%/PisaMusic`（或 macOS/Linux 对应路径）。
- 隔离内容包括：SQLite 数据库（`pisamusic.db`、`media-cache-index.db`）、KG/WY 登录 Cookie 文件（`kugou_cookie_user.json`、`wy_cookie_user.json`）、Token Session、本地歌单与日志；确保开发调试不会影响或覆盖打包软件中的登录态。

## 听歌时长与等级规则补充

- 桌面端听歌时长统计与等级遵循外层 `server` 不可变播放片段协议（`/api/listening/fragments/batch`、`/api/listening/summary`），通信走 main 侧 `electron/listening/listeningClient.ts` 和系统加密信封。
- 请求固定参数：`schemaVersion: 1`，`platform: "desktop"`，Header 携带持久化稳定 `x-pm-device-id`（SQLite settings 的 `desktop-device-client-id`）。
- 允许统计音源限定为 `kg`、`wy`、`kw`、`cloud`、`local`（`qq` 源忽略不上报）；本地歌曲（`local`）的 `songId` 仅使用规范化标识，严格禁止泄漏 `file:`、`content:`、`/` 或 `\` 等任何本地路径。
- 状态机机制：真实播放片段基于 `performance.now()` 精确计时，本地每 60 秒检查点暂存到 SQLite `listening_active_checkpoint`，单段超 15 分钟自动切片；时长 >= 1000ms 的片段写入 SQLite `listening_pending_fragments`；每 15 分钟或每次启动/登录 session ready 时触发最多 200 条批量补传，支持断网重试与崩溃恢复。
- 用户界面：用户头像下拉菜单前两项展示只读“等级：Lv N”与“累计听歌：n分钟”（按 `floor(totalMs / 60000)` 计算），在菜单展开与账号切换时即时刷新，账号未登录时保持重置。

## 专属消息规则补充

- 专属消息只允许通过 main 侧 `electron/directMessage/` 的 Client / Manager 访问 `/api/messages/unread` 与 `/api/messages/:id/read`；renderer 只能调用 typed `direct-message:*` preload IPC，不得接触 server baseURL、User Token、设备消息 token 或 AES 加密细节。
- `systemClient` 上报桌面设备后保存 30 天 `messageToken`，仅在专属消息和公告已读回执请求中作为 `x-pm-device-token` 使用；设备 UUID 不能作为凭证，token 不得记录日志或暴露给 renderer。
- `DirectMessageManager` 仅在当前 App 进程维护 dismissed 消息集合。点击“我知道了”先由 renderer 立即推进队列，再 fire-and-forget IPC 回执；失败重试不能阻塞交互，服务端仍未读的消息下次启动必须再次可见。
- `AppDirectMessagePopup` 在启动及账号会话变化后读取队列，首条展示开始共享一个 3 秒 `performance.now()` 截止时间，后续消息不再等待。专属消息优先于系统公告，公告应等待 direct-message 弹窗流程 settled 后才可出现，避免 modal 重叠。

## 背景模式与主题自适应规则补充

- 桌面端支持“颜色”（默认色彩/渐变）与“图片”两种背景模式，持久化于 SQLite settings 的 `app-theme`。
- 图片模式下支持 App 预置图片与本地自定义图片上传；背景模糊程度支持 0-100 调节并映射为底层高斯模糊滤镜；背景亮度支持 0-100% 调节（`themeStore.backgroundBrightness`），映射为 `--app-bg-brightness` 并作用于 `App.vue` 全屏滤镜。
- 全屏背景层统一挂载在 `App.vue` 最外层容器（`position: fixed; inset: -24px;`），使得整个视口（包含底部 80px 的播放器 PlayerBar）共享底层唯一图片；图片模式下 PlayerBar 与主要页面层级背景保持透明（`background: transparent !important; backdrop-filter: none; box-shadow: none;`），消除割裂的独立色块。
- 图片模式下文字、图标与悬浮颜色根据背景图片自动派生：通过离屏 Canvas 采样整图平均感知亮度（ITU-R BT.709 权重公式）与色彩通道，以阈值 165 区分深色与浅色背景。深色背景派生高级软白文字（`rgba(255, 255, 255, 0.90)`，避免 100% 刺眼死白）与半透明微亮光晕悬浮（`color-mix(in srgb, var(--color-primary) 12%, rgba(255, 255, 255, 0.08))`，壁纸通透呈现，杜绝死板黑块）；浅色背景派生柔和深炭文字（`rgba(28, 33, 44, 0.88)`，避免生硬死黑）与半透明柔和微暗悬浮（`color-mix(in srgb, var(--color-primary) 10%, rgba(0, 0, 0, 0.05))`，避免死白与黑斑）。全部悬浮配合 0.18s 平滑渐变过渡。

## 图片库规则补充

- 图片管理器（`useImageManager`）提供单例状态管理，自定义图片持久化保存到 SQLite settings 的 `custom-background-images`，预置图片与自定义图片按时间倒序合并为统一图片列表。
- 自定义图片上传时由 Electron main 侧（`dialog:select-background-image`、`dialog:select-background-images`）通过统一 `imagePolicies.background` 压缩到最长边 2048px/1.5MiB 的 WebP（GIF 保留动画），再将产物存入应用数据目录下的 `backgrounds/` 并返回本地 `file:///` 绝对路径；文件输入回退也走 `image:import-background`，禁止原始 DataURL 兜底；同时自动通过 `imageManager.addImage(url, name)` / `imageManager.addImages(items)` 注册入库，支持文件选择对话框多选。
- 自定义图片删除支持多选，由 main 侧 `dialog:delete-background-image` 安全校验路径并在磁盘中物理删除（仅限 `backgrounds/` 目录内文件，防路径穿越），预置图片只读受保护不可删除。
- 图片库弹窗组件（`AppImageCenterModal.vue`）以 Modal 形式打开，复用【一起听】同款居中缩放动画（`transform-origin="center"`）、圆角实色卡片（`border-radius: var(--radius-control);`（12px）、820px × 550px 实色防透）与操作条；标题绝对居中，左上角集成“添加图片”与“删除图片（带二次确认 `AppConfirmDialog`）”圆形纯图标按钮（通过原生 `title` 提示），支持单选高亮、双击直接选中确认并返回图片地址。
- 基本设置页背景选项中，原【预置图片】行升级为【图片库】，右侧横向展示最新的 3 张图片（可直接点击切换背景），最右侧配备打开图片库图标按钮（`Images` 图标），选中确认后无缝生效为当前背景。

## 歌词背景与主播放界面设置规则补充

- 主播放界面使用文档全屏，按钮状态随 `fullscreenchange` 同步。进入后提示 F11，F11 退出全屏并保留歌词页。右上角关闭与底部收起共用 `commonStore.hidePlayer()`，等退出全屏再返回主界面；隐藏歌词也退出全屏。
- 主播放界面（`MainPlayer.vue`）在右侧垂直居中位置配备毛玻璃圆形齿轮按钮（`Settings` 图标），随鼠标活动状态（`isMouseActive`）平滑淡入淡出，点击唤起紧凑型歌词设置弹窗（`LyricSettingModal.vue`）。
- `LyricSetting.vue` 按“主播放器 / 桌面歌词 / 底栏歌词”切换。主播放器设置由 `setting/lyric/MainPlayerSettings.vue` 组合歌词样式、通用文字/排版、背景；外层连续展示，`LyricSettingModal.vue` 在 720px `AppModal` 中按“歌词样式 / 通用设置 / 背景”切换，默认打开歌词样式。样式选择器下以手风琴展示当前样式专属参数。字段、文案、适用条件、字体列表、图片库、取色与控件范围只维护一份；复用 `SettingSection`、`LyricSettingRow` 与 `SettingAdjustment`，不得复制表单或保存监听。弹窗无 footer，关闭动画结束前保留内容。
- 主播放器「歌词设置」下方的扳手按钮「解析器」用 `LyricParserModal.vue` 复用 `AppModal`。`lyricStore` 用当前原文尝试酷狗 KRC、网易 YRC、QQ QRC，逐行字段中的逐字文本也参与解析，失败保留现有结果。切歌和重新播放重置到默认并作废旧请求；切换音质、暂停、拖进度保留当前选择。选择随歌词 Store 更新悬浮及底栏歌词，仅存于当次播放内存。
- `src/utils/lyricSettings.ts` 统一 `LyricSetting`、默认值与归一规则。主播放器所有设置沿用 localStorage `pisa-lyric-setting`，通过 `lyricStore.updateSetting(patch)` 立即保存；不是 SQLite `lyric-setting`。旧字段按默认值合并，损坏 JSON 回退默认并报告错误；主播放器设置与应用背景、桌面歌词持久化独立。
- `LyricSetting.style` 固定为 `default / amlyric / typewriter / ink / bounce / spotlight / neon / ocean`，分别为现有普通歌词、AMLyric、打字机逐现、水墨流光、律动弹跳、聚光灯聚焦、流彩星尘霓虹、海浪翻滚；不接入桌面 `particle`。`styles` 独立保存八款参数，`updateStyleSetting` 深合并单款字段、`resetStyleSetting` 仅重置当前款；桌面和主播放器仅共用参数类型/默认值/范围与 `LyricStyleParams.vue` 表单，持久化值互不影响。旧 `useAMLyric` 和顶层颜色/AM 动效仅作为迁移输入，已有用户保留选择和参数，新用户初始选择仍为 AMLyric。
- 字号 12–60px、整体文字透明度 0.01–1、垂直位置 0–1；八款共用字体、加粗、基础阴影、透明度、水平居中及 top/center/bottom 对齐锚点，专属光晕由样式颜色参数控制。默认款独立设置普通/当前行色；AMLyric 独立设置基准色、弹簧、行放大、背景行模糊及隐藏已唱行；悬停时间适用于默认和六款新样式。切换样式保留各自偏好。
- `src/lyricStyles/` 承载播放页样式配置、可换行字形布局、默认样式 V2 软边扫光、收尾像素瓦解特效与六款共享纯 Canvas 绘制。桌面六款通过单行适配复用绘制，保留原相机与窗口时钟；播放页 `CommonLyric` 负责默认和六款的纵向多行列表（`.lyric-container` 具备上下 20px `mask-image` 边缘羽化）、自动跟随、手动滚动恢复和统一跳转命令。`LyricSetting.outroEffect`（默认开启，仅自研歌词与桌面歌词生效）在播完最后一句（逐字取末字结束时间，逐行 LRC 按末句 `startTime + 4s` 估算）且曲末剩余超过 5 秒时，通过 `lyricOutroEffect.ts` / `PlayerOutroLyricLine.vue` 追加「歌名 - 歌手」并在亮相 1.2s 后从左到右剥离瓦解为像素粒子吹散。默认样式逐字模式通过 `PlayerDefaultLyricLine.vue`、`defaultLyricDrawing.ts` 与 `lyricSweepMask.ts` 接入 Accompanist V2 软边遮罩推进（离屏 `scratchCanvas` 执行 `destination-in` `"M"` 宽度渐变遮罩）与 700ms 二次缓出微浮起（同色白默认配置自动降未亮底色透明度至 0.32 保持对比）；当前句 Canvas 保留可访问文字，长句换行保留绝对逐字时序与累计逻辑位置。容器直接定位到目标行，`LyricScrollCascade` 为全部 7 款自研主播放页歌词（默认与 6 款特效）提供移植自 Accompanist v2 的像素空间滚动物理：焦点行按 650ms FastOutSlowIn 曲线领跑（带三次多项式连续 Retargeting），下方待唱行通过 240Hz 耦合弹簧链（`coupling=0.65`）逐行波浪跟随，上方已唱行按距离递减直推并向上耦合挤压传递（带防重叠护栏），手动滚动接管时保持锚点行位置，远距离跳转和减少动效时直接对齐。歌词和滚动共享一个 RAF，暂停后只在弹簧未停稳时继续滚动，隐藏和卸载停帧。
- `CommonLyric` 在严格大于 5 秒的前奏或句间空档插入 `PlayerLyricInterludeDots`，自动跟随定位到点阵行，手动滚动仍按原规则恢复。句间按正在使用的 KRC/YRC 时间轴计算，逐行时间轴只判断前奏。三个圆点复用播放时间逐个渐亮至纯白，整体呼吸，暂停冻结、跳转重算，系统减少动态效果时保留静态亮度进度。
- `CommonLyric` 的跟唱高亮使用颜色和透明度，当前句使用与其他句相同的行容器缩放和垂直内边距。
- 关闭逐字且只有 KRC/YRC 数据时，AM 使用复制的整句歌词回退，不修改原始字级数据；逐字选择作用于主播放器与桌面；底栏默认跟随，也可独立选择优先逐字或逐行显示。
- 播放背景采用 `src/playerBackground/backgroundConfig.ts` 的 version 2 三模式配置，存于 `LyricSetting.background`；通过 `updateBackgroundSetting` 深合并当前模式参数并即时保存，各模式独立保留偏好。旧 flat `backgroundMode=image` 迁移图片与模糊/亮度，`default` 迁移 AML 动态背景并保留流速/帧率/清晰度；新安装和恢复默认选择 Canvas 封面流光。恢复默认只重置全部背景配置。
- 背景设置使用模式选择器与当前模式的单个手风琴，默认收起，图片库与图片选择也在图片参数手风琴内。图片：模糊0–100默认0、亮度0–100默认100、遮罩0–80默认16；AML 动态：速度0–4默认2、帧率30/60/120默认60、清晰度25/50/75/100%默认75、亮度100、遮罩30；Canvas 流光参考 PM 四光场，速度0.5–2默认1，运动幅度/流光强度/亮度/饱和度0–100默认50，色彩跟随封面/柔和/鲜艳，帧率默认30、清晰度默认75%。动态模式暂停继续动画默认关闭；隐藏、最小化和销毁停帧，减少动画显示静态画面。背景取色为 Canvas 色板职责；文字设置取色仍优先已选图片、其次应用背景，不取歌曲封面。

- 歌词设置内的“底栏歌词”Tab 由 `PlayerBarLyricSettings.vue` 管理，`src/store/playerBarLyric.ts` 统一归一与即时保存到 localStorage `pisa-playerbar-lyric-setting`。可控制显示、暂停保留、歌词模式、字体、10–22px 字号、加粗、不透明度与主题/自定义文字及逐字高亮色；默认启用、暂停显示歌手、模式跟随主播放器、16px、不加粗、完全不透明、颜色跟随主题。PlayerBar 独立选择当前歌词行，逐行模式缺 LRC 时按整句显示逐字源，不更改共享歌词数据；固定 28px 单行高度与省略行为保持。关闭歌词仍显示歌手，设置不影响主播放器或桌面。

## 桌面歌词 Canvas 架构与维护规则

- 模块架构与职责分层：
  - `electron/desktopLyric/`：负责 main 进程歌词窗口生命周期管理、SQLite settings repository（`desktop-lyric-setting` version 2 为唯一权威来源）、多屏/跨屏 bounds 校验和最小 IPC。
  - `web/desktopLyric/`：负责高 DPI Canvas 纯绘制、词级正弦缩放（1 -> 1.14 -> 1）、行平滑过渡（240ms ease-out cubic）及物理时间驱动的时钟平滑（drift < 120ms 吸收，大跳转 snap）。桌面歌词 8 款样式（`default` + 7 款特效）统一接入 `interludeDots.ts` 间奏灯（圆点直径约字号 1/3、距歌词垂直间距 12px）：超过 5 秒前奏/句间（逐行仅前奏）直接切至下一句未唱态并在其顶部开头绘制 3 点呼吸间奏灯，结束后隐藏；同步支持 `outro` 收尾像素粒子吹散。不访问 Node/Electron API。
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

## 封面 URL 与尺寸规则补充

- main/renderer 共用 `src/utils/songCoverUrl.ts` 纯规则；KG 持久化保留原始 `{size}` 模板，旧 KG CDN 固定尺寸路径仅在请求时兼容，不批量改写历史数据。未知域名 URL 保持原样。
- 请求尺寸统一使用实际像素：歌曲行、队列、底栏 240；卡片与弹窗 480；详情 720；大播放器和下载优先 1024。WY 通过 query `param=<size>y<size>` 设置，保留其他参数；旧 `coverSize` 仅作兼容读取，不新增协议。
- 大播放器与下载使用 1024→720→480→240 候选降档并去重；本地内嵌封面和默认资源保留原链路。下载封面有独立超时，nativeImage 解码校验后统一 PNG，封面失败不阻断音频。


## 下载设置与歌词资产规则补充

- `src/utils/downloadSettings.ts` 统一 main/renderer 下载策略。外置歌词 `downloadLyricsMode` 为 `off/word/line/all`，新用户默认关闭；旧 `saveDownloadLyricsFile=true/false` 分别迁移为逐行/关闭。保留四项 PC 命名规则与扫描、缓存、下载目录设置。
- `embedDownloadTags/embedDownloadCover/embedDownloadLyrics` 独立控制普通歌曲标签、封面和内嵌歌词，关闭即跳过该类写入，保留音频原有资产；`audioMetadataWriter.ts` 独立于普通标签开关向 MP3（ID3 `TXXX`）、FLAC（Vorbis `pm-info`）与 M4A/AAC/MP4（`----:cn.partialy.pm:pm-info`）写入与手机端对齐的 `pm-info`（`<source>:<songId>`），不再写入标准 `comment` 备注，修复时缺失歌词支持联网拉取补缺并保留既有标签与历史自定义字段。
- `electron/download/downloadLyrics.ts` 按实际语法识别 KG KRC / WY YRC / LRC，复用 `LyricParser` 转标准逐行 LRC供内嵌。外置逐字缺失回退 LRC，全部模式保存实际可用逐字版本及逐行版本，不用 `.lrc` 冒充逐字格式。
- 歌词 sidecar 使用音频最终 basename 与真实扩展名，排除已有音频/歌词命名冲突，独占创建避免覆盖；下载缓存使用 taskId 隔离并发。sidecar 失败记录可选资产警告，不影响已落盘音频成功状态。
- 多歌词路径放在下载记录 `payload.downloadLyricPaths`，兼容旧 `lyricPath`，不新增数据库列；从列表移除不删文件，安全文件服务只清理记录中与音频同目录同 basename 且未被其他音频引用的 `.lrc/.krc/.yrc`（旧 `lyricPath` 与多路径字段均参与引用保护）。任务取消、删除与修复统一遵循上文持久下载及安全文件服务规则。
- MP3 自定义 UTF-16 帧各字符串补 BOM；普通标签库重写歌词帧时，关闭歌词写入须恢复原 USLT，FLAC/M4A 同样不得删除既有歌词。

## 设置页分组与调整控件

- 设置页保留 basic/local/sync/lyric/shortcut/advance/about/announcements 八个 Tab；字段型页面使用 `src/components/setting/SettingSection.vue` 分组卡片，标题、说明与操作槽统一管理。关于、公告继续使用内容布局。
- `settingLayout.scss` 由各设置组件在 scoped 样式内引用，统一设置行、文字层级、间距与换行；本地设置分曲库、缓存、下载三组，目录与快捷键绑定保持单列。
- 基本/歌词背景模糊度与亮度共用 `SettingAdjustment.vue`：圆形加减按钮固定 28px，轨道可伸缩，百分比固定 44px；窄内容区整组换行，不压缩按钮。不在组件中添加主题模式分支。


## PC 形态与弹窗壳层

- 收藏爱心状态统一为未收藏 `--text-secondary`、已收藏 `#ff5d6c`，不能继承按钮悬停或正在播放的主题蓝色；列表、队列、推荐、底栏、大播放器和详情/右键入口遵循同一规则，收藏行为保持原逻辑。
- 顶栏搜索由 search-shell 统一承载 200→300px 宽度过渡，输入框与 `search/SearchHistoryPopover.vue` 始终同宽。历史卡片常驻以保留保存/建议逻辑，ResizeObserver 测自然高度（最高500px），展开/收起和内容变化使用300ms高度/透明度过渡，关闭时禁用点击与焦点；保留鼠标进入历史卡片的失焦保护。
- 播放队列搜索区域置于虚拟列表外部的独立收放区，用300ms高度/位移/透明度过渡向下滑出、向上收回，列表沿用ResizeObserver随剩余高度更新，不改变筛选与定位逻辑；减少动态效果时直接切换。

- 搜索历史与播放队列侧栏统一使用 `--surface-solid` 不透明表面，按亮/暗主题分别适配，不混入壁纸或品牌主色；队列文字/图标/搜索采用语义化文字色，禁止硬编码浅色文字及 light 类分支。多选本体及变形装饰层均不绘制外边框，避免出现黑色描边过渡。App 推广分享将版本置于名称下方，服务端描述与文案居中；不显示成功态“当前身份已校验”，失败/过期提示与复制权限限制保留。

- MainLayout 的 right-content 使用纵向 flex，顶栏不收缩，content 通过 flex: 1 / min-height: 0 填满余下高度，禁止继续写死扣减 80px 顶栏高度（实际由 --header-height 决定）。主内容区统一保留顶部和左右内距，底部 padding 为 0，使首页、搜索、歌单与列表滚动视口贴齐播放器上沿；播放器固定 80px 的占位保留，禁止通过让列表被播放器遮挡消除间距。歌单及推荐列表不再追加纯留白的底部 padding，加载/无更多状态、分页和滚动触底行为保留。

- 未特别说明时，操作按钮默认采用“左侧图标 + 文案”，文字按钮保持药丸形态；后续新增或修改按钮必须遵循。本轮已覆盖详情（含接收分享）、通用确认、批量操作及其涉及页面；其他历史页面不在本轮全量翻修。头像、窗口圆形图标按钮、纯图标专用控件、Tab/分段导航保留专用形态；批量操作组按下述悬停展开规则作为明确例外。

- 普通容器、菜单、输入框、普通歌曲封面使用 `--radius-control`（12px），文字操作按钮使用 `--radius-pill`（999px）。Naive UI 在 `naiveThemeAdapter.ts` 统一 common/Menu 与 Button 各尺寸；普通输入框禁止 `round` 覆盖，头像、圆形图标按钮、开关、滑块、唱片、Tab/分段导航、轨道/滚动条、微型状态/来源徽标保留专用形态。
- 一起听、下载歌曲、添加到歌单、定时关闭、均衡器复用 `src/components/common/AppModal.vue`；系统账号登录继续用动态 `$modal.create`，与声明式弹窗共用 `src/utils/appModal.ts` 的 card props/图标标题和 `src/styles/appModal.css` 壳层。不得嵌套第二层 Modal 或丢失动态实例 `destroy/onAfterLeave`（邀请登录后续接依赖）。
- 统一左图标标题、右关闭、24px 横向内距、底部右对齐药丸操作、居中缩放与 Naive 默认遮罩/焦点管理。下载和添加歌单在提交期间禁止遮罩、Esc、右上关闭及取消；业务校验、尺寸与内部表单布局继续由所属组件控制。登录表单保留密码/验证码/注册分段，品牌精简为壳层标题与同步说明。
- 下载弹窗复用 `MusicQualityPicker.vue`，长音质列表限制在视口高度内并独立滚动，外层表单保持可操作。

- 通用弹窗统一复用 `common/AppModal.vue`：图标标题、12px 外壳、标准内距、底部药丸按钮与焦点/遮罩动画；业务通过默认内容、`header`、`footer` 插槽实现自定义 UI，不复制 Teleport/遮罩/关闭按钮。共享 `appModalProps.internalAppear=true`，确保 JS 动态创建且初始 show=true 的确认框同样播放首次居中缩放与遮罩淡入动画，不能只依赖后续 show 切换。可独立设置关闭按钮、遮罩与 ESC，忙碌流程用 `closeDisabled` 禁止交互关闭。
- 通用提示/确认使用 `common/AppDialog.vue`（`options` + 内容/底部插槽）；命令式 `window.$dialog` 由 `utils/appDialog.ts` 和 App 常驻 `AppDialogHost` 统一承载，支持异步操作、返回 false 保留弹窗、destroy 与 onAfterLeave。收藏/图片库旧 `AppConfirmDialog.open()` Promise API 仅作兼容适配；`DialogWrapper` 也只包装共享壳层。分享与退出确认复用同一 AppModal，后续不得新增独立确认框样式。
- 音效 DSP V2 使用共享 AppModal（660px），顶部总开关、A/B 原声比较、预设和实际接入状态；内容按基础 PEQ / 高低通与音色 / 空间声场 / 环境混响 / 输出保护分组，窄窗口频段区域横向滚动、模块纵向滚动，重置与关闭置于标准底部操作区。不得复制弹窗边框、阴影、标题或主题分支。
- 新建歌单也接入 `AppModal`，添加歌单内继续新建时由 Naive 管理嵌套焦点栈；歌单 Select 菜单挂载 body，避免内部滚动区裁切。
- 离散 message/dialog/modal API 的 ConfigProvider 使用 `theme/discreteTheme.ts` 共享响应式配置，由 App setup 的 watchEffect 同步主题/overrides；不得在模块初始化时调用 Pinia Store。Tabs 保留 3px 专用圆角；所有复选框统一圆形（主题适配器 Checkbox borderRadius 为 50%，自定义复选框同样遵循），保留勾选、半选与禁用语义，不继承 common 12px。

- 一起听未入房面板的“自定义房间号/最大人数”并列一行；创建/加入Tab底部均以“创建房间/加入房间、关闭”排序，关闭由 Lobby emit close→Entry showPanel=false，仅收起弹窗，不退出房间、不修改房间状态。


## 账号歌单与收藏数据层（schema 9）

- `electron/database/accountLibrarySchema.ts` 将旧收藏/歌单/曲目一次性复制到空账号未关联区，保留历史表用于回溯；运行权威改为 `account_library_items` / `account_playlist_tracks`，不能再直接写旧表。账号复合主键允许不同账号收藏同歌或缓存相同远端歌单 ID。
- `AppDatabase.accountLibrary({accountId, deviceIdentity})` 创建捕获 main 可信身份的 Repository，所有 list/pending/remove/import 都限制该账号。旧 AppDatabase API 固定适配未关联区，不根据当前登录态猜归属；运行 IPC/sync 统一从 `electron/account/accountLibraryContext.ts` 捕获 main 当前账号、长期设备身份及公开 identityRevision；禁止 renderer 指定账号或回到旧全库 seed。
- `accountLibraryRepository.ts` 统一收藏关系、自建歌单 create/update/bulkAdd/bulkRemove/delete、数量/自动封面/outbox 同事务。通知与同步调度只能在成功返回后执行；远端 apply 使用 fromSync，排序单独传入 `sortOrder` 与权威 `serverVersion`，不得自行生成服务端版本。
- 曲目重复添加不改变元信息、排序或自动封面，返回 added/existing；排序为 COALESCE(sort_order,fallback_order) → server_version → track_key。历史 fallback 为旧自增 ID；扩展缺省保留，null 显式清除。在线自动封面只检查最后一首实际新增歌曲：仅其为有有效远程图的非 LOCAL 歌曲时更新；最后新增为 LOCAL/无图则保留原封面，不能向前寻找，清空 coverResource/coverPreset；KG 模板原样保留。
- `localTrackIdentityRepository.ts` 为原本机歌曲键维护长期 UUID 映射，与扫描记录删除无级联关系；不修改播放 ID、不按歌名时长猜匹配。双向查询与显式 associateLocalKey 供移动文件后确认关联；下行 resolveIncomingTrack 在原设备映射回原键，异机仍为不可播放占位。`electron/localLibrary/localTrackAccess.ts` 只按 main 索引/下载记录与显式别名恢复可读文件，不把远端 ID 当路径；缺文件不删除关系/映射。
- `importUnassociated()` 只能在用户明确确认后调用；保留未关联原件、收藏去重且保留关系时间、自建歌单创建新 UUID 账号副本。未关联 pending 不随导入搬移或上传，其他账号 pending 永远不清除。
- `syncService` / 收藏歌单 IPC / 托盘 / preload / renderer 已接 schema 9 账号范围；运行验收仍由用户进行。关系与 outbox 在 Repository 同事务提交，IPC 只在提交后通知与调度，不再事务外 record* 重复入队。`sync/syncPayload.ts` 为出站最终白名单，禁止发送原始 TrackSnapshot。

- LOCAL新增显式 `durationMs`（非负有限毫秒）；不从历史 `duration` 数值大小猜单位。出站有可信durationMs则使用，无则duration=0并省略durationMs；本地扫描/index 的秒显式 ×1000，可信下载 metadata 仅复用明确 durationMs，未知不猜。renderer LOCAL 优先 durationMs 转为 Song 毫秒；在线 duration 保持原契约。

- LOCAL收藏仅保留本机/当前账号关系，新增、删除和未关联导入均不产生favorite_song outbox或创建同步UUID；LOCAL跨端只允许playlist_track。安全源字段的私有位置检查与公共HTTPS封面尺寸参数规则须与Server同步policy一致，不合规封面置空，禁止先泄露再依赖服务端400。


## 账号范围、公开身份与导入接入

- `ProfileView.vue` 和 `EditProfileView.vue` 展示并编辑本人的性别、生日和个性签名，经现有账号 IPC 保存，清空传 `null`。封禁响应按到期时间区分临时和永久状态，启动聚合发现封禁时清除会话并提示；H5 身份维持脱敏字段白名单。见[账号契约](../agents/CROSS_MODULE.md#账号权益与同步)。

- `electron/account/accountIdentity.ts` 的 identityRevision 在 main 会话保存/清除时递增；账号异步登录/刷新/资料提交校验请求世代，过期响应不能覆盖新账号。JWT 仅保留于 main raw AccountSession，`account:*` IPC 返回 PublicAccountSession（公开用户/过期时间/identityRevision）；renderer 不再持有 token，一起听按公开世代重连。
- `settings:get/set/delete` 在 `ipc/publicSettingsPolicy.ts` 拒绝 account/sync/auth/credential/token/secret/main/private、设备身份、Cookie 和发现私有前缀（含账号分区）。普通 app-theme/local-setting/audioState 等设置继续使用原 API。新增 main 私有设置须纳入保留命名空间，禁止通用设置伪造会话或游标。
- `sync-state:<accountId>` 独立保存 seed/cursor/error/time；启动、切号和退出不搬移/删除其他账号 pending。seed 仅枚举捕获账号，保留已有 pending 删除/更新；空账号不联网。完整 protocol2 快照结束后才对账，pending/删除/快照均使用同一 LOCAL 逻辑 key；ACK 只删该账号本次 opId，push.version 不推进 pull，skipped 强制权威快照。
- 所有收藏/歌单 IPC 捕获同一 main Repository；renderer 世代只是过期请求保护，不是权限。远端 KG/WY 缓存刷新携带开始时的 identityRevision，main 拒绝切号后的迟到写入；收藏/歌单 store 即时清空当前视图与歌单曲目缓存，晚响应不写回旧账号结果。队列和本地物理库不随账号切换清空。
- 新 typed API：`getLibraryIdentity` / `onAccountIdentityChanged`、`createUserPlaylistWithTracks`、`updateUserPlaylist`、`removeUserPlaylist`、`bulkAddUserPlaylistTracks`、`bulkRemoveUserPlaylistTracks`、`resolveLocalTracks`。create-with-tracks 与 bulk 回执基于 Repository 实际 added/existing/removed，后续 P3/P4 编辑/转换复用，不搭平行存储。
- 设置 → 同步账号提供手动“查看并导入”，通过 `previewUnassociatedLibrary` 查询当前账号名称与未关联收藏/歌单数量；AppModal 明确确认后才调用 `importUnassociatedLibrary`。main 的一次性确认 ID 绑定身份世代、5 分钟过期，成功消费；取消不修改数据、不自动 seed，重复导入歌单会新建副本并明确告知，提交期间禁止重复/关闭。App 全局在首次登录当前账号且有未关联数据时复用同一可取消确认，main 的 account-library-import-prompt:<accountId> 记已提示；不会每次登录循环强制。手动入口随时保留。
- LOCAL 只允许 playlist_track 跨端；LOCAL 收藏仅本机账号关系。`songAvailability.ts`、统一 playbackCommands、audio 内部续播/队列入口和 main 取链共同阻止异机/文件缺失占位，批量过滤不可用项；一起听/下载继续拒绝 LOCAL。下行关系删除仅删账号关系，不删索引或物理文件；受管文件移动/关联 UI 属后续阶段。
- P1 账号范围、P3 编辑封面与 P4 转存已接入源码；Server 资源生命周期与真实跨设备行为仍需用户验收。必要检查仅 TypeScript/vue-tsc 与 diff，不把静态检查视为 App、UI、接口、测试或迁移验证。


## PC 统一批量操作

- `useBatchToolbarMorph` 统一多选入口与批量组的背景变形：点击先捕获带 `data-batch-trigger` 按钮的位置/颜色，组就绪后以约 380ms 过渡到实际组宽，后段淡入内容；退出反向收缩。仅背景伸缩，图标文字不拉伸；窗口边界按真实目标位置偏移，准备全集阶段保留取消入口。切 Tab/路由、重复触发及卸载清理临时动画，减少动态效果时直接切换。退出时同步保留旧组快照，DOM 更新完成后读取恢复的多选按钮，禁止在同步监听器内直接等待一次 nextTick 后测量，避免按钮尚未恢复而漏动画。同区播放全部按钮标记 `data-batch-play-all`，进入多选时从右向左收至左边缘，退出时从左向右展开，复用同一动画代次与清理流程，固定文字/图标尺寸，仅伸缩裁切容器。
- `batch/BatchSegmentedActions.vue` 为共享连续分段条，两端药丸、内部图标分段；默认仅图标，悬停或键盘聚焦时只展开当前项文案，移出收起；文字实际宽度、间距及透明度统一 300ms 过渡，保留减少动态效果设置。所有项有 title/aria-label，已选总数显示在组外；业务按钮组不再另起风格。多选入口默认使用与批量组一致的 `--surface-card` 底色且无边框，不能恢复 secondary 灰底或描边。外部工具栏按钮、取消加载按钮与批量组外框共享 `--batch-control-height: 36px`（`styles/batchToolbar.css`），外框高度包含边框，组内按钮填满内容区，不在 36px 外叠加边框造成切换跳动。多选和播放全部的端帽圆角固定为高度的一半，不参与 transition；播放全部缩至小于自身高度时使用外层裁切，内层药丸保持最小直径，避免宽度动画把圆角压扁。
- 在线歌单详情播放全部右侧直接显示编辑图标 + 多选，收藏/取消收藏收进更多；收藏单曲/歌单的多选在播放全部右侧（歌单无播放全部）；本地/下载四 Tab 多选在原工具栏。进入后隐藏原操作按钮并在同位置显示批量组，搜索保留。`SongList` 用 `batchExternal`、`batchToolbarTarget` 与 `enterBatch/exitBatch` 暴露外置入口，在线完整加载期间也进入准备状态并允许取消；其他未点名页面保留原能力与内部入口。
- 在线歌单批量组：全选、反选、收藏、下载、添加到、退出；收藏单曲：全选、反选、移除、下载、添加到、退出；收藏歌单：全选、反选、移除、退出，不新增整歌单下载/添加；自建歌单详情保留原批量能力。
- 本地歌曲/下载歌曲普通组：播放全部、刷新、多选；批量组：刷新、全选、反选、移除、添加到、退出。正在下载/下载记录普通组：刷新、多选；批量组：刷新、全选、反选、移除、退出；暂停/继续/重试等仍保留行内入口，不显示顶部全部暂停/继续/清除全部。
- 全选/反选只影响当前搜索结果，保留筛选外选择并显示总数；刷新剔除已不存在的选择，切换 Tab 或退出清空。收藏、下载、添加完成后保持多选；移除只剔除已移除项。下载移除继续默认只记录、物理删除二次确认，占用/共享/处理中的目标按现有安全规则报告，不强制取消任务。
- 批量“添加到”调用 `AddToPlaylistDialog.openMany(songs, { includeQueue: true })`，统一列出当前播放队列、自建歌单、新建歌单，创建后继续添加。旧单曲入口仍可只提供歌单。重复按 source:id 跳过，反馈实际添加/已存在结果；队列始终经统一播放命令 `appendUniqueToPlaylist`，可用性解析完成后读取最新队列同步去重追加，返回真实 added/existing/unavailable，不替换、不自动播放，一起听时禁用队列目标并说明原因。
- 下载列表后台更新与手动刷新状态分离：1.5 秒静默更新进度，不切换刷新按钮 loading；同一刷新请求复用 pending promise，避免并行请求。仅用户刷新展示 loading，切 Tab 清空多选状态。

- `useBatchSelection` 使用 `source:id` 稳定身份，Ctrl/Shift 选择、右键保留已选、全选/反选仅影响当前筛选全集，筛选外选择保留。`SongList` 的虚拟行 key 同时包含来源和 ID，不能只用 id 混淆不同音源。
- 在线歌单进入批量模式前，`prepareBatch` 必须经严格全集 loader 核验，支持取消加载，不以当前滚动已加载页冒充完整结果；收藏/本地完整列表直接复用。操作开始冻结目标快照，`BatchActionCoordinator` 分别计成功、跳过、失败和未执行；停止只影响后续项，不回滚已提交项，账号变化停止后续并清除旧界面状态。
- `BatchActionBar/BatchActionMenu` 复用明确幂等收藏/取消、持久下载入队、`AddToPlaylistDialog.openMany` 单事务添加及统一播放命令追加队列；不循环 toggle，不替换队列或自动播放。一起听中禁用仅追加队列，自建歌单移除曲目和删除歌单均单独确认，不删除音频。
- `BatchDownloadPlanner` 跳过 LOCAL、不可播、不支持和重复项；KG/WY/KW 各自选择当前账号可用音质，超过 100 首需明确确认。全部入队只调用持久 `enqueueDownloads`，大批次按接口上限分批并汇总未执行项，不创建第二下载执行器；重新下载必须用户勾选，默认复用已存在任务/完成实体，原文件不覆盖。
- 收藏歌单和自建歌单管理沿同一稳定选择规则；删除/取消收藏冻结确认前目标并校验账号世代，报告真实部分成功和取消结果。多曲添加歌单支持在选择器内新建目标，返回实际新增/重复数量。

## 自建歌单编辑与封面上传

- `mine/PlaylistEditDialog.vue` 统一新建与编辑外壳，`CreatePlaylistDialog` 保留 open/created 接口供添加歌单流程复用；标题、描述和最多 3 个标签保持，修改未保存关闭需确认。我的歌单与自建详情提供编辑/二次确认删除，成功后刷新索引和详情；删除仅移除关系，不删音频。
- `playlist-cover:*` typed IPC 走 API/store，再由 main `playlistCover/coverUploadManager.ts` 组合 Repository create/update 和本机私有状态事务；renderer 只能提供受管 assetId、表单和 identityRevision，不能指定账号、磁盘路径或 JWT。列表返回仅附加本机 preview/status，不持久化到歌单公共 payload 或 sync。
- `coverAssets.ts` 通过系统选择器收 JPG/PNG/WebP，校验扩展名、魔数、32MiB 原图和解码像素上限；main 复用 `imagePolicies.playlist` 重编码为最大 1024px/500KiB JPEG 去附带元数据，存 `covers/playlists/<UUID>.jpg`。renderer 获得受管 ID 与预览 Data URL，不读磁盘。取消草稿不创建上传任务，不删除共享/原图。
- 私有 `main/private/playlist-cover-assets` 与 `main/private/playlist-cover-jobs` 保存账号归属、playlistId、editGeneration、expectedLocalCover、assetId、编辑时间与有界重试检查点；不存上传 token/key/JWT，不新增 schema。未关联歌单保留本机图，不自动搬给登录账号。用户明确确认导入时，在导入事务内为新歌单复制私有封面引用、独立账号/歌单/上传代次，并显式授权新账号读取共享受管副本；源 guest 原件及其引用保留，不直接删除共享图片。重启、身份变化及每分钟网络恢复检查只恢复当前账号，最多 3 次自动尝试后需用户重试，不热循环。
- `coverClient.ts` 沿用 requestSystem/unwrapResponse 与 main 捕获会话，请求 token→七牛实际直传→complete，核对 userId/playlistId/editGeneration/uploadId 与真实回执；401 保留失败项及会话，不调用失败会清会话的刷新入口、不降游客。每个 await 后检查身份/封面代次，停机停止回写。
- uploadId/上传已完成/ready DTO 分别持久化；上传后未 complete 可幂等续 complete，ready 但引用未落库可重试短事务。引用更新与 outbox、本机状态原子提交；尚未引用的迟到上传留 Server 七天生命周期回收，不复活被替换/自动封面/删除的状态。已上传资源同步400时，编辑弹窗可用本机副本显式解绑重传（生成新 outbox）或恢复默认。
- 上传引用的 outbox 沿用该封面代次最近真实用户编辑时钟（含同机后续改名/曲目修改），不能使用上传完成时刻压过他端编辑；Repository 原子维护 row/outbox/私有 editedAt，同设备远端回声不推进该时钟。每次明确本机图/默认/预设切换都生成或取消私有代次，资源/预设互斥清 null；本机图在公共歌单中 cover 为空，私有 fallback 不被同设备空 cover 回声/快照抹掉。实际应用其他设备更新时对照 deviceId/clientUpdatedAt 与本机编辑时间，较新明确恢复默认即使同为空 cover 也撤销旧上传；公共封面指纹变化同样阻止晚引用。
- `playlist/playlistCover.ts` 解析 PM 相同逻辑预设 local_chill/focus/gaming/jazz/pop/workout（PC 使用自身矢量资源），普通自建歌单 KG 模板也按调用尺寸解析；卡片 480、详情 720，远程图加载失败回退本机副本。最后一首实际新增歌曲的自动封面规则始终生效，重复项不参与，LOCAL/无图保留原图；有有效远程图则清资源/预设使旧上传指纹失配。


## PC 下载管理四分区 UI（P5c）

- `MineLocalSongsPanel.vue` 与 `MineDownloadPanel.vue`（合并自原 `localDownload.vue`）分别承载本地歌曲与已下载歌曲/正在下载/下载记录；任务列表只读 typed main 快照，未完成与全部历史分别展示，不再通过旧负数 records id 操作文件。轮询按面板挂载引用计数串行执行、卸载停止，错误保留可重试提示。
- `components/download/DownloadTaskList.vue` 负责九种中文状态、字节/速度/进度与单条操作；勾选按 taskId，搜索不丢筛选外选择。全部暂停/继续和清除全部覆盖 main 全集，与搜索过滤无关；PROCESSING 禁止中断。
- 暂停任务的“更换目录（从零开始）”只传 taskId 调用 main `selectDownloadTaskDirectory` 系统选择器；取消返回 null 不报成功或失败。选定后保持暂停并明确提示零起点，其他入队配置不变，再由用户继续下载。
- `DownloadRecordDetail.vue` 仅传 fileId/taskId 查询真实详情、定位/打开可信目录及修复；可信时长来自 file.durationMs，不推断历史未知时长；字段有效才展示并支持复制，修复失败保留错误提示。
- `DownloadDeleteConfirm.vue` 统一 AppModal，先 main preview 冻结范围，默认仅记录，勾选物理删除再二次明确确认。执行消费 previewId，分别展示 recordsRemoved/filesDeleted/sharedSkipped/occupied/failed/notExecuted；扫描歌曲经可信索引 lookup 的旧 store 入口，保留失败与占用/共享记录并可重新确认重试，不传任意路径给系统执行。
- 本地/下载 SongList 传完整歌曲源和 search-key，使用 local/download batch-context 与独立 key 隔离选择；行播放保留 append 行为，批量移除不受后续筛选变化影响。
- `settingStore.local.downloadConcurrency` 默认 2，持久化归一为 1–5 整数；LocalSetting 歌曲下载组可调整，并由 main 在后续排队调度读取。目录/四种命名/标签/封面/内嵌歌词及 off/word/line/all 外置歌词仍保留，文件配置只影响新入队任务。
- 本阶段只做类型、编译与静态审查；没有启动 App、调用真实接口/下载、执行迁移或完整测试，不把静态通过视为运行验收。

## 多音源、云盘下载与权限对齐补充（Stage 1.2–3）

- **用户级下载权限与热刷新**：`bootstrap.userPermissions.downloadEnabled`（SQLite `desktop-bootstrap-cache` v11+，默认值 `true`）控制账号级下载开关；账号切换（登录/退出/刷新）调用 `GET /api/config/user-permissions` 轻刷权限，顶栏刷新仅在 `/`、`/playlist`、`/cloud` 触发 `POST /api/config/desktop-startup` 全量热刷新并通过 `system:runtime-config-changed` 同步 `runtimeConfig`、`sidebarMenu` 与启动弹窗门控（旧 Server 返回 404 时由 `systemClient` 按默认全放行回退）。main 侧 `downloadService.ts` 在入队/恢复/执行阶段同步门控，`BatchActionBar`、`ContextMenu`、`MediaDetailDialog`、`PlayerBar`、`ControlPanel`、`DownloadSongDialog` 与 `BatchDownloadDialog` 统一受 `runtimeConfig.downloadEnabled` 约束。
- **边角对齐**：自建歌单标题与描述上限统一为 `50 / 500`（标签保持 PC 独有最多 3 个）；`syncService.ts` 与 `coverUploadManager.ts` 支持推送 400 失效 `coverResource` 查检恢复（有完整本地资产则解绑重排队重传，否则降级默认封面，最多 2 轮）；`HomeAnnouncementDetailModal.vue` 对 `!automatic` 弹窗恢复右上角关闭、遮罩/Esc 关闭与 `@update:show`；`fetchLocalLyrics` 支持读取音频同目录 `.krc / .yrc / .lrc / .txt` 侧车（最大 2MiB），云盘与本地纯文本歌词统一走 `LyricParser.parsePlainText(..., 5000)` 兜底。
- **多音源能力矩阵与动态音质**：共享纯规则模块 `src/musicQuality/musicSourceRuntime.ts` 本地内置 14 个来源的固有能力表，不再根据后端 `capabilities` 限制搜索、播放、歌词、收藏、歌单、歌单分享、QQ 登录等非下载能力，后端仅控制**启用**、**试运行**与**下载**；`musicQualityPolicy.ts` 取消静态 VIP 阶梯默认限档，优先消费 `bootstrap.musicSources.qualities` 并过滤 `apple` 与 `preview` 下载，新增 `getDownloadQualityCandidates` 按同档/降档候选回退并校验 WY `br`/`level` 与 KW `quality` 不静默升档。`PlayListDetailLayout.vue` 与 `MediaDetailDialog.vue` 按 `canMusicSource(..., "share")` 控制歌单分享入口（覆盖 10 个支持在线歌单详情的音源，排除 `local`/`fivesing`/`joox`）。
- **music-service 路由与协议**：`electron/music/musicServiceClient.ts` 接入酷我 `W`（旧接口 2×10 合并翻页至 20 条/页）与 `WN`（`music-service`），两个搜索入口分别请求，播放与下载统一走 WN（`exhigh` 自动映射 `high`）；千千空页向后探查最多 2 页，5sing 3 并发 3.5 秒预算补拉创作者头像封面，咪咕仅持久化/同步 `MIGU_EXTRA_KEYS` 6 个合法字段，搜索分页统一为 20 条/页。
- **下载、播放缓存与 B 站兼容**：`electron/download/downloadUrlResolver.ts` 独立负责 `cloud`（即时取链，`cloud:default`）、KG/WY/KW 与可下载试运行音源下载取链（与 `PlayUrlGetter` / `MediaCache` 隔离）；`main.ts` 在 `session.defaultSession.webRequest.onBeforeSendHeaders`、且 `mediaCacheManager.ts` 与 `downloadTransfer.ts` 均对 `*.bilivideo.{com,cn,net}` 自动注入 `Referer: https://www.bilibili.com/`；`audioPlaybackPolicy.ts` 为 `.m4s` 及无后缀流媒体提供 Howler format hint；`audioMetadataWriter.ts` 对 `.m4a/.mp4/.aac`（如 B 站 DASH fMP4）写入前后备份并在 `parseFile` 校验失败时无损回滚降级为侧车。
- **媒体缓存键与安全边界**：`cacheKey.ts` 保留 `songId` 原始大小写（区分 B 站 `BV...|cid`）并为酷我/试运行音源混入路由与 `serviceBaseUrl` 指纹；`canShareSong` 与 `listenTogetherSong.ts` 严格限制仅 `LISTEN_TOGETHER_ALLOWED_SOURCES`（`kg/qq/wy/kw/cloud`）可进入一起听；`search.vue` 改用短标签 + `trialLabel` 的紧凑 `n-select` 音源下拉框（全局音源显示统一使用短标签，不展示平台中文全称），所有新试运行源严格按能力矩阵裁剪播放/选档/下载/收藏/加歌单/分享入口。
- **意见反馈双向闭环（2026-11-29 重构）**：`systemClient.ts` 的 `submitFeedback` 改走 `POST /api/feedback/v2` 并强制账号 `Authorization`；记录查询 `system:list-feedback` / `system:get-feedback-detail` 仅用账号 JWT（401 刷新一次账号 Token 后重试，`normalizeFeedbackItem` 同时归一化 `replyImages` 绝对地址）。新增 `system:get-feedback-form`（配置下发）、`system:mark-feedback-replies-read`（`{ ids: [id] }`）与 `system:take-unread-feedback-replies`（快照 peek/consume，账号切换和写回失效，必要时分页查询）。
- **反馈未读提醒**：启动聚合 `unreadFeedbackReplies` 写入 `src/store/feedbackUnread.ts`（唯一状态源）；`AppFeedbackReplyPopup.vue` 在专属消息之后、公告之前汇总弹一次（同账号会话只出示一次；弹窗、关闭、查看列表均不标读，下一次启动仅提示仍未读回复）。顶栏在 `HeaderGridMenuEntry` 与 `SleepTimerEntry` 之间按 `total > 0` 条件渲染 `FeedbackUnreadEntry.vue`，无未读完全不渲染。
- **反馈记录页**：`AboutFeedbackHistoryDialog.vue` 由 `useFeedbackHistoryDialog` 统一挂载在 `App.vue`，状态三态（进行中 / 已回复 / 已关闭），详情展示备注、回复文字与回复图片；详情实际打开后仅提交该 ID，确认后更新列表、详情及红点，marked=0 查询详情核实，失败保留未读可重试。
- **三方账号校验与 24h 自动刷新**：`cookieService.ts` 对 KG（502/无效状态）与 WY（`/user/account` `code=301/401` 或空 `userId`）区分 `valid / expired / unchecked`（过期与断网均不删 Cookie）；手动 KG 刷新强制执行 `/login/token`，WY 刷新调用 `/login/refresh` 并仅合并响应 `data.cookie` 中的 `MUSIC_U`；新增 24 小时自动刷新开关与尝试时间/结果持久化（`cookie-auto-refresh-state`），`main.ts` 显窗后执行到点自动刷新，`AllAccount.vue` 与 `MineAccountCards.vue` 展示失效标签、单源刷新与自动刷新状态栏。
- **内嵌网页错误覆盖页与原位重试**：`WebPage.vue` 与 `Discover.vue` 统一接入 `src/utils/webViewError.ts` 与 `src/components/common/WebViewErrorOverlay.vue`（严格使用主题语义变量）；网络、HTTP >= 400 或 20s 超时故障时保留 `<webview>` 挂载并以覆盖页遮罩展示原因，重试期间维持覆盖页可见并原位导航/重载，直至 `did-finish-load` 成功（过滤 `pendingAttemptFailed` 避免 Chromium 错误页闪回）再平滑显露内容。

## 评论富媒体（2026-11-30）

- `electron/music/songComments.ts` 负责 KG/WY/QQ 签名读请求，`songCommentMappers.ts` 映射稳定作者与回复目标 ID、昵称和富媒体。QQ 歌曲数字 ID 缺失时通过 `music:qq-comment-id` 按 MID 精确补齐。点击「共 X 条回复」后按主评论 ID 分页加载，按回复 ID 去重，依据 `has_more` 结束。楼层加载记录 `comment_replies` 网络诊断。WY 版本 Cookie 复用现有临时签名通道，字段见[评论契约](../agents/CROSS_MODULE.md#歌曲评论契约)。
- `SongCommentsDrawer.vue` / `SongCommentItem.vue` / `CommentMediaImage.vue` 统一走 `src/utils/commentFormatter.ts`：顶部歌曲卡片在滚动后使顶栏淡显迷你封面歌名；楼中楼采用柔和半透明圆角卡片、22px 头像与 `楼主` 徽章；作者 ID 控制 `楼主` 徽章，只有回复目标的用户 ID 或评论 ID 匹配楼主时才省略称呼；其余按 `回复 xxxx：yyyy` 展示；时间采用 4 档不带秒格式；中括号表情通过结构化 token 安全渲染为系统 Emoji + 淡底贴纸徽章（禁止 `v-html`）；`useCommentVoice.ts` 提供播放中整秒进度 `elapsedFor()`，配合 5 根动态声波条与 `00:05 / 00:16` 实时计时；图片沿用 `n-image-group` 原生多图左右切换与缩放，单图尺寸对齐 `152×114px`、`commentMedia.ts` 保持匿名 fetch 与 Blob URL 回收。
- `useCommentVoice.ts` 持有独立 Howl，主播放器 `store/audio.ts` / `listenTogether/playbackCommands.ts` 使用接管令牌和主动播放意图失效；恢复原 Howl，不重建歌曲播放器。禁止一起听语音；窗口隐藏和 `window:minimized` 只读事件用于停止语音并条件恢复，退出不恢复，普通失焦不触发。未验证的桌面交互需手动验收。

- 酷我 W 搜索由 main 的 musicService.ts 使用 requestSystem 请求 /api/music/v2/kw/song/search；不再初始化旧 KW Direct/Proxy API。KWConvertor 使用服务端 cover，时长固定秒转毫秒；WN 保留 music-service，重复页停止加载，统一取链不变。

- 游客播放配额错误通过 Electron IPC 结构化传递，`useGuestPlaybackQuota` 与 `GuestPlaybackQuotaModal` 全局展示；缓存缺口取链也执行限制，完整音频缓存无需取链时不扣次，耗尽不自动切歌。

- 账号认证受保护接口由 Electron main 的 systemClient 补齐现有 Device Token，缺失时先上报，设备身份失效时单次刷新。验证码发送的限流结果通过 IPC 返回实际下次发送时间，登录/安全弹窗使用该时间倒计时；不向 renderer 暴露 Device Token。契约见 [账号防刷](../server/apidoc/user/authGuard.md)。

- QQ 在线歌词优先走原生 /qq/song/{mid}/lyric（qrc=true，再逐行歌词），数字 ID 通过 query_song 精确解析，Main 使用 xml2js 安全提取 LyricContent，拒绝 DTD/ENTITY；QQLyricParser 转为 MusicLyricResult（YRC 放 krc，音译与翻译独立），无有效原生歌词时兼容旧接口。下载继续使用 YRC/LRC，旧合并数据不作为副轨显示。

## 多音源歌曲分享与一起听（2026-12-01）

- `musicSourceRuntime.canShareOnlineSong` / runtimeConfig `canShareSong` 统一单曲分享判定：实际实现的在线源、有 ID、整体启用、在线模式，独立于旧 share 能力开关或试运行标签；歌单分享保持原规则。`shareModels` 保留咪咕白名单取链字段。
- `LISTEN_TOGETHER_ALLOWED_SOURCES` 从实际已实现在线源集合派生（13 个，排除 LOCAL 与未实现 Spotify）；协议 `ListenTogetherSongSource` 与 Server/PM 对齐，`listenTogetherSong` 双向恢复源和必要咪咕参数，不传真实 URL、本地路径或凭据。原有取链、音质及房间权限不变。

## 投稿人身份与三方账号投稿（2026-12-06）

- `AccountUser.isContributor` 仅作纯身份展示（不修改 VIP 权限或下载配额），`ProfileView.vue` 展示「投稿人」徽章与身份说明。
- 2026-12-08：萤火计划独立页面 `/credential-contribution`，`electron/credentialContribution/client.ts` / `credentialContributionIpc.ts` 仅使用服务端授权会话及已发放奖励分页；`useCookieContribution` 旧入口只跳转，不再读取个人 Cookie。KG/WY/QQ 按 capabilities 动态开放，扫码/短信会话仅内存，退出停止轮询，敏感接口禁止请求日志。旧投稿记录和撤回兼容原路径。共享 `credential_contribution` 动作支持 desktop。

- QQ 歌曲及歌单搜索由 main 的 `musicServiceClient.ts` / `qqSearchAdapter.ts` 使用 Python `/qq/search/search_by_type`；保留 songmid、song_id、media_mid、song_type、album_mid 白名单元数据。QQ 歌单详情使用原生 /qq/songlist/{id}/detail 固定 100 首分页，重复页、总数变化及不完整数据拒绝转存；推荐走 /qq/recommend/get_recommend_songlist。17 档音质只按 Admin 配置生效，不默认全部开启。

- 2026-12-08：优先换源模式为未尝试原源保留取链预算；明确无源且原源已穷尽时按默认开启的无源自动下一曲设置执行，同轮歌曲键去重，用户操作、一起听、本地模式及账号/配额异常阻止自动跳过。媒体缓存只持久化具有可信完整长度的响应，按分片实长验证，拒绝不同总长混用。

- 2026-12-08：通用诊断日志使用独立 client-diagnostics.db，main 固定事件白名单采集、按账号隔离、访客仅本地；策略随 bootstrap 下发并每 15 分钟更新，自动上报受周期、网络、电源及日预算限制。桌面无法可靠识别 Wi-Fi 与剩余电量，wifi_only 或电池供电且要求非低电量时保守不自动上报。设置可查看/导出/清空/手动上报；反馈显式勾选后上报最多 30 条，批次 ID 随设备信息关联，不替代原故障上报。

- 2026-12-08：我的音乐新增 KG/WY 个人云盘分页、容量及账号绑定的专用取链。云盘曲目使用临时 pc: 标识，只在内存保存，禁止公共缓存、收藏同步、公共下载队列和一起听（允许独立个人云盘保存入口）。旧 WY 云盘本地快照不再读取，不删除历史数据。
- 2026-12-08：个人云盘上传和本地批量词图匹配跟随 PM 发布前收口策略，开发环境可测试，正式包默认关闭；上传单任务顺序处理、单文件限 100 MiB，词图单批最多 20000 首、并发 1–3，KG/WY 原生直连按标题、歌手、时长和专辑消歧，匹配资源按本机文件指纹另存，不改写音频或已有词图。真实账号上传及匹配待联调。
- 2026-12-09：播放队列 V2：历史队列按当前账号与设备隔离保留最近 100 个队列（单队列最多 2000 条），排除私人云盘；记录当前曲目身份、媒体进度与插播顺序，支持详情、删除、清空及恢复。主队列与插播 FIFO 独立排序，插播优先消耗，清空插播不删除主队列；经统一播放命令层操作，不重建播放器；一起听中禁止本地重排、插播与历史恢复。专项测试 test:music-library 与 test:listen-together。
- 2026-12-09：播放器变速变调 V1：playback-tuning-setting 持久化整数档位（5–15 对应 0.5–1.5x，音高 ±5 半音）；Howler HTML5 保持原音高变速，AudioWorklet 双窗延迟线独立变调并接入既有 EQ/频谱路径；干湿平滑切换，关闭时旁路并断开 DSP。一起听自动旁路，不覆盖保存设置；根级歌词桥及桌面歌词时钟使用实际媒体倍率，低能耗保持既有按需策略。test:playback-tuning、test:desktop-lyric；真实设备听感及房间联调需手动验收。


## 用户图片上传统一预处理（强制）

- 遵守根规范「客户端用户图片上传」。所有用户图片上传复用 Electron main 的 `electron/images/imageCompression.ts`：`readImageSource`、`compressImage`、`imagePolicies`，renderer 通过受控 IPC 交付有界字节，不传磁盘路径或凭证。不得以 nativeImage、Canvas 或直接 readFile/arrayBuffer 另行绕过上传前统一压缩。
- Sharp/libvips 异步解码并校验实际格式与尺寸、EXIF autoOrient、等比缩小、重新编码去元数据，质量 90/82/74/65/55 后逐步降尺寸。头像 1024px/300KiB、投稿 1024px/500KiB、反馈 1920px/1MiB 且服从后台更小限制，输出 WebP；歌单受管副本 1024px/500KiB JPEG；背景 2048px/1.5MiB WebP（保留 GIF 动画）。BMP 投稿通过有界 BMP 解码后统一重编码。原图最大 32MiB/16384px 单边/3200 万像素，动画按全部帧像素总量校验。
- 所有图片先完成压缩才申请上传凭证；上传字节、文件名、MIME 和长度保持一致，压缩失败不申请凭证、不原图回退。账号变化后放弃旧结果；已压缩的受管歌单副本重试仍复用原副本。音频/歌词流式上传不改变。
- `pnpm test:image-compression` 验证编码、方向、尺寸、体积、动画及投稿凭证声明与字节一致性；`electron-builder.config.js` 将 Sharp/@img 原生依赖解包至 asar.unpacked，新增平台需验证原生加载及打包产物。

## KG/WY 客户端原生协议 V1
- 批量词图及个人云盘（列表、容量、取链、上传、下载、删除）仅直连官方音源，使用用户自己的会话；普通歌曲搜索直连优先，可按既有逻辑远程兜底。其他播放、下载取链及权益流程保持原样。
- 不将 Cookie、授权签名、临时 URL 等写入公开日志或测试夹具；账号切换后中止旧会话操作，写请求不自动重试。协议参考 kg-wy-service/upstream，保留上游 MIT 许可。
- 原生层位于 `electron/music/native`，仅主进程调用；个人云盘保存/删除通过受控 IPC。

- 普通下载单日硬上限遵循[跨端配额契约](../agents/CROSS_MODULE.md#歌曲下载统计与配额)，`DownloadQuotaExceededModal` 复用原弹窗；取链 409 独立原因命中后暂停当前及尚未开始的队列任务，不进行自动网络重试。

- 萤火计划规则使用 `login/capabilities.rulesText`，授权使用 `consentText` 和 `consentVersion`，确认时重新读取版本；变化时撤销旧同意，保留原授权与明细入口。
- 2026-12-09：萤火计划中心重构对齐 Server V2 / PM 协议：`electron/credentialContribution/client.ts` 与 `leaderboardHelper.ts` 优先请求 `GET /api/music-credentials/v2/leaderboard`（仅 HTTP 404 回退 V1，V1 亦 404 返回 `null` 触发降级），相对 `avatarUrl` 基于 `serviceDiscovery` 补全绝对地址、服务端脱敏 `null` 保持 `null` 由 renderer 渲染本地默认匿名头像；`contribution:rewards` 支持按 `kg/wy/qq` 筛选。`src/views/credentialContribution/` 拆分为三栏中心（`FireflyLeaderboardTab`、`FireflyMyContributionsTab`、`FireflyRewardsTab`）及复用 `AppModal.vue` 的 `FireflyAuthModal` / `FireflyRulesModal`，复用 `ContributorGrowthSummary.vue`（5 态成长卡），深浅双主题二维码静区固定 `#FFFFFF`，关闭/卸载/切号自动取消会话停轮询。
- 萤火贡献榜和发现页前三名共用 `FireflyRankAvatar.vue`。公开头像按接口地址展示，匿名或加载失败使用本地默认头像。
- 2026-12-09：侧栏动态区块与顶栏宫格接入 `iconColor` 多彩图标渲染：`src/utils/sidebarIconColor.ts` 统一校验 `#RRGGBB` 并判定 SVG 显式自有颜色，`src/store/sidebarMenu.ts` 归一化透传，`SidebarDynamicIcon.vue`、`SidebarDynamicSections.vue`、`HeaderGridMenuEntry.vue` 对 `preset` / `currentColor` SVG 应用合法色值，非法或缺省回退现有语义 CSS 变量色。验证命令：`pnpm --dir yixi test:firefly-sidebar`、`pnpm --dir yixi test:theme`、`pnpm --dir yixi build:t`。

## KG/WY/QQ 三源歌手主页、专辑详情与本地收藏歌手（2026-12-09）

- **严格三源边界**：歌手主页、独立专辑详情、搜索「歌手」类型与歌曲「查看歌手」入口仅开放 `kg / wy / qq` 三源（同时遵循运行时 `search` 能力开关），严禁包含汽水（`soda`）或其他试运行音源。所有公开读取走现有普通转发（`requestSignedGateway` / `resolveMusicServiceBaseUrl("qq", "search")`）与 `publicRequestCache`，不修改 `music-service` 或 `server/`；WY `artist/follow/count` 含账号态，仅实时读取 `fansCnt` 不入公共缓存；QQ 百科 XML 解析严格拒绝 `<!DOCTYPE` / `<!ENTITY`。
- **网络层与 IPC**：领域模型集中在 `src/types/artist.ts`，网络适配位于 `electron/music/artist/`（`artistMappers.ts` / `artistResolver.ts` / `artistRepository.ts`），IPC 独立注册于 `electron/ipc/artistIpc.ts` 并在 `preload.ts` / `src/types/electron.d.ts` 暴露最小 typed API；`Song` 末尾向后兼容新增可选 `artists?: ArtistRef[]`，在 KG/WY/QQ 搜索与歌单转换源头及归一化链保留同源歌手 ID。跨源切源仅精确同名匹配并按同源热度排序，无精确同名时保留原页并提示，命中多位同名提供切换入口。
- **本地收藏歌手（SQLite Schema v12）**：`electron/database/favoriteArtistsSchema.ts` 幂等建表 `favorite_artists`（主键 `(account_id, source, artist_id)`），`FavoriteArtistRepository` 经 `captureAccountLibrary()` 实现游客与登录账号隔离，纯本机持久化，严禁写入 `sync_outbox` 或触发云同步。
- **页面与入口**：新增 `/artist/:source/:id`（`ArtistProfileView.vue`，Hero 头部 + 三源切源下拉 + `歌曲 / 专辑 / 百科` 三 Tab + QQ 6 档创作角色 + 页内筛选已加载项）与 `/album/:source/:id`（`AlbumDetailView.vue`，独立专辑详情不伪装为歌单），复用 `SongList`、`playbackCommands.ts` 与基于 `AppModal.vue` 的 `ArtistPickerModal.vue`；`search.vue` 按顶栏所选音源搜索，支持单曲、歌单和歌手类别；`ContextMenu.vue`、`MainPlayer.vue` 与 `favorite.vue`（新增「收藏歌手」Tab）接入对应入口。验证命令：`pnpm --dir yixi test:artist`、`pnpm --dir yixi test:theme`、`pnpm --dir yixi build:t`。

## Web Audio 软件 DSP V2（2026-12-09）
- 配置唯一数据源为 `src/utils/dspConfig.ts` 的深度不可变 V2 状态/快照，`equalizerStore` 串行发布；保留旧 `pisa_equalizer_settings` localStorage 原文，首次迁移使用独立 `pisa_dsp_settings_v2`，不新增 SQLite 表。旧 10 段增益、前级、开关、内置 ID 及首尾 shelf 语义保留；未知 schema 或坏原文只读回退，禁止覆盖。350ms 防抖保存，关闭面板/pagehide flush；A/B 仅运行态，关闭面板恢复音效，不写盘。
- PEQ 固定 10 段，支持独立频率、增益、Q、类型、开关和 A/B/C 槽位（PEQ、HPF/LPF、前级）；切槽保存当前槽，复制不更改其他模块或总开关。自定义预设全配置保存/删除，选预设保留总开关；重置不删除其他槽位和自定义预设。原 shelf 保留 Web Audio 固定斜率，Q 只用于支持 Q 的滤波器。
- 图谱由 `equalizerService.ts` + `dspGraph.ts` 唯一负责：Source → 条件 PitchShift → Preamp/响度 → HPF/LPF → PEQ → 音色 → M/S 声场与 Balance → 算法卷积混响 → Compressor/sample-peak 保护 → Analyser → Destination。总开关/A-B 以 25ms 线性淡变切换 Pitch 后的独立干声直通，不改变变速变调设置、不重建 Howl。连续调参只自动化 AudioParam；结构/IR 变更合并最新快照并最多两条湿路径淡化。低能耗继续按需跳过未挂载元素，已创建 MediaElementSource 的 Howler 池复用元素必须确保路由接通；释放的 source 改接原声 Destination，避免影响评论语音。
- `seeking` 与音乐播放器销毁/切流时断开旧湿路径、取消迟到房型更新并清理卷积/延迟历史，保持干声可用。DSP 创建失败回退干声。运行状态只表示当前图谱接入情况，不等价于实测音质或正在播放；采样峰值保护非 True Peak、RMS 动态响度非 LUFS、A/B 稳态直通非端到端 Bit Perfect。不同平台的 Web Audio 和 PM DSP 实现不要求逐样本等价。
- 验证：`test:dsp`（14 项，包括迁移、钳制、槽位、临时 A/B、IR 及边界）、`test:playback-tuning`、`test:desktop-lyric`、`test:listen-together`、`test:theme`、`build:t`。隔离 Electron 48kHz 离线信号检查及 560px 窄窗模块/滚动检查已通过；真实歌曲、设备输出听感、长期性能与一起听真机联调仍需人工验收。

## 媒体缓存与诊断日志中心（2026-12-09）
- 媒体缓存仅对可缓存在线源启用；复用主进程取链、音质权限和媒体请求头，私有/共享云盘及本地文件不落入此缓存。后台补齐可信总长的缺失区间，单飞、限额检查、身份/音质/切歌/退出取消；分片先写临时文件，长度校验后入库。提前 EOF 按已交付字节续拉，坏分片单独失效，保留预期总长。
- 下载使用真实容器头及 music-metadata 双重校验选择后缀，OGG 元数据在同目录副本写入、回读后替换，失败保留原文件及既有侧车降级路径。
- 诊断日志独立库按账号范围查询，异步操作共用 TraceId，旧网络错误 ID 只作关联；CrashSpool 原子应急落盘、下次启动幂等导入，仅固定事件字段。旧 fault-report 协议和调试 IPC 门禁保留，历史无账号归属记录仅以脱敏摘要迁入设备历史范围（不参与新协议自动/手动上报），同 TraceId 已有归属的换源阶段补入对应范围；访客禁止上报。
- 日志中心支持分类/级别/TraceId/关键词、结构化详情和时间线、单链路按策略及预算上报、分类清理、脱敏 JSON/ZIP 导出（最多10000条）；占用体积为当前账号逻辑记录估算，不是 SQLite/WAL 实际文件大小。
- 验证：test:media-cache、test:download-metadata、test:client-logs、test:theme、build:t。真实音源弱网、正式包上报及桌面交互仍需实机验收。

- 媒体缓存强化：前台只分流最多 256 KiB 前缀，后台按 4 MiB 缺口分段拉取；账号/歌曲切换取消旧会话及源站读取，拒绝陈旧 descriptor；校验总长、区间及坏片，有限次续读，完整覆盖才 ready，容量不足时后台停止。
- 诊断强化：播放取链、缓存及播放状态复用 TraceId；下载传输与资产后处理纳入原任务 Trace；换源阶段仅保留白名单信息。设备历史摘要一次性幂等迁移，旧故障上报仍走兼容入口并同步历史确认状态；历史原表不因清理诊断摘要而删除。单链路按日预算和批限额逐批上报，账号变化中止后续批次。容量显示区分当前范围估算和全设备 SQLite/WAL/SHM 文件体积。
- 下载侧车优先以同目录完整副本、排他硬链接发布，文件系统不支持时排他复制；不覆盖既有用户文件。OGG 增加声道、采样率及请求标签回读验证，不支持的自定义字段仍采用侧车降级。
- 验证包含模拟源站、真实临时 SQLite/分片文件的集成测试；未等同于正式 Electron 安装包、线上服务或真实弱网验收。

## 本地词图、个人/共享云盘和三方账号（2026-12-09）

- `pisamusic.db` Schema v13 的 `local_lyric_match` 是独立本机手动记录，按可信本地歌曲 ID/规范路径识别，不进 `sync_outbox`，不改音频和侧车。播放读取优先级：手动匹配 > 原侧车 > 自动匹配；保存/解除触发当前同曲歌词重新读取，保留翻译/音译。歌曲列表的匹配菜单仅对本地歌曲开放。
- 主播放器歌词区右侧放大镜及右键「匹配歌词」复用歌词匹配 Modal。Schema v14 的 `online_lyric_match` 按原音源和歌曲 ID 持久保存在线手动匹配，播放优先读取本机记录并按歌词内容识别格式。Modal 的「恢复原歌词」删除对应记录并热重载；匹配仅影响播放歌词，保留原音频和下载歌词流程。
- 主播放器歌词右键菜单始终传入数值坐标。当前曲目手动匹配优先采用播放器实际时长并换算成毫秒，缺失时使用可信曲目时长。未知或疑似秒数残留的在线时长不参与候选差值判断，列表、预览及确认弹窗共用同一规则。
- 本地批量词图按账号/设备保留任务和单曲检查点，KG/WY 原生直连、1–3 并发，429 共享退避，暂停/取消在在途请求检查点生效，重启恢复暂停任务。人工确认保留 MANUAL、原音频及已有侧车；清理仅删除 AUTO。个人云盘上传、批量词图统一由 `electron/core/releaseFeatures.ts` 控制，打包版默认关闭，主进程 IPC 同时校验。匹配封面以本机压缩资源保存，不覆盖内嵌封面。
- `MineCloudPanel.vue` 复用 SongList/ContextMenu，当前页搜索、排序、多选删除，上传队列按源/账号隔离、内存维护，暂停与取消不强行中断已发出的单文件上传；私有 `pc:` 禁止公共缓存/同步/公共下载队列/一起听。共享云盘搜索和投稿历史使用 v2 `list,total,offset,limit,hasMore`。
- QQ 校验与刷新经 QQ Python 私有网关请求（X-Music-Credential、no-store、不记录凭据），刷新后校验账号一致及有效性再原子替换；过期/断网保留原凭据。QQ 加入 24 小时自动刷新，咪咕/5sing/千千仅显式启用 accountLogin 才开放网页登录，按设备/账号/音源加密隔离；未取得校验结果不得显示有效。QQ 与其他网页凭据不进入通用 KG/WY Cookie 导出接口。
- 进入个人账号时，KG/WY 缺少登录凭据由主进程直接返回状态，卡片显示未登录或过期。缺少凭据的账号不弹未登录提示，无已保存凭据时禁用单独刷新按钮。
- 验收命令：`pnpm --dir yixi test:music-library`、`pnpm --dir yixi test:kg-wy-native`、`pnpm --dir yixi test:theme`、`pnpm --dir yixi build:t`。真实账号登录、云盘读写及桌面交互须独立验收。

- 下载配额 V2：配额快照可选 `deviceQuota` 展示设备共享周期余量及单日硬上限，动态跟随当前有效档位（或后台固定设备配置），不因切换账号清空；普通次数取账号及设备余量最小值，永久次数只受余额和单日硬上限，服务端取链权威裁决。旧 Server 省略该字段时兼容原界面。

- 设备实例 V2：electron/system/deviceInstanceIdentity.ts 在主进程使用 P-256 + Electron safeStorage，启动/重领挑战签名；不将密钥交给 renderer。协议见 [设备实例 V2](../server/apidoc/device/deviceInstanceV2.md)。

## 公共组件索引

新增或重构组件前，先阅读 [components.md](components.md)，优先复用通用组件，并遵循设置注册、主题变量与安全 IPC 约束。新增可复用组件时同步更新索引。

## 独立音频分析 V1（2026-12-10）
- `src/audioAnalysis/` 独立采样与第三方音频算法；从 equalizerService 输入总线只读旁路，优先 AudioWorklet，自动/手动降级 Analyser；不替换原播放页 SpectrumVisualizer。零订阅、暂停、低功耗和页面隐藏停采样；切歌/Seek 清空历史，拒绝旧代次。
- `/audio-analysis-lab` 与 `src/components/audioAnalysis/AudioAnalysisLab.vue` 提供 Canvas 实验室；设置中心 V2 实验室入口，支持搜索定位，不持久化 PCM 与历史，不修改播放命令或 DSP 图谱。详见 [音频分析 V1](docs/audio-analysis-v1.md)。
- 验证：test:audio-analysis、test:dsp、test:theme、build:t；实际歌曲及桌面音频设备仍需验收。
- 音频分析核心使用固定版本 Meyda 5.6.3 + @audio/beat 3.2.0（MIT），默认 Worker 计算、Renderer 兼容后备，保留 PCM 旁路及订阅生命周期；禁止在 AudioWorklet 内执行重型 FFT/节拍算法或恢复自研核心算法。依赖许可随 public/third-party-licenses/audio-analysis.txt 分发。

## 原生兑换码中心 V1（2026-12-10）

- `/redeem` 由 `redemptionClient` 经受控 IPC 调用现有系统加密接口，renderer 不接触 token/baseURL；校验账号代次，401 单次刷新，防重复提交。成功后刷新用户与配额状态，规则仅展示文本，沿用语义主题变量。
- 配额弹窗、个人资料、发现页及 `open_page?page=redemption` 接入原生页，保留 H5 兼容路径。个人兑换历史经 `redemption:history` IPC 拉取，`RedemptionHistoryModal` 复用 AppModal 与语义主题，按账号代次丢弃迟到响应，切账号关闭；奖励和兑换时间右对齐。

## 2026-12-10 发现页业务对齐

- 签到位于 `Discover.vue` 的签到分段，旧 `/discover/checkin` 重定向到 `/discover?tab=checkin`。动态布局丢弃旧 `checkin_quota`，其余模块按后台显隐与排序。私有签到状态、当月日历和历史按需请求，禁止使用发现页通用缓存保存。
- `electron/system/checkinClient.ts` + `checkin:extra-logs` 接入个人永久次数流水，使用账号 JWT 与设备消息 Token，20 条 offset/limit 分页；余额来自签到状态，独立于签到记录，401 刷新一次，切换身份时拒绝旧请求。签到后更新余额及打开的记录，VIP 奖励刷新账号。
- `firefly_top3` 按动态布局控制，`DiscoverFireflyTop3.vue` 使用独立 `contribution:discover-leaderboard`，复用 V2 贡献榜归一化，游客不传 Token、不请求 V1；旧版公开榜单不支持时降级，中心原强制登录与 404 回退不变。本人信息仅用服务端 `selfSummary`，不推测脱敏值。
- 听歌足迹封面：可选 coverUrl 经 renderer/main 归一化及 track_json/fragment_json 保存上报，旧队列无键兼容；常听榜及洞察最常听歌曲使用安全公开封面或首字占位，统一 KG/WY/KW/C/L 标签。
- `/discover/listening`（`ListeningFootprintView.vue` + `ListeningInsightsPanel.vue`）和发现摘要使用 `listening:insights`，7/30 天趋势按北京时间去重；时段及设备占比为近 90 天，音源分布为累计曲目统计，旧服务端缺少洞察时只展示基础摘要，不以有限曲目样本冒充总体分布。常听曲目用 `listening:tracks` 的音源、排序、offset/limit；采集与上报协议保持不变。
- 足迹独立页面不进入 KeepAlive。发现页离开时清空私有摘要，身份、分页或筛选变更以请求代次拒绝迟到响应。界面复用 AppModal 与语义主题 Token。


## 萤火计划 UI 与原生兑换码 Modal V2（2026-12-11）

- 萤火计划标题移除副文案，侧栏及标题复用 `FireflyMenuIcon.vue`，标题使用 44px 语义背景、24px 图标；动态 SVG 继续经 `SidebarDynamicIcon` 处理。右侧使用 `BatchSegmentedActions` 的常驻文字模式，主操作高亮；栏目使用 `NTabs type="segment" animated` + `NTab`，保留榜单降级与现有业务。
- 兑换入口统一 `useRedemptionDialog`，MainLayout 常驻 `RedemptionCodeModal`；旧 /redeem 导航由守卫消费（冷启动回首页），协议仍支持 open_page?page=redemption。配额弹窗退出动画完成后打开兑换码。
- 主表单仅保留输入、清空/粘贴、提交、说明和记录；独立 AppModal 之间通过 afterLeave 串行切换，保留输入，游客登录后不自动提交。兑换提交锁定关闭与重复动作；账号变化及关闭以代次隔离迟到响应，普通 token 刷新不视为切换账号。兑换成功但权益刷新失败不得报成兑换失败。
- 说明按需加载安全文本；历史保留分页、奖励和时间右对齐。验证：test:redemption、test:firefly-sidebar、test:theme 及 renderer/main 类型检查。

## 发现页原生 FAQ V2（2026-12-11）

- `Discover.vue` 使用「发现 / 签到 / FAQ」三个分段并保存各分段滚动位置。常见问题摘要的「全部」进入 FAQ，带 `sourceFaqId` 的摘要打开对应详情抽屉。
- `DiscoverFaqPanel.vue` 与 `Qa*Drawer.vue` 提供搜索、答案、评论、楼中楼、提问与本人历史。`store/qa.ts` 管理分页、账号状态与动作后的抽屉恢复。
- `electron/ipc/qaIpc.ts` 和 `electron/system/qaClient.ts` 接入系统加密 API，协议见 [FAQ V2](../server/apidoc/faq/overview.md#原生问答接口)。

## 搜索诊断链路补强（2026-12-11）
- 歌曲、歌单、联想搜索 IPC 统一共享 TraceId；签名网关、系统搜索、KG/WY 原生直连和带 Cookie 网关的搜索请求记录 HTTP 状态、请求方法/路径及业务响应摘要，搜索失败汇总最后一次搜索请求和异常信息；无 HTTP 响应时不伪造状态码。仅失败请求记录脱敏后的请求头、查询参数、请求体、响应头和限长响应体；成功请求仅留轻量摘要。鉴权、凭证、私有媒体和对象存储请求不保存敏感正文；继续遵守日志采集和上报策略。
- 诊断链路详情支持点击时间线查看子事件，并展示 HTTP/业务码和异常/响应消息。反馈回复提醒复用 AppModal（420px），不改变已读规则和启动仲裁。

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

## 三方会员判断（2026-12-15）
- KG/WY 个人账号通过会员详情接口确认有效期，QQ 以登录态及明确会员标记为依据；缺字段、网络故障或矛盾返回 null（会员待确认），不再依据 vipType 判定。KG/KL 网关会员检测 `/user/vip/detail` 的实际 HTTP 502（或明确业务错误 20017）判定凭证失效，其他接口 502 或未收到响应不套用该规则。KLAUTO 使用独立概念权益，领取前后查询失败不得视为空权益或以旧记录替代新结果。

## KLAUTO（原概念会员 V1）

- 本地 KLAUTO（原“概念会员”）凭据按设备和三方 userid 独立存储（main-only `safeStorage`），不绑定 Pisa Music 登录态，不写明文、日志或通用同步；已有 DFID 与设备字段在刷新中保留，不自动轮换。KLAUTO 与萤火计划完全独立，不接入萤火投稿或服务端同步。
- 扫码登录、短信验证码登录（`electron/conceptVip/auth/smsLogin.ts`）、Token 续票（`tokenRefresher.ts` + 独立状态文件 `refreshStore.ts`）、V3 设备注册与官方直连领取（`electron/conceptVip/api/checkinApi.ts`、`electron/conceptVip/checkin/runner.ts`）统一采用概念版 `3116/11440` HTTPS 直连协议（公共加密工具 `api/liteCrypto.ts`，不走 Pisa Server），复用账号 `KUGOU_API_MID`、`uuid="-"`、酷狗网关请求头与概念版签名/RSA 公钥：`dfid` 补齐（V3 优先、V1 回退）→ `get_my_info` 验活（支持当日最多 1 次失效自愈续票）→ 听歌上报 → 最多 8 次广告上报（每次成功随机延迟 25～34 秒，`30002` 提前终止）→ `get_union_vip` 决策 → 领一天概念 VIP（`source_id=90139` + `receive_day`）→ 升级超级 VIP → 刷新权益并落库。
- 本地每日领取历史存储在 `concept-vip/checkin-records.json`（`FileHistoryStore`，原子写入、无凭据），支持从官方 `get_month_vip_record` 按月补缺且过滤未来日期；执行日志按北京时间分天存放在 `concept-vip/logs/YYYY-MM-DD.log`（`FileLogArchive`，保留 30 天，无凭据），经主进程 IPC 事件向渲染层实时推送。
- 后台调度由 `electron/conceptVip/schedule/autoConfig.ts` 与 `scheduler.ts` 在主进程运行（`main.ts` 入口 `startConceptAutoScheduler()`），支持时间窗口内每日随机抽签与固定时刻、抽定时刻持久化、启动自动补领、每分钟轮询与休眠唤醒补偿、周日/超 6 天自动续票、`before-quit` 优雅中止与系统通知（手动领取默认发系统通知，点击通知聚焦窗口并跳转 KLAUTO 页）；完成后主进程广播 `concept-vip:checkin-completed`，由 `src/App.vue` 在页面可见或系统通知未发出时全局弹出结果通知卡片（含「查看日志」直达按钮）。
- IPC 通道通过 `electron/ipc/conceptVipIpc.ts` 与 `electron/preload.ts` 暴露，包含扫码/短信登录（`sms-send`/`sms-verify`/`sms-cancel`）、手动续票与状态（`refresh-token`/`refresh-states`）、完成广播（`onConceptVipCheckinCompleted`、`onConceptVipOpenPage`）等；UI 由 `src/views/conceptVip/index.vue`、`ConceptVipLoginModal.vue`、`ConceptVipAutoModal.vue`、`ConceptVipCalendarModal.vue` 承载（切出页面不影响主进程领取，重进自动展开运行中日志）。当前进度与联调记录见 [概念会员 V1 开发与对接记录](../docs/2026-12-12/概念会员V1开发与对接记录.md)。


### V4 公共查询首批（2026-12-14）
- Electron main 的 KG/WY 歌单搜索、分类查询接入 V4 路由（playlistSearch、playlistCategories），正常模式仅官方、Proxy 模式匿名旧代理；按模式与代次隔离缓存。KW/W/WN 路由与业务不迁移，其他歌单能力逐项验证后再登记。
- 原生新增接口先做真实官方探测并保存脱敏证据，未知异常不得触发普通搜索的代理兜底；评论、歌词、下载音质核验路由代次。诊断只允许白名单协议源及操作字段。

### V4 公共查询收口（2026-12-14）
- `electron/music/musicService.ts` / `musicServiceClient.ts` 与 `native/client.ts` / `native/qq/qqClient.ts`：KG/WY/QQ 公共歌单搜索、分类、推荐、曲目、匿名首页资源按已验证子路径迁移；QQ 全量曲目拒绝身份、总数、页重复异常。
- `artist/artistRepository.ts`：公开歌手、专辑已验证子路径直连，QQ 数字专辑 ID 经官方详情核对 ID/MID 后读取曲目并保留原请求身份；`sourceFallback/metadataGateway.ts` 保持原有 KG 精确匹配与预算。桌面没有独立 Hash-only 元数据恢复入口，不新增 UI 或无调用入口。
- KG 每日推荐匿名官方返回 200103、WY 匿名相似歌手返回 301，保留原路径；个人推荐、账号、分享解析、播放与下载取链、KW/W/WN 均不迁移。未发现独立音乐榜单页面，不新增。公开匿名请求遵循音源能力、路由代次、缓存和诊断规则。

- V4 收尾：公开歌单卡片播放全部、右键追加队列、推荐/广场随机播放均透传 publicOnly 至详情和分页请求；收藏及个人歌单继续走原路径。

## 原生歌曲评论交互 V1（开发联调）

- `electron/music/songComments.ts` 四源公开和个人认证读取、楼中楼及歌曲 ID 解析固定官方原生直连；认证请求不进公共缓存或普通 HTTP 诊断。WY 使用官方账号接口确认本人 ID；QQ 使用本人请求 IsSelf，KG/KL 使用个人 userid。
- `SongCommentsDrawer` 通过 `commentFormatter` 按用户 ID 或评论 ID 解析同一楼层已加载的作者昵称，续页后自动更新称呼。回复楼主仍按 ID 省略称呼；正文中的旧昵称仅属于引用，缺少作者资料时使用结构化目标昵称或「该用户」。
- 楼中楼已加载的回复按点赞数降序展示，同赞保留加载顺序，分页按源端游标继续获取。
- `songCommentEvidence.ts` 保存 main-only 有界、短期目标证据，`songCommentWrites.ts` 经 typed IPC 接收仅标识与期望账号世代，不接受 renderer 自报归属、Cookie 或请求 URL。成功/未知结果通过歌曲级持久化 epoch 定向失效主评与楼层缓存，KG/KL 共用公开池；不自动重试、代理或换源。
- `SongCommentsDrawer.vue` / `SongCommentItem.vue` 提供固定输入栏、回复、本人删除确认与 KL 账号选择。写入 IPC 与 UI 均限制开发运行环境，正式包保持只读；真实账号写入仍待验证。V1 不支持点赞或取消点赞，点赞数仅展示；KG 设备字段兼容 mid/KUGOU_API_MID/kg_mid 与 dfid/kg_dfid，字段冲突时拒绝写入。
- 评论未登录时保留匿名阅读，开发联调输入栏禁用编辑并提供「去登录」；KG/WY/QQ 打开现有设置-个人账号-三方账号，KL 打开独立概念账号管理。退出播放器后导航，重新进入评论时读取个人本地会话。首页推荐不在本专项范围。

## KL 三方账号与 KLAUTO 双向导入

- electron/conceptVip/account/store.ts 按 auto/personal scope 分离加密凭据文件（concept-vip/accounts-v1.enc 与 kl-personal/accounts-v1.enc），个人刷新状态也独立。personalAccountService.ts 复用原生 QR/SMS、设备注册协议，不触发领取、自动任务或投稿。既有 KLAUTO 默认 scope 不变。
- 设置-三方账号内 KlPersonalAccounts 与 KLAUTO 页各有导入入口；KlImportModal 按 UID 提供导入/覆盖确认，主进程校验来源/目标 revision 与目标设备冲突，只复制完整凭据、保留目标领取配置，不传明文凭据给 renderer。KLAUTO 运行时拒绝导入到 KLAUTO。
- KL 评论只读 personal scope，未登录引导三方账号设置；不得直接使用 KLAUTO 库。两个库分别登录、退出、刷新，显式导入才产生另一份副本。


### 2026-12-14：V4 个人凭据与账号级设备绑定
- 合入 client-native-comment-write-v1（1dc99c7e），保留原生评论读写及原有发布限制。
- KG/KL 设备绑定唯一键为 source + upstream userid；同源同账号复用首个有效 DFID/MID/GUID 元组，不同账号及 KG/KL 之间禁止复用 DFID。设备库仅保存设备身份，不保存 Token；并发注册串行/合并。已有两套 KL 账号库先检查旧绑定；历史注册顺序未知时采用首个有效旧绑定。账号冲突拒绝复用。
- PM 三方登录、原生查询、评论、云盘、萤火本地登录投稿及 KLAUTO 接入统一绑定；Yixi 个人账号及 KLAUTO 接入。Yixi 萤火此阶段为 Server 登录模式，后续已接入本地模式，详见下方更新；Server 代登录的设备注册仍不属于客户端设备库。
- KG/WY/QQ/KL 原生业务请求复用对应个人登录凭据，不使用投稿池或 KLAUTO 的 Token。KL 通用读取选择稳定的有效个人账号，评论支持显式账号选择。公共请求缓存不依赖登录状态，按现有音源、资源、路由代次与 TTL 规则复用；登录态评论、个人推荐等账号专属数据不进入公共缓存，账号变化由相关业务拒绝旧结果。匿名请求保持原有协议；CDN 不转发个人 Cookie。WY 推荐已登录分支改走原生。
- KG 每日推荐既有匿名 200103 阻塞尚未消除，仍按原边界保留；真实登录态官方验证及双端完整构建待集中验收。新增合成账号隔离与并发复用测试，不使用真实凭据。

### 2026-12-14：Yixi KG/KL 登录、萤火本地投稿及 KL 互导入对齐
- `electron/conceptVip/api/directClient.ts`、`auth/smsLogin.ts` 共用 KG（1005/20489）和 KL（3116/11440）登录协议，保持签名、RSA、短信请求体及音源标识隔离；个人 KG 的扫码/短信改为本机直接登录，二维码在客户端生成，取消、账号选择及过期受会话保护。现有 KG Token 刷新/账号资料接口暂保持原链路。
- `electron/credentialContribution/localKgLogin.ts` 与 `localLogin.ts`：按 Server loginModes/clientMethods/remoteMethods 能力选择本地或 Server 授权。KG/KL 支持本地扫码、短信及多账号选择，显式授权、consentVersion、Pisa 账号和设备绑定核验后走既有 /contribute 契约（submissionSource=yixi，clientFlow=local_v1），同一会话 idempotencyKey 重试，不自动重试不确定投稿。WY/QQ 维持 Server 支持范围。独立授权会话不读取个人/KLAUTO 的 Token，只有账号设备元组复用。
- KG 三方账号、KL 三方账号、KLAUTO、萤火本地投稿共用 source + userid 的设备库；首次绑定后复用完整 DFID/MID/GUID。旧 KG 同 UID 完整设备元组先纳入设备库；不以匿名 DFID 替代个人绑定。KL 互导入在原有独立账号库和修订号校验基础上补齐设备绑定，目标仍按显式确认复制 Token，不同步领取计划/记录；历史身份字段不完整时要求重新登录而不猜测绑定。
- 仅复用仓库已有官方认证协议实现，未新增 Server 接口。已完成 31/31 模拟专项测试（萤火11、协议与账号20），21 TS、3 Vue SFC 语法解析通过，未执行真实扫码、短信发送、真实投稿、全量 TypeScript 类型检查或构建。KG 每日推荐仍是原已知边界。待与最新 dev 同步后集中验收。

- 自定义音源 V1（主业务入口已接入，待验收）：electron/customSource/ 负责注册表、管理 IPC、musicInfo 严格转换、QuickJS-WASM 独立子进程、受控 HTTP、有界调度及按版本熔断；UI 使用现有 window.electronAPI.customSource*，禁止 Renderer/主进程直接执行脚本或播放返回 URL。实际播放/下载已接入独立安全媒体传输，真实音源、实际计次和安装包验收待完成。见 ../shared/custom-source/README.md。
- 自定义音源计次：本地脚本播放与下载不计次，仅 Server 代理取链沿用现有成功计次。下载模式独立，默认 builtin；混合批次在 worker 中逐首按设置串行取链，仅 Server 候选进入预检，纯内置批次沿用旧预检。自定义资源身份锁定，保留权限校验，不复用代理缓存/断点，恢复从零下载；不开发自定义下载断点续传，不保留其续传校验器；本地播放暂不写物理缓存。
