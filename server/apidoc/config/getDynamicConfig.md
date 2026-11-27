# 获取单条动态配置

根据配置唯一 ID 读取动态配置内容，类型包括 `html`、`string`、`number`、`url`。

- **请求方法**：`GET`
- **请求路径**：`/api/config/get`
- **需要鉴权**：否
- **加密模式**：明文白名单路径

---

## 请求参数

### Query Parameters

| 参数名 | 类型 | 必填 | 说明与限制 |
| :--- | :--- | :--- | :--- |
| `id` | `string` | 是 | 动态配置的唯一标识 ID（例如 `listen_together_max_people`） |

H5 下载配额说明的蓝色提示读取 `quote_explain`，在后台动态配置中使用 `html` 类型。正文可使用段落、换行及行内文字标签，并设置内联文字颜色、字号、粗细、字形和装饰。文案中的 `${pageName}` 渲染为「配额提升页面」链接。配置缺失、读取失败或无可渲染内容时显示页面默认文案。

### 请求示例

```http
GET /api/config/get?id=listen_together_max_people HTTP/1.1
```

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "id": "listen_together_max_people",
    "type": "number",
    "content": "20"
  },
  "success": true
}
```

### 响应字段说明

| 字段名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | `string` | 配置 ID |
| `type` | `string` | 数据类型，固定为 `html`、`string`、`number` 或 `url` |
| `content` | `string` | 配置内容（字符串表示） |

### 常见错误响应

```json
{
  "code": 404,
  "msg": "配置不存在",
  "data": null,
  "success": false
}
```
