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
