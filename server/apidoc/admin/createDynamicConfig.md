# 创建动态配置

在管理后台新增一条动态配置。

- **请求方法**：`POST`
- **请求路径**：`/api/admin/dynamic-configs`
- **需要鉴权**：是（`Authorization: Bearer <AdminToken>`）
- **加密模式**：端到端加密

---

## 请求参数

### Request Headers

| Header | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `Authorization` | `string` | 是 | 格式为 `Bearer <admin_token>` |

### Request Body (JSON)

| 字段名 | 类型 | 必填 | 说明与限制 |
| :--- | :--- | :--- | :--- |
| `id` | `string` | 是 | 配置 ID（1-120 字符，仅支持字母、数字、点号、下划线、短横线） |
| `type` | `string` | 是 | `html`、`string`、`number`、`url`、`object_array` 或 `string_array` |
| `content` | `string` | 是 | 最多 50000 字符。数字须为有限值，链接须为完整的 HTTP 或 HTTPS 地址。数组传 JSON 文本 |

`object_array` 的每项是一个由非空键和字符串值组成的对象，例如 `[{"title":"签到"}]`。 `string_array` 的每项为字符串，例如 `["签到","兑换码"]`。两种类型都支持空数组，后台表单自动生成 JSON。特殊配置 `gain_method` 的字段要求见[提升配额获取方式](../config/getDynamicConfig.md#提升配额获取方式)。

### 请求示例

```json
{
  "id": "listen_together_max_people",
  "type": "number",
  "content": "20"
}
```

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "动态配置已保存",
  "data": {
    "id": "listen_together_max_people",
    "type": "number",
    "content": "20",
    "createdAt": 1700000000000,
    "updatedAt": 1700000000000
  },
  "success": true
}
```

### 常见错误响应

- `409 动态配置已存在`
- `400 配置类型或内容格式无效`
