# 提交用户反馈（旧路径，已强制登录）

旧版提交入口，路径保留以兼容升级窗口内的客户端，但**已改为强制登录**且不再接受匿名提交。新客户端请使用 `POST /api/feedback/v2`。

- **请求方法**：`POST`
- **请求路径**：`/api/feedback`
- **请求类型**：`multipart/form-data`
- **需要鉴权**：是（强制 `Authorization: Bearer <UserToken>`；未登录返回 `401`，不再支持仅凭 `x-pm-device-token` 提交）
- **加密模式**：默认明文白名单；规则同 `POST /api/feedback/v2`。

---

## 与 v2 的差异

| 项 | 旧路径 `/api/feedback` | v2 `/api/feedback/v2` |
| :--- | :--- | :--- |
| 鉴权 | 强制账号 JWT | 强制账号 JWT |
| `contact` | 忽略（不再写入） | 忽略 |
| `remark` | 支持（可选） | 支持（可选） |
| 类型 / 描述 / 图片限制 | 读取 `feedback_form` 配置 | 读取 `feedback_form` 配置 |

字段、限制与响应结构与 [submitFeedbackV2](submitFeedbackV2.md) 完全一致。
