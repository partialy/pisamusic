# 界面、主题与导航

入口见[模块规范](../AGENTS.md)。源码路径沿用模块相对路径或显式仓库路径。

## 原生快捷动作 V2（2026-12-13）

- 快捷动作模块位于 `yixi/src/action/`：`protocol.ts` 由 `shared/pm-action/generate.mjs` 生成，`desktopActionRegistry.ts` 维护桌面端真实可执行的页面/弹窗注册表并与 `qaContent.ts` 共享，`desktopDispatcher.ts` 统一分发 `open_page`、`open_dialog`、`open_setting`、`open_faq`。
- `pageActionRouter.ts` 修复 `downloads` 至 `/mine?tab=download` 并支持首页/发现/我的/萤火计划/设置的路由与 `tab` 定位；`settingActionRouter.ts` 依托 `yixi/src/settings/registry.ts` 中的 `SETTING_PROTOCOL_MAP` 实现 `section + item` 滚动高亮；`dialogActionRouter.ts` 联合 `actionDialogs.ts` 与 `MainLayout.vue` 全局弹窗实现 14 个桌面弹窗直达。
- `actionOverlayCoordinator.ts` 统一协调公告 `HomeAnnouncementDetailModal.vue` 与问答 `QaDetailDrawer.vue` 触发覆盖型弹窗时的 `suspended` 挂起保留（不误标公告已读）与关闭恢复。

## 播放界面控制面板显隐规则补充

- 播放界面控制面板的鼠标位置与空闲判断由 main 侧 `PlayerControlsActivityTracker` 统一负责。
- main 使用 `screen.getCursorScreenPoint()` 与主窗口 `getBounds()` 按 100ms 采样；移出窗口隐藏，窗口内 3000ms 无移动隐藏，重新移动显示。
- renderer 只订阅 `player-controls:visibility`，不得恢复 `document.mousemove` / `clientX` / `clientY` 的并行计时器。
- 顶部 `-webkit-app-region: drag` 会屏蔽 pointer 事件，不能再把 renderer DOM 鼠标事件作为唯一活动来源。

## 主题架构与语义化 Token 规则补充

- 主题分类以[主题规范](../THEME.md)及 `src/theme/resolveThemeProfile.ts` 为准，包含颜色、图片、焕新。
- 组件样式禁止使用 `.is-image-mode` 类或 `[data-bg-mode]` 选择器分支；组件样式一律仅依赖语义化 CSS 变量（`--surface-*`, `--border-*`, `--text-*`, `--shadow-*`, `--glass-*`, `--app-bg-*`）。
- 壁纸主色（accent）只用于文字高亮（`--text-accent`）、选中指示条与当前播放动画等点睛交互，严禁用于面板或行大面积底色。
- 主题详细契约、Token 规范与架构测试见 `yixi/THEME.md`。静态架构守护测试通过 `pnpm --dir yixi test:theme` 执行。

## 关于页、协议与反馈规则补充

- `src/components/setting/about/AboutSetting.vue` 负责桌面端关于内容，并嵌入设置页“关于”Tab；设置页 Tab 由 `/setting?tab=<name>` 驱动，右上角“设置 → 关于”和旧 `/about` 地址必须统一进入 `/setting?tab=about`，不得恢复独立关于页。当前版本通过 main 侧 `system:get-app-version` 读取 Electron `app.getVersion()`，服务端关于信息通过 `system:get-about-info` 请求 `/api/config/about`；renderer 不直接拼接或请求 server 地址。
- 开发环境的“模拟检查更新”走 `updater:simulate-check`，只用于未打包运行时触发有更新提示，不影响正式 `electron-updater` 下载和安装流程。
- 联系我们、用户协议、隐私政策和意见反馈入口固定放在关于页内；联系方式（复用公告 v2 内容块，支持加粗、颜色、一键复制与图片）、服务协议与隐私政策（纯文本带换行）统一随 `system:get-about-info`（`GET /api/config/about`）合并下发并在 `AboutContentDialog.vue` 弹窗展示，桌面端不再调用旧独立协议 IPC。反馈提交走 `system:submit-feedback`，主进程直传图片后通过 `POST /api/feedback/v3` 提交，表单类型/字数/图片限制由 `system:get-feedback-form`（`GET /api/config/feedback-form`）下发，字段固定为「类型 / 描述 / 图片 / 备注」，已移除联系方式。
- 反馈提交与记录查询都要求登录：`useFeedbackLoginGate` 在提交、顶栏入口与关于页记录入口统一用 `openAccountLogin()` 登录后继续原意图；main 侧 `requireFeedbackAuthorization()` 负责读取账号 token，renderer 不接触 baseURL/token。
- 反馈图片由 renderer 读取有界二进制，main 复用统一图片压缩模块处理全部图片（WebP，最多 1920px，1MiB 与后台限制取小值），校验数量和实际格式，全部成功后申请凭证并直传。头像、歌单封面和云盘投稿携带 `uploadProtocol=2`。R2 云盘 PUT 及分片在 main 侧获取签名并上传；应用自动更新使用 Server 托管 feed 时逐段发起单 Range。见[对象存储协议](../../server/apidoc/storage/overview.md)。

## 收藏与侧栏规则补充

