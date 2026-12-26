# 构建、配置与数据库运行

入口见[模块规范](SERVER.md)。源码路径沿用模块相对路径或显式仓库路径。

## 运行与构建

- Node 最低版本以 [package.json](../package.json) 的 `engines.node` 为准。
- 开发：`pnpm --dir server dev`
- 构建：`pnpm --dir server build`（含测试文件）；生产构建 `pnpm --dir server build:prod`（通过 `tsconfig.build.json` 排除 `*.spec.ts`/`*.case.ts`/`*.test.ts`）
- 全量构建：`pnpm --dir server build:all`，依次构建服务端、管理后台与业务 H5；生产发布全量构建：`pnpm --dir server build:release`。管理后台产物输出到 `server/web-admin/`（为忽略的构建产物，不要提交）。官网使用纯静态 `server/frontend-html/`，无需构建。
- 自动部署流水线：主用 Gitee Go（[`.workflow/deploy-server.yml`](../../.workflow/deploy-server.yml)），同时保留 GitHub Actions（[`.github/workflows/deploy-server.yml`](../../.github/workflows/deploy-server.yml)）作兼容备用；两者共享部署脚本 [`deploy/deploy-server.sh`](../../deploy/deploy-server.sh)，监听 `main` 分支 `server/**` 改动并增量部署至宝塔 `/www/wwwroot/node/pm-server`。
- 启动构建产物：`pnpm --dir server start`
- 启动入口和数据库启动准入使用无扩展名的 CommonJS 延迟加载，开发模式解析 `src` 的 TypeScript，生产模式解析 `dist` 的 JavaScript。
- 启动默认输出 `[bootstrap-server]` 阶段日志和耗时，从模块加载一直到 HTTP 端口监听。SQLite 单列打开连接、WAL、旧数据兼容和迁移账本等阶段；异步阶段每等候 5 秒报告一次。同步 SQLite 操作期间可通过最近一条「开始」日志定位阻塞。阶段失败时输出名称与异常并以非零状态退出。
- Redis 客户端在配置取链 Redis 地址时加载，七牛与 R2 SDK 在首次执行签名、对象操作等需要 SDK 的业务时加载。
- 默认端口：`53380`
- 官网双端发布接口：`/api/config/releases` 返回 Android 与 PC 当前发布信息；`/api/config/check-update` 保留为 Android 旧更新接口。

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

## SQLite / MySQL 5.7 独立部署、安装与复制

