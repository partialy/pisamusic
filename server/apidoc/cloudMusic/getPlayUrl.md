# 网盘音乐播放取链

已统一至 [播放与下载取链代理](../music/playbackProxy.md)。使用 `POST /api/music/v2/cloud/song/url?purpose=play`，携带设备消息凭证及加密请求体 `{ "id": "<uuid>" }`，返回签名媒体资源。旧播放路由已移除。
