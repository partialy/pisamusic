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

### 上游刷新协议（对齐 PM 三方账号管理）

- KG：`GET /kg-service/login/token`，query 包含 token、userid、x-key（默认 partialy，可由 MUSIC_PROXY_UPSTREAM_KEY 覆盖）、res-dec=1；刷新请求使用 PM 合成 Cookie，响应必须 status=1、有效 token 且 userid 与原账号一致，更新合成字段并保留原 Cookie 其他字段。
- WY：`GET /wy-service/login/refresh`，query 包含 timestamp（毫秒），网关签名附加 res-dec=1；请求携带完整 Cookie 和后台配置的 os/appver。仅接受 code=200 时响应正文 cookie 中有效的 MUSIC_U，忽略 Set-Cookie 和其他字段，保留原 Cookie 其他字段。
- 手动与定时刷新共享上述实现；无效响应不覆盖原凭据。刷新后独立账号状态校验不属于本次接口对齐范围。
