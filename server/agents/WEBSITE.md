# 官网规范

适用于 `server/frontend-html/`；不属于 Admin 模块。继承[根通用规范](../../AGENTS.md)，通过 [Server 入口](../AGENTS.md)按任务加载。以下路径和命令均相对仓库根目录。

## 目录与构建

- `server/frontend-html/` 是唯一线上静态官网（确保 SEO 索引），不能当作带有 package.json 的 Vite 工程运行；原 React 版官网 `server/frontend/` 已移除。
- 不恢复旧 `build:web`、`deploy:web` 或复制到 `server/web/` 的流程；构建 / 部署流程变化时更新本文件。
- 线上固定主域名为 `https://pisamusic.partialy.cn`，API 域名为 `https://pm.hs.partialy.cn`。`frontend-html/` 同时支持 Cloudflare Pages 零构建托管（含 `_headers`）与 Nginx 静态 / 同源反代部署。
- 全站脚本与页面统一通过 `/js/api-base.js` 解析接口基址（线上默认直连 `https://pm.hs.partialy.cn`，本地 `localhost` / IP 或同源时走相对路径；Nginx 同源反代部署时可注入 `window.__PM_API_BASE__ = ""` 或 `<meta name="pm-api-base" content="" />` 强制同源）。

## 页面与公共契约

- 六个公开入口（`/`、`/listen/`、`/scan/`、`/download/`、`/app-share/`、`/agreement/`）先加载 `/js/api-base.js`，再加载 `/js/site-analytics.js`，通过 `POST /api/analytics/page-view` 同时记录逐次 PV 与每日域名 UV；同源反代须保留 `Host $host`，直连 API 域名 `pm.hs.partialy.cn` 时后端仅允许从白名单识别 `Origin`/`Referer`/`?site=` 为固定官网域名 `pisamusic.partialy.cn`。
- 跨源部署下 App 推广 7 天延迟归因优先由前端读取同域 `localStorage.pm_app_share_confirmed` 补全下载链接 `?code=`，保持 `credentials: "same-origin"`，不依赖第三方 Cookie；Server `GET /robots.txt` 返回全站 `Disallow: /` 防止 `pm.hs.partialy.cn` 被搜索引擎收录。
- 新文档、刷新、SPA 真实页面变化创建新 UUID 事件；重试复用事件 ID。StrictMode 重建、组件重渲染、页内锚点和后台恢复不创建 PV。不得使用每日 localStorage 标记屏蔽 PV；访客 ID 沿用 `pm_site_visitor_id`，每日去重由数据库保证。
- 浏览器后退/前进命中 BFCache（`pageshow.persisted`）按真实导航新增 PV；沿用内存访客身份，不将旧文档的 `document.referrer` 冒充本次来源。普通 `pageshow` 和可见性变化不新增事件。
- 采集路径仅保留公开页面入口，查询、Fragment、分享短码及标识不进入普通统计；App 推广归因脚本和下载追踪继续独立运行。

- `server/frontend-html` 的首页与 `/listen/` 是可索引稳定页面，必须维持各自 canonical、Open Graph/Twitter 与 JSON-LD，并出现在 sitemap；`/scan/`、`/download/` 及其参数化入口用于功能跳转，维持 `noindex, follow`，不加入 sitemap。

- `/scan/`、`/download/`、音乐试听与 App 推广流程按[跨模块契约](../../agents/CROSS_MODULE.md)对应章节维护；Android / PC 下载信息保持兼容，不把下载触发描述为安装或注册成功。
- 邀请参数贯穿扫码与下载引导，允许返回扫码页继续加入；`/download/` 负责推荐下载项，不绕过官网下载统计接口直接发安装包。
- 首页与试听页下载区展示 Android、Windows、iOS、Mac。未开放版本的入口置灰并提示即将开放，发布后根据接口自动启用。普通下载走主线路，加速弹窗读取发布接口的备用线路能力，只对可用的 R2 安装包附加 `route=backup`，两条线路均保留官网分享归因。[发布信息](../apidoc/config/getReleases.md)
- 官网接口或部署配置变更需要后端支持时，额外读取 [Server 后端规范](SERVER.md)，同步接口文档。
- 官网静态和统计回归使用 `pnpm --dir server test:website`。静态页面按实际入口检查浏览器效果及 SEO 元数据。纯文档变更无需构建。
