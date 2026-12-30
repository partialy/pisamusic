# 数据库升级与版本校验 V2

## 启动准入

业务 Schema 版本以 [SCHEMA_VERSION](../../src/db/schema/version.ts) 为准。迁移引擎为 V2。原 `schema_migrations` 账本保留，新增可空 `validation_revision`、`verified_at`、`verified_fingerprint` 元数据。已有账本必须通过结构检查后建立可信基线。FAST 只检查最新版本、指纹、可信标记、迁移异常与安装复制标记。FULL 每次执行结构检查。FAST 无法发现已建立基线后发生的全部人工结构漂移。

MySQL 通过专用连接级锁执行注册表迁移；每个旧迁移处理器继续管理自己的 DDL 意图和中断账本。SQLite 以 BEGIN IMMEDIATE 保证升级及账本原子性；V38→V39→V40 按独立脚本执行，早期 SQLite 旧账本使用历史兼容基线，不伪造逐版本记录。目标复制不继承源库可信标记，恢复后首次启动重新验证。禁止手工改版本号。

MySQL 常规启动通过四条目录查询批量读取表、字段、索引和外键，完成结构校验后才写入可信基线。旧迁移续建和复制恢复仍保留逐对象核验。生成列校验兼容 MySQL 5.7 回显的 `ISNULL(列)` 与描述符中的 `列 IS NULL`。

V56 扩展 SQLite `download_records.platform` 的约束，保留原下载记录与标准索引。MySQL 现有平台列使用 `VARCHAR`，升级只推进版本账本。安装包和版本历史继续使用现有表结构。

## 部署参数与 CLI

```dotenv
DB_STARTUP_VALIDATION=FAST
DB_MIGRATION_LOCK_TIMEOUT_MS=30000
```

在 Server 目录构建后执行：

- `pnpm db:version`：当前库与代码版本、可信基线状态。
- `pnpm db:verify`：只读 JSON 结构诊断，发现错误以非零状态退出。
- `pnpm db:migrate --confirm-stopped`：显式维护命令；先备份、停止目标库其他业务实例。不要在生产运行期间执行。

SQLite 只读 CLI 不创建空库。MySQL 5.7 真实验收仍需专用隔离测试连接。完整验证不读取业务行、不自动修复。

## Admin API

统一前缀 `/api/admin/database-migration/schema`，Admin JWT、现有加密协议、no-store。原数据库迁移 API 保持。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | /status | 当前方言、代码及数据库版本、可信状态、待升级版本、启动模式和耗时 |
| GET | /versions | 代码支持的版本名称 |
| GET | /history?offset=0&limit=20 | 账本分页，返回 list/total/offset/limit/hasMore |
| GET | /history/:version | 单版本详情 |
| POST | /verify | 创建只读校验任务（202；维护、迁移或重复校验返回 409） |
| GET | /verify/latest | 最近一次任务（没有任务返回 task:null），页面刷新后恢复查看 |
| GET | /verify/:id | 校验任务状态与报告 |
| GET | /verify/:id/report | 完成后的 JSON 报告 |

校验任务进程内保存最近最多 30 项，重启后不保留。任务状态 running/completed/failed；completed 表示诊断完成，是否通过看 report.passed。报告仅包含 Schema 对象、差异类型、严重程度与耗时，不含数据库记录或凭据。Admin 不提供任意 SQL、强制修改版本、自动修复或跳过失败迁移的入口。

## 验收

`pnpm test:schema-v2` 覆盖 SQLite 内存隔离库、MySQL 注册表与模拟 FAST 连接。真实 MySQL 5.7 DDL、生产存量结构和端到端跨库复制/备份恢复必须独立验证后才能上线。

## 校验规则修订 2

MySQL 批量校验包含默认值、自增属性、生成列及表达式、额外唯一约束和外键、归档及安装元数据表；SQLite 额外比较表达式索引及部分索引定义，拒绝未登记的唯一约束。诊断结果不回传实际默认值和表达式。校验规则修订变更强制已有可信基线重新执行 FULL。复制/恢复在目标库独立结构校验和任务标记核对通过前保持 incomplete；成功后仍由目标正常启动建立可信基线。Admin 可重新加载当前进程内最近一次校验报告，异常报告不会自动修改账本，但应明确提示管理员使用 FULL 重新验证。

真实 MySQL 5.7 验收：设置显式本机 PISA_MYSQL_TEST_URL 后执行 pnpm test:schema-v2:mysql57。脚本随机创建隔离库并清理本次创建的库，不读取 URL 指定的业务库；覆盖并发空库初始化、FAST、V28 至当前版本及复制完成标记。本机未配置该测试 URL 时不执行。

- V43：新增 music_credential_devices（独立设备绑定、加密 DFID 与音源+DFID 摘要唯一约束）；SQLite/MySQL 迁移保留 V42 指纹和已有凭据，不复制历史全局 DFID。

- 未发布 V43 同时纳入 music_credential_authorizations（授权方式及最近观察周期）和 music_credential_sync_receipts（同步回执）。与并行工作树合并时按最终账本协调版本；旧凭据来源不回填猜测。
- MySQL 校验按实际索引列名识别 V43 的 `PRIMARY KEY (id)`。旧校验器曾误报并中断时，更新服务后由原任务账本续迁，已登记的表通过结构核对后复用。
- V44：新增 `user_daily_activity`（`activity_day`、`user_id` 联合主键及 `idx_user_daily_last_seen`、`idx_user_daily_user` 索引），在用户注册、登录、冷启动静默刷新与 Token 刷新时记录北京时间自然日活跃，并纳入 `ANALYTICS_RETENTION_DAYS` 留存清理；SQLite/MySQL 迁移保留 V43 指纹，不伪造历史活跃记录。
