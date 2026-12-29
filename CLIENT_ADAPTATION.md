# 客户端待适配功能记录

本文档记录后端契约升级后，客户端（`pm/` Android、`yixi/` PC、官网等）需要跟进适配的功能与接口清单。每个事项均包含涉及客户端、模块、代码路径、变更说明及完成状态；所有涉及端均完成适配后，将对应状态标记为 `[x] 已完成`。

---

## 适配清单

### 接口加密与全请求签名协议升级 V2（2026-12-27，2026-12-29 补充配置/更新 V2 拆分）

- **状态**：`[x] 三端代码与自动化测试已完成`（正式 `pm210.jks` Release 包、PC 生产 Pepper 发布打包与实机联调待老大验收）
- **背景与原因**：旧版 V1（硬编码密钥、GET 缺失防重放与路径签名）已收口；Server 升级支持 `x-pm-enc-ver: 2` + `x-pm-enc-platform` 平台区分（`android` / `desktop` 独立密钥派生）并覆盖 GET/POST 全请求签名与 AES-128-GCM AAD 绑定。除 `/api/admin/*` 与 3.8 旧版检查更新维护期接口外，业务接口默认拒绝 V1 并返回 `401 / ENCRYPTION_UPGRADE_REQUIRED`。2026-12-29 新增纯 V2 接口 `/api/config/v2/{startup,desktop-startup,bootstrap,check-update}`（零 V1 兼容，路由层二次校验）供新版本切换，同时修复旧 3.8 路径非 V2 更新骨架（改为占位 HTTPS 端点 `https://music-runtime.invalid/` 并在 `GET /api/config/bootstrap` 保留 `updater.desktop`）。
- **涉及三端与源码路径**：
  - `[x]` **Server**：`server/src/crypto/encryptionV2.ts`、`server/src/middleware/encryption.ts`、`server/src/services/startupService.ts`、`server/src/routes/config.ts`、`server/src/config/h5ApiProxyPolicy.ts`
  - `[x]` **Pisa Music手机端**：`pm/app/src/main/cpp/*`（纯 C++17 `libpm_crypto.so`）、`pm/app/src/main/java/cn/partialy/pm/network/crypto/{NativeCryptoBridge,EncryptionConstants,SystemEncryptionInterceptor}.kt`、`pm/app/src/main/java/cn/partialy/pm/network/api/SystemApiService.kt`、`pm/app/src/main/java/cn/partialy/pm/network/config/ConfigManager.kt`、`pm/app/src/main/java/cn/partialy/pm/ui/web/WebHostApiPolicy.kt`、`pm/app/src/release/res/xml/network_security_config.xml`
  - `[x]` **Pisa Music桌面端**：`yixi/native/pm-crypto-desktop/*`（零依赖纯 Rust N-API 原生模块 `pm_crypto_desktop.node`，仅导出 `napi_register_module_v1`，编译期读取 `YIXI_ENC_V2_PEPPER_HEX` 混淆封装）、`yixi/scripts/build-native-crypto.mjs`、`yixi/electron/system/{nativeCryptoBridge,encryption,systemClient}.ts`、`yixi/electron/webHost/webHostApiRules.ts`、`yixi/electron/cookie/cookieRequest.ts`、`yixi/electron/login/proxyLoginTransport.ts`（隔离 `decryptLegacyGateway` 兼容第三方网关响应）、`yixi/electron/clientLogs/sanitizer.ts`

### QQ 登录防缓存机制统一改造（2026-12-19）

- **状态**：`[x] 三端代码与 Mock HTTP 严格校验回归测试已完成`
- **背景与原因**：`music-service` 已升级 QQMusicApi v0.9.1 并在 QQ 第一层网关支持 `X-ApiCache-Bypass: 1` 缓存与 Singleflight 绕过；QQ Python 对 Query 参数执行严格校验，附加 `pisa_login_nonce` 等未声明参数会触发 HTTP 422。
- **统一契约**：所有 QQ 登录、扫码轮询（`/login/qrcode/{login_type}`、`/status`）、短信发送与授权（`/login/phone/authcode`、`/authorize`）、凭证过期检测（`/login/check_expired`）及凭证刷新（`/login/refresh_credential`）统一使用请求头 `X-ApiCache-Bypass: 1` + `Cache-Control: no-store` 绕过网关与客户端本地缓存，禁止为防缓存追加 `timestamp`/`T`/`t`/`pisa_login_nonce` 等随机 Query 参数；普通可缓存 QQ 请求与非 QQ 音源保持原策略不变。
- **涉及三端与源码路径**：
  - `[x]` **Pisa Music手机端**：`pm/app/src/main/java/cn/partialy/pm/network/login/PrivateProxyLoginTransport.kt`、`pm/app/src/main/java/cn/partialy/pm/network/musicservice/MusicServiceApi.kt`
  - `[x]` **Pisa Music桌面端**：`yixi/electron/login/proxyLoginTransport.ts`、`yixi/electron/cookie/cookieRequest.ts`
  - `[x]` **Server**：`server/src/services/musicCredentials/loginUpstream.ts`、`server/src/services/musicCredentials/qqRefresh.ts`

