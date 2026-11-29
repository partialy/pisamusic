# 回复用户反馈（一次性）

管理员对单条反馈进行一次回复，内容为文字 + 图片（图片先走七牛三段式上传）。回复成功后状态自动变为 `replied`，并把 `reply_read` 置 0，登录用户下次冷启动即可收到提醒。

- **请求方法**：`POST`
- **请求路径**：`/api/admin/feedback/:id/reply`
- **请求类型**：`application/json`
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
| `content` | `string` | 否 | 回复文字，trim 后 1-2000 字；与 `imageFileIds` 至少提供一种 |
| `imageFileIds` | `string[]` | 否 | 已登记的回复图片 fileId，最多 9 个；必须由本反馈的 `reply-images/complete` 产生 |

### 请求示例

```json
{
  "content": "已在 2.2.1 版本修复，请更新后重试。",
  "imageFileIds": ["0f7d4f4e-7f5b-4a4f-9c31-3c3f0b8f0a11"]
}
```

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "回复已发送",
  "data": {
    "id": "fb_123",
    "status": "replied",
    "replyContent": "已在 2.2.1 版本修复，请更新后重试。",
    "replyImages": ["https://cdn.example.com/pisamusic/feedback/fb_123/reply/1.png"],
    "repliedAt": "2026-11-27T09:00:00.000Z",
    "replyRead": false
  },
  "success": true
}
```

`data` 为完整的反馈详情结构，字段同 [getFeedbackDetail](getFeedbackDetail.md)。

### 常见错误响应

- `400 回复内容不能为空`（文字与图片都为空）
- `400 回复内容不能超过 2000 字`
- `400 回复图片最多 9 张`
- `400 回复图片无效或不属于该反馈`
- `404 反馈不存在`
- `409 该反馈已回复，不能重复回复`
- `409 该反馈已关闭，无法回复`

---

## 约束说明

- 只有 `pending` 状态且尚无回复的记录可以回复，写入使用条件 UPDATE 保证并发安全。
- 回复是**一次性**的，不支持编辑或追加；需要补充信息时请关闭后由用户重新提交。
- 反馈关闭（`processed`）后不再向下发提醒，因此「关闭已回复记录」等于静默取消提醒。
