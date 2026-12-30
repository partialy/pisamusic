# 管理、对象存储与诊断

入口见[模块规范](SERVER.md)。源码路径沿用模块相对路径或显式仓库路径。

## 文件管理、版本发布与云盘资产

- Android、Windows、iOS 与 Mac 分别管理当前发布、安装包和版本历史。空版本或关闭下载的平台显示即将开放。`desktop` 保留为 Windows 更新链路的协议键。SQLite V56 扩展官网下载统计的平台约束，保留旧记录。[发布接口](../apidoc/config/getReleases.md)

- 对象存储由 `services/storage/` 统一处理，Admin 在运行策略独立配置大文件和小文件，默认为七牛。用途决定可见性。安装包和图片及歌词走公开桶，云盘音频走私有桶。共享桶的写入、读取和回收均校验 `pisamusic/` 前缀。历史对象从 `file_records` 读取已登记的供应商和桶。R2 预签名与分片签发使用服务端配置的 S3 地址，公开读取使用公开域名。
- Schema v25 新增 `storage_upload_sessions` 和 `cloud_music_deletions`，按所有者与业务用途保存供应商、key 和分片账本。确认实际上传大小后再登记引用。过期回收走维护门禁，保留物理删除失败项。客户端兼容与部署见[对象存储接口](../apidoc/storage/overview.md)。
- 歌词字体 R2 单次直传使用签名 SHA-256 请求头、禁止覆盖。保存核对 R2 摘要、大小和 MIME，按相同 ETag 读取文件头后登记原私有对象。Schema V53 保存回执与字体和文件引用同事务提交。七牛路径沿用原转存。见[歌词字体接口](../apidoc/lyricFonts/index.md)。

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

## 接口文档与验证

- 萤火贡献榜返回已登录用户可见的 TOP10，昵称继续脱敏，`avatarUrl` 复用账号公开头像解析 `publicAccountAvatarUrl`；不返回独立用户 ID、联系方式、凭据。头像配置不可用时回退系统默认头像。

- [发现页配置](../apidoc/config/getDiscover.md)公开响应附带 `businessH5`。只有 URL 同源于配置的业务域名（未配置时使用官方站点）且路径属于 `/h5` 才启用业务标记，普通网页与本地模板沿用同一响应契约。

- 服务端接口文档与索引规范：服务端接口文档存放在 `server/apidoc/`，按模块分目录维护（如 `user/`、`config/`、`device/`、`sync/`、`shares/`、`listenTogether/`、`feedback/`、`faultReports/`、`analytics/`、`admin/`、`system/`、`common/`），统一索引为 `server/apidoc/index.md`。任何新增、修改、重构或删除（CRUD）服务端接口的改动，必须同步更新对应模块下的文档文件（如 `server/apidoc/<module>/<apiName>.md`）及 `server/apidoc/index.md` 索引链接与描述，确保接口定义与文档始终保持一致。
- 服务端改动至少运行 TypeScript 构建，并按影响面检查相关接口。
- 后续所有新增或改造的分页接口统一使用 `offset`、`limit` 获取，返回：`{ code, msg, success, data: { list: [], total, offset, limit, hasMore } }`。
- 公开版本历史与详情接口：`/api/config/releases/history`（支持 `platform=all|pc|desktop|android`、`offset`、`limit` 倒序分页，返回统一分页结构）和 `/api/config/releases/detail`（支持 `platform=pc|desktop|android`、`version=latest` 或忽略前导 `v` 匹配具体版本），均纳入强制明文白名单与简单 IP 限流（`release-query` 60 秒 60 次）；旧全量 `/api/config/update-history` 已移除。管理端 `/api/admin/update-history` 同步改造为统一分页接口并附带 `isCurrent`；新增 `GET /api/admin/update-history/export?format=json|csv` 导出未删除的全量发行记录（`deleted_at IS NULL`）。相关只读查询与导出逻辑拆分在 `db/updates/updateHistoryQueryStore.ts` 与 `services/releaseHistoryService.ts`。

## 官网域名访问统计

