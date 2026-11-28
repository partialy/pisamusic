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

### 登录通知

PM 系统账号登录页和 yixi 登录弹窗读取 `login_page_notice`，配置类型为 `object_array`。按数组顺序渲染纯文本片段。 `bold` 用字符串 `"1"` 加粗，`color` 支持 `#RRGGBB` 或 `default`，`lineBreaksAfter` 用整数字符串表示片段后的换行数（客户端最多应用 8 个连续换行）。缺失、空配置或请求失败时隐藏通知。

`title` 使用字符串 `"0"` 或 `"1"`。第一条标记为 `"1"` 且正文非空的片段提取为左上角标签，其余片段按原顺序作为正文。无有效标题时使用「登录通知」，旧配置可省略该字段。

```json
[
  { "text": "登录须知", "title": "1", "bold": "0", "color": "default", "lineBreaksAfter": "0" },
  { "text": "请使用已注册的账号登录。", "title": "0", "bold": "0", "color": "default", "lineBreaksAfter": "0" }
]
```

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
