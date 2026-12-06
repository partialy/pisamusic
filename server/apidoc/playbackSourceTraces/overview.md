# 自动换源流程追踪接口

记录客户端（Android `pm` 与后续 PC `yixi`）启用自动换源时的完整决策与分源执行过程，用于排查是否走换源及具体卡点。

- 数据库表：`playback_source_traces`（Schema v32，SQLite / MySQL 5.7 同构）。
- 留存策略：服务端默认每小时自动清理 `received_at` 超过 30 天的历史记录，并支持后台手动清理。

---

## 1. 客户端批量上报

- **请求路径**：`POST /api/playback-source-traces`
- **加密与鉴权**：默认走系统 AES-GCM 加密协议；可选 `Authorization: Bearer <userJwt>`（允许游客上报），可选请求头 `x-pm-device-id`。
- **请求限制**：单批最多 100 条，Body 上限 5MB，IP 限流 60 秒 30 次。

### 请求体

```json
{
  "environment": {
    "platform": "android",
    "deviceId": "device-uuid",
    "appVersion": "2.9.0",
    "appVersionCode": 290,
    "osVersion": "14",
    "deviceModel": "Pixel 8",
    "networkType": "wifi"
  },
  "traces": [
    {
      "traceId": "11111111-1111-4111-8111-111111111111",
      "occurredAt": 1765000000000,
      "triggerReason": "initial",
      "policyRevision": 3,
      "policyMode": "prefer",
      "enteredFallback": true,
      "skipReason": null,
      "tryOrder": "kw,wy,qq,kg",
      "originSource": "kg",
      "originSongId": "hash-abc",
      "originTitle": "晴天",
      "originArtist": "周杰伦",
      "originDurationSec": 269,
      "originInfoJson": "{...}",
      "kwInfoJson": "{...}",
      "wyInfoJson": "{...}",
      "qqInfoJson": null,
      "kgInfoJson": null,
      "extraSourcesJson": null,
      "finalOutcome": "switched_success",
      "actualSource": "wy",
      "actualSongId": "186016",
      "actualQualityKey": "wy-level:standard",
      "isSwitched": true,
      "fromMatchCache": false,
      "fromPhysicalCache": false,
      "failedStage": null,
      "errorSummary": null,
      "totalDurationMs": 530,
      "timelineJson": "[...]"
    }
  ]
}
```

### 响应体

```json
{
  "code": 0,
  "msg": "换源流程记录上报成功",
  "success": true,
  "data": {
    "receivedCount": 1,
    "acceptedCount": 1,
    "duplicateCount": 0,
    "acceptedTraceIds": ["11111111-1111-4111-8111-111111111111"]
  }
}
```

> 按 `traceId` 主键幂等去重；服务端会自动剥离 JSON 字段中的 URL Query 签名参数并对敏感键（cookie/token/secret 等）脱敏。

---

## 2. 管理后台查询与清理

全部挂载在 `/api/admin/playback-source-traces`，要求管理员 JWT 鉴权，响应头 `Cache-Control: private, no-store`。

| Method | 路径 | 说明 |
| :--- | :--- | :--- |
| `GET` | `/api/admin/playback-source-traces` | 统一分页（`offset`/`limit`）+ 多维筛选（`platform`、`finalOutcome`、`originSource`、`actualSource`、`enteredFallback`、`policyRevision`、`userId`、`keyword`、`from`、`to`），返回 `{ list, total, offset, limit, hasMore, summary }`，列表项包含轻量 `sourceSteps` 链路胶囊摘要 |
| `GET` | `/api/admin/playback-source-traces/overview` | 按相同筛选条件返回汇总统计 `summary` |
| `GET` | `/api/admin/playback-source-traces/:traceId` | 返回单条完整详情（含解析后的 `originInfo`、`kwInfo`、`wyInfo`、`qqInfo`、`kgInfo`、`extraSources`、`timeline`） |
| `DELETE` | `/api/admin/playback-source-traces` | 手动清理：请求体 `{ "mode": "before_days", "days": 30 }`（1~365 天）或 `{ "mode": "all" }`，返回 `{ mode, days, cutoff, deleted, remaining, hasMore }` |
