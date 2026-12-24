# 账号、同步与内容契约

入口见[模块规范](SERVER.md)。源码路径沿用模块相对路径或显式仓库路径。

## 实时通信

- 实时通信模块：`server/src/realtime/` 使用 Socket.IO 绑定 HTTP server；一起听接口挂载 `/api/listen-together`，在线态以内存权威（`server/src/db/listenTogetherStore.ts`）、生命周期与成员历史写入 SQLite（`listen_together_room_records` / `listen_together_room_members` 表）；重启不恢复在线房间，只关闭遗留记录。人数上限读取动态配置 `listen_together_max_people`，仅 `/api/listen-together/config` 默认明文开放。创建房间接口默认不覆盖用户已有房间，客户端确认替换时才传 `replaceExisting=true` 由服务端先退出旧房间再创建。一起听房间队列不存服务端，`listen:queue` / `QUEUE_EVENT` 校验成员/房主/成员操作权限并按 DTO 白名单转发，不持久化队列。云盘 `cloud` 使用共享 UUID，各设备自行取链；歌曲规范化统一清空 URL、剔除本机路径，禁止 `local`，快照、增量和 ADD_AND_PLAY 复用同一校验。
- `listenTogetherQueueService` 支持 `SWAP_AND_PLAY`，沿用成员操作权限并校验两个队列项 ID、队列版本、切歌代次；房主负责交换队列和提交播放，字段契约见[实时事件](../apidoc/listenTogether/realtimeEvents.md)。

## 账号收藏同步

- `/api/sync/changes` 按 route → `services/syncService.ts` → `db/syncStore.ts` 分层；服务层接入 `sync.maxChangesPerPush` / `sync.maxChangesPerPull`，负责校验、opId 过滤、同 key 合并、`baseVersion` 因果快进与 LWW 裁决、canonical no-op，并返回 `serverTime`、`logFloor`、`conflicts`、`appliedItems`、`rejectedItems`；Store 负责用户行锁、原子批量版本分配和批量持久化。参数错误 400，快照过期 409，数据库错误 500。
- Schema v4 新增 `users.sync_log_floor`（最后裁剪版本；since==floor 仍可增量），SQLite 与 MySQL 启动增量升级，MySQL 失败保留账本阻断启动。复制描述符包含 floor 默认值 0，保留历史源兼容。
- 新端 GET `protocol=2` 使用 `snapshotVersion` / `cursor` / `hasMore`，快照页在用户行锁内读取；版本变化返回 409 重启累计，末页才对账和推进游标。旧端一次返回包含墓碑的完整快照 changes，避免分页循环。收藏时间 `favoritedAt` 契约见[跨模块同步](../../agents/CROSS_MODULE.md)和[接口说明](../apidoc/sync/getSyncChanges.md)。
- `services/syncCleanup.ts` 启动后每小时检查每日门禁，参与维护排空；默认清理 90 天前且超出每用户最近 1000 条的连续日志前缀，并原子推进 floor；applied_ops 保留 30 天，实体及墓碑长期保留。运行时策略为 `sync.logRetentionDays`、`sync.logMinimumEntries`、`sync.lwwEnabled`。客户端未来时钟限制为当前+5分钟，相同 no-op 也推进冲突时钟。
- 聚焦验收 `pnpm --dir server verify:sync`：内存 SQLite + 配置 PISA_MYSQL_TEST_URL 时随机隔离 MySQL 库；不会使用业务库，连接失败不回退。只跑 SQLite 可在构建后执行 `node server/scripts/verify-sync.cjs --sqlite-only`。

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

- `listenTogetherTypes.ts` / `listenTogetherValidator.ts` 从 [LISTEN_TOGETHER_SOURCES](../src/realtime/listenTogether/listenTogetherTypes.ts) 读取允许的音源；不接受 LOCAL、Spotify 或未知源。房间切歌、songRef、队列均沿用同一源集合与 normalizeSong；咪咕扩展仅允许现有六个标识字段及合法值。实际播放 URL 置空，不传本地路径或凭据。无需数据库迁移或新增 Socket 事件。