- Server 支持 `DB_TYPE=SQLITE|MYSQL`（缺省 SQLITE），`PISA_APP_DB_PATH` 指向 SQLite；MySQL 5.7 通过 `MYSQL_URL` 连接，不允许连接失败自动回退 SQLite。
- 数据库访问层为 `src/db/core/` 的异步 DbClient；Store/Service/Route 必须 await 结果，事务必须绑定同一连接；不再在模块 import 阶段调用未初始化的数据库。
- MySQL 连接池每条连接最多缓存 256 条预处理语句，超出时由 mysql2 淘汰并关闭旧语句。连接池大小由 `MYSQL_POOL_SIZE` 控制。
- `DB_TYPE` 唯一选择运行库；不依赖本机迁移记录、旧 `activatedMysql` 或连接串指纹，也不禁止切回 SQLite。另一引擎仅在复制时需要配置。
- MySQL 5.7 建表定义在 `src/db/schema/mysql/`，空专用库可直接建表；`schema_migrations` 版本以 [version.ts](../src/db/schema/version.ts) 为准，历史升级见 [MySQL 迁移注册表](../src/db/schema/mysqlMigrationRegistry.ts)。DDL 意图逐步记账，失败阻断业务启动，同任务可幂等续迁；全部结构校验通过才标记 applied。不在生产启动执行破坏性删表，也不以整包DDL哈希相等代替版本升级。
- SQLite 启动升级必须在执行 `CREATE_SQL` 前为已存在的 `feedback` 补齐新索引依赖的列（包含历史 status/processed_at、v7 归属字段及回复字段 `reply_content` / `reply_images` / `replied_at` / `reply_read` / `remark`）；空库由基线建表，索引创建（含 `idx_feedback_status_read`）与历史设备回填留在后置迁移，重复启动保持幂等。定向回归见 `src/db/schema/sqlite/feedbackStartup.spec.ts`，不得通过重建旧表或删除数据规避缺列错误。
- 安装标记为库内 `app_installation`，与Schema账本分离；首管、默认配置和标记事务提交。已有管理员库兼容补标记，无管理员走安装令牌保护的向导；接口为 `/api/setup/status`、`/api/setup/complete`，参见[安装文档](../apidoc/system/setup.md)。
- 未安装/复制未完成的库禁止业务HTTP和Socket，不开放重新接管失败目标。管理员及用户JWT绑定安装身份，旧token需重新登录；完整副本保留源身份。
- Admin「系统设置 → 数据迁移」调用 `/api/admin/database-migration/*`；`src/operations/` 支持SQLite↔MySQL全量覆盖。先排空源写入、备份源与目标，再事务替换及逐表摘要校验；目标须停止其他服务写入。不复制Schema账本或文件资产，未知非空数据禁止静默丢弃。
- `sync` 成功恢复源库，`switch` 成功保持维护等待手动改env重启；失败保留备份和报告，目标库持久化 `incomplete`。重试从头执行；离线备份恢复入口为 `scripts/restore-database-backup.cjs`。
- 运行记录存于 `server/data/operations/`，维护状态按引擎与安装身份隔离，不读取旧全局 `state.json`。SQLite备份包含WAL，MySQL导出为含原始DDL的便携SQLite。详见[复制与恢复文档](../apidoc/databaseMigration/overview.md)。
- 隔离 SQLite 验收运行 `pnpm --dir server verify:databases --sqlite-only`。跨库验收使用独立的 `PISA_MYSQL_TEST_URL`，在该连接下创建随机测试库。历史 Schema v3 元数据清理另见[旧版 SQL](../scripts/sql/cleanup-legacy-migration-metadata.sql)，当前 Schema 和安装标记必须保留。
- 静态 Schema 校验命令：`pnpm --dir server verify:mysql57`；不能替代在真实 MySQL 5.7 上执行 DDL/迁移及人工业务验收。不要把备份 .db 放入公共静态目录，也不得提交 .env 真实密码。

## 数据库迁移引擎 V2（2026-12-11）

- 业务 Schema 取 [SCHEMA_VERSION](../src/db/schema/version.ts)。MySQL 升级入口按版本注册在 `db/schema/mysqlMigrationRegistry.ts`，历史指纹保存在 `version.ts`；保留旧 DDL 意图、失败续迁和任务账本。
- `schema_migrations` 增加可空可信基线元数据。FAST 仅校验当前版本、可信指纹、未完成迁移及复制标记，FULL 每次进行结构检查；首次接入或版本变化必须先完整验证。SQLite V39/V40 逐版本执行，早期历史库按旧基线兼容。
- MySQL 常规启动的完整校验批量读取结构目录，保留旧准入对指定表的精确字段要求。生成列比较兼容 MySQL 5.7 将 `列 IS NULL` 回显为 `ISNULL(列)`。
- MySQL 迁移绑定专用连接与 GET_LOCK，SQLite 写事务覆盖迁移和账本；复制目标不继承源库可信标记。诊断不得自动修复或修改版本。
- 详见 [Schema V2](../apidoc/databaseMigration/schema.md)。当前真实 MySQL 5.7 与跨库恢复仍需隔离实库验收，禁止仅凭模拟测试直接上线。

- 功能分离部署 V2（取链缓存集中主节点）：入口按 `SERVER_ROLE` 分离，内部协议升级为 `protocol=2`；`master` 集中维护 L1/Redis/DB 三级缓存（L1 优先、保留入口 `assertControl` 校验、先写 Redis 再写 L1）、媒体探测、锁、统计与贡献入账，仅缓存未命中时派发 `worker` 纯回源；`worker` 强制禁用 L1，禁止业务路由、定时任务、缓存读写、统计写入与 Schema 迁移。详见 [节点管理](../apidoc/admin/nodes.md)。