- 收藏歌曲、收藏歌单统一写入 SQLite schema 9 的账号关系 `account_library_items`，renderer 通过 `library:favorites:*` IPC 和 `useCollectStore` 访问，不再新增文件式 `collect/*.json` 收藏持久化。
- 旧收藏 IPC（如 `collect-song`、`collected-songs`、`collect-list`）和旧 `/mine/collect*` 收藏页已经移除，不要恢复或新增兼容调用。
- 收藏键使用 `source:id`，组件判断收藏状态必须调用 `containsSong(song)` / `containsPlaylist(playlist)`，不要直接用裸 `id` 查询 `songMap` 或 `playlistMap`。
- 歌曲收藏只能传递规范化后的 `Song` 纯 DTO；进入 IPC / SQLite 前必须经过 `normalizeSong()`，避免 Vue Proxy、嵌套响应式对象或运行时 `url` 字段进入收藏持久化。
- 歌单收藏只能传递规范化后的 `CommonPlaylist` 纯 DTO；进入 IPC / SQLite 前必须经过 `normalizePlaylist()`，禁止把 Vue Proxy、原始接口对象、函数字段或裸 `id` 直接传入收藏链路。
- 左侧固定菜单保持扁平结构：推荐、歌单、收藏、云盘、我的、设置、发现；不要恢复旧的自建歌单/收藏歌单侧栏区、独立的“本地与下载”侧栏入口或 Netease 分组入口。
- `MainLayout.vue` 从 `kl_auto` 配置读取 KLAUTO 侧栏入口的显隐、名称、图标及颜色。旧配置缺省或本地模式时隐藏。见 [侧栏菜单契约](../../server/apidoc/config/getSidebarMenu.md)。
- 左侧动态菜单与顶栏宫格由 `useSidebarMenuStore`（`src/store/sidebarMenu.ts`）从 `desktop-startup` / `/api/config/sidebar-menu?schemaVersion=3` 拉取并消费同一份后台配置（`builtinItems` 在对应入口消费：`firefly`、`kl_auto` 左侧栏，`import_playlists` 我的歌单，`link_import` / `theme` 顶栏设置下拉，`sleep_timer` 顶栏定时关闭；统一解析名称、图标、颜色和显隐。运行中的定时器保留取消入口；本地模式隐藏萤火、KLAUTO 及动态菜单，四项本地快捷功能回退默认配置。PC 端自动过滤 `scan`、`data_management`、`playback_settings` 等不适用动态动作）：
  - `listSections` 由 `src/components/sidebar/SidebarDynamicSections.vue` 追加渲染在左侧 `n-menu` 下方，标题/分割线分隔、副标题紧跟标题后且不显示右箭头，已消除红点键（`${id}:${badgeVersion}`）持久化至 SQLite settings `sidebar-menu-dismissed-badges`。
  - `gridSection` 存在有效项时在 `Header.vue` 定时关闭左侧展示「田」字入口按钮（`src/components/sidebar/HeaderGridMenuEntry.vue`），点击以 `n-popover` 展开宫格，按 `gridSection.columns` 排列，新版服务端统一下发四列，旧服务端仍可下发三列；所有条目通过 `src/sidebar/sidebarMenuActions.ts` 分发原生动作或跳转 `/web`（`check_update` 跳 `/setting?tab=about&autoCheckUpdate=...` 自动触发检查，`feedback` 经 `useFeedbackDialog` 拉起全局 `AboutFeedbackDialog`）。
- **定时红点规则（2026-11-30）**：`src/utils/sidebarBadgeRule.ts` 是 item 级 `badgeRule` 的唯一判定入口，显隐只依据 `mode`（`off` / `always` / `scheduled`）+ `period`（`hourly` / `daily` / `weekly` / `monthly`）+ 周期内分钟窗口 + UTC+8 当前周期 + 本周期是否已点击，与入口承载的业务无关；横栏与宫格共用 `useSidebarMenuStore.shouldShowRedDot()` / `gridRedDotCount`。`scheduled` 从周期起点（整点 / 0 点 / 周一 0 点 / 1 号 0 点）显示，点击后按 `${id}:${badgeVersion}:${period}:${周期起点时间戳}` 写入消除键、本周期隐藏，跨周期键失效自动重现；写入时清理同一 item 旧键，复用 SQLite settings `sidebar-menu-dismissed-badges`，不新增持久化。`always` 恒显不受点击影响，`off` 回退旧 `${id}:${badgeVersion}` 的 `dot_once` 消除逻辑。store 内 `nowMs` 由 60 秒时钟及 `focus` / `visibilitychange` / `online` 事件刷新，`App.vue` 负责启停；不新增 IPC。字段说明见[侧栏菜单接口](../../server/apidoc/config/getSidebarMenu.md)。
- 内嵌网页容器 /web（WebPage.vue，partition=pisa-webhost）使用沙箱 preload（PisaDesktopHost）与 Main IPC，动态代理按当前 HTTPS 主 Frame、Origin、页面与账号上下文授权；策略缓存和凭证模式与 PM 一致。原生操作、脱敏账号、主题、安全区、返回与关闭仍独立校验，不能因 API 规则而获得额外权限。详见 ../server/apidoc/config/h5ApiProxy.md。
- 受信任业务 H5 的 header/no_header 动作均进入主窗口 /web；显式 browser 仍走系统浏览器，其他独立动作窗口不暴露业务数据桥接。原生发现页服务端配置的内嵌 H5 动作沿用侧栏可信业务源登记规则，旧直达业务路径在可信校验后转换为 HashRouter 路由（faq → docs）。回归命令：`pnpm --dir yixi test:webhost`。
- `WebPage.vue` 与 `<webview>` 保持透明背景以透出 `yixi` 渐变/壁纸；`systemClient.ts` 在 `desktop-startup`、`getSidebarMenu`、`getAnnouncements` 拉取后自动将服务端配置的 `/h5/` origin 注册为可信源；公告与 `window:open-url` 命中受信任 `/h5/` 链接时分流主窗口 `/web` 打开；`Header.vue` 后退按钮通过 `src/composables/useWebHostNavigation.ts` 优先回退 H5 内部路由与 webview 历史；`DownloadQuotaExceededModal.vue` 通过 `webhost:resolve-h5-url` 为游客提供「查看说明」（`/quota-rules`）、为登录用户提供「提升配额」（`/boost`）入口（本地模式隐藏）。

## 设置与目录选择规则补充

