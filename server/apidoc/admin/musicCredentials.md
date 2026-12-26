# 音源凭据管理

所有接口使用 Admin JWT，响应采用统一 `ok/fail` 结构，禁止缓存。支持 `kg`/`kg-lite`/`wy`/`qq`/`migu`/`fivesing`/`qianqian` 的凭据管理。Cookie 经登录会话或请求体写入，列表和编辑响应仅返回账号元数据。服务端配置独立的 `MUSIC_CREDENTIALS_KEY`（64 位十六进制）。密钥独立于数据库。

| Method | 路径（/api/admin/music-credentials） | 参数 |
|---|---|---|
| GET | / | `source`（上述托管音源）、`offset`、`limit`，可选 `origin`、`loginMode`、`keyword`、`status`、`enabled` |
| GET | /pool-settings | 读取号池自动审核、复检、奖励与预查限流策略 |
| PUT | /pool-settings | 更新号池策略（奖励比例变更从下一北京时间自然日起生效） |
| GET | /submissions | 分页查询用户投稿审核记录（userId、source、status） |
| POST | /submissions/:id/diagnostic | 实时检查指定待审投稿的登录和 VIP，返回脱敏上游响应 |
| POST | /submissions/:id/review | 人工审核待审投稿（decision: approved/rejected, reason） |
| GET | /validation-logs | 分页查询校验日志（userId、source、status、trigger） |
| GET | /validation-logs/:id | 查询单条校验日志详情、脱敏摘要及加密归档的原始响应 |

校验日志详情的 `upstreamSteps` 包含每个实际会员/登录校验请求的路径、HTTP 状态、原始响应头、Set-Cookie、正文和 `truncated`；连接失败保留 `error`。`detail` 为摘要，`upstreamError` 表示归档无法解密。列表不包含原文或密文。沿用校验日志 90 天清理策略，每步正文沿用 2 MiB 上限。无请求或旧记录不能补录。
| GET | /reward-logs | 分页查询奖励发放记录（userId、source、status、day） |
| POST | /reward-logs/:id/:day/retry | 重试发放失败的奖励记录 |
| GET | /contributors | 分页查询投稿人汇总列表（userId） |
| GET | /pool-tasks | 查询投稿复检与每日结算系统任务及近期执行记录 |
| POST | /pool-tasks/:kind/run | 手动触发系统任务（`kind=check` 或 `growth`） |
| POST | /:id/validate | 管理员触发指定投稿账号重新校验（可传 `{ "resume": true }`） |
| POST | / | source、name、cookie、priority（可选）；旧 JSON 导入用 legacy:{cookies:[{name,value}]} 代替 cookie |
| POST | /transfer/export | ids，1 至 20 个管理员凭据或已审核且未撤回的投稿凭据 ID |
| POST | /transfer/preview | bundle、transferKey，解密并预览目标库冲突 |
| POST | /transfer/import | bundle、transferKey、expectedContributorIds（含投稿时必填），重新查重并提交 |
| PATCH | /:id | revision、name、enabled、priority |
| PUT | /:id/cookie | revision、cookie |
| DELETE | /:id | 无，删除账号并清理关联定时任务与日志 |
| GET | /:id/diagnostic | 返回 `data.lastResult`，当前凭据版本未测试时为 `null` |
| POST | /:id/diagnostic | `{ "mode": "login" }` 检测登录，`{ "mode": "profile" }` 检测登录并读取用户信息 |
| GET | /:id/diagnostic/response | `checkedAt` 为当前检测结果的时间戳，返回 `data.steps` 原始响应步骤 |
| POST | /:id/refresh | 无，仅 kg/wy/qq 支持，触发该账号的绑定任务，返回 success/reason/taskId/taskRevision/runId（可选） |
| POST | /refresh-tasks/backfill | 批量扫描 KG/WY/QQ 已启用且未绑定任务的账号，实时确认登录后创建任务；可传上一批的 `after` 游标 |
| GET | /:id/refresh-task | 查询绑定任务、周期默认值和账号是否启用 |
| PUT | /:id/refresh-task | 无任务时传 revision:null 创建；有任务时传 taskId、revision，可修改名称、固定/随机周期和 enabled |
| GET | /:id/refresh-status | taskId、taskRevision、runId（可选） |
| GET | /:id/refresh-history | offset、limit |
| GET | /:id/refresh-history/:runId/response | 查看原始响应 |
| GET | /:id/cookie | 主动查看完整 Cookie |
| GET | /settings | 无 |
| PUT | /settings | kgMode、wyMode、qqMode、miguMode、fivesingMode、qianqianMode、wyOs、wyAppver |