- 原始记录支持已登记的单列主键，由实际表结构生成字段。查询方式与可见性以[接口说明](../apidoc/admin/rawRecords.md)为准。

- 接口管理面板地址保存在 runtime_configs 的 interfaceManagement.url 专属配置项中，仅管理员 GET/PUT /api/admin/interface-management/config 可读写；不进入通用配置或客户端下发，不发起服务端代理请求。

- 后台登录审计：Schema V42，独立 admin_login_audit_logs；所有进入主动登录处理器的成功/失败/内部异常记录客户端及对端 IP、UA、结果和耗时，不保存凭据。写入失败不发放令牌，保留90天，见 [系统日志](../apidoc/admin/systemLogs.md)。

- 客户端音乐接口路由 V2 复用 bootstrap.musicSources 配置 JSON 与既有 Admin revision 校验；apiRouteMode 缺省 direct，apiRouteRevision 仅随模式变化递增，旧后台省略字段不覆盖。启动与 user-permissions 同源投影；不改变取链、配额、账号自有接口。见 [音源配置](../apidoc/admin/musicSources.md)。

- KL 萤火投稿复用 KG 的授权、刷新和巡检流程，但会员审核独立读取 concept 的 svip/tvip 产品及有效期；不使用主会员字段。KG/WY/QQ/KL 校验成功、失败和未知均在校验日志 detail_json 中加密保存原始响应步骤（单步 2 MiB 上限、90 天现有保留期），仅 Admin 单条详情解密；无响应保留失败步骤。独立登录配置和 kg-lite 音源地址，禁止使用标准版账号及地址兜底；自动审核按现有策略，独立 kgLiteMode 调度；完整音频回源成功 HTTP 200 才入贡献流水，缓存不入账。

## 占位 ANDROID_ID 自动隔离、防刷策略与设备档案导出（2026-12-15）
- `services/androidDeviceIdentityPolicy.ts` 与 `deviceReportService.ts` 自动识别空/全零/全 `f` 或 `9774d56d682e549c` 等占位 `androidId`：携带 P-256 `identityPublicKey` 的客户端经两步挑战验签后按 `keyId + model` 派生独立设备指纹，并将存量绑定在旧占位桶的已验签实例及账号关系平滑迁移出来；第 1 步挑战不落库、不发可用 `messageToken`。
- 新增认证防刷策略定义 `config/authAntiAbuseConfigDefinitions.ts`：占位设备单实例限注册 1 个账号且同 IP 30 天上限 `auth.placeholderDeviceIpMaxAccounts`（默认 2）；无验签旧端在占位 `ANDROID_ID` 下禁止新注册（`DEVICE_IDENTITY_UPGRADE_REQUIRED`）。新注册赠次受 `auth.registerGiftFirstAccountOnly`（默认 `true`）、`auth.registerGiftIpMaxAccounts`（默认 `2`）、`auth.registerGiftPhoneOnly`（默认 `false`）约束。
- 每日签到默认每设备每日限签 `1` 个账号，并按 `device_kind + fingerprint` 聚合历史 `device_id` 校验；多人数公共兑换码受 `auth.redemptionSameDeviceOnce`（默认 `true`）与 `db/redemptionDeviceGuardStore.ts` 同设备限兑一次保护。
- Admin 新增设备档案导出 `GET /api/admin/device/:id/export` 与 `/api/admin/desktop-device/:id/export`（`db/adminDeviceExportStore.ts`、`services/adminDeviceExportService.ts`），支持自选模块与 `json`/`csv`/`markdown` 格式，不导出密码哈希与实例公钥。
- 明文 `androidId` / `clientId` 随每次上报经长度守卫写入 `extra_info`；双端上报补充 `totalStorageMB`，`services/deviceReportSnapshot.ts` 与 `db/userDeviceAuditStore.ts` 自动对比历史快照与库内基线，参数变化记录 `device_report_changed` 与中文 `changedSummary`，硬件规格变化标记 `DEVICE_HARDWARE_MISMATCH`。