- “跟随歌曲自动换色”属于主题设置的一部分，统一写入 SQLite settings 的 `app-theme.followSongAccent`，默认关闭；renderer 监听当前歌曲时必须先判断该开关，再决定是否根据封面更新强调色。
- “彩色进度条”开关与三色流光色值写入 `app-theme.colorfulProgressBar`（默认关闭）与 `app-theme.colorfulProgressColors`（默认 `["#20b46b", "#38bdf8", "#a78bfa"]`），由 `applyThemeRuntime.ts` 同步到 `--progress-colorful-1..3`，开启后底栏 `PlayerBar.vue` 已走过进度条启用无缝三色流光与前沿高光锋。
- “启动动画”样式同样写入 `app-theme.startupAnimation`（默认 `default`，可选 `aurora-sweep`、`vinyl-wave`、`fluid-aurora`、`star-orbit`、`ripple-field`、`aurora-horizon`）。设置页手风琴预览（`StartupAnimationPreview.vue`）与独立启动窗口（`web/startup-window.html` / `web/startup-window.ts`）共用 `src/startup/startupAnimations.css`、`src/startup/startupAnimationOptions.ts` 与 `src/startup/startupAnimationTemplates.ts`，由 main `StartupWindowManager` 读取后在首帧下发渲染。
- “本地设置”统一通过 `src/store/settingStore.ts` 管理，并写入 SQLite settings 的 `local-setting`；当前字段包含本地扫描目录、缓存目录、缓存大小上限、下载目录和歌曲命名方式。
- 窗口关闭行为（“每次询问 / 隐藏到托盘 / 关闭App”，`ask` / `tray` / `quit`）同样通过 `src/store/settingStore.ts` 写入 SQLite settings 的 `basic-setting.closeAppAction`（首次初始化兼容迁移旧 `localStorage("closeType")`），由 `BasicSetting.vue` 与 `ElectronOperation.vue` 双向同步，不要再直接写入 `localStorage`。
- 目录选择能力统一走 `dialog:select-directory` IPC，由 `electron/ipc/dialogIpc.ts` 注册、preload 暴露 typed API；不要在 renderer 侧直接接触 Electron 原始 `dialog` 对象。
- 在线歌曲播放缓存统一由 main 侧 `electron/mediaCache/` 管理：`music:resolve-playable-url` 返回 `pisacache://media/<cacheKey>`，协议层负责 Range、本地分片命中和远端流式落盘；renderer 不得取得源站 URL、真实缓存文件路径或索引数据库。
- 播放缓存键固定使用 `source + songId + qualityKey`，索引独立存放在 `media-cache-index.db`，分片只允许写入缓存目录下的 `.pisamusic-cache/v1`；用户未配置目录时使用 `userData/data/media-cache` 默认目录。
- `cacheLimitGb=0` 表示关闭播放缓存；超限按 LRU 清理到上限的 90%。`media-cache:clear` 只允许清理受管播放缓存，不能删除下载歌曲、Chromium Cache、收藏、账号或主业务数据库。
- 播放缓存、下载中间文件和 Chromium `Cache` 是三套独立数据；不要复用 `download_records.cache_path` 或尝试通过移动 `userData/sessionData` 实现播放缓存。
- 媒体缓存验证命令为 `pnpm --dir yixi test:media-cache` 和 `pnpm --dir yixi build:t`；Range 拖动、断网完整命中、目录切换和 LRU 需要安装包手测。

## 主题规则补充

- 桌面端主题统一由 `src/store/theme.ts` 管理，持久化写入 SQLite settings 的 `app-theme`，不要在组件里直接读写 `localStorage("pisa-theme")` 或 `localStorage("theme")`。
- Naive UI 主题只通过 `NConfigProvider` 绑定 `useThemeStore().naiveTheme` 和 `naiveThemeOverrides`，不要在单个组件里硬编码 Naive UI 默认绿色或重复覆盖 primary token。
- 项目自有视觉变量集中写在 `src/base.css`，浅色/深色分别使用 `:root[data-theme="light"]` 与 `:root[data-theme="dark"]`；新增变量时写中文注释，方便后续调整颜色。
- 强调色通过 `--color-primary` 等运行时变量和 Naive UI overrides 同步，新增播放控件、选中态、进度条时优先使用这些变量。
- 主题背景渐变由 `src/store/theme.ts` 统一管理并写入 `--color-bg-track`；自动背景开启时根据主题色生成，关闭后才允许自定义渐变方向和最多 5 个颜色，不要在组件里直接硬编码应用轨道背景。

本文件用于指导 `yixi/` 桌面端 App 的开发。根目录规则仍然有效；本文件只补充桌面端自己的边界和约定。

## 快捷键设置规则补充

- “快捷键设置”位于 `src/components/setting/shortcut/ShortcutSetting.vue`，由 `src/store/shortcut.ts` 统一管理配置、重复校验、App 内按键监听和动作分发，不要把快捷键业务逻辑直接堆到设置页组件里。
- 快捷键配置统一写入 SQLite settings 的 `app-shortcut-setting`，字段为 `enabled`、`global` 和各动作 `bindings`；不要新增 localStorage 或 electron-store 作为快捷键配置来源。
- 全局快捷键只在 main 进程 `electron/ipc/shortcutIpc.ts` 中通过 Electron `globalShortcut` 注册；renderer 只通过 preload 的 `applyShortcutSetting` 应用配置，通过 `onShortcutTrigger` 接收动作。
- 快捷键动作必须复用现有 store：播放控制走 `useAudioStore`，歌词锁定走 `useLyricStore().setDesktopLocked()`，收藏当前歌曲走 `useCollectStore().collectSong()`；不要新建并行的播放、歌词或收藏状态。

## 首页公告与热门歌曲规则补充

