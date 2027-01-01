# 启动、网络与账号

入口见[模块规范](../AGENTS.md)。源码路径沿用模块相对路径或显式仓库路径。

## 酷狗概念版

- KL 歌曲支持收藏、自建歌单、单曲分享和一起听。收藏、歌单、分享与房间队列使用 `kg-lite` 和原 FileHash，保留毫秒时长及专辑标识。听歌足迹使用 KL 标签，查看歌手复用 KG 歌手主页。

- 搜索与播放器支持 `kg-lite`，资源使用 `KL` 标签和独立缓存键。`electron/music/kgLiteClient.ts` 承接独立搜索和按需音质，播放通过 `playbackLinkClient.ts` 调用系统取链代理并使用实际生效档位。协议见 [播放代理](../../server/apidoc/music/playbackProxy.md)。
- 下载、歌词和歌曲分享受 `kg-lite` 能力矩阵控制。下载复用现有队列与配额预检，保留 `album_id`、`album_audio_id` 和时长，详情显示实际档位。分享沿用歌曲分享协议，保留 `kg-lite`、原始 FileHash、专辑标识和 `durationMs`。在线歌词以 FileHash 匿名复用标准酷狗 KRC/LRC 接口，使用概念版独立缓存键，下载歌词和内嵌歌词沿用现有处理。

## 规范导航与服务发现文档维护

- 前端改动运行对应构建；视觉或交互改动检查 Electron 窗口。纯文档调整只检查链接、内容与差异。
- 本文件只维护 PC 桌面端实现规则；手机、Admin、Server 规范见[根模块索引](../../AGENTS.md)。
- 修改跨端接口、账号、同步、分享、一起听、发布等公共行为时，按需阅读[跨模块契约](../../agents/CROSS_MODULE.md)对应章节；后端修改另读 [Server 入口](../../server/AGENTS.md)。
- 本文件中的 `yixi/`、`server/` 等源码路径以及 `pnpm --dir yixi ...` 命令均相对仓库根目录；主题详细规范见 [THEME.md](THEME.md)。
- 正式包先读取第 0 层服务发现文件 `https://pisamusic.partialy.cn/pm-config/config-v1.json`；维护该 JSON 时先修改地址，再递增 `configVersion`，最后更新 `publishedAt`，`configVersion` 只能单调递增，不能通过恢复旧数字回滚。
- 发现文档的 `serviceOrigins` 按 `priority` 从小到大选择，客户端按 `环境覆盖或开发模式优先，正式包按有效缓存和远程发现策略解析` 解析；缓存只存 main-only SQLite `service_discovery_cache` 表，不得放入 renderer 可通过 settings IPC 访问的通用 key，更低版本远程文档不得覆盖缓存或内存快照。
- `serviceOrigins[].apiBaseUrl`、`realtimeBaseUrl` 和开发环境变量覆盖必须是纯 origin：仅 HTTPS（开发 localhost 可用 HTTP），且不得包含认证信息、路径、query 或 hash；自动更新 feed 允许路径，但仍只允许不含认证信息、query、hash 的 HTTPS URL，后台保存时执行同样校验。
- 远程发现或业务 API 故障进入本地模式时，自动更新仍可使用发现快照中的更新 feed；`minimumSupportedVersion` 目前仅是发现元数据，不强制升级。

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

## 请求与配置规则补充

