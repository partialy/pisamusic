# 查询原始数据库单行（管理员）

GET /api/admin/raw-records/:entity/:id

需要有效管理员 JWT，沿用 Admin 加密协议，响应 Cache-Control: no-store。仅按主键查询单行，不支持列表、JOIN、任意 SQL、字段参数、编辑或文件导出。

| entity | 物理表 | 主键 |
| --- | --- | --- |
| user | users | id |
| android-device | device_info | id |
| desktop-device | desktop_device_info | id |
| verification-code | verification_code_records | id |
| feedback | feedback | id |
| fault-report | fault_reports | id |
| announcement | announcements | id |
| file | file_records | id |
| update-history | update_history | id |
| cloud-track | cloud_music_tracks | uuid |
| share | share_records | uuid |
| checkin-log | user_checkin_logs | id |
| song-download | song_download_records | id |
| extra-quota-log | song_download_extra_logs | id |
| redemption-code | redemption_codes | id |
| redemption-log | redemption_logs | id |
| benefit-batch | user_benefit_grant_batches | id |
| benefit-record | user_benefit_grant_records | id |
| direct-message | direct_messages | id |
| app-share | app_share_records | id |
| music-link-log | music_link_logs | id |
| scheduled-task | scheduled_tasks | id |
| scheduled-task-run | scheduled_task_runs | id |
| faq | faq_items | id |
| qa-question | qa_user_questions | id |
| website-visit | site_visit_records | id |
| website-download | download_records | id |
| announcement-read | announcement_reads | id |
| app-share-visit | app_share_visits | event_id |
| app-share-download | app_share_downloads | id |
| device-audit | user_device_audit_logs | id |
| client-log-event | client_log_events | id |
| client-log-batch | client_log_upload_batches | batch_id |
| client-log-audit | client_log_audit_logs | id |
| music-credential | music_source_credentials | id |

URL 中的 id 表示已注册实体的单列主键（id、uuid、event_id 或 batch_id）。id 限定为字母、数字、下划线、连字符，用户 ID 最长 128，其余最长 191。禁止额外 query 参数。服务端按当前 SQLite 或 MySQL 5.7 实际表结构发现字段，包含已存在生成列；实体和主键由注册表固定，读取列按实际 Schema 和[字段策略](../../src/services/rawRecord/rawRecordRegistry.ts)决定，主键值参数化。

成功响应（示例仅节选字段）：

```json
{
  "code": 0,
  "msg": "查询成功",
  "success": true,
  "data": {
    "entity": "user",
    "table": "users",
    "primaryKey": "id",
    "id": "demo",
    "dialect": "sqlite",
    "queriedAt": 1796860800000,
    "fields": [
      {"name":"id","label":"用户 ID","type":"TEXT","visibility":"visible","value":"demo"},
      {"name":"vip_enabled","label":"VIP 开关","type":"INTEGER","visibility":"visible","value":0,"displayValue":"未启用"},
      {"name":"password_hash","label":"密码哈希","type":"TEXT","visibility":"hidden","reason":"敏感字段，禁止返回"}
    ]
  }
}
```

`fields` 按 Schema 顺序返回原字段名、类型、中文说明和可见性。未知列和嵌套 JSON 可以原样查看。注册表保护字段以及 `password`、`password_hash`、`passwd` 不进入 SELECT，响应项为 `hidden` 并省略 `value`。普通文本不做猜测式过滤。NULL 保持 null，空串保持空串，超安全整数和精确小数按十进制以字符串返回并标识编码。枚举可附显示值，原存储值保持。

| HTTP | 说明 |
| --- | --- |
| 200 | 查询成功 |
| 400 | 非法实体、ID 或额外参数 |
| 401 | 管理员身份未通过验证 |
| 404 | 记录不存在或已删除 |
| 500 | 查询失败，不返回数据库异常详情 |

每次有效管理员请求记录结构化 admin.raw_record.read 事件（actor、entity、id、at、result），不记录字段值、凭据或完整异常。审计走现有服务端运行日志，不新增表。Admin 的字段视图和原始 JSON 均是同一只读诊断快照。
