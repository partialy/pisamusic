# 管理默认账号头像

全部接口使用 Admin JWT 与既有 AES-GCM JSON 契约。图片不经过 Server 上传接口。

1. `GET /api/admin/users/default-avatar`：获取当前默认头像 URL。
2. `POST /api/admin/users/default-avatar/upload-token`：传入 `{ "fileSize": 12345, "mimeType": "image/jpeg" }`，返回现有小文件 StorageUploadTicket，按配置使用七牛 POST 或 R2 PUT。
3. 浏览器使用凭证向公开 OSS 直接上传图片。
4. `POST /api/admin/users/default-avatar/complete`：传入 `{ "sessionId": "<上传会话 ID>" }`。Server 校验会话归属、对象大小、真实格式与正方形尺寸，登记文件账本并切换默认头像。

Admin 将 JPG/PNG/WebP 居中裁切、压缩为 512 × 512 JPEG。Server 仅从 OSS 有界读取图片校验，要求 JPEG 长边 ≤1024px，大小 ≤256 KiB，不保存本地文件。

查询及确认响应 data：

```json
{
  "avatarUrl": "/static/account-avatars/default.jpg?v=<fileId>"
}
```

对象 key 为 `pisamusic/default-account-avatars/<uuid>.jpg`，登记为系统所有的 account-avatar 文件，当前文件 ID 保存在私有运行配置 `auth.defaultAvatarFileId`。当前默认头像禁止删除，旧图保留供管理端清理。旧静态地址保持兼容，通过 302 跳转到当前 OSS 对象；未设置或资源记录不可用时回退包内 JPG。反向代理需将该路径交给 Server。多实例的配置缓存刷新沿用现有运行配置机制。

仅影响 `avatarKey=default` 的用户及以后注册或恢复默认的用户，不修改自定义头像。Admin 立即刷新预览和列表，客户端刷新账号资料后取得新版 URL。
