# Admin 管理后台规范

继承[根规范](../../AGENTS.md)，从 [Server 入口](../AGENTS.md)定位关联模块。运行 `pnpm --dir server/admin dev` 或 `pnpm --dir server/admin build`。构建基址为 `/partialy/`，产物为 `server/web-admin/`。

- 界面使用简体中文，复用统一 AntD 主题、工作区、表格和弹窗。技术标识和协议预览按实际需要展示。
- 列表使用 `offset/limit` 和统一分页响应。通过已有管理员 JWT 和加密封装访问服务端，详见[接口索引](../apidoc/index.md)。
- 标签保留工作状态和草稿，关闭或刷新检查未保存改动。危险操作保留预检、二次确认和逐项结果。原始记录使用真实行主键及只读抽屉，字段策略见[原始记录接口](../apidoc/admin/rawRecords.md)。
- 运行 `test:faq-v2`、`test:h5-authorization` 或 `test:raw-records:browser` 验收相关改动。后者使用 Chromium 和模拟请求，见[浏览器验收说明](tests/rawRecordSmoke/README.md)。
- 发布向导支持 Android、Windows、iOS 与 Mac。iOS 支持 IPA 或下载链接，Mac 支持 DMG、PKG、ZIP 或下载链接。Windows 自动更新资产继续独立管理。
- Android 和 Windows 发布向导可以继承、指定或取消各自的最低可用版本。确认及历史列表展示门槛，Windows 启用更新源前校验门槛。字段见[发布新版本](../apidoc/admin/publishUpdate.md)。

## 按任务阅读

- [界面、控件与契约维护](agents/UI.md)
- [安装迁移、发布与运维](agents/OPERATIONS.md)
- [管理工作区与业务规则](agents/BUSINESS.md)
