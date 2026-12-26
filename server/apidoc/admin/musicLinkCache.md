# 取链缓存管理

后台缓存管理页（`/music-cache`）使用的四个接口，均需 Admin JWT 并走后台加密协议。缓存策略配置仍由 `PUT /api/admin/music-sources` 提交，本文不重复。

## GET /api/admin/music-sources/cache-overview

查询参数 `days` 支持 `1` / `7` / `30`，缺省或非法值按 `7` 处理。响应 `Cache-Control: private, no-store`。

| 返回字段 | 说明 |
| --- | --- |
| `days` | 生效的统计区间天数。 |
| `bucketMs` | 趋势点聚合粒度：24 小时按小时，7 天按 6 小时，30 天按天。 |
| `series[]` | 趋势点，含 `bucket`（桶起点毫秒时间戳）、`requests`、`hits`、`misses`、`hitRate`。 |
| `totals` | 所选区间的 `requests` / `hits` / `misses` / `hitRate`。 |
| `bySource[]` | 分音源区间统计，按请求量倒序。 |
| `cumulative` | 持久化累计统计，来自 `music_link_cache_stats`。 |
| `requestCounts` | `today` 和 `yesterday` 为北京时间日期，`total` 为所有音源持久化累计请求数，`bySource` 每行包含 `source`、`today`、`yesterday`、`total` 次数。此字段独立于 `days`。 |
| `top[]` | 累计命中 Top 10，含 `key`、`source`、`songId`、`variant`、`quality` 与计数。 |

统计只覆盖进入缓存流程的取链请求；启用取链探测时缓存直链探测通过才计为命中；关闭探测时按可信媒体域名及缓存有效期判断命中，未命中即视为一次真实取链。小时维度写入内存缓冲后按 30 秒批量落库到 `music_link_cache_stats_hourly`，保留 31 天。

`GET /api/admin/music-sources/cache-stats` 保留为兼容旧后台构建的简化接口，返回 `cumulative` 平铺字段与 `top`。

## GET /api/admin/music-sources/cache-entries

返回当前进程内存中的全部取链缓存条目，包含尚未命中的新写入，前端一次拉取后自行分页。内存、Redis 与数据库持久层统一使用各音源配置的分钟数，有效期最多 43200 分钟（30 天）。酷狗、汽水、咪咕和 5sing 支持跨重启复用记录。上游更早过期时优先，回填沿用首次取链时间。remainingMs 为内存剩余有效期，expiresAt 为上游提供的过期时间（未提供时为 null）。

| 返回字段 | 说明 |
| --- | --- |
| `list[]` | 条目数组，按写入时间倒序：`key`（缓存键哈希）、`source`、`songId`、`variant`、`quality`、`requests`、`hits`、`hitRate`、`fetchedAt`、`expiresAt`、`remainingMs`、`mediaUrl`、`host`。 |
| `total` | 当前条目数量。 |
| `memory` | `size` 与 `capacity`（进程内存缓存上限，默认 3000）。 |
| `redis` | `ready`、`keys`、`truncated`；键数量为 SCAN 概览值，上限 5000，服务端缓存 60 秒。 |

音源与歌曲信息通过 `music_link_cache_stats` 按 `key` 反查补充；无统计记录时 `source` 为 `unknown`。多实例部署时只反映处理该请求的实例。

## POST /api/admin/music-sources/cache-entries/delete

请求体 `{ keys: string[] }`，键必须为 64 位小写十六进制缓存键，单次最多 500 条。会同时删除进程内存、Redis 共享层键与 `music_link_cache` 持久层记录，避免删除后立即被旧值填回。

响应 `{ requested, memory, shared, persistent }` 为各层实际删除数量。参数非法返回 HTTP 400。

## POST /api/admin/music-sources/cache-entries/clear

清空全部取链缓存：进程内存、Redis 共享层（分批 SCAN + DEL）与持久层整表。响应 `{ memory, shared, sharedTruncated, persistent }`，`sharedTruncated` 表示共享层键数超过单次清理上限。统计计数不受影响。

## V2：容量与运行状态（2026-12-10）

缓存策略继续通过原音源配置 revision 保存。新字段缺省向后兼容：

| 字段 | 默认 | 范围 |
| --- | --- | --- |
| memoryEnabled | true | boolean |
| memoryMaxEntries | 3000 | 1～100000 |
| memoryMaxSizeMB | 32 | 1～512 MiB |
| memoryCleanupIntervalSeconds | 60 | 1～3600 秒 |
| redisSoftMaxEntries | 0 | 0～50000，0 不限制 |

本地容量按 UTF-8 序列化 key + entry + 128 字节固定开销估算，不等同 V8 堆占用。过期清理不延长 TTL；缩容即时淘汰，关闭本地缓存即时清空并递增失效代次（拦截并发在途旧写入回填）。当前实例保存配置后即时生效，其他实例每 15 秒读取配置。主节点与单机统一采用 **L1 优先 → Redis → DB** 读取（Redis 命中自动回填 L1，写入时先写 Redis 成功再写 L1）；多机模式下 Redis 断连立即返回 503 且不读旧 L1、不无锁回源；单机无 Redis 或断连时保留本地兜底。从机（`worker`）强制禁用 L1，仅负责纯上游回源。Redis 软上限按每实例每 60 秒有界 SCAN 的近似计数和本地新增键更新，达到上限只允许更新已有键（XX），暂缓写入新键时不写 L1。此配置不修改实例 maxmemory 或其他业务键。

### GET /api/admin/music-sources/cache-runtime

返回 memory、redis、generatedAt。memory 包含 size/capacity/enabled/role（`standalone`/`master`/`worker`）/disabledReason（`null`/`worker_role`/`policy_disabled`）/valid/expired/estimatedBytes/maxEstimatedBytes/cleanupSeconds/instance（PID）、process（Node process.memoryUsage 字节值）及 counters（本进程累计过期/淘汰、Redis 命令/异常/超时/写入/暂缓写入、各层命中和回源尝试，重启归零）。实际共享取链任务计数不等同于原请求级持久化命中率。Redis 字段包含 configured/ready、keys/truncated/sampledAt、usedMemory/maxMemory/policy、sampledKeys/estimatedBytes、softMaxEntries/observedEntries。INFO MEMORY 为实例级、包含其他业务；业务前缀计数上限 5000，最多抽样 32 键估算占用，截断时仅代表扫描子集；缺失值为 null。Redis 采样最多每 60 秒更新。

### GET /api/admin/music-sources/cache-entries/v2

offset（缺省 0）、limit（缺省 20，最多 200）、keyword（可选，最多 200 字符）、status（all/valid/expired）。返回 list、total、offset、limit、hasMore，并保留 memory/redis/generatedAt；旧 cache-entries 路由保留全量兼容。普通翻页仅查询当页的统计元数据，关键词搜索需要对候选快照补充元数据再过滤。

### POST /api/admin/music-sources/cache-entries/clear-layer

请求 { layer: "expired" | "memory" | "redis" }，返回 { removed, truncated }。expired 和 memory 只影响当前实例；redis 在多机主节点模式下会先排空再同步清空主节点 L1（递增失效代次）并删除取链业务前缀键，不删除数据库持久层或其他业务键。持久层和后续请求可回填。Redis 未连接时返回 400，部分清理须展示 truncated。原全层清空和逐键失效接口保留。
