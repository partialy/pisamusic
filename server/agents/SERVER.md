# Server 后端维护入口

继承[根规范](../../AGENTS.md)，职责从 [Server 入口](../AGENTS.md)定位。本文件用于 `server/src/`、数据库、运维脚本和接口文档。跨端改动查[跨模块契约](../../agents/CROSS_MODULE.md)。

- 路由只校验参数、调 Service 和返回响应。Service 承载业务和事务，Store 管数据访问。管理路由在 `routes/admin.ts` 只装配子路由，禁止内联超过 5 行的业务路由。
- Store 按核心实体和从属表组织。单文件建议控制在 500 行以内，禁止新增超 1000 行的源码。复杂查询、二进制处理和第三方交互拆至对应层。
- 常规列表用 `normalizePagination`、`buildPaginatedList` 和 `PaginatedListData<T>`。旧接口、例外及响应形状见 [通信规范](../apidoc/common/overview.md)。改 API 同步[接口索引](../apidoc/index.md)及其详细文档。
- 启动按配置初始化服务和数据库。SQLite 与 MySQL 5.7 独立运行，连接失败显式退出。数据库迁移和已发布协议遵守向后兼容。
- 运行配置按 `.env`、`runtime_configs`、`dynamic_configs` 和业务表归属维护。新增运行键同步定义和读取点，禁止模块顶层读取。用 `pnpm --dir server verify:config` 校验。
- 运行 `pnpm --dir server build` 验证 TypeScript，按影响面选 [package.json](../package.json) 的测试。真实 MySQL 验收使用专用 `PISA_MYSQL_TEST_URL`。生产发布使用 `build:release`，产物排除测试和数据。

## 按任务阅读

- [构建、配置与数据库运行](RUNTIME.md)
- [音源、凭据与下载](MUSIC.md)
- [账号、同步与内容契约](CONTRACTS.md)
- [管理、对象存储与诊断](BUSINESS.md)
