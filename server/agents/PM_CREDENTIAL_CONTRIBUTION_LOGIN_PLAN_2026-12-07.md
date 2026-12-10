# PM 萤火计划：独立音源授权投稿 V2 实施计划
日期：2026-12-07；阶段：开发中，按 Server → PM → 联调顺序实施。
工作树：.worktree/pm-credential-contribution-login；分支 feat/pm-credential-contribution-login；基线 dev@9a247c3f（已同步网关签名修复）。
依赖已解决：主树网关签名修复提交 9a247c3f，已快进同步至本工作树。

## 1. 范围与目标
- Pisa Music手机端 原生页面独立提供「萤火计划 / 音源投稿」；与云盘歌曲投稿完全不同。
- KG/WY/QQ，首选官方 App 扫码；手机号验证码复用 Admin 已配置且已验证的能力，未启用时不展示该方式。QQ 微信扫码暂不开放，除非另行完成适配验证。
- 用户登录 Pisa → 进入投稿 → 明确阅读授权用途/期限/撤回方式并同意 → 选择音源 → Server 创建专用登录会话 → 获取二维码 → 官方 App 扫码确认 → Server 捕获凭据 → 自动提交校验 → 展示审核结果；支持快速保存二维码到相册。
- 登录页只做授权登录和结果，不堆叠权益统计、历史列表、说明长文；记录/撤回入口单独放在个人中心或独立「我的投稿」页。
- 三方账号仍管理个人登录、导入歌单、云盘、刷新与退出；本地登录凭据与投稿授权完全分离，互不写入或覆盖。
- 默认首期 PM+Server+必要 Admin 配置、协议同步；Yixi 原入口/API 暂时兼容，待桌面端另行迁移，不擅自改桌面 UI。
- 只接入用户本人明确授权且允许共享使用的音乐账号；授权页显著告知会用于服务端号池、使用范围及撤回。平台授权/使用条款不允许的情况不开放投稿；不绕过平台验证、验证码或会员权益限制。

## 2. 源码盘点与复用
| 现状 | 文件 / 方法 | 实施策略 |
| --- | --- | --- |
| Admin 登录 | server/src/services/musicCredentials/loginUpstream.ts / loginSession.ts | 提取可共用的底层登录 transport/状态，不暴露 Admin commit 给 User；依赖主树签名修复 |
| 地址与短信配置 | server/src/db/system/musicCredentialLoginSettingsStore.ts | 复用 runtime_configs 按源配置；增加独立客户端投稿开放开关，默认关闭，Admin 不受影响 |
| 用户投稿接口 | server/src/routes/musicCredentials.ts | 已 requireUserJwt/no-store；新增独立 login 子路由 |
| 校验与入库 | contributeService.ts: contributeUserCredential/reserveValidation; contributionValidation.ts: validateContribution | 提取内部可信 submit 函数，复用现有指纹、归属、事务、密文、审核状态机 |
| 投稿审核 | db/musicContributionStore.ts: activateContribution / withdrawContribution | 保留待审密文、批准后入池、撤回擦除、同账号更新、管理员停用约束 |
| 发放权益 | contributionJobs.ts / musicContributionRewardStore.ts / musicContributorStore.ts | 沿用当前身份与每日结算，不新增奖励算法 |
| 客户端旧投稿 | ThirdPartyAccountsActivity.kt / MusicCredentialContributionRepository.kt / MusicCredentialAvailabilityChecker.kt | 移除旧投稿入口、状态 suffix、VIP 自动邀请及上传本地 cookie 调用；共享个人登录校验继续保留 |
| 客户端 API | network/api/SystemApiService.kt | 复用 mine、submissions/:id、withdraw；新增 DTO/API，不接受或返回 Cookie |
| 原生页面 | activity/LoginActivity.kt / res/layout/activity_login.xml | 参考 BaseActivity、主题背景、顶栏、输入框和 Material 按钮；不复刻无关账号登录表单 |
| 品牌加载 | ui/widget/PmLoadingAnimationView.kt、ui/dialog/PmLoadingDialog.kt | 所有加载统一品牌 Lottie，反馈 PmMessage，确认复用通用 Dialog |
| 入口动作 | model/DiscoverNativeModels.kt、action/PmActionDispatcher.kt、PmActionSchema.kt、server/src/shared/pmAction/protocol.ts、server/admin/src/shared/pmAction/protocol.ts | 新增 android 专属 credential_contribution 动作，按实际共享协议同步；保留原 third_party_accounts |
| PC 旧投稿 | yixi/electron/cookie/cookieService.ts、cookieIpc.ts、preload.ts、src/composables/useCookieContribution.ts、MineAccountCards.vue、AllAccount.vue | 首期不改，旧 API 保留兼容；迁移后再关闭旧通道 |