- `electron/system/systemClient.ts` 是桌面端访问外层 `server/` 的统一入口：bootstrap/runtime endpoints 默认只做内存缓存，只有缓存为空时才拉取；需要强制刷新时才调用 `refreshBootstrap()` 或带 `fresh=true` 的 `system:get-runtime-endpoints`。
- `requestSystem()` 的账号鉴权统一使用 `RequestOptions.token` 或当前 `account-session` 自动注入；业务调用不得在 `headers` 中手写 `Authorization`。基础 Header 与调用方 Header 必须按名称大小写不敏感地合并，避免 Fetch 把 `authorization` / `Authorization` 拼成非法的逗号分隔 JWT。
- system API 请求统一使用 **V2 加密与全请求签名协议**（对齐 Pisa Music手机端）：全部 SHA-256 / HMAC-SHA256 / AES-128-GCM（含 AAD）加解密、签名、第三方网关加签（`gatewaySigner.ts`）、旧网关响应解密（`decryptLegacyGateway`）及默认兜底密钥均下沉至零依赖纯 Rust N-API 原生模块 `yixi/native/pm-crypto-desktop/`（产物 `native/dist/pm_crypto_desktop.node`，仅导出 `napi_register_module_v1`，通过 `electron/system/nativeCryptoBridge.ts` 加载，`electron-builder.config.js` 自动 unpack）。`YIXI_ENC_V2_PEPPER_HEX` 在 Cargo `build.rs` 编译期做分段置换+异或+位旋转封装，严禁明文入包；main 侧统一写入 `x-pm-enc-ver: 2`、`x-pm-enc-platform: desktop`、`x-pm-random`、`x-pm-ts`、`x-pm-nonce`、`x-pm-sign` 并通过 `x-pm-server-time` 校准时钟偏移。
- renderer 不要在页面、store 或 API 工具中直接向 `server` 获取 baseURL，也不要持有 AES 派生逻辑、网关签名密钥或真实音源端点；音源请求统一走 main 侧 `music:*` IPC。
- 发现页为原生动态积木架构（签到固定独立入口，不依赖后台 `checkin_quota`，其余模块遵循布局）（`src/views/Discover.vue` + `src/components/discover/*` + `src/store/discover.ts`）：移除 `<webview>`，通过 `discover:get-layout` 请求 `/api/config/discover` 下发的 `nativeLayout` 并保留进程内存缓存与默认骨架兜底；补齐原生签到（`checkin:*`）、只读下载配额（`download:get-quota`）、听歌曲目统计（`listening:tracks`）与酷狗热搜（`music:kg-hot-search`）IPC；全部发现页组件严格使用 `THEME.md` 语义 CSS 变量，新歌播放全部走 `playbackCommands.ts`，右键与更多菜单复用 `ContextMenu.vue`。（旧 `discover:get-page` 仅作历史保留）。
- 发现页「跨源新歌速递」与首页「推荐音乐」共用 `HomeSectionTitle`、`HomeSongGrid` 和歌曲卡片，沿用歌曲来源短标。发现页保留音源筛选、单击按当前筛选列表播放、播放全部及右键下载。
- 系统账号 `LoginCard.vue` 顶部通过 `loginNoticeService.ts` 读取公开动态配置 `login_page_notice`，展示最多三行的只读可滚动通知。第一条有效 `title="1"` 文案用于左上角标题，默认「登录通知」。

## 启动页与首次协议规则补充

- 桌面端启动页由 `electron/startup/startupWindowManager.ts` 和 `web/startup-window.html` 管理，使用独立 Electron HTML 窗口，不要改回 Vue 页面内覆盖层。
- 首次用户协议状态统一写入 SQLite settings 的 `startup-user-agreement`，记录当前服务协议 `version`，协议版本变化时重新展示；不要使用 localStorage 或 electron-store 另存一份协议状态。启动页协议正文按纯文本保留换行。
- 主窗口默认隐藏加载；renderer 完成关键初始化后通过 preload 暴露的 `startup:renderer-ready` 通知 main，再由 main 关闭启动页并显示主窗口。
- main 进程启动阶段先完成第 0 层服务发现，再检查外层服务可用性、刷新 bootstrap 并上报 PC 设备；没网、服务不可用或 `appAvailable=false` 时才设置本地模式继续打开主窗口，renderer 只读取 `system:get-startup-service-state` 并用 `window.$notification` 提示。PC 设备封禁必须阻止进入。
- 本地模式下右上角设置下拉显示“重新连接”，通过 main 进程单飞强制服务发现并重新执行 desktop-startup；成功后恢复在线配置、账号、同步等服务，不重启 App 或 renderer，也不调用播放状态恢复。失败保留本地模式和播放状态，可再次尝试；协议更新须正常启动确认，不允许借重连绕过。
- PC 设备上报走 `/api/device/desktop/report`，服务端存储在 `desktop_device_info`，不要复用 Android 设备表。
- 2026-12-20：桌面端上报接入稳定硬件指纹（`electron/system/desktopMachineId.ts`）：Windows 采集主板 SMBIOS UUID（`Get-CimInstance`，`wmic` 兜底）与 `MachineGuid`，macOS 采集 `IOPlatformUUID`，Linux 采集 `product_uuid` / `machine-id`，启动阶段与服务发现并行预热并过滤占位值；`clientId` 同步备份至 `device-instance-v1.json` 防止删库脱节。服务端不再将 `hostname` 与 `arch` 纳入指纹计算，并对同公钥同 `installationId` 升级实例平滑迁移及继承封禁状态。
- PC 在线升级走 `electron-updater`，main 进程只能从 `serviceDiscovery` 快照和 bootstrap 的 `updater.desktop.feedBaseUrl` 组合候选 feed；候选必须逐个校验，非法 bootstrap feed 不得阻断有效 discovery fallback；开发模式、未打包运行不检查更新，本地模式仍允许检查更新以保留恢复通道。
- Windows 启动聚合、当前发布信息和指定版本详情均按本机版本返回 `forceUpdate`。主进程以更新源给出的目标版本选取结果。若目标版本和当前发布版本不同，按目标的历史记录判定，低于门槛强制更新，已达门槛可跳过。
- 更新通知与关于页共用 `src/utils/updaterDownload.ts`。点击下载时立即显示加载消息并锁定重复点击，随后用同一条消息显示进度和结果。

