# 接口管理面板嵌入

Admin 概览独立路由 `/interface-management`，与仪表盘同级。

- GET `/api/admin/interface-management/config`：返回 `data: {url: string}`，默认空串。
- PUT 同路径，JSON `{"url":"https://music-service.example.com/"}`；返回同样结构，空串清除。
- 复用管理员 JWT、统一响应及加密契约；地址保存到 `runtime_configs` 的 `interfaceManagement.url`，SQLite/MySQL 共用既有持久化逻辑，无表结构迁移。专属配置不暴露在通用运行配置中。
- 仅 HTTP(S) 完整地址，允许端口及路径，不允许认证信息、查询参数、锚点。浏览器端拒绝同源嵌入及 HTTPS→HTTP 混合内容。
- 浏览器跨域 iframe，不由 Pisa Server 拉取地址、做代理或转发本站登录凭证。目标必须为受信任的独立 Origin。

## 部署

music-service 已有 IframeEmbedGuard 和服务端 embed guard。将实际 Pisa Admin 的 Origin（协议+域名+端口，不含 /partialy/ 路径）加入其 `ADMIN_EMBED_ALLOW_ORIGINS`，例如：

```env
ADMIN_EMBED_ALLOW_ORIGINS=["https://admin.example.com"]
ADMIN_EMBED_ALLOW_DIRECT=false
```

宿主机 Nginx 静态托管时同步修改 CSP frame-ancestors；不要用 X-Frame-Options DENY/SAMEORIGIN 阻挡允许的跨域嵌入。白名单不是 API 登录鉴权，仍需可信网关保护 /api/v1/admin/*。跨域页面是否成功加载需实际浏览器验收。