- 首页公告位于 `src/components/home/HomeAnnouncementCard.vue`，通过 preload 暴露的 `system:get-announcements` 读取外层 `server/` 公告，不要恢复旧的 `mainAPI.getHomeData()` 公告占位接口；`AppAnnouncementAutoPopup.vue` 在 `MainLayout` 级别负责每次 App 会话的最新公告自动弹窗，主界面加载后等待 2 秒再请求和展示。
- 公告使用 `content.schemaVersion=1` 的结构化内容；文字块支持独立颜色、粗体、斜体，首页展示服务端返回的最新 3 条文字摘要，图片以 `【图片】` 占位，完整正文通过 `HomeAnnouncementDetailModal.vue` 查看。详情弹窗使用不透明 `NModal/NCard`，无右上角关闭按钮，禁止遮罩和 ESC 关闭，底部只显示“我知道了”和条件性的“前往”，正文滚动条隐藏但滚动保留；显示状态必须复用一起听的 `NModal` 默认居中缩放与遮罩淡入淡出过渡：组件常驻挂载并从 `show=false` 切至 `true`，且显式传 `internal-appear=true` 以覆盖设置 Tab 的首次挂载时机，关闭时等 `after-leave` 后再清空公告数据，确保入场、离场和遮罩动画完整。
- 设置页 `/setting?tab=announcements` 提供全部公告列表和同一详情弹窗；右上角设置下拉菜单的“查看公告”必须进入该地址。普通查看列表不改变已读状态；每条显示已读/未读，有未读时提供“全部已读”，仅处理系统公告，失败条目保留未读并可重试。
- 公告确认状态写入 SQLite settings 的 `home-announcement-confirmed-ids`；只有“我知道了”、成功“前往”或高亮的 App 页面跳转执行确认，IPC 写入必须传普通字符串数组，不得把 Vue `ref`/Proxy 直接传给 preload；`showEveryTime=false` 的公告确认后不再自动弹出，`showEveryTime=true` 不写入长期已读，并在新的 App 会话再次自动弹出。
- 公告确认或成功前往后，renderer 通过 `system:mark-announcement-read` 请求 main 侧异步提交加密已读回执；main 侧只使用设备上报维护的 30 天 `messageToken` 作为 `x-pm-device-token`，未登录时保持匿名，回执成功且普通公告本地确认持久化成功后才更新已读，重复确认合并同一请求，持久化串行合并避免丢失 ID；showEveryTime 仅记录本会话已读，不改变原弹出规则。自动弹窗回执失败可继续使用应用并在设置重试，手动确认失败保留详情。公告列表、预览和关闭弹窗不改变服务端已读状态。
- 公告协议版本通过 `announcementVersion=2` 声明。启动快照从设备上报取得本机版本，独立请求带上 `appVersion`、`type=pc`，兼容历史 V1 公告。自动弹窗按 `waitSeconds` 显示确认倒计时，“前往”和手动打开的详情可立即操作。
- 公告 HTTPS 链接和 `pisamusic://` 协议动作走 main 侧 preload IPC。V2 支持系统浏览器和独立应用网页窗口，后者可隐藏顶栏，按 Esc 可关闭无顶栏窗口。V1 的 `gotoUrl` 走原网页窗口。App 页面动作只允许发现和设置，通过 renderer 路由执行。
- 左侧菜单末尾的「发现」与公告发现动作均进入 `/discover`。main 从 `/api/config/discover` 获取地址，`USE_LOCAL_FILE` 复用 Android 内置 HTML。沙箱来宾视图通过一次性地址校验和独立会话隔离，页面离开时卸载，加载失败可重试。
- 首页热门歌曲通过 `music:top-songs` 调用 KG `/top/song`，由 main 侧读取 runtime `kgServer` 并使用 `requestSignedGateway()`；renderer 使用 `src/utils/api/musicAPI.ts` 的 `getTopSongs()`，不要直接持有服务端地址。
- 首页右侧热门歌曲卡片展示热门歌曲预览并提供“查看更多”进入 `/recommend/songs?type=kg-top`；底部“热门歌曲”节点复用推荐音乐的 `HomeSongGrid` / `KGRecommendSong` 模式，默认展示前 12 首。
- 首页 WY 内容包括“网友精选碟”(`/top/playlist`)、“WY推荐歌曲”(`/personalized/newsong`) 和 “WY推荐歌单”(`/personalized`)；统一在 main 侧读取 runtime `wyServer` 并通过 `music:*` IPC 暴露，renderer 不直接请求真实服务地址。
- 首页歌单类节点使用 `PlaylistCollect`，需要限制最多 4 行并在 `HomeSectionTitle` 右侧显示“查看更多>”；按钮进入 `/recommend/playlists`，通过 `type` 区分 `kg-top`、`wy-top`、`wy-personalized` 数据源。
- 首页歌曲类节点的“查看更多>”进入 `/recommend/songs`，通过 `type` 区分 `kg-daily`、`kg-top`、`wy-new` 数据源；推荐详情页标题优先使用入口 query `title`，否则使用内置映射。
- `/recommend/playlists` 和 `/recommend/songs` 属于推荐模块详情页，`MainLayout.routeToMenuKey()` 必须保持左侧菜单选中“推荐”；点击左侧“推荐”返回首页，现有 `/playlist/detail` 不改成推荐菜单选中。
- 推荐详情页数据源映射集中放在 `src/views/recommend/recommendSources.ts`，后续新增入口时优先扩展映射和页面内 fetch 分支，不要在首页散落硬编码接口逻辑。
- 首页向下滚动内容的进入动画统一使用 `HomeReveal`，通过 `IntersectionObserver` 做一次性轻微上浮淡入，并尊重 `prefers-reduced-motion`。

## 背景模式与主题自适应规则补充

