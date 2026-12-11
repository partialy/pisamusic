# YouTube Music 音源

YouTube Music 音源标识为 `yt`，仅提供单曲搜索和播放取链。默认关闭，部署就绪后由 Admin「音源配置」开启。

## 部署

独立运行 `musicapi/microService/youtube-music-service` 的 Node 22+ 服务，并为两端配置相同的 `YT_MUSIC_SERVICE_TOKEN`。PisaMusic Server 使用 `YT_MUSIC_SERVICE_URL`（同机示例 `http://127.0.0.1:8790/`）。跨主机使用受保护的 HTTPS 地址。微服务的 `YT_MUSIC_ALLOWED_VIDEO_IDS` 只填写获准以直链方式播放的内容，默认留空。

## 调用契约

| 请求 | 行为 |
| --- | --- |
| `GET /api/music/v2/yt/song/search?keyword=…&offset=0&limit=20` | 匿名搜索，返回 `{ list, total, offset, limit, hasMore }`。`total` 是当前已知下界，`id` 是 YouTube `videoId`，`duration` 为秒。 |
| `POST /api/music/v2/yt/song/url?purpose=play` | JSON `{ "id": "视频 ID" }`，沿用设备令牌与播放配额逻辑，成功时 `data` 为音频直链，`x-pm-playback-quality` 为 `yt:standard`。 |

取链使用优先级最高且通过检测的启用凭据。只返回通过服务端 Range 探测的直链，跳过公共链接缓存。上游限制按失败返回。当前授权样本已验证播放端点返回音频 URL，实际 CDN Range 请求返回 403。

## 后台凭据

「音源凭据」选择 YouTube Music 后可导入、替换或检测登录状态。沿用 `GET/POST /api/admin/music-credentials`、`PUT /api/admin/music-credentials/:id/cookie` 和 `POST /api/admin/music-credentials/:id/diagnostic`。导入传 `source: "yt"`、`name`、`priority` 和 `browserJson` 文件文本。替换传 `revision` 和 `browserJson`。检测请求只支持 `mode: "login"`。

导入和替换须先通过登录检测。旧版本 CAS 校验防止并发替换覆盖。后台不提供明文回读，检测只公开登录状态。凭据存储继续使用 `MUSIC_CREDENTIALS_KEY` 独立加密。
