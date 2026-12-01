# H5 通用宿主 API 代理

客户端通过可信系统服务获取权限策略，H5 只传递业务请求参数；实际目标由服务发现确定。授权域名指网页来源，不是网络请求目的地址。系统账号、设备凭证、签名密钥不得进入 H5。

## 管理配置

Admin「系统与安全 → 应用基础 → H5 请求代理」：

- `GET /api/admin/system/h5-api-proxy` 查询，`PUT /api/admin/system/h5-api-proxy` 保存，复用管理员 JWT 和加密协议。
- 配置保存至 `runtime_configs.h5.apiProxyPolicy` 内部记录，SQLite / MySQL 共用。版本不匹配返回 HTTP 409；保存后递增版本，`updatedAt` 为服务端毫秒时间戳。
- 未保存策略时默认全局关闭，提供官方域名规则作为编辑模板。管理员必须先配置实际使用的来源，再启用。开发运行模式（pnpm dev / NODE_ENV=development）允许 HTTP/HTTPS 纯 Origin（含自定义端口，例如 http://192.168.9.10:5174）；其他运行模式仅 HTTPS。Admin 查询和保存返回 allowHttpOrigin 表示当前 Server 是否允许 HTTP。生产读取历史开发配置时过滤 HTTP 规则，HTTPS 规则仍正常；生产保存以当前可见的 HTTPS 规则为准。

示例：

```json
{
  "enabled": true,
  "version": 0,
  "updatedAt": 0,
  "rules": [{
    "origin": "https://h5.example.com",
    "enabled": true,
    "description": "业务页面",
    "endpoints": [{
      "method": "GET",
      "path": "/api/config/announcements",
      "auth": "none",
      "enabled": true
    }, {
      "method": "GET",
      "path": "/api/config/get",
      "auth": "none",
      "enabled": true,
      "query": { "id": ["gain_method", "redeem_rule"] }
    }]
  }]
}
```

`auth`：`none` 不携带用户/设备凭证；`device` 仅设备凭证；`optional` 设备凭证及登录时的用户 JWT；`user` 必须已登录并携带两种凭证。仅 GET、POST。域名须为规范化 Origin（正式环境 HTTPS；开发环境 HTTP/HTTPS，协议、主机和非默认端口精确匹配），接口精确路径，无通配符、编码路径、点段或 fragment；query 白名单存在时所有指定键必须出现且值须匹配，不接受其他键、重复键、嵌套键。动态配置接口必须限制 id。

## 业务接口 Manifest

`GET /api/admin/system/h5-api-proxy/manifest`：复用管理员 JWT 和既有请求协议，返回 `data: BusinessApiCatalogItem[]`。字段为 `name`（中文名称）、`description`（中文说明）、`method`、`path`（完整路径）、`auth`（推荐凭证模式）、`kind`（business / legacy）、可选 `query`（已有查询参数限制）。Admin 可搜索、多选、批量填充；仍可手动填写，已添加的相同 method + path 不重复添加。已存在的授权规则独立存储，清单变化不会修改规则或自动授权。

新增 H5 专用业务接口统一使用 `/api/v1/biss/**`。在 `server/src/routes/businessApi.ts` 装配业务模块，模块内使用注册器同时注册真实路由和清单。例如（仅展示开发方式，不是已上线接口）：

```ts
registry.register({
  name: "活动列表",
  description: "获取可参与的活动",
  method: "GET",
  path: "/activity/list",
  auth: "user",
}, requireUserJwt, listActivities);
```

其中处理器必须由实际业务实现并执行相应鉴权，auth 只是 Admin 推荐模式。注册器禁止路径参数、通配符、重复方法和路径，避免路由与清单漂移。旧接口不迁移；当前提供已知的签到、兑换码、配额、配置和公告等快捷选项（kind=legacy），新业务有需求再注册，不创建占位接口。

## 页面级快捷授权

