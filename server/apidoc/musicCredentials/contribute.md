# 用户投稿三方账号凭据

将已登录用户的第三方音乐账号 Cookie 投稿至服务端号池（默认不启用 `enabled=0`，由管理员在后台手动审核并启用）。

- **请求路径**：`POST /api/music-credentials/contribute`
- **鉴权要求**：User Token（`Authorization: Bearer <token>`），全链路走系统 AES-GCM 加密。
- **限流**：单 IP 每 60 秒最多 20 次请求。

## 请求体

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `source` | `string` | 是 | 支持 `kg`、`wy`、`qq`、`migu`、`fivesing`、`qianqian` |
| `cookie` | `string` | 是 | 完整请求头格式 Cookie |
| `accountId` | `string` | 否 | 客户端校验后提取的第三方账号标识，辅助计算账号指纹去重 |

## 响应

- **200 OK（投稿成功）**：
  ```json
  {
    "code": 0,
    "msg": "投稿成功，感谢您的贡献，奖励会审核通过后下发。",
    "success": true,
    "data": {
      "id": "...",
      "source": "qq",
      "name": "user@example.com",
      "enabled": false
    }
  }
  ```
  `name` 优先取当前用户真实邮箱（排除 `@phone.invalid` 占位），其次取手机号，最后兜底用户名或用户 ID。

- **409 Conflict（重复投稿）**：
  按 `(source, account_fingerprint)` 判重（同一用户允许投同一音源的不同三方账号）。
  ```json
  {
    "code": 409,
    "msg": "请勿重复投稿，如需取消投稿请前往反馈提交",
    "success": false,
    "data": null
  }
  ```

- **401 Unauthorized**：账号登录已失效。
- **400 Bad Request**：不支持的音源或 Cookie 格式不完整。
- **503 Service Unavailable**：`MUSIC_CREDENTIALS_KEY` 未配置或数据库结构未就绪。
