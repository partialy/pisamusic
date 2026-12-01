# 音源凭据管理

所有接口使用 Admin JWT，响应遵循统一 `ok/fail` 结构，禁止缓存。支持 `kg`/`wy`/`qq`/`migu`/`fivesing`/`qianqian` 六个托管音源凭据。Cookie 写入通过请求体，任何列表、编辑响应均不返回明文或密文。先配置服务端独立 `MUSIC_CREDENTIALS_KEY`（64 位十六进制）。密钥不随数据库复制。

| Method | 路径（/api/admin/music-credentials） | 参数 |
|---|---|---|
| GET | / | source=kg/wy/qq/migu/fivesing/qianqian，offset，limit |
| POST | / | source、name、cookie、priority（可选）；旧 JSON 导入用 legacy:{cookies:[{name,value}]} 代替 cookie |
| PATCH | /:id | revision、name、enabled、priority |
| PUT | /:id/cookie | revision、cookie |
| DELETE | /:id | 无，删除账号并清理关联定时任务与日志 |
| POST | /:id/refresh | 无，仅 kg/wy/qq 支持，返回 success/reason/taskId/taskRevision/runId（可选） |
| GET | /:id/refresh-status | taskId、taskRevision、runId（可选） |
| GET | /:id/refresh-history | offset、limit |
| GET | /:id/refresh-history/:runId/response | 查看原始响应 |
| GET | /:id/cookie | 主动查看完整 Cookie |
| GET | /settings | 无 |
| PUT | /settings | kgMode、wyMode、qqMode、miguMode、fivesingMode、qianqianMode、wyOs、wyAppver |

列表返回 `{list,total,offset,limit,hasMore}`；账号字段包括 id/source/name/enabled/status/priority/revision/submitted_by_user_id/account_fingerprint、冷却与时间字段和计数，不含 Cookie。用户投稿写入时默认 `enabled=0`，需管理员手动开启。编辑/替换成功返回新账号元数据；版本冲突 409，参数错误 400，服务端密钥或数据库异常 500（脱敏消息）。
设置默认各音源调度模式均为 `round-robin`，wyOs=android，wyAppver=9.6.22；模式支持 `priority`。旧 JSON 只转换已有键值，无法还原已被旧服务裁切的字段。

已接入 KG/WY/QQ 托管取链与立即刷新。刷新先校验平台业务成功及认证字段，再合并 Cookie；失败保留原凭据。手动刷新提交服务端定时任务（成功表示已排队），Admin 自动查询本次任务执行结果；也可在账号刷新历史中查看手动及定时刷新记录。

### 上游刷新协议（对齐 PM 三方账号管理）

- KG：`GET /kg-service/login/token`，query 包含 token、userid、x-key（默认 partialy，可由 MUSIC_PROXY_UPSTREAM_KEY 覆盖）、res-dec=1；刷新请求使用 PM 合成 Cookie，响应必须 status=1、有效 token 且 userid 与原账号一致，更新合成字段并保留原 Cookie 其他字段。
- WY：`GET /wy-service/login/refresh`，query 包含 timestamp（毫秒），网关签名附加 res-dec=1；请求携带完整 Cookie 和后台配置的 os/appver。仅接受 code=200 时响应正文 cookie 中有效的 MUSIC_U，忽略 Set-Cookie 和其他字段，保留原 Cookie 其他字段。
- 手动与定时刷新共享上述实现；无效响应不覆盖原凭据。刷新后独立账号状态校验不属于本次接口对齐范围。

### QQ 音乐托管账号

QQ 取链走既有 music-service POST /api/v1/lib/song/url 或 /quality，实际回源时按 qqMode 注入选中的完整 Cookie；其他 QQ 业务保持原有直连或客户端 Cookie。无可用托管账号时不注入 Cookie，由原 music-service 策略处理。

刷新参考最新版 QQMusicApi（new/QQMusicApi/routes/user.js 的 /refresh 及 util/sign.js）。Server 直接向固定 HTTPS QQ 音乐登录端点发起 QQConnectLogin.LoginServer/QQLogin 请求，使用 uin 与 qm_keyst（缺失时使用 qqmusic_key），按原协议签名；不依赖额外 QQMusicApi 实例或 PM 网关签名。仅支持 QQ 登录，明确微信登录不支持刷新。业务成功并返回有效 musickey 后同时覆盖 qm_keyst 与 qqmusic_key，保留其他 Cookie 字段；忽略 Set-Cookie，失败保留原凭据。账号版本及任务租约保护沿用现有机制。

旧配置不含 qqMode 时默认轮询，无需数据库迁移；旧客户端无需更新。真实账号刷新与取链仍需联调，不自动启用周期任务。

### 配置异常

凭据新增或替换时，缺少 MUSIC_CREDENTIALS_KEY 或格式错误返回 503 并明确提示对应配置；数据库 Schema 未就绪也返回 503。密钥应为 64 位十六进制字符，首次部署生成一次，重启服务生效。已有密文时不可直接更换密钥，否则无法解密。服务端异常日志仅记录安全错误标识，不记录 SQL、Cookie 或密钥。

### 刷新历史与敏感内容查看

刷新状态按 taskRevision 或 runId 关联本次执行，返回 waiting/running/success/failure/interrupted。历史按账号分页，包括开始和结束时间、结果、原因以及是否有原始响应。历史沿用任务执行记录，保留 30 天，无需升级 Schema。旧记录仍可查看结果，但不能补录未保存的原始响应。

原始响应保存 HTTP 状态、响应头（包括 Set-Cookie）和响应正文，正文最多 2 MiB，超限或读取中断标记 truncated；网络请求未取得响应时没有原始响应。原始响应使用现有 MUSIC_CREDENTIALS_KEY 加密，绑定账号和执行记录。普通任务列表不返回原始响应或密文。查看 Cookie 与原始响应仅开放给现有 Admin JWT 鉴权后的主动查看接口，响应禁止缓存，不记录到普通日志。页面关闭弹窗即清理敏感内容。