## 3. Server 服务设计
### 3.1 权限与会话
- 用户路由只依赖 requireUserJwt 验证后的 userId、安装标记、已验证设备标识（若现有认证链能提供），不接受客户端 owner/source endpoint/cookie/accountId。
- Admin 与用户会话 namespace 隔离；公共适配器不包含管理权限；User 会话禁止调用 admin commit/name/priority。
- 每源固定服务端已配置根地址，签名仅可信网关同源；本机 HTTP 不签名，禁跳转、禁共享凭据池、禁缓存；客户端不见根地址、签名、Cookie、原始上游 JSON、二维码 key/identifier。
- QR 180s/SMS 300s；每用户每源最多一个进行中会话，全局与用户/IP/设备/手机号限频；按现有预查/投稿限频策略限制提交，不能利用重复轮询无限发码或绕过限流；短信单独频控、错误次数限制。
- 单会话串行上游轮询，建议 2 秒间隔，网络暂态错误有限次退避；已扫描但未确认状态可继续等待。切源/换码/退出/登出取消旧会话；过期回收，禁止迟到授权写入新会话。
- 可在应用切后台扫码时暂停客户端轮询，回前台立即拉取；Server 在会话 TTL 内保持有效，后台不无限轮询。
- 会话状态 READY/WAIT_SCAN/WAIT_CONFIRM/SMS_SENT/ACTION_REQUIRED/AUTHORIZED/VALIDATING/COMPLETED/EXPIRED/REJECTED/FAILED/CANCELED。AUTHORIZATION 完成触发幂等提交，结果分离登录状态和 submission decision。
- sessionId 由 Server 生成，作为固定 idempotencyKey，提交结果可通过本人 /submissions/:id 恢复，网络失败绝不重复发权益。提交执行中的会话不允许被客户端取消造成已提交误报；页面退出后可查结果。授权后只在内存短时持有 Cookie，调用现有投稿事务完成即销毁；待审由现有 candidate_encrypted 加密留存，批准按既有方式加密入池，无 VIP/过期不保留 Cookie。对于重启前尚未提交的内存会话提示重新扫码，不承诺跨重启恢复登录。
- 单实例/粘性路由适用；若生产多实例非粘性，需先实现加密共享会话及分布式锁或暂不开放功能。不能把用户登录会话放到公共缓存。
- 提交前要求当前用户仍有效、未封禁、已同意当前授权说明版本；不要将二维码截图、验证码、手机号、Cookie、JWT 或签名写入客户端/Server/网关日志。仅记录阶段、状态码、随机 traceId，脱敏诊断。
- QR 保存意味着相册存在短时授权码：用户主动点击，提示不要分享给他人，过期后失效，不默认保存、不上传、不做隐藏采集。
- 同账号重复按既有归属及 canonical fingerprint 验证；本人重新授权可更新其原投稿，不能覆盖其他用户或管理员账号，保持管理员停用状态。校验返回未知走待审核，不判成无 VIP；已撤回须重新明确授权。

