# 音源、凭据与下载

入口见[模块规范](SERVER.md)。源码路径沿用模块相对路径或显式仓库路径。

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

## 客户端播放与下载取链 (Schema v13–v15)

- 已开放播放的音源由 `routes/musicLinks.ts` → `services/musicLinks/` 处理。启动配置按平台公布可切换音源，默认不启用。代理沿用音源原有响应结构，Server 移除内部参数后签名请求上游，鉴权及音源能力校验先于缓存读取。见[接口](../apidoc/music/playbackProxy.md)。
- 酷狗自动换源策略由 `config/playbackSourcePolicy.ts` 管理（配置键 `songPlayback.sourceFallbackPolicy`，默认关闭），经 `systemConfigStore.ts` 注入 `/api/config/bootstrap` 的 `playbackSourceFallback` 字段，后台通过 `routes/adminSongPlayback.ts` 的 `GET/PUT /source-fallback-policy` 读写。
- 号池巡检与下载奖励结算由 `services/musicCredentials/contributionJobs.ts` 的 `CREDENTIAL_VIP_CHECK`（`credential-contribution-check`）按北京时间每日在基准小时的前后 30 分钟内随机执行。默认窗口 03:30–04:30，基准 0 时限定在 00:00–00:30。同一日与同一基准小时使用同一随机分钟，成长值按基准整点独立结算。先按账本结算已到期的成功调用及待重试奖励，停用、失效、撤回或删除账号时仍保留这部分结算资格；历史按已有策略快照计算，已发放记录幂等。之后巡检启用账号，校验通过后才适用零调用日保底。入库后平时不主动校验、不因 `valid_until` 到期自动失效；确定无效直接禁用通知，首次 `unknown` 保留启用并在 `retryMinutes`（默认 10 分钟）后复试一次，复试仍不健康则禁用通知并记录中文原因与上游明细。
- Admin 取链缓存概览通过 `services/musicLinks/stats.ts` 汇总北京时间今日、昨日的分音源小时统计，历史累计来自持久化的缓存键计数。口径见 [取链缓存管理](../apidoc/admin/musicLinkCache.md)。
- KG 播放及下载需要回源时，共用 `kgRegistration.ts` 获取的 `dfid`。默认从 `kgBaseUrl` 下的 `register/dev` 签名获取，存入 `runtime_configs` 内部记录，同一注册端点及签名配置下可跨重启复用。Admin 缓存管理的 `linkCache.kgDfid` 可手动覆盖。自动注册值只添加到回源请求，不改变链接缓存键；手动 DFID 改变则隔离缓存键。热点 Redis 通过环境变量 `MUSIC_LINK_REDIS_URL` 配置；首次迁移只在数据库缺失手动 DFID 时读取旧环境变量。
- 内存和可选 Redis 缓存取链响应，命中后先探测媒体状态。非 2xx 时按缓存版本刷新。酷狗、汽水、咪咕和 5sing 复用 SQLite/MySQL `music_link_cache` 按键持久化，并在 JSON 中保存音源以便按各自 TTL 预热。旧记录按酷狗处理。有效期限制为 1～43200 分钟（30 天），长时效音源缺省 720 分钟，旧酷狗天数按分钟换算并截到上限。上游更早过期时优先，缓存独立于下载额度流水。
- 缓存统计逐键累加请求与命中次数，保存在 SQLite/MySQL 的 `music_link_cache_stats`。通过 Admin 音源配置查询总体命中率和命中 Top 10，探测失败换新链接的请求计为未命中。
- 下载 v2 先预检并保存批次任务，发放完整且探测可用的 URL 前在同一事务核验任务与权限、扣额度、保存实际档位。关闭 `linkCache.probeEnabled` 时，下载取链同时跳过完整音频与媒体可达性检测，直接发放提取到的链接并按规则扣次。发放记录持久，每次重新成功发放独立扣次。仅续传未重新发链时不新增扣次。停用新版下载灰度只阻止新批次，已有任务保留原发放入口。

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

## 凭据池自动审核、会员复检与贡献奖励（Schema v31，2026-12-06）

- 新增 9 张表（`contributionSchema.ts`，`music_contributors`、`music_credential_*`）及 SQLite `legacyMigrations.ts` 增量补列；`migrationEngine.ts` 纳入 v30/v31 恢复校验并兼容旧版备份。所有写入使用显式列名 `INSERT`。
- 投稿通过授予独立投稿人身份 `PublicUser.isContributor`（由 `music_credential_contributions` 有效账号实时计算），不修改付费 VIP 等级与到期时间；任一账号有效保留身份，全部失效或撤回自动撤销。
- `diagnosticUpstream.ts` 支持 KG/WY/QQ 会员校验与到期日解析（含 QQ `huge_vip_end` 与 12-05 `data.expired`、KG `parseBeijingDateTime` 冲突校验、WY `v1` 兜底），脱敏结果写入 `detail_json`；`fingerprint.ts` 对 QQ 按 `login_type` 规范化选 ID。`vipDetails.ts` 另按三源分别提取全部可识别会员/权益项（WY 各产品与等级、KG/KL 顶层与 `busi_vip` 每项、QQ 各会员标志与起止日期），挂到 `profile.vipDetails` 供 Admin 实时核对，按服务端当前北京时间判定状态，不改变既有审核判定与 `detail_json`。
- 网易云 `vip/info/v2` 成功返回时，允许省略部分音乐会员产品。已返回的 `associator`、`musicPackage`、`redplus` 至少有一项，且每项均明确无会员或已到期时判定 `no_vip`。缺少全部音乐产品或有效期异常且没有有效会员证据时按 `unknown` 处理，v1 兜底只确认有效会员。
- 仅在 `musicLinks/executor.ts` 真实回源且经 `fullMedia.ts` 排除试听/切片后通过 `music_credential_usage_events` 去重计次，按北京时间每日定时任务 `CREDENTIAL_VIP_CHECK` 结算 `credential_contribution` 永久额外下载次数；失效/暂停通知使用确定性 ID 幂等发送并区分是否仍有其他有效投稿账号。
- 用户接口见 [投稿接口](../apidoc/musicCredentials/contribute.md)，管理端新增 `/pool-settings`、`submissions`、`validation-logs/:id`、`reward-logs`、`contributors`、`pool-tasks/:kind/run` 与凭据 `origin` 筛选及 `adminUserStore` 投稿人汇总，见 [凭据管理](../apidoc/admin/musicCredentials.md)。

音源凭据接口登录使用 musicCredentials/loginUpstream.ts 与 loginSession.ts，Admin 登录弹窗按音源持久化独立私有端点及短信开关，临时会话固定创建时的端点与 JWT，Cookie 按会话隔离。普通酷狗保存各环节全部有效 Cookie，刷新时保留旧字段并合并有效更新。部署使用单实例或粘性会话，短信默认关闭。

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

- Admin 原始记录的实体、字段投影及审计边界见[原始记录接口](../apidoc/admin/rawRecords.md)。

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
