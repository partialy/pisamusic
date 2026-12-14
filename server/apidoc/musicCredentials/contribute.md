# 用户投稿三方账号凭据

已登录用户可将个人第三方音乐账号 Cookie 投稿至服务端号池，经自动或人工审核通过后获得独立的投稿人身份（`isContributor`），并按有效回源调用次数每日结算额外下载次数奖励。

- **接口前缀**：`/api/music-credentials`
- **鉴权要求**：User Token（`Authorization: Bearer <token>`），全链路走系统 AES-GCM 加密，响应固定 `Cache-Control: private, no-store`。
- **限流**：预查与投稿按「每人每平台」共享服务端策略配置（默认冷却 60 秒、每日 20 次）。

## 接口清单

| Method | 路径 | 说明 |
| --- | --- | --- |
| POST | `/precheck` | 只读预查当前 Cookie 登录与会员状态，不入库、不发权益 |
| POST | `/contribute` | 幂等投稿 / 同账号更新凭据，支持 `idempotencyKey` 与 `updateCredentialId` |
| GET | `/leaderboard` | 固定 TOP 10 脱敏贡献榜（所有已登录用户） |
| GET | `/mine` | 分页查询本人投稿账号、待审核申请、奖励摘要与今日有效调用（`offset`、`limit`） |
| GET | `/submissions/:id` | 按 `submissionId` 或 `idempotencyKey` 查询投稿结果 |
| POST | `/:id/withdraw` | 本人撤回投稿，禁用凭据并擦除密文，保留历史奖励与已挣得未结算记录 |

## `POST /precheck` 与 `POST /contribute` 请求体

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `source` | `string` | 是 | 支持 `kg`、`kg-lite`（需开启客户端登录投稿能力）、`wy`、`qq`、`migu`、`fivesing`、`qianqian` |
| `cookie` | `string` | 是 | 完整请求头格式 Cookie（不超过 16 KiB） |
| `accountId` | `string` | 否 | 客户端辅助标识（服务端以权威校验结果为准） |
| `idempotencyKey` | `string` | 否 | 投稿幂等键（UUID，按用户唯一） |
| `updateCredentialId` | `string` | 否 | 指定更新本人已有投稿凭据 ID |

## `POST /contribute` 响应

- **200 OK**：
  ```json
  {
    "code": 0,
    "msg": "校验通过，投稿人身份已生效。",
    "success": true,
    "data": {
      "id": "...",
      "credentialId": "...",
      "submissionId": "...",
      "source": "qq",
      "decision": "approved",
      "reason": null,
      "enabled": true,
      "updatedAt": 1796549718870
    }
  }
  ```
  - `decision` 为 `approved` 时返回「校验通过，投稿人身份已生效。」（若管理员手动停用则返回停用说明）。
  - `decision` 为 `pending` 时返回「投稿成功，等待审核。」（`autoApprove=false`、非自动校验音源或会员状态 `unknown`）。
- **422 Unprocessable Entity**：三方账号未开通 VIP（`decision: "no_vip"`，文案：`检查到该账号未开通VIP，请更换，如有问题请反馈或联系作者。`）或登录/会员已过期（`decision: "expired"`）。不使用 HTTP 401，避免客户端误清 Pisa 登录态。
- **409 Conflict**：三方账号已在他人名下或管理员账号冲突，或更新时账号与原归属不一致。
- **401 Unauthorized**：Pisa 账号登录已失效。
- **429 Too Many Requests**：触发预查/投稿频控。
- **503 Service Unavailable**：`MUSIC_CREDENTIALS_KEY` 未配置或数据库结构未就绪。

网易云预查和投稿使用 `/vip/info/v2`。当响应成功且至少返回一项音乐会员产品时，若返回的产品均明确无会员或已到期，则判定 `no_vip`，允许省略其余产品。缺少全部音乐产品或有效期异常且没有有效会员证据时，会员状态为 `unknown`。

Server 登录继续使用独立 [授权投稿接口](./login.md)；KL 本地授权及概念会员页主动投稿使用本页接口，具体新增字段和用户授权要求见 [双登录与同步契约](./clientLoginSync.md)。其他旧客户端继续兼容。


### 用户奖励发放历史

GET /api/music-credentials/rewards/history?offset=0&limit=20
需登录用户 JWT，仅查询当前用户已发放的投稿奖励，不返回其他用户或凭据明文。统一分页响应 data: { list, total, offset, limit, hasMore }。记录字段：credential_id、day_key（北京时间结算日期）、source、eligible_count、ratio_bps、amount、status（granted）、created_at、updated_at（最终实际发放时间，毫秒）。按结算日倒序。测试发放不进入历史。

## GET /leaderboard

使用累计实际发放的额外下载次数降序，平局按首次成为投稿人时间、内部用户 ID 稳定排序；不受下载余额影响。仅返回仍存在的用户、累计奖励大于零的前十名，历史投稿人保留排名。服务端按请求者身份计算 isSelf，不返回独立用户 ID、联系方式或凭据。昵称缺失或疑似联系方式时脱敏；avatarUrl 返回当前账号的公开头像地址，复用账号资料的规范化规则（托管头像相对地址、历史七牛公开图片直链、默认头像地址）。无有效头像或存储配置不可用时返回系统默认头像，旧客户端仍兼容该字段。历史公开图片直链可能含对象路径中的账号标识，因此排行榜不再承诺头像匿名。响应 data 为 { list, limit: 10, updatedAt }，每行字段为 rank、displayName、avatarUrl、isContributor、level、levelName、totalDownloadsEarned、isSelf。仅当前有效投稿人返回 level、levelName；历史身份失效时返回 null，客户端隐藏等级；旧版服务端 404 时客户端降级展示投稿入口。

## 萤火成长值（V37）

本人账户响应（登录、注册、刷新及 GET /api/auth/me）新增可空字段 contributorGrowth；未曾成为投稿人的用户返回 null。字段：level、levelName、maxLevel、currentLevelGrowth、nextLevelGrowth、nextLevel、remainingGrowth、progress（0–1）、isMaxLevel、growthValue、totalRequestCount、totalDownloadsEarned、lastSettledAt、recheckHour。成长值最多四位小数；最高等级 nextLevel/nextLevelGrowth 为 null，progress 为 1。

首次有效投稿后从 Lv.1 开始。有效回源请求按北京时间自然日独立累计、去重；每日在号池配置的 recheckHour 结算上一自然日及历史差量。下载奖励关闭时仍累计成长值；旧奖励余额、发放记录不变。所有投稿失效后保留成长值及历史排名，但客户端隐藏等级身份标签；恢复有效投稿后重新展示。

GET /mine 的 summary 新增 contributorGrowth、todayContributionCount、recheckHour；账号记录 todayCount 为独立成长值请求统计。submissionsHasMore 表示审核申请是否还有下一页，客户端应结合 hasMore 判断。

GET /rewards/history 支持可选 source（音源编码），返回 sourceFilter（实际筛选值或 null），分页在服务端筛选后进行。旧客户端不传时仍查询全部。

## KL 双登录与凭据同步（开发中）
统一新契约见 [clientLoginSync.md](./clientLoginSync.md)。该契约补充 KL 本地投稿、原始 DFID 优先、授权来源记录、客户端凭据同步和 revision 规则；旧版行为继续兼容。未发布前不得假设线上已支持。
