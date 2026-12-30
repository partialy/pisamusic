# 歌曲下载统计与配额模块

本模块用于记录Server 成功发放下载链接的批次与单曲明细，同时提供四档策略优先级与日/周/月/总次数 + 永久额外次数的混合扣减控制（周期按北京时间 `Asia/Shanghai` UTC+8 计算：每日 00:00、每周一 00:00、每月 1 日 00:00 刷新）。

- **配额主体**：
  - 已登录用户：`subjectType="user"`、`subjectKey=userId`（多端共享账号配额）。
  - 未登录游客：`subjectType="device"`、`subjectKey="<kind>:<deviceId>"`（单设备隔离，默认 `2/日、10/周、30/月、30/总`）。
- **四档策略优先级**（由高到低）：
  1. 账号/设备本身独立覆盖（`overrideEnabled=true`）
  2. 有效 VIP 对应等级档位（`vipLevel = 1..N`，客户端仅内部读取 `vipLevel` 用于批量下载上限等权益判定，界面不展示等级名称；VIP 过期后自动回落大众用户档位，数据库保留历史 `vip_level`）
  3. 大众用户（已注册普通账号，默认 `10/日、100/周、1000/月、总数不限`；新注册赠送 `registerGiftExtraCount` 默认 `10` 次永久额外次数；单次批量下载上限 `standardBatchLimit` 默认 `10` 首）
  4. 游客设备（`isGuest=true`，仅允许单曲下载，客户端批量下载入口置灰并引导登录）
- **单次批量下载上限（客户端本地校验）**：由 `GET/PUT /api/admin/song-downloads/tier-policies` 维护大众用户 `standardBatchLimit`（默认 `10`）与各 VIP 档位 `vipTiers[].batchLimit`（VIP 1 默认 `100`，取值 `1~5000`），通过启动配置 `bootstrap.batchDownload` 下发客户端本地校验；服务端预检同时校验批量上限。
- **设备与账号双周期配额**：设备用量按已验证的 `deviceKind + fingerprint` 聚合全部账号及游客的历史成功取链批次（常规扣次），切换账号、重新上报或重新安装不重置。后台 `device: null`（默认）表示设备日/周/月/总上限跟随当前主体实际生效的档位（游客/普通/VIP/独立覆盖），而非历史最高档位；`device: {daily,weekly,monthly,total}` 表示固定设备上限，各维度 null 不限。账号独立配额与设备配额分别校验，任一维度不足可用永久额外次数补足。
- **单日下载上限**：Admin 全局 `dailyHardLimit`（默认 100，正整数 1~1000000）分别约束单账号跨设备、单设备跨账号（含游客），统计常规和永久次数的全部成功取链流水；北京时间 00:00 重置。播放及个人 KG/WY 云盘直连不受影响；管理员重置主体常规配额不会清除设备共享历史或当天取链流水。
- **混合扣减（拼额度）**：优先扣减常规周期配额 `regularCharged = min(requiredCount, regularAvailable)`，不足部分从 `extra_balance` 永久额外次数补齐；常规可用余量为账号和设备所有有限周期余量的最小值；**消耗的额外次数不计入任一主体日/周/月/总已用计数，但计入单日硬上限**，但明细记录仍全量留痕。

---

## 1. 客户端接口（加密）

### 1.1 预检下载配额（不扣次）

