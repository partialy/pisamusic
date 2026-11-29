# 查询我的反馈记录

分页查询当前登录账号提交的用户反馈记录、处理状态与管理员回复，按创建时间倒序返回；不支持客户端删除。归属只按 `user_id` 判定，设备凭证不再参与查询。

- **请求方法**：`GET`
- **请求路径**：`/api/feedback`
- **需要鉴权**：是（强制 `Authorization: Bearer <UserToken>`；未登录返回 `401`）
- **加密模式**：受系统 AES-GCM 响应加密保护（客户端携带 `x-pm-random` 与 `x-pm-enc-ver: 1`）

---

## 请求参数

### Headers

| 请求头 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `Authorization` | `string` | 是 | `Bearer <UserToken>` |

### Query 参数

| 参数名 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :--- | :--- | :--- |
| `offset` | `number` | 否 | `0` | 偏移量（`>= 0`） |
| `limit` | `number` | 否 | `20` | 每页条数（`1-100`） |

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "success",
  "data": {
    "list": [
      {
        "id": "e4b1a134-8b6b-4e89-8d39-65231bfa2833",
        "createdAt": "2026-11-24T10:30:00.000Z",
        "feedbackType": "bug",
        "description": "播放无损音质时偶尔闪退",
        "contact": null,
        "status": "replied",
        "processedAt": null,
        "remark": "机型：Pixel 8",
        "replyContent": "已在 2.2.1 版本修复，请更新后重试。",
        "replyImages": ["https://cdn.example.com/pisamusic/feedback/xxx/reply/1.png"],
        "repliedAt": "2026-11-25T09:00:00.000Z",
        "replyRead": false,
        "imageCount": 1,
        "firstImageUrl": "/uploads/feedback/sample.jpg",
        "images": ["/uploads/feedback/sample.jpg"]
      }
    ],
    "total": 1,
    "offset": 0,
    "limit": 20,
    "hasMore": false
  },
  "success": true
}
```

### 响应字段说明

| 字段名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `status` | `string` | `pending` 进行中 / `replied` 已回复 / `processed` 已关闭 |
| `remark` | `string \| null` | 提交时填写的备注 |
| `replyContent` | `string \| null` | 管理员回复文字，`null` 表示未回复 |
| `replyImages` | `string[]` | 回复图片公网地址（服务端按 fileId 还原，已删除的对象自动跳过） |
| `repliedAt` | `string \| null` | 回复时间 |
| `replyRead` | `boolean` | 当前账号是否已读该回复 |
| `contact` | `string \| null` | 历史备注联系方式，新提交恒为 `null`，客户端不应展示 |

### 常见错误响应

- `401 账号登录已失效，请重新登录`
- `500 查询反馈记录失败`
