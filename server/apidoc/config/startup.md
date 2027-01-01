# Android 冷启动聚合配置与初始化

> **V2 升级说明**：当前及后续版本统一使用 `POST /api/config/v2/startup`（仅允许 `x-pm-enc-ver: 2`，无 V1 兼容）。旧路径 `POST /api/config/startup` 仅在 3.8 旧版更新检查维护期保留，V1 通道下仅返回占位端点（`https://music-runtime.invalid/`）与真实 `update` 更新骨架，不返回任何敏感业务配置。

在单次加密请求内完成停服检查、Android 设备上报、系统账号令牌静默校验与刷新、未读专属消息查询，以及 `bootstrap` / `update` / `agreement` / `announcements` 配置聚合下发。PC 桌面端请使用 [`POST /api/config/v2/desktop-startup`](./desktopStartup.md)，原单独接口继续保留兼容历史客户端。

- **请求方法**：`POST`
- **请求路径**：`/api/config/v2/startup`（旧版维护期：`/api/config/startup`）
- **需要鉴权**：可选 `Authorization: Bearer <UserToken>`（仅刷新已有系统账号登录态，未传或过期不阻断启动）
- **加密模式**：端到端加密 V2（旧路径 V1 仅返回更新骨架）

---

## 请求参数

### 请求体

```json
{
  "device": {
    "androidId": "9774d56d682e549c",
    "deviceName": "Pixel 8",
    "brand": "Google",
    "model": "Pixel 8",
    "osVersion": "15",
    "sdkVersion": 35,
    "appVersion": "2.4.0",
    "appVersionCode": 20400,
    "certModel": "GPJ41",
    "countryCode": "CN",
    "timezone": "Asia/Shanghai",
    "locale": "zh-CN",
    "extras": {}
  },
  "agreementVersion": 1,
  "announcementVersion": 3,
  "unreadMessageLimit": 20,
  "sidebarMenuSchemaVersion": 3
}
```

| 字段名 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `device` | `object` | 是 | Android 设备上报结构（与 `POST /api/device/report` 一致） |
| `announcementVersion` | `number` | 否 | 传 3 获取新公告；低版本返回空列表；投放依据设备 App 版本和平台 |
| `agreementVersion` | `number` | 否 | 客户端本地已同意的用户协议版本号；与服务端一致时 `agreement.acceptedUpToDate` 为 `true` 并省略正文 |
| `unreadMessageLimit` | `number` | 否 | 未读专属消息最大返回条数 |
| `unreadFeedbackReplyLimit` | `number` | 否 | 未读反馈回复最大返回条数，整数 clamp 到 1-50，默认 20 |
| `sidebarMenuSchemaVersion` | `number` | 否 | 侧栏动态菜单协议版本（默认 `1`，传 `2` 返回含 `builtinItems` / `listSections` / `app_action` 的完整结构） |

---

## 响应数据

`data.bootstrap` 与 [GET /api/config/bootstrap](./getBootstrap.md) 的 `data` 使用同一配置，包含 PM 的 music-service 地址与试运行音源。

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "bootstrap": {
      "version": "1.0.0",
      "updatedAt": 1700000000000,
      "endpoints": { "msBaseUrl": "https://gateway.partialy.cn/music-service/" },
      "musicService": { "enabledSources": [] },
      "gatewaySign": { "secret": "...", "as": "..." }
    },
    "update": {
      "latestVersion": "2.4.0",
      "updateTime": "2026-11-19",
      "forceUpdate": false,
      "downloadUrl": "https://pm.hs.partialy.cn/...",
      "officialUrl": "https://pisamusic.partialy.cn",
      "updateContent": ""
    },
    "agreement": {
      "version": 1,
      "acceptedUpToDate": true,
      "title": "",
      "content": ""
    },
    "device": {
      "id": "uuid",
      "messageToken": "jwt",
      "locked": false,
      "lockEndTime": null,
      "lastActiveAt": 1700000000000,
      "firstSeenAt": 1700000000000
    },
    "announcements": [],
    "account": {
      "status": "none",
      "session": null
    },
    "unreadMessages": {
      "items": [],
      "hasMore": false
    },
    "unreadFeedbackReplies": {
      "total": 0,
      "limit": 20,
      "items": []
    },
    "sidebarMenu": {
      "schemaVersion": 2,
      "builtinItems": [],
      "listSections": [],
      "listSection": {
        "enabled": false,
        "title": "",
        "items": []
      },
      "gridSection": {
        "enabled": true,
        "position": "top",
        "items": []
      },
      "updatedAt": 1700000000000
    },
    "userPermissions": {
      "downloadEnabled": true
    }
  },
  "success": true
}
```

- `data.update` 除版本与下载地址外，按当前版本从 `update_history` 合并下发 `appName`、`appIconUrl`、`previewImages`（字符串数组，无图时为 `[]`）、可选按钮文案与颜色，以及备用下载代理字段。展示字段详见[检查更新](checkUpdate.md)，旧客户端可忽略未知字段。
- `data.update.forceUpdate` 按请求的 `device.appVersion` 与最低可用版本比较。低于门槛的客户端必须升级，达到门槛但低于最新版本的客户端可以跳过。
- `data.userPermissions.downloadEnabled`（同时写入 `data.bootstrap.userPermissions`）表示当前登录账号（或未登录游客）的最终下载权限：优先取账号单独配置（允许/禁止），未配置时跟随后台全局默认开关；为 `false` 时覆盖所有音源（含 `cloud` 网盘），同时在本次响应副本的 `bootstrap.musicSources.sources[*].capabilities` 中移除 `"download"`。
- `data.sidebarMenu` 与 [GET /api/config/sidebar-menu](./getSidebarMenu.md) 的 `data` 结构一致（`schemaVersion = 2` 时内含横栏与宫格 item）。每个 item 均下发 `badgeRule` 定时红点规则（`mode` / `period` / `startMinute` / `endMinute`，UTC+8 口径）：周期起点显示、本周期点击后隐藏、下个周期自动重现，判定与入口业务无关；旧客户端忽略未知字段即可兼容。字段说明见该文档。

### 未读反馈回复字段

`data.unreadFeedbackReplies` 只对当前登录账号下发，查询条件固定为 `status='replied' AND reply_read=0 AND user_id=<当前用户>`，按 `replied_at` 倒序：

| 字段名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `total` | `number` | 未读已回复总数，不受 `limit` 影响，用于决定红点与汇总弹窗 |
| `limit` | `number` | 本次请求实际生效的条数上限 |
| `items[].id` | `string` | 反馈 ID |
| `items[].feedbackType` | `string` | 反馈类型原始值 |
| `items[].replyPreview` | `string` | 回复文字前 80 字纯文本 |
| `items[].repliedAt` | `string` | 回复时间 ISO 字符串 |

- 未登录、token 失效或账号解析失败时返回 `{ "total": 0, "limit": <clamp 后值>, "items": [] }`，字段始终存在。
- `processed`（已关闭）的反馈不再下发；客户端在汇总弹窗弹出时即异步调用 `POST /api/feedback/replies/mark-read` 标记已读（后续不再弹窗，当前会话保留红点），进入记录页时再清红点并幂等兜底。

### 停服拦截响应

- 当站点处于停服维护状态时返回 HTTP `200`，业务 `code = -233`、`success = false`，客户端直接跳转全屏拦截页。
- 单台设备封禁仍返回 `code = 0`，由 `data.device.locked = true` 与 `lockEndTime` 标识。