- 同源反代保留原始 Host（如 `proxy_set_header Host $host;`），`utils/websiteDomain.ts` 规范化域名，不信任 X-Forwarded-Host，不配置白名单。无效/历史域名使用空串，不从 Referrer 猜测。各节点共享数据库与 `ANALYTICS_HASH_SALT`。
- `/api/analytics/page-view` 明文采集，Service/Store 同事务写入事件 UUID 幂等 PV 和每日每域名访客 UV；旧 site-visit 仅写 UV。PV 位于 `site_page_view_records`，UV 唯一约束为 `(visit_day,domain,visitor_hash)`，下载原有推广归因事务透传域名。三类明细按分析保留期清理。
- Admin `GET /api/admin/website-records/stats` 按 7/30/90 天与可选域名返回零填充趋势、汇总、域名排行及页面 PV 排行；列表增加 domain/startDay/endDay 筛选。Dashboard 统一累计日 UV，允许同人跨域重复。官网普通 PV 与 App 推广归因独立，Android/PC 契约不变。
- 升级发布先停各节点写入并备份，完成当前 Schema 注册表所需迁移后发布官网；禁止旧 Server 与新同步清理流程长期混跑。复制表清单与恢复默认值保留新增 domain/PV；静态 DDL 校验不能替代真实 MySQL 5.7 升级与多域名验收。

## 客户端诊断日志与策略下发（Schema v33，2026-12-07）

- 2026-12-22 调整四类采集策略，后台配置展示 `network`、`crash`、`playback` 和 `download`。沿用现有表结构和配置协议，兼容旧客户端与历史分类。新版 `http_request` 按 `payloadJson.status >= 400` 归为 ERROR，其余为 INFO。
- 2026-12-22 管理端补齐诊断事件与上报批次的单删、批量删除（单次上限 500）及按分类/全量清空接口（全部写入 `client_log_audit_logs`）；Admin 侧栏精简为 `日志概览 / 诊断日志 / 日志配置` 3 项（合并上报记录 Tab，下线旧版故障诊断/换源日志前端页并保留旧 URL 重定向）；文件管理补齐 `lyric-font` 用途映射、筛选与删除保护。

- Schema v33 新增 `client_log_events`、`client_log_upload_batches`、`client_log_audit_logs` 三张表（`db/schema/clientLogsSchema.ts`，SQLite / MySQL 5.7 同构，已纳入 `MYSQL_TABLES` 与 `operations/migrationEngine.ts` 恢复校验）。
- 客户端通用批量上报接口 `POST /api/client-logs/batches`（`routes/clientLogs.ts` → `db/clientLogStore.ts`）强制 `requireUserJwt` 拒绝未登录访客，按 60 秒 30 次 IP 限流、单批 <= 100 条 / <= 512 KiB、`(installation_scope, event_id)` 幂等去重、二次递归脱敏，并实时校验 `config/clientLoggingPolicy.ts` 的全局与模块策略（不合规项计入 `rejectedIds`）。
- 日志策略（`clientLogging.policy` 及历史版本）经 `systemConfigStore.ts` 注入 `/api/config/bootstrap` 与冷启动 `loggingPolicy` 字段（剔除服务端私有的 `serverRetentionDays`）；管理接口挂载 `/api/admin/client-logs/*`（`routes/admin/adminClientLogsRouter.ts`），统一 `offset`/`limit` 分页、发布/回滚即时失效 `appConfigCache` 并记录审计；`services/clientLogCleanup.ts` 每 6 小时按模块 `serverRetentionDays` 自动清理。接口见 [客户端日志接口](../apidoc/clientLogs/overview.md)。

- 萤火计划 V2 用户授权使用独立 ContributionLoginSessions（KG/WY/QQ、User JWT、授权版本、按源开放开关、限流与 TTL）；复用登录 transport、网关签名、原投稿校验/审核/加密入库与每日权益结算。新客户端不传 Cookie；现有旧投稿 API 为发布版本兼容保留。接口见 apidoc/musicCredentials/login.md。

- 号池奖励支持事务回滚式今日/昨日测试、历史未发放奖励预览与确认（每批 100 条），正式发放与额外配额流水原子落库；用户奖励历史仅返回自身已发放记录。MySQL 保存点走文本协议，定时任务保留脱敏错误码。见音源凭据接口文档。

- 定时任务 CRUD：状态/类型服务端筛选，普通周期任务按 revision 编辑。音源凭证按账号绑定唯一刷新任务，投稿确认有效后自动建任务；凭证停用、撤回或失效时同步暂停，删除凭证清理绑定任务与账号刷新历史。刷新周期支持 1 小时至 180 天，新任务默认随机 KG 20～26 天、WY 30～170 天、QQ 40～70 小时，Admin 可实时验证登录后为启用账号批量补建缺失任务。QQ 走 QQMusicApi-py，旧 Cookie 手动刷新迁移；KG/WY 保留刷新协议。酷狗会员详情原始 HTTP 502、网易账号业务码 301 判失效。详见 apidoc/admin/scheduledTasks.md。
- 待审投稿手动检查按投稿 ID 解密当前候选 Cookie，共用登录与会员探测，响应只保留白名单字段，检查结束核对候选版本。该接口不入池或推进审核状态，审核通过时重新校验。详见 apidoc/admin/musicCredentials.md。
