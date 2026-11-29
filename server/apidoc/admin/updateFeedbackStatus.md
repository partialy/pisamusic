# 更新用户反馈处理状态

管理后台关闭或重新打开反馈记录。`replied` 状态由 [replyFeedback](replyFeedback.md) 回复动作产生，不能通过本接口设置。

- **请求方法**：`PATCH`
- **请求路径**：`/api/admin/feedback/:id/status`
- **需要鉴权**：是（`Authorization: Bearer <AdminToken>`）
- **加密模式**：端到端加密

---

## 请求参数

### Path Parameters

| 参数名 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `id` | `string` | 是 | 反馈记录 ID |

### Request Body (JSON)

| 字段名 | 类型 | 必填 | 说明与限制 |
| :--- | :--- | :--- | :--- |
| `status` | `string` | 是 | 只接受 `pending`（恢复待处理）或 `processed`（关闭） |

### 请求示例

```json
{
  "status": "processed"
}
```

---

## 状态流转规则

| 当前状态 | 目标状态 | 结果 |
| :--- | :--- | :--- |
| `pending` | `processed` | 允许，记录 `processed_at` |
| `replied` | `processed` | 允许，`processed_at`，**关闭后用户不再收到回复提醒** |
| `processed` | `pending` | 仅当没有回复时允许 |
| `processed`（已回复） | `pending` | 拒绝 `409` |
| 任意 | `replied` | 拒绝 `400`，只能通过回复操作进入 |

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "反馈已关闭",
  "data": {
    "id": "fb_123",
    "status": "processed",
    "processedAt": "2026-11-27T10:00:00.000Z"
  },
  "success": true
}
```

`data` 为完整反馈详情，字段同 [getFeedbackDetail](getFeedbackDetail.md)。

### 常见错误响应

- `400 状态必须为 pending 或 processed`
- `400 已回复状态只能通过回复操作产生`
- `404 反馈不存在`
- `409 只有已关闭的反馈才能恢复为待处理`
- `409 该反馈已有回复，不能恢复为待处理`
