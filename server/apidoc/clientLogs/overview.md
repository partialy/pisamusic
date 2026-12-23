# 客户端诊断日志与策略下发接口（Schema v33）

用于接收已登录客户端（Android `pm`，预留 PC `yixi` 扩展）上报的脱敏通用诊断日志，并提供 Admin 分区管理、策略下发（随 `/api/config/bootstrap` 与 `/api/config/startup`）、清理与操作审计能力。

- 数据库表：`client_log_events`、`client_log_upload_batches`、`client_log_audit_logs`（Schema v33，SQLite / MySQL 5.7 同构，已注册 `MYSQL_TABLES` 与恢复校验）。
- 隐私与访客边界：日志不含搜索原词、Cookie、Token、签名与绝对路径；HTTP ≥400 的失败请求可采集脱敏后的响应正文（≤8 KiB，仅用于后端排障，客户端界面不展示）；未登录访客禁止上报，通用上报接口强制 `requireUserJwt`。
- 留存策略：服务端每 6 小时按各模块 `serverRetentionDays` 自动分批清理，同时支持后台预览与手动清理。

---

## 1. 客户端批量上报

- **请求路径**：`POST /api/client-logs/batches`
- **加密与鉴权**：默认走系统 AES-GCM 加密协议；**必须**携带 `Authorization: Bearer <userJwt>`（访客返回 401）；建议携带 `x-pm-device-id`。
- **请求限制**：单批最多 100 条，序列化体积上限 512 KiB，IP 限流 60 秒 30 次。
- **策略校验**：服务端校验当前 `clientLogging.policy`（全局/自动/手动总开关关闭返回 403；单条事件若所属模块关闭或未达自动上报最低等级，将计入 `rejectedIds`）。

### 请求体

```json
{
  "batchId": "uuid-v4",
  "platform": "android",
  "deviceId": "device-uuid",
  "appVersion": "2.9.0",
  "triggerMode": "manual",
  "policyRevision": 3,
  "events": [
    {
      "eventId": "evt-uuid",
      "traceId": "trace-uuid",
      "spanId": "span-uuid",
      "parentSpanId": null,
      "sessionId": "session-uuid",
      "occurredAt": 1796600000000,
      "elapsedMs": 123456,
      "category": "search",
      "level": "ERROR",
      "eventName": "search_failed",
      "outcome": "failed",
      "source": "KG",
      "durationMs": 412,
      "errorCode": "PARSE_ERROR",
      "message": "KG search parse failed",
      "payloadJson": "{\"entry\":\"history\",\"page\":1,\"keyword_len\":3}",
      "schemaVersion": 1
    }
  ]
}
```

### 响应体

```json
{
  "code": 0,
  "msg": "客户端日志上报成功",
  "success": true,
  "data": {
    "batchId": "uuid-v4",
    "receivedCount": 1,
    "acceptedIds": ["evt-uuid"],
    "duplicateIds": [],
    "rejectedIds": []
  }
}
```

> 按 `(installation_scope, event_id)` 唯一索引幂等去重；服务端二次递归脱敏 `payloadJson`（仅覆盖 password 家族键名），单事件 `payloadJson` 上限 65536 字符，单批上限 512 KiB / 100 条。

---

## 2. 启动配置下发（`bootstrap.loggingPolicy`）

`GET /api/config/bootstrap` 与 `POST /api/config/startup` 返回的 `bootstrap` 对象新增可选字段 `loggingPolicy`（不含服务端私有的 `serverRetentionDays`），支持全局开关、手动/自动总开关、本地容量软上限、上传网络/电量/周期/日预算与 8 个模块（`playback`、`download`、`search`、`network`、`source_match`、`crash`、`system`、`webview`）的独立采集与上报策略。客户端自动钳制到编译期硬上限（软上限 <= 50 MiB、周期 >= 15 分钟、单批 <= 100 条 / 512 KiB、正式包禁止持久 DEBUG）。

新版启用四个采集分类 `network`（网络请求）、`crash`（代码报错）、`playback`（播放错误）、`download`（下载错误）。旧分类仍兼容读取及上报。新版网络事件 `http_request` 的 `payloadJson.status` 为实际 HTTP 状态码，>=400 按 ERROR 处理，其余及无状态码按 INFO 处理。

---

## 3. 管理后台接口 (`/api/admin/client-logs`)

全部要求管理员 JWT（`requireAdminJwt`），所有分页列表严格遵循 `offset` / `limit` 契约，返回 `{ list, total, offset, limit, hasMore }`。

| Method | 路径 | 说明 |
| :--- | :--- | :--- |
| `GET` | `/api/admin/client-logs/overview?rangeDays=1\|7\|30` | 查询指定时间窗已上报条数、设备数、错误数、按模块/等级分布与最近 10 个批次 |
| `GET` | `/api/admin/client-logs/events` | 分页查询诊断日志，支持 `category`、`level`、`platform`、`deviceId`、`appVersion`、`traceId`、`keyword`、`startTime`、`endTime`、`offset`、`limit` |
| `GET` | `/api/admin/client-logs/traces/:traceId` | 按时间正序查询单条 Trace 关联事件（上限 200 条） |
| `GET` | `/api/admin/client-logs/batches` | 分页查询上报批次记录，支持 `platform`、`deviceId`、`triggerMode`、`offset`、`limit` |
| `DELETE` | `/api/admin/client-logs/events/:id` | 删除单条诊断日志并写入操作审计 |
| `POST` | `/api/admin/client-logs/events/batch-delete` | 批量删除诊断日志（`{ ids: string[] }`，单次最多 500 条）并写入操作审计 |
| `POST` | `/api/admin/client-logs/events/clear` | 按分类或全量清空诊断日志（`{ category? }`，不传清空全部）并写入操作审计 |
| `DELETE` | `/api/admin/client-logs/batches/:batchId` | 删除单条上报批次记录并写入操作审计 |
| `POST` | `/api/admin/client-logs/batches/batch-delete` | 批量删除上报批次记录（`{ batchIds: string[] }`，单次最多 500 条）并写入操作审计 |
| `POST` | `/api/admin/client-logs/batches/clear` | 全量清空上报批次记录并写入操作审计 |
| `GET` | `/api/admin/client-logs/export` | 导出脱敏日志 JSON（上限 1000 条）并记录操作审计 |
| `POST` | `/api/admin/client-logs/cleanup/preview` | 预览清理数量（`{ category?, olderThanDays }`） |
| `POST` | `/api/admin/client-logs/cleanup/execute` | 执行清理并写入操作审计 |
| `GET` | `/api/admin/client-logs/policy` | 读取当前完整日志策略（含 `serverRetentionDays`） |
| `PUT` | `/api/admin/client-logs/policy` | 校验并单事务发布新版本策略（`revision` 单调递增），同步失效 `appConfig` 缓存并写入审计 |
| `GET` | `/api/admin/client-logs/policy/history` | 查询最近 20 个历史策略版本 |
| `POST` | `/api/admin/client-logs/policy/rollback` | 按目标 `revision` 回滚并发布递增的新版本策略，同步失效缓存并写入审计 |
| `GET` | `/api/admin/client-logs/audits` | 分页查询日志管理操作审计记录 |
