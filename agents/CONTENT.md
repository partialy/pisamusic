# 客户端内容与业务 H5

返回[跨模块契约索引](CROSS_MODULE.md)。

## 发现页与业务 H5

- PM/Yixi 共用动态宿主代理契约：[H5 通用宿主 API 代理](../server/apidoc/config/h5ApiProxy.md)。Admin 按 HTTPS Origin、精确路径、GET/POST、凭证模式及查询参数配置权限；客户端通过可信系统服务获取策略，缺失或过期拒绝，不接受 H5 提供的目标 URL 或凭证。原生 bootstrap 不对 H5 开放；新增 H5 专用业务数据接口统一使用 `/api/v1/biss/**`，由 Server 同源注册路由和 Manifest，Admin 支持枚举选择和手动填写；Manifest 不自动授权，已有接口不迁移。H5 页面 Manifest v2 的 `apiCalls` 登记实际调用的精确方法、路径及固定查询限制；Admin「业务页面 → 查看接口」用 Server 清单确定推荐鉴权，使用版本化白名单保存机制快捷授权当前正式 HTTPS 业务域名。

- Admin 通过「运营与增长 → 客户端展示 → 发现页配置」发布 PM 与 yixi 共用的原生布局，包含 9 个模块的显隐和排序、运营内容，以及[统一动作和红点配置](../server/apidoc/admin/discoverLayout.md)。两端读取 [发现页接口](../server/apidoc/config/getDiscover.md)的 `nativeLayout`，配置不可用时使用内置布局。
- `url`、`updatedAt`、`businessH5` 继续供旧版 WebView 发现页消费。`businessH5` 标识可接宿主的 HTTPS 业务页面，PM 使用来源限定的 WebMessage，yixi 使用桌面 WebHost。业务域名与 Admin「H5 配置 → 业务页面」的配置对齐，未配置时可使用官方站点的 `/h5`。

- KLAUTO 侧栏入口由 Admin「侧栏菜单 → 内置入口控制」配置。双端从启动快照或[侧栏菜单接口](../server/apidoc/config/getSidebarMenu.md)读取 `builtinItems` 中的 `kl_auto`，仅在在线模式且配置显式启用时展示。旧配置或旧服务端缺少该项时默认隐藏。



## 公告、内容排版协议（PMDoc v1）与专属消息

