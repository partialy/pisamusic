# 酷我 W 搜索（Server 直连上游）

- GET /api/music/v2/kw/song/search
- 系统 API 通用加密协议；复用现有 /api/music/v2/* IP 限流。
- 启用条件：酷我音源 search、W 独立搜索开关均开启。
- 不使用 proxy-service；Server 直接请求 https://search.kuwo.cn/r.s，仅提取业务字段，不透传原始上游响应。

| 请求参数 | 说明 |
|---|---|
| keywords | 必填，去除两端空白后 1–200 字符 |
| offset | 默认 0，非负整数，最大 100000 |
| limit | 默认 20，1–100 |

响应示例：

```json
{
  "code": 0,
  "msg": "ok",
  "success": true,
  "data": {
    "list": [{
      "id": 118990,
      "name": "发如雪",
      "artist": "周杰伦",
      "album": "十一月的萧邦",
      "album_id": 14466,
      "duration": 299,
      "cover": "https://img1.kuwo.cn/star/albumcover/120/s4s11/89/774616642.jpg",
      "quality": {"standard": {"size": "4.57MB"}}
    }],
    "total": 3294,
    "offset": 0,
    "limit": 20,
    "hasMore": true
  }
}
```

id 为旧接口兼容的安全整数，album_id 未知时为 null，duration 为秒，quality 的 hires/lossless/exhigh/standard 均为可选信息，不代表取链权限或保证可用。封面按专辑图、MV 图、歌手图顺序选择，缺失返回空字符串；仅接受酷我图片域名。total 为上游声明总量，hasMore 按原始页推进，不根据过滤后的条数误判。超时、异常响应返回 502；参数错误 400；禁用 403。

Android 和 PC 新版 W 搜索改走此接口，官网共用同一 service。WN 仍经 music-service，W/WN 的播放、下载继续遵循现有统一取链及配额流程。历史 kwBaseUrl/kwProxyUrl 配置键仅保留兼容，不作为新版搜索或取链入口。部署顺序：先部署 Server，再升级客户端；新版 Go 分页和封面需重建并部署 music-service。
