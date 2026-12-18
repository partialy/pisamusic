# 界面、控件与契约维护

入口见[模块规范](../AGENTS.md)。源码路径沿用模块相对路径或显式仓库路径。

## 技术栈与命令

- React 18 + TypeScript + Ant Design + React Router + Vite；图表使用 Recharts，优先复用项目现有组件、请求封装与交互模式。
- Admin `vite.config.ts` 固定 `base: "/partialy/"`，并通过同目录 `nginx.partialy.conf.example`（不进入 `web-admin/` 打包产物）隔离 `/`（返回 404）、`/partialy/`（Admin）与 `/h5/`（`web-h5/`）；构建时通过 `transformIndexHtml` 保留 `index.html` 中 `pisamusic_icon_1024.png` 的根路径 `/pisamusic_icon_1024.png`（不带 `/partialy` 前缀）。
- 外观默认跟随浏览器 `prefers-color-scheme`，顶栏可选浅色、深色或跟随系统，支持既有 AntD 主色。`App.tsx` 统一使用 `hooks/usePrefersDark.ts` 同步根元素 `dark` 类与 AntD 算法，覆盖安装、登录和主控制台。`utils/themeStorage.ts` 保留浏览器主题偏好。主控制台由 `layouts/adminShell.css` 提供纯色画布与面板，站内页面继续使用自身表面样式。
- **统一控件与弹窗规范**：`App.tsx` 与 `AdminLayout.tsx` 共用 `constants/theme.ts` 的 `getAdminThemeConfig`（`componentSize="middle"`、统一 `controlHeight` 与 `borderRadius`）；AntD `<Card>` 统一使用 `variant="borderless"` + `adminCardClasses`（不叠加 `glassCardClasses` 的 `p-4`）；表单与设置卡片内统一使用 `middle` 尺寸 AntD 控件与 `<DatePicker showTime />`（不使用原生 `datetime-local`、`glassInputClasses` 或手写 `<label>` 上传假按钮）；主表格统一 `size="middle" bordered`、弹窗/二级子表统一 `size="small" bordered`，表格行内及高密度列表行内控件与 `Switch` 统一 `size="small"`，操作列统一纯图标 `<Button type="link" size="small" />` 配 `Tooltip`；弹窗统一使用 `MODAL_WIDTH`（`480/640/800/1000`）、`MODAL_BODY_SCROLL_CLASS` 与 `components/ui/ModalTitle.tsx`。
- 以下命令从仓库根目录执行：开发 `pnpm --dir server/admin dev`，构建 `pnpm --dir server/admin build`。
- 构建产物输出到 `server/web-admin/`，已忽略，不提交。不要恢复旧 `build:web`、`deploy:web` 或复制到 `server/web/` 的流程。
- 页面、业务组件、状态与请求按职责拆分；不在页面复制加密、鉴权或服务端业务规则。

## 中文界面规范

- 所有面向管理员的标题、字段标签、占位提示、枚举显示、校验错误、操作反馈及空状态默认使用简体中文；禁止直接展示协议键名或英文异常作为普通界面文案。协议 URI、JSON、ID、品牌、日志及技术详情保留原值，仅在明确的技术预览或调试区域显示。
- 统一动作编辑器从 shared/pm-action/schema.json 读取中文 label、placeholder 和枚举显示，新增字段必须同步填写；生成器校验中文元数据，不允许回退为英文键名。服务端动作校验错误使用中文，错误码及参数值仍保持原协议。

## 契约维护与验证

- 「运营与增长 → 客户端展示 → 发现页配置」（`/discover-config`，页面 `DiscoverConfigPage.tsx` + `useDiscoverWorkspace.ts`）为独立工作区，不再保留旧版 WebView 兜底配置；原生编排支持 9 模块显隐排序、公告管理导入（0–2 条）、运营轮播（胶囊/渐变或七牛/R2 `discover-image` 直传背景/可选小图/自动轮播）、4 个服务入口（含 `badgeRule`）、FAQ 纯文本摘要导入（1–3 条）及统一 `ActionBinding`，右侧 `DiscoverNativePreview.tsx` 提供手机端/桌面端与签到三态实时预览。
- 动态配置的「快速添加」在 `constants/dynamicConfig.ts` 维护现用配置的名称和预置值，仅列出后台尚未保存的条目。选择后预填新增弹窗，确认保存才发布。
- 「VIP 账号投稿邀请」快速添加项使用 `ask_for_vip_account`，类型为字符串，内容为含 `text` 与 `show` 的 JSON 对象。默认文案为「检测到您登录了VIP账号，是否参与投稿计划？」。`show` 为 `1` 时开启，改为 `0` 关闭。
- 音源服务地址的批量替换统一从「音源管理」发起。系统与安全 → 网关与安全 → 网关与端点仍提供通用端点的单项编辑。

- 涉及账号、分享、消息、发布、云盘等公共行为时，按需阅读[跨模块契约](../../../agents/CROSS_MODULE.md)对应章节。
- API 新增、字段 / 规则变更或删除时，同步 `server/apidoc/` 对应文档与 `index.md`；需要修改后端时读取 [Server 后端规范](../../agents/SERVER.md)。
- 前端改动运行对应构建；视觉或交互改动检查浏览器页面。纯文档调整只检查路径、链接、内容归属与差异，不运行完整测试。