- 外观保存在 SQLite settings 的 `app-theme`，运行时模式见[主题规范](../THEME.md)。
- 图片模式下支持 App 预置图片与本地自定义图片上传；背景模糊程度支持 0-100 调节并映射为底层高斯模糊滤镜；背景亮度支持 0-100% 调节（`themeStore.backgroundBrightness`），映射为 `--app-bg-brightness` 并作用于 `App.vue` 全屏滤镜。
- 全屏背景层统一挂载在 `App.vue` 最外层容器（`position: fixed; inset: -24px;`），使得整个视口（包含底部 80px 的播放器 PlayerBar）共享底层唯一图片；图片模式下 PlayerBar 与主要页面层级背景保持透明（`background: transparent !important; backdrop-filter: none; box-shadow: none;`），消除割裂的独立色块。
- 图片模式下文字、图标与悬浮颜色根据背景图片自动派生：通过离屏 Canvas 采样整图平均感知亮度（ITU-R BT.709 权重公式）与色彩通道，以阈值 165 区分深色与浅色背景。深色背景派生高级软白文字（`rgba(255, 255, 255, 0.90)`，避免 100% 刺眼死白）与半透明微亮光晕悬浮（`color-mix(in srgb, var(--color-primary) 12%, rgba(255, 255, 255, 0.08))`，壁纸通透呈现，杜绝死板黑块）；浅色背景派生柔和深炭文字（`rgba(28, 33, 44, 0.88)`，避免生硬死黑）与半透明柔和微暗悬浮（`color-mix(in srgb, var(--color-primary) 10%, rgba(0, 0, 0, 0.05))`，避免死白与黑斑）。全部悬浮配合 0.18s 平滑渐变过渡。

## 图片库规则补充

- 图片管理器（`useImageManager`）提供单例状态管理，自定义图片持久化保存到 SQLite settings 的 `custom-background-images`，预置图片与自定义图片按时间倒序合并为统一图片列表。
- 自定义图片上传时由 Electron main 侧（`dialog:select-background-image`、`dialog:select-background-images`）通过统一 `imagePolicies.background` 压缩到最长边 2048px/1.5MiB 的 WebP（GIF 保留动画），再将产物存入应用数据目录下的 `backgrounds/` 并返回本地 `file:///` 绝对路径；文件输入回退也走 `image:import-background`，禁止原始 DataURL 兜底；同时自动通过 `imageManager.addImage(url, name)` / `imageManager.addImages(items)` 注册入库，支持文件选择对话框多选。
- 自定义图片删除支持多选，由 main 侧 `dialog:delete-background-image` 安全校验路径并在磁盘中物理删除（仅限 `backgrounds/` 目录内文件，防路径穿越），预置图片只读受保护不可删除。
- 图片库弹窗组件（`AppImageCenterModal.vue`）以 Modal 形式打开，复用【一起听】同款居中缩放动画（`transform-origin="center"`）、圆角实色卡片（`border-radius: var(--radius-control);`（12px）、820px × 550px 实色防透）与操作条；标题绝对居中，左上角集成“添加图片”与“删除图片（带二次确认 `AppConfirmDialog`）”圆形纯图标按钮（通过原生 `title` 提示），支持单选高亮、双击直接选中确认并返回图片地址。
- 基本设置页背景选项中，原【预置图片】行升级为【图片库】，右侧横向展示最新的 3 张图片（可直接点击切换背景），最右侧配备打开图片库图标按钮（`Images` 图标），选中确认后无缝生效为当前背景。

## 歌词背景与主播放界面设置规则补充

