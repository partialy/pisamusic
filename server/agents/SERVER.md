# Server 后端规范

## 酷狗概念版

- `config/musicSources.ts` 为 KL 下发收藏与自建歌单能力，`services/syncPayloadPolicy.ts` 按 `kg-lite:FileHash` 核对收藏与歌单曲目扩展；`realtime/listenTogether/listenTogetherValidator.ts` 房间及队列保留合法专辑标识。听歌足迹使用独立 `kg-lite` 来源并复用酷狗图片 CDN 白名单。

- `config/musicSources.ts` 管理 `kg-lite` 独立地址和能力。按需查音质由 `services/musicLinks/kgLitePrivilege.ts` 处理，普通与多机取链由 `executor.ts` 分派到 `kgLite.ts`。主机校验设备、账号与配额，节点负责上游取链并返回实际音质。下载复用 V2/V3 的预检及扣次，续传固定已发放的档位，播放与下载缓存按用途隔离。协议见 [播放与下载取链](../apidoc/music/playbackProxy.md#酷狗概念版kg-lite独立协议)。
- 概念版扫码与手机号登录由 `routes/admin/adminKgLiteLoginRouter.ts` 和 `services/musicCredentials/kgLiteLoginDiagnostic.ts` 管理。独立上游和 Admin 会话，弹窗保留各阶段完整响应。授权后显式提交，复用 `MusicCredentialStore` 加密保存全部有效请求 Cookie，按 `kg-lite + userid` 去重并支持多账号管理。只有 Cookie 写入凭据记录，联调原文保留在弹窗内存。见 [音源登录接口](../apidoc/admin/musicCredentialLogin.md)。

适用于 `server/src/`、后端脚本、SQLite、配置、存储、实时通信和接口文档维护；纯 Admin 或官网页面任务无需读取。继承[根通用规范](../../AGENTS.md)与 [Server 入口](../AGENTS.md)。本文命令及源码路径均相对仓库根目录。

- Node.js / TypeScript 后端集中在 `server/`，不要移回 `pm/server` 或 `yixi`。
- Controller / Route 仅处理参数、基础校验与响应；业务在 Service，持久化在 Store / Repository，不把业务和数据库细节堆进路由。
- 单文件规模与防耦合红线：单文件代码行数尽量控制在 500 行以内，严格禁止超过 1000 行。严禁将新功能或无关业务继续向 `configStore.ts`、`admin.ts`、`cloudMusicService.ts`、`appDb.ts` 等历史大文件回塞。
  - **Store 层边界**：Store 必须按数据表/领域实体独立建文件（1 个 Store 对应 1 张核心实体表及其从属表）。`configStore.ts` 仅保留基础系统配置，文件记录必须在 `fileRecordStore.ts`、发布历史在 `updateHistoryStore.ts`、系统公告在 `announcementStore.ts`、管理员账户在 `adminUserStore.ts`、加解密路径在 `encryptionStore.ts`。
  - **Route 层边界**：`routes/admin.ts` 严格定位为子路由装配中心，禁止在 `admin.ts` 内部直接内联编写超过 5 行的业务路由实现；所有管理端路由必须拆分为独立的 `adminXxx.ts` 子 Router，并在 `admin.ts` 中通过 `adminRouter.use("/xxx", ...)` 挂载。
  - **Service 层边界**：复杂的跨端业务服务必须按角色与视角拆分（如 Public 只读检索、User 用户投稿与管理、Admin 后台运维与审核），底层音视频二进制提取或第三方 SDK 交互必须提取为独立 Helper，避免全生命周期逻辑堆在单个巨大 Service。
- 涉及账号、同步、消息、分享、一起听、云盘、发布、故障或听歌统计时，按需查阅[跨模块契约](../../agents/CROSS_MODULE.md)对应章节。
- **统一分页规范**：所有常规分页接口统一复用 `types/response.ts` 的 `PaginatedListData<T>` 与 `utils/pagination.ts` 的 `normalizePagination` / `buildPaginatedList`，请求用 `offset` / `limit`，响应 `data` 为 `{ list, total, offset, limit, hasMore }`（`sync/changes` 游标同步、`messages/unread` 未读队列及 `web/music/search` 除外）。网盘音乐公开搜索与投稿历史旧版 `/api/cloud-music/search`、`/api/cloud-music/submit/my-history` 保持 `items` 兼容旧端，统一分页新接口位于 `/api/cloud-music/v2/search` 与 `/api/cloud-music/v2/submit/my-history`（待客户端切换记录见 [CLIENT_ADAPTATION.md](../../CLIENT_ADAPTATION.md)）。

## 运行与构建

- Node 要求：`>=22.5.0`
- 开发：`pnpm --dir server dev`
- 构建：`pnpm --dir server build`（含测试文件）；生产构建 `pnpm --dir server build:prod`（通过 `tsconfig.build.json` 排除 `*.spec.ts`/`*.case.ts`/`*.test.ts`）
- 全量构建：`pnpm --dir server build:all`，依次构建服务端与管理后台；生产发布全量构建：`pnpm --dir server build:release`。管理后台产物输出到 `server/web-admin/`（为忽略的构建产物，不要提交）。官网使用纯静态 `server/frontend-html/`，无需构建。
- 自动部署流水线：主用 Gitee Go（[`.workflow/deploy-server.yml`](../../.workflow/deploy-server.yml)），同时保留 GitHub Actions（[`.github/workflows/deploy-server.yml`](../../.github/workflows/deploy-server.yml)）作兼容备用；两者共享部署脚本 [`deploy/deploy-server.sh`](../../deploy/deploy-server.sh)，监听 `main` 分支 `server/**` 改动并增量部署至宝塔 `/www/wwwroot/node/pm-server`。
- 启动构建产物：`pnpm --dir server start`
- 启动入口和数据库启动准入使用无扩展名的 CommonJS 延迟加载，开发模式解析 `src` 的 TypeScript，生产模式解析 `dist` 的 JavaScript。
- 启动默认输出 `[bootstrap-server]` 阶段日志和耗时，从模块加载一直到 HTTP 端口监听。SQLite 单列打开连接、WAL、旧数据兼容和迁移账本等阶段；异步阶段每等候 5 秒报告一次。同步 SQLite 操作期间可通过最近一条「开始」日志定位阻塞。阶段失败时输出名称与异常并以非零状态退出。
- Redis 客户端在配置取链 Redis 地址时加载，七牛与 R2 SDK 在首次执行签名、对象操作等需要 SDK 的业务时加载。
- 默认端口：`53380`
- 官网双端发布接口：`/api/config/releases` 返回 Android 与 PC 当前发布信息；`/api/config/check-update` 保留为 Android 旧更新接口。

## 文件管理、版本发布与云盘资产

- 对象存储由 `services/storage/` 统一处理，Admin 在运行策略独立配置大文件和小文件，默认为七牛。用途决定可见性。安装包和图片及歌词走公开桶，云盘音频走私有桶。共享桶的写入、读取和回收均校验 `pisamusic/` 前缀。历史对象从 `file_records` 读取已登记的供应商和桶。R2 预签名与分片签发使用服务端配置的 S3 地址，公开读取使用公开域名。
- Schema v25 新增 `storage_upload_sessions` 和 `cloud_music_deletions`，按所有者与业务用途保存供应商、key 和分片账本。确认实际上传大小后再登记引用。过期回收走维护门禁，保留物理删除失败项。客户端兼容与部署见[对象存储接口](../apidoc/storage/overview.md)。

- 七牛和 R2 对象统一登记到 `file_records` 表，后台管理接口为 `GET /api/admin/files` 和 `DELETE /api/admin/files/:id`。
- Schema v26 持久化文件迁移任务及文件状态。七牛和 R2 双向复制校验通过后自动切换，沿用原文件 ID 和访问属性，PC 资产按版本整组切换。旧对象默认保留，Admin 验证后可整批回滚或按单个、批量入队删原仓。删源只认领已切换且原仓仍保留的文件。Worker 接入数据库维护停启。Admin 图片预览按文件 ID 解析实际仓。详见[文件迁移接口](../apidoc/admin/fileMigrations.md)。
- Schema v27 在启动时补齐早期 v26 文件迁移明细缺失的删源时间和操作人字段，保留存量任务，并为缺少审计字段的旧备份提供默认值。
- 旧 `release_files` / `desktop_update_assets` 表已废弃，启动时会删除；发布安装包、PC 自动更新 `latest.yml` / EXE / blockmap 都直接读写 `file_records`，不要恢复旧表或旧表迁移逻辑。
- 文件管理允许删除被历史、当前 Android / PC 发布版本或 active PC 自动更新引用的七牛对象；删除时必须按记录的供应商删除对象，把本地记录标记为 `deleted`，同步清理 `update_history.release_file_id`、`file_records.referenced_by`、当前发布下载地址和 active 自动更新引用，不要物理删除数据库记录。
- 文件管理全局按文件大小排序，在数据库排序后分页。批量删除先预检、确认后再复核，保护当前发行、活跃自动更新、已引用的头像与相关网盘曲目等，复用单条物理删除和逻辑清理。头像归属优先读 `owner_user_id`，缺失时仅认原对象 Key 与当前用户头像均匹配的记录。
- 文件管理按文件类型判断各用途的图片，Admin 在浏览器预览并直传至原供应商和桶。Server 校验实物、锁定文件及业务归属，原子更新当前文件的存储位置和图片元数据，保持现有文件 ID。用户头像更新对象 Key，歌单封面保持资源 ID 并写入同步快照及增量日志，网盘封面刷新缓存版本。原对象登记为无引用的压缩备份，立即允许管理员手动删除；普通歌单封面的生命周期仍遵循原回收规则。
- 发布历史的完整删除仅允许非当前版本：`update_history` 使用 `deleted_at` 逻辑删除，Android 同步删除关联安装包，PC 同步删除该版本安装包、`latest.yml` 和 blockmap；远端对象实际删除，`file_records` 保留并标记为 `deleted`。当前 Android / PC 版本必须先发布替代版本后才能删除。
- 网盘音乐（`source: "cloud"`）独立存储与分发，曲库记录与资产分别登记在 SQLite 的 `cloud_music_tracks` 和 `cloud_music_assets` 表，物理文件登记在 `file_records`（`usage_type='cloud-music'`，支持所有者关联）。管理端 `/api/admin/cloud-music/*` 由浏览器本地解析音频标签、内嵌封面与内嵌歌词并直传对象存储，服务端 `complete` 按实际供应商核验对象并接收前端解析的规格与元数据直接入库；客户端用户投稿 `/api/cloud-music/submit/*` 使用对象元数据核验及 `music-metadata` 流式解析。公开检索与详情入口为 `/api/cloud-music/*`，音频签发私有 URL，默认 1 小时。禁用后拒绝新的播放和下载取链，已发签名自然到期。封面和歌词的新对象公开读取，历史私有对象继续签名；后台管理支持批量上传队列、状态流转、审核、试听与临时文件一键清理。网盘音乐不参与第三方音乐源聚合。
- 用户投稿确认以七牛 `stat` 核对对象大小。服务端优先通过七牛源站读取，并以实际流字节数校验完整性。封面按图片文件头同步七牛对象及文件记录的 MIME，歌词确认只登记资产，内容留给后台审核。
- 管理端 `GET /api/admin/cloud-music/:uuid/lyrics` 只读当前 `isCurrent/uploaded` 歌词资产（允许管理员查看 disabled/pending 曲目），通过七牛私有签名和 HTTPS 域名白名单读取，禁用重定向，15 秒超时和 2 MiB 限额，响应 no-store。`services/cloudMusic/cloudMusicLyricsService.ts` 负责文本与二进制 KRC 解码，也供公开 `lyrics-url?includeText=1` 返回 KRC 文本。管理接口无歌词时返回 404，读取失败返回 502。
- 网盘公开列表、详情和匿名概览复用内存或 Redis 的 5 分钟缓存。搜索旧版和 v2 共用分页数据，曲目编辑、状态或资产变化与公开缓存版本在同一事务里提交。账号专属概览按实时数据读取。公开 KRC 文本按当前资产及文件版本缓存 1 小时，先校验曲目状态和资产可见性。Admin 私有歌词读取仍走独立链路。
- 服务端版本发布支持手填直链，也可由后台按大文件策略上传安装包和 PC 更新文件。七牛配置使用 `server/.env` 中的 `QINIU_ACCESS_KEY`、`QINIU_SECRET_KEY`、`QINIU_BUCKET`、`QINIU_UPLOAD_URL`、`QINIU_DOMAIN`、`QINIU_DOMAIN_CDN`；`server/.env` 不提交，提交 `server/.env.example` 作为模板。
- 安装包登记在 `file_records`，发布历史通过 `update_history.release_file_id` 关联。对外继续使用 `/api/config/release-files/:id/download`，由 Server 按文件实际存储生成公开重定向或历史私有签名。删除关联安装包时保留发布历史，并按现有规则同步清理引用。
- 安装包通过 `/api/admin/release-files/upload-token` 获取直传凭证，完成后经 `/api/admin/release-files/complete` 登记。PC 同组文件可批量领凭证，启用前校验 latest.yml、安装包及可选 blockmap。删除历史安装包使用 `/api/admin/update-history/:id/release-file`。

## 配置、邮件与历史迁移边界

- 服务发现配置的后台保存校验必须与客户端一致：`serviceOrigins[].apiBaseUrl`、`realtimeBaseUrl` 为纯 origin，仅 HTTPS（开发 localhost 可用 HTTP），禁止认证信息、路径、query、hash；自动更新 feed 可含路径，但必须为无认证信息、query、hash 的 HTTPS URL。客户端细节见 [PC 规范](../../yixi/AGENTS.md)。
- 服务端邮箱验证码通过后台“系统配置”里的 `email.serviceUrl` 和 `email.provider` 配置发送，默认 `https://gateway.partialy.cn/auth-service/api/send/email`，body 固定为 `{ provider, type: "verify_code", code, to }`；默认 provider 为 `aliyun`，后台可维护 provider 列表，默认包含 `aliyun / 阿里云` 和 `resend / Resend`；网关验签复用 bootstrap `gatewaySign` 配置，签名算法与桌面端 `gatewaySigner` 保持一致（通过 HTTP 请求头 `res-dec: 1` 传递并在签名前移除 URL query 中的 `res-dec`）。“API 网关与服务端点”支持仅替换全部端点 URL 的 hostname，协议、端口和路径保持不变，替换后仍需通过“保存端点”提交。
- 服务端历史 JSON 导入 SQLite 迁移已结束，不要恢复 `jsonImport.ts` 或启动时读取 `server/data/*.json` 自动导入数据库的逻辑。
- 动态配置模块：公开读取接口为 `GET /api/config/get?id=xxx`，返回 `{ id, type, content }`；后台管理接口挂载在 `GET/POST/PUT/DELETE /api/admin/dynamic-configs`。
- 动态配置支持 `html`、`string`、`number`、`url`、`object_array`、`string_array`。SQLite 和 MySQL 均存入 `dynamic_configs` 的文本列。数组形状由 `services/dynamicConfigService.ts` 校验，公开读取 `gain_method` 时优先取已保存配置，缺失时返回后端默认三项。
- 双端冷启动聚合接口：Android 使用 `POST /api/config/startup`，PC 桌面端使用 `POST /api/config/desktop-startup`（均加密，路由层统一通过 `routes/config.ts` 委托 `services/startupService.ts` 的 `executeAndroidStartup` / `executeDesktopStartup`，分别与 `routes/device.ts` 共用 `services/deviceReportService.ts` 的 `reportAndroidDevice` / `reportDesktopDevice`、与 `routes/auth.ts` 共用 `services/userTokenService.ts`），单次请求内完成 `-233` 停服判定、设备上报与日活登记、账号 Token 静默刷新（`none/refreshed/expired`）、未读专属消息与未读反馈回复拉取及 `bootstrap` / `update`（Android 为 `cfg.update`，桌面端为 `releases.desktop`）/ `agreement`（本地版本匹配时省略正文）/ `announcements` 聚合返回；旧版 `bootstrap`、`releases`、`agreement`、`device/report`、`device/desktop/report`、`messages/unread` 等接口继续保留兼容旧端与手动刷新场景。
- 音源配置通过 `/api/admin/music-sources` 管理，存于 `runtime_configs` 的内部记录。启动聚合和 bootstrap 从同一份配置生成能力、路由及旧版兼容字段。酷我默认分别下发 W 原搜索与 WN music-service 搜索，两者统一走 WN 取链。音源地址支持任意有效的 HTTPS 地址（不再限制特定网关域名白名单）。能力矩阵仅控制**启用**、**试运行**与**下载**（`disabledCapabilities` 仅允许 `"download"`，历史非下载禁用项在读取时自动清理）；其余能力在 `enabled` 为真时固定下发（10 个支持在线歌单详情的音源均包含 `"share"`，`fivesing`/`joox` 不包含），供旧版客户端兼容消费。每个音源可配置试运行后缀 `trialLabel`。PM 音质由 `musicSources.qualities` 下发，后台可逐档配置显示名称和取值，覆盖值保存在音源配置的 `qualityOverrides`；`qualityDefaults` 将网易云拆分为 `wy-br` / `wy-level` 两行，补录档位以 `行键#序号`（如 `qq#2`、`wy-br#4`、`wy-level#10`）存储，按实际取值生成客户端键，未配置档位不下发，生效目录仍合并为 `qualities.wy`。未知档位排序仅支持精确取链。服务端保留取链接口类型、拒绝重复键、试听档取值和网盘默认取值固定。名称变动保留稳定键，取值变动下发新键，历史下载任务继续使用原键。协议见[启动配置](../apidoc/config/getBootstrap.md)。
- 运行时策略管理与下载保护：服务端策略常量由 SQLite/MySQL `runtime_configs` 表（包含 `key`、`name` 中文说明、`value_json`、`updated_at`）与内存 `configManager` 单例统一维护，启动时优先初始化全表加载，提供 0 数据库 IO 高性能同步读取与原子批量提交。安装包与 PC 自动更新七牛私有下载链接 TTL 统一由 `storage.releaseDownloadUrlTtlSeconds` 维护（默认 300 秒），云盘播放/歌词签名 TTL 由 `storage.cloudMusicAssetUrlTtlSeconds` 维护（默认 3600 秒）；官网下载入口 `/api/config/download/*` 经由明显爬虫拦截中间件对脚本 UA（`python/`、`aiohttp/`、`curl/`、`wget/` 等）返回 403；下载相关入口共享 IP 滑动窗口限流中间件（默认 60 秒内 5 次），超限返回 429 与 `Retry-After`。网页版音乐使用独立可配置 IP 滑动窗口：`/api/web/music/url` 默认 5 分钟 10 次，`/search` 与 `/lyric` 共享默认 5 分钟 30 次；后台管理接口为 `GET/PATCH /api/admin/runtime-config` 与独立敏感密钥入口 `PUT /api/admin/runtime-config/secrets`（通用入口屏蔽 `adminVisible: false` / 专属 `owner` 项并对 `sensitive: true` 脱敏及应用 write-only sentinel）。
- **配置存储边界与防死配置守卫**：遵循「L0 `.env`（部署/密钥/HTTP 请求体上限/统计留存） / L1 `runtime_configs`（服务端运行参数） / L2 `dynamic_configs`（客户端按 id 主动拉取的公开文档） / L3 实体配置表」分层，**禁止新增 `xxx_config` 单行表**、禁止同一语义双通道并行。`CONFIG_DEFINITIONS` 每条 key 必须带白名单域前缀且在 `server/src/` 存在真实 `RuntimeConfigManager.get()` 读取点，**禁止在模块顶层同步调用 `configManager.get()`**（早于 `initialize()` 永不生效）；由 `pnpm --dir server verify:config`（并挂在 `verify:sync` 前置）强校验。守卫通过 TypeScript 符号识别真实管理器及别名，递归展开静态注册数组，解析字符串常量、有限联合类型及拼接/模板键；无法确定的动态键或定义必须报错，不按文件或行号豁免。公共请求缓存 TTL 由类型化工厂显式注册，读取使用同一有限键集合；新增键须同时有定义和业务读取点。守卫自身回归执行 `pnpm --dir server test:config-guard`，脚本随 Git 跟踪，不依赖已编译产物。`readAppConfig()` 在事务外经 `services/appConfigCache.ts` 提供 single-flight + `generation` 防竞态 + 2 秒短 TTL + 不可变快照缓存（事务内自动绕过，`readAppConfigWithDb` 保持原始读），任何修改 `AppConfig` 组成表、维护恢复（`resumeBusiness`）、首次安装完成（`completeSetup`）或派生运行配置（经 `configManager.subscribe` 联动）的写路径必须同步失效缓存。

## 管理接口的后端职责

- App推广沿用 `GET /api/config/app-share`，设备来源取权威DeviceToken的android/desktop；按kind+设备ID+账号/guest幂等，不同设备表同ID隔离。无设备Header保持旧通用配置兼容，有设备或显式账号凭证失效返回401且不降级游客；GET不计PV/UV。无需新增推广表/迁移。
- Admin「运营与发布 → 分享记录」使用 `/api/admin/app-share-records` 提供筛选、排序、详情事件分页、趋势、CSV 导出和单向失效；deviceKind=all/android/desktop来源筛选贯通列表/汇总/趋势/CSV，双kind限定设备JOIN并在设备删除后回退展示快照。分享来源与实际Android/PC下载平台独立统计；失效记录保留，同身份再次获取产生新码，不支持删除、恢复或修改计数。生产部署需设置独立 `APP_SHARE_ATTRIBUTION_SECRET`，并由管理员通过现有内容管理发布推广隐私条款；不在数据库迁移中覆盖管理员政策，发布说明见 `docs/app-share/tracking-release.md`。
- PC 发布与自动更新：`GET /api/admin/desktop-updates/assets` 按版本读取已有 PC 更新资产；`POST /api/admin/desktop-updates/activate` 支持传 `assetIds` 精准绑定 `latest.yml` / `.exe` / `.blockmap` 并同步修正关联 `file_records.version` 与 `win32/x64` 平台归属，`publishUpdate` / `updatePublishedUpdate` 同步维护 `releaseFileId` 版本一致性，EXE 复用同一 `file_records` 对象对外下载与自动更新。
- 分享记录后台管理接口挂载在 `/api/admin/shares`，支持按 `type=song|playlist`、分享人关键词和 `valid=true|false|all` 分页筛选，并展示访问次数和最近更新时间；操作列可按现有 `/scan?type=music-share&uuid=<uuid>` 契约预览公开页或复制分享链接；单条分享只能通过 `PATCH /api/admin/shares/:uuid/invalid` 标记失效，必须保留 `share_records` 历史记录，不删除 `raw_json`，也不要改变 `GET /api/shares/public/:uuid` 的公开读取契约。
- 一起听房间后台管理接口挂载在 `/api/admin/listen-together/*`，支持在线房间列表/详情、历史房间分页/详情以及在线房间安全解散（`POST /api/admin/listen-together/online/:recordId/dissolve`）；解散时向房间广播 `ROOM_DESTROYED`、清理成员映射和离线定时器，并在历史表记录 `admin_dissolved` 与操作管理员，不污染普通用户接口契约。
- 听歌足迹 V2：Schema v40 增量扩展 listening_fragments / user_track_stats，封面可选且不改变计时口径；按片段结束时间更新，旧事件兼容、Admin listeningHistory 同步返回封面。旧版 Schema 指纹冻结，MySQL 5.7 DDL 支持续迁。
- 用户管理模块：后台接口挂载在 `/api/admin/users*`，支持用户分页查询、资料编辑、详情统计和硬删除；详情统计读取 `user_sync_items` 中未删除的 `favorite_song`、`favorite_playlist`、`user_playlist` 以及 `user_track_stats` / `user_listening_stats` 听歌统计，详情表格数据通过 `/api/admin/users/:id/library` 按分类（含 `favoriteSongs`、`favoritePlaylists`、`userPlaylists`、`playlistTracks`、`listeningHistory`，支持 `status=active|deleted|all` 与 `playlistId` 过滤）分页加载，默认每页 30 条，并通过 `GET /api/admin/users/:id/sync-logs` 只读分页排查 `user_sync_change_log` 与 `syncLogFloor`；不要暴露 `password_hash`，不要把用户管理逻辑继续堆进通用 admin 大文件。
- 反馈管理模块：反馈表单由 `dynamic_configs` 的 `feedback_form` 配置驱动（类型/专属提示、描述字数、图片数量与单张大小），服务端统一通过 `services/feedbackFormConfigService.ts` 校验与兜底，公开接口 `GET /api/config/feedback-form`，后台接口 `GET/PUT /api/admin/feedback-form`。新版客户端通过 `POST /api/feedback/v3` 提交，v2 与旧路径保持 multipart 兼容，记录保存在 `feedback` / `feedback_images` 表，用户图片按小文件策略直传，旧 multipart 经有界转发。图片反馈记录以 `/uploads/feedback/managed/*` 返回，历史本地图片可按[对象存储部署说明](../apidoc/storage/overview.md#部署与验证)迁移；提交、`GET /api/feedback`、`GET /api/feedback/:id`、`POST /api/feedback/replies/mark-read` 全部强制 User JWT，归属只按 `user_id`，设备字段仅用于排查。状态为 `pending` / `replied` / `processed`（`processed` 即“已关闭”，历史数据零迁移）。后台接口挂载在 `/api/admin/feedback*`，支持状态/类型/`hasReply`/关键词筛选、关闭与恢复（`replied` 只能由回复产生）、**一次性回复**（文字 + 回复图片 fileId，条件 UPDATE 防并发）、回复图片走小文件策略（`usageType='feedback-reply-image'`、≤9 张 / 单张 ≤10MB）。删除反馈同步清理两类附件。冷启动聚合按当前账号下发 `unreadFeedbackReplies`，客户端用 `mark-read` 消除红点。反馈持久化和查询统一放在独立 `feedbackStore.ts`，不要重新堆进通用 `configStore` 或 `admin.ts`。
- 验证码记录模块：发送验证码（邮箱/短信）统一持久化到 SQLite 的 `verification_code_records` 表，记录通道（`email` / `phone`）、目标联系人、用途（`register` / `login` / `reset_password` / `profile_email` / `profile_phone`）、验证码、触发用户（若有）、触发设备 ID（`x-pm-device-id`）、客户端 IP、发送状态（`sent` / `verified` / `expired` / `failed`）及时间；验证成功时自动将对应记录流转为 `verified` 并记录 `verified_at`。后台管理接口为 `GET /api/admin/verification-codes` 与 `DELETE /api/admin/verification-codes/:id`，前端作为“验证码记录”置于左侧菜单用户管理下方，支持多维筛选与分页。
- 统计与仪表盘模块：公开接口为 `POST /api/analytics/page-view`（强制明文，PV/域名日 UV 上报）与旧 `POST /api/analytics/site-visit`（仅日 UV）与 `GET /api/config/download/:platform`（强制明文，官网安装包下载重定向与统计）；管理端聚合接口挂载在 `GET /api/admin/dashboard?days=7|30|90`（需 JWT 鉴权与加密，返回 7/30/90 天零填充日序列与聚合汇总，严禁返回单条 IP、访客 hash 或明细 User-Agent）。后台“官网记录”通过 `GET /api/admin/website-records?type=visit|download&offset&limit` 分页读取摘要，并通过 `GET /api/admin/website-records/:type/:id` 查看单条完整字段；两者同样要求管理员 JWT 和加密通信。原始事件写入 `site_visit_records`、`site_page_view_records`、`download_records`、`device_daily_activity` 与 Schema V44 新增的 `user_daily_activity` 表（用户注册、登录、冷启动与刷新时登记），通过 `ANALYTICS_RETENTION_DAYS`（默认 180 天）每日门禁清理过期数据；官网日 UV 按日期、域名、访客去重，基于 localStorage 访客 ID 加盐哈希（`ANALYTICS_HASH_SALT`）并由数据库唯一索引最终去重；管理后台采用 Recharts 懒加载仪表盘作为默认主页，“官网记录”固定放在左侧菜单第三项。
- 业务页面与后台预览模块：业务域名持久化在 `runtime_configs` 的 `businessPages.domain`（`adminVisible: false` 避免杂入通用运行时策略表单）；公开强白名单接口 `GET /api/config/h5-preview/verify` 通过与 `installation_id` + `ADMIN_JWT_SECRET` 绑定的 HMAC-SHA256 校验后台 `previewType=admin` 临时令牌（15 分钟 TTL，不改动 Android/PC 客户端同步桥接契约）；管理接口挂载在 `/api/admin/business-pages/*`（`services/businessPagesService.ts` 与 `services/businessDomainReplaceService.ts`），支持域名规范化保存、远程 `/h5/pages-manifest.json` 代理与本地构建产物 `web-h5/pages-manifest.json` 回落、以及对侧栏/九宫格、公告（提前预审 HTTPS 阻断以免部分写入）、动态配置（`type="url"`）与 `discover.url` 的先预览 Diff 后事务/批量替换。

## 实时通信

- 实时通信模块：`server/src/realtime/` 使用 Socket.IO 绑定 HTTP server；一起听接口挂载 `/api/listen-together`，在线态以内存权威（`server/src/db/listenTogetherStore.ts`）、生命周期与成员历史写入 SQLite（`listen_together_room_records` / `listen_together_room_members` 表）；重启不恢复在线房间，只关闭遗留记录。人数上限读取动态配置 `listen_together_max_people`，仅 `/api/listen-together/config` 默认明文开放。创建房间接口默认不覆盖用户已有房间，客户端确认替换时才传 `replaceExisting=true` 由服务端先退出旧房间再创建。一起听房间队列不存服务端，`listen:queue` / `QUEUE_EVENT` 校验成员/房主/成员操作权限并按 DTO 白名单转发，不持久化队列。云盘 `cloud` 使用共享 UUID，各设备自行取链；歌曲规范化统一清空 URL、剔除本机路径，禁止 `local`，快照、增量和 ADD_AND_PLAY 复用同一校验。

## 接口文档与验证

- 萤火贡献榜返回已登录用户可见的 TOP10，昵称继续脱敏，`avatarUrl` 复用账号公开头像解析 `publicAccountAvatarUrl`；不返回独立用户 ID、联系方式、凭据。头像配置不可用时回退系统默认头像。

- [发现页配置](../apidoc/config/getDiscover.md)公开响应附带 `businessH5`。只有 URL 同源于配置的业务域名（未配置时使用官方站点）且路径属于 `/h5` 才启用业务标记，普通网页与本地模板沿用同一响应契约。

- 服务端接口文档与索引规范：服务端接口文档存放在 `server/apidoc/`，按模块分目录维护（如 `user/`、`config/`、`device/`、`sync/`、`shares/`、`listenTogether/`、`feedback/`、`faultReports/`、`analytics/`、`admin/`、`system/`、`common/`），统一索引为 `server/apidoc/index.md`。任何新增、修改、重构或删除（CRUD）服务端接口的改动，必须同步更新对应模块下的文档文件（如 `server/apidoc/<module>/<apiName>.md`）及 `server/apidoc/index.md` 索引链接与描述，确保接口定义与文档始终保持一致。
- 服务端改动至少运行 TypeScript 构建，并按影响面检查相关接口。
- 后续所有新增或改造的分页接口统一使用 `offset`、`limit` 获取，返回：`{ code, msg, success, data: { list: [], total, offset, limit, hasMore } }`。
- 公开版本历史与详情接口：`/api/config/releases/history`（支持 `platform=all|pc|desktop|android`、`offset`、`limit` 倒序分页，返回统一分页结构）和 `/api/config/releases/detail`（支持 `platform=pc|desktop|android`、`version=latest` 或忽略前导 `v` 匹配具体版本），均纳入强制明文白名单与简单 IP 限流（`release-query` 60 秒 60 次）；旧全量 `/api/config/update-history` 已移除。管理端 `/api/admin/update-history` 同步改造为统一分页接口并附带 `isCurrent`；新增 `GET /api/admin/update-history/export?format=json|csv` 导出未删除的全量发行记录（`deleted_at IS NULL`）。相关只读查询与导出逻辑拆分在 `db/updates/updateHistoryQueryStore.ts` 与 `services/releaseHistoryService.ts`。

## SQLite / MySQL 5.7 独立部署、安装与复制

- Server 支持 `DB_TYPE=SQLITE|MYSQL`（缺省 SQLITE），`PISA_APP_DB_PATH` 指向 SQLite；MySQL 5.7 通过 `MYSQL_URL` 连接，不允许连接失败自动回退 SQLite。Node 版本要求 `>=22.16.0`。
- 数据库访问层为 `src/db/core/` 的异步 DbClient；Store/Service/Route 必须 await 结果，事务必须绑定同一连接；不再在模块 import 阶段调用未初始化的数据库。
- `DB_TYPE` 唯一选择运行库；不依赖本机迁移记录、旧 `activatedMysql` 或连接串指纹，也不禁止切回 SQLite。另一引擎仅在复制时需要配置。
- MySQL 5.7 建表定义在 `src/db/schema/mysql/`，空专用库可直接建表；`schema_migrations` 当前 v16，已有 v1 库先补 v2 安装元数据，再依次进行 v2→v3 官网域名统计、v3→v4 同步日志保留下限、v4→v5 歌单封面资源、v5→v6 歌曲下载统计与配额、v6→v7 反馈归属字段（`feedback.user_id` / `device_kind` / `device_id` 与历史 `serverDeviceId` 回填，`feedbackMigration.ts`）、v7→v8 侧栏菜单、v8→v9 公告投放、v9→v10 VIP 等级与兑换码、v10→v11 用户权限（`user_permissions`，`userPermissionMigration.ts`）、v11→v12 每日签到（`user_checkin_states` / `user_checkin_logs`，`checkinMigration.ts`）、v12→v13 播放取链缓存（`music_link_cache`，`musicLinkCacheMigration.ts`）、v13→v14 取链缓存统计（`music_link_cache_stats`）、v14→v15 下载授权（`music_download_plans`）、v15→v16 反馈回复字段（`feedback.reply_content` / `reply_images` / `replied_at` / `reply_read` / `remark` 与 `idx_feedback_status_read`，`feedbackReplyMigration.ts`，只加列加索引不改历史状态）增量升级。DDL 意图逐步记账，失败阻断业务启动，同任务可幂等续迁；全部结构校验通过才标记 applied。不在生产启动执行破坏性删表，也不以整包DDL哈希相等代替版本升级。
- SQLite 启动升级必须在执行 `CREATE_SQL` 前为已存在的 `feedback` 补齐新索引依赖的列（包含历史 status/processed_at、v7 归属字段及回复字段 `reply_content` / `reply_images` / `replied_at` / `reply_read` / `remark`）；空库由基线建表，索引创建（含 `idx_feedback_status_read`）与历史设备回填留在后置迁移，重复启动保持幂等。定向回归见 `src/db/schema/sqlite/feedbackStartup.spec.ts`，不得通过重建旧表或删除数据规避缺列错误。
- 安装标记为库内 `app_installation`，与Schema账本分离；首管、默认配置和标记事务提交。已有管理员库兼容补标记，无管理员走安装令牌保护的向导；接口为 `/api/setup/status`、`/api/setup/complete`，参见[安装文档](../apidoc/system/setup.md)。
- 未安装/复制未完成的库禁止业务HTTP和Socket，不开放重新接管失败目标。管理员及用户JWT绑定安装身份，旧token需重新登录；完整副本保留源身份。
- Admin「系统设置 → 数据迁移」调用 `/api/admin/database-migration/*`；`src/operations/` 支持SQLite↔MySQL全量覆盖。先排空源写入、备份源与目标，再事务替换及逐表摘要校验；目标须停止其他服务写入。不复制Schema账本或文件资产，未知非空数据禁止静默丢弃。
- `sync` 成功恢复源库，`switch` 成功保持维护等待手动改env重启；失败保留备份和报告，目标库持久化 `incomplete`。重试从头执行；离线备份恢复入口为 `scripts/restore-database-backup.cjs`。
- 运行记录存于 `server/data/operations/`，维护状态按引擎与安装身份隔离，不读取旧全局 `state.json`。SQLite备份包含WAL，MySQL导出为含原始DDL的便携SQLite。详见[复制与恢复文档](../apidoc/databaseMigration/overview.md)。
- 隔离验收命令为 `pnpm --dir server verify:databases`；只创建随机测试MySQL库和项目内临时文件，不写env业务库。旧记录人工清理脚本为 `scripts/sql/cleanup-legacy-migration-metadata.sql`，当前Schema与安装标记必须保留。
- 静态 Schema 校验命令：`pnpm --dir server verify:mysql57`；不能替代在真实 MySQL 5.7 上执行 DDL/迁移及人工业务验收。不要把备份 .db 放入公共静态目录，也不得提交 .env 真实密码。

## 官网域名访问统计

- 同源反代保留原始 Host（如 `proxy_set_header Host $host;`），`utils/websiteDomain.ts` 规范化域名，不信任 X-Forwarded-Host，不配置白名单。无效/历史域名使用空串，不从 Referrer 猜测。各节点共享数据库与 `ANALYTICS_HASH_SALT`。
- `/api/analytics/page-view` 明文采集，Service/Store 同事务写入事件 UUID 幂等 PV 和每日每域名访客 UV；旧 site-visit 仅写 UV。PV 位于 `site_page_view_records`，UV 唯一约束为 `(visit_day,domain,visitor_hash)`，下载原有推广归因事务透传域名。三类明细按分析保留期清理。
- Admin `GET /api/admin/website-records/stats` 按 7/30/90 天与可选域名返回零填充趋势、汇总、域名排行及页面 PV 排行；列表增加 domain/startDay/endDay 筛选。Dashboard 统一累计日 UV，允许同人跨域重复。官网普通 PV 与 App 推广归因独立，Android/PC 契约不变。
- 升级发布先停各节点写入并备份，完成当前 Schema v5（含 v3 官网统计、v4 同步保留下限）后发布官网；禁止旧 Server 与新同步清理流程长期混跑。复制表清单与恢复默认值保留新增 domain/PV；静态 DDL 校验不能替代真实 MySQL 5.7 升级与多域名验收。

## 账号收藏同步

- `/api/sync/changes` 按 route → `services/syncService.ts` → `db/syncStore.ts` 分层；服务层接入 `sync.maxChangesPerPush` / `sync.maxChangesPerPull`，负责校验、opId 过滤、同 key 合并、`baseVersion` 因果快进与 LWW 裁决、canonical no-op，并返回 `serverTime`、`logFloor`、`conflicts`、`appliedItems`、`rejectedItems`；Store 负责用户行锁、原子批量版本分配和批量持久化。参数错误 400，快照过期 409，数据库错误 500。
- Schema v4 新增 `users.sync_log_floor`（最后裁剪版本；since==floor 仍可增量），SQLite 与 MySQL 启动增量升级，MySQL 失败保留账本阻断启动。复制描述符包含 floor 默认值 0，保留历史源兼容。
- 新端 GET `protocol=2` 使用 `snapshotVersion` / `cursor` / `hasMore`，快照页在用户行锁内读取；版本变化返回 409 重启累计，末页才对账和推进游标。旧端一次返回包含墓碑的完整快照 changes，避免分页循环。收藏时间 `favoritedAt` 契约见[跨模块同步](../../agents/CROSS_MODULE.md)和[接口说明](../apidoc/sync/getSyncChanges.md)。
- `services/syncCleanup.ts` 启动后每小时检查每日门禁，参与维护排空；默认清理 90 天前且超出每用户最近 1000 条的连续日志前缀，并原子推进 floor；applied_ops 保留 30 天，实体及墓碑长期保留。运行时策略为 `sync.logRetentionDays`、`sync.logMinimumEntries`、`sync.lwwEnabled`。客户端未来时钟限制为当前+5分钟，相同 no-op 也推进冲突时钟。
- 聚焦验收 `pnpm --dir server verify:sync`：内存 SQLite + 配置可连接时随机隔离 MySQL 库；不会使用业务库，连接失败不回退。只跑 SQLite 可在构建后执行 `node server/scripts/verify-sync.cjs --sqlite-only`。

## 歌单同步扩展策略

- `syncPayloadPolicy.ts` 负责sortOrder/coverResource/coverPreset受限合并与LOCAL白名单，`syncChangePlanner.ts` 在用户锁事务权威快照上累计有效操作、处理父墓碑及派生子墓碑；syncService协调LWW/no-op/版本及Store落库，不更改protocol=2或Schema。
- 歌曲排序由 `services/librarySortSync.ts` 校验和组装，复用账号锁与实体版本。`library_sort_part` 暂存在 user_sync_items 的保留类型（版本 0），禁止进入快照、日志和常规统计，随历史清理过期。旧端增量末页使用可见版本。详见[排序推送](../apidoc/sync/pushSyncChanges.md#歌曲排序)。
- 扩展缺省保留、null显式清除；delete不merge。父删子墓碑与items/log/clocks/applied_ops同事务，派生项占版本不占输入accepted。LOCAL仅允许UUID作用域的安全歌单曲目占位；完整字段限制见[推送契约](../apidoc/sync/pushSyncChanges.md#歌单扩展与-local-占位p1)。资源形状由策略校验，归属/ready/对象uploaded及权威URL由playlistCoverSync在同步事务内校验；无可用资源400整批回滚。

- Admin 用户管理 `GET /api/admin/users/default-avatar`、`POST /default-avatar/upload-token`、`POST /default-avatar/complete` 支持默认头像预览与替换，复用 Admin JWT 和小文件公开 OSS 上传协议（七牛/R2），JPEG ≤256 KiB、长边 ≤1024px；核验后登记系统所有的 account-avatar 文件并将文件 ID 保存至私有运行配置 `auth.defaultAvatarFileId`。`avatar_key=default` 保持共享标识，不逐用户改写、不影响自定义头像；旧静态路径附版本号并 302 跳转 OSS，未配置时回退包内 JPG；当前默认头像禁止删除。

## 用户歌单封面资源

- 用户JWT接口`/api/playlist-covers/upload-token`、`/complete`、`/:resourceId`，Service/Route/Store独立；按小文件策略直传，旧客户端保留七牛 POST。受控 key 绑定账号/歌单/uploadId/editGeneration，核验 JPG/PNG/WebP 的实际文件大小、格式与尺寸（最多 5MiB）（单边8192、3200万像素），不访问客户端URL。complete仅建立资源，不改权威歌单。DTO见[接口说明](../apidoc/playlistCovers/overview.md)。
- Schema v5：`playlist_cover_resources`共用上传会话+资源生命周期行，`playlist_cover_refs`支持同用户多歌单共享；物理账本复用`file_records(playlist-cover)`，token返回前原子登记pending。SQLite appDb/baseline/runner及MySQL5.7增量DDL账本与结构验证全覆盖；复制/恢复纳入新表，历史v4缺新表补空。
- sync最终胜出项同事务处理权威cover/共享引用，缺字段保留、null解绑、父删释放、no-op验证；资源不可用400，不能任传key。最后解绑或从未引用超过七天、上传token过期后，由既有syncCleanup每日门禁/维护排空有界清理。事务认领deleting+引用复核防并发重引用，612幂等；失败/中断五分钟lease后可重试，保留错误和对象账本。Admin文件删除沿用同一保护。
- 删除用户先在用户锁事务中清引用、撤销资源/会话owner_user_id，再删除身份；保留资源与file_records以七天回收物理对象，不能用用户FK cascade丢弃回收记录。跨数据库复制不传七牛对象，副本不得与源同时启用维护清理。

## 客户端播放与下载取链 (Schema v13–v15)

- 已开放播放的音源由 `routes/musicLinks.ts` → `services/musicLinks/` 处理。启动配置按平台公布可切换音源，默认不启用。代理沿用音源原有响应结构，Server 移除内部参数后签名请求上游，鉴权及音源能力校验先于缓存读取。见[接口](../apidoc/music/playbackProxy.md)。
- 酷狗自动换源策略由 `config/playbackSourcePolicy.ts` 管理（配置键 `songPlayback.sourceFallbackPolicy`，默认关闭），经 `systemConfigStore.ts` 注入 `/api/config/bootstrap` 的 `playbackSourceFallback` 字段，后台通过 `routes/adminSongPlayback.ts` 的 `GET/PUT /source-fallback-policy` 读写。
- 号池巡检与下载奖励结算由 `services/musicCredentials/contributionJobs.ts` 的 `CREDENTIAL_VIP_CHECK`（`credential-contribution-check`）按北京时间每日在基准小时的前后 30 分钟内随机执行。默认窗口 03:30–04:30，基准 0 时限定在 00:00–00:30。同一日与同一基准小时使用同一随机分钟，成长值按基准整点独立结算。先按账本结算已到期的成功调用及待重试奖励，停用、失效、撤回或删除账号时仍保留这部分结算资格；历史按已有策略快照计算，已发放记录幂等。之后巡检启用账号，校验通过后才适用零调用日保底。入库后平时不主动校验、不因 `valid_until` 到期自动失效；确定无效直接禁用通知，首次 `unknown` 保留启用并在 `retryMinutes`（默认 10 分钟）后复试一次，复试仍不健康则禁用通知并记录中文原因与上游明细。
- Admin 取链缓存概览通过 `services/musicLinks/stats.ts` 汇总北京时间今日、昨日的分音源小时统计，历史累计来自持久化的缓存键计数。口径见 [取链缓存管理](../apidoc/admin/musicLinkCache.md)。
- KG 播放及下载需要回源时，共用 `kgRegistration.ts` 获取的 `dfid`。默认从 `kgBaseUrl` 下的 `register/dev` 签名获取，存入 `runtime_configs` 内部记录，同一注册端点及签名配置下可跨重启复用。Admin 缓存管理的 `linkCache.kgDfid` 可手动覆盖。自动注册值只添加到回源请求，不改变链接缓存键；手动 DFID 改变则隔离缓存键。热点 Redis 通过环境变量 `MUSIC_LINK_REDIS_URL` 配置；首次迁移只在数据库缺失手动 DFID 时读取旧环境变量。
- 内存和可选 Redis 缓存取链响应，命中后先探测媒体状态。非 2xx 时按缓存版本刷新。酷狗、汽水、咪咕和 5sing 复用 SQLite/MySQL `music_link_cache` 按键持久化，并在 JSON 中保存音源以便按各自 TTL 预热。旧记录按酷狗处理。有效期限制为 1～43200 分钟（30 天），长时效音源缺省 720 分钟，旧酷狗天数按分钟换算并截到上限。上游更早过期时优先，缓存独立于下载额度流水。
- 缓存统计逐键累加请求与命中次数，保存在 SQLite/MySQL 的 `music_link_cache_stats`。通过 Admin 音源配置查询总体命中率和命中 Top 10，探测失败换新链接的请求计为未命中。
- 下载 v2 先预检并保存批次任务，发放完整且探测可用的 URL 前在同一事务核验任务与权限、扣额度、保存实际档位。关闭 `linkCache.probeEnabled` 时，下载取链同时跳过完整音频与媒体可达性检测，直接发放提取到的链接并按规则扣次。发放记录持久，重取不重复扣。停用新版下载灰度只阻止新批次，已有任务保留原发放入口。

## 歌曲下载统计与配额及兑换码 (Schema v6 / v10)

- Schema v6 新增 `song_download_quota_states`、`song_download_batches`、`song_download_records` 三表；Schema v10（`songDownloadV10Migration.ts`）扩展 `users.vip_level`（默认 1，随 `PublicUser.vipLevel` 下发供客户端内部权益匹配，界面不展示等级名）、`song_download_quota_states.extra_balance`、`song_download_batches.regular_charged_count` / `extra_charged_count`，并新增 `song_download_vip_tiers`、`song_download_extra_logs`、`redemption_codes`、`redemption_logs` 四表，同步纳入 `runner.ts`、`songDownloadValidation.ts` 与 `operations/migrationEngine.ts` 复制/恢复校验。
- 客户端路由 `/api/song-downloads/*`（`routes/songDownloads.ts` → `services/songDownloadService.ts` → `db/songDownloadStore.ts`）必须携带有效 `x-pm-device-token`（`401` 不降级）；已登录账号按 `user` 共享配额，未登录游客按 `device` 隔离并下发 `isGuest` / `extraRemaining`。四档优先级：`账号/设备独立覆盖 > 有效 VIP 等级档位(1..N) > 大众用户 > 游客设备`。
- 下载换源 V3 由 `services/musicLinks/downloadFallback/` 处理 KG 在线下载，默认关闭。默认同档顺序 KL/KW/WY/QQ/KG，KL 由支持该来源的客户端在预检声明。预检冻结策略和映射，事务锁定首次授权的资源。播放换源由启动配置中的 `sourcesWithKgLite` 兼容下发。协议见 [歌曲下载](../apidoc/songDownloads/overview.md)。
- 预检 `POST /api/song-downloads/v2/prepare` 不扣次，每次成功下载取链以独立发放 ID 扣次，在同一事务内按北京时间（`utils/beijingTime.ts`）复位过期日/周（周一 0 点）/月（1 号 0 点）计数器；先扣常规配额，不足部分从 `extra_balance` 抵扣（消耗的额外次数不计入日/周/月/总已用）。
- 游客与大众档位默认配额、新注册赠送额外次数及单次批量下载上限由 `runtime_configs`（`songDownload.guest*Limit` 2/10/30/30、`songDownload.standard*Limit` 10/100/1000/-1、`songDownload.registerGiftExtraCount` 10、`songDownload.standardBatchLimit` 10、`songDownload.vipBatchLimits` `{"1":100}`）维护，并通过 `bootstrap.batchDownload` 下发客户端做本地批量下载校验（服务端预检同时校验批量上限）；VIP 档位 `1..N` 存 `song_download_vip_tiers`。管理端路由挂载 `/api/admin/song-downloads/*`（含 `/tier-policies`）、`/api/admin/users/vip/resolve|batch`（`db/adminUserStore.ts`，支持时间叠加与自动升档）及 `/api/admin/redemption-codes/*`（`db/redemptionStore.ts`）；客户端兑换挂载加密 `POST /api/redemption-codes/redeem`（IP 60 秒 20 次限流）。个人记录 `GET /api/redemption-codes/history` 仅使用 JWT userId，复用成功核销表及用户时间索引，标准分页与服务端脱敏，不改变数据库；H5 通过现有业务接口授权。
- 每日签到模块（Schema v12，`db/checkinStore.ts` → `services/checkinService.ts` / `adminCheckinService.ts` → `routes/checkin.ts` / `adminCheckin.ts`）：配置存 `runtime_configs` 的 `checkin.config`（`adminVisible: false`），支持开关、同设备每日限签账号数及第 1~7 天连签循环阶梯奖励（`extra_quota` 复用 `adjustExtraQuotaInTx` 写入 `sourceType: "daily_checkin"`、`vip` 复用 `applyVipGrantInTx` 顺延叠加或 `both`）；客户端接口为加密 `GET /api/checkin/status`、`POST /api/checkin`（需用户 JWT + `x-pm-device-token` + IP 60 秒 20 次限流）与 `GET /api/checkin/history`（统一分页），管理端接口为 `/api/admin/checkin/config|stats|logs`。

## 用户级下载权限 (Schema v11)

- Schema v11 新增 `user_permissions` 表（`user_id` 主键、`download_mode` 三态 `inherit|allow|deny`、`remark`、`updated_at`；SQLite `userPermissionSchema.ts`、MySQL 5.7 `mysql/userPermissions.ts`、增量迁移 `userPermissionMigration.ts`），同步纳入 `runner.ts`、`migrationEngine.ts` 复制校验与 `adminUserStore.ts` 硬删用户事务清理。全局默认开关由 `runtime_configs` 的 `userPermission.downloadDefaultEnabled`（默认 `true`，`adminVisible: false`）维护。
- 裁决优先级：**账号单独配置（`allow`/`deny`）> 全局默认开关**；未登录游客直接跟随全局默认开关。全局一键开启/关闭不清空已有账号单独配置；禁止下载时覆盖所有音源（含 `cloud` 网盘），`startup`/`desktop-startup`、`GET /api/config/bootstrap` 与加密接口 `GET /api/config/user-permissions` 均通过 `applyUserPermissionsToBootstrap` 在响应副本上同步下发 `userPermissions.downloadEnabled` 并在禁用时移除 `musicSources.sources[*].capabilities` 的 `"download"`（不污染共享配置）。`acquireDownloadQuotaTx` 在事务内强制校验 `resolveUserPermissions(input.userId, tx)`，拒绝时返回 HTTP `403`。管理端路由挂载在 `/api/admin/user-permissions/*`（`routes/adminUserPermissions.ts` → `services/userPermissionService.ts` → `db/userPermissionStore.ts`）。

## 侧栏动态菜单 (Schema v8)

- `builtinItems` 的 `kl_auto` 由服务端统一补齐，缺省关闭，双端从既有启动接口及侧栏菜单接口读取。支持名称、图标、颜色覆盖，配置仍存于 `sidebar_menu_config`。见 [接口契约](../apidoc/config/getSidebarMenu.md)。
- Schema v8 新增 `sidebar_menu_config`（`id=1` 单行配置 JSON）与 `sidebar_menu_icon_uploads`（七牛上传会话）两张表（SQLite `sidebarMenuSchema.ts`、MySQL 5.7 `mysql/sidebarMenus.ts`、增量迁移 `sidebarMenuMigration.ts`），同步纳入 `runner.ts` 与 `migrationEngine.ts` 复制/恢复校验。
- 存储与业务边界：`db/sidebarMenuStore.ts` → `services/sidebarMenuService.ts` → `routes/adminSidebarMenu.ts`（管理端 `/api/admin/sidebar-menu*`）与 `routes/config.ts`（客户端 `GET /api/config/sidebar-menu?schemaVersion=2` + `services/startupService.ts` `executeAndroidStartup` 并行聚合返回 `sidebarMenu`）。配置兼容旧版单区块结构并升级为 `builtinItems`（内置固定项显隐、名称和图标覆盖）+ 有序多区块 `listSections` + 宫格 `gridSection`（`columns` 固定为 4，旧三列配置及旧管理端三列提交统一归一为四列，随两端启动接口下发），同时通过 `schemaVersion >= 2` 隔离旧客户端（`< 2` 返回空壳防崩溃）。
- 图标支持 `default`（仅内置项）、`none`、`image`（七牛上传 `file_records.usage_type='sidebar-menu-icon'` 并维护 `referenced_by` 删除保护，或 HTTPS 直链）、`svg`（剥离脚本与外部引用的安全 `<svg>` 源码）与 `preset`（预置图标 key）；入口支持 `web` / `fullscreen_web` 与 13 项 `app_action` 原生跳转；一次性红点通过 `badgeVersion` 控制重新触发语义。

- 定时红点规则（2026-11-30）：`badgeRule` 为 item 级字段（横栏与宫格 item 均下发），`mode` = `off` / `always` / `scheduled`，`period` = `hourly` / `daily` / `weekly` / `monthly`，`startMinute` / `endMinute` 为周期内分钟窗口（`0..44640`，结束为 `0` 表示到周期结束），一律按 UTC+8 起算（与 `utils/beijingTime.ts` 口径一致）。服务端在 `db/sidebarMenuStore.ts` 做读取宽松归一、`services/sidebarMenuService.ts` 做写入严格校验并透传，**不计算红点显隐、不设定时任务、不感知入口承载的业务**；`schemaVersion` 保持 2，旧客户端忽略未知字段并回退 `badgeType`。判定与自刷新由两端自行完成：`scheduled` 从周期起点显示、本周期点击后隐藏、下个周期自动重现（`always` 常显不消除），点击消除键由客户端本地保存，服务端不存储、不感知；完整字段与周期口径见[侧栏菜单接口](../apidoc/config/getSidebarMenu.md)。

## 公告投放（Schema v9）

- 公告协议版本由服务端管理，历史为 1，新建为 2。SQLite 与 MySQL 5.7 增量补齐公告协议及投放配置，保留公告 ID、图片引用和历史回执。
- 公开 GET 和双端冷启动共用投放判断，按请求支持的公告协议上限、App 版本和平台过滤。管理端保存及升级规则见[公告 API](../apidoc/config/getAnnouncements.md)。

## 发现页原生布局（Schema v30）

- Schema v30 新增 `discover_native_config`（`id=1` 单行配置 JSON）与 `discover_image_uploads`（对象存储上传会话）两张表（SQLite `discoverNativeSchema.ts`、MySQL 5.7 `mysql/discoverNative.ts`、增量迁移 `discoverNativeMigration.ts`），同步纳入 `runner.ts` 与 `migrationEngine.ts` 复制/恢复校验。
- 存储与业务边界：`db/discoverNativeStore.ts` → `services/discoverNativeService.ts` & `services/discoverImageService.ts` → `routes/adminDiscoverNative.ts`（`/api/admin/discover-layout*`）与 `routes/config.ts`（`GET /api/config/discover` 保留 `url`、`updatedAt`、`businessH5` 兼容旧端并追加 `nativeLayout`）。
- 图片资产登记为 `file_records.usage_type='discover-image'`（七牛/R2 公开桶直传，前缀 `pisamusic/discover/{slot}/{uuid}.{ext}`，JPG/PNG/WebP 且 ≤10MB），受 `referenced_by` 删除保护；`PUT /api/admin/discover-layout` 保存后自动容错清理失去引用的旧图；`businessDomainReplaceService.ts` 的 `discover` 替换目标同步覆盖已持久化原生布局中的 `open_url` 动作。接口见 [GET /api/config/discover](../apidoc/config/getDiscover.md) 与 [Admin 发现页配置](../apidoc/admin/discoverLayout.md)。

### 音源凭据池基础（Schema v18）
- 凭据调用次数只累计真实回源 HTTP 200 且业务取链成功、媒体 URL 校验及已启用探测成功的调用；失败仅更新独立失败次数与健康状态。缓存命中不计次，旧 `request_count` 读取按 `success_count` 兼容，下一次回源同步旧列。

- KG/WY/QQ 托管凭据使用 music_source_credentials 与 music_source_credential_logs，SQLite 与 MySQL 5.7 Schema v18 同步升级，备份复制保留密文。
- 独立部署密钥 MUSIC_CREDENTIALS_KEY 必须为 64 位十六进制；不得明文回退或写入日志，跨实例及恢复必须使用原密钥。
- db/musicCredentialStore.ts 负责持久化、脱敏与 revision CAS；services/musicCredentials/ 负责 Cookie 原文校验、请求字段覆盖、加密及账号选择。Admin 管理入口为 /api/admin/music-credentials；KG/WY Server 取链直接请求对应子服务并注入托管账号，官网试听共享 resolveMusicLink。其他业务直连不变。KG/WY/QQ 刷新走账号绑定定时任务，详情见后文和接口文档。
- 托管账号管理列表支持关键词、来源、登录方式、健康状态、启用状态组合筛选，先筛选再分页。关键词只匹配账号和投稿人公开元数据。见 [音源凭据管理](../apidoc/admin/musicCredentials.md)。
- Admin 凭据检测由 `services/musicCredentials/diagnosticUpstream.ts` 查询 KG/WY/QQ 本人登录状态及资料。KG 基础资料优先使用 music-service 的 `/kg/user/info`，QQ 使用 `/qq/` Python 直连。内部 `runtime_configs` 保存最近的脱敏摘要与独立加密的上游响应，绑定账号、凭据版本和检测时间，并随账号删除清除。原始响应仅由 Admin 检测结果接口读取。检测不参与取链计数、健康状态更新或投稿授权。
- 上游若要求旧代理的 x-key，部署时配置 MUSIC_PROXY_UPSTREAM_KEY；该值只作为上游请求头发送，不下发客户端。托管媒体链接通过现有探测验证后共享缓存；无法匿名访问的链接不进入共享缓存。

- QQ 托管账号复用现有凭据表，默认轮询（qqMode），仅 Server music-service 取链 POST 注入 Cookie；其他 QQ 接口维持原路由与客户端凭据。刷新逻辑位于 services/musicCredentials/qqRefresh.ts，按最新版 QQMusicApi 协议直接请求 QQ 音乐登录服务，更新 qm_keyst/qqmusic_key，失败保留原值。手动及定时刷新共用 CAS 与租约；无需新增服务或 Schema 版本。真实平台联调未执行。

- 酷我 W 搜索改由 `services/musicProxy/kuwoSearch.ts` 直连官方搜索 API，`GET /api/music/v2/kw/song/search` 使用 offset/limit 及标准分页响应；官网共用该 service。WN 仍走 music-service，播放与下载保持统一取链。旧 kwBaseUrl/kwProxyUrl 仅作历史配置兼容。详见 [酷我搜索](../apidoc/music/kuwoSearch.md)。

H5 动态代理权限由 runtime_configs 内部 h5.apiProxyPolicy 管理，默认关闭；管理接口版本冲突返回 409，客户端通过 /api/config/h5-api-proxy 获取策略。禁止向 H5 暴露原生 bootstrap 的签名及内部配置；业务按需新增独立接口，不维护专用聚合启动配置。新 H5 业务数据接口统一使用 `/api/v1/biss/**`，在 `src/routes/businessApi.ts` 装配业务模块，模块通过 `BusinessApiRegistry.register({ name, description, method, path, auth }, ...handlers)` 同时注册路由和 Manifest。`path` 为相对前缀的小写精确路径，必须提供中文名称和描述；`auth` 为宿主推荐凭证模式，不替代服务端业务鉴权。禁止绕过注册器直接挂载新业务路由、自动授权前缀或创建占位接口；已有接口不迁移。业务页面 Manifest v2 透传经校验的 `apiCalls`（method、path、可选 query），旧版或无效声明保留为未知；远端页面清单只声明依赖，不能作为鉴权模式或自动授权依据。详见 ../apidoc/config/h5ApiProxy.md。

- Schema v20：新增游客播放用量与预占表，SQLite/MySQL 同步，默认每设备累计 5 次成功取链（含缓存命中）；预占有效期 120 秒，失败释放。策略独立于下载，Admin `/api/admin/song-playback/policy` 动态配置。详见 [播放计次](../apidoc/music/playbackProxy.md#游客播放计次)。

- FAQ V2 使用 Schema v41。`faqV2Migration.ts` 保留 v40 指纹和旧 HTML/图文，回填 V2 内容并创建 `qa_user_questions`、`qa_comments`。`routes/clientQa.ts` 使用默认加密，写入限流且要求登录。`qaQuestionService.ts` 执行私有答复、公开与撤下事务。`qaCommentService.ts` 归一主楼、脱敏隐藏评论并检查条目权限。旧 BusinessApiRegistry 仅读取 `scope=all` 的已公开条目。图片生命周期继续由 `faqImageStore.ts`、`faqImageService.ts` 和 `file_records` 管理。详见 [FAQ](../apidoc/faq/overview.md)。

- FAQ 批量创建 `POST /api/admin/faqs/batch`：仅文字问题，每批1~5条、明文 JSON ≤512KiB，复用 normalizeFaq 与独立事务，返回逐项结果。相同 UUID/内容幂等，冲突不覆盖；verifyOnlyIds 仅核对待确认记录，未找到返回单项404，禁止自动恢复删除记录。详见 [FAQ](../apidoc/faq/overview.md#批量添加与-markdown-导入)。

## 账号注册与验证码防刷

- Schema v28 为 `users` 增加性别、生日、个性签名和账号封禁字段，另预留 `display_name`。SQLite 和 MySQL 5.7 保留存量账号正常状态，MySQL 升级沿用版本账本和历史指纹。性别、生日及个性签名通过本人资料接口读写。
- `userAccountPolicy.ts` 统一封禁规则，Admin 通过独立接口更新账号状态，登录、用户 JWT、启动聚合和 Socket 鉴权复用状态。应用中的实时连接在封禁后主动断开，数据不删除。见[账号契约](../../agents/CROSS_MODULE.md#账号权益与同步)。
- 认证发送、注册、登录及验证码重置接口必须验证现有 Device Token；注册限制按平台与指纹统计独立历史，默认 2 个，由运行配置 auth.deviceRegistrationLimitEnabled / auth.deviceRegistrationMaxAccounts 控制。删除用户或设备不恢复历史额度，既有账号登录不扣额度。登录及启动/设备上报建立用户设备多对多关联。
- Schema v22 新增账号防刷表，验证码发送采用持久化滑动窗口：用户、设备、IP、联系人任一维度 60 秒 1 次、30 分钟 5 次；供应商发送失败计次；验证码只保存带密钥摘要，错误尝试最多 5 次，原子消费。消费时按发送流水 ID 回填用户和已验证设备，注册与回填同事务；不按联系人批量匹配历史记录。限流短期记录沿用每日维护任务清理，注册历史不清理。配置及代理链上线核对见 [账号防刷契约](../apidoc/user/authGuard.md)。

- 取链日志 Schema v23 独立表 `music_link_logs`，播放、下载及官网取链开始插入、结束更新；并发合并使用共享操作诊断快照，身份与计次独立。`musicLinkLogs.retentionDays` 默认 7、范围 1~90；按小时分批自动清理，管理员可清理 N 天前或仅保留北京时间今天。日志详情仅 Admin JWT 可访问、no-store；媒体 URL 保留完整，响应仅保留白名单诊断字段，不记录认证凭据。`linkCache.probeEnabled` 默认 true，关闭仅跳过业务媒体可达性探测，仍保持可信 URL 校验、有效期及配额语义；独立健康探测不受影响。接口见 [取链日志](../apidoc/admin/musicLinkLogs.md)。

## 多音源一起听（2026-12-01）

- `listenTogetherTypes.ts` / `listenTogetherValidator.ts` 统一允许 kg、wy、kw、cloud、qq、soda、migu、qianqian、fivesing、bilibili、apple、jamendo、joox；不接受 LOCAL、Spotify 或未知源。房间切歌、songRef、队列均沿用同一源集合与 normalizeSong；咪咕扩展仅允许现有六个标识字段及合法值。实际播放 URL 置空，不传本地路径或凭据。无需数据库迁移或新增 Socket 事件。

## 凭据池自动审核、会员复检与贡献奖励（Schema v31，2026-12-06）

- 新增 9 张表（`contributionSchema.ts`，`music_contributors`、`music_credential_*`）及 SQLite `legacyMigrations.ts` 增量补列；`migrationEngine.ts` 纳入 v30/v31 恢复校验并兼容旧版备份。所有写入使用显式列名 `INSERT`。
- 投稿通过授予独立投稿人身份 `PublicUser.isContributor`（由 `music_credential_contributions` 有效账号实时计算），不修改付费 VIP 等级与到期时间；任一账号有效保留身份，全部失效或撤回自动撤销。
- `diagnosticUpstream.ts` 支持 KG/WY/QQ 会员校验与到期日解析（含 QQ `huge_vip_end` 与 12-05 `data.expired`、KG `parseBeijingDateTime` 冲突校验、WY `v1` 兜底），脱敏结果写入 `detail_json`；`fingerprint.ts` 对 QQ 按 `login_type` 规范化选 ID。
- 网易云 `vip/info/v2` 成功返回时，允许省略部分音乐会员产品。已返回的 `associator`、`musicPackage`、`redplus` 至少有一项，且每项均明确无会员或已到期时判定 `no_vip`。缺少全部音乐产品或有效期异常且没有有效会员证据时按 `unknown` 处理，v1 兜底只确认有效会员。
- 仅在 `musicLinks/executor.ts` 真实回源且经 `fullMedia.ts` 排除试听/切片后通过 `music_credential_usage_events` 去重计次，按北京时间每日定时任务 `CREDENTIAL_VIP_CHECK` 结算 `credential_contribution` 永久额外下载次数；失效/暂停通知使用确定性 ID 幂等发送并区分是否仍有其他有效投稿账号。
- 用户接口见 [投稿接口](../apidoc/musicCredentials/contribute.md)，管理端新增 `/pool-settings`、`submissions`、`validation-logs/:id`、`reward-logs`、`contributors`、`pool-tasks/:kind/run` 与凭据 `origin` 筛选及 `adminUserStore` 投稿人汇总，见 [凭据管理](../apidoc/admin/musicCredentials.md)。

音源凭据接口登录使用 musicCredentials/loginUpstream.ts 与 loginSession.ts，Admin 登录弹窗按音源持久化独立私有端点及短信开关，临时会话固定创建时的端点与 JWT，Cookie 按会话隔离。普通酷狗保存各环节全部有效 Cookie，刷新时保留旧字段并合并有效更新。部署使用单实例或粘性会话，短信默认关闭。

## 客户端诊断日志与策略下发（Schema v33，2026-12-07）

- Schema v33 新增 `client_log_events`、`client_log_upload_batches`、`client_log_audit_logs` 三张表（`db/schema/clientLogsSchema.ts`，SQLite / MySQL 5.7 同构，已纳入 `MYSQL_TABLES` 与 `operations/migrationEngine.ts` 恢复校验）。
- 客户端通用批量上报接口 `POST /api/client-logs/batches`（`routes/clientLogs.ts` → `db/clientLogStore.ts`）强制 `requireUserJwt` 拒绝未登录访客，按 60 秒 30 次 IP 限流、单批 <= 100 条 / <= 512 KiB、`(installation_scope, event_id)` 幂等去重、二次递归脱敏，并实时校验 `config/clientLoggingPolicy.ts` 的全局与模块策略（不合规项计入 `rejectedIds`）。
- 日志策略（`clientLogging.policy` 及历史版本）经 `systemConfigStore.ts` 注入 `/api/config/bootstrap` 与冷启动 `loggingPolicy` 字段（剔除服务端私有的 `serverRetentionDays`）；管理接口挂载 `/api/admin/client-logs/*`（`routes/admin/adminClientLogsRouter.ts`），统一 `offset`/`limit` 分页、发布/回滚即时失效 `appConfigCache` 并记录审计；`services/clientLogCleanup.ts` 每 6 小时按模块 `serverRetentionDays` 自动清理。接口见 [客户端日志接口](../apidoc/clientLogs/overview.md)。

- 萤火计划 V2 用户授权使用独立 ContributionLoginSessions（KG/WY/QQ、User JWT、授权版本、按源开放开关、限流与 TTL）；复用登录 transport、网关签名、原投稿校验/审核/加密入库与每日权益结算。新客户端不传 Cookie；现有旧投稿 API 为发布版本兼容保留。接口见 apidoc/musicCredentials/login.md。


- 号池奖励支持事务回滚式今日/昨日测试、历史未发放奖励预览与确认（每批 100 条），正式发放与额外配额流水原子落库；用户奖励历史仅返回自身已发放记录。MySQL 保存点走文本协议，定时任务保留脱敏错误码。见音源凭据接口文档。

- 定时任务 CRUD：状态/类型服务端筛选，普通周期任务按 revision 编辑。音源凭证按账号绑定唯一刷新任务，投稿确认有效后自动建任务；凭证停用、撤回或失效时同步暂停，删除凭证清理绑定任务与账号刷新历史。刷新周期支持 1 小时至 180 天，新任务默认随机 KG 20～26 天、WY 30～170 天、QQ 40～70 小时，Admin 可实时验证登录后为启用账号批量补建缺失任务。QQ 走 QQMusicApi-py，旧 Cookie 手动刷新迁移；KG/WY 保留刷新协议。酷狗会员详情原始 HTTP 502、网易账号业务码 301 判失效。详见 apidoc/admin/scheduledTasks.md。
- 待审投稿手动检查按投稿 ID 解密当前候选 Cookie，共用登录与会员探测，响应只保留白名单字段，检查结束核对候选版本。该接口不入池或推进审核状态，审核通过时重新校验。详见 apidoc/admin/musicCredentials.md。

## 播放器在线主题包 V2
- Schema v34 新增主题分类、主题、版本；采用对象存储直传临时对象、Server 校验并复制至正式私有对象、file_records 引用保护。公开目录要求 catalogProtocol=2，统一响应，下载检查当前发布状态与版本兼容性后签发 60 秒链接；详见 apidoc/playerThemes.md。
- 备份恢复兼容 v33 及更早版本缺少主题表，v34 及以上要求完整主题表；跨库复制沿用统一 Schema 表清单。专项测试 pnpm --dir server test:player-themes。

## 永久下载次数流水（Schema v35）
- 永久次数余额与业务流水必须在主库同一事务内提交；统一 appendExtraQuotaLog 写入 song_download_extra_logs 与 song_download_extra_log_meta（新流水主体内严格递增序号、稳定业务幂等键、变动前余额及管理员/批次）；旧流水只读兼容，未发生余额变动不记录。删除用户/设备先将剩余次数记为 subject_closed，再删除配额状态。
- 取链授权在 getPreparedDownloadLink 中显式传入 tx 到配额扣减、权限/配置及网盘资产复核；失败回滚。不得将每次成功取链独立计次改成每任务仅计一次。
- v35 同构增量建表，保留 v34 指纹，备份复制完整表；历史流水缺口只报告，不伪造补写。Admin 分页、汇总、详情、导出及余额对账详见 [永久次数流水](../apidoc/songDownloads/extraLedger.md)。普通诊断日志分库不在本期。

## 用户权益发放 V1

- Schema v36 主库两张业务审计表，保留 v34/v35 描述符。`services/benefitGrants/` 统一注册权益处理器；只支持 VIP、永久次数，通知禁用预留。`routes/adminUserBenefits.ts` 挂载在管理员用户路由，严格显式选择最多 500 人、必填原因、签名预览、requestId 幂等。
- `BenefitGrantWorker` 独立持久化租约，逐用户事务内复用 VIP/永久次数业务函数、写成功记录与批次计数，失败回滚后记录错误，重试只处理失败；与现有定时任务清理隔离。数据库维护接入停止与恢复钩子；记录不随用户注销删除。`benefit_grant` 流水以 record ID 防重、batch ID 追溯。
- 实库验收入口 `pnpm --dir server verify:benefits:mysql57`，仅显式本机测试连接，随机隔离库；v34→v35→v36 真实验证通过前不得认为可安全升级。接口见 [权益发放](../apidoc/admin/userBenefitGrants.md)。

- 单账号单日下载硬上限使用 `songDownload.dailyHardLimit`（默认 100），复用下载流水索引计数；预检、取链前与扣次事务检查。MySQL 最终事务在任何一致性读取前锁定用户行，SQLite 使用原有写事务，不更改 Schema。详见[歌曲下载统计与配额](../apidoc/songDownloads/overview.md)。

- 萤火活动配置 V2：独立 `runtime_configs.musicCredentials.firefly`，`fireflyActivitySettingsStore` 校验与渲染白名单变量，Admin 保存按 revision 冲突保护；`/api/music-credentials/v2/leaderboard` 服务端脱敏，V1 次数脱敏时返回空榜。`login/capabilities` 独立下发活动规则、授权正文及版本；授权会话记录实际同意版本。详见 apidoc/musicCredentials/fireflyActivity.md。

- Schema v38 新增 user_device_audit_logs，认证成功与注册拒绝记录真实设备凭证身份、安装实例、IP、时间；同指纹设备上报串行，记录首次观测及实例/属性/IP 变化，不记录凭证或原始 Android ID。90 天清理，注册历史和关系不受影响；安装实例不用于直接释放注册名额或封禁。

- 设备与账号下载周期配额同时约束常规下载，设备上限默认动态跟随当前有效账号/游客档位（含 VIP 与独立覆盖），Admin 可切换固定设备模式，设备累计使用量不随身份变化而重置；常规扣次取两主体可用额度的最小值；余额不足可用账号永久额外次数补足，额外不计入任一普通周期，仍受全局单日最大下载量（账号和设备各自累计）限制。历史设备 ID 按指纹归并，成功取链只记录一次，失败不扣次。关联账号数量仅用于审计。

- 设备实例 V2：deviceInstanceStore / deviceLegacyBatchStore 及 v38 userDeviceAuditSchema 实施签名挑战、设备归属组与历史批次人工归属，deviceDownloadQuotaStore 按归属聚合；登录注册与旧设备 ID 契约保持。详情见 [设备实例 V2](../apidoc/device/deviceInstanceV2.md)。

- 定时任务详情仅 Admin JWT/no-store 返回健康检测原始 URL，列表及日志仍脱敏；换链经 revision/租约保护事务更新加密配置并重置探测会话，保留执行流水；终态仅换链可重新启动，暂停保持暂停。
- 2026-12-10 取链缓存 V2：`musicLinks/cache.ts` 实现本地 LRU/TTL 清理、条数与估算字节双限、动态配置及 Redis 业务软上限（近似准入，不修改全局 maxmemory）；Redis 正常 miss 不读本地、断连才兜底。`cacheAdmin.ts` 提供运行统计、分页明细与分层清理，旧全量接口兼容，详见 [缓存管理接口](../apidoc/admin/musicLinkCache.md)。多实例按 15 秒读取配置，不改变配额与取链权限。

- Admin 原始记录诊断：`GET /api/admin/raw-records/:entity/:id`（见 [接口文档](../apidoc/admin/rawRecords.md)）。`services/rawRecord/` 注册用户、Android/PC 设备及验证码四类固定实体，`db/admin/rawRecordStore.ts` 按当前 SQLite/MySQL Schema 读取字段元数据并参数化查询单行；仅已分类字段参与 SQL 投影，密码哈希、验证码和未知列值禁止返回，扩展 JSON 安全过滤；不得扩展为任意 SQL/表名入口。管理员 JWT、Admin 加密、no-store；结构化运行日志记录 actor/entity/id/结果，不记录字段值。无数据库迁移。

## 数据库迁移引擎 V2（2026-12-11）

- 业务 Schema 保持 V40。MySQL 升级入口按版本注册在 `db/schema/mysqlMigrationRegistry.ts`，历史指纹保存在 `version.ts`；保留旧 DDL 意图、失败续迁和任务账本。
- `schema_migrations` 增加可空可信基线元数据。FAST 仅校验当前版本、可信指纹、未完成迁移及复制标记，FULL 每次进行结构检查；首次接入或版本变化必须先完整验证。SQLite V39/V40 逐版本执行，早期历史库按旧基线兼容。
- MySQL 常规启动的完整校验批量读取结构目录，保留旧准入对指定表的精确字段要求。生成列比较兼容 MySQL 5.7 将 `列 IS NULL` 回显为 `ISNULL(列)`。
- MySQL 迁移绑定专用连接与 GET_LOCK，SQLite 写事务覆盖迁移和账本；复制目标不继承源库可信标记。诊断不得自动修复或修改版本。
- 详见 [Schema V2](../apidoc/databaseMigration/schema.md)。当前真实 MySQL 5.7 与跨库恢复仍需隔离实库验收，禁止仅凭模拟测试直接上线。

- 功能分离部署 V1：入口按 SERVER_ROLE 分离，worker 禁止业务路由、定时任务和 Schema 迁移；共享 MySQL 与 Redis，主机统一鉴权、配额及调度。详见 [节点管理](../apidoc/admin/nodes.md)。

- Admin 原始记录 V2：扩充业务记录白名单至 35 类实体，支持已登记的单列主键 id、uuid、event_id、batch_id；所有主键和值仍参数化、表名与列名由固定注册表控制。未安全分类的 JSON、凭据、签名链接等不参与 SELECT 投影，仅显示字段名称；无数据库迁移。详见 [原始记录接口](../apidoc/admin/rawRecords.md)。

- 接口管理面板地址保存在 runtime_configs 的 interfaceManagement.url 专属配置项中，仅管理员 GET/PUT /api/admin/interface-management/config 可读写；不进入通用配置或客户端下发，不发起服务端代理请求。

- 后台登录审计：Schema V42，独立 admin_login_audit_logs；所有进入主动登录处理器的成功/失败/内部异常记录客户端及对端 IP、UA、结果和耗时，不保存凭据。写入失败不发放令牌，保留90天，见 [系统日志](../apidoc/admin/systemLogs.md)。

- 客户端音乐接口路由 V2 复用 bootstrap.musicSources 配置 JSON 与既有 Admin revision 校验；apiRouteMode 缺省 direct，apiRouteRevision 仅随模式变化递增，旧后台省略字段不覆盖。启动与 user-permissions 同源投影；不改变取链、配额、账号自有接口。见 [音源配置](../apidoc/admin/musicSources.md)。

- KL 萤火投稿复用 KG 的授权、刷新和巡检流程，但会员审核独立读取 concept 的 svip/tvip 产品及有效期；不使用主会员字段。KG/WY/QQ/KL 校验成功、失败和未知均在校验日志 detail_json 中加密保存原始响应步骤（单步 2 MiB 上限、90 天现有保留期），仅 Admin 单条详情解密；无响应保留失败步骤。独立登录配置和 kg-lite 音源地址，禁止使用标准版账号及地址兜底；自动审核按现有策略，独立 kgLiteMode 调度；完整音频回源成功 HTTP 200 才入贡献流水，缓存不入账。

## KG/KL 凭据设备绑定 V2（2026-12-12）
- KG/KL 托管凭据先选账号，再按凭据 ID、音源及账号身份加载独立设备绑定。注册使用本人授权 Cookie 和 userid，DFID 来自上游；禁止把音源级匿名 DFID 覆盖到托管账号，禁止设备失败后自动轮换。
- Schema V43 新增 music_credential_devices，DFID 加密保存并以音源+DFID 摘要唯一约束，旧库不复制全局值，历史凭据首次调用按需注册；提交、待审、审核转移、换票、检测、巡检、删除和撤回复用同一绑定。并发使用 DB CAS 与共享锁防止串号。
- MySQL V43 续迁按实际列名校验带反引号和不带反引号的主键定义。此前误报 `PRIMARY` 不匹配的失败任务沿用原账本和指纹，重新启动后核对并复用已登记的表。
- 普通接口 HTTP 502 归为不可确认；但 KG/KL `/user/vip/detail` 实际 HTTP 502（典型正文 error_code=20017）判定凭证失效。未收到 HTTP 响应和设备注册失败不直接停用 Cookie。明确凭据错误码 20017 保持兼容。匿名 DFID 配置仅用于匿名取链及公共权限查询。
- Admin 跨部署凭据迁移由 `services/musicCredentials/transferService.ts` 统一封包、验密和脱敏响应。管理员及已审核未撤回的投稿凭据保留完整 Cookie 及 KG/KL 已登记 DFID。目标库用同一 Pisa 用户身份匹配投稿人，重建投稿关系、账号身份与原授权证明，和凭据、设备、导入审计同事务保存。导入停用待验证，目标端重检后继续正常贡献。协议见[音源凭据迁移](../apidoc/admin/musicCredentials.md#音源凭据跨部署迁移)。

## 萤火全局双登录模式与本地 DFID 校验（2026-12-13）
- 全局登录模式由 `runtime_configs` 键 `musicCredentials.contribution.loginMode` 控制四态（`both` / `client_login` / `server_login` / `disabled`，兼容旧 `kg-lite` 配置），Admin 在萤火「活动配置」Tab 提供全局模式设置与生效预览。
- `/api/music-credentials/login/capabilities` 返回全局 `loginMode` 与各音源 `clientLogin`、`loginModes`、`clientMethods`、`remoteMethods`；本地直连模式目前开放 `kg` 与 `kg-lite`。
- 新版本地投稿（`clientFlow: "local_v1"` 或 `pm`/`yixi` 的 `client_login`）在 `contributeService.ts` / `kgContributionDevice.ts` 强制要求客户端自带合法 `dfid`，禁止由 Server 兜底注册；历史兼容请求保留原有逻辑。
- 已下线 `/:id/sync-state`、`/:id/sync-consent`、`/:id/sync` 客户端自动同步接口与 `autoSync` 阻断分支（保留 DB 表结构兼容迁移），所有投稿凭据统一由 Server 维护刷新，概念会员与萤火计划彻底独立。

## 动态 4 源下载音质白名单放开与旧端兼容（2026-12-13）
- `services/musicLinks/downloads.ts`（`resolveRequestedDownloadTier`）对客户端已切直连动态音质查询的 4 个音源（`kg`、`kg-lite`、`wy`、`qq`）放开静态 `bootstrap.musicSources.qualities` 下载白名单强校验，只要请求音质通过 `parseLinkRequest`、`QQ_QUALITY_PRESET_MAP`、`KG_LITE_QUALITY_VALUE_SET` 等协议与来源校验即可放行；其余音源（`kw`/`soda`/`migu` 等）与禁止下载源（`apple`）继续严格执行白名单校验。
- 为保持旧版客户端与管理端兼容，继续保留 `bootstrap.musicSources.qualities`、`/api/music/v2/:source/song/download-qualities` 及 Admin 音质目录配置，不删除历史接口。
- KG 与 KL（`kg-lite`）目录（`musicQualityCatalog.ts`）与 `kgLiteProtocol.ts` 扩展至 12 档（新增 `viper_tape`、`viper_hifi`、`dolby`、`multichannel`、`acappella`、`super`），WY 补充 `wy-level:vivid`；新增 `GET /api/admin/music-sources/quality-catalog`（`musicQualityCatalogOverviewService.ts`）供 Admin【音质目录】页面只读汇总全系统音源与枚举。

## 占位 ANDROID_ID 自动隔离、防刷策略与设备档案导出（2026-12-15）
- `services/androidDeviceIdentityPolicy.ts` 与 `deviceReportService.ts` 自动识别空/全零/全 `f` 或 `9774d56d682e549c` 等占位 `androidId`：携带 P-256 `identityPublicKey` 的客户端经两步挑战验签后按 `keyId + model` 派生独立设备指纹，并将存量绑定在旧占位桶的已验签实例及账号关系平滑迁移出来；第 1 步挑战不落库、不发可用 `messageToken`。
- 新增认证防刷策略定义 `config/authAntiAbuseConfigDefinitions.ts`：占位设备单实例限注册 1 个账号且同 IP 30 天上限 `auth.placeholderDeviceIpMaxAccounts`（默认 2）；无验签旧端在占位 `ANDROID_ID` 下禁止新注册（`DEVICE_IDENTITY_UPGRADE_REQUIRED`）。新注册赠次受 `auth.registerGiftFirstAccountOnly`（默认 `true`）、`auth.registerGiftIpMaxAccounts`（默认 `2`）、`auth.registerGiftPhoneOnly`（默认 `false`）约束。
- 每日签到默认每设备每日限签 `1` 个账号，并按 `device_kind + fingerprint` 聚合历史 `device_id` 校验；多人数公共兑换码受 `auth.redemptionSameDeviceOnce`（默认 `true`）与 `db/redemptionDeviceGuardStore.ts` 同设备限兑一次保护。
- Admin 新增设备档案导出 `GET /api/admin/device/:id/export` 与 `/api/admin/desktop-device/:id/export`（`db/adminDeviceExportStore.ts`、`services/adminDeviceExportService.ts`），支持自选模块与 `json`/`csv`/`markdown` 格式，不导出密码哈希与实例公钥。
- 明文 `androidId` / `clientId` 随每次上报经长度守卫写入 `extra_info`；双端上报补充 `totalStorageMB`，`services/deviceReportSnapshot.ts` 与 `db/userDeviceAuditStore.ts` 自动对比历史快照与库内基线，参数变化记录 `device_report_changed` 与中文 `changedSummary`，硬件规格变化标记 `DEVICE_HARDWARE_MISMATCH`。
