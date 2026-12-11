# 原始数据与行右键菜单浏览器验收

使用实际 Admin 页面组件、AntD、加密请求客户端及公共 Provider，所有 /api 请求在 fixture 内拦截，仅使用模拟数据，不读取业务数据库，也不会发出真实删除、封禁等请求。

运行：`pnpm --dir server/admin test:raw-records:browser`。

需要本机 playwright-core 与 Chromium/Chrome/Edge。可通过环境变量 `PISA_PLAYWRIGHT_MODULE` 指向已安装的 playwright-core 模块目录，`PISA_CHROMIUM_PATH` 指向本机浏览器可执行文件。脚本启动临时 127.0.0.1:5189 Vite，验收结束关闭浏览器和服务。确保该端口未占用。

覆盖三页四实体和通用 UUID 表格、右键高亮、原勾选、字段搜索、敏感占位、NULL/空串/0、双视图、复制、刷新、删除取消、编辑回调、键盘触发、目标切换、设备双端同 ID 与解封、暗色窄屏及菜单边界。生产联调仍需使用真实 Server 与授权管理员验证，MySQL 5.7 隔离测试另见 `pnpm --dir server verify:raw-records:mysql57`。
