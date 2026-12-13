# 音源凭据接口登录（Admin）
所有路径前缀为 `/api/admin/music-credentials`。沿用 Admin JWT 与加密协议，响应使用 `Cache-Control: private, no-store`。

## 酷狗、网易云音乐及 QQ 音乐

常规登录接口只返回状态、二维码图、脱敏账号提示及保存记录 ID。

| Method | Path | 参数 |
| --- | --- | --- |
| GET | /login/capabilities | 无，返回各音源 qr/sms 可用性 |
| GET | /login/settings/:source | 读取当前音源的 {baseUrl,sms} |
| PUT | /login/settings/:source | {baseUrl:string,sms:boolean}，持久化该音源配置 |
| POST | /login/sessions | {source:kg/wy/qq,method:qr/sms} |
| GET | /login/sessions/:id | 当前状态，QR 状态轮询 |
| POST | /login/sessions/:id/sms/send | {phone:string}，仅大陆号码 |
| POST | /login/sessions/:id/sms/verify | {code:string} |
| POST | /login/sessions/:id/commit | {name:string,priority:number} |
| DELETE | /login/sessions/:id | 取消未保存会话 |

会话响应 data: {sessionId,source,method,state,expiresAt,qrImage?,accountHint?,savedId?}。状态 READY/WAIT_SCAN/WAIT_CONFIRM/SMS_SENT/ACTION_REQUIRED/AUTHORIZED/EXPIRED/REJECTED/FAILED/SAVED。登录完成后提交并加密入库，默认停用待验证；重复提交返回同 ID，已存在相同指纹时 409。取消不会删除已经保存的凭据。会话不存在或其他管理员访问返回 404，过期需重新登录。

音源凭据页右侧「接口登录」面板配置（与平台调度并排）：各音源分别保存在 runtime_configs 的 musicCredentials.login.kg/wy/qq 键中，SQLite/MySQL 均支持。首次为空，短信默认 false；保存后立即供新会话使用，已有会话固定原地址，当前面板保存配置或切换音源时取消旧会话。必须配置独立可信上游（HTTPS 或本机 HTTP），不能走共享账号池、公共缓存或透传代理。地址为空禁用，确认实际授权、HTTPS 与所有上游日志脱敏后逐源开启短信。无需环境变量。QQ 微信扫码暂不开放。内存会话 TTL QR 180s / SMS 300s，单实例或粘性路由；进程重启需重新登录。现有手动填写和主动查看凭据接口不变。

网关模式：若登录端点与系统已配置的 HTTPS 音源网关同源，自动复用 bootstrap.gatewaySign（s/t/n 与 res-dec 请求头，禁止缓存），无需额外配置；直连其他地址不携带网关签名。上游错误仅返回固定接口阶段及 HTTP 状态，不返回响应正文或凭据。

普通酷狗登录从各阶段合并全部有效 `Set-Cookie` 和 JSON 中明确返回的 Cookie。授权字段可由成功 JSON 补齐，同名值以上游响应头为准。验证本人账号后，Server 加密保存整个请求 Cookie。

## 酷狗概念版登录联调

在「音源凭据 → 接口登录 → 酷狗概念版」分段中配置概念版 Worker 的根地址（HTTPS 或本机 HTTP）。短信登录默认关闭，可在同一分段开启。根地址和开关保存在 `musicCredentials.login.kg-lite` 中。已有会话固定创建时使用的地址。取得上游响应后，可通过「查看原始响应」打开弹窗。

| Method | Path | 参数 |
| --- | --- | --- |
| GET | `/kg-lite/login/settings` | 读取联调配置 |
| PUT | `/kg-lite/login/settings` | `{ baseUrl, sms }` |
| POST | `/kg-lite/login/sessions` | `{ method: "qr" }` 或 `{ method: "sms", phone }`，短信发送只接受大陆手机号 |
| POST | `/kg-lite/login/sessions/:id/qr/check` | 查询扫码状态 |
| POST | `/kg-lite/login/sessions/:id/sms/verify` | `{ code }`，验证码为字符串 |
| POST | `/kg-lite/login/sessions/:id/commit` | 授权后提交 `{ name, priority? }`，返回 `{ id }` |
| DELETE | `/kg-lite/login/sessions/:id` | 清除临时会话 |

联调快照返回 `{ sessionId, method, state, expiresAt, qrImage?, steps, cookie, canSave?, accountHint? }`。`steps[]` 记录固定上游路径、HTTP 状态、全部独立 `Set-Cookie` 原始头值及原始 JSON 字符串 `{ path, status, setCookies, json, error? }`。上游 HTTP 失败也可检查响应。非 JSON 或超出捕获范围时保留已收到的响应状态和 Cookie。弹窗按阶段展示最近一次响应。

二维码按 `/login/qr/key`、`/login/qr/create`、`/login/qr/check` 请求概念版 Worker。手机号验证码以 POST JSON 请求 `/captcha/sent`、`/login/cellphone`。会话绑定当前 Admin JWT，扫码有效期 180 秒，短信 300 秒。同一管理员或手机号发送验证码的最短间隔为 60 秒，单会话最多验证 5 次。

授权成功时校验最后一跳返回的 `token` 和 `userid`，若 JSON 提供账号也需一致。通过后返回 `canSave: true` 和 300 秒保存窗口。显式提交后加密保存所有有效请求 Cookie，原始 JSON 和响应头仍仅供弹窗查看。同一 `kg-lite` 账号重复添加返回 409，同一会话重复提交返回已保存 ID。概念版和普通酷狗分别按 `source + userid` 去重。接口登录保存的账号默认停用。当前登录会话结束时清除内存中的临时内容。