列表返回 `{list,total,offset,limit,hasMore}`；账号字段包括 id/source/name/enabled/status/priority/revision/submitted_by_user_id/account_fingerprint、冷却与时间字段和计数，不含 Cookie。用户投稿在确认有效且完成审核后自动启用并关联刷新任务。管理员已停用的投稿保留停用状态。编辑/替换成功返回新账号元数据；版本冲突 409，参数错误 400，服务端密钥或数据库异常 500（脱敏消息）。

`keyword` 按账号名称、凭据编号、投稿人用户名、显示名或编号做包含匹配，最多 128 字符。`status` 支持 `pending`、`healthy`、`cooldown`、`invalid`。`enabled` 支持 `1` 和 `0`。`origin` 支持 `all`、`contributed`、`admin`，`loginMode` 支持 `all`、`server_login`、`client_login`、`unknown`。组合条件在分页前生效。

`request_count` 与 `success_count` 均表示真实回源 HTTP 200 且业务取链成功、媒体地址有效并通过已启用的探测的次数；失败、超时、其他状态码只更新独立失败计数与健康状态，不计入成功调用。缓存命中不增加凭据调用次数。旧记录读取以已有 `success_count` 为准，下一次回源同步旧计数列，不重算已结算贡献奖励。

设置默认各音源调度模式均为 `round-robin`，wyOs=android，wyAppver=9.6.22；模式支持 `priority`。旧 JSON 只转换已有键值，无法还原已被旧服务裁切的字段。