### 3.2 API（全部 User JWT、现有加密协议、private/no-store）
前缀 /api/music-credentials/login：
| Method | path | request | safe response |
| --- | --- | --- | --- |
| GET | /capabilities | 无 | {sources:[{source,qr,sms}],consentVersion,consentText/termsUrl}，不返回端点 |
| POST | /sessions | {source,method,consentVersion,consentAccepted:true,updateCredentialId?} | {sessionId,source,method,state,expiresAt,qrImage?} |
| GET | /sessions/:id | 无 | 同上 + accountHint?,result?；轮询或推进自动提交 |
| POST | /sessions/:id/sms/send | {phone} | 状态与冷却剩余秒数 |
| POST | /sessions/:id/sms/verify | {code} | 状态与结果 |
| DELETE | /sessions/:id | 无 | {canceled:true} 或已提交结果 |
| GET | /api/music-credentials/submissions/:id | 既有；id/sessionId | 本人最终投稿结果 |
结果 DTO result={submissionId,credentialId?,decision,reason?,enabled}；统一 code/msg/success/data。业务 no_vip/expired 返回终态结果（不是 HTTP 401）；HTTP 401 仅表示 Pisa 登录失效；409 重复/冲突，429 频控，502 上游失败阶段，503 未开放/配置异常。客户端不可传 Cookie、任意 URL、上游响应或签名密钥。

### 3.3 权益和审批
- 复用 validateContribution membership：passed+自动审核开启且该源启用 → approved；passed 但需人工或 unknown → pending；no_vip / expired → 明确拒绝；重复账号 409。
- approved 后复用 activateContribution 与 contributor summary，用户身份/权限刷新沿用现有接口。
- 下载次数仍由现有有效回源计次、比例、日保底/上限及定时结算控制；不是每扫码即加次数。页面显示「投稿成功，权益按规则结算」，不得提前承诺到账。
- 原 /contribute 与 /precheck 保留给已发布旧 PM/Yixi；新版 PM 禁止调用原 cookie 投稿。后续所有客户端迁移再根据版本覆盖与兼容策略关闭旧入口；旧记录、审核、结算、撤回不迁移、不删除。
- 默认客户端开放开关关闭；Admin 在音源登录配置中按源设置「开放客户端投稿」，与 Admin 本身扫码、短信开关分开。用户端仅获能力列表。服务端关停时阻止新会话/未提交会话继续操作并提示。授权说明版本通过服务端固定版本控制，必要时接现有动态配置管理。

## 4. Android 原生页面 UX（不使用 WebView/H5）
入口：发现服务入口新增「萤火计划」，保留第三方账号卡；我的页增加独立入口（依当前原生页面布局选位置，与云盘投稿区分）；登录前引导 LoginActivity 并返回继续。支持 pm://action/open_page?page=credential_contribution，Admin 动态配置可选，旧入口仍有效。
页面：标题「萤火计划」，小副标题「授权音乐账号，参与贡献」；内容 16dp 边距、圆角卡片沿现有主题、系统 Insets、浅深色；顶部三个音源横向可选卡（现有图标、名称、选中描边/主色，不可用则灰化或隐藏）。
授权说明：开始前轻量勾选/通用确认，明确用途、托管期限、撤回/平台约束，未同意不取码。说明链接打开已有协议组件；不使用欺骗性授权文案。
扫码区域：大块纯白圆角 QR 容器，约 210–240dp 随屏幕调整、保持足够静区/原始像素不变形；加载时品牌 Lottie。顶部音源选择，下方 QR 状态、倒计时（按 expiresAt/单调时钟计算），二维码过期遮罩「重新获取」。扫码后显示「请在手机确认」，提交时「正在校验会员资格」，终态替换 QR 为成功/待审/无 VIP/失败卡；页面不展示完整账号，只脱敏尾号。
二维码操作：主按钮「保存到相册」（可在二维码下方同列/两列），次按钮「重新获取」；提示「保存二维码后，在对应音乐 App 的扫一扫中选择相册」。不提供绕过官方授权的自动扫码。点击保存仅导出 QR 图本体，保持黑白对比，不添加背景、账号、URL、水印；可多次保存但防连续误点。
手机登录：仅后端能力开放时展示扫码/短信切换；11 位手机号、验证码、发送倒计时，键盘 Insets、小屏可滚动；手机号不持久化，验证码不日志、不自动重复发送，需额外验证则提示改扫码。
登录结果：成功/待审核显示简短结果，可返回/再次投稿；失败显示原因及「重试/更换音源」，不堆统计和历史。页面下部或顶栏独立「我的投稿」跳转记录页（不是在登录页内展示列表）。
已有投稿：独立记录页复用 mine/withdraw，按音源、状态、有效期、今日次数、累计权益；用户主动撤回使用通用确认并刷新账号身份。可选「重新授权」传本人 credentialId，由服务端核验归属。
UI 细节：原生 XML+ViewBinding+Hilt ViewModel、BaseActivity、现有颜色/尺寸/style、系统字体适配、TalkBack、RTL/字体放大；禁硬编码浅色背景（QR 白底例外）、禁普通转圈、禁自行发明对话框；固定可操作按钮避让导航/键盘、小屏内容滚动。

