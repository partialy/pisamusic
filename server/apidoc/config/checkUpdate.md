# 检查 Android 更新

> **V2 升级说明**：当前及后续版本统一使用 `GET /api/config/v2/check-update`（仅允许 `x-pm-enc-ver: 2`，无 V1 兼容）。旧路径 `GET /api/config/check-update` 仅在 3.8 旧版更新检查维护期保留兼容。

获取 Android 端最新的版本更新配置。

- **请求方法**：`GET`
- **请求路径**：`/api/config/v2/check-update`（旧版维护期：`/api/config/check-update`）
- **需要鉴权**：否
- **加密模式**：端到端加密 V2（旧路径保留 V1 兼容）

可选查询参数 `currentVersion` 为客户端当前版本，例如 `3.9.0`，`3.9` 与 `3.9.0` 等价。未提供有效版本时，V2 检查沿用发布版本的强更标记，旧路径以 `3.8.0` 判定。

例如最新版本为 `3.9.1`、最低可用版本为 `3.9.0` 时，`3.8.0` 收到强更，`3.9.0` 收到可跳过更新，已达最新版本的客户端不提示。

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "latestVersion": "2.1.0",
    "minSupportedVersion": null,
    "updateTime": "2026-08-20",
    "forceUpdate": false,
    "downloadUrl": "https://pisamusic.partialy.cn/api/config/release-files/f_abc123/download",
    "officialUrl": "https://pisamusic.partialy.cn",
    "updateContent": "1. 优化播放体验\n2. 修复已知问题",
    "platformLabel": "Android",
    "fileSizeText": "45.8 MB",
    "available": true
  },
  "success": true
}
```

### 响应字段说明

| 字段名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `latestVersion` | `string` | 最新版本号 |
| `updateTime` | `string` | 更新发布日期 |
| `forceUpdate` | `boolean` | 当前客户端是否必须更新 |
| `minSupportedVersion` | `string \| null` | 最低可用版本。低于该值必须更新，`null` 表示无门槛 |
| `downloadUrl` | `string` | 绝对下载地址（若为相对路径服务端会自动转换为绝对 URL） |
| `officialUrl` | `string` | 官网首页链接 |
| `updateContent` | `string` | 更新日志正文 |
| `platformLabel` | `string` | 平台显示名称（如 `Android`） |
| `fileSizeText` | `string` | 安装包文件大小文本 |
| `available` | `boolean` | 下载通道是否开放 |
| `appName` | `string` | 可选，Admin 发布时填写的应用展示名称 |
| `appIconUrl` | `string` | 可选，Admin 发布时填写的应用图标地址 |
| `previewImages` | `string[]` | 新功能截图地址数组，始终下发（无图时为 `[]`），按当前版本从 `update_history` 读取 |
| `skipButtonText` / `skipButtonColor` | `string` | 可选，跳过更新按钮文案与颜色 |
| `updateButtonText` / `updateButtonColor` | `string` | 可选，立即更新按钮文案与颜色 |
| `backupButtonText` / `backupButtonColor` | `string` | 可选，加速下载按钮文案与颜色 |

新增展示字段均兼容旧版客户端（未知字段忽略）。
按钮文案最多 32 字符，颜色接受三位或六位 Hex 并规范化为 `#RRGGBB`。留空时客户端使用默认展示。
