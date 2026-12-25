# 检查 Android 更新 (兼容旧版)

获取 Android 端最新的版本更新配置。此接口为 Android 客户端旧版更新检查接口（保持旧结构兼容）。

- **请求方法**：`GET`
- **请求路径**：`/api/config/check-update`
- **需要鉴权**：否
- **加密模式**：明文返回

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "latestVersion": "2.1.0",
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
| `forceUpdate` | `boolean` | 是否强制更新 |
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