### 相册实现
- PM minSdk=29，使用 MediaStore.Images.Media.EXTERNAL_CONTENT_URI 或 VOLUME_EXTERNAL_PRIMARY，DISPLAY_NAME=PM_Contribution_<source>_<timestamp>.png，MIME_TYPE=image/png，RELATIVE_PATH=Pictures/Pisa Music，IS_PENDING=1 写入后置 0；失败删除临时 Uri。
- 仅处理 Server 已校验且当前未过期 QR 图片，限制解码体积、在 IO dispatcher 写入。无需申请全量相册读取权限或 MANAGE_EXTERNAL_STORAGE；不保存会话或凭据文本。成功 PmMessage，失败可重试，切源/退出后丢弃旧 bitmap。
- 不把 QR / 会话标识放入 savedInstanceState、磁盘缓存、下载记录或普通图片加载器缓存；页面销毁清理。屏幕旋转通过 ViewModel 内存保留会话，进程被杀后重新取码。

## 5. 文件级改造清单
Server：
- NEW services/musicCredentials/contributionLoginService.ts：用户会话创建/状态机/提交/取消/限流与 consent gate。
- NEW 或抽取 services/musicCredentials/loginSessionCore.ts：共用会话 DTO、TTL、互斥、销毁；原 Admin loginSession.ts 保持管理员接口和提交逻辑，避免双端权责混淆。
- MODIFY loginUpstream.ts：共享签名与安全响应解析，适配器无 Admin 依赖；主树修复合入后再开发。
- MODIFY contributeService.ts：抽取 submitValidatedCredential(user, trusted input)，既有接口调用同一函数；保证 idempotencyKey 重试先查询、重复/同账号归属、会员校验限频；明确内部输入来源，不公开 Cookie 字段给新路由。
- NEW routes/musicCredentialLogin.ts 或 routes/musicCredentials/userLoginRouter.ts：挂载在既有 /api/music-credentials/login 子路径，复用安全异常包装、User JWT。
- MODIFY db/system/musicCredentialLoginSettingsStore.ts：独立 clientContributionEnabled 默认 false，旧配置兼容，按源保存；如使用独立配置记录，仍在 runtime_configs 不新增单行表。
- MODIFY routes/admin/adminMusicCredentialsRouter.ts + Admin api/musicCredentials.ts + CredentialLoginModal.tsx：配置开关，明确 Admin 登录与用户开放不同；必要时 Admin 既有号池配置显示入口。
- MODIFY src/index.ts / middleware/ipRateLimit.ts：仅新增登录相关频控范围，轮询不共享过严的发码桶；现有加密协议保持。
- 如需记录授权版本/来源审计，优先现有 submission/log 领域结构；若现有结构无法安全保存同意证据，再按 SQLite/MySQL 同构规则新增明确 schema migration，不做未经论证的表修改。
- NEW 测试 loginContribution.case.ts + route/session/limit/consent tests；更新 apidoc/musicCredentials/contribute.md、单独 login.md、apidoc/index.md、server/agents/SERVER.md、admin/AGENTS.md。

