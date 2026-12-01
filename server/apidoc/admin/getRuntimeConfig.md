# 获取运行时策略配置

## 接口说明
- **URL**: `/api/admin/runtime-config`
- **Method**: `GET`
- **鉴权**: 管理员 JWT (`Authorization: Bearer <adminToken>`)
- **加密**: 走管理后台统一加密通信协议

## 请求参数
无

## 响应说明
- `items` 与 `snapshot` 仅包含面向通用运行策略页开放的配置项，自动排除 `adminVisible: false` 或带专属 `owner` 的模块配置（如签到、业务页面、用户权限、批量下载上限等）。
- 带有 `sensitive: true` 的敏感密钥项在 `items` 与 `snapshot` 中统一脱敏（已设置返回 `"******"`，未设置返回 `""`），并附带 `hasValue` 布尔字段，绝不回传明文。
- 带有 `restartRequired: true` 的配置项表示仅在启动期读取，修改后需重启生效。

## 响应数据
```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "items": [
      {
        "key": "storage.releaseDownloadUrlTtlSeconds",
        "value": 300,
        "defaultValue": 300,
        "group": "storage",
        "groupLabel": "七牛与存储",
        "label": "安装包私有下载链接有效期",
        "description": "安装包和 PC 自动更新文件签名下载 URL 的有效期（秒）",
        "type": "number",
        "unit": "秒",
        "min": 60,
        "max": 3600,
        "adminEditable": true,
        "updatedAt": 1700000000000
      }
    ],
    "snapshot": {
      "storage.releaseDownloadUrlTtlSeconds": 300,
      "security.downloadRateLimitMaxRequests": 5,
      "security.webMusicPlaybackRateLimitMaxRequests": 10,
      "security.webMusicSearchRateLimitMaxRequests": 30
    }
  },
  "success": true
}
```