- **Method / Path**: `POST /api/song-downloads/v2/prepare`
- 新批次含停用音源或下载关闭的音源时返回 HTTP 403，整批不扣配额。相同批次与任务清单可重复预检，清单变化返回 409。
- `items[].source` 支持 `kg`、`kg-lite`、`wy`、`kw`、`cloud`、`qq`、`soda`、`migu`、`qianqian`、`fivesing`、`bilibili`、`jamendo`、`joox`。music-service 新音源的 `qualityKey` 形如 `migu:lossless`，`songId` 沿用原始歌曲身份。概念版保留 FileHash、毫秒时长及 `extra` 内可用的 `album_id`、`album_audio_id`。详见 [概念版取链](../music/playbackProxy.md#酷狗概念版kg-lite独立协议)。
- **Headers**:
  - `x-pm-device-token`: 必填，设备上报签发的 30 天设备消息凭证
  - `Authorization`: 可选，`Bearer <userToken>`（若携带无效/过期 Token 返回 `401`，不降级为游客）
- **Body**:
```json
{
  "clientBatchId": "550e8400-e29b-41d4-a716-446655440000",
  "platform": "desktop",
  "items": [
    {
      "taskId": "task-unique-123",
      "source": "wy",
      "songId": "123456",
      "name": "歌曲名",
      "singer": "歌手名",
      "album": "专辑名",
      "cover": "https://...",
      "durationMs": 240000,
      "qualityKey": "wy-level:lossless"
    }
  ]
}
```
- **Response (`code: 0`)**:
```json
{
  "allowed": true,
  "deduplicated": false,
  "batchId": "...",
  "chargedCount": 0,
  "requiredCount": 1,
  "quota": {
    "subjectType": "user",
    "subjectKey": "u1",
    "isGuest": false,
    "overrideEnabled": false,
    "tierSource": "standard",
    "extraRemaining": 10,
    "dailyHardLimit": { "limit": 100, "used": 0, "remaining": 100 },
    "daily": { "limit": 10, "used": 0, "remaining": 10 },
    "weekly": { "limit": 100, "used": 0, "remaining": 100 },
    "monthly": { "limit": 1000, "used": 0, "remaining": 1000 },
    "total": { "limit": null, "used": 0, "remaining": null },
    "deviceQuota": {
      "daily": { "limit": 10, "used": 6, "remaining": 4 },
      "weekly": { "limit": 100, "used": 6, "remaining": 94 },
      "monthly": { "limit": 1000, "used": 6, "remaining": 994 },
      "total": { "limit": null, "used": 6, "remaining": null },
      "dailyHardLimit": { "limit": 100, "used": 8, "remaining": 92 }
    }
  }
}
```
- 若登录账号或当前设备请求数超过单日硬上限剩余：`allowed: false`、`reason: "DAILY_DOWNLOAD_LIMIT_EXCEEDED"`、不扣次。取链阶段达到上限返回 HTTP 409，`data` 保持配额快照并新增 `reason`。游客主体快照可省略顶层 `dailyHardLimit`，但 `deviceQuota.dailyHardLimit` 仍然生效；旧客户端可忽略新增字段。
- 若账号与设备常规余量最小值 + `extraRemaining` 仍不足：`allowed: false`、`batchId: null`、`chargedCount: 0`，`quota` 返回实时余量及 `isGuest` / `extraRemaining`。

### 1.1a 独立下载换源 V3

启动配置 `downloadProtocolVersion: 3` 表示支持以下接口。没有该字段的 Server 继续走 V2，已预检的任务固定使用原协议，不跨版本续传。

- `POST /api/song-downloads/v3/prepare` 使用独立批次空间，预检冻结策略与映射版本。能够接收 KL 实际下载源的客户端在请求中传入 `supportsKgLiteFallback: true`。省略时走旧候选列表。预检只登记任务。
- `POST /api/song-downloads/v3/link`：设备凭证和账号授权规则同上，请求体为 `{clientBatchId,taskId}`。实际候选由 Server 决定，客户端不提供目标音源 ID。

成功响应为标准 `{code:0,success:true,data:{...}}`，data 示例：

```json
{
  "originSource": "kg",
  "originSongId": "0123456789abcdef0123456789abcdef",
  "requestedQualityKey": "kg:flac",
  "actualSource": "wy",
  "actualSongId": "123456",
  "actualQualityKey": "wy-level:lossless",
  "resourceIdentity": "<64位十六进制>",
  "extension": "flac",
  "switched": true,
  "downgraded": false,
  "url": "https://example.invalid/music.flac"
}
```

可选诊断字段 `matchScore`、`policyRevision`、`mappingRevision`。首次成功后在同一个配额事务锁定实际音源、歌曲、音质和资源身份；重复发放按现有规则扣次，但不能重新选择其他资源；失败候选不扣次。客户端以资源身份及 HTTP 续传验证器判断是否允许复用部分文件。原曲封面、歌词、歌曲身份不随下载换源改变。

默认策略关闭。启用后 KG 下载默认同档按 KL → KW → WY → QQ → KG 尝试，低档由后台策略控制。KL 使用原始 FileHash、专辑标识和独立音质，确认为同曲且当前支持下载才会参与。播放换源独立保存。

管理员接口：

- `GET/PUT /api/admin/song-downloads/source-fallback-policy`：读取/保存 `rules.kg`，支持启用、模式、音源顺序、降档、匹配阈值、时长偏差、搜索数量、缓存 TTL；版本由 Server 递增。
- `GET/PUT /api/admin/song-downloads/quality-mapping`：读取/保存 `mapping`，普通音质按 `bands` 从低到高配置各源 quality key；特殊档通过 `special` 显式映射及可选降级目标。
- 两者分别保存在 `songDownload.sourceFallbackPolicy`、`songDownload.qualityMapping`，与播放配置无关。下载匹配缓存独立存储在 `download_source_match_cache`，不缓存链接或凭证。

### 1.2 查询当前下载配额

- **Method / Path**: `GET /api/song-downloads/quota`
- **Headers**: 同上
- **Response (`code: 0`)**: 返回 `SongDownloadQuotaSnapshot`。

---

### 1.3 新版预检与发放计次

使用 `POST /api/song-downloads/v2/prepare` 预检，并通过取链代理按任务发放。预检只登记任务，每次成功发放完整可用的媒体直链均扣一次，包括同任务重试、重签与缓存命中。失败不扣次。见[新版下载计次](../music/playbackProxy.md#新版下载计次)。

## 2. 管理后台接口 (`/api/admin/song-downloads/*`，需 Admin JWT + 加密)

| 接口 | Method | 说明 |
| --- | --- | --- |
| `/api/admin/song-downloads/overview?days=7\|30\|90` | `GET` | 概览统计、音源/平台占比及零填充日趋势 |
| `/api/admin/song-downloads/top-songs?days=7\|30\|90\|all&source=all\|kg\|wy\|kw\|cloud&offset&limit` | `GET` | 歌曲下载 Top 排行（标准分页：`{ list, total, offset, limit, hasMore }`） |
| `/api/admin/song-downloads/top-subjects?subjectType=user\|device&days=7\|30\|90\|all&startDay&endDay&source&platform&keyword&sort=downloads\|activeDays\|batches\|lastDownloadedAt&offset&limit` | `GET` | 下载主体排行榜：账号榜按 `user_id` 聚合，游客设备榜按 `subject_key`（`<kind>:<deviceId>`）聚合；返回 `downloadCount`、`batchCount`、`activeDays`、`uniqueSongs`、`firstDownloadedAt`、`lastDownloadedAt` 及展示名/联系方式（标准分页） |
| `/api/admin/song-downloads/records?keyword&source&platform&subjectType&userId&deviceId&startDay&endDay&offset&limit` | `GET` | 用户/设备下载动态流水（标准分页：`{ list, total, offset, limit, hasMore }`）；传 `userId` 可查询指定账号的全部下载记录 |
| `/api/admin/song-downloads/tier-policies` | `GET / PUT` | 读取/保存四档配额、设备模式 `device`（null 跟随当前档位，或日周月总固定上限）、单日下载上限 `dailyHardLimit` 与单次批量下载上限策略（游客、大众用户含 `standardBatchLimit`、新注册赠送额外次数、`vipTiers` 动态多档含 `batchLimit`） |
| `/api/admin/song-downloads/default-quota` | `GET / PUT` | 兼容入口：读取/保存游客默认配额 |
| `/api/admin/song-downloads/quotas?subjectType=all\|user\|device&keyword&offset&limit` | `GET` | 分页查询用户/设备配额与用量状态（含 `tierSource` 与 `extraRemaining`） |
| `/api/admin/song-downloads/quotas/batch` | `PUT` | 批量设置多主体独立覆盖、增减 `extraDelta` 及计数重置（1–500 个主体） |
| `/api/admin/song-downloads/quotas/:subjectType/:subjectKey` | `GET / PUT` | 读取/设置单个主体独立覆盖、覆盖 `extraBalance` 及计数重置 |

> 分页说明：`/top-songs`、`/top-subjects`、`/records`、`/quotas` 四个分页接口均接收 `offset`（默认 `0`）、`limit` 参数，统一返回 `PaginatedListData<T>` 结构 `{ list, total, offset, limit, hasMore }`。`/top-subjects` 的 `startDay` / `endDay` 按北京时间 `YYYY-MM-DD` 生效且优先于 `days`；`keyword` 在账号榜匹配用户 ID / 用户名 / 昵称 / 邮箱，在游客设备榜匹配设备 ID / 设备名 / 主体键。

## 永久次数流水（v35）
独立业务账本与 Admin/本人查询详见 [永久下载次数流水](./extraLedger.md)。

## 设备实例归属组（V38）

共享计次按设备类型、原指纹和服务器配额归属组；已验签实例和人工确认的旧批次随归属组拆分/合并，无法确定归属的历史保留原共享组。拆分后未核实实例下载返回 HTTP 403 / DEVICE_INSTANCE_REVIEW_REQUIRED，旧实例版本返回 401。详见[设备实例 V2](../device/deviceInstanceV2.md)。
