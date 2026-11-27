# Server H5 业务页面规范 (`server/app-h5/`)

适用于 `server/app-h5/`（构建输出至 `server/web-h5/`，访问路径 `/h5/`）。继承[根通用规范](../../AGENTS.md)与 [Server 入口](../AGENTS.md)。

## 1. 技术栈与构建

- **技术栈**：React 19 + TypeScript + Vite + Tailwind CSS v4 + `@heroui/react` v3 + `lucide-react`。
- **构建命令**：`pnpm --dir server/app-h5 build`（执行 `tsc --noEmit && vite build`），通过 `vite.config.ts` 自动生成 `server/web-h5/pages-manifest.json` 供管理后台「业务页面」消费。

## 2. 移动端 UI 与样式红线

- **扁平直铺 App 风格**：对齐 `pm` 手机端纯平色彩系统（浅色 `#FEFEFE` / 深色 `#17191D`），页面列表使用 `divide-y divide-separator border-t border-b border-separator` 直铺，禁止多重嵌套卡片或重阴影。
- **严禁 `color-mix` / Tailwind 透明度修饰符**：旧版 Android WebView 不支持 CSS `color-mix()`，**禁止**使用 `bg-accent/10`、`bg-background/95`、`border-accent/40` 等透明度斜杠写法；一律使用 `src/styles.css` 中声明好的全量静态色值变量与语义类（`bg-surface`、`bg-accent-soft`、`bg-success-soft`、`bg-warning-soft`、`bg-danger-soft`、`--header-glass-bg`）。
- **安全区避让**：顶栏与吸底操作栏必须避让 `--status-bar-height` 与 `--navigation-bar-height`（兼容 `env(safe-area-inset-*)`）。

## 3. 通用组件与布局（禁止重复造轮子）

新增或改造 H5 业务页前，必须优先复用以下既有模块：

| 模块 | 路径 | 职责与用法 |
| --- | --- | --- |
| 页面外壳与磨砂顶栏 | `src/components/H5HeaderLayout.tsx` | 自动同步主题与安全区、处理宿主返回/关闭。支持 `stickySlot` 吸顶容器、`hideLargeHeader`（自带顶部 Hero 时隐藏大标题）、`scrollFadeThreshold` 与 `headerRightOnScroll`（随顶栏渐显在右上角展示圆形小头像并与左侧标题自动截断避让）。 |
| 右上角导航菜单卡片 | `src/components/H5PageMenu.tsx` + `src/utils/h5NavConfig.ts` | 读取 `/api/config/h5-nav`（后台预览态优先使用 `postMessage` 下发的 `navConfig`）控制总开关与按页面枚举显隐；未配置页面回退 `status === "ready"`。弹出卡片采用 `transform-origin: top right` 的右上角缩放与渐显/渐隐微动画，点击外部通过 `document` `pointerdown` 关闭（避免 `header` 磨砂 `backdrop-filter` 破坏 `fixed` 遮罩）。 |
| 圆形用户头像 | `src/components/UserAvatar.tsx` | 自动处理远程头像加载、加载失败回退昵称首字或访客图标。 |
| 宿主拦截页 | `src/components/HostBlockedScreen.tsx` | 非内嵌宿主且未通过 Admin 预览验签时拦截直开。 |
| 宿主桥接层 | `src/utils/hostBridge.ts` | 统一封装 `AndroidWebHost`（Android）与 `PisaDesktopHost`（PC 预留），见第 4 节。 |
| 脱敏与周期格式化 | `src/utils/quotaFormat.ts` | 提供 `maskEmail`、`maskPhone`、`formatMaskedContact` 及按北京时间（UTC+8）计算重置时间的 `formatNextResetLabel`。 |
| Admin 预览模拟 | `src/utils/previewBridge.ts` | 响应 `?previewType=admin` 与父窗口消息切换浅/深色、原生顶栏及 `guest`/`standard`/`vip` 三档模拟用户。 |
| 页面清单 | `src/pages/manifest.ts` | 注册所有页面路由、标题、打开方式（`fullscreen_web` / `web`）及 `status`（`ready` / `placeholder`）。 |

## 4. 登录重定向与加密 API 桥接契约（核心复用规范）

由于服务端 `/api/*` 默认启用端到端 AES-GCM 加密，**禁止**向 H5 暴露原始用户 JWT 或完整明文手机/邮箱。所有涉及用户身份、登录重定向或系统加密接口的 H5 页面，必须统一复用以下桥接能力，**禁止为单个新业务页重复在原生端新增专用接口方法**：

1. **获取脱敏用户信息**：调用 `getHostUserProfile()`（底层对接宿主 `getUserProfile()`），返回 `{ isLoggedIn, userId, username, maskedEmail, maskedPhone, avatarUrl, vip, vipExpiresAt }`。
2. **登录重定向与返回自动刷新**：
   - 未登录场景调用 `requestHostLogin()`（底层对接宿主 `openLogin()`，拉起 `pm` 原生 `LoginActivity`）。
   - 登录页关闭返回 WebView 时，宿主 `onResume` 自动检测账号变化并向页面派发 `window` 自定义事件 `pmAuthChanged`（`detail: { isLoggedIn, userId }`），H5 监听该事件即可自动刷新页面数据，无需自行实现登录表单。
3. **调用服务端加密接口**：
   - 统一调用 `requestHostSystemApi<T>({ method, path, body })`（底层对接宿主 `requestSystemApi(callbackId, method, path, bodyJson)`）。
   - `pm` 端由 `WebHostSystemApiProxy` 复用 `@Named("system_okhttp")` 完成服务发现、AES-GCM 加解密、自动附带 `Authorization` 与 `x-pm-device-token` 及 401 自动刷新重试；接口路径受原生白名单前缀保护（如 `/api/checkin`、`/api/redemption-codes`、`/api/song-downloads`）。
   - 同时兼容 `PisaDesktopHost`（Promise 直返）与 `AndroidWebHost`（`window.__pmBridgeCallback` 回调）。

## 5. 已上线页面路由清单

- `/`：服务中心首页（`PlaceholderPages.tsx` -> `ServiceHomePage`）
- `/quota-rules`：下载配额说明（`QuotaRulesPage.tsx`）
- `/quality`：音质说明（`QualityGuidePage.tsx`）
- `/quota`：下载配额查询（`QuotaQueryPage.tsx`）
- `/checkin`：每日签到（`CheckinPage.tsx`）
- `/checkin/history`：签到记录流水（`CheckinHistoryPage.tsx`）