## 专属消息规则补充

- 专属消息只允许通过 main 侧 `electron/directMessage/` 的 Client / Manager 访问 `/api/messages/unread` 与 `/api/messages/:id/read`；renderer 只能调用 typed `direct-message:*` preload IPC，不得接触 server baseURL、User Token、设备消息 token 或 AES 加密细节。
- `systemClient` 上报桌面设备后保存 30 天 `messageToken`，仅在专属消息和公告已读回执请求中作为 `x-pm-device-token` 使用；设备 UUID 不能作为凭证，token 不得记录日志或暴露给 renderer。
- `DirectMessageManager` 仅在当前 App 进程维护 dismissed 消息集合。点击“我知道了”先由 renderer 立即推进队列，再 fire-and-forget IPC 回执；失败重试不能阻塞交互，服务端仍未读的消息下次启动必须再次可见。
- `AppDirectMessagePopup` 在启动及账号会话变化后读取队列，首条展示开始共享一个 3 秒 `performance.now()` 截止时间，后续消息不再等待。专属消息优先于系统公告，公告应等待 direct-message 弹窗流程 settled 后才可出现，避免 modal 重叠。

## 账号范围、公开身份与导入接入

- `ProfileView.vue` 和 `EditProfileView.vue` 展示并编辑本人的性别、生日和个性签名，经现有账号 IPC 保存，清空传 `null`。封禁响应按到期时间区分临时和永久状态，启动聚合发现封禁时清除会话并提示；H5 身份维持脱敏字段白名单。见[账号契约](../../agents/CROSS_MODULE.md#账号权益与同步)。

- `electron/account/accountIdentity.ts` 的 identityRevision 在 main 会话保存/清除时递增；账号异步登录/刷新/资料提交校验请求世代，过期响应不能覆盖新账号。JWT 仅保留于 main raw AccountSession，`account:*` IPC 返回 PublicAccountSession（公开用户/过期时间/identityRevision）；renderer 不再持有 token，一起听按公开世代重连。
- `settings:get/set/delete` 在 `ipc/publicSettingsPolicy.ts` 拒绝 account/sync/auth/credential/token/secret/main/private、设备身份、Cookie 和发现私有前缀（含账号分区）。普通 app-theme/local-setting/audioState 等设置继续使用原 API。新增 main 私有设置须纳入保留命名空间，禁止通用设置伪造会话或游标。
- `sync_account_state` 按账号独立保存 seed/cursor/error/time；启动、切号和退出不搬移/删除其他账号 pending。seed 仅枚举捕获账号，保留已有 pending 删除/更新；空账号不联网。完整 protocol2 快照结束后才对账，pending/删除/快照均使用同一 LOCAL 逻辑 key；ACK 只删该账号本次 opId，push.version 不推进 pull，skipped 强制权威快照。
- 所有收藏/歌单 IPC 捕获同一 main Repository；renderer 世代只是过期请求保护，不是权限。远端 KG/WY 缓存刷新携带开始时的 identityRevision，main 拒绝切号后的迟到写入；收藏/歌单 store 即时清空当前视图与歌单曲目缓存，晚响应不写回旧账号结果。队列和本地物理库不随账号切换清空。
- 新 typed API：`getLibraryIdentity` / `onAccountIdentityChanged`、`createUserPlaylistWithTracks`、`updateUserPlaylist`、`removeUserPlaylist`、`bulkAddUserPlaylistTracks`、`bulkRemoveUserPlaylistTracks`、`resolveLocalTracks`。create-with-tracks 与 bulk 回执基于 Repository 实际 added/existing/removed，后续 P3/P4 编辑/转换复用，不搭平行存储。
- 设置 → 同步账号提供手动“查看并导入”，通过 `previewUnassociatedLibrary` 查询当前账号名称与未关联收藏/歌单数量；AppModal 明确确认后才调用 `importUnassociatedLibrary`。main 的一次性确认 ID 绑定身份世代、5 分钟过期，成功消费；取消不修改数据、不自动 seed，重复导入歌单会新建副本并明确告知，提交期间禁止重复/关闭。App 全局在首次登录当前账号且有未关联数据时复用同一可取消确认，main 的 account-library-import-prompt:<accountId> 记已提示；不会每次登录循环强制。手动入口随时保留。
- LOCAL 只允许 playlist_track 跨端；LOCAL 收藏仅本机账号关系。`songAvailability.ts`、统一 playbackCommands、audio 内部续播/队列入口和 main 取链共同阻止异机/文件缺失占位，批量过滤不可用项；一起听/下载继续拒绝 LOCAL。下行关系删除仅删账号关系，不删索引或物理文件；受管文件移动/关联 UI 属后续阶段。
- P1 账号范围、P3 编辑封面与 P4 转存已接入源码；Server 资源生命周期与真实跨设备行为仍需用户验收。必要检查仅 TypeScript/vue-tsc 与 diff，不把静态检查视为 App、UI、接口、测试或迁移验证。

## 投稿人身份与三方账号投稿（2026-12-06）

- `AccountUser.isContributor` 仅作纯身份展示（不修改 VIP 权限或下载配额），`ProfileView.vue` 展示「投稿人」徽章与身份说明。
- 2026-12-08：萤火计划独立页面 `/credential-contribution`，`electron/credentialContribution/client.ts` / `credentialContributionIpc.ts` 仅使用服务端授权会话及已发放奖励分页；`useCookieContribution` 旧入口只跳转，不再读取个人 Cookie。KG/WY/QQ 按 capabilities 动态开放，扫码/短信会话仅内存，退出停止轮询，敏感接口禁止请求日志。旧投稿记录和撤回兼容原路径。共享 `credential_contribution` 动作支持 desktop。

- QQ 歌曲及歌单搜索由 main 的 `musicServiceClient.ts` / `qqSearchAdapter.ts` 使用 Python `/qq/search/search_by_type`；保留 songmid、song_id、media_mid、song_type、album_mid 白名单元数据。QQ 歌单详情使用原生 /qq/songlist/{id}/detail 固定 100 首分页，重复页、总数变化及不完整数据拒绝转存；推荐走 /qq/recommend/get_recommend_songlist。17 档音质只按 Admin 配置生效，不默认全部开启。

- 2026-12-08：优先换源模式为未尝试原源保留取链预算；明确无源且原源已穷尽时按默认开启的无源自动下一曲设置执行，同轮歌曲键去重，用户操作、一起听、本地模式及账号/配额异常阻止自动跳过。媒体缓存只持久化具有可信完整长度的响应，按分片实长验证，拒绝不同总长混用。

- 2026-12-08：通用诊断日志使用独立 client-diagnostics.db，main 固定事件白名单采集、按账号隔离、访客仅本地；策略随 bootstrap 下发并每 15 分钟更新，自动上报受周期、网络、电源及日预算限制。桌面无法可靠识别 Wi-Fi 与剩余电量，wifi_only 或电池供电且要求非低电量时保守不自动上报。设置可查看/导出/清空/手动上报；反馈显式勾选后上报最多 30 条，批次 ID 随设备信息关联，不替代原故障上报。

- 2026-12-08：我的音乐新增 KG/WY 个人云盘分页、容量及账号绑定的专用取链。云盘曲目使用临时 pc: 标识，只在内存保存，禁止公共缓存、收藏同步、公共下载队列和一起听（允许独立个人云盘保存入口）。旧 WY 云盘本地快照不再读取，不删除历史数据。
- 个人云盘上传和本地批量词图匹配见[发布配置](../electron/core/releaseFeatures.ts)。上传单任务顺序处理、单文件限 100 MiB，词图单批最多 20000 首、并发 1–3，KG/WY 原生直连按标题、歌手、时长和专辑消歧，匹配资源按本机文件指纹另存，不改写音频或已有词图。真实账号上传及匹配待联调。
- 2026-12-09：播放队列 V2：历史队列按当前账号与设备隔离保留最近 100 个队列（单队列最多 2000 条），排除私人云盘；记录当前曲目身份、媒体进度与插播顺序，支持详情、删除、清空及恢复。主队列与插播 FIFO 独立排序，插播优先消耗，清空插播不删除主队列；经统一播放命令层操作，不重建播放器；一起听中禁止本地重排、插播与历史恢复。专项测试 test:music-library 与 test:listen-together。
- 2026-12-09：播放器变速变调 V1：playback-tuning-setting 持久化整数档位（5–15 对应 0.5–1.5x，音高 ±5 半音）；Howler HTML5 保持原音高变速，AudioWorklet 双窗延迟线独立变调并接入既有 EQ/频谱路径；干湿平滑切换，关闭时旁路并断开 DSP。一起听自动旁路，不覆盖保存设置；根级歌词桥及桌面歌词时钟使用实际媒体倍率，低能耗保持既有按需策略。test:playback-tuning、test:desktop-lyric；真实设备听感及房间联调需手动验收。

## KG/WY 客户端原生协议 V1
- 批量词图及个人云盘（列表、容量、取链、上传、下载、删除）仅直连官方音源，使用用户自己的会话；普通歌曲搜索直连优先，可按既有逻辑远程兜底。其他播放、下载取链及权益流程保持原样。
- 不将 Cookie、授权签名、临时 URL 等写入公开日志或测试夹具；账号切换后中止旧会话操作，写请求不自动重试。协议参考 kg-wy-service/upstream，保留上游 MIT 许可。
- 原生层位于 `electron/music/native`，仅主进程调用；个人云盘保存/删除通过受控 IPC。

- 普通下载单日硬上限遵循[跨端配额契约](../../agents/CROSS_MODULE.md#歌曲下载统计与配额)，`DownloadQuotaExceededModal` 复用原弹窗；取链 409 独立原因命中后暂停当前及尚未开始的队列任务，不进行自动网络重试。

- 萤火计划规则使用 `login/capabilities.rulesText`，授权使用 `consentText` 和 `consentVersion`，确认时重新读取版本；变化时撤销旧同意，保留原授权与明细入口。
- 2026-12-09：萤火计划中心重构对齐 Server V2 / PM 协议：`electron/credentialContribution/client.ts` 与 `leaderboardHelper.ts` 优先请求 `GET /api/music-credentials/v2/leaderboard`（仅 HTTP 404 回退 V1，V1 亦 404 返回 `null` 触发降级），相对 `avatarUrl` 基于 `serviceDiscovery` 补全绝对地址、服务端脱敏 `null` 保持 `null` 由 renderer 渲染本地默认匿名头像；`contribution:rewards` 支持按 `kg/wy/qq` 筛选。`src/views/credentialContribution/` 拆分为三栏中心（`FireflyLeaderboardTab`、`FireflyMyContributionsTab`、`FireflyRewardsTab`）及复用 `AppModal.vue` 的 `FireflyAuthModal` / `FireflyRulesModal`，复用 `ContributorGrowthSummary.vue`（5 态成长卡），深浅双主题二维码静区固定 `#FFFFFF`，关闭/卸载/切号自动取消会话停轮询。
- 萤火贡献榜和发现页前三名共用 `FireflyRankAvatar.vue`。公开头像按接口地址展示，匿名或加载失败使用本地默认头像。
- 2026-12-09：侧栏动态区块与顶栏宫格接入 `iconColor` 多彩图标渲染：`src/utils/sidebarIconColor.ts` 统一校验 `#RRGGBB` 并判定 SVG 显式自有颜色，`src/store/sidebarMenu.ts` 归一化透传，`SidebarDynamicIcon.vue`、`SidebarDynamicSections.vue`、`HeaderGridMenuEntry.vue` 对 `preset` / `currentColor` SVG 应用合法色值，非法或缺省回退现有语义 CSS 变量色。验证命令：`pnpm --dir yixi test:firefly-sidebar`、`pnpm --dir yixi test:theme`、`pnpm --dir yixi build:t`。

## 媒体缓存与诊断日志中心（2026-12-09）

- 2026-12-22 起，客户端诊断只采集网络请求、代码报错、播放错误和下载错误。业务请求经主进程 `diagnosticFetch` 统一记录，INFO 保存实际请求摘要，ERROR 仅 HTTP >=400；2026-12-29 起直连音源 HTTP 200 业务/结构校验失败额外通过异常事件附带脱敏响应体。图片、CDN 和文件传输走原始客户端。日志中心全量清理覆盖所有账号、旧库诊断表、崩溃暂存、写入队列和上报状态，逐表确认归零。
- 2026-12-27 日志体系归一化：本地运行日志与诊断日志中心合并为由主进程唯一接管的双下沉通道——`electron/clientLogs/appLog.ts` + `appLogFile.ts` 将所有程序日志/程序报错按单行 NDJSON 轮转写入 `data/logs/application-YYYY-MM-DD.log`（不含业务网络请求日志，避免污染 `.log`），并将 `WARN`/`ERROR`/`FATAL` 同步写入 `client-diagnostics.db`（`crash` 细分 `main_uncaught_exception`、`main_unhandled_rejection`、`main_ipc_error`、`main_runtime_error`、`renderer_vue_error`、`renderer_window_error`、`renderer_unhandled_rejection`、`renderer_ipc_clone_error`、`desktop_lyric_error`、`renderer_process_gone`；`system` 细分 `main_ipc_warn`、`app_runtime_warn`）参与服务端上报。脱敏规则收口至 `electron/clientLogs/sanitizer.ts`：敏感凭据（`authorization`/`Bearer`/`Basic`/`cookie`/`MUSIC_U`/`token`/`password`/`secret`/`signature`/`dfid` 等）保留字段名并打码为 `[REDACTED]`，本机路径用户名局部替换为 `<USER>`，不再因关键字、换行、`{}`/`<>`、数字 ID 或歌曲 FileHash 误杀整句报错与调用堆栈。本地可见性按方案 A 区分：`toPublicClientLogRow` 对程序报错保留脱敏后的错误消息、IPC 方法/通道、不可克隆参数路径与完整堆栈，业务网络请求在本地继续隐藏上游真实域名与 URL（上报后由管理员排查）。设置页 `ClientLogSection.vue` 对齐手机端查看门禁：仅开发环境（`import.meta.env.DEV && isDev` 且主进程 `!app.isPackaged`）开放「诊断记录（可上报）」明细列表/详情弹窗与「本地程序日志（.log）」双视图（支持按进程/级别/关键词筛选、展开与复制堆栈、打开日志目录及导出 `.log`）；发行版不查询也不展示任何明细与 `.log` 内容，仅保留数量/容量统计、自动上报状态、手动上报与全量清理，主进程 `client-logs:list/detail/trace/upload-trace/export` 与 `logs:list/recent/export/open-dir` 在打包态统一拒绝。
- 2026-12-29 直连音源响应体补采：`electron/music/native/client.ts` 的 `json()` 在解析成功后以不可枚举 Symbol 挂载有界原始正文快照（上限 64 KiB，正常请求不做额外解析或脱敏）；`kgOk`/`wyOk` 及公开歌单分类/详情/曲目/推荐等结构校验失败时通过 `apiResponseError` 将 `boundedResponseBody` 脱敏结果（8 KiB 上限）以非枚举 `responseBody` 挂在 Error 上。`appLog.ts` 收录 IPC 异常时写入 `payload_json.response_body` 与本地 `.log`，`capture.ts` 同步输出该字段，随 `crash` 类诊断事件参与自动/手动上报，避免 HTTP 200 业务结构异常无法排查上游响应。验证：`pnpm --dir yixi test:kg-wy-native`。
- 媒体缓存仅对可缓存在线源启用；复用主进程取链、音质权限和媒体请求头，私有/共享云盘及本地文件不落入此缓存。后台补齐可信总长的缺失区间，单飞、限额检查、身份/音质/切歌/退出取消；分片先写临时文件，长度校验后入库。提前 EOF 按已交付字节续拉，坏分片单独失效，保留预期总长。
- 下载使用真实容器头及 music-metadata 双重校验选择后缀，OGG 元数据在同目录副本写入、回读后替换，失败保留原文件及既有侧车降级路径。
- 诊断日志独立库按账号范围查询，异步操作共用 TraceId，旧网络错误 ID 只作关联；CrashSpool 原子应急落盘、下次启动幂等导入。历史无账号归属记录仅以脱敏摘要迁入设备历史范围（不参与新协议自动/手动上报），同 TraceId 已有归属的换源阶段补入对应范围；访客禁止上报。旧版 `fault-report:*`、`debug:network-errors:*` 及 `FaultReportSection.vue` 已于 2026-12-27 彻底下线。
- 日志中心支持分类/级别/TraceId/关键词、结构化详情和时间线、单链路按策略及预算上报、全量清理、摘要 JSON/ZIP 导出（最多10000条）。列表、详情、时间线和导出的诊断字段只保留错误码与耗时。请求域名、路径及原始技术信息留在主进程诊断和管理员上报链路。占用体积为当前账号逻辑记录估算，不是 SQLite/WAL 实际文件大小。
- 验证：test:media-cache、test:download-metadata、test:client-logs、test:theme、build:t。真实音源弱网、正式包上报及桌面交互仍需实机验收。

- 媒体缓存强化：前台只分流最多 256 KiB 前缀，后台按 4 MiB 缺口分段拉取；账号/歌曲切换取消旧会话及源站读取，拒绝陈旧 descriptor；校验总长、区间及坏片，有限次续读，完整覆盖才 ready，容量不足时后台停止。
- 播放取链与关联业务请求复用 TraceId，下载任务保留最终失败和请求关联。设备历史摘要一次性幂等迁移，旧故障上报沿用兼容入口及历史确认状态。全量清理同时删除旧诊断表中的记录。单链路按日预算和批限额逐批上报，账号变化中止后续批次。容量显示区分当前范围估算和全设备 SQLite/WAL/SHM 文件体积。
- 下载侧车优先以同目录完整副本、排他硬链接发布，文件系统不支持时排他复制；不覆盖既有用户文件。OGG 增加声道、采样率及请求标签回读验证，不支持的自定义字段仍采用侧车降级。
- 验证包含模拟源站、真实临时 SQLite/分片文件的集成测试；未等同于正式 Electron 安装包、线上服务或真实弱网验收。

## 搜索诊断链路补强（2026-12-11）
- 歌曲、歌单、联想搜索 IPC 共用 TraceId。签名网关、系统服务、原生直连及带 Cookie 网关在传输层记录请求方法、域名、路径、HTTP 状态和耗时。无 HTTP 响应的传输失败仅在 INFO 留摘要。
- 诊断链路详情支持点击时间线查看子事件，并展示 HTTP/业务码和异常/响应消息。反馈回复提醒复用 AppModal（420px），不改变已读规则和启动仲裁。

## KLAUTO（原概念会员 V1）

- 本地 KLAUTO（原“概念会员”）凭据按设备和三方 userid 独立存储（main-only `safeStorage`），不绑定 Pisa Music 登录态，不写明文、日志或通用同步；已有 DFID 与设备字段在刷新中保留，不自动轮换。KLAUTO 与萤火计划完全独立，不接入萤火投稿或服务端同步。
- 扫码登录、短信验证码登录（`electron/conceptVip/auth/smsLogin.ts`）、Token 续票（`tokenRefresher.ts` + 独立状态文件 `refreshStore.ts`）、V3 设备注册与官方直连领取（`electron/conceptVip/api/checkinApi.ts`、`electron/conceptVip/checkin/runner.ts`）统一采用概念版 `3116/11440` HTTPS 直连协议（公共加密工具 `api/liteCrypto.ts`，不走 Pisa Server），复用账号 `KUGOU_API_MID`、`uuid="-"`、酷狗网关请求头与概念版签名/RSA 公钥：`dfid` 补齐（V3 优先、V1 回退）→ `get_my_info` 验活（支持当日最多 1 次失效自愈续票）→ 听歌上报 → 最多 8 次广告上报（每次成功随机延迟 25～34 秒，`30002` 提前终止）→ `get_union_vip` 决策 → 领一天概念 VIP（`source_id=90139` + `receive_day`）→ 升级超级 VIP → 刷新权益并落库。
- 本地每日领取历史存储在 `concept-vip/checkin-records.json`（`FileHistoryStore`，原子写入、无凭据），支持从官方 `get_month_vip_record` 按月补缺且过滤未来日期；执行日志按北京时间分天存放在 `concept-vip/logs/YYYY-MM-DD.log`（`FileLogArchive`，保留 30 天，无凭据），经主进程 IPC 事件向渲染层实时推送。
- 后台调度由 `electron/conceptVip/schedule/autoConfig.ts` 与 `scheduler.ts` 在主进程运行（`main.ts` 入口 `startConceptAutoScheduler()`），支持时间窗口内每日随机抽签与固定时刻、抽定时刻持久化、启动自动补领、每分钟轮询与休眠唤醒补偿、周日/超 6 天自动续票、`before-quit` 优雅中止与系统通知（手动领取默认发系统通知，点击通知聚焦窗口并跳转 KLAUTO 页）；完成后主进程广播 `concept-vip:checkin-completed`，由 `src/App.vue` 在页面可见或系统通知未发出时全局弹出结果通知卡片（含「查看日志」直达按钮）。
- IPC 通道通过 `electron/ipc/conceptVipIpc.ts` 与 `electron/preload.ts` 暴露，包含扫码/短信登录（`sms-send`/`sms-verify`/`sms-cancel`）、手动续票与状态（`refresh-token`/`refresh-states`）、完成广播（`onConceptVipCheckinCompleted`、`onConceptVipOpenPage`）等；UI 由 `src/views/conceptVip/index.vue`、`ConceptVipLoginModal.vue`、`ConceptVipAutoModal.vue`、`ConceptVipCalendarModal.vue` 承载（切出页面不影响主进程领取，重进自动展开运行中日志）。当前进度与联调记录见 [概念会员 V1 开发与对接记录](../../docs/2026-12-12/概念会员V1开发与对接记录.md)。

### V4 公共查询首批（2026-12-14）
- Electron main 的 KG/WY 歌单搜索、分类查询接入 V4 路由（playlistSearch、playlistCategories），正常模式仅官方、Proxy 模式匿名旧代理；按模式与代次隔离缓存。KW/W/WN 路由与业务不迁移，其他歌单能力逐项验证后再登记。
- 原生新增接口先做真实官方探测并保存脱敏证据，未知异常不得触发普通搜索的代理兜底；评论、歌词、下载音质核验路由代次。诊断只允许白名单协议源及操作字段。

### V4 公共查询收口（2026-12-14）
- `electron/music/musicService.ts` / `musicServiceClient.ts` 与 `native/client.ts` / `native/qq/qqClient.ts`：KG/WY/QQ 公共歌单搜索、分类、推荐、曲目、匿名首页资源按已验证子路径迁移；QQ 全量曲目拒绝身份、总数、页重复异常。
- `artist/artistRepository.ts`：公开歌手、专辑已验证子路径直连，QQ 数字专辑 ID 经官方详情核对 ID/MID 后读取曲目并保留原请求身份；`sourceFallback/metadataGateway.ts` 保持原有 KG 精确匹配与预算。桌面没有独立 Hash-only 元数据恢复入口，不新增 UI 或无调用入口。
- KG 每日推荐匿名官方返回 200103、WY 匿名相似歌手返回 301，保留原路径；个人推荐、账号、分享解析、播放与下载取链、KW/W/WN 均不迁移。未发现独立音乐榜单页面，不新增。公开匿名请求遵循音源能力、路由代次、缓存和诊断规则。

- V4 收尾：公开歌单卡片播放全部、右键追加队列、推荐/广场随机播放均透传 publicOnly 至详情和分页请求；收藏及个人歌单继续走原路径。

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
- 认证复用现有官方协议，真实扫码、短信和投稿按各音源验收。

- 自定义音源 V1（主业务入口已接入，待验收）：electron/customSource/ 负责注册表、管理 IPC、musicInfo 严格转换、QuickJS-WASM 独立子进程、受控 HTTP、有界调度及按版本熔断；UI 使用现有 window.electronAPI.customSource*，禁止 Renderer/主进程直接执行脚本或播放返回 URL。实际播放/下载已接入独立安全媒体传输，真实音源、实际计次和安装包验收待完成。见 ../shared/custom-source/README.md。
- 自定义音源计次：本地脚本播放与下载不计次，仅 Server 代理取链沿用现有成功计次。下载模式独立，默认 builtin；混合批次在 worker 中逐首按设置串行取链，仅 Server 候选进入预检，纯内置批次沿用旧预检。自定义资源身份锁定，保留权限校验，不复用代理缓存/断点，恢复从零下载；不开发自定义下载断点续传，不保留其续传校验器；本地播放暂不写物理缓存。
