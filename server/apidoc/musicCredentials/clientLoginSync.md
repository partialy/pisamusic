# 萤火计划双登录模式与概念会员对接契约 V1

状态：feat/kg-credential-device-v2 开发中，未合并、未发布。概念会员工作树可按此契约预先对接，不能假定现网已开放。

## 职责边界

- 本工作树只负责统一 Server 投稿、设备绑定、同步、审核、来源记录和 Admin 配置；概念会员工作树负责本地登录、设备存储、权益领取和定时维护。两端不重复实现 Server 号池。
- 模式 A 保留现有 /login/sessions，Server 请求上游、轮询、校验并投稿。
- 模式 B 由用户在客户端本地完成授权登录，客户端不得把登录请求通过 Pisa Server 或 music-service 中转。仅将用户明确同意投稿的本人账号凭据发送统一接口。不得将服务端签名密钥分发给客户端。
- 本期 KL 优先，其他音源的旧 Cookie 投稿行为不变。来源枚举为观察记录，不作为账号身份信任依据。
- 使用现有 User JWT 鉴权及项目 AES-GCM 加密协议、HTTPS、Cache-Control: private, no-store。所有响应不得包含 Cookie、Token 或完整 DFID。授权与同步开关必须由用户明确选择。

## 能力配置

GET /api/music-credentials/login/capabilities
保留 sources[].source、qr、sms 和 consentVersion、consentText 等旧字段，增加 clientLogin:boolean、loginModes:数组、defaultLoginMode:server_login/client_login/null。
Admin 的 KL 登录设置增加 loginMode=server_login/client_login/both，defaultLoginMode=server_login/client_login。旧 clientContributionEnabled 控制 Server 登录开放（依赖配置有效 baseUrl），KL 新模式须明确开启才接收客户端投稿。旧客户端仍通过 qr/sms 判断 Server 登录能力。
概念会员页直接投稿时仅检查 clientLogin，不要求进入 Server 登录会话。

## 投稿

POST /api/music-credentials/precheck
POST /api/music-credentials/contribute

请求字段：
- source: kg-lite
- cookie: 完整 Cookie 请求头格式，最大 16 KiB；设备原有 dfid、mid、uuid、KUGOU_API_* 等字段随 Cookie 保留。
- loginMode: client_login（客户端上传只允许此来源，Server 登录内部赋值 server_login；KL 本地默认 client_login）。
- idempotencyKey: 客户端生成 UUID，投稿时强烈建议必传；同一请求重试保留原键。
- updateCredentialId: 可选，更新已有本人投稿凭据。
- expectedRevision: 可选，显式重新授权更新已有凭据时建议携带从 Server 取得的数字 revision。同步接口中必须携带，不使用本地 credentialRevision 代替。
- submissionSource: pm / yixi（可选，缺失为 unknown；仅诊断）。
- consentVersion: 从 capabilities 取得的最新版本；KL 客户端提交必填。
- consentAccepted: true（KL 客户端提交必填，须用户明确确认）。
- autoSync: true/false（可选，默认 false；仅 KL client_login。开启即明确同意后续本地刷新凭据自动同步，须在 UI 单独说明）。

precheck 不入库、不发权益；无需提交授权字段。contribute 保持现有审核、身份、限频、幂等、奖励与撤回逻辑；有效 VIP 并满足策略时自动通过，不根据登录模式强制人工审核。
已提交 DFID 格式合法时优先使用，不重新注册；无 DFID 才补注册，历史绑定继续复用。相同音源不同凭据不得共用 DFID。冲突重复 Cookie 字段拒绝，完全相同字段去重。DFID 不作为 userid 归属证据；上游必须验证身份。
新设备 DFID 的显式重新授权必须与凭据版本、审核一起原子更新；自动同步不改变既有设备绑定。

contribute 返回既有 id、credentialId、submissionId、source、decision、reason、enabled、updatedAt、refreshScheduled，增加 revision:number|null、authorization:object|null。pending 时凭据 ID 可空，客户端轮询 GET /api/music-credentials/submissions/:id；不要使用待审申请 ID 当作 credentialId。
GET /api/music-credentials/mine 仍分页，账号记录包括 revision 及 authorization。
authorization 含 loginMode、submissionSource、dfidOrigin、authorizedAt、firstValidAt、lastValidAt、firstInvalidAt、invalidReason、refreshSuccessCount、refreshFailureCount、lastRefreshAt、dfidChangeCount、autoSync、lastUpdateSource、observedValidMs。未有历史来源记录时为 null。授权时间为 Server 收到授权的时间，不声称是上游真实登录时间。显式重新授权开始新的观察周期，普通刷新不改变 loginMode。

