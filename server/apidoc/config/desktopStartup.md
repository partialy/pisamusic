# PC 桌面端冷启动聚合配置与初始化

> **V2 升级说明**：当前及后续版本统一使用 `POST /api/config/v2/desktop-startup`（仅允许 `x-pm-enc-ver: 2`，无 V1 兼容）。旧路径 `POST /api/config/desktop-startup` 仅在 3.8 旧版更新检查维护期保留，V1 通道下仅返回占位端点（`https://music-runtime.invalid/`）、`updater.desktop` 与真实 `update` 更新骨架，不返回任何敏感业务配置。

在单次加密请求内完成停服检查、PC 桌面设备上报、系统账号令牌静默校验与刷新、未读专属消息查询，以及 `bootstrap` / `update`（`releases.desktop`）/ `agreement` / `announcements` 配置聚合下发。原单独接口继续保留兼容历史桌面版本及显式刷新场景。

- **请求方法**：`POST`
- **请求路径**：`/api/config/v2/desktop-startup`（旧版维护期：`/api/config/desktop-startup`）
- **需要鉴权**：可选 `Authorization: Bearer <UserToken>`（仅刷新已有系统账号登录态，未传或过期不阻断启动）
- **加密模式**：端到端加密 V2（旧路径 V1 仅返回更新骨架）

`update.forceUpdate` 按 `device.appVersion` 与 Windows 最低可用版本比较。低于门槛必须更新，已达门槛可以跳过。独立检查入口见[发布详情](getReleaseDetail.md)。

---

## 请求参数

### 请求体

```json
{
  "device": {
    "clientId": "e3a9e8b8-42c5-4b11-a389-801a7e17f9a0",
    "deviceName": "DESKTOP-WORKSTATION",
    "hostname": "DESKTOP-WORKSTATION",
    "osName": "Windows_NT",
    "osVersion": "10.0.22631",
    "platform": "win32",
    "arch": "x64",
    "appVersion": "2.0.2",
    "extras": {
      "homedir": "C:\\Users\\Demo",
      "totalMemory": 34359738368,
      "cpus": 16
    }
  },
  "agreementVersion": 1,
  "announcementVersion": 3,
  "unreadMessageLimit": 20,
  "unreadFeedbackReplyLimit": 20
}
```

| 字段名 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `device` | `object` | 是 | PC 桌面设备上报结构（与 `POST /api/device/desktop/report` 一致） |
| `announcementVersion` | `number` | 否 | 传 3 获取新公告；低版本返回空列表；投放依据设备 App 版本和平台 |
| `agreementVersion` | `number` | 否 | 客户端本地已同意的用户协议版本号；与服务端一致时 `agreement.acceptedUpToDate` 为 `true` 并省略正文 |
| `unreadMessageLimit` | `number` | 否 | 未读专属消息最大返回条数（同时兼容 `directMessageLimit`） |
| `unreadFeedbackReplyLimit` | `number` | 否 | 未读反馈回复最大返回条数，整数 clamp 到 1-50，默认 20 |

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "serverTime": 1763820000000,
    "bootstrap": {
      "version": "1.0.0",
      "updatedAt": 1700000000000,
      "endpoints": {},
      "gatewaySign": { "secret": "...", "as": "..." },
      "updater": {
        "desktop": {
          "enabled": true,
          "feedBaseUrl": "https://pm.hs.partialy.cn/api/config/desktop-updates/win32/x64",
          "checkOnStartup": true,
          "startupDelayMs": 3000
        }
      }
    },
    "update": {
      "latestVersion": "2.0.2",
      "updateTime": "2026-11-19",
      "forceUpdate": false,
      "downloadUrl": "https://pm.hs.partialy.cn/...",
      "officialUrl": "https://pisamusic.partialy.cn",
      "updateContent": "",
      "platformLabel": "Windows 桌面端",
      "fileSizeText": "86.5 MB",
      "available": true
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
    "userPermissions": {
      "downloadEnabled": true
    }
  },
  "success": true
}
```

- `data.userPermissions.downloadEnabled`（同时写入 `data.bootstrap.userPermissions`）表示当前登录账号（或未登录游客）的最终下载权限：优先取账号单独配置（允许/禁止），未配置时跟随后台全局默认开关；为 `false` 时覆盖所有音源（含 `cloud` 网盘），同时在本次响应副本的 `bootstrap.musicSources.sources[*].capabilities` 中移除 `"download"`。
- `data.unreadFeedbackReplies` 与 Android 启动接口同构（`{ total, limit, items[{ id, feedbackType, replyPreview, repliedAt }] }`），只对当前登录账号下发 `status='replied' AND reply_read=0` 的记录；未登录时 `total=0`、`items=[]`。字段说明见 [startup.md](./startup.md#未读反馈回复字段)。

### 停服与封禁响应

- 当站点处于停服维护状态时返回 HTTP `200`，业务 `code = -233`、`success = false`，桌面端禁止跳过或走本地模式进入，应直接拦截提示。
- 单台桌面设备封禁仍返回 `code = 0`，由 `data.device.locked = true` 与 `lockEndTime` 标识，客户端应立即拦截。
- 若 `data.agreement.acceptedUpToDate = false`，客户端应在显露主窗口前切换到协议确认视图并等待用户同意新版本。