- 主播放界面使用文档全屏，按钮状态随 `fullscreenchange` 同步。进入后提示 F11，F11 退出全屏并保留歌词页。右上角关闭与底部收起共用 `commonStore.hidePlayer()`，等退出全屏再返回主界面；隐藏歌词也退出全屏。
- 主播放界面（`MainPlayer.vue`）在右侧垂直居中位置配备毛玻璃圆形齿轮按钮（`Settings` 图标），随鼠标活动状态（`isMouseActive`）平滑淡入淡出，点击唤起紧凑型歌词设置弹窗（`LyricSettingModal.vue`）。
- `LyricSetting.vue` 按“主播放器 / 桌面歌词 / 底栏歌词”切换。主播放器设置由 `setting/lyric/MainPlayerSettings.vue` 组合歌词样式、通用文字/排版、背景；外层连续展示，`LyricSettingModal.vue` 在 720px `AppModal` 中按“歌词样式 / 通用设置 / 背景”切换，默认打开歌词样式。样式选择器下以手风琴展示当前样式专属参数。字段、文案、适用条件、字体列表、图片库、取色与控件范围只维护一份；复用 `SettingSection`、`LyricSettingRow` 与 `SettingAdjustment`，不得复制表单或保存监听。弹窗无 footer，关闭动画结束前保留内容。
- 主播放器「歌词设置」下方的扳手按钮「解析器」用 `LyricParserModal.vue` 复用 `AppModal`。`lyricStore` 用当前原文尝试酷狗 KRC、网易 YRC、QQ QRC，逐行字段中的逐字文本也参与解析，失败保留现有结果。切歌和重新播放重置到默认并作废旧请求；切换音质、暂停、拖进度保留当前选择。选择随歌词 Store 更新悬浮及底栏歌词，仅存于当次播放内存。
- `src/utils/lyricSettings.ts` 统一 `LyricSetting`、默认值与归一规则。主播放器所有设置沿用 localStorage `pisa-lyric-setting`，通过 `lyricStore.updateSetting(patch)` 立即保存；不是 SQLite `lyric-setting`。旧字段按默认值合并，损坏 JSON 回退默认并报告错误；主播放器设置与应用背景、桌面歌词持久化独立。
- `LyricSetting.style` 固定为 `default / amlyric / typewriter / ink / bounce / spotlight / neon / ocean`，分别为现有普通歌词、AMLyric、打字机逐现、水墨流光、律动弹跳、聚光灯聚焦、流彩星尘霓虹、海浪翻滚；不接入桌面 `particle`。`styles` 独立保存八款参数，`updateStyleSetting` 深合并单款字段、`resetStyleSetting` 仅重置当前款；桌面和主播放器仅共用参数类型/默认值/范围与 `LyricStyleParams.vue` 表单，持久化值互不影响。旧 `useAMLyric` 和顶层颜色/AM 动效仅作为迁移输入，已有用户保留选择和参数，新用户初始选择仍为 AMLyric。
- 字号 12–60px、整体文字透明度 0.01–1、垂直位置 0–1；八款共用字体、加粗、基础阴影、透明度、水平居中及 top/center/bottom 对齐锚点，专属光晕由样式颜色参数控制。默认款独立设置普通/当前行色；AMLyric 独立设置基准色、弹簧、行放大、背景行模糊及隐藏已唱行；悬停时间适用于默认和六款新样式。切换样式保留各自偏好。
- `src/lyricStyles/` 承载播放页样式配置、可换行字形布局、默认样式 V2 软边扫光、收尾像素瓦解特效与六款共享纯 Canvas 绘制。桌面六款通过单行适配复用绘制，保留原相机与窗口时钟；播放页 `CommonLyric` 负责默认和六款的纵向多行列表（`.lyric-container` 具备上下 20px `mask-image` 边缘羽化）、自动跟随、手动滚动恢复和统一跳转命令。`LyricSetting.outroEffect`（默认开启，仅自研歌词与桌面歌词生效）在播完最后一句（逐字取末字结束时间，逐行 LRC 按末句 `startTime + 4s` 估算）且曲末剩余超过 5 秒时，通过 `lyricOutroEffect.ts` / `PlayerOutroLyricLine.vue` 追加「歌名 - 歌手」并在亮相 1.2s 后从左到右剥离瓦解为像素粒子吹散。默认样式逐字模式通过 `PlayerDefaultLyricLine.vue`、`defaultLyricDrawing.ts` 与 `lyricSweepMask.ts` 接入 Accompanist V2 软边遮罩推进（离屏 `scratchCanvas` 执行 `destination-in` `"M"` 宽度渐变遮罩）与 700ms 二次缓出微浮起（同色白默认配置自动降未亮底色透明度至 0.32 保持对比）；当前句 Canvas 保留可访问文字，长句换行保留绝对逐字时序与累计逻辑位置。容器直接定位到目标行，`LyricScrollCascade` 为全部 7 款自研主播放页歌词（默认与 6 款特效）提供移植自 Accompanist v2 的像素空间滚动物理：焦点行按 650ms FastOutSlowIn 曲线领跑（带三次多项式连续 Retargeting），下方待唱行通过 240Hz 耦合弹簧链（`coupling=0.65`）逐行波浪跟随，上方已唱行按距离递减直推并向上耦合挤压传递（带防重叠护栏），手动滚动接管时保持锚点行位置，远距离跳转和减少动效时直接对齐。歌词和滚动共享一个 RAF，暂停后只在弹簧未停稳时继续滚动，隐藏和卸载停帧。
- `CommonLyric` 在严格大于 5 秒的前奏或句间空档插入 `PlayerLyricInterludeDots`，自动跟随定位到点阵行，手动滚动仍按原规则恢复。句间按正在使用的 KRC/YRC 时间轴计算，逐行时间轴只判断前奏。三个圆点复用播放时间逐个渐亮至纯白，整体呼吸，暂停冻结、跳转重算，系统减少动态效果时保留静态亮度进度。
- `CommonLyric` 的跟唱高亮使用颜色和透明度，当前句使用与其他句相同的行容器缩放和垂直内边距。
- 关闭逐字且只有 KRC/YRC 数据时，AM 使用复制的整句歌词回退，不修改原始字级数据；逐字选择作用于主播放器与桌面；底栏默认跟随，也可独立选择优先逐字或逐行显示。
- 播放背景采用 `src/playerBackground/backgroundConfig.ts` 的 version 2 三模式配置，存于 `LyricSetting.background`；通过 `updateBackgroundSetting` 深合并当前模式参数并即时保存，各模式独立保留偏好。旧 flat `backgroundMode=image` 迁移图片与模糊/亮度，`default` 迁移 AML 动态背景并保留流速/帧率/清晰度；新安装和恢复默认选择 Canvas 封面流光。恢复默认只重置全部背景配置。
- 背景设置使用模式选择器与当前模式的单个手风琴，默认收起，图片库与图片选择也在图片参数手风琴内。图片：模糊0–100默认0、亮度0–100默认100、遮罩0–80默认16；AML 动态：速度0–4默认2、帧率30/60/120默认60、清晰度25/50/75/100%默认75、亮度100、遮罩30；Canvas 流光参考 PM 四光场，速度0.5–2默认1，运动幅度/流光强度/亮度/饱和度0–100默认50，色彩跟随封面/柔和/鲜艳，帧率默认30、清晰度默认75%。动态模式暂停继续动画默认关闭；隐藏、最小化和销毁停帧，减少动画显示静态画面。背景取色为 Canvas 色板职责；文字设置取色仍优先已选图片、其次应用背景，不取歌曲封面。

- 歌词设置内的“底栏歌词”Tab 由 `PlayerBarLyricSettings.vue` 管理，`src/store/playerBarLyric.ts` 统一归一与即时保存到 localStorage `pisa-playerbar-lyric-setting`。可控制显示、暂停保留、歌词模式、字体、10–22px 字号、加粗、不透明度与主题/自定义文字及逐字高亮色；默认启用、暂停显示歌手、模式跟随主播放器、16px、不加粗、完全不透明、颜色跟随主题。PlayerBar 独立选择当前歌词行，逐行模式缺 LRC 时按整句显示逐字源，不更改共享歌词数据；固定 28px 单行高度与省略行为保持。关闭歌词仍显示歌手，设置不影响主播放器或桌面。

## 设置页分组与调整控件

