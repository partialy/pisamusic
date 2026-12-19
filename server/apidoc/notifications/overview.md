# 站内通知

客户端通过系统加密和 User JWT 使用 `/api/notifications`。所有读取和已读操作限当前账号。冷启动聚合提供 `notifications: { unreadCount, latestAt }`。

| 方法 | 路径 | 行为 |
| --- | --- | --- |
| GET | `/summary` | 未读数和最近通知时间 |
| GET | `/` | 按分类、状态和分页读取 |
| GET | `/:id` | 读取详情并自动标记已读 |
| POST | `/:id/read` | 标记单条已读 |
| POST | `/read-all` | 标记全部或单分类为已读 |

模板和正文遵守 [PMDoc](../../../shared/pm-doc/README.md)。内置事件可单独停用，事件按账号和去重键幂等。收件箱仅由管理员执行删除。客户端实现及事件含义见[跨模块契约](../../../agents/CROSS_MODULE.md)。

Admin 路由前缀为 `/api/admin/notifications`，使用管理员 JWT 和系统加密。

| 方法 | 路径 | 行为 |
| --- | --- | --- |
| GET | `/templates` | 读取内置事件及配置 |
| PUT | `/templates/:code` | 保存模板自定义内容 |
| PATCH | `/templates/:code/enabled` | 调整事件开关 |
| POST | `/templates/:code/reset` | 恢复默认配置 |
| POST | `/send` | 按指定用户、VIP 或全体用户发信 |
| GET / DELETE | `/campaigns`、`/campaigns/:id` | 分页读取发送批次、删除批次并软删关联通知 |
| GET / DELETE | `/records`、`/records/:id` | 分页检索或软删通知明细 |

请求校验及响应见[客户端路由](../../src/routes/notifications.ts)和[管理端路由](../../src/routes/adminNotifications.ts)。

20028 异常停用模板使用标准 PMDoc 动作 `appeal_20028`，不再接受专属申诉配置字段。动作 URI 的查询参数值支持已声明的模板变量，发送时编码并重新校验；`notificationId` 由服务端生成并绑定实际通知编号。已有自定义模板保留其动作布局。

## 通用通知动作完成状态契约（Schema V51）

通知详情接口 `GET /api/notifications/:id` 返回通用 `actionStates` 映射，按动作渲染后的精确 URI 索引：

```json
{
  "actionStates": {
    "pm://action/appeal_20028?credentialId=cred-1&notificationId=notif-1": {
      "actionKey": "appeal_20028:cred-1",
      "status": "enabled",
      "label": "重新校验并启用",
      "executable": true,
      "completedAt": null
    }
  },
  "actionStatus": "enabled",
  "actionLabel": "重新校验并启用"
}
```

- **动作唯一标识**：表 `notification_action_states` 以 `(notification_id, action_key)` 持久化终态，其中 `appeal_20028` 的稳定 `action_key` 为 `appeal_20028:<credentialId>`（不受参数顺序、平台 override 或是否携带 `notificationId` 影响）。
- **状态枚举**：
  - `enabled`（`executable: true`）：待执行，客户端展示模板原案（`label`）。
  - `completed`（`executable: false`）：已完成，客户端展示覆盖文案（默认 `已启用`）并永久禁用，按钮继续显示。
  - `expired`（`executable: false`）：已失效（同凭据进入新一轮 20028 异常时自动置失效），客户端展示覆盖文案（默认 `已失效`）并永久禁用，防止旧通知跨周期恢复新异常。
- **旧端兼容**：保留顶层 `actionStatus`（`"enabled" | "completed"`，其中 `expired` 亦映射为 `"completed"` 防误点）与 `actionLabel`。
- **申诉接口**：`POST /api/music-credentials/:id/appeal-20028` 支持请求体传入 `{ notificationId?: string }`；并发执行通过 `action_execution_locks` 跨进程原子租约锁防重（进行中返回 `429` + `errorCode: "ACTION_IN_PROGRESS"`，已完成/已失效返回 `409` + `ACTION_ALREADY_COMPLETED` / `ACTION_EXPIRED`，状态冲突返回 `409` + `STATE_CONFLICT`，限流返回 `429` + `APPEAL_RATE_LIMITED`）；成功与已启用响应在 `data.actionState` 中返回服务端持久化后的权威动作状态。
- **清理策略**：软删单条通知、删除群发批次及删除用户时，同步清理关联的 `notification_action_states` 记录。
