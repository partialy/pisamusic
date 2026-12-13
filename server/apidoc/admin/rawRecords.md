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

URL 中的 id 表示已注册实体的单列主键（id、uuid、event_id 或 batch_id）。id 限定为字母、数字、下划线、连字符，用户 ID 最长 128，其余最长 191。禁止额外 query 参数。服务端按当前 SQLite 或 MySQL 5.7 实际表结构发现字段，包含已存在生成列；只有明确安全分类的实际字段进入参数化 SELECT 投影。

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

fields 按实际 Schema 顺序返回；name 是数据库原字段名，type 是声明类型，label 是中文说明；visibility=visible/masked/hidden。hidden 不包含 value；masked 仅提供过滤后的安全内容。未知列只返回元数据，待登记后才允许读值。数据库 NULL 保持 null，空串保持空串，安全整数保持数字，超安全整数和精确小数按十进制字符串返回并标记 valueEncoding=decimal-string。枚举 displayValue 不覆盖数据库存储状态。时间戳为原始毫秒数，由 Admin 附加本地时间说明。extra_info 保留安全原文本或过滤后的 JSON 文本，无法解析时隐藏；自由文本检测到疑似凭据时隐藏。密码哈希和验证码明文不进入 SQL 可读投影；不提供解密、揭示或绕过按钮。

| HTTP | 说明 |
| --- | --- |
| 200 | 查询成功 |
| 400 | 非法实体、ID 或额外参数 |
| 401 | 管理员身份未通过验证 |
| 404 | 记录不存在或已删除 |
| 500 | 查询失败，不返回数据库异常详情 |

每次有效管理员请求记录结构化 admin.raw_record.read 事件（actor、entity、id、at、result），不记录字段值、凭据或完整异常。审计走现有服务端运行日志，不新增表。Admin 的字段视图和原始 JSON 均是同一安全只读快照，不是无损数据库备份。
