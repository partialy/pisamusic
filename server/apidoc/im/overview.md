# 联系作者与 IM

客户端前缀为 `/api/im`，使用系统加密和 User JWT，校验当前账号的会话权限。后台前缀为 `/api/admin/im`，使用管理员 JWT。数据响应不允许缓存。

| 范围 | 方法和路径 | 行为 |
| --- | --- | --- |
| 客户端 | GET `/config`、`/unread` | 查当前账号配置和未读 |
| 客户端 | POST `/conversations/author` | 创建或打开作者会话 |
| 客户端 | POST `/conversations` | 当前业务拒绝普通会话创建，返回 403 |
| 双方 | GET `/conversations`、`/conversations/:id/messages` | 查会话与消息，使用快照及续读序号处理翻页和重连 |
| 双方 | POST `/conversations/:id/messages`、`/conversations/:id/read` | 发送并按客户端消息 ID 幂等，已读游标只前进 |
| 双方 | POST `/conversations/:id/attachments/token`、`/conversations/:id/attachments/complete` | 申请附件凭证、按会话和发送方核验完成 |
| 双方 | POST `/conversations/:id/messages/:messageId/moderation` | 根据当前身份与消息归属执行管理动作 |
| 双方 | GET、PUT、DELETE `/mutes/:userId` | 按权限获取、设置或解除禁言 |
| 双方 | GET `/users/:userId/detail` | 查询目标用户详情（用户名、手机号、邮箱、用户 ID）；客户端仅作者角色可调用（普通用户返回 403） |
| Admin | GET `/mutes` | 读取禁言记录 |
| Admin | GET、PUT `/config` | 查询与维护 IM 配置 |
| Admin | POST `/config/official-avatar/token`、`/config/official-avatar/complete` | 上传官方头像 |

### 用户详情接口说明

- **路径**：`GET /api/im/users/:userId/detail`（作者角色）、`GET /api/admin/im/users/:userId/detail`（管理员）。
- **响应 `data` 字段**：`userId`、`username`、`displayName`、`phone`（未绑定为 `null`）、`email`（`@phone.invalid` 占位邮箱归一化为空串 `""`）、`avatarUrl`。
- **异常**：非作者调用客户端接口返回 `403`（`IM_FORBIDDEN`）；缺少参数返回 `400`（`IM_INVALID_PARAM`）；用户不存在返回 `404`（`IM_NOT_FOUND`）。

附件按配置校验类型和体积。双端 IM 默认压缩，可选择原图。文件、图片及附件完成后发送的协议字段见[客户端路由](../../src/routes/im.ts)和[管理端路由](../../src/routes/adminIm.ts)。存储直传见[对象存储](../storage/overview.md)，实时事件见 [IM 命名空间](../../src/realtime/im/imRealtime.ts)。
