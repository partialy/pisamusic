# 播放与下载取链代理

代理接受设备凭证 `x-pm-device-token`。登录时传 `Authorization: Bearer <token>`，凭证无效返回 401。沿用系统接口加密传输，解密后的结果保留音源原有 JSON 结构。

| 路径 | Query 参数 |
| --- | --- |
| `GET /api/music/v2/kg/song/url` | `purpose=play`、`hash`、`quality` |
| `GET /api/music/v2/wy/song/url` | `purpose=play`、`id`、`br` |
| `GET /api/music/v2/wy/song/url/v1` | `purpose=play`、`id`、`level` |
| `POST /api/music/v2/:source/song/url` | `purpose=play`，加密请求体含 `id`、可选 `quality`、咪咕可选 `extra` |
| `POST /api/music/v2/:source/song/url` | `purpose=download`，加密请求体含 `clientBatchId`、`taskId` |

Android、PC 所有支持播放/下载的音源统一走 Server 代理，不再下发灰度开关，不保留客户端直领取链回退。

WY 统一由服务端按 `playbackQuality.wyRealIp`（默认 `116.25.146.177`，可留空）注入 `realIP` 参数，使 PC、Android 与官网试听共享服务端缓存。开启 `playbackQuality.lowestQualityRouteEnabled` 后，除 `cloud` 与 `spotify` 外的非 VIP 播放取链直接路由到最低档位（如 `wy-level:standard`、`kg:128`），`x-pm-playback-quality` 返回实际生效档位，VIP 与下载不受影响。酷我、QQ、汽水、咪咕、千千、5sing、哔哩哔哩及 Apple Music 使用现有 music-service 原有响应。网盘返回原签名资源结构，查当前音频资产后按资产版本查缓存。Apple Music 仅试听，Spotify 仍未开放。

代理校验音源的播放能力，不把内部用途和客户端身份转到音源。命中缓存后先用限时 Range GET 探测媒体直链，HTTP 2xx 直接返回原结果。其他状态或网络失败触发取链刷新。新链接探测通过后写回，刷新失败返回原音源业务错误或 PisaMusic 的 502。响应带 `Cache-Control: private, no-store`。播放取链不计下载配额。

酷狗、汽水、咪咕和 5sing 的取链结果保存在 `music_link_cache`。新配置默认缓存 720 分钟，Admin「缓存管理」可按分钟设置至 10080 分钟。已有酷狗天数会换算为分钟，最长按 10080 分钟处理。缓存有效期受上游过期时间约束；热点层可通过 `MUSIC_LINK_REDIS_URL` 启用 Redis，否则使用内存。

KG 回源时由 Server 请求 `register/dev` 注册并复用 dfid；Admin 手动填写的 `kgDfid` 优先于自动注册，留空则恢复自动注册。注册失败时本次取链失败，下载不扣次，客户端无需提供 dfid。

## 游客播放计次

- 仅客户端 `purpose=play` 接口适用。登录账号不限制；游客按设备类型及设备 ID 持久累计，默认 5 次。每次成功发放媒体链接独立计次（含服务端缓存命中、同歌曲重复取链），失败不扣次；本地文件及完整音频缓存无需取链时不扣次。下载和官网试听不受此策略影响。
- 并发取链先事务预占，成功提交，失败释放；超时预占 120 秒后可回收。已用次数不会因登录、退出或重启而清零。
- 配额耗尽 HTTP 403，统一响应 `success=false`，`msg` 为配置提示，`data` 包含 `reason=GUEST_PLAYBACK_QUOTA_EXCEEDED`、`limit`、`used`、`remaining`。预占导致暂时无名额时返回 409，`reason=GUEST_PLAYBACK_QUOTA_BUSY`，客户端提示稍后重试而非引导登录；两者均不触发音质降级或自动切歌。
- Admin JWT：`GET/PUT /api/admin/song-playback/policy`。PUT JSON 字段 `guestTotalLimit`（整数，-1 为不限且暂停计次，0 为禁止游客取链）、`guestLimitMessage`（非空提示，支持 `{limit}` 占位符）；GET 与 PUT 成功返回同一策略结构。配置动态生效，修改限额不清空历史使用量。
- Admin JWT：`GET/PUT /api/admin/song-playback/source-fallback-policy`。PUT JSON 仅提交 `rules`（及可选 `schemaVersion: 1`，禁止客户端传 `revision`），支持维护 `rules.kg` 的 `enabled`（默认 `false`）、`mode`（`prefer` / `failure`）、`sources`（`kw`/`wy`/`qq` 去重数组，开启时至少 1 项）、`minMatchScore`（`0.70~1.00`）、`maxDurationDiffSec`（`0~15`）、`searchLimit`（`1~20`）、`matchCacheTtlSec`（`60~604800`）、`negativeCacheTtlSec`（`0~3600`）。保存变更时服务端自动递增 `revision` 并即时失效 Bootstrap 缓存，随客户端下次启动配置刷新生效。
- 建议 Server 与 PM、Yixi 同步发布，否则旧客户端可能把新错误当作普通播放失败。

## 新版下载计次

1. 所有客户端统一使用以下预检与取链协议。
2. `POST /api/song-downloads/v2/prepare` 沿用旧版批次和歌曲字段，每个 `items[]` 增加唯一的 `taskId`，咪咕可附 `extra`。服务端绑定当前账号或游客、设备、批次及曲目，校验批量上限和当前配额，返回原配额响应形状，成功预检时 `chargedCount=0`。
3. 下载取链根据批次和任务查找允许的歌曲和音质，先解析和探测完整音频链接，然后在同一数据库事务中扣次、写明细和记录发放档位，成功后返回上游原始响应。客户端通过响应头 `x-pm-download-quality` 读取实际档位。上游失败或仅返回试听时不扣次。额度不足返回 409 和当前配额快照。
4. 每次成功发放下载链接独立扣除一次配额并记录明细，包括同歌曲、同任务、缓存命中、并发、重签和续传重新取链。已发放档位固定，避免断点合并不同资源。
5. 旧版 /acquire 接口移除。旧本地任务若缺少批次 ID，恢复时重新预检，不提供免扣次迁移。音频仍由客户端访问上游媒体地址；未重新调用取链接口的字节传输不重复扣次。

## 管理端缓存统计

`GET /api/admin/music-sources/cache-stats` 通过 Admin JWT 鉴权，沿用加密与统一响应。返回 `data.requests`、`hits`、`misses` 和 `hitRate`，其中命中率为 0 到 1 之间的比例，无请求时为 `null`。仅计入进入缓存流程的请求。直接复用经探测的缓存计为命中，刷新、回源和取链失败计为未命中。同键合并回源时，按客户端请求数计数。

`top` 最多返回 10 条有命中的缓存对象，按命中次数降序。每条含 `key`、`source`、`songId`、`variant`、`quality` 及同样的统计字段。同一缓存键刷新链接后继续累计。统计存于 SQLite/MySQL，从该功能启用后开始记录，响应不包含媒体地址或网关签名信息。
