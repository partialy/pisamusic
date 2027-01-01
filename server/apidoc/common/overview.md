# 通信规范与全局协议说明

本文档说明 PisaMusic 服务端（`server`）的全局通信规范、端到端加密机制、认证鉴权机制及通用响应格式。

---

## 1. 通用响应结构

服务端所有 JSON 响应统一采用如下数据格式（`ApiResponse<T>`）：

```typescript
interface ApiResponse<T> {
  code: number;      // 业务状态码：0 表示成功，负数或非 0 表示失败/错误
  msg: string;       // 提示信息或错误原因，成功时默认为 "ok"
  data: T | null;    // 响应业务数据，失败时为 null
  success: boolean;  // 快捷布尔状态：true 为成功，false 为失败
}
```

### 统一分页响应结构

所有标准分页列表接口统一使用 `offset`、`limit` 请求参数，`data` 统一采用如下标准格式（`PaginatedListData<T>`）：

```typescript
interface PaginatedListData<T> {
  list: T[];         // 当前页数据列表
  total: number;     // 总记录数
  offset: number;    // 当前偏移量（从 0 开始）
  limit: number;     // 每页限制条数
  hasMore: boolean;  // 是否还有下一页
}
```

- **标准分页范围**：除明确注明的特殊协议外，所有后台管理分页接口、官网分页接口及客户端标准分页接口均采用 `offset`、`limit` + `{ list, total, offset, limit, hasMore }`。
- **特殊例外接口**：
  - `/api/sync/changes`：游标快照/增量同步协议；
  - `/api/messages/unread`：未读消息队列；
  - `/api/web/music/search`：固定条数官网试听。
- **历史接口升级原则**：已上线客户端分页接口升级遵循“保留原接口 + 新增 `v2` 接口”原则（原接口维持旧字段兼容，新客户端逐步切换至返回标准 `PaginatedListData<T>` 的 `v2` 接口）。

### 常用状态码约定

| 状态码 (`code`) | HTTP 状态码 | 说明 |
| :--- | :--- | :--- |
| `0` | `200` | 成功请求并正常返回数据 |
| `-1` | `400` / `500` | 通用错误 / 参数错误 / 业务处理失败 |
| `400` | `400` | 请求参数缺失、格式错误或校验不通过 |
| `401` | `401` | 认证失败（Token 无效、过期或加密校验未通过） |
| `403` | `403` | 权限不足或服务处于不可用维护状态 |
| `404` | `404` | 请求的资源不存在 |
| `409` | `409` | 资源冲突（例如重复 ID、重复房间号等） |
| `-233` | `200` / `403` | 系统停机维护或已关闭服务（`appAvailable = false`） |
| `500` | `500` | 服务端内部异常 |

---

## 2. 端到端加密与全请求签名协议（V2）

服务端已升级为支持平台隔离、全请求签名与 AAD 绑定的 **V2 协议**（`x-pm-enc-ver: 2`），同时仅在受控路径保留旧版 V1 兼容。

### 2.1 白名单与 V1 兼容范围
- **明文白名单路径**：无需加密，客户端直接发送明文 JSON 或 Form 请求，服务端直接返回明文 JSON。
  - 强制明文路径包括：`/api/health`、`/api/config/get`、`/api/config/releases`、`/api/config/releases/*`、`/api/config/release-files/*`、`/api/config/desktop-updates/*`、`/api/config/download/*`、`/api/config/discover`、`/api/analytics/site-visit`、`/api/listen-together/config`、`/api/shares/public/*`、`/discover/*`、`/static/*`、`/uploads/*` 等。
- **V1 兼容范围（默认）**：
  - `/api/admin/*`（管理后台保持现有 V1 通道）；
  - 3.8 旧版更新检查维护期路径：`/api/config/check-update`、`/api/config/startup`、`/api/config/bootstrap`、`/api/config/desktop-startup`；其中 `POST /api/config/startup`、`POST /api/config/desktop-startup` 与 `GET /api/config/bootstrap` 在非 V2 通道下仅返回不可解析占位端点（`https://music-runtime.invalid/`，不泄露真实端点/网关签名）与真实更新配置（桌面端保留 `updater.desktop`），待用户升级并开启强制升级后可整体下线；
  - 新版本全量使用纯 V2 接口：`/api/config/v2/startup`、`/api/config/v2/desktop-startup`、`/api/config/v2/bootstrap`、`/api/config/v2/check-update`（无 V1 兼容，路由层二次校验非 V2 一律返回 `401 / ENCRYPTION_UPGRADE_REQUIRED`）；
  - 其余非白名单业务接口对 V1 一律返回 HTTP `401`（`errorKey: "ENCRYPTION_UPGRADE_REQUIRED"`）。如需紧急回滚可临时设置环境变量 `ENC_ALLOW_LEGACY_V1_ALL=true`。

