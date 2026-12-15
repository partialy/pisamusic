# 导出设备档案（JSON / CSV / Markdown）

- **请求方法**：`GET`
- **请求路径**：
  - Android 设备：`/api/admin/device/:id/export`
  - PC 桌面端设备：`/api/admin/desktop-device/:id/export`
- **鉴权与加密**：Admin JWT + 加密协议

## Query 参数

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `format` | `string` | 否 | `json` | 导出格式：`json`、`csv`（UTF-8 BOM）、`markdown`（支持别名 `md`） |
| `sections` | `string` | 否 | 全部模块 | 逗号分隔的自选模块：`overview`（基本信息）、`accounts`（关联账号及注册历史）、`instances`（P-256 验签实例及拆分/合并记录）、`legacyBatches`（无验签归属下载批次及人工归属操作记录）、`auditLogs`（近 90 天审计日志） |

## 响应示例 (`code: 0`)

```json
{
  "code": 0,
  "msg": "success",
  "success": true,
  "data": {
    "format": "json",
    "fileName": "设备档案-android-Xiaomi-24129PN74C-b89e64e7-2026-12-15.json",
    "mimeType": "application/json;charset=utf-8",
    "content": "..."
  }
}
```

## 安全与脱敏说明

- 导出结果不返回 `users.password_hash`、`device_verified_instances.public_key` 或验证码明文。
- 单表子项导出上限为 5000 条，超出时在 JSON 中标记 `truncated: true`。
- CSV 单元格包含公式注入防护，并前置 `\ufeff` UTF-8 BOM 以兼容 Excel 直接打开。
