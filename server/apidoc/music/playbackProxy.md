# 播放与下载取链代理

代理接受设备凭证 `x-pm-device-token`。登录时传 `Authorization: Bearer <token>`，凭证无效返回 401。沿用系统接口加密传输，解密后的结果保留音源原有 JSON 结构。

| 路径 | Query 参数 |
| --- | --- |
| `GET /api/music/v2/kg/song/url` | `purpose=play`、`hash`、`quality` |
| `GET /api/music/v2/wy/song/url` | `purpose=play`、`id`、`br` |
| `GET /api/music/v2/wy/song/url/v1` | `purpose=play`、`id`、`level` |
| `POST /api/music/v2/:source/song/url` | `purpose=play`，加密请求体含 `id`、可选 `quality`、咪咕可选 `extra` |
| `POST /api/music/v2/:source/song/url` | `purpose=download`，加密请求体含 `clientBatchId`、`taskId` |

启动配置 `musicLinkProxy.android` 和 `musicLinkProxy.desktop` 分别公布已启用的音源。Server 环境变量 `MUSIC_LINK_PROXY_PLATFORMS` 默认留空，可选择 `android`、`desktop` 或两者。客户端仅对该平台启用的音源走新版路由。

WY 支持 yixi 现有的固定 `realIP` 请求参数，并按该参数隔离缓存。PM 仍使用原来省略区域参数的请求。酷我、QQ、汽水、咪咕、千千、5sing、哔哩哔哩及 Apple Music 使用现有 music-service 原有响应。网盘返回原签名资源结构，查当前音频资产后按资产版本查缓存。Apple Music 仅试听，Spotify 仍未开放。

代理校验音源的播放能力，不把内部用途和客户端身份转到音源。命中缓存后先用限时 Range GET 探测媒体直链，HTTP 2xx 直接返回原结果。其他状态或网络失败触发取链刷新。新链接探测通过后写回，刷新失败返回原音源业务错误或 PisaMusic 的 502。响应带 `Cache-Control: private, no-store`。播放取链不计下载配额。

KG 使用 SQLite/MySQL 持久缓存，默认 7 天按需刷新。热点层可用内存或通过 `MUSIC_LINK_REDIS_URL` 启用 Redis。设 `MUSIC_LINK_KG_PERSISTENCE=0` 时 KG 只使用热点层。CDN 新主机须确认后加入 `MUSIC_LINK_MEDIA_HOSTS`。Admin 的「音源配置」可调整刷新周期及热点 TTL，WY 默认为 15 分钟，通用默认为 10 分钟。逐源设置在该源接入代理后生效。

KG 需要回源时，Server 签名请求 `kgBaseUrl` 下的 `GET register/dev`，读取 `data.dfid`，并在签名取链请求前追加查询参数 `dfid`。播放和下载共用这条设备注册记录，端点及签名配置相同时可跨重启复用。可用的 `MUSIC_LINK_KG_DFID` 优先于自动注册。注册失败时本次取链失败，下载不扣次。客户端无需提供 `dfid`。

## 新版下载计次

1. 平台需在 `MUSIC_LINK_PROXY_PLATFORMS` 和 `MUSIC_LINK_DOWNLOAD_PLATFORMS` 中同时启用。启动配置 `musicLinkDownload` 为客户端公布可预检的音源。两个开关默认留空。
2. `POST /api/song-downloads/v2/prepare` 沿用旧版批次和歌曲字段，每个 `items[]` 增加唯一的 `taskId`，咪咕可附 `extra`。服务端绑定当前账号或游客、设备、批次及曲目，校验批量上限和当前配额，返回原配额响应形状，成功预检时 `chargedCount=0`。
3. 下载取链根据批次和任务查找允许的歌曲和音质，先解析和探测完整音频链接，然后在同一数据库事务中扣次、写明细和记录发放档位，成功后返回上游原始响应。客户端通过响应头 `x-pm-download-quality` 读取实际档位。上游失败或仅返回试听时不扣次。额度不足返回 409 和当前配额快照。
4. 同一任务并发、断点续传、重试和重签复用已发放授权，每次重新校验当前权限。对于真正的新任务，即使取链命中缓存也按新尝试扣次。已发放档位变化时暂停该任务重取，避免断点合并不同资源。
5. 旧批次和任务继续使用 `/api/song-downloads/acquire`。回退新版下载开关后不再创建新版批次，已有授权任务仍能按原协议继续。音频由客户端从上游媒体地址读取，完整链接在上游有效期内可以复用。

## 管理端缓存统计

`GET /api/admin/music-sources/cache-stats` 通过 Admin JWT 鉴权，沿用加密与统一响应。返回 `data.requests`、`hits`、`misses` 和 `hitRate`，其中命中率为 0 到 1 之间的比例，无请求时为 `null`。仅计入进入缓存流程的请求。直接复用经探测的缓存计为命中，刷新、回源和取链失败计为未命中。同键合并回源时，按客户端请求数计数。

`top` 最多返回 10 条有命中的缓存对象，按命中次数降序。每条含 `key`、`source`、`songId`、`variant`、`quality` 及同样的统计字段。同一缓存键刷新链接后继续累计。统计存于 SQLite/MySQL，从该功能启用后开始记录，响应不包含媒体地址或网关签名信息。
