# Server H5 业务页面规范 (`server/app-h5/`)

适用于 `server/app-h5/`（构建输出至 `server/web-h5/`，访问路径 `/h5/`）。继承[根通用规范](../../AGENTS.md)与 [Server 入口](../AGENTS.md)。

## 1. 技术栈与构建

- **技术栈**：React 19 + TypeScript + Vite + Tailwind CSS v4 + `@heroui/react` v3 + `lucide-react`。
- 页面元数据 `src/pages/manifest.ts` 必须维护 `apiCalls`（请求方式、精确路径、可选固定查询参数），包括共享导航接口及关联子页面的依赖；新增、删除、修改调用时同步声明。后台按此显示和快捷授权，禁止登记未实际调用的业务接口或写入凭证。
- **构建命令**：`pnpm --dir server/app-h5 build`（执行 `tsc --noEmit && vite build`），通过 `vite.config.ts` 自动生成 `server/web-h5/pages-manifest.json` 供管理后台「业务页面」消费。

## 2. 双端视图架构与 UI 样式红线

- **共享逻辑层 + Mobile / Desktop 双视图**：所有业务页面的数据拉取、鉴权刷新与计算逻辑抽离至 `src/hooks/`，`src/App.tsx` 按 `useIsPcPlatform()` 分发至独立 Mobile 路由（`src/pages/`）或 Desktop 路由（`src/desktop/DesktopRoutes.tsx`），两端不混用业务视图；禁止单纯把手机 UI 拉大适配 PC。
- **移动端（Mobile）样式红线**：对齐 `pm` 手机端纯平色彩系统（浅色 `#FEFEFE` / 深色 `#17191D`），页面列表使用 `divide-y divide-separator border-t border-b border-separator` 直铺，禁止多重嵌套卡片或重阴影。**严禁 `color-mix` / Tailwind 透明度修饰符**（旧版 Android WebView 不支持 CSS `color-mix()`，一律使用 `src/styles.css` 声明的静态色值变量与语义类）。顶栏与吸底操作栏必须避让 `--status-bar-height` 与 `--navigation-bar-height`。
- **桌面端（Desktop，`data-platform="pc"`）样式规范**：样式隔离在 `src/desktop/desktopTheme.css`，复刻 `yixi` 视觉体系：12px 圆角卡片（`DesktopCard`）、999px 药丸按钮（`DesktopPillButton`）、胶囊分段按钮组（`DesktopButtonGroup`）以及四套表面变量（`color-light` / `color-dark` / `image-light` / `image-dark`）。Electron 宿主内（`data-host="electron"`）页面背景保持透明，透出 `yixi` 渐变或壁纸；图片模式卡片采用纯净中性半透明毛玻璃，动态主色（`--yixi-primary*`）由 `src/utils/appTheme.ts` 纯 JS 计算注入。
- **PC 外壳与返回联动（`src/desktop/components/DesktopShell.tsx`）**：去掉手机磨砂吸顶栏，由 `DesktopRoutes` 的唯一父路由挂载，统一渲染大标题 + 副标题、右侧头像及昵称、下方胶囊分段导航条（读取 `useH5NavPages()`）和 `Outlet` 内容区；所有 PC 业务页不再自行声明页头或导航，业务操作放在内容区；同步调用 `requestHostSetTitle` 并挂载 `window.__pisaDesktopHandleBack` 与 `yixi` Header 后退联动。

## 3. 通用组件与布局（禁止重复造轮子）

新增或改造 H5 业务页前，必须优先复用以下既有模块：

| 模块 | 路径 | 职责与用法 |
| --- | --- | --- |
| 页面外壳与磨砂顶栏 | `src/components/H5HeaderLayout.tsx` | 自动同步主题与安全区、处理宿主返回/关闭。支持 `stickySlot` 吸顶容器、`hideLargeHeader`（自带顶部 Hero 时隐藏大标题）、`scrollFadeThreshold` 与 `headerRightOnScroll`（随顶栏渐显在右上角展示圆形小头像并与左侧标题自动截断避让）。 |
| 右上角导航菜单卡片 | `src/components/H5PageMenu.tsx` + `src/utils/h5NavConfig.ts` | 读取 `/api/config/h5-nav`（后台预览态优先使用 `postMessage` 下发的 `navConfig`）控制总开关与按页面枚举显隐；未配置页面回退 `status === "ready"`。弹出卡片采用 `transform-origin: top right` 的右上角缩放与渐显/渐隐微动画，点击外部通过 `document` `pointerdown` 关闭（避免 `header` 磨砂 `backdrop-filter` 破坏 `fixed` 遮罩）。 |
| 圆形用户头像 | `src/components/UserAvatar.tsx` | 自动处理远程头像加载、加载失败回退昵称首字或访客图标。 |
| 宿主拦截页 | `src/components/HostBlockedScreen.tsx` | 非内嵌宿主且未通过 Admin 预览验签时拦截直开。 |
| 宿主桥接层 | `src/utils/hostBridge.ts` | 统一封装 `AndroidWebHost`（Android）与 `PisaDesktopHost`（PC），支持 `useIsPcPlatform`、`requestHostSetTitle` 及桌面完整主题快照 `getHostTheme`。 |
| 脱敏与周期格式化 | `src/utils/quotaFormat.ts` | 提供 `maskEmail`、`maskPhone`、`formatMaskedContact` 及按北京时间（UTC+8）计算重置时间的 `formatNextResetLabel`。 |
| Admin 预览模拟 | `src/utils/previewBridge.ts` | 响应 `?previewType=admin` 与父窗口消息切换浅/深色、原生顶栏及 `guest`/`standard`/`vip` 三档模拟用户。 |
| 页面清单 | `src/pages/manifest.ts` | 注册所有页面路由、标题、打开方式（`fullscreen_web` / `web`）及 `status`（`ready` / `placeholder`）。 |

