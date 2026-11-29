# 分页查询用户反馈列表

管理后台分页查询用户提交的问题反馈列表，支持按状态（`pending` / `replied` / `processed`）、类型、是否已回复和关键词筛选。

- **请求方法**：`GET`
- **请求路径**：`/api/admin/feedback`
- **需要鉴权**：是（`Authorization: Bearer <AdminToken>`）
- **加密模式**：端到端加密

---

## 请求参数

### Query Parameters

| 参数名 | 类型 | 必填 | 说明与限制 |
| :--- | :--- | :--- | :--- |
| `status` | `string` | 否 | 状态过滤：`pending`（进行中）/ `replied`（已回复）/ `processed`（已关闭） |
| `type` | `string` | 否 | 类型过滤，只校验格式 `^[a-z][a-z0-9_-]{0,31}$`，允许历史已移除的类型值 |
| `hasReply` | `string` | 否 | `true` 只看已回复，`false` 只看未回复 |
| `keyword` | `string` | 否 | 反馈 ID / 描述 / 历史联系方式 / 备注 模糊搜索 |
| `offset` | `number` | 否 | 分页起始偏移量，默认 0 |
| `limit` | `number` | 否 | 每页条数（默认 20） |

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "list": [
      {
        "id": "fb_123",
        "createdAt": "2026-11-26T14:30:00.000Z",
        "feedbackType": "bug",
        "description": "部分无损歌曲播放出现缓冲卡顿",
        "contact": null,
        "status": "replied",
        "processedAt": null,
        "remark": "Pixel 8，Android 16",
        "hasReply": true,
        "replyRead": false,
        "repliedAt": "2026-11-27T09:00:00.000Z",
        "imageCount": 1,
        "firstImageUrl": "/uploads/feedback/sample.jpg"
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
| `remark` | `string \| null` | 提交备注 |
| `hasReply` | `boolean` | 是否已有回复 |
| `replyRead` | `boolean` | 用户是否已读回复 |
| `repliedAt` | `string \| null` | 回复时间 |
| `contact` | `string \| null` | 历史联系方式，新提交恒为 `null`，列表不再展示 |

### 常见错误响应

- `400 无效的反馈状态`
- `400 无效的反馈类型`
