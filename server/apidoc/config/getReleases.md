# 获取各平台最新发布信息

获取 Android、Windows、iOS、Mac 的最新发布信息与下载能力。`android` 和 `desktop` 字段继续兼容现有客户端。下方示例中的 iOS、Mac 尚无版本，管理端发布并开放下载后会返回对应安装包地址。

- **请求方法**：`GET`
- **请求路径**：`/api/config/releases`
- **需要鉴权**：否
- **加密模式**：明文返回

Windows 检查更新时可传 `currentVersion`（例如 `3.9.0`）。服务端按本机版本与 `desktop.minSupportedVersion` 返回 `desktop.forceUpdate`。缺省时沿用发布标记。

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "android": {
      "latestVersion": "2.1.0",
      "updateTime": "2026-08-20",
      "forceUpdate": false,
      "downloadUrl": "https://pisamusic.partialy.cn/api/config/release-files/f_android_123/download",
      "officialUrl": "https://pisamusic.partialy.cn",
      "updateContent": "1. 优化播放体验\n2. 修复已知问题",
      "platformLabel": "Android",
      "fileSizeText": "45.8 MB",
      "available": true,
      "backupDownloadAvailable": true
    },
    "desktop": {
      "latestVersion": "1.5.0",
      "updateTime": "2026-08-22",
      "forceUpdate": false,
      "downloadUrl": "https://pisamusic.partialy.cn/api/config/release-files/f_desktop_456/download",
      "officialUrl": "https://pisamusic.partialy.cn",
      "updateContent": "1. 新增无损音质缓存\n2. 优化本地歌单加载",
      "platformLabel": "PC 桌面版",
      "fileSizeText": "89.2 MB",
      "available": true,
      "backupDownloadAvailable": false
    },
    "ios": {
      "latestVersion": "",
      "updateTime": "",
      "forceUpdate": false,
      "downloadUrl": "",
      "officialUrl": "",
      "updateContent": "",
      "platformLabel": "iOS",
      "fileSizeText": "",
      "available": false,
      "backupDownloadAvailable": false
    },
    "mac": {
      "latestVersion": "",
      "updateTime": "",
      "forceUpdate": false,
      "downloadUrl": "",
      "officialUrl": "",
      "updateContent": "",
      "platformLabel": "Mac",
      "fileSizeText": "",
      "available": false,
      "backupDownloadAvailable": false
    }
  },
  "success": true
}
```

### 响应字段说明

| 字段名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `android` | `object` | Android 端发布信息 |
| `desktop` | `object` | Windows 发布信息，沿用现有协议键 |
| `ios` / `mac` | `object` | iOS、Mac 发布信息，尚未发布或关闭下载时 `available=false` |
| `*.latestVersion` | `string` | 最新版本号 |
| `*.updateTime` | `string` | 更新时间 |
| `*.forceUpdate` | `boolean` | 是否强制更新 |
| `*.downloadUrl` | `string` | 安装包下载 URL（已转为绝对地址） |
| `*.officialUrl` | `string` | 官网地址 |
| `*.updateContent` | `string` | 版本更新日志 |
| `*.platformLabel` | `string` | 平台显示标签 |
| `*.fileSizeText` | `string` | 安装包文件大小说明 |
| `*.available` | `boolean` | 是否开放下载 |
| `*.backupDownloadAvailable` | `boolean` | 当前安装包是否可通过现有 R2 备用线路下载 |

官网主下载使用 `GET /api/config/download/:platform`。用户选择加速时，仅对同时返回 `available=true` 和 `backupDownloadAvailable=true` 的平台使用同一路径并附加 `route=backup`。两条线路均经官网的下载统计入口，访客归因参数继续透传。