## 4. 登录重定向与加密 API 桥接契约（核心复用规范）

- PM 普通/全屏页使用 PisaHostData，发现页使用 PisaDiscoverHost；discoverHostBridge.ts 统一适配安全消息通道，PC 使用 PisaDesktopHost。AndroidWebHost 保留非敏感 UI 方法。

由于服务端 `/api/*` 默认启用端到端 AES-GCM 加密，**禁止**向 H5 暴露原始用户 JWT 或完整明文手机/邮箱。所有涉及用户身份、登录重定向或系统加密接口的 H5 页面，必须统一复用以下桥接能力，**禁止为单个新业务页重复在原生端新增专用接口方法**：

1. **获取脱敏用户信息**：调用 `getHostUserProfile()`（底层对接宿主 `getUserProfile()`），返回 `{ isLoggedIn, userId, username, maskedEmail, maskedPhone, avatarUrl, vip, vipExpiresAt }`。
2. **登录重定向与返回自动刷新**：
   - 未登录场景调用 `requestHostLogin()`（底层对接宿主 `openLogin()`，拉起 `pm` 原生 `LoginActivity`）。
   - 登录页关闭返回 WebView 时，宿主 `onResume` 自动检测账号变化并向页面派发 `window` 自定义事件 `pmAuthChanged`（`detail: { isLoggedIn, userId }`），H5 监听该事件即可自动刷新页面数据，无需自行实现登录表单。
3. **调用服务端加密接口**：
   - 统一调用 `requestHostSystemApi<T>({ method, path, body })`（底层对接宿主 `requestSystemApi(callbackId, method, path, bodyJson)`）。
   - 通过 requestHostSystemApi 统一发起 GET/POST 请求；宿主从可信系统服务获取 Admin 配置的 Origin、路径、鉴权模式及查询参数白名单。H5 不提供 URL、凭证或请求头；不得绕过代理直连业务接口。
   - SDK 兼容安全 WebMessage 通道、PC Promise 与历史回调。仅授权 Admin 预览或独立 DEV 可读取固定公开配置接口。

## 5. 已上线页面路由清单

- `/`：服务中心首页（`PlaceholderPages.tsx` -> `ServiceHomePage`）
- `/quota-rules`：下载配额说明（`QuotaRulesPage.tsx`）
- `/quality`：音质说明（`QualityGuidePage.tsx`）
- `/quota`：下载配额查询（`QuotaQueryPage.tsx`）
- `/checkin`：每日签到（`CheckinPage.tsx`）
- `/checkin/history`：签到记录流水（`CheckinHistoryPage.tsx`）
- `/redeem`：兑换码中心（`RedeemPage.tsx` / `useRedeem.ts`），规则读取动态配置 `redeem_rule`（HTML），兑换及记录通过宿主系统接口代理；`useRedemptionHistory` 共享分页与账号变更逻辑，Mobile Sheet / Desktop Modal 分别展示，后台预览仅模拟记录且不消耗真实兑换码。
- 音质说明通过宿主代理读取 /api/config/h5-music-sources，展示启用音源及后台配置音质；Admin 授权预览和独立 DEV 可直读固定公开配置。新增 H5 专用业务数据接口统一使用 `/api/v1/biss/**`，由 Server 注册真实路由及 Manifest，再通过 Admin 按精确方法和路径授权。已有接口不迁移，不新增宿主专用方法。

- `/docs` 常见问题列表、`/docs/:id` 图文详情：Mobile/Desktop 独立布局，复用 `useFaq.ts` 标题/正文服务端分页搜索与 `useSafeHtmlNodes` 安全渲染。公共导航及 `/api/v1/biss/faq/list`、`/api/v1/biss/faq/detail` 登记 apiCalls；Admin iframe 模拟数据，不调用真实业务接口。详情返回保留关键词，PC Shell 统一标题与导航。不得新增宿主专用桥接。

- 下载配额查询页（Mobile/Desktop）兼容 Server 可选 `deviceQuota` 及账号/设备单日硬上限，分别展示各周期剩余，不将设备上限误显示为账号权益。
