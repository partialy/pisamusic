# 发布新版本

发布 Android、Windows、iOS 或 Mac 新版本。服务端更新对应平台的当前发布配置并写入历史记录，指定安装包 ID 时更新文件引用。iOS 支持 IPA 或下载链接，Mac 支持 DMG、PKG、ZIP 或下载链接，开放下载后官网自动启用入口。

- **请求方法**：`POST`
- **请求路径**：`/api/admin/publish-update`
- **需要鉴权**：是（`Authorization: Bearer <AdminToken>`）
- **加密模式**：端到端加密

---

## 请求参数

### Request Headers

| Header | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `Authorization` | `string` | 是 | 格式为 `Bearer <admin_token>` |

### Request Body (JSON)

| 字段名 | 类型 | 必填 | 说明与限制 |
| :--- | :--- | :--- | :--- |
| `platform` | `string` | 是 | 平台：`android`、`desktop`、`ios`、`mac`。 |
| `latestVersion` | `string` | 是 | 版本号（如 "2.2.0"） |
| `updateTime` | `string` | 是 | 发布时间（如 "2026-08-27"） |
| `forceUpdate` | `boolean` | 否 | 是否强制更新 |
| `minSupportedVersion` | `string \| null` | 否 | Android 或 Windows 最低可用版本，不得高于发布版本。省略且 `forceUpdate` 为 `false` 时继承该平台当前门槛，省略且为 `true` 时以发布版本为门槛。显式 `null` 表示取消门槛 |
| `downloadUrl` | `string` | 是 | 下载链接（手填直链或七牛文件服务入口 `/api/config/release-files/:id/download`） |
| `officialUrl` | `string` | 是 | 官网链接 |
| `updateContent` | `string` | 是 | 版本更新日志 |
| `platformLabel` | `string` | 否 | 平台标签（默认 "Android" 或 "PC 桌面版"） |
| `fileSizeText` | `string` | 否 | 文件大小文本说明（如 "45.8 MB"） |
| `available` | `boolean` | 否 | 是否开放下载 |
| `releaseFileId` | `string` | 否 | 关联的统一七牛文件记录 ID（`file_records` 主键） |

### 请求示例

```json
{
  "platform": "desktop",
  "latestVersion": "1.6.0",
  "updateTime": "2026-08-27",
  "forceUpdate": false,
  "downloadUrl": "/api/config/release-files/f_desktop_160/download",
  "officialUrl": "https://pisamusic.partialy.cn",
  "updateContent": "1. 全新界面风格\n2. 优化音质输出",
  "platformLabel": "PC 桌面版",
  "fileSizeText": "92.4 MB",
  "available": true,
  "releaseFileId": "f_desktop_160"
}
```

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "发布成功",
  "data": {
    "id": "hist_new_uuid",
    "platform": "desktop",
    "update": {
      "latestVersion": "1.6.0",
      "updateTime": "2026-08-27",
      "forceUpdate": false,
      "downloadUrl": "/api/config/release-files/f_desktop_160/download",
      "officialUrl": "https://pisamusic.partialy.cn",
      "updateContent": "1. 全新界面风格\n2. 优化音质输出",
      "platformLabel": "PC 桌面版",
      "fileSizeText": "92.4 MB",
      "available": true
    }
  },
  "success": true
}
```
