# 账号注册限制与验证码防刷

## 设备身份与注册限制

以下认证请求必须携带现有设备上报取得的 x-pm-device-token。修改联系方式验证码接口另外需要账号 JWT。

- POST /api/auth/register、/api/auth/login/password、/api/auth/login/code
- POST /api/auth/email-code、/api/auth/phone-code、/api/auth/password/reset
- POST /api/auth/profile/email-code、/api/auth/profile/phone-code

注册与未注册联系人的快捷登录共享设备注册历史，默认最多 2 个账号；历史登录不扣配额，删除设备/账号不释放配额。注册验证码与设备指纹摘要绑定。Admin 运行策略配置 auth.deviceRegistrationLimitEnabled、auth.deviceRegistrationMaxAccounts（1～100），即时生效。

## 验证码

发送成功 data 为 { expiresAt, nextSendAt }（毫秒时间戳）。用户（已知时）、设备、IP、规范化邮箱或手机号各自统计最近 60 秒最多 1 次及最近 30 分钟最多 5 次，所有用途和渠道共享适用维度；更长的现有重发冷却配置继续生效。供应商发送失败计次，限流拒绝不计次。验证码单次消费，连续错误 5 次后失效；此前尚未消费的内存验证码需要重新发送。

验证码消费后精确回填对应发送记录的用户及已验证的设备 ID，首次注册（含快捷登录注册）与创建账号同事务提交；无消费设备凭证的旧版资料修改保留发送设备 ID。历史记录不按手机号/邮箱猜测归属。

错误返回保留 code/msg/data/success，并附 errorKey；限流包含 retryAfterSeconds 和 Retry-After HTTP 头。
| HTTP | errorKey | 说明 |
| --- | --- | --- |
| 401 | DEVICE_IDENTITY_INVALID | 自动上报刷新一次 |
| 403 | DEVICE_LOCKED | 当前设备不可用 |
| 403 | DEVICE_REGISTER_LIMIT_REACHED | 当前设备注册达到上限，请登录已注册的账号。 |
| 429 | VERIFICATION_RATE_LIMITED | 验证码发送过于频繁，请按服务端等待时间重试 |

## 管理接口（Admin JWT）
- GET /api/admin/users/:id/devices
- GET /api/admin/users/:id/related-users
- GET /api/admin/device/:id/users
- GET /api/admin/desktop-device/:id/users

均支持 offset/limit 与标准分页响应。设备相关分页额外提供当前策略与历史注册次数，关联账号列表仅包含现存用户。共享设备只查询直接关系。新验证码不保留明文，管理记录不展示历史明文。

## 上线
- Schema v22 支持 SQLite 与 MySQL 5.7；存量账号下一次登录或已登录设备上报后补关联，不推断历史注册来源。
- 与新版 PM/yixi 同批上线，旧客户端缺少设备凭证会被拒绝。需确认代理拓扑与 trust proxy=1 一致且边缘代理覆盖客户端伪造的转发头。
- 共享公网 IP 会共享验证码限流，但不共享注册名额；现有客户端指纹不等同硬件级可信证明。
## 设备审计 V2（Schema v38）
- Android 上报可选 installationId、firstInstallTime、lastUpdateTime；旧客户端兼容，PC 记录现有 clientId。安装实例为客户端报告信息，非硬件证明，不改变原指纹和注册历史。
- GET /api/admin/users/:id/auth-logs、GET /api/admin/device/:id/audit-logs、GET /api/admin/desktop-device/:id/audit-logs：标准 offset/limit 分页；返回 id、userId、deviceKind、deviceId、installationId、eventType、authMethod、clientIp、errorCode、snapshot、createdAt。认证与设备事件保留 90 天，无历史推断。

- 设备与账号下载周期配额同时约束常规下载，设备上限默认动态跟随当前有效账号/游客档位（含 VIP 与独立覆盖），Admin 可切换固定设备模式，设备累计使用量不随身份变化而重置；常规扣次取两主体可用额度的最小值；余额不足可用账号永久额外次数补足，额外不计入任一普通周期，仍受全局单日最大下载量（账号和设备各自累计）限制。历史设备 ID 按指纹归并，成功取链只记录一次，失败不扣次。关联账号数量仅用于审计。

- 设备实例验签、串号人工拆分与历史批次归属：[设备实例 V2](../device/deviceInstanceV2.md)。

- Admin 审计查询新增 eventType、deviceKind、authMethod、startAt、endAt、userId、deviceId、authOnly 筛选。时间为毫秒时间戳，所有过滤均受路径主体约束。login_failed 记录可信设备身份的登录失败，同设备、同用户、同认证方式及错误原因 30 秒内仅保留首次事件（日志条数不是失败次数）；无可信身份不伪造设备标识。不记录密码、验证码或凭证。
