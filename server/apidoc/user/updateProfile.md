# 更新用户资料

修改当前登录用户的昵称、头像、性别、生日、个性签名、绑定邮箱或手机号。修改成功后自动签发并返回最新 User Token。

- **请求方法**：`PATCH`
- **请求路径**：`/api/auth/profile`
- **需要鉴权**：是（`Authorization: Bearer <UserToken>`）
- **加密模式**：端到端加密

---

## 请求参数

### Request Headers

| Header | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `Authorization` | `string` | 是 | 格式为 `Bearer <token>` |

### Request Body (JSON)

支持按需传递以下修改字段：

| 字段名 | 类型 | 必填 | 说明与限制 |
| :--- | :--- | :--- | :--- |
| `nickname` | `string` | 否 | 对外展示昵称，1-32 个字符，不可含换行，允许重复 |
| `username` | `string` | 否 | 新登录名，2-32 位中文、字母、数字、下划线或短横线，禁止 `@` 与纯 11 位数字，全库不区分大小写唯一；每自然日（UTC+8 00:00 重置）最多修改 5 次（同值不计次，仅改大小写计次） |
| `gender` | `string \| null` | 否 | `male`、`female`、`non_binary`、`other`、`prefer_not_to_say`，或传 `null` 清除 |
| `birthday` | `string \| null` | 否 | 有效公历日期 `YYYY-MM-DD`，不晚于当前 UTC 日期，或传 `null` 清除 |
| `bio` | `string \| null` | 否 | 个性签名，最多 160 字。空白或 `null` 清除，省略保留 |
| `avatarKey` | `string` | 否 | 新头像 Key，必须为 `default` 或经头像上传凭证分配的合法对象 Key |
| `avatarSessionId` | `string` | 否 | V2 头像上传会话 ID，与 `avatarKey` 一起提交。iOS V2 更换自定义头像必须提供对应会话，恢复默认头像无需提供 |
| `email` | `string` | 否 | 待换绑的新邮箱（若修改邮箱则必须同时传递 `code`） |
| `phone` | `string` | 否 | 待绑定的新手机号（若修改手机号则必须同时传递 `code`） |
| `code` | `string` | 否 | 新邮箱或手机号收到的对应验证码 |

### 请求示例

```json
{
  "nickname": "新昵称",
  "gender": "prefer_not_to_say",
  "birthday": null,
  "bio": "喜欢听歌"
}
```

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "资料已更新",
  "data": {
    "token": "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9...",
    "expiresAt": 1700604800000,
    "user": {
      "id": "u_abc123456",
      "email": "user@example.com",
      "username": "login_name",
      "nickname": "新昵称",
      "gender": "prefer_not_to_say",
      "birthday": null,
      "bio": "喜欢听歌",
      "usernameChangesRemainingToday": 5,
      "avatar": "pisamusic/user-avatars/u_abc123456/1700000000000_avatar.png",
      "avatarKey": "pisamusic/user-avatars/u_abc123456/1700000000000_avatar.png",
      "avatarUrl": "https://img.pisamusic.example.com/pisamusic/user-avatars/u_abc123456/1700000000000_avatar.png",
      "vip": false,
      "vipExpiresAt": null,
      "createdAt": 1700000000000,
      "lastLoginAt": 1700000050000
    }
  },
  "success": true
}
```

### 注意事项
- 未提供的性别、生日和个性签名保留原值。这些字段仅通过本人资料与会话响应下发。
- 账号封禁期间返回 HTTP 403，响应见[账号封禁](../admin/userAccountStatus.md)。
- 当用户上传并更换新自定义头像后，服务端会自动异步清理并删除旧的七牛头像对象。
- 若修改了邮箱且验证码正确，邮箱将被原子更新。
