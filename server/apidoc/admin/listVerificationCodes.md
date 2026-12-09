# 分页查询验证码记录列表

管理后台分页查询系统发送的验证码流水记录，支持按通道（邮箱/手机）、验证类型、状态及关键词进行多维筛选，返回关联用户、设备 ID、客户端 IP、发送与验证时间等信息。

- **请求方法**：`GET`
- **请求路径**：`/api/admin/verification-codes`
- **需要鉴权**：是（`Authorization: Bearer <AdminToken>`）
- **加密模式**：端到端加密

---

验证码成功消费后，按对应发送记录 ID 回填实际用户 ID；有已验证设备凭证时更新设备 ID 为消费设备，否则保留发送设备 ID。发送 IP、User-Agent 和时间保留原值。未消费或已过期的记录不按联系人补绑。历史缺失关联不自动推断。验证码明文不返回。

## 请求参数

### Query Parameters

| 参数名 | 类型 | 必填 | 说明与限制 |
| :--- | :--- | :--- | :--- |
| `channel` | `string` | 否 | 发送通道：`email`（邮箱）、`phone`（手机号）、`all`（全部） |
| `purpose` | `string` | 否 | 验证类型：`register`（注册）、`login`（登录）、`reset_password`（重置密码）、`profile_email`（换绑邮箱）、`profile_phone`（换绑手机） |
| `status` | `string` | 否 | 状态：`sent`（有效中）、`verified`（已验证）、`expired`（已过期）、`failed`（发送失败）、`all`（全部） |
| `keyword` | `string` | 否 | 关键词搜索（支持邮箱、手机号、设备 ID、用户 ID、IP 模糊匹配） |
| `offset` | `number` | 否 | 分页起始偏移量，默认 0 |
| `limit` | `number` | 否 | 每页条数（默认 20，上限 100） |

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
        "id": "e987b21a-3c4d-5e6f-7a8b-9c0d1e2f3a4b",
        "channel": "email",
        "target": "user@example.com",
        "purpose": "login",
        "code": "",
        "userId": "u_abc123456",
        "user": {
          "id": "u_abc123456",
          "email": "user@example.com",
          "username": "音乐爱好者",
          "avatar": "default",
          "avatarKey": "default",
          "avatarUrl": "/static/account-avatars/default.jpg",
          "vip": true,
          "vipExpiresAt": 1735689600000,
          "createdAt": 1700000000000,
          "lastLoginAt": 1700000050000
        },
        "deviceId": "dev_win_x64_001",
        "clientIp": "192.168.1.100",
        "userAgent": "Mozilla/5.0 PisaMusic/1.0.0",
        "status": "verified",
        "errorMessage": "",
        "createdAt": 1700000000000,
        "expiresAt": 1700000300000,
        "verifiedAt": 1700000035000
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
