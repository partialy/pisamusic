# 音源凭据管理

所有接口使用 Admin JWT，响应遵循统一 `ok/fail` 结构，禁止缓存。当前仅支持 KG/WY 托管凭据。Cookie 写入通过请求体，任何列表、编辑响应均不返回明文或密文。先配置服务端独立 `MUSIC_CREDENTIALS_KEY`（64 位十六进制）。密钥不随数据库复制。

| Method | 路径（/api/admin/music-credentials） | 参数 |
|---|---|---|
| GET | / | source=kg/wy，offset，limit |
| POST | / | source、name、cookie、priority（可选）；旧 JSON 导入用 legacy:{cookies:[{name,value}]} 代替 cookie |
| PATCH | /:id | revision、name、enabled、priority |
| PUT | /:id/cookie | revision、cookie |
| POST | /:id/refresh | 无，返回 success/reason |
| GET | /settings | 无 |
| PUT | /settings | kgMode、wyMode、wyOs、wyAppver |

列表返回 `{list,total,offset,limit,hasMore}`；账号字段包括 id/source/name/enabled/status/priority/revision、冷却与时间字段和计数，不含 Cookie。编辑/替换成功返回新账号元数据；版本冲突 409，参数错误 400，服务端密钥或数据库异常 500（脱敏消息）。
设置默认 kgMode/wyMode=round-robin，wyOs=android，wyAppver=9.6.22；模式支持 priority。旧 JSON 只转换已有键值，无法还原已被旧服务裁切的字段。

已接入 KG/WY 托管取链与立即刷新。刷新先校验平台业务成功及认证字段，再合并 Cookie；失败保留原凭据。手动刷新提交服务端定时任务（成功表示已排队），实际结果见定时任务执行记录。
