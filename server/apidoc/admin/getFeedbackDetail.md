# 查看用户反馈详情

管理后台获取单条反馈的完整信息：描述、备注、历史联系方式、附件图片 URL、设备环境、管理员回复与已读状态。

- **请求方法**：`GET`
- **请求路径**：`/api/admin/feedback/:id`
- **需要鉴权**：是（`Authorization: Bearer <AdminToken>`）
- **加密模式**：端到端加密

---

## 请求参数

### Path Parameters

| 参数名 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `id` | `string` | 是 | 反馈记录 ID |

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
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
    "firstImageUrl": "/uploads/feedback/sample.jpg",
    "device": { "brand": "Google", "model": "Pixel 8", "appVersion": "2.1.0" },
    "images": ["/uploads/feedback/sample.jpg"],
    "replyContent": "已在 2.2.1 版本修复，请更新后重试。",
    "replyImages": ["https://cdn.example.com/pisamusic/feedback/fb_123/reply/1.png"]
  },
  "success": true
}
```

| 字段名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `contact` | `string \| null` | 历史联系方式，仅详情保留只读展示 |
| `images` | `string[]` | 用户上传的附件地址 |
| `replyContent` | `string \| null` | 回复文字，`null` 表示未回复 |
| `replyImages` | `string[]` | 回复图片地址（服务端按 fileId 还原） |
| `device` | `object` | 提交时上报的设备环境 |

### 常见错误响应

- `400 无效的反馈 ID`
- `404 反馈不存在`