### 歌单与收藏排序同步（2026-12-15）

- [ ] Pisa Music手机端 `pm/app/src/main/java/cn/partialy/pm/sync/SyncManager.kt` 对接排序能力标记、完整快照及分块上传。
- [ ] Pisa Music桌面端 `yixi/electron/sync/syncService.ts` 对接相同契约。详见[排序推送](server/apidoc/sync/pushSyncChanges.md#歌曲排序)。

### 客户端公共音源直连 V4

- **状态**：[ ] 公共查询核心代码已适配，最终 Android 构建、双端实机及 Proxy 模式待验收（2026-12-14）。
- 复用已有 musicSources.apiRouteMode / apiRouteRevision，无新增 Server 契约；双端保留应急接口、KW 原路径与 Server 取链，个人业务留 V5。详见 [V4 实施记录](docs/2026-12-12-客户端音源直连现状及演进规划V1.md)。

### 萤火计划本地登录 V1（KG / KL 双模式授权）

- **状态**：`[ ] PM 已完成，Yixi 待对齐`（2026-12-13）
- **背景与原因**：Server 已将萤火计划登录模式升级为全局四态控制（`musicCredentials.contribution.loginMode`：`both | client_login | server_login | disabled`），`/api/music-credentials/login/capabilities` 新增全局 `loginMode` 与各音源 `clientLogin`、`clientMethods`、`remoteMethods`；`/contribute` 对 `clientFlow: "local_v1"`（KG/KL）强制要求客户端自带合法 `dfid`；同时已下线 `/:id/sync*` 客户端自动同步接口，所有投稿凭据统一由 Server 维护刷新。
- **Pisa Music手机端**（已完成）：`network/nativeapi/auth/` + `network/nativeapi/kg/` 提供公共 KG/KL 原生协议与设备注册；`network/credentialcontribution/` 新增 `LocalContributionLoginEngine`、`RemoteContributionLoginEngine`、`ContributionSubmitRepository`；`ui/credentialcontribution/` 重构 `ContributionAuthBottomSheet` 双模式 UI 并新增 `ContributionSmsAccountPickerSheet` 多账号选择弹窗。
- **Pisa Music桌面端**（待对齐）：`yixi/src/views/credentialContribution/FireflyAuthModal.vue` 与 `yixi/electron/credentialContribution/` 后续版本按同一能力接口补齐本地直连登录（KG/KL）与双模式切换。

### FAQ V2 原生问答

- **状态** `[x] 双端代码已适配`（2026-12-11，实机与真实账号联调待验收）。Server 和 Admin 使用 Schema v41，客户端协议见 [FAQ V2](server/apidoc/faq/overview.md#原生问答接口)。
- **Pisa Music手机端** `ui/discover/nativeui/DiscoverNativeFragment.kt` 接入 FAQ Tab，`ui/discover/qa/` 承接原生 Sheet，`network/qa/QaRepository.kt` 调用 `/api/client/qa`。
- **Pisa Music桌面端** `yixi/src/views/Discover.vue` 接入 FAQ 分段，`yixi/src/components/discover/Qa*Drawer.vue` 提供详情、提问和历史，`yixi/electron/system/qaClient.ts` 调用 `/api/client/qa`。
- 双端按 `sort` 和 `end_wrap` 渲染答案，行内动作沿用 `ActionBinding`。详情显示楼中楼和固定评论输入栏，按 `permission` 控制评论区，私人历史按账号隔离。
- 旧 H5 `/docs` 和 `/api/v1/biss/faq/*` 继续服务已公开的 `scope=all` 条目，待双端新版发布后下线。

### 1. 云盘音乐搜索 & 投稿历史切换至 v2 统一分页接口

- **状态**：`[x] 已全端完成`（2026-12-10，代码适配及自动测试通过；真实服务联调见集中验收检查表）
- **背景与原因**：服务端已将分页响应结构统一为 `{ code, msg, success, data: { list: [], total, offset, limit, hasMore } }`。为保障现网旧版客户端兼容性，原 `/api/cloud-music/search` 与 `/api/cloud-music/submit/my-history` 保持原结构（`items`）继续服务，新增 v2 接口供客户端后续版本逐步切换。
- **接口对照**：
  1. **云盘公开搜索**
     - 原接口：`GET /api/cloud-music/search`（返回 `{ source: "cloud", items, total, offset, limit }`）
     - 新接口：`GET /api/cloud-music/v2/search`（返回 `{ list, total, offset, limit, hasMore }`）
     - 文档：[searchTracks.md](server/apidoc/cloudMusic/searchTracks.md)
  2. **我的投稿历史**
     - 原接口：`GET /api/cloud-music/submit/my-history`（返回 `{ items, total, offset, limit }`）
     - 新接口：`GET /api/cloud-music/v2/submit/my-history`（返回 `{ list, total, offset, limit, hasMore }`）
     - 文档：[submit.md](server/apidoc/cloudMusic/submit.md)

- **涉及客户端与模块路径**：
  - **`pm/`（Android / Kotlin）**
    - `[x]` 云盘音乐搜索模块：
      - 接口定义：`pm/app/src/main/java/cn/partialy/pm/network/api/SystemApiService.kt`（`searchCloudMusic` 等）
      - 数据模型：`pm/app/src/main/java/cn/partialy/pm/network/cloudmusic/CloudMusicModels.kt`（`CloudMusicSearchDto`：`items` 改为 `list`，新增 `hasMore`）
      - 仓库层：`pm/app/src/main/java/cn/partialy/pm/network/cloudmusic/CloudMusicRepository.kt`
      - 视图模型：`pm/app/src/main/java/cn/partialy/pm/ui/cloudmusic/CloudMusicViewModel.kt`（可直接消费服务端 `hasMore`）
    - `[x]` 云盘投稿历史模块：
      - 接口定义：`pm/app/src/main/java/cn/partialy/pm/network/api/SystemApiService.kt`（`getCloudMusicSubmissionHistory`）
      - 数据模型：`pm/app/src/main/java/cn/partialy/pm/network/cloudmusic/CloudMusicSubmissionModels.kt`（`CloudMusicSubmissionHistoryDto`：`items` 改为 `list`，新增 `hasMore`）
      - 仓库层：`pm/app/src/main/java/cn/partialy/pm/network/cloudmusic/CloudMusicSubmissionRepository.kt`
      - 视图模型：`pm/app/src/main/java/cn/partialy/pm/ui/cloudmusic/submission/CloudMusicSubmissionViewModel.kt`
  - **`yixi/`（PC Electron / Vue）**
    - `[x]` 云盘音乐搜索模块：
      - 主进程客户端：`yixi/electron/cloudMusic/cloudMusicClient.ts`（`searchCloudMusic` 请求路径与返回字段映射）
      - 类型定义：`yixi/src/types/cloudMusic.ts`（`CloudMusicSearchResult`：`items` 改为 `list`，新增 `hasMore`）
      - 列表 Composable：`yixi/src/cloud/useCloudMusicList.ts`
    - `[x]` 云盘投稿历史模块：
      - 主进程客户端：`yixi/electron/cloudMusic/cloudMusicClient.ts`（`getMySubmissions` 请求路径与返回字段映射）
      - 类型定义：`yixi/src/types/cloudMusic.ts`（`CloudMusicSubmissionHistoryResult`：`items` 改为 `list`，新增 `hasMore`）
      - 页面组件：`yixi/src/views/cloud/CloudSubmitPlaceholderView.vue`

- **清理计划**：PM/Yixi 源码均已切换至 v2；待新版本覆盖历史版本后，再评估下线旧版 `/api/cloud-music/search` 与 `/api/cloud-music/submit/my-history`。

---

### 2. 三方账号 Cookie 歌单拉取缓存与可选导入弹窗

- **状态**：`[x] 已全端完成`
- **背景与原因**：`yixi` PC 端「我的 - 歌单」已将三方 Cookie 歌单导入升级为“缓存 + 可选导入 Modal”模式：点击「导入歌单」时优先检查本地缓存，无缓存再拉取 KG / WY 歌单并持久化缓存，随后弹出选择框支持搜索、分音源过滤（全部 / KG / WY）、刷新数据、多选导入、全部导入及已导入状态标记/跳过；同时支持在列表中移除已导入的三方歌单。`pm` Android 端已对齐同步完成“SQLite v19 候选缓存 + 全屏可选导入页”改造。
- **核心交互对齐要求**：
  1. **拉取与缓存**：拉取已登录 KG / WY Cookie 账号歌单元数据后先缓存至本机持久化存储（账号退出/换号时清理对应缓存，支持手动刷新重拉）。
  2. **可选导入视图**：展示缓存的候选歌单列表，支持：
     - 关键词搜索与分音源过滤（全部 / KG / WY）；
     - 标记已导入歌单并禁止重复勾选/跳过重复项；
     - 多选导入、全选/反选导入及导入结果统计（新增 / 跳过数）；
     - 手动刷新重新拉取并更新缓存。
- **涉及客户端与模块路径**：
  - **`yixi/`（PC Electron / Vue）**
    - `[x]` 已完成：
      - `yixi/src/store/mineLibrary.ts`（`mine-third-party-playlist-candidates` 候选缓存、分页对齐、增量导入）
      - `yixi/src/components/mine/ThirdPartyPlaylistImportModal.vue`（可选导入弹窗）
      - `yixi/src/components/mine/MinePlaylistPanel.vue`（导入入口、主列表展示与多选移除）
      - `yixi/electron/database/accountLibraryRepository.ts`（`importUserPlaylists` 增量入库与非 `local` 歌单移除）
  - **`pm/`（Android / Kotlin）**
    - `[x]` 已完成：
      - 本地缓存与清理：`pm/app/src/main/java/cn/partialy/pm/utils/localdata/LocalMusicDbOpenHelper.kt`（v19 `third_party_playlist_candidates` / `third_party_playlist_cache_meta`）、`pm/app/src/main/java/cn/partialy/pm/network/cookie/ThirdPartyPlaylistCandidateStore.kt`、`pm/app/src/main/java/cn/partialy/pm/network/cookie/MusicCookieManager.kt`
      - 拉取与增量入库：`pm/app/src/main/java/cn/partialy/pm/network/cookie/ThirdPartyPlaylistImportRepository.kt`、`pm/app/src/main/java/cn/partialy/pm/utils/playlistUtil/FavoritePlaylistsDbStore.kt`、`pm/app/src/main/java/cn/partialy/pm/utils/playlistUtil/PlaylistCollectionManager.kt`（`addNetworkPlaylists`）
      - 入口与可选导入页：`pm/app/src/main/java/cn/partialy/pm/activity/MainActivity.kt`（侧栏点击打开导入页）、`pm/app/src/main/java/cn/partialy/pm/activity/ThirdPartyPlaylistImportActivity.kt`、`pm/app/src/main/java/cn/partialy/pm/ui/mine/ThirdPartyPlaylistImportAdapter.kt`、`pm/app/src/main/java/cn/partialy/pm/ui/mine/ThirdPartyPlaylistImportRules.kt`（搜索 + 药丸来源筛选 + 全选/反选/导入 + 已导入标记与跳过；已导入歌单移除继续沿用 `MinePlaylistsTabFragment` → `PlaylistActionBottomSheet`）

---

### 3. 设置 - 意见反馈「反馈记录」页面与身份归属同步

- **状态**：`[x] 已完成`（`server/`、`pm/`、`yixi/` 均已适配；后续登录强制与 v2 提交见第 7 条）
- **备注**：本条的「账号或设备凭证二选一」与匿名提交约定已被第 7 条替换，服务端现强制账号 JWT，旧端调用将返回 401。
- **背景与原因**：服务端 Schema v7 已为 `feedback` 表新增 `user_id`、`device_kind`、`device_id` 归属字段与查询索引（兼容回填历史 `device_json.serverDeviceId`），并新增客户端查询接口 `GET /api/feedback` 与 `GET /api/feedback/:id`（支持账号 JWT 与设备凭证 `x-pm-device-token` 单独或联合查询，不可删除）。`pm` Android 端已在「设置 → 意见反馈」右上角新增「反馈记录」入口及独立记录页、详情 Sheet 与大图预览，提交反馈时同步附带可选账号与设备凭证。
- **服务端接口**：
  - 提交反馈（增强归属）：`POST /api/feedback`（支持可选 `Authorization` 与 `x-pm-device-token` 请求头，文档见 [submitFeedback.md](server/apidoc/feedback/submitFeedback.md)）
  - 分页查询我的反馈记录：`GET /api/feedback?offset=&limit=`（统一分页 `{ list, total, offset, limit, hasMore }`，文档见 [listFeedback.md](server/apidoc/feedback/listFeedback.md)）
  - 查看单条反馈详情：`GET /api/feedback/:id`（文档见 [getFeedbackDetail.md](server/apidoc/feedback/getFeedbackDetail.md)）
- **涉及客户端与模块路径**：
  - **`pm/`（Android / Kotlin）**
    - `[x]` 已完成：
      - 入口与提交鉴权：`pm/app/src/main/java/cn/partialy/pm/activity/FeedbackActivity.kt`、`pm/app/src/main/res/layout/activity_feedback.xml`
      - 历史列表与详情 Sheet：`pm/app/src/main/java/cn/partialy/pm/activity/FeedbackHistoryActivity.kt`、`pm/app/src/main/java/cn/partialy/pm/ui/feedback/FeedbackHistoryAdapter.kt`、`pm/app/src/main/java/cn/partialy/pm/ui/feedback/FeedbackDetailBottomSheet.kt`
      - 网络与数据层：`pm/app/src/main/java/cn/partialy/pm/network/api/SystemApiService.kt`、`pm/app/src/main/java/cn/partialy/pm/feedback/FeedbackHistoryRepository.kt`
  - **`yixi/`（PC Electron / Vue）**
    - `[x]` 意见反馈记录与身份归属已适配：
      - 主进程客户端：`yixi/electron/system/systemClient.ts`（`submitFeedback` 附带可选账号 `Authorization` 与桌面端设备 `x-pm-device-token`；新增 `listMyFeedback` / `getMyFeedbackDetail` 请求方法并补齐 401 设备凭证刷新重试与图片地址归一化）
      - 预加载与类型：`yixi/electron/preload.ts`、`yixi/electron/ipc/systemIpc.ts`、`yixi/src/types/electron.d.ts`
      - 设置页与弹窗/记录视图：`yixi/src/components/setting/about/AboutSetting.vue`、`yixi/src/components/about/AboutFeedbackDialog.vue`、`yixi/src/components/about/AboutFeedbackHistoryDialog.vue`（增加「反馈记录」入口、分页列表展示状态/时间/缩略图、详情弹窗与大图预览，不支持删除）

---

### 4. 下载配额弹窗适配（游客登录引导 & 额外次数）与双端原生兑换码中心

- **状态**：`[x] 代码已适配`（PM / Yixi 原生兑换入口及页面已接入，待实机业务验收）
- **配额弹窗已适配 (`[x]`)**：
  - `pm/`：`pm/app/src/main/java/cn/partialy/pm/download/quota/SongDownloadQuotaModels.kt`、`pm/app/src/main/java/cn/partialy/pm/ui/dialog/SongDownloadQuotaDialog.kt`（解析并展示 `extraRemaining`，游客 `isGuest` 展示登录引导并支持点击「去登录」跳转 `LoginActivity`）
  - `yixi/`：`yixi/src/types/download.ts`、`yixi/src/utils/downloadQuotaFormat.ts`、`yixi/src/components/download/DownloadQuotaExceededModal.vue`（展示 `extraRemaining`，游客展示提示并通过 `useAccountLoginDialog` 拉起登录弹窗）
- **客户端兑换码 UI 入口 (`[x] 已接入`)**：
  - PM：`RedemptionCodeActivity` / `RedemptionRepository`，配额弹窗、个人资料及 Action 入口；Yixi：`/redeem` / `redemptionClient`，配额弹窗、个人资料、发现页及 Action 入口。
  - 共用 `pm://action/open_page?page=redemption`，账号 JWT 兑换、401 单次刷新重试、成功后刷新账号和配额；游客登录返回后保留输入，由用户确认兑换。
  - `GET /api/config/get?id=redeem_rule` 安全转为文本规则，不执行 HTML；保留 `/h5/#/redeem`，不新增服务端业务接口。

---

### 5. H5 业务页（`/h5/#/quota` 配额查询、`/h5/#/checkin` 每日签到）宿主桥接适配

- **状态**：`[x] 已全端完成`（`pm/`、`yixi/` 与 `server/app-h5/` 均已完成）
- **背景与原因**：`server/app-h5/` 已上线 `/quota`（下载配额查询）与 `/checkin`（每日签到）业务页，通过 `hostBridge.ts` 统一消费宿主桥接（不直接向网页暴露 JWT 或未打码联系方式），支持脱敏用户信息、登录重定向回流与通用系统加密接口代理；桌面端内嵌打开时自动携带 `platform=pc` 并适配桌面宽屏双栏布局。
- **宿主桥接契约（`window.AndroidWebHost` / `window.PisaDesktopHost`）**：
  - `getUserProfile()`：返回脱敏用户摘要 JSON（或 Promise）：`{ isLoggedIn, userId, username, maskedEmail, maskedPhone, avatarUrl, vip, vipExpiresAt }`
  - `fetchDownloadQuota(callbackId?)`：代理请求加密接口 `GET /api/song-downloads/quota`，支持通过 `window.__pmBridgeCallback(callbackId, json)` 回调或直接返回 Promise
  - `requestSystemApi(callbackId, method, path, bodyJson?)`：通用受控白名单系统加密接口代理（允许 `GET` / `POST` 与 `/api/checkin`、`/api/redemption-codes`、`/api/song-downloads` 前缀），自动附带加密与设备/账号凭证并在 401 时刷新重试，支持 `__pmBridgeCallback` 或直接返回 Promise
  - `openLogin()`：拉起客户端登录界面，登录态变更后向页面派发 `window.dispatchEvent(new CustomEvent('pmAuthChanged', { detail: { isLoggedIn, userId } }))`
- **涉及客户端与模块路径**：
  - **`pm/`（Android / Kotlin）**
    - `[x]` 已完成：
      - 接口与仓库：`pm/app/src/main/java/cn/partialy/pm/network/api/SystemApiService.kt`（`getSongDownloadQuota`）、`pm/app/src/main/java/cn/partialy/pm/download/quota/SongDownloadQuotaModels.kt`（`SongDownloadQuotaResponse`）、`pm/app/src/main/java/cn/partialy/pm/download/quota/SongDownloadQuotaRepository.kt`（`queryCurrentQuota`）
      - WebView 桥接：`pm/app/src/main/java/cn/partialy/pm/ui/web/WebHostAccountQuotaBridge.kt`、`pm/app/src/main/java/cn/partialy/pm/ui/web/WebHostSystemApiProxy.kt`、`pm/app/src/main/java/cn/partialy/pm/activity/FullscreenWebContentActivity.kt`、`pm/app/src/main/java/cn/partialy/pm/activity/WebContentActivity.kt`
  - **`yixi/`（PC Electron / Vue）**
    - `[x]` 已完成：
      - 主进程服务与 IPC：`yixi/electron/webHost/webHostService.ts`、`yixi/electron/webHost/preload.ts`、`yixi/electron/ipc/webHostIpc.ts`、`yixi/electron/main.ts`、`yixi/electron.vite.config.ts`
      - 网页容器与动态入口：`yixi/src/views/WebPage.vue`、`yixi/src/router/index.ts`、`yixi/src/store/sidebarMenu.ts`、`yixi/src/components/sidebar/SidebarDynamicSections.vue`、`yixi/src/components/sidebar/HeaderGridMenuEntry.vue`
  - **`server/app-h5/`（H5 前端）**
    - `[x]` 已完成：`server/app-h5/src/utils/hostBridge.ts`（`isPcPlatform`）、`server/app-h5/src/components/H5HeaderLayout.tsx`、`server/app-h5/src/pages/` 桌面端宽屏适配。

### 6. 播放与下载取链代理

- [x] 下载 V3：PM `download/task/DownloadQueueCoordinator.kt`、Yixi `electron/download/downloadService.ts` 已接入启动配置协议协商、实际资源锁定和详情展示，旧任务继续 V2；真实设备及音源联调待验收。契约见 [下载 V3](server/apidoc/songDownloads/overview.md)。

- Server v2 兼容接口已接入源码，灰度默认关闭。契约见 [播放与下载取链代理](server/apidoc/music/playbackProxy.md)。
- [x] PM 播放已接入 `pm/app/src/main/java/cn/partialy/pm/player/PlayUrlGetter.kt`，按启动配置选择代理。
- [x] yixi 播放已接入 `yixi/electron/music/musicService.ts` 和 `yixi/electron/music/playbackLinkClient.ts`。
- [x] 两端下载已接入预检与按任务取链，由 `DownloadQueueCoordinator.kt` 和 `downloadService.ts` 保存协议身份。旧下载任务沿用原计次协议。
- 2026-11-28 用户反馈本轮测试已完成。生产灰度状态另行记录。

---

### 7. 意见反馈双向闭环（v2 提交 + 后台一次性回复 + 未读回复提醒）

- **状态**：`[x] 已完成`（`server/`、`server/admin/`、`pm/`、`yixi/` 均已适配；不做旧端兼容，随强制更新全量生效）
- **背景与原因**：反馈从「单向提交 + 后台改状态」升级为「配置驱动表单 + 全入口强制登录 + 后台一次性回复 + 未读回传」。表单类型与字数/图片限制由后端 `feedback_form` 配置下发，提交与查询统一走账号 JWT，设备字段仅用于排查。
- **服务端接口**：
  - 反馈表单配置（公开）：`GET /api/config/feedback-form`
  - 提交反馈 v2：`POST /api/feedback/v2`（强制 User JWT，multipart：`feedback_type/description/remark/device/images`）
  - 旧提交路径：`POST /api/feedback`（保留但改为强制登录，`contact` 忽略）
  - 我的反馈记录：`GET /api/feedback`、`GET /api/feedback/:id`（改为仅账号 JWT，DTO 新增 `remark/replyContent/replyImages/repliedAt/replyRead`，状态新增 `replied`）
  - 标记回复已读：`POST /api/feedback/replies/mark-read`（`{ all: true }` 或 `{ ids: [] }`）
  - 启动聚合追加字段：`POST /api/config/startup`、`POST /api/config/desktop-startup` 的 `unreadFeedbackReplies { total, limit, items }`
  - 管理端：`GET/PUT /api/admin/feedback-form`、`POST /api/admin/feedback/:id/reply`、`POST /api/admin/feedback/:id/reply-images/upload-token|complete`、列表 `hasReply` 筛选、`PATCH /api/admin/feedback/:id/status` 仅接受 `pending/processed`
  - 文档索引：[feedback/submitFeedbackV2.md](server/apidoc/feedback/submitFeedbackV2.md)、[feedback/markFeedbackRepliesRead.md](server/apidoc/feedback/markFeedbackRepliesRead.md)、[config/getFeedbackForm.md](server/apidoc/config/getFeedbackForm.md)
- **涉及客户端与模块路径**：
  - **`server/`（后端）**
    - `[x]` 配置服务与接口：`server/src/services/feedbackFormConfigService.ts`、`server/src/routes/admin/adminFeedbackConfig.ts`、`server/src/routes/config.ts`
    - `[x]` 数据与状态机：`server/src/db/feedbackStore.ts`、`server/src/db/appDb.ts`、`server/src/db/schema/sqlite/legacyMigrations.ts`、`server/src/db/schema/mysql/tables2.ts`、`server/src/db/schema/feedbackReplyMigration.ts`（v16）、`server/src/db/schema/runner.ts`
    - `[x]` 接口与回复图：`server/src/routes/feedback.ts`、`server/src/routes/adminFeedback.ts`、`server/src/services/feedbackReplyImageService.ts`、`server/src/services/qiniuReleaseFiles.ts`、`server/src/services/startupService.ts`
  - **`server/admin/`（管理后台）**
    - `[x]` 配置页与菜单：`server/admin/src/pages/system/SystemFeedbackFormPage.tsx`、`server/admin/src/router/adminRoutes.tsx`、`server/admin/src/layouts/AdminLayout.tsx`、`server/admin/src/App.tsx`
    - `[x]` 列表与一次性回复：`server/admin/src/components/tabs/FeedbackManagementTab.tsx`、`server/admin/src/components/modals/FeedbackDetailModal.tsx`、`server/admin/src/pages/FeedbackManagementPage.tsx`、`server/admin/src/api/client.ts`、`server/admin/src/types/config.ts`、`server/admin/src/utils/feedback.ts`
  - **`pm/`（Android / Kotlin）**
    - `[x]` 配置驱动表单与 v2 提交：`pm/app/src/main/java/cn/partialy/pm/feedback/FeedbackFormRepository.kt`、`pm/app/src/main/java/cn/partialy/pm/activity/FeedbackActivity.kt`、`pm/app/src/main/res/layout/activity_feedback.xml`
    - `[x]` 记录页三态与已读：`pm/app/src/main/java/cn/partialy/pm/feedback/FeedbackHistoryRepository.kt`、`pm/app/src/main/java/cn/partialy/pm/feedback/FeedbackFormatters.kt`、`pm/app/src/main/java/cn/partialy/pm/activity/FeedbackHistoryActivity.kt`、`pm/app/src/main/java/cn/partialy/pm/ui/feedback/FeedbackHistoryAdapter.kt`、`pm/app/src/main/java/cn/partialy/pm/ui/feedback/FeedbackDetailBottomSheet.kt`
    - `[x]` 未读与红点：`pm/app/src/main/java/cn/partialy/pm/feedback/FeedbackUnreadStore.kt`、`pm/app/src/main/java/cn/partialy/pm/ui/home/FeedbackReplyCoordinator.kt`、`pm/app/src/main/java/cn/partialy/pm/ui/home/MainStartupCoordinator.kt`、`pm/app/src/main/java/cn/partialy/pm/activity/MainActivity.kt`、`pm/app/src/main/java/cn/partialy/pm/ui/drawer/DrawerDynamicMenusController.kt`
  - **`yixi/`（PC Electron / Vue）**
    - `[x]` 数据层与桥接：`yixi/electron/system/systemClient.ts`（`getFeedbackFormConfig` / `submitFeedback` 走 v2 / `markFeedbackRepliesRead` / `takeStartupUnreadFeedbackReplies`）、`yixi/electron/system/types.ts`、`yixi/electron/ipc/systemIpc.ts`、`yixi/electron/preload.ts`、`yixi/src/types/electron.d.ts`
    - `[x]` 表单与记录：`yixi/src/components/about/AboutFeedbackDialog.vue`、`yixi/src/components/about/AboutFeedbackHistoryDialog.vue`、`yixi/src/components/setting/about/AboutSetting.vue`、`yixi/src/composables/useFeedbackDialog.ts`、`yixi/src/composables/useFeedbackLoginGate.ts`、`yixi/src/composables/useFeedbackHistoryDialog.ts`
    - `[x]` 顶栏入口与启动弹窗：`yixi/src/components/feedback/FeedbackUnreadEntry.vue`、`yixi/src/components/feedback/AppFeedbackReplyPopup.vue`、`yixi/src/components/Header.vue`、`yixi/src/App.vue`、`yixi/src/store/feedbackUnread.ts`、`yixi/src/composables/startupPopupArbitration.ts`、`yixi/src/composables/useStartupPopupGate.ts`

### 酷我 W 搜索 Server 迁移（2026-11-30）

- [x] Android：SystemApiService、KwRepository、SearchViewModel 已切换。
- [x] PC：electron/music/musicService.ts、KWConvertor、search.vue 已切换。
- [x] 官网：webMusicService 共用直连 service。
- 新接口：[酷我搜索](server/apidoc/music/kuwoSearch.md)，旧 proxy-service 不再被新版酷我搜索及取链调用。代码适配完成，部署及实机验收待执行。

## 2026-12-08 号池奖励发放历史（代码已接入，待实机验收）
- [x] PM / Yixi：萤火计划投稿奖励历史展示，GET /api/music-credentials/rewards/history，用户 JWT，offset/limit 标准分页，仅已发放奖励。字段见 server/apidoc/musicCredentials/contribute.md。旧接口不变。

## 2026-12-08 永久下载次数流水（PM / Yixi 已接入，待实机验收）

- [x] PM：发现 → 签到 → 永久额外配额 Sheet 接入 GET /api/song-downloads/extra-logs（用户登录与设备身份必需，offset/limit，仅本人永久次数获得/支出明细），复用设备凭证与账号刷新机制；20 条分页、当前余额、中文来源、带符号变动及变动后余额，切换账号关闭并拒绝旧响应；待真机验收。
- [x] Yixi：发现固定签到页 `/discover/checkin` → 永久额外配额 Modal，用户与设备凭证、20 条分页、当前余额、中文来源、带符号变动、变动后余额；切账号关闭并拒绝旧响应，签到后刷新。现有配额接口不变，待实机验收。详见 server/apidoc/songDownloads/extraLedger.md。

### 萤火成长值 V37

- [x] PM：贡献榜、我的投稿、奖励明细接入真实成长值与分页；经典/焕新个人资料共享成长值卡及等级身份标签；兼容缺失字段和旧版榜单 404。
- [x] Yixi：个人资料与我的投稿共用成长值组件，兼容旧 Server；切换登录身份时拒绝旧请求。
- [x] Server/Admin：独立结算、历史迁移、等级及比例配置、审计、榜单等级、成长记录。
- [ ] 发布前验收：真实 MySQL 5.7 升级、双主题真机视觉与真实三方授权流程。

- [x] PM：萤火榜单 V2 `/api/music-credentials/v2/leaderboard`；保留 V1 404 回退，数量和脱敏由 Server 控制。
- [x] PM / Yixi：`login/capabilities.rulesText` 独立展示活动规则，确认授权时校验最新版本。

## 2026-12-10 Yixi 发现页对齐（代码已接入，待实机验收）

- [x] 固定签到入口兼容新版布局、旧 `checkin_quota` 及默认布局；当月记录与七天奖励规则复用 `/api/checkin/status`，历史与永久流水分离。
- [x] 萤火 `firefly_top3`：`/api/music-credentials/v2/leaderboard` 公开游客榜单，登录时读取 `selfSummary` 与 `gapToTop3`，不根据脱敏值反推；旧版游客不调用 V1，原中心登录及旧版回退保持。
- [x] 听歌足迹封面 V2：V1 接口新增可选 coverUrl，Server、Pisa Music手机端和 Pisa Music桌面端同步适配；缺省/旧响应正常降级，不需切换路由。
- [x] 听歌足迹：`GET /api/listening/insights?days=7|30`，`GET /api/listening/tracks?source=&sort=&offset=&limit=`，Yixi 详情及发现摘要同源；404 降级基础摘要，切换账号和筛选时废弃迟到响应。

## 三方红心与动态下载音质 V1
- kg/kg-lite/wy/qq 下载弹窗先通过设备鉴权 GET /api/music/v2/:source/song/download-qualities 查询歌曲音质；只展示明确 exists=true 且可用于现有取链的档位。批量显示支持首数；查询失败不得静默回退全量目录。系统会员不限制音质，最低档播放路由保持原有非 VIP 路由行为。
- music-service 红心查询为个人凭据接口，不自动导入或同步 LoveList。

## KL 概念会员与萤火计划双登录（开发中，2026-12-12）
- Server 契约：[clientLoginSync.md](server/apidoc/musicCredentials/clientLoginSync.md)。PM/Yixi 概念会员工作树负责直接本地登录及本地加密设备存储，只调用统一投稿和同步接口；普通萤火入口后续复用该登录能力。当前未完成双端适配，未发布。

## 客户端音源直连 V3 及动态下载音质查询（2026-12-13）
- **状态**：`[x] 双端与 Server 代码已适配`（待 Pisa Music桌面端打包环境最终手工验收后合入 `dev`）。
- **Pisa Music手机端**（已完成）：`MusicApiRoutePolicy` 统一协议映射与 KL 复用规则；接入 QQ/KL 官方搜索、KG/WY/QQ/KL 评论与楼中楼、四源统一歌词（含 QQ QRC 3DES 解密）、KG/KL/WY/QQ 官方下载音质直连与 QQ 本地批量词图匹配。
- **Pisa Music桌面端**（已完成）：`routePolicy.ts` 与 `qq/` 协议适配实现 QQ/KL 搜索、四源评论与楼中楼、统一歌词与 QRC 3DES 解密、KG/KL/WY/QQ 动态下载音质直连与 QQ 本地批量词图；`releaseFeatures.ts` 已开放本地批量词图与个人云盘上传开关。
- **Server**（已完成）：`downloads.ts` 对动态 4 源（`kg`/`kg-lite`/`wy`/`qq`）放开静态 `bootstrap.musicSources.qualities` 下载白名单强校验，保留协议校验与旧端查询接口兼容。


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

## 自定义音源 V1 逻辑基础（2026-12-14）
- [x] 共享 LX 基础事件/HTTP/工具桥接、双端注册表与导入/更新/回滚管理。
- [x] Yixi 独立 Worker/WASM、有界队列、按版本熔断、管理 IPC；PM QuickJS 1.1.3、isolatedProcess Service、网络代理、Hilt 管理单例和 StateFlow（源码实现）。
- [x] 双端 ResourceProviderRouter、授权门及旧任务取消；KG/WY/QQ/KW/MG musicInfo 严格转换及共享测试；运行诊断接入既有 system 分类。
- [x] 专项验证：PM Windows JVM/JNI 22/22、Yixi 29/29，专项 TypeScript 检查通过。
- [ ] PM Android 完整构建/隔离 Service 真机回归、Yixi 安装包 Worker/WASM、实际公网音源及媒体安全验收。
- [ ] MG 逐首音质及 QQ 缺失媒体 MID 补全、自定义物理缓存、真实音源和 Server 实际计次联调。
- [ ] 完整 LX 脚本兼容及 updateAlert 产品提示。
- [x] 双端 UI 已合入（d77fd1af），PM Hilt/StateFlow/隔离测试、Yixi IPC 对接；KG/WY/QQ/KW 逐首元数据适配已编码；主业务播放入口已接入，待真机及安装包验收。
- [x] 计次规则：本地自定义播放、下载免计次；Server 代理成功计次规则不变。独立 downloadMode（默认 builtin）、路由结果计次归属与安全媒体传输原语已实现。
- [x] 实际播放器、下载任务与独立媒体传输已接入；混合批次逐首决定 Provider，只有 Server 候选才预检，6+4 模拟测试仅调用 4 次 Server 分支。自定义资源独立身份锁定，恢复从零下载（用户明确无需断点续传），不复用代理缓存/断点。代码 9ff50754、9b14a400。
- [x] 兼容性回归 e421a831：全零 Hash 拒绝、PM dispatch 前能力校验、LX console 空实现、桌面旧会话取消及本地下载流关闭、明确无资源才回退。MG 仅存在平台级音质目录，逐首证据仍缺失。