- **统一内容协议 `PMDoc v1`（2026-12-17）**：全仓系统公告、联系我们、常见问题（FAQ / Q&A）及站内通知统一采用 `shared/pm-doc/schema.json` 定义的两层扁平 AST（`{ schemaVersion: 1, blocks: [...] }`），内置 6 种秩序语义色（`brand` / `emerald` / `amber` / `violet` / `rose` / `muted`）、行内样式与动作/HTTPS 外链、图片、小标题、列表、提示卡片（`callout`）、摘要信息卡（`kv_card`）、跳转按钮组（`action_bar`）与分割线；未知未来块客户端静默跳过。Server V48 迁移（`pmDocV48Migration.ts`）就地将存量公告/联系我们/FAQ 升级至 `PMDoc v1`；Admin 统一使用 `components/pmDoc/PmDocEditor.tsx`（Tiptap v3 无头内核 + `PmDocPreview.tsx`），Yixi 桌面端统一使用 `components/pmDoc/PmDocViewer.vue`，PM Android 统一使用纯原生 `cn.partialy.pm.pmdoc.PmDocRenderer`。
- **全仓统一站内通知中心（2026-12-18）**：Server Schema V49 新增 `notification_templates`（15 套内置预置事件模板，支持后台自定义覆写、恢复默认与通过 `PATCH /api/admin/notifications/templates/:code/enabled` 一键启停单事件自动发信）、`notification_campaigns`（管理员指定用户/VIP/全员群发批次）与 `user_notifications`（账号级收件箱，带 `(user_id, dedupe_key)` 幂等唯一去重与管理员软删除）；冷启动聚合（Android / Desktop）直接下发 `notifications: { unreadCount, latestAt }`；客户端仅通过加密 `/api/notifications/*`（`summary`、分页列表、详情自动已读、单条/分类全部已读）消费，禁止用户侧删除通知；已接入云盘投稿审核、萤火计划奖励结算/审核反馈/凭据失效停用、批量权益发放、VIP 变更、意见反馈回复、问答答复/评论回复、下载权限变更、联系作者禁言/解禁与账号解封等 15 类事件钩子。Admin 在「运营与增长 → 发布与内容 → 通知中心」（`/notifications`）统一管理事件开关/模板、定向群发、发送记录（支持删除批次并连带软删除关联用户通知）与用户通知明细（支持检索与单条删除）；Yixi 顶栏铃铛角标 + 右侧抽屉（`NotificationCenterDrawer.vue`）与 PM 侧栏/「我的」页顶栏铃铛入口角标 + 原生全页列表/详情（`NotificationCenterActivity`）均复用 `PMDoc v1` 渲染器，并通过统一动作协议 `open_page?page=notifications` 直达。
- **一次性通知业务动作通用架构（Schema V51，2026-12-19）**：20028 申诉恢复等有状态业务动作统一作为标准 PM Action 接入（如 `pm://action/appeal_20028?credentialId={{credentialId}}&notificationId={{notificationId}}`），不再在通知模板编辑器、通知列表/详情页或 PMDoc 渲染器中编写专属字段、URI 拦截或状态硬编码。规范链路：Shared `shared/pm-action/schema.json` 声明动作与参数 → Admin 通过通用 `PmDocEditor` / `PmActionEditor`（配合 `ActionTemplateContext`）编辑和预览模板变量 → Server 渲染时编码校验变量，通过 `notification_action_states`（`(notification_id, action_key)` 主键）持久化终态（`completed` / `expired`）与 `action_execution_locks` 提供跨进程原子并发锁，详情接口以通用 `actionStates[uri]` 返回状态（保留 `actionStatus` / `actionLabel` 旧端兼容）→ PM（`PmActionRegistry` / `PmActionDispatcher` / 独立 Handler / `PmActionStateResolver`）与 Yixi（`desktopActionRegistry` / `desktopDispatcher` / 独立 Handler / `resolveActionUiState`）共享同一状态契约渲染执行中禁用、失败恢复重试与终态永久禁用。后续新增同类一次性通知动作一律沿用此模式，禁止在通知中心与 PMDoc 渲染器耦合具体业务。
- 系统公告存储在 `announcements`，通过 `enabled` 控制客户端是否拉取；停用只是不返回公开公告列表，不删除公告或历史回执。客户端确认公告后通过加密 `POST /api/announcements/:id/read` 提交已读，使用设备上报返回的 30 天 `messageToken` 作为 `x-pm-device-token`，可选绑定 User Token；回执记录用户与设备公开快照，后台通过 `/api/admin/announcements/:id/reads` 分页查看，禁止使用原始设备 UUID、设备 ID 或 token 作为客户端凭据。
- 公告列表与冷启动统一按协议上限、平台和 App 版本匹配，旧客户端默认协议 V1。V2 支持前往动作、正文样式和自动弹出倒计时，字段见[公告 API](../server/apidoc/config/getAnnouncements.md)。
- 专属消息统一存储在 `server` SQLite 的 `direct_messages` 表；每条消息只可指向一个接收方（账号、Android 设备或桌面设备）。后台用 `/api/admin/messages` 发送和分页查看，客户端用加密的 `/api/messages/unread`、`/api/messages/:id/read` 读取与确认。未读查询合并有效账号与当前设备的消息，`read_at` 是唯一权威已读状态；不要新增客户端永久已读表。设备消息只能使用设备上报返回的 30 天 `messageToken` 作为 `x-pm-device-token`，不得传或暴露原始设备 UUID。
- 管理后台支持通过加密 `DELETE /api/admin/messages/:id` 删除用户、Android 设备或 PC 设备留言；删除为硬删除，不提供客户端撤回语义，前后端接口文档同步维护。
