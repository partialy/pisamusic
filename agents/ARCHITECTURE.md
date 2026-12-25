# 项目架构

本文是 `pisamusic` monorepo 的整体架构索引，描述模块职责、分层方式与跨端边界。具体实现与构建命令按需查阅各模块 `AGENTS.md`，通用规则见[根规范](../AGENTS.md)。

## 目录与模块

| 模块 | 路径 | 技术栈 | 职责 | 规范入口 |
| --- | --- | --- | --- | --- |
| 手机端 App | `pm/` | Android / Kotlin | Pisa Music手机端客户端 | [pm/AGENTS.md](../pm/AGENTS.md) |
| PC 端 App | `yixi/` | Electron / Vue | Pisa Music桌面端客户端 | [yixi/AGENTS.md](../yixi/AGENTS.md) |
| 服务端主工程 | `server/src/` | Node.js / TypeScript | 统一 API、业务服务、持久化、实时通信、配置与调度 | [server/AGENTS.md](../server/AGENTS.md) → [后端细则](../server/agents/SERVER.md) |
| 管理后台 | `server/admin/` | React | 运营、诊断、配置与内容管理后台（构建基址 `/partialy/`，产物 `server/web-admin/`） | [server/admin/AGENTS.md](../server/admin/AGENTS.md) |
| 内嵌 H5 | `server/app-h5/` | React 19 / Tailwind v4 / HeroUI v3 | 客户端内嵌业务 H5（路由 `/h5/`，产物 `server/web-h5/`） | [server/app-h5/AGENTS.md](../server/app-h5/AGENTS.md) |
| 官网 | `server/frontend-html/` | 静态 HTML / JS | 官网静态页面与 SEO | [官网规范](../server/agents/WEBSITE.md) |
| 跨端规范 | `agents/` | Markdown | 架构、接口约定、验收规则与跨模块业务契约 | [跨模块契约](CROSS_MODULE.md) |
| 接口文档 | `server/apidoc/` | Markdown | 后端接口字段与通信规范的唯一真源 | [API 索引](../server/apidoc/index.md) |

> 管理端位于 `server/admin/`（而非仓库根目录 `admin/`），所有服务端相关前端与后端统一归档在 `server/` 下。

## 分层架构

### 后端（`server/src/`）

- **Routes / Controller**：接收参数、基础校验、调用 Service 并返回统一响应，不编写业务逻辑或持久化细节。`routes/admin.ts` 仅装配子路由。
- **Service**：承载全部业务逻辑与事务控制。
- **Store / Repository**：按核心实体和从属表管理数据访问；SQLite 与 MySQL 5.7 独立运行，连接失败显式退出。
- **配置分层**：按 `.env`、`runtime_configs`、`dynamic_configs` 和业务表归属维护，新增运行键需同步定义与读取点（详见[运行规范](../server/agents/RUNTIME.md)）。

### 客户端与前端

- **Pisa Music手机端（`pm/`）**：复用现有组件、ViewBinding 和共享状态，长任务由应用级协调器持有，下载/播放/同步经现有仓库访问并校验账号与代次。
- **Pisa Music桌面端（`yixi/`）**：main 进程管理文件、数据库、凭据与签名；renderer 仅通过声明过的 preload IPC（统一经 `@/utils/electron` 的 `electronAPI` 自动深度去代理）访问。
- **管理端（`server/admin/`）**：复用统一 AntD 主题、工作区、表格与弹窗，经管理员 JWT 与加密封装访问服务端。
- **内嵌 H5（`server/app-h5/`）**：复用统一宿主登录、脱敏资料与通用加密 API 代理。

## 跨模块协作

- 业务契约按专题拆分，按需阅读：
  - [跨模块契约入口](CROSS_MODULE.md)
  - [账号、权益与同步](ACCOUNT_SYNC.md)
  - [客户端内容与业务 H5](CONTENT.md)
  - [取链、评论与音源账号](MEDIA.md)
  - [发布、分享与实时联动](SHARING.md)
- 客户端待切换的新接口与契约记录统一维护在 [CLIENT_ADAPTATION.md](../CLIENT_ADAPTATION.md)。
- 2026-11-27 起已实现的功能与主要代码位置记录在 [功能清单.md](../功能清单.md)。

## 资产与边界

- 仓库根目录是唯一 Git 仓库，不在业务子目录内重新初始化独立仓库。
- `pm-electron/` 为已废弃历史目录；`example/` 为按需参考目录；`SPlayer/` 为忽略的外部参考项目（AGPL-3.0）；`pm210.jks` 为敏感签名资产。具体禁令见[根规范 · 工作区与资产边界](../AGENTS.md#工作区与资产边界)。
- `server/data/`、`server/uploads/` 为运行数据，`server/dist/`、`server/web-admin/`、`server/web-h5/`、`yixi/dist/`、`yixi/out/` 为构建产物，默认不纳入源码变更。