PM：
- NEW activity/CredentialContributionLoginActivity.kt；res/layout/activity_credential_contribution_login.xml。
- NEW ui/credentialcontribution/{CredentialContributionViewModel.kt,CredentialContributionUiState.kt,ContributionSourceAdapter.kt,ContributionQrAlbumSaver.kt}，也可按现有 ViewModel/adapter 模块组织。
- NEW activity/CredentialContributionHistoryActivity.kt + history adapter/layout；记录页复用旧 mine 数据/撤回接口，登录页不嵌记录列表。
- NEW network/credentialcontribution/{CredentialContributionLoginRepository.kt,CredentialContributionLoginApi.kt/DTO.kt}，若项目统一 SystemApiService 则新增方法但 DTO 独立，所有请求复用现有 Hilt/加密/认证/取消机制。
- MODIFY network/cookie/MusicCredentialContributionRepository.kt：迁移 mine/withdraw 到新独立仓储或保留无 Cookie 部分，删除新版 PM 不再使用的 contribute 上传方法；检查其他调用点后清理。
- MODIFY activity/ThirdPartyAccountsActivity.kt：移除投稿按钮、状态后缀、投稿 repository 注入、VIP invite 弹窗与逻辑、旧提交状态；不移除个人登录和刷新。
- MODIFY 相关 ThirdPartyAccountsViewModel/VipContributionInvite、网页登录回调（仅清理投稿专用事件，个人会员显示保留）；旧字符串精简，不影响其他入口。
- MODIFY AndroidManifest.xml，DiscoverNativeModels.kt，MainActivity/我的页入口，PmActionDispatcher.kt/PmActionSchema.kt 及服务端/管理端共享协议；strings_credential_contribution.xml、drawable/values 复用主题；pm/AGENTS.md、pm/components.md、根功能清单与跨模块契约。
- 若现有发现配置已持久化，不能只改默认值；同步 Admin 可配动作、保证我的页静态入口不依赖旧配置覆盖。

## 6. 验证与分阶段实施
P0 合入最新 dev + 签名修复；核实真实接口响应、签名、三个音源二维码轮询、Cookie 捕获，使用自有授权测试账号；确认上游条款、传输与日志安全，未通过不开放对应源或短信。
P1 Server 会话/权限/提交/配置及测试；先模拟三源状态流转，再本地真实取码；不自动发送短信，不使用真实凭据 fixture。
P2 PM 原生 UI、保存相册、生命周期、入口迁移；小屏 Android 10 / 最新版本、浅色/深色、字体放大、旋转、切后台相册扫码后恢复；品牌 Lottie。
P3 对照 Admin 号池审核、身份更新、真实回源计次与每日结算；重复/同账号更新/过期/撤回/跨用户重放/管理员会话越权/配置关闭、并发轮询、断网及丢响应；客户端网络抓包与日志检查无 Cookie/token/上游 key/验证码泄露。
P4 Server TypeScript build + 定向测试；Admin build；PM testDebugUnitTest、assembleDebug、实体设备验收；旧 PM/Yixi API 回归。仅在功能开关与完整授权链路验证通过后开启生产。
验收标准：用户从独立页面选源扫码，保存二维码成功，授权后无需再次提交 Cookie；Server 校验并按策略入池/待审，身份与权益按既有规则更新；个人三方账号状态完全不受影响；拒绝未授权或无 VIP 账号，撤回后停止使用凭据且不误删历史奖励。

## 7. 需后续确认但不阻塞本计划的决策
- 计划默认 Android PM 首期，PC Yixi 暂留旧投稿兼容；若本次同时改 Yixi，需补 Electron 原生扫码页面及 IPC/旧入口迁移。
- 计划默认保留独立「我的投稿」记录/撤回入口，登录页只显示登录和结果，不展示统计。
- 计划默认按现有自动审核与奖励配置，不改发放时机和比例；不会在扫码成功立即虚增下载次数。
- 当前新工作树已开始编码，功能默认关闭；本次不合并回主树。
