# 获取反馈回复图片上传凭证

为单条反馈申请七牛上传凭证，用于上传管理员回复图片。只有 `pending` 且未回复的反馈可以申请。

- **请求方法**：`POST`
- **请求路径**：`/api/admin/feedback/:id/reply-images/upload-token`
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
| `fileName` | `string` | 是 | 原始文件名，扩展名仅支持 `.jpg` / `.jpeg` / `.png` / `.webp` |
| `fileSize` | `number` | 是 | 文件字节数，1B - 10MB |
| `mimeType` | `string` | 否 | `image/jpeg` / `image/png` / `image/webp` |

### 请求示例

```json
{
  "fileName": "screenshot.png",
  "fileSize": 512000,
  "mimeType": "image/png"
}
```

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "上传凭证已生成",
  "data": {
    "provider": "qiniu",
    "uploadToken": "qiniu-upload-token",
    "uploadUrl": "https://upload.qiniup.com",
    "key": "pisamusic/feedback/fb_123/reply/9f2c1d3e-....png",
    "bucket": "pisa-public-image",
    "domain": "https://img.example.com",
    "cdnDomain": "https://cdn.example.com",
    "downloadUrl": "https://cdn.example.com/pisamusic/feedback/fb_123/reply/9f2c1d3e-....png",
    "expiresAt": 1795000000000
  },
  "success": true
}
```

上传完成后必须调用 [feedbackReplyImageComplete](feedbackReplyImageComplete.md) 登记 `file_records`。

### 常见错误响应

- `400 反馈 ID 格式不正确`
- `400 反馈不存在`
- `400 该反馈已关闭，无法回复`
- `400 该反馈已回复，不能重复回复`
- `400 反馈回复单张图片大小必须在 1B 至 10MB 之间`
- `400 反馈回复图片仅支持 jpg、png、webp`
