# 版本发布加速代理配置与下载接口

用于在部分用户直连 R2 下载较慢时，按需签发国外 Nginx 缓存反代节点的短时效签名下载链接。代理域名与共享密钥仅存储在服务端，**只有后台开启代理且配置完整时**，客户端更新检查接口才会返回 `backupDownloadAvailable: true`，前端据此决定是否显示「备用路线」按钮。

## 1. 管理后台接口（需 Admin JWT）

### 读取加速代理配置
- `GET /api/admin/update-download-proxy`
- 响应 `data`：
  ```json
  {
    "enabled": true,
    "baseUrl": "https://proxy.download.yixivip.top",
    "hasSecret": true,
    "secretPreview": "431c****4877",
    "ttlSeconds": 900,
    "ready": true
  }
  ```
  - 后台接口绝不回显明文密钥，仅返回 `hasSecret` 与首尾脱敏预览 `secretPreview`。

### 保存加速代理配置
- `PUT /api/admin/update-download-proxy`
- 请求体：
  ```json
  {
    "enabled": true,
    "baseUrl": "https://proxy.download.yixivip.top",
    "secret": "可选：留空保留原密钥，填新值则覆盖",
    "clearSecret": false,
    "ttlSeconds": 900
  }
  ```
- 校验规则：
  - `baseUrl` 仅允许纯域名 origin（`http://` 或 `https://`，不能含路径、查询参数、锚点或账号密码）。
  - `ttlSeconds` 范围 `60 ~ 86400` 秒，默认 `900` 秒。
  - 当 `enabled: true` 时，`baseUrl` 与共享密钥必须齐全，否则返回 `400`。

## 2. 客户端与公开下载接口

### 状态与入口下发
- `POST /api/config/startup`、`GET /api/config/check-update`、`GET /api/config/releases`、`POST /api/config/desktop-startup` 中的版本对象新增可选字段：
  - `backupDownloadAvailable: boolean`：仅当代理已开启且当前安装包属于 R2 托管对象时为 `true`。
  - `backupDownloadUrl?: string`：直连 302 跳转地址（`/api/config/release-files/:id/download?route=backup`）。
  - `backupDownloadResolveUrl?: string`：JSON 获取签名直链地址（`/api/config/release-files/:id/backup-url`）。
- `GET /api/config/bootstrap` 与 `POST /api/config/desktop-startup` 中 `bootstrap.updater.desktop` 新增可选字段：
  - `backupDownloadAvailable?: boolean`
  - `backupFeedBaseUrl?: string`（`/api/config/desktop-updates/backup/win32/x64`）

### 备用下载与签名获取入口
| 接口 | Method | 行为说明 |
| :--- | :--- | :--- |
| `/api/config/release-files/:id/backup-url` | `GET` | 返回 JSON `{ url, proxied, expiresAt }`，前端拿到签名直链后可直接发起下载。 |
| `/api/config/releases/backup-download?platform=android\|desktop` | `GET` | 解析当前平台最新发布版本安装包并返回 JSON `{ platform, version, url, proxied, expiresAt }`。 |
| `/api/config/release-files/:id/download?route=backup` | `GET` | 302 重定向至签发后的加速代理直链。 |
| `/api/config/desktop-updates/backup/:platform/:arch/latest.yml` | `GET` | PC `electron-updater` 备用源 `latest.yml`，302 重定向至签名代理地址。 |
| `/api/config/desktop-updates/backup/:platform/:arch/:fileName` | `GET` | PC `electron-updater` 备用源 `.exe` / `.blockmap`，302 重定向至签名代理地址。 |
| `/api/config/download/:platform?route=backup` | `GET` | 官网追踪下载按需走加速代理重定向。 |

## 3. 签名算法（与 Nginx Lua 验签一致）

```text
uri     = "/" + objectKey.split("/").map(encodeURIComponent).join("/")
expires = floor(nowMs / 1000) + ttlSeconds
md5     = base64url(md5_binary("${expires}${uri} ${secret}"))
url     = "${baseUrl}${uri}?md5=${md5}&expires=${expires}"
```
