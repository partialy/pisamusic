# 萤火计划：Server 托管授权投稿
基于 /api/music-credentials/login，全链路 User JWT、现有 AES-GCM 协议及 private,no-store。独立于 Admin 会话和客户端个人三方账号。

| Method | Path | 请求 |
|---|---|---|
| GET | /capabilities | 无；返回 sources[{source,qr,sms}],consentVersion,consentText |
| POST | /sessions | {source:"kg"|"kg-lite"|"wy"|"qq",method:"qr"|"sms",consentVersion,consentAccepted:true,updateCredentialId?} |
| GET | /sessions/:id | 查询授权状态，扫码完成自动幂等提交；可恢复已持久化投稿结果 |
| POST | /sessions/:id/sms/send | {phone:string} |
| POST | /sessions/:id/sms/verify | {code:string} |
| DELETE | /sessions/:id | 取消未提交会话；已进入校验或完成时返回当前结果 |

会话响应 data={sessionId,source,method,state,expiresAt,qrImage?,result?,reason?}。result 复用现有投稿决策（submissionId、credentialId、decision、reason、enabled，可选 refreshScheduled）。状态 READY/WAIT_SCAN/WAIT_CONFIRM/SMS_SENT/ACTION_REQUIRED/AUTHORIZED/VALIDATING/COMPLETED/EXPIRED/REJECTED/FAILED；取消返回 canceled:true。授权二维码是用户主动保存的短时敏感信息，不得分享。无 VIP/失效在 COMPLETED 的 decision 中表示，Pisa 登录失效才使用 401；关闭配置/限流等按现有错误包装处理。轮询间隔 2 秒；不传 Cookie、上游 URL、账户 ID、网关签名。成功自动提交，sessionId 作为 idempotencyKey。真实会员审核、身份及每日下载权益按现有号池策略，非扫码即到账。

Admin 音源接口登录配置增加 clientContributionEnabled，默认关闭，按源保存于 runtime_configs；开启前核实平台授权条款、线上真实扫码及日志脱敏，短信另行验证。用户仅能看到可用能力，不见管理端配置或凭据。源地址变化或开关关闭后终止未提交授权。会话仅存在于单实例进程内存，使用粘性路由；未完成会话不能跨重启恢复，已入库的结果可用原 sessionId 查询。/mine 的账号行可返回 refresh_next_run_at（毫秒），客户端缺字段时仍可展示原复检状态。现有 /mine、/submissions/:id、/:id/withdraw 保持；旧 /contribute 和 /precheck 暂兼容发布版本及 Yixi，新 PM 已取消本机 Cookie 投稿。

授权同意版本、通道记录于现有投稿校验日志，不存验证码、二维码、签名或原始响应。批准/待审凭据依现有服务端密文路径保存，撤回停止使用并擦除密文。客户端保存相册不申请全量媒体权限；不得把二维码或会话写入日志和客户端磁盘缓存。

KL（kg-lite）沿用 KG 的服务端扫码、短信、账号身份校验、会员审核、定时刷新与巡检。Admin 独立登录配置中的 clientContributionEnabled 默认关闭；会员检测和刷新走 bootstrap.musicSources.sources["kg-lite"].serviceBaseUrl，分别使用 user/vip/detail、user/info、login/token，不回退 KG。投稿只允许 Server 授权会话进入，账号指纹、凭据和调度独立；按原有自动校验音源配置审核，成功后使用原有刷新任务及权益结算流程。KL 实际回源取得有效完整音频且 HTTP 200 时才记录贡献，缓存命中或失败不计数。已保存的自动校验音源名单保持不变，管理员可明确加入 KL。

## 双登录模式（开发中）
见 [双登录与客户端同步契约](./clientLoginSync.md)。保留原 Server 登录接口；新增能力字段仅供支持本地授权的客户端使用。