- 设置分组见[设置注册表](../src/settings/registry.ts)。字段型页面使用 `src/components/setting/SettingSection.vue` 分组卡片，标题、说明与操作槽统一管理。关于、公告继续使用内容布局。
- `settingLayout.scss` 由各设置组件在 scoped 样式内引用，统一设置行、文字层级、间距与换行；本地设置分曲库、缓存、下载三组，目录与快捷键绑定保持单列。
- 基本/歌词背景模糊度与亮度共用 `SettingAdjustment.vue`：圆形加减按钮固定 28px，轨道可伸缩，百分比固定 44px；窄内容区整组换行，不压缩按钮。不在组件中添加主题模式分支。

## PC 形态与弹窗壳层

- 收藏爱心状态统一为未收藏 `--text-secondary`、已收藏 `#ff5d6c`，不能继承按钮悬停或正在播放的主题蓝色；列表、队列、推荐、底栏、大播放器和详情/右键入口遵循同一规则，收藏行为保持原逻辑。
- 顶栏搜索由 search-shell 统一承载 200→300px 宽度过渡，输入框与 `search/SearchHistoryPopover.vue` 始终同宽。历史卡片常驻以保留保存/建议逻辑，ResizeObserver 测自然高度（最高500px），展开/收起和内容变化使用300ms高度/透明度过渡，关闭时禁用点击与焦点；保留鼠标进入历史卡片的失焦保护。
- 播放队列搜索区域置于虚拟列表外部的独立收放区，用300ms高度/位移/透明度过渡向下滑出、向上收回，列表沿用ResizeObserver随剩余高度更新，不改变筛选与定位逻辑；减少动态效果时直接切换。

- 搜索历史与播放队列侧栏统一使用 `--surface-solid` 不透明表面，按亮/暗主题分别适配，不混入壁纸或品牌主色；队列文字/图标/搜索采用语义化文字色，禁止硬编码浅色文字及 light 类分支。多选本体及变形装饰层均不绘制外边框，避免出现黑色描边过渡。App 推广分享将版本置于名称下方，服务端描述与文案居中；不显示成功态“当前身份已校验”，失败/过期提示与复制权限限制保留。

- MainLayout 的 right-content 使用纵向 flex，顶栏不收缩，content 通过 flex: 1 / min-height: 0 填满余下高度，禁止继续写死扣减 80px 顶栏高度（实际由 --header-height 决定）。主内容区统一保留顶部和左右内距，底部 padding 为 0，使首页、搜索、歌单与列表滚动视口贴齐播放器上沿；播放器固定 80px 的占位保留，禁止通过让列表被播放器遮挡消除间距。歌单及推荐列表不再追加纯留白的底部 padding，加载/无更多状态、分页和滚动触底行为保留。

- 未特别说明时，操作按钮默认采用“左侧图标 + 文案”，文字按钮保持药丸形态；后续新增或修改按钮必须遵循。本轮已覆盖详情（含接收分享）、通用确认、批量操作及其涉及页面；其他历史页面不在本轮全量翻修。头像、窗口圆形图标按钮、纯图标专用控件、Tab/分段导航保留专用形态；批量操作组按下述悬停展开规则作为明确例外。

- 普通容器、菜单、输入框、普通歌曲封面使用 `--radius-control`（12px），文字操作按钮使用 `--radius-pill`（999px）。Naive UI 在 `naiveThemeAdapter.ts` 统一 common/Menu 与 Button 各尺寸；普通输入框禁止 `round` 覆盖，头像、圆形图标按钮、开关、滑块、唱片、Tab/分段导航、轨道/滚动条、微型状态/来源徽标保留专用形态。
- 一起听、下载歌曲、添加到歌单、定时关闭、均衡器复用 `src/components/common/AppModal.vue`；系统账号登录继续用动态 `$modal.create`，与声明式弹窗共用 `src/utils/appModal.ts` 的 card props/图标标题和 `src/styles/appModal.css` 壳层。不得嵌套第二层 Modal 或丢失动态实例 `destroy/onAfterLeave`（邀请登录后续接依赖）。
- 统一左图标标题、右关闭、24px 横向内距、底部右对齐药丸操作、居中缩放与 Naive 默认遮罩/焦点管理。下载和添加歌单在提交期间禁止遮罩、Esc、右上关闭及取消；业务校验、尺寸与内部表单布局继续由所属组件控制。登录表单保留密码/验证码/注册分段，品牌精简为壳层标题与同步说明。
- 下载弹窗复用 `MusicQualityPicker.vue`，长音质列表限制在视口高度内并独立滚动，外层表单保持可操作。

- 通用弹窗统一复用 `common/AppModal.vue`：图标标题、12px 外壳、标准内距、底部药丸按钮与焦点/遮罩动画；业务通过默认内容、`header`、`footer` 插槽实现自定义 UI，不复制 Teleport/遮罩/关闭按钮。共享 `appModalProps.internalAppear=true`，确保 JS 动态创建且初始 show=true 的确认框同样播放首次居中缩放与遮罩淡入动画，不能只依赖后续 show 切换。可独立设置关闭按钮、遮罩与 ESC，忙碌流程用 `closeDisabled` 禁止交互关闭。
- 通用提示/确认使用 `common/AppDialog.vue`（`options` + 内容/底部插槽）；命令式 `window.$dialog` 由 `utils/appDialog.ts` 和 App 常驻 `AppDialogHost` 统一承载，支持异步操作、返回 false 保留弹窗、destroy 与 onAfterLeave。收藏/图片库旧 `AppConfirmDialog.open()` Promise API 仅作兼容适配；`DialogWrapper` 也只包装共享壳层。分享与退出确认复用同一 AppModal，后续不得新增独立确认框样式。
- 音效 DSP V2 使用共享 AppModal（660px），顶部总开关、A/B 原声比较、预设和实际接入状态；内容按基础 PEQ / 高低通与音色 / 空间声场 / 环境混响 / 输出保护分组，窄窗口频段区域横向滚动、模块纵向滚动，重置与关闭置于标准底部操作区。不得复制弹窗边框、阴影、标题或主题分支。
- 新建歌单也接入 `AppModal`，添加歌单内继续新建时由 Naive 管理嵌套焦点栈；歌单 Select 菜单挂载 body，避免内部滚动区裁切。
- 离散 message/dialog/modal API 的 ConfigProvider 使用 `theme/discreteTheme.ts` 共享响应式配置，由 App setup 的 watchEffect 同步主题/overrides；不得在模块初始化时调用 Pinia Store。Tabs 保留 3px 专用圆角；所有复选框统一圆形（主题适配器 Checkbox borderRadius 为 50%，自定义复选框同样遵循），保留勾选、半选与禁用语义，不继承 common 12px。

