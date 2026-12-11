# Server 工作区入口

继承[根通用规范](../AGENTS.md)。本文件只负责 `server/` 内的职责导航，避免 Admin、官网与后端规范互相干扰。

| 当前任务 | 必读规范 |
| --- | --- |
| `src/`、后端脚本、数据库、存储、实时通信、服务配置、`apidoc/` | [Server 后端规范](agents/SERVER.md) |
| `admin/` 管理后台页面、表单、图表、交互 | [Admin 规范](admin/AGENTS.md) |
| `app-h5/` 客户端内嵌 H5 轻量页面（输出 `web-h5/`，路由 `/h5/`） | [H5 业务页规范](app-h5/AGENTS.md)（React 19 + Tailwind CSS v4 + HeroUI v3，复用统一宿主登录、脱敏资料与通用加密 API 代理） |
| `frontend-html/`、官网静态页面与 SEO | [官网规范](agents/WEBSITE.md) |
| 跨端接口、鉴权或业务契约 | [跨模块契约](../agents/CROSS_MODULE.md)对应章节，以及受影响模块规范 |

- 只读取当前任务涉及的规范；纯 Admin / 官网任务无需加载后端细则。
- Admin 调整同时需要新增或修改接口时，再读取后端规范并同步接口文档。
- 七牛和 R2 的上传协议、策略和部署参数见[对象存储](apidoc/storage/overview.md)。
- `app-h5/` 下载计次说明固定为「下载一首歌曲即扣除一下载次数。」；不再读取旧 `quote_explain`。
- `app-h5/` 提升配额页读取 `gain_method` 对象数组，通过 `enable` 和宿主 VIP 状态筛选获取入口，并按配置顺序跳转到页面清单中的 H5 路由，见[获取方式配置](apidoc/config/getDynamicConfig.md#提升配额获取方式)。
- `app-h5/` 公共顶栏右侧切页菜单只读取页面清单中 `ready` 的业务页面，左侧关闭按钮直接调用宿主 `close()`。
- `data/`、`uploads/` 为运行数据，`dist/`、`web-admin/`、`web-h5/` 为构建产物，默认不纳入源码变更；不要擅自清理数据。存在 `web-h5/index.html` 时 Express 亦会在 `/h5` 提供本地静态回落托管。
- 在 `server/` 执行 `pnpm dev-all` 可同时启动 Server、Admin 和 H5。Server 使用现有 `PORT` 配置（默认 53380），Admin 使用 `5173/partialy/`，H5 使用 `5174/h5/`。前端端口被占用时会报错，按 `Ctrl+C` 停止整组进程。
- 各模块详细规则维护在对应文件；此入口只更新职责与路径。
- YouTube Music（`yt`）的搜索、取链及后台凭据由 [YouTube 音源接口](apidoc/music/youtube.md) 维护。凭据由 Server 加密保存，内网 Node 微服务处理上游请求。
- Server 与 Admin 发布版本当前统一为 `1.1.0`。流水线分别安装 Server、Admin 和 H5 的锁定依赖，再执行 `pnpm --dir server build:release`。部署包包含 `dist/`、`web-admin/`、`web-h5/` 与静态官网 `frontend-html/`，排除测试程序和运行数据；升级与部署说明见 [发布说明](RELEASE_NOTES.md)。

- 官网域名统计涉及后端 Schema v3、官网公共 PV 采集与 Admin「官网记录 → 域名统计」；实施与上线检查见 [改造记录](agents/WEBSITE_DOMAIN_ANALYTICS_IMPLEMENTATION_PLAN.md)，按本表加载受影响模块规范。

- 用户认证失败审计仅使用已验证设备身份，按设备、用户、方式、错误原因 30 秒内仅保留首次事件，日志查询遵守主体路径约束与分页，保留 90 天；不记录密码、验证码、Token 或伪造设备标识。Admin 最近主动登录由成功登录审计计算，与含 Token 刷新的最近认证活动区分。

- 数据库升级与版本校验 V2：沿用现有版本账本，FAST/FULL、CLI 和 Admin 检查入口见 [Schema V2](apidoc/databaseMigration/schema.md)。

- 功能分离部署 V1：主机/从机内网 HTTP 注册与取链调度，参见 [节点管理](apidoc/admin/nodes.md)。
