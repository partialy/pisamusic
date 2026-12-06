# 获取当前登录用户信息

根据请求 Header 中的 User Token 获取当前登录账号的资料，包括用户本人可见的性别、生日、个性签名，以及 VIP 状态和头像地址。

- **请求方法**：`GET`
- **请求路径**：`/api/auth/me`
- **需要鉴权**：是（`Authorization: Bearer <UserToken>`）
- **加密模式**：端到端加密

---

## 请求参数

### Request Headers

| Header | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `Authorization` | `string` | 是 | 格式为 `Bearer <token>` |

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "id": "u_abc123456",
    "email": "user@example.com",
    "username": "音乐爱好者",
    "nickname": "小披萨",
    "gender": null,
    "birthday": null,
    "bio": null,
    "usernameChangesRemainingToday": 5,
    "avatar": "default",
    "avatarKey": "default",
    "avatarUrl": "/static/account-avatars/default.jpg",
    "vip": true,
    "vipExpiresAt": 1735689600000,
    "vipLevel": 1,
    "createdAt": 1700000000000,
    "lastLoginAt": 1700000050000
  },
  "success": true
}
```

### 响应字段说明

| 字段名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | `string` | 用户 ID |
| `email` | `string` | 用户邮箱 |
| `username` | `string` | 登录名（全库不区分大小写唯一） |
| `nickname` | `string` | 对外展示昵称（允许重复） |
| `usernameChangesRemainingToday` | `number` | 今日（北京时间）剩余可自助修改登录名次数（`0~5`） |
| `gender` | `string \| null` | 本人填写的性别，枚举值见[更新资料](./updateProfile.md) |
| `birthday` | `string \| null` | 本人填写的生日，采用 `YYYY-MM-DD` |
| `bio` | `string \| null` | 本人填写的个性签名 |
| `avatarKey` | `string` | 用户头像唯一 Key（七牛 key 或 `default`） |
| `avatarUrl` | `string` | 完整的头像访问地址（公开图片 CDN 直链或内置头像路径） |
| `vip` | `boolean` | 是否为有效 VIP（由服务端根据 `vipEnabled` 与 `vipExpiresAt` 实时计算） |
| `vipExpiresAt` | `number \| null` | VIP 到期毫秒时间戳 |
| `vipLevel` | `number` | VIP 等级（`>= 1`，仅用于客户端内部权益如批量下载上限匹配，界面不展示等级名称） |
| `createdAt` | `number` | 注册时间戳 |
| `lastLoginAt` | `number \| null` | 最近登录时间戳 |

### 常见错误响应

账号封禁返回 HTTP 403，格式见[账号封禁](../admin/userAccountStatus.md)。

```json
{
  "code": 401,
  "msg": "未登录或登录已过期",
  "data": null,
  "success": false
}
```