- 一起听未入房面板的“自定义房间号/最大人数”并列一行；创建/加入Tab底部均以“创建房间/加入房间、关闭”排序，关闭由 Lobby emit close→Entry showPanel=false，仅收起弹窗，不退出房间、不修改房间状态。

## 公共组件索引

新增或重构组件前，先阅读 [components.md](../components.md)，优先复用通用组件，并遵循设置注册、主题变量与安全 IPC 约束。新增可复用组件时同步更新索引。

## 原生兑换码中心 V1（2026-12-10）

- `/redeem` 由 `redemptionClient` 经受控 IPC 调用现有系统加密接口，renderer 不接触 token/baseURL；校验账号代次，401 单次刷新，防重复提交。成功后刷新用户与配额状态，规则仅展示文本，沿用语义主题变量。
- 配额弹窗、个人资料、发现页及 `open_page?page=redemption` 接入原生页，保留 H5 兼容路径。个人兑换历史经 `redemption:history` IPC 拉取，`RedemptionHistoryModal` 复用 AppModal 与语义主题，按账号代次丢弃迟到响应，切账号关闭；奖励和兑换时间右对齐。

## 2026-12-10 发现页业务对齐

- 签到位于 `Discover.vue` 的签到分段，旧 `/discover/checkin` 重定向到 `/discover?tab=checkin`。动态布局丢弃旧 `checkin_quota`，其余模块按后台显隐与排序。私有签到状态、当月日历和历史按需请求，禁止使用发现页通用缓存保存。
- `electron/system/checkinClient.ts` + `checkin:extra-logs` 接入个人永久次数流水，使用账号 JWT 与设备消息 Token，20 条 offset/limit 分页；余额来自签到状态，独立于签到记录，401 刷新一次，切换身份时拒绝旧请求。签到后更新余额及打开的记录，VIP 奖励刷新账号。
- `firefly_top3` 按动态布局控制，`DiscoverFireflyTop3.vue` 使用独立 `contribution:discover-leaderboard`，复用 V2 贡献榜归一化，游客不传 Token、不请求 V1；旧版公开榜单不支持时降级，中心原强制登录与 404 回退不变。本人信息仅用服务端 `selfSummary`，不推测脱敏值。
- 听歌足迹封面：可选 coverUrl 经 renderer/main 归一化及 track_json/fragment_json 保存上报，旧队列无键兼容；常听榜及洞察最常听歌曲使用安全公开封面或首字占位，统一 KG/WY/KW/C/L 标签。
- `/discover/listening`（`ListeningFootprintView.vue` + `ListeningInsightsPanel.vue`）和发现摘要使用 `listening:insights`，7/30 天趋势按北京时间去重；时段及设备占比为近 90 天，音源分布为累计曲目统计，旧服务端缺少洞察时只展示基础摘要，不以有限曲目样本冒充总体分布。常听曲目用 `listening:tracks` 的音源、排序、offset/limit；采集与上报协议保持不变。
- 足迹独立页面不进入 KeepAlive。发现页离开时清空私有摘要，身份、分页或筛选变更以请求代次拒绝迟到响应。界面复用 AppModal 与语义主题 Token。

## 萤火计划 UI 与原生兑换码 Modal V2（2026-12-11）

- 萤火计划标题移除副文案，侧栏及标题复用 `FireflyMenuIcon.vue`，标题使用 44px 语义背景、24px 图标；动态 SVG 继续经 `SidebarDynamicIcon` 处理。右侧使用 `BatchSegmentedActions` 的常驻文字模式，主操作高亮；栏目使用 `NTabs type="segment" animated` + `NTab`，保留榜单降级与现有业务。
- 兑换入口统一 `useRedemptionDialog`，MainLayout 常驻 `RedemptionCodeModal`；旧 /redeem 导航由守卫消费（冷启动回首页），协议仍支持 open_page?page=redemption。配额弹窗退出动画完成后打开兑换码。
- 主表单仅保留输入、清空/粘贴、提交、说明和记录；独立 AppModal 之间通过 afterLeave 串行切换，保留输入，游客登录后不自动提交。兑换提交锁定关闭与重复动作；账号变化及关闭以代次隔离迟到响应，普通 token 刷新不视为切换账号。兑换成功但权益刷新失败不得报成兑换失败。
- 说明按需加载安全文本；历史保留分页、奖励和时间右对齐。验证：test:redemption、test:firefly-sidebar、test:theme 及 renderer/main 类型检查。

## 发现页原生 FAQ V2（2026-12-11）

- `Discover.vue` 使用「发现 / 签到 / FAQ」三个分段并保存各分段滚动位置。常见问题摘要的「全部」进入 FAQ，带 `sourceFaqId` 的摘要打开对应详情抽屉。
- `DiscoverFaqPanel.vue` 与 `Qa*Drawer.vue` 提供搜索、答案、评论、楼中楼、提问与本人历史。`store/qa.ts` 管理分页、账号状态与动作后的抽屉恢复。
- `electron/ipc/qaIpc.ts` 和 `electron/system/qaClient.ts` 接入系统加密 API，协议见 [FAQ V2](../../server/apidoc/faq/overview.md#原生问答接口)。
