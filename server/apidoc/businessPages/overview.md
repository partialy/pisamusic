# 业务页面（H5 清单、业务域名与后台预览）接口说明

用于管理后台「运营与发布 → 业务页面」（`/business-pages`）读取 `server/app-h5` 构建产物页面清单、配置统一业务域名、签发/核验后台预览 HMAC 令牌，以及扫描并批量替换公告/侧栏/动态配置/发现页中的旧业务域名。

> [!NOTE]
> `GET /api/config/h5-preview/verify`、`GET /api/config/h5-nav` 与 `/h5/*` 静态页面资源已加入服务端 `MANDATORY_PLAINTEXT_PATHS` 强制明文白名单，无需设备凭证、User Token 或链路加密；`/api/admin/business-pages/*` 统一受 `requireAdminJwt` 与全局加密中间件保护。

---

## 1. 客户端 H5 预览授权校验与导航读取（明文公开）

### `GET /api/config/h5-preview/verify`

当 `app-h5` 检测到 URL 参数 `previewType=admin&previewToken=...` 时，通过同源 `/api/config/h5-preview/verify` 向服务端核验签名与有效期（`15` 分钟 TTL，绑定当前 `installation_id`）；未携带 `previewType=admin` 时，`pm` Android / `yixi` PC 原生桥接保持原有同步验证路径不变。

#### Query 参数

| 参数 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `type` | `string` | 是 | 当前固定支持 `admin` |
| `token` | `string` | 是 | 后台 `/api/admin/business-pages/preview-token` 签发的 `payload.hmac` 令牌 |

#### 响应示例

```json
{
  "code": 0,
  "msg": "ok",
  "success": true,
  "data": {
    "valid": true,
    "type": "admin",
    "expiresAt": 1795700000000
  }
}
```

---

### `GET /api/config/h5-nav`

获取内嵌 H5 顶栏右上角导航总开关及按页面 `key` 配置的显隐枚举。未显式写入 `pageSwitches` 的页面由客户端回落按清单 `status === "ready"` 决定是否显示。

#### 响应示例

```json
{
  "code": 0,
  "msg": "ok",
  "success": true,
  "data": {
    "enabled": true,
    "pageSwitches": {
      "home": true,
      "quality": true,
      "quota": true,
      "checkin": true,
      "redeem": false
    },
    "updatedAt": 1795700000000
  }
}
```

---

## 2. 管理端业务域名与导航读写

### `GET /api/admin/business-pages/config`

读取当前保存在运行时配置 `businessPages.domain` 中的 H5 业务域名（纯 origin，如 `https://h5.example.com`；未配置时为空字符串 `""`）。

### `PUT /api/admin/business-pages/config`

保存统一业务域名，严格校验协议仅允许 `http://` 或 `https://`，禁止认证信息、路径、query 与 hash；传入空字符串可清空。

#### 请求体

```json
{
  "domain": "https://h5.example.com"
}
```

### `GET /api/admin/business-pages/nav`

读取保存在运行时配置 `businessPages.nav` 中的 H5 右上角导航配置。

### `PUT /api/admin/business-pages/nav`

保存 H5 右上角导航总开关（`enabled`）及各业务页面显隐开关（`pageSwitches` 键名匹配 `/^[a-zA-Z0-9_-]{1,64}$/`，最多 100 项，值为布尔型）。

#### 请求体

```json
{
  "enabled": true,
  "pageSwitches": {
    "home": true,
    "quality": true,
    "quota": true,
    "checkin": true
  }
}
```

---

## 3. 拉取 H5 页面清单

### `GET /api/admin/business-pages/manifest`

读取 H5 页面清单与推荐客户端打开方式。若已配置业务域名（或通过可选 Query 参数 `?domain=...` 指定），优先请求 `{domain}/h5/pages-manifest.json`（超时 4 秒）；未配置或远程拉取失败时自动回落读取服务端本地构建产物 `server/web-h5/pages-manifest.json`，并在响应中通过 `source` (`"remote"` | `"local_artifact"`) 与 `remoteError` 告知来源。

页面清单 schemaVersion 2 新增每页 `apiCalls: Array<{ method: "GET" | "POST"; path: string; query?: Record<string, string[]> }>`，声明实际宿主代理依赖，包含公共导航及关联子页面。`path` 是不带 query 的精确 API 路径，`query` 仅声明固定值限制（如 `{ "id": ["redeem_rule"] }`）；分页等动态参数不登记。旧版缺失或非法声明不返回 `apiCalls`，与空数组区分。Admin 页面目录的「查看接口」显示声明并可复制路径，结合 Server Manifest 和现有代理规则快捷授权；不会直接信任远端清单中的凭证字段。

---

## 4. 签发后台 iframe 预览令牌

### `POST /api/admin/business-pages/preview-token`

为当前已登录管理员签发 15 分钟有效的 HMAC-SHA256 签名预览令牌（绑定管理员账号存在性、服务端 `installation_id` 及 `ADMIN_JWT_SECRET`）。

---

## 5. 批量替换旧业务域名

### `POST /api/admin/business-pages/replace-domain/preview`
### `POST /api/admin/business-pages/replace-domain/apply`

扫描并批量替换目标链接中的旧域名 origin（保留 `/h5/#...` 路径、参数与路由锚点），支持四大模块联动：
- `sidebar`：侧栏菜单列表与九宫格（`openType` 为 `web` 或 `fullscreen_web`）
- `announcements`：系统公告（旧版 `gotoUrl`、V2 `gotoAction.url`、正文高亮块 `url`，受公告强 HTTPS 约束）
- `dynamic_configs`：动态配置中 `type = "url"` 条目
- `discover`：系统配置 `discover.url`（`USE_LOCAL_FILE` 自动跳过）

#### 请求体

| 字段 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :--- | :--- | :--- |
| `oldDomain` | `string` | 是 | - | 旧业务域名（纯 origin） |
| `newDomain` | `string` | 是 | - | 新业务域名（纯 origin） |
| `targets` | `string[]` | 否 | 全部四项 | 可选 `sidebar`、`announcements`、`dynamic_configs`、`discover` |
| `h5PathOnly` | `boolean` | 否 | `true` | 为 `true` 时仅匹配 `/h5` 或 `/h5/` 开头的业务链接 |
| `alsoSaveDomain` | `boolean` | 否 | `true` | 仅 `apply` 有效，提交成功后同步更新 `businessPages.domain` |

#### 注意事项
- 当 `announcements` 匹配到变更且 `newDomain` 为 `http://` 时，预览会在对应条目标记 `blockedReason`，执行 `apply` 将在写入任何模块前拒绝并返回 HTTP 400，避免半成品脏写。
