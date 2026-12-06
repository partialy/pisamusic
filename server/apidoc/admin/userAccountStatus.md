# 用户账号状态

在「用户管理」中设置账号正常、临时封禁或永久封禁。接口使用 Admin JWT 和管理端加密协议。

## 修改账号状态

`PUT /api/admin/users/:id/account-status`

| 字段 | 约定 |
| --- | --- |
| `accountStatus` | `active` 恢复正常，`banned` 封禁 |
| `banExpiresAt` | 封禁时必须显式传值。未来的 Unix 毫秒时间戳表示临时封禁，`null` 表示永久封禁。恢复正常时服务端清空到期时间 |

成功响应返回更新后的用户摘要。用户列表和详情返回当前生效的 `accountStatus` 与 `banExpiresAt`。临时封禁到期后返回 `active` 与 `null`，鉴权即时恢复，无需定时任务。

## 客户端响应

账号封禁期间，凭证验证成功后的登录、刷新令牌和需要用户 JWT 的接口返回 HTTP 403。下面是永久封禁的响应，临时封禁会返回到期毫秒时间戳。

```json
{
  "code": 403,
  "msg": "该账号已被永久封禁",
  "success": false,
  "data": {
    "reason": "ACCOUNT_BANNED",
    "banExpiresAt": null
  }
}
```

启动聚合沿用 `account.status = "expired"` 与 `session = null`，额外返回 `account.restriction`（包含上述 `reason` 和 `banExpiresAt`）。账号封禁会断开该账号的实时连接，重新连接时拒绝握手。设备封禁沿用独立规则。
