# 获取单条动态配置

根据配置唯一 ID 读取动态配置内容，类型包括 `html`、`string`、`number`、`url`、`object_array`、`string_array`。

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
| `type` | `string` | 数据类型，见本页开头 |
| `content` | `string` | 配置内容。数组类型返回 JSON 文本，客户端解析后得到数组 |

### 提升配额获取方式

H5 提升配额页通过 `GET /api/config/get?id=gain_method` 读取 `object_array`。每个对象的 `title` 为显示名称，`icon` 支持 `checkin`、`redeem`、`contact`、`link`，`target` 填已登记的 H5 页面路径。列表按数组顺序显示。

`enable` 控制显示状态。 `0` 隐藏，`1` 对所有用户显示，`2` 仅对当前 VIP 用户显示。未配置时默认 `1`，保存时接受数字或对应的字符串，统一存为字符串。公开接口仍返回配置的所有条目，页面根据宿主账号或后台预览身份筛选。

后台创建同名配置可覆盖下面的默认数据。保存空数组可清空入口，删除后台配置会恢复默认项。示例为 `data.content` 解析后的值。

```json
[
  { "title": "签到", "icon": "checkin", "target": "/checkin", "enable": "1" },
  { "title": "兑换码", "icon": "redeem", "target": "/redeem", "enable": "1" },
  { "title": "联系作者", "icon": "contact", "target": "/contact", "enable": "1" }
]
```

### 常见错误响应

```json
{
  "code": 404,
  "msg": "配置不存在",
  "data": null,
  "success": false
}
```