## 自动同步（KL）

GET /api/music-credentials/:credentialId/sync-state
返回 credentialId、source、revision、enabled、autoSync、refreshOwner(client/server)、authorization。仅本人有权限。客户端应在本地刷新之前读取并保存 revision；不可在换票后获取新 revision 并将旧票据重新提交。

PUT /api/music-credentials/:credentialId/sync-consent
请求 expectedRevision:number、enabled:boolean，启用时还需 consentVersion 和 consentAccepted:true。仅已授权的 KL client_login 凭据支持，修改成功返回最新 sync-state，revision 递增（相同状态不重复变更）。
开启客户端同步时暂停 Server 刷新任务；存在执行中的刷新租约则返回 409，不允许并行换票。关闭授权后停止同步；当前开发实现不擅自恢复管理员暂停的 Server 刷新任务，管理员确认后可恢复。

POST /api/music-credentials/:credentialId/sync
请求 expectedRevision:number、idempotencyKey:UUID、cookie:刷新成功后的本人账号完整 Cookie。
同一请求重试须复用 idempotencyKey、expectedRevision 和 Cookie。成功返回 sync-state 加 appliedRevision:number、replayed:boolean。新请求按 revision CAS，幂等回执与更新同一事务。重复提交同键同请求不再次写入；同键不同请求拒绝。当前实现独立限流：每凭据 30 秒一次、滚动 24 小时最多 24 次（已成功的同键重试除外）。
仅已审核、启用、未撤回且自动同步仍获授权的本人 KL 账号可以更新；不允许自动恢复已禁用或撤回账号。验证 userid、VIP、原 DFID，字段合并保留缺失设备字段，验证或 CAS 失败保留先前数据库凭据。需要更换 DFID 时重新授权投稿，不走同步。不会创建新投稿、重复发放权益或改变原始登录方式。
客户端刷新失败时不发同步请求；409 时读取状态并停止此次同步，禁止将旧 Cookie 换新 revision 重试。关闭授权后本地应立即停止发起同步，服务端同时复核授权。

## 错误码

200：成功 / 投稿待审核；查看 decision；同步 replayed 表示回执复用。
400：字段、Cookie 格式、revision 或幂等键非法。
401：Pisa 登录失效。
403：KL 客户端投稿未开放或未获自动同步授权。
404：本人凭据不存在（含不属于当前用户）。
409：归属、账号/设备冲突、revision 冲突、刷新任务并发、凭据已停用/撤回、幂等键冲突。
422：未同意最新授权说明、明确的三方凭据或会员无效。
429：限流。
503：服务/设备注册/会员校验暂不可用，不能当作 Cookie 确认过期。
所有返回沿用 {code,msg,success,data}，客户端不依赖具体中文文案。新字段缺失或接口 404 时表示旧 Server，不开放新同步操作。

## 验收及待办

- 必须以模拟数据进行接口契约测试，并在真实授权测试环境验证两个登录链路的出口区别。不得把登录通道标签当作实际出口证明。
- V43 在本分支尚未发布；新增 music_credential_authorizations 与 music_credential_sync_receipts。与其他工作树合并时统一迁移编号，不直接覆盖已有生产账本。
- 本地客户端登录核心及概念会员页面由 feat/concept-vip-v1 实现；普通萤火计划双端选择入口待共享登录能力后对接。
- Admin 登录方式配置、按模式筛选及渠道计数对比已接入；GET /api/admin/music-credentials 新增 loginMode=all/server_login/client_login/unknown，返回 authorizationSummary（total、verified、confirmedInvalid、refreshSuccess、refreshFailure）。详情返回脱敏设备与授权统计，账号检测响应仅保留白名单判定字段，不包含响应头或原始认证字段。
- 待审记录执行复检时，当前策略允许自动审核且会员及账号验证通过，即按原审核事务完成自动通过；返回 autoApproved=true。CAS 冲突或策略变化不自动通过。
- 当前统计为账号最近一次授权观察周期，observedValidMs 是首末成功验证之间的观察跨度，不是已证明连续有效时长。历史完整队列、7/15/30 天存续率和真实出口对照尚未实现，不能仅以个别账号或当前存续样本推断稳定性。