H5 页面 Manifest v2 的 `apiCalls` 声明实际调用依赖，Admin「业务页面 → 查看接口」结合本接口清单和当前策略显示状态，支持复制及一键放开。仅对已保存的正式 HTTPS 业务域名操作，保存仍使用既有 `PUT /api/admin/system/h5-api-proxy` 和版本冲突保护。对于当前页未添加的已登记接口，采用 Server 推荐鉴权并优先使用页面所需的固定查询值；对于同方法同路径的停用规则或同键查询值不足的规则，可启用或合并值，不移除限制、不变更已有鉴权模式。未知接口、不同鉴权或不兼容限制需手动确认。全局开关及已有域名开关保持原值。远端清单不可达使用本地回落时明确提示版本差异。

## 客户端配置下发

`GET /api/config/h5-api-proxy`：系统服务发现 + AES-GCM，凭证模式为 none，返回标准响应中的完整策略及独立的 `businessOrigin`（既有业务域名，用于 PM 的脱敏账号权限判断，不自动授权 API）。响应 no-store。权限配置不通过 H5 下发或由 H5 修改。

PM / Yixi 在网页准备阶段尝试获取；每次业务请求按缓存时间按需刷新，60 秒刷新窗口、5 分钟绝对缓存有效期、失败尝试最短间隔 5 秒。未授权时可限频强制刷新；无有效配置拒绝。缓存仅保存在客户端进程内，重启重新读取。配置撤销在下次成功刷新后生效，离线缓存最长保留 5 分钟，不宣称即时撤销已发送的请求。

## H5 SDK

```ts
const announcements = await requestHostSystemApi<Notice[]>({
  method: "GET",
  path: "/api/config/announcements",
});
```

原始 `/api/config/bootstrap` 不允许通过 H5 代理：其包含网关签名等原生运行配置。不额外提供 H5 聚合启动接口。新增业务按需设计独立接口，完成数据及权限审查后再由 Admin 授权。

宿主仅接受自身注册的当前 HTTPS 主 Frame（PM Debug / Yixi 未打包开发版本允许已授权 HTTP 主 Frame；正式客户端忽略 HTTP 规则），网络代理授权独立于原生动作、脱敏账号和其他宿主能力。PM 数据通道 `PisaHostData` / `PisaDiscoverHost`，Yixi 沙箱 preload + Main IPC。H5 SDK 统一处理 Promise、历史回调和 JSON 响应。禁止跨来源重定向、凭证/自定义 Header/绝对 URL 传入。请求 JSON 64 KiB，响应 wire body 2 MiB，宿主请求超时 15 秒；只允许 GET 在 401 时刷新凭证并重试，POST 不自动重放。

响应封装：`{ ok, httpStatus, body, error, errorCode? }`；H5 SDK 解包标准业务响应，失败抛出 HostProxyError。常见权限错误：PROXY_DISABLED、ORIGIN_NOT_ALLOWED、PATH_NOT_ALLOWED、METHOD_NOT_ALLOWED、POLICY_UNAVAILABLE、LOGIN_REQUIRED、INVALID_PARAMS、CONTEXT_CHANGED、REQUEST_TIMEOUT、NETWORK_ERROR。接口自身的业务鉴权和权限检查保持不变。

## 发布与验收

1. 先部署 Server/Admin，配置实际业务域名及现有签到、兑换码、配额、动态配置、音质和导航规则，确认配置后启用。
2. 协调发布新版 H5、Android 和 PC（旧客户端硬编码白名单不支持新增公开代理接口，新 Android 不再暴露旧敏感 JavascriptInterface）；强制升级窗口内完成切换，勿混合新旧协议长期运行。
3. 实机校验普通/全屏/发现页、PC WebHost、Admin 预览，游客与登录、账号切换、导航、禁用/新增规则、跨域 iframe、重定向。未通过端到端联调前，不将本地编译成功视为生产可用。
