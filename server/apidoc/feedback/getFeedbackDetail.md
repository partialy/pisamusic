# 查看单条反馈详情

根据反馈 ID 查询属于当前登录账号的单条反馈详情、管理员回复与已读状态。归属只按 `user_id` 判定。

- **请求方法**：`GET`
- **请求路径**：`/api/feedback/:id`
- **需要鉴权**：是（强制 `Authorization: Bearer <UserToken>`；未登录返回 `401`）
- **加密模式**：受系统 AES-GCM 响应加密保护

---

## 请求参数

### Path 参数

| 参数名 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `id` | `string` | 是 | 反馈记录 ID（`^[A-Za-z0-9_-]{1,128}$`） |

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "success",
  "data": {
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
    "replyRead": true,
    "imageCount": 1,
    "firstImageUrl": "/uploads/feedback/sample.jpg",
    "images": ["/uploads/feedback/sample.jpg"]
  },
  "success": true
}
```

字段含义与 [listFeedback](listFeedback.md) 一致。

### 常见错误响应

- `400 无效的反馈 ID`
- `401 账号登录已失效，请重新登录`
- `404 反馈记录不存在`（不存在或不属于当前账号）