### 2.2 V2 请求头与响应头
- **请求头**：
  - `x-pm-enc-ver`: `"2"`
  - `x-pm-enc-platform`: `"android"`、`"desktop"` 或 `"ios"`
  - `x-pm-random`: 128 位小写 hex（64 字节随机数）
  - `x-pm-ts`: 毫秒时间戳（时间窗 ±5 分钟）
  - `x-pm-nonce`: 16~64 位安全字符（`[A-Za-z0-9_-]`，服务端 Nonce TTL 10 分钟）
  - `x-pm-sign`: 64 位小写 hex（HMAC-SHA256 全请求签名）
- **响应头**：
  - `x-pm-enc-ver`: `"2"`
  - `x-pm-enc-platform`: 回显请求平台
  - `x-pm-random`: 服务端新生成的 128 位小写 hex
  - `x-pm-server-time`: 服务端毫秒时间戳（供客户端校准本地时钟偏移）

### 2.3 V2 密钥派生、AAD 与签名规范
- **平台主密钥**：
  - `android`: `HMAC_SHA256(pepperBytes32, utf8(certSha256LowerHex + "|" + packageName + "|android|v2"))`
  - `desktop`: `HMAC_SHA256(desktopPepperBytes32, utf8(desktopAppId + "|desktop|v2"))`
  - `ios`: `HMAC_SHA256(iosPepperBytes32, utf8(iosAppId + "|ios|v2"))`。Release 使用 `ENC_V2_IOS_PEPPER` / `ENC_V2_IOS_APP_ID`（默认 `cn.partialy.PisaMusic`），Debug 使用 `ENC_V2_IOS_DEBUG_PEPPER` / `ENC_V2_IOS_DEBUG_APP_ID`（默认 `cn.partialy.PisaMusic.debug`）。需显式配置独立 Pepper，线上不启用 Debug 密钥。客户端构建注入派生主密钥，兼容 IPA 重新签名。
- **子密钥**：
  - `aesKey(16B) = HMAC_SHA256(masterKey, utf8("enc|" + randomHex))[0..16)`
  - `signKey(32B) = HMAC_SHA256(masterKey, utf8("sign|" + randomHex))`
- **AES-128-GCM 附加认证数据（AAD）**：
  - 请求体：`utf8("req|" + METHOD + "|" + ENCODED_PATH + "|" + TS + "|" + NONCE + "|" + PLATFORM)`
  - 响应体：`utf8("resp|" + respRandomHex + "|" + PLATFORM)`
- **全请求规范化签名（GET/POST 全覆盖）**：
  - `canonical = METHOD + "\n" + ENCODED_PATH + "\n" + SORTED_ENCODED_QUERY + "\n" + BODY_HASH + "\n" + TS + "\n" + NONCE + "\n" + PLATFORM`
  - `BODY_HASH` 为信封 `encData` 字符串的 SHA-256 hex；无加密体时为空串 SHA-256。
  - `x-pm-sign = hex(HMAC_SHA256(signKey, utf8(canonical)))`。
- **校验顺序**：基础格式 & 时间窗 → 恒定时间验签 → 解密信封并核对 `ts`/`nonce` → 写入 Nonce 缓存（防假签名污染缓存）。

### 2.4 V1 遗留信封协议（仅限上述兼容路径）
当兼容路径使用 V1 时，携带 `x-pm-random: <128位hex>`（及可选 `x-pm-enc-ver: 1`），请求体为 `{ "isEnc": true, "encData": "<base64url(iv12||ct||tag16)>" }`（明文为 `{ ts, nonce, p }`），响应同样按新随机 `x-pm-random` 加密。

---

## 3. 认证与鉴权机制

服务端支持以下两类 Token 鉴权：

### 3.1 用户 Token (User JWT)
- **获取方式**：通过 `/api/auth/login/password`、`/api/auth/login/code` 或 `/api/auth/register` 接口获取。
- **有效期**：7 天（可通过 `/api/auth/refresh` 刷新）。
- **传递方式**：HTTP Header `Authorization: Bearer <user_token>`。
- **作用范围**：用户资料修改、数据云同步、一起听房间创建、外链分享创建等。

### 3.2 管理员 Token (Admin JWT)
- **获取方式**：通过 `/api/admin/login` 获取。
- **有效期**：7 天。
- **传递方式**：HTTP Header `Authorization: Bearer <admin_token>`。
- **作用范围**：所有 `/api/admin/*` 管理端接口。

### 3.3 设备标识 Header (用于数据同步)
- 在调用 `/api/sync/*` 数据同步接口时，需在 Header 附带客户端设备标识：
  - `x-pm-device-id: <deviceId>` 或 `x-device-id: <deviceId>`。
