# 接口约定

本文集中维护 `pisamusic` 跨端接口通用约定。各接口的详细路径、参数、字段与错误码以 [API 索引](../server/apidoc/index.md) 和 [通信规范](../server/apidoc/common/overview.md) 为唯一真源，通用代码规范见[根规范](../AGENTS.md)。

## 分页协议

- 后续所有新增或改造的常规分页接口统一使用 `offset`、`limit` 请求参数。
- 统一响应格式：
  ```json
  {
    "code": 200,
    "msg": "ok",
    "success": true,
    "data": {
      "list": [],
      "total": 0,
      "offset": 0,
      "limit": 20,
      "hasMore": false
    }
  }
  ```
- 后端统一复用 `normalizePagination`、`buildPaginatedList` 和 `PaginatedListData<T>`。
- 已有特殊协议例外（保持原协议，不强行套用分页）：
  - `/api/sync/changes`（游标同步）
  - `/api/messages/unread`（未读队列）
  - `/api/web/music/search`（官网试听固定条数）

## 兼容与升级策略

- 已上线客户端使用的接口升级时，保留旧接口并新增 `v2` 接口，禁止直接破坏性修改旧契约。
- 涉及后端新增或升级 `v2` 接口而客户端尚未同步切换时，必须同步登记到 [CLIENT_ADAPTATION.md](../CLIENT_ADAPTATION.md)（注明涉及客户端、模块、源码路径及切换状态）；客户端完成适配后同步勾选完成。
- 接口字段、加密规则、配置结构、更新信息、设备上报、公告、反馈等数据契约变更时，同步检查 `pm/`、`server/` 和 `yixi/` 的兼容性，并做最小联调验证。

## 路由与分层

- 路由 / Controller 仅负责参数接收、基础校验、Service 调用与响应组装，禁止编写业务逻辑或持久化细节。
- 管理端路由在 `server/src/routes/admin.ts` 只装配子路由，禁止内联超过 5 行的业务路由。
- 新增或修改管理后台、通知、IM 等路由时，同步更新 [server/apidoc/index.md](../server/apidoc/index.md) 及对应接口文档。

## 安全与文案边界

- 面向用户或管理员的提示文案默认简体中文；技术字段、协议值和错误码不翻译，通过前端独立中文显示映射呈现。禁止直接把原始英文异常当作普通界面文案。
- 独立用户图片上传与 IM 附件策略见[根规范 · 客户端用户图片上传](../AGENTS.md#客户端用户图片上传强制)。
- 公共音乐资源请求缓存白名单与禁缓存清单见[根规范 · 客户端公共请求缓存](../AGENTS.md#客户端公共请求缓存)。
- 管理员原始记录查询使用真实行主键及只读抽屉，字段策略见[原始记录接口](../server/apidoc/admin/rawRecords.md)。

## 验证入口

- API 分页边界、管理路由装配与文档覆盖检查：`pnpm --dir server test:api-rules`。
- 全量规则文档与入口校验：见[验收规则](VERIFICATION.md)。
