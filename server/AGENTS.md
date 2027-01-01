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
- 发布包由 `build:release` 生成，见[发布说明](RELEASE_NOTES.md)。用户认证审计见[账号防刷](apidoc/user/authGuard.md)。
- 七牛和 R2 的上传协议、策略和部署参数见[对象存储](apidoc/storage/overview.md)。
- `data/`、`uploads/` 为运行数据，`dist/`、`web-admin/`、`web-h5/` 为构建产物，默认不纳入源码变更；不要擅自清理数据。存在 `web-h5/index.html` 时 Express 亦会在 `/h5` 提供本地静态回落托管。
- 在 `server/` 执行 `pnpm dev-all` 可同时启动 Server、Admin 和 H5。Server 使用现有 `PORT` 配置（默认 53380），Admin 使用 `5173/partialy/`，H5 使用 `5174/h5/`。前端端口被占用时会报错，按 `Ctrl+C` 停止整组进程。
- 各模块详细规则维护在对应文件；此入口只更新职责与路径。
- Gitee Go 和 GitHub Actions 共用 [部署脚本](../deploy/deploy-server.sh)。数据库备份由宝塔计划任务独立执行，发布脚本保留产物快照供探活失败时回滚。

- MySQL 连接池的预处理语句缓存上限见 [数据库运行规范](agents/RUNTIME.md)。
- 数据库升级与版本校验 V2：沿用现有版本账本，FAST/FULL、CLI 和 Admin 检查入口见 [Schema V2](apidoc/databaseMigration/schema.md)。
- Android 和 Windows 版本发布默认继承最低可用版本，按客户端版本返回强更结果。见 [Android 检查更新](apidoc/config/checkUpdate.md)及 [Windows 发布详情](apidoc/config/getReleaseDetail.md)。
- 权限中心初始策略继承旧下载、最低音质、签到、IM 和侧栏功能开关，显式保存后由权限中心接管。权限中心的 V59 MySQL 扩列可继续处理已经创建、尚未收紧约束的列。
- 权限列表的筛选、统计和分页由数据库完成。启动和侧栏刷新共用权限投影，启动 IM 摘要复用同一账号权限。全局关闭一起听时断开失去权限的房间连接，保留单独授权的账号。

- 功能分离部署 V1：主机/从机内网 HTTP 注册与取链调度，参见 [节点管理](apidoc/admin/nodes.md)。

- iOS / iPadOS 使用独立 V2 平台与构建环境密钥，配置及派生见 [加密协议](apidoc/common/overview.md#23-v2-密钥派生aad-与签名规范)。

- iOS V2 自定义账号头像必须通过受管上传会话确认，现有账号头像和默认头像沿用原引用。见 [更新用户资料](apidoc/user/updateProfile.md)。

- 用户同步自建歌单父键 `local:ID` 与曲目原始 `ID|source:id` 统一解析，删除父项同事务派生曲目墓碑并保留历史键兼容。见 [同步推送](apidoc/sync/pushSyncChanges.md)。