概念版支持管理多个独立账号，扫码、短信授权或手填 Cookie 均按 `userid` 在源内去重。替换 Cookie 时核对当前账号身份。登录会话、账号启停和排序独立于普通酷狗。详见 [概念版登录](musicCredentialLogin.md#酷狗概念版登录联调)。

已接入 KG/WY/QQ 托管取链与立即刷新。刷新先校验平台业务成功及认证字段，再合并 Cookie；失败保留原凭据。手动刷新提交服务端定时任务（成功表示已排队），Admin 自动查询本次任务执行结果；也可在账号刷新历史中查看手动及定时刷新记录。

Admin 删除投稿账号为永久删除，释放账号指纹、清理待审核凭据和刷新任务；保留历史投稿、贡献统计及奖励流水（包括未结算奖励）。用户本人撤回投稿仍仅停用并保留身份绑定。

### 音源凭据跨部署迁移

- 在「音源凭据」按行导出或勾选导出。导出响应为 `{bundle,transferKey,count}`。浏览器下载 `bundle` 本身，迁移密钥通过独立入口复制。单包最多 20 条、700 KiB。外层为 `{format:"pisa-music-credential-transfer",version,id,payload}`，纯管理员包使用版本 1，含投稿的包使用版本 2。每个包使用独立随机密钥进行 AES-256-GCM 认证加密，格式、版本和包 ID 参与认证。
- 包内保留完整原始 Cookie 请求头，包括登录和刷新票据、设备字段、兼容别名、未知字段、空值及原始顺序。KG/KL 同时携带凭据已登记的 DFID。投稿包携带原审核方式、原授权版本和时间以及用于匹配的原用户 ID、邮箱及手机号。已撤回、待审或投稿归属缺失的凭据返回 409。
- 目标 Admin 选择文件并输入密钥后预览，预览与确认返回 `{exportedAt,entries:[{source,name,priority,hasDevice,status,origin,targetContributor}]}`。投稿人按目标站相同邮箱、手机号或可核对的原用户 ID 匹配，联系人仅用于服务端匹配。确认提交时按预览条目顺序传入 `expectedContributorIds`（目标用户 ID 或 null），归属发生变化时要求重新预览。目标站缺少投稿人或归属冲突时可跳过该条，其他项正常处理。
- 条目状态包括 `ready`（可导入）、`imported`（已导入）、`duplicate`（已有或包内重复）、`contribution_conflict`（凭据归属冲突）、`multiple_matches`（匹配到多条）、`device_conflict`（DFID 已关联其他记录）、`contributor_missing`（目标站缺投稿人）、`contributor_conflict`（投稿人匹配冲突）。
- 确认时锁定目标用户并重新按音源、账号指纹及已登记身份查重，兼容旧网易云 Cookie 指纹。凭据、DFID、投稿关系、身份映射、原授权和成功审计使用同一事务，按目标部署密钥重新加密并分配新 ID。重复导入或归属冲突保留目标站记录。
- 新记录默认停用。KG/KL/WY/QQ 投稿通过重检恢复取链和后续奖励，用户可从目标站的投稿列表撤回。历史用量、奖励与定时任务继续留在原部署。记录成功导出和导入的操作者、包 ID、凭据 ID 和时间。所有接口继承管理员鉴权、现有传输加密和 `no-store`。文件或密钥错误是 400，超限是 413，部署密钥配置错误是 503。
- 独立部署各自管理刷新任务和撤回状态。迁站时建议先验证目标凭据再交接刷新任务，同一主从集群共享凭据数据库和密钥。

### 账号检测

KG、WY、QQ 支持按账号检测，停用的账号也可测试。服务端读取该行现有凭据，通过签名网关查询本人。QQ 使用 music-service 的 `/qq/login/check_expired`、`/qq/user/get_vip_info` 和本人主页，主页资料不足时尝试读取本人歌单的创建者资料。KG 会员状态使用 `kg-service/user/vip/detail`，昵称和头像优先使用 `music-service/kg/user/info`，必要时兼容已提供 `/user/info` 的旧端点。WY 使用 `user/account` 与 `vip/info/v2`。检测不刷新 Cookie，不修改账号池启用状态、健康状态或取链统计。

测试摘要返回 `mode`、`status`、`message`、`checkedAt`，以及可用时的 `httpStatus` 和 `profile`。`status` 支持 `valid`、`expired`、`invalid`、`partial`、`unavailable`。`profile` 含 `accountId`、`nickname`、`avatarUrl`、`isVip`，无法确认的昵称、头像、会员状态为 `null`；`profile` 模式额外返回 `vipDetails`，逐项列出已开通或带时间信息的会员/权益项（名称、状态、北京时间起止毫秒、原始到期值与备注），仅用于核对，不参与会员判定。无法匹配已知契约的响应和网络异常归为 `unavailable`。

原始响应接口按检测时间关联最近记录。每步包含请求路径（无查询参数）、HTTP 状态、响应头和正文，连接失败时保留失败步骤。每步原始正文保存最多 64 KiB，超过时显示截断标记。原始响应复用凭据密钥加密，按账号、凭据版本和检测时间绑定，不进入摘要或普通日志。旧检测记录无原始响应时返回空数组，检测时间不匹配返回 `409`。

每账号保留最近一份检测结果。记录绑定凭据版本，编辑或换 Cookie 后需重新检测。测试中账号版本改变或被删除返回 `409`，旧结果不会写回。结果随账号删除清除，无需升级 Schema。

### 上游刷新协议（对齐 PM 三方账号管理）

- KG：`GET /kg-service/login/token`，query 包含 token、userid、x-key（默认 partialy，可由 MUSIC_PROXY_UPSTREAM_KEY 覆盖）。网关签名通过请求头 `res-dec: 1` 发送，签名前剥离 URL 中的同名 query 参数。刷新请求使用 PM 合成 Cookie。响应必须 `status=1`，返回有效 token 和与原凭据一致的 userid。持久化合并响应中的全部有效 Cookie，保留原 Cookie 的其余字段，响应中的平台占位值不会覆盖真实设备值。
- WY：`GET /wy-service/login/refresh`，query 包含 timestamp（毫秒），网关签名通过请求头附加 `res-dec: 1`；请求携带完整 Cookie 和后台配置的 os/appver。仅接受 code=200 时响应正文 cookie 中有效的 MUSIC_U，忽略 Set-Cookie 和其他字段，保留原 Cookie 其他字段。
- 手动与定时刷新共享上述实现；无效响应不覆盖原凭据。刷新后独立账号状态校验不属于本次接口对齐范围。

### QQ 音乐托管账号

QQ 取链走既有 music-service POST /api/v1/lib/song/url 或 /quality，实际回源时按 qqMode 注入选中的完整 Cookie；其他 QQ 业务保持原有直连或客户端 Cookie。无可用托管账号时不注入 Cookie，由原 music-service 策略处理。

QQ 刷新使用 QQMusicApi-py。优先使用 Admin 已配置的 QQ 登录服务地址（地址应指向服务根或网关的 QQ 子路径），否则走系统音源网关的 /qq/login/refresh_credential。签名网关通过 X-Music-Credential 传显式凭证，直连通过 Cookie 传入。所有 QQ 登录、扫码轮询、短信验证、过期检测与刷新请求统一通过请求头 `X-ApiCache-Bypass: 1`（配合 `Cache-Control: no-store`）绕过网关及本地缓存，不再追加 `timestamp`/`T`/`t`/`pisa_login_nonce` 等防缓存 Query 参数，避免触发 QQ Python 参数严格校验 HTTP 422。网关应转发刷新与过期检查路由并按账号传递凭证。

刷新成功后核对账号，写回完整的 Credential 字段及取链所需的兼容别名。旧版 uin、qqmusic_key、qm_keyst 和 psrf_qq* 在请求时映射，缺少 refresh_key 仍可尝试。管理员可通过一次「立即刷新」完成旧 Cookie 迁移。新任务按平台采用默认随机周期，酷狗 20～26 天，网易云 30～170 天，QQ 40～70 小时。可配置最长 180 天。QQ 按票据签发时间安排，并为实际到期预留重试时间。微信登录凭据暂不支持此刷新路径。

过期检查支持网关明确的布尔字段及 QQMusicApi-py 0.9 的布尔信封。KG/KL 以各自 `/user/vip/detail` 实际返回的 HTTP 502 或明确业务错误 20017 判定登录失效（不含其他接口 502 或未收到响应），网易以账号接口正文 code=301 判定。暂时网络异常保留原凭据。

### 配置异常

凭据新增或替换时，缺少 MUSIC_CREDENTIALS_KEY 或格式错误返回 503 并明确提示对应配置；数据库 Schema 未就绪也返回 503。密钥应为 64 位十六进制字符，首次部署生成一次，重启服务生效。已有密文时不可直接更换密钥，否则无法解密。服务端异常日志仅记录安全错误标识，不记录 SQL、Cookie 或密钥。

## 号池自动审核、复检与贡献奖励（Schema v31）

- 支持 KG / WY / QQ 自动校验会员身份及到期时间，其他音源保持人工审核；命中已过期或非 VIP 立即拒绝或停用，异常状态按策略重试。
- 待审投稿的手动检查按投稿 ID 读取当前候选 Cookie，并且只进行实时探测。返回 `loginStatus`、`membershipStatus`、`accountId`、`vipExpiresAt`、`vipDetails`、`durationMs`、`checkedAt` 及 `steps`。`vipDetails` 逐项列出 WY / KG / KL / QQ 可识别的会员与权益项，到期状态按服务端当前北京时间判定，仅供管理员核对，不改变 `membershipStatus` 判定。响应步骤保留路径、HTTP 状态、白名单 JSON 字段与截断标记，弹窗默认折叠原始响应。候选变更或投稿处理后返回 409；点击通过仍照常校验。
- 一键创建任务按游标逐批扫描，每批最多检查 4 个账号。返回 `created`、`invalid`（本次确认失效）、`unavailable`、`unsupported`、`skipped`（检查期间有变更）与 `nextCursor`。`nextCursor` 为 `null` 时完成，其他值用于下一批的 `after`。创建时在事务内二次检查凭证版本、启用状态和绑定任务，已有任务保留其状态与周期。
- 审核通过后授予用户独立投稿人身份（`PublicUser.isContributor`），不修改付费 VIP 等级与到期时间；任一投稿账号有效即保留身份，全部撤回或失效后自动撤销。
- 仅统计业务真实回源成功且非试听/片段的调用，通过 `music_credential_usage_events` 去重并按北京时间每日结算永久额外下载次数（`sourceType: "credential_contribution"`）。
- 每日任务在 `recheckHour`（默认 4）前后 30 分钟内随机执行，按北京时间取整分钟。基准为 0 时使用 00:00–00:30。巡检前结算已到期的成功调用和发放失败记录。账号后续停用、失效、撤回或删除时，仍按原投稿用户结算其已入账记录。零调用保底继续要求该次巡检通过，已完成记录不会重复发放。
- 复检失效或连续异常暂停时发送确定性 ID 系统私信通知，区分「仍有其他有效投稿账号」与「全部失效」。

刷新状态按 taskRevision 或 runId 关联本次执行，返回 waiting/running/success/failure/interrupted。历史按账号分页，包括开始和结束时间、结果、原因以及是否有原始响应。历史沿用任务执行记录，保留 30 天，无需升级 Schema。旧记录仍可查看结果，但不能补录未保存的原始响应。

原始响应保存 HTTP 状态、响应头（包括 Set-Cookie）和响应正文，正文最多 2 MiB，超限或读取中断标记 truncated；网络请求未取得响应时没有原始响应。原始响应使用现有 MUSIC_CREDENTIALS_KEY 加密，绑定账号和执行记录。普通任务列表不返回原始响应或密文。查看 Cookie 与原始响应仅开放给现有 Admin JWT 鉴权后的主动查看接口，响应禁止缓存，不记录到普通日志。页面关闭弹窗即清理敏感内容。


### 奖励测试与历史补发

- POST /api/admin/music-credentials/reward-logs/preview，body: mode = today | yesterday | history。北京时间；结算、额度账本写入在同一事务实际执行后整体回滚。返回 list（含 alreadySettled）、date、totalAmount、hasMore、token、rewardsEnabled。每批最多 100 条。
- POST /api/admin/music-credentials/reward-logs/backfill，body: mode = history，token 为刚获得的历史预览标识。只处理今日之前有历史调用统计或失败记录的未结算项；按现有结算逻辑与历史策略快照发放，历史保底没有快照时采用当前策略。奖励关闭时拒绝。确认时重新核算，标识变化整体回滚。正式额度流水与奖励记录原子提交，已结算不重复发放。
- 无历史统计或失败记录的零调用日期不推断补发资格；今天仅支持测试，绝不真实提前结算。

## 萤火成长值管理（V37）

沿用本页 Admin 鉴权及响应信封。

| Method | 路径 | 说明 |
| --- | --- | --- |
| GET | /growth-settings | 读取 levels、currentRatioBps、pendingRatioBps、pendingEffectiveDay、nextEffectiveDay、recheckHour |
| PUT | /growth-settings | 保存 {ratioBps, levels}，levels 为 [{level,name,requiredGrowth}]；等级连续且一级门槛为零，其余严格递增；比例以万分之一计，10000 = 1:1，从北京时间次日生效 |
| GET | /growth-overview | 投稿人数、累计请求数、已结算及待结算成长值 |
| GET | /growth-logs | offset/limit，支持 userId、day、source、status（pending/settled） |
| GET | /growth-audit | offset/limit，返回配置修改人、前后快照及时间 |

配置、未来比例和审计同事务提交。历史日比例及历史已结算成长值不因配置修改而重算；等级根据当前门槛动态计算。GET /contributors 支持 sort=level/growth/requests/rewards 与 order=asc/desc，新增 level、growthValue、total_request_count 等字段。

### KG/KL 独立 DFID（V43）
账号检测 GET 接口额外返回可空 device 对象：source、maskedDfid、registeredAt、lastUsedAt、revision。未绑定历史凭据在首次实际检测/刷新/取链时注册。账号更换应创建新凭据；同账号换票保留绑定。
