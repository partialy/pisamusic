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
| `cumulative` | 进程启动以来的累计口径，来自 `music_link_cache_stats`。 |
| `top[]` | 累计命中 Top 10，含 `key`、`source`、`songId`、`variant`、`quality` 与计数。 |

统计只覆盖进入缓存流程的取链请求；启用取链探测时缓存直链探测通过才计为命中；关闭探测时按可信媒体域名及缓存有效期判断命中，未命中即视为一次真实取链。小时维度写入内存缓冲后按 30 秒批量落库到 `music_link_cache_stats_hourly`，保留 31 天。

`GET /api/admin/music-sources/cache-stats` 保留为兼容旧后台构建的简化接口，返回 `cumulative` 平铺字段与 `top`。

## GET /api/admin/music-sources/cache-entries

返回当前进程内存中的全部取链缓存条目，包含尚未命中的新写入，前端一次拉取后自行分页。内存、Redis 与数据库持久层统一使用各音源配置的分钟数，有效期最多 10080 分钟。酷狗、汽水、咪咕和 5sing 支持跨重启复用记录。上游更早过期时优先，回填沿用首次取链时间。remainingMs 为内存剩余有效期，expiresAt 为上游提供的过期时间（未提供时为 null）。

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
