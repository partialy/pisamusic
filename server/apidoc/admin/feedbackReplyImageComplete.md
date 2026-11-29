# 登记反馈回复图片

七牛直传完成后登记回复图片：服务端校验对象 key 归属与真实大小，写入 `file_records`（`usage_type = feedback-reply-image`），返回 `fileId` 与访问地址。

- **请求方法**：`POST`
- **请求路径**：`/api/admin/feedback/:id/reply-images/complete`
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
| `bucket` | `string` | 是 | 七牛空间名，必须与 `upload-token` 返回一致 |
| `key` | `string` | 是 | 七牛对象 key，必须以 `pisamusic/feedback/<反馈ID>/reply/` 开头 |
| `fileName` | `string` | 是 | 原始文件名 |
| `mimeType` | `string` | 否 | 七牛返回或本地判断的 MIME |
| `fileSize` | `number` | 是 | 文件字节数，必须与服务端 `stat` 结果一致 |

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "回复图片已登记",
  "data": {
    "fileId": "0f7d4f4e-7f5b-4a4f-9c31-3c3f0b8f0a11",
    "bucket": "pisa-public-image",
    "objectKey": "pisamusic/feedback/fb_123/reply/9f2c1d3e-....png",
    "fileName": "screenshot.png",
    "mimeType": "image/png",
    "fileSize": 512000,
    "url": "https://cdn.example.com/pisamusic/feedback/fb_123/reply/9f2c1d3e-....png"
  },
  "success": true
}
```

把 `fileId` 放入 [replyFeedback](replyFeedback.md) 的 `imageFileIds` 完成回复。

### 常见错误响应

- `400 回复图片登记参数不完整`
- `400 七牛文件 key 与反馈 ID 不匹配`
- `400 反馈回复图片实际大小与声明不一致`
- `400 该反馈已关闭，无法回复` / `400 该反馈已回复，不能重复回复`

> 已登记但未用于回复的图片由「文件管理」按 `feedback-reply-image` 用途清理，取消编辑时不即时删除。
