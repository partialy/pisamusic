# 工程结构与发布说明

入口见[模块规范](../AGENTS.md)。源码路径沿用模块相对路径或显式仓库路径。

## 当前补充规则

- 顶栏刷新按钮只允许由 `MainLayout` 重建当前子路由内容，不得调用 `window.location.reload()` 或 Electron 窗口重载；刷新过程中必须保留 App 级 PlayerBar、播放状态和一起听连接。
- `electron/music/` 封装 KG / WY / KW（含 W 旧源与 WN 新源）及 7 个试运行音源的歌曲搜索、搜索建议、播放地址解析、歌词获取，以及主页推荐、KG/WY 歌单搜索、列表、详情、歌曲列表、动态封面等基础接口，renderer 通过 `music:*` IPC 调用；验签、运行端点和后续加密逻辑保留在 main 侧。
- 顶栏搜索联想经 `music:search-suggest` 固定使用酷狗，默认由 main 请求官方匿名接口，应急代理走旧 `/search/suggest`。顶栏按请求代次丢弃旧结果，空输入或请求失败时可继续使用搜索历史。
- 顶栏搜索历史卡片和搜索结果页共用 `useSearchOrigins.ts` 的音源选项与标签。两个入口通过路由 `tab`、`type` 同步，按类别及运行时能力过滤可选音源。用户主动切换时保存 SQLite `basic-setting.defaultSearchOrigin`，结果页从顶部重新搜索当前关键词。选中项和下拉列表仅显示音源标签，千千使用 `QIAN`。
- `music:playlist-tracks` 兼容 `page/pageSize` 与 `offset`，详情页按[页长计算](../src/utils/playlistTracks.ts)取固定的动态批大小。
- renderer 侧 `src/utils/api/musicAPI.ts` 是音乐搜索、取链、歌词获取、歌单基础接口和动态封面的过渡入口，旧 `directAPI` / `proxyAPI` 仅用于尚未迁移的登录、账号等模块或失败兜底。
- WY 歌词获取统一只调用 `/lyric/new`，该接口响应中的 `yrc.lyric`、`lrc.lyric` 与 `tlyric`/`romalrc`/`ytlrc`/`yromalrc` 分别作为逐字/普通原文与翻译/音译来源；不要再为同一首歌额外请求 `/lyric`。
- 歌词翻译与音译共用主歌词下方槽位（互斥展示 `translation` / `romanization` / `off`，缺失所选项时自动回退到可用项）：KG 从 KRC 头部 `[language:<base64>]` 解码 `type === 1`（翻译）与 `type === 0`（音译）并按原始计时行同步，WY 通过时间戳（50ms 精确优先 + 800ms 回退）对齐；主播放器全样式（`AMLyric`、`default` 及 6 款特效样式）与桌面歌词全样式（`default` 及 7 款特效样式）均已适配（副歌词字号比主词小 `1px`、宽松间距；主播放器 7 款自研样式当前行副歌词通过 `PlayerSecondaryLyricLine.vue` + `secondaryLyricEffects.ts` 接入与 `pm/` 对齐的 Canvas2D 逐风格推进动效：默认 V2 软边遮罩、打字机弹出与光标、水墨三色羽化、弹跳、聚光灯、霓虹流光软边与海浪余弦起伏，不叠加底部丝带），播放页右侧与桌面歌词悬浮窗顶部控制栏均提供药丸/圆形快捷切换按钮；底栏 `PlayerBar` 保持仅显示主词。
- Naive UI `2.42.0` 中 `n-tabs` 仅作分段切换且无面板内容时，必须使用 `<n-tab>` 插槽文本，禁止使用自闭合 `<n-tab-pane tab="..." />`（会触发 `normalizeSlots(undefined)` 导致标签文字消失）。
- 2026-12-27：旧版 `electron/faultReport/`、`FaultReportSection.vue`、`fault-report:*` 与 `debug:network-errors:*`（Debug 网络错误记录）已彻底下线并收口至诊断日志中心（`electron/clientLogs/` + `ClientLogSection.vue`）；`pisamusic.db` 保留旧表结构以兼容历史库迁移与一键全量清理。
- “高级设置”在开发和打包环境均展示诊断日志中心与音频分析实验室；Cookie 调试仅未打包开发环境展示。诊断日志中心对齐手机端门禁：仅开发环境（`import.meta.env.DEV && isDev` 且主进程 `!app.isPackaged`）允许查看诊断记录明细、详情弹窗、本地 `.log` 文件视图及打开目录/导出；发行版只展示统计信息、自动上报状态、手动上报与全量清理，主进程 `client-logs:list/detail/trace/upload-trace/export` 与 `logs:list/recent/export/open-dir` 在 `app.isPackaged` 时直接拒绝。

## 用户错误提示

- Electron 调用失败时，普通界面通过 `src/utils/userErrorMessage.ts` 读取业务消息并移除 IPC 方法名及异常前缀。无可展示消息时统一提示「发生未知错误，请前往设置-高级设置上报！」，调试日志和故障记录保留原始错误。
- PisaMusic 邮箱验证码限流沿用服务端等待时间。酷狗短信发送按上游 `status` 确认发送成功，HTTP 或业务失败显示响应中的错误文案，发送失败不启动成功倒计时。

## 项目定位

- `yixi/` 是 PisaMusic 当前 PC 桌面端 App 的主开发目录，旧 `pm-electron/` 不再继续作为桌面端实现目标。
- 项目源自早期一夕音乐代码，目前目标是整理结构、接入外层 `server/`、补齐 SQLite 本地数据、验签、加密和后端配置能力。
- 产品形态优先 Windows，后续兼容 macOS / Linux；打包使用 electron-builder。
- UI 可以保留已有设计资产和交互思路，但代码需要逐步工程化、模块化，避免把旧逻辑继续堆在单个大文件里。

## 技术栈

- 框架：Electron + Vue 3 + TypeScript + electron-vite。
- UI：Naive UI、Vue 组件、Pinia 状态管理；Tailwind CSS 已接入但关闭 preflight，并使用 `tw-` 前缀避免影响旧样式。
- 播放：howler 放在 renderer 播放层封装。
- 数据：SQLite 由 main 进程统一管理，renderer 通过 preload 暴露的安全 IPC 调用。
- 构建：electron-builder，优先保障 Windows 构建。

## 架构规则

- 大播放器下载右侧的评论入口打开 `SongCommentsDrawer.vue`。抽屉从左进入，共享播放器背景，使用带阴影的浅色文字并裁掉透过吸顶栏的滚动正文，保留右侧歌词和封面，打开期间保持鼠标及控制区可见，关闭后恢复 3 秒闲置隐藏。歌曲快照保持到本次抽屉关闭。渲染进程经 `music:comments` / `music:kg-comment-id` 获取裁剪后的评论与楼层，签名由主进程处理。KG 保留默认顺序，WY 提供推荐、最热及最新。搜索和歌单保留 `kgMixSongId`，旧歌曲只按精确 Hash 补齐。

- main 负责系统能力、SQLite、服务端配置拉取、验签、加密、音源请求、托盘、窗口管理。
- preload 只暴露稳定、最小化的 typed API，不暴露 Node、Electron 原始对象或内部密钥。
- renderer 跨 `contextBridge` 调用 IPC 必须统一经 `src/utils/electron.ts` 导出的 `electronAPI`（懒解析动态 Proxy，自动对所有非顶层函数入参执行 `cloneForIpc()`）。因 `contextIsolation: true` 下 `window.electronAPI` 被冻结不可覆写，裸调 `window.electronAPI.*` 会绕过统一防线，且 `contextBridge` 在进入 preload 函数体前即执行 Structured Clone，导致 preload 内的 `cloneIpcPayload` 无法拦截 Vue 3 `Proxy` 抛出的 `DataCloneError`。`cloneForIpc()` 必须使用递归 `isRef` + `toRaw` + `WeakMap` 循环引用保护重建普通对象/数组/`Map`/`Set`，禁止一刀切使用 `JSON.parse(JSON.stringify())`，以免破坏 `ArrayBuffer`、`Uint8Array` / `Float32Array`、`Blob` / `File`、`Error`、`Date`、`RegExp` 及顶层回调监听。同时该 Proxy 同步/异步拦截 `DataCloneError`（`An object could not be cloned`），通过 `src/utils/ipcCloneDiagnostics.ts` 自动记录触发方法名 `ipcMethod`、剔除 Proxy 内部帧后的业务调用栈及不可克隆参数路径与类型（不落参数值），上报主进程后原样重抛。
- 统一程序日志与错误捕获：主进程 `electron/utils/logger.ts` 收口为 `electron/clientLogs/appLog.ts` 的薄门面，禁止在主进程散落裸 `console.error` / `console.warn`。`setupAppIpc()` 最早期调用 `installIpcErrorGuard()` 包装 `ipcMain.handle`，在 Electron 跨 IPC 剥离堆栈前于主进程留存完整堆栈并自动分级（业务校验/登录/网络/配额等可预期错误记 `WARN` → `system`/`main_ipc_warn`，代码/SQLite/克隆等异常记 `ERROR` → `crash`/`main_ipc_error`）。主窗口经 `src/utils/globalErrorCapture.ts` 统一挂载 `app.config.errorHandler`、`window.error`、`unhandledrejection`，桌面歌词窗（`web/lyric-window.ts` + `electron/desktopLyric/preload.ts`）同步挂载全局错误与 Promise 拒绝监听，均经单向 `ipcRenderer.send("app:log-error")`（兼容 `handle`）传输纯 JSON 载荷，防止日志上报自身引发二次拒绝；正式打包版保持关闭 sourcemap。
- renderer 负责 UI、交互状态和播放控制，不直接读取真实 baseURL、密钥、文件系统或数据库。
- shared 类型应抽离到明确目录，IPC 入参和返回值必须有统一类型。
- 旧代码里从 IPC 获取 baseURL、读取本地 `data/electronConfig.json` 或在 renderer 硬编码网关地址的逻辑，必须迁移为 main 侧读取 `serviceDiscovery` 快照；不得在调用方重新硬编码业务域名。
- 配置、公告、反馈复用外层 `server/` 接口；第 0 层发现文档按 `环境覆盖或开发模式优先，正式包按有效缓存和远程发现策略解析` 解析，SQLite 仅在 main-only `service_discovery_cache` 独立表缓存发现文档，不得使用 renderer 可访问的通用 settings key，也不把 bootstrap/runtime 作为持久化替代。
- system 能力通过最小化 `system:*` IPC 暴露，包括 bootstrap、runtime endpoints、公告、反馈；不得重新新增 renderer 可见的 baseURL 获取接口。
- 服务端加密、网关验签只允许在 main 侧封装，renderer 不直接持有 `gatewaySign.secret` 或 AES 派生逻辑。
- main 侧音源请求统一使用 `requestSignedGateway()`，它会从外层 `server` 每次拉取的 bootstrap 中读取 `gatewaySign`，并按 Android 端一致规则添加 请求头 `res-dec: 1`（不放入 URL query）、`t`、`n`、`s` 签名信息。
- renderer 启动后通过 `src/store/runtimeConfig.ts` 拉取 bootstrap/runtime endpoints，并统一应用到现有 `directAPI` / `proxyAPI` 实例；不要在页面里散落硬编码音源 URL。

## 数据规则

- SQLite 保存用户设置、主题设置、搜索历史、播放历史、队列快照等本地数据。
- 关键业务数据不要继续使用 localStorage 作为唯一持久化来源；迁移时可保留兼容读取，但写入目标应转向 SQLite。
- renderer 侧通用历史/队列读写统一经过 `src/store/library.ts`；本地扫描曲库读写统一经过 `src/store/localLibrary.ts` 和 `library:local:*` IPC。
- 搜索历史、播放历史、队列快照已经接入 SQLite；新增同类数据不要再新增散落的 localStorage key。
- 数据库、日志、运行目录、打包产物不纳入 Git。
- Electron 运行数据统一写入 `app.getPath("userData")/data`，不要依赖源码目录下被忽略的 `yixi/data/`。
- 迁移脚本必须幂等，重复启动不能重复建表或重复写入默认数据。

## 代码整理规则

- 新增或重构代码优先按 `main / preload / renderer / shared` 边界拆分。
- 大型 Vue 组件要拆成页面、业务组件、基础组件和 hooks / store，不继续扩大单文件。
- 新增 Tailwind 样式类时使用 `tw-` 前缀，例如 `tw-flex`、`tw-gap-2`；不要改回无前缀或开启 preflight，避免冲突 Naive UI 和旧全局样式。
- 旧的无用代码、调试接口、废弃 API 和硬编码配置要在确认无依赖后清理。
- 涉及后端请求、加密、验签、音源解析的逻辑要集中封装，避免散落在组件里。
- 修改项目框架、持久化方案、IPC 契约或服务端契约时，必须同步更新本文件。

## 常用命令

- 依赖管理与锁文件：`yixi/` 统一使用 `pnpm` 管理依赖并维护唯一锁文件 `yixi/pnpm-lock.yaml`，禁止提交或保留 `yixi/package-lock.json`；`yixi/.npmrc` 固定配置 `node-linker=hoisted`，`yixi/package.json` 通过 `pnpm.onlyBuiltDependencies` 放行 `electron` / `esbuild` / `electron-winstaller` 安装脚本，确保 `electron-builder` 完整收集所有传递依赖。
- 安装依赖：`pnpm --dir yixi install`
- 开发：`pnpm --dir yixi dev`
- 构建：`pnpm --dir yixi build`
- 类型检查加构建：`pnpm --dir yixi build:t`
- 专项测试：优先执行 `pnpm --dir yixi test:<专项>`；直接调用 Vitest 时使用 `pnpm --dir yixi exec vitest run --config tests/vitest/vitest.<专项>.config.ts`，配置中的测试匹配路径仍相对 `yixi/`。
- Windows 打包：`pnpm --dir yixi build:win`（打包后自动运行 `pnpm --dir yixi verify:asar`，即 `scripts/verify-asar-deps.mjs`，校验 `app.asar` 主进程与 preload 外部及传递依赖闭环）
- `build:native` 在调用 Cargo 前从 `yixi/.env` 读取 `YIXI_ENC_V2_PEPPER_HEX`，空值或缺项时读取同名系统环境变量。密钥必须是 64 位十六进制字符串，缺失或格式无效会中止构建。可选的 `YIXI_ENC_V2_APP_ID` 沿用同一优先顺序。
- Windows 应用图标固定使用 `yixi/public/icon.ico`，同步自 `data/images/pisamusic-icon-light/pisamusic-icon-light.ico`（该目录提供 16～1024 全套 PNG / WebP / ICO；`data/` 被根 `.gitignore` 忽略，属本地设计资产，交付副本必须落在 `yixi/public/`）。由 `electron-builder.config.js` 的 `win.icon` 显式指定；electron-builder 对 `.ico` 源直接采用、不再做 PNG→ICO 转换（`yixi/build/` 被根 `.gitignore` 的 `**/build/` 忽略，图标资源不要放该目录）。图标 PNG（`public/pisamusic_icon_1024.png` 等）只用于窗口与渲染层，**不得携带异常 `pHYs` / `iCCP` / `eXIf` 元数据**：2026-11-29 的 v3.0.0 因源 PNG 的 `pHYs x=0` 被转换工具写进 ICO 全部 7 个尺寸条目，Windows `ExtractIconEx` / `CreateIconFromResourceEx` 无法解码，安装包与应用显示通用空白图标。更换图标时保证 ICO 包含 16/24/32/48/64/128/256 全套尺寸且逐尺寸验证可加载；已打好的安装包图标资源无法追溯修复，必须重新打包。

## 开发环境与打包环境数据隔离补充

- 未打包的开发模式（`pnpm dev`，`!app.isPackaged`）由 `electron/core/appPaths.ts` 在主进程启动最早期自动将 `userData` 路径重定向至 `${appData}/PisaMusic-Dev`，并将 `appName` 设为 `PisaMusic-Dev`。
- 打包正式版继续使用默认 `%APPDATA%/PisaMusic`（或 macOS/Linux 对应路径）。
- 隔离内容包括：SQLite 数据库（`pisamusic.db`、`media-cache-index.db`）、KG/WY 登录 Cookie 文件（`kugou_cookie_user.json`、`wy_cookie_user.json`）、Token Session、本地歌单与日志；确保开发调试不会影响或覆盖打包软件中的登录态。

## 封面 URL 与尺寸规则补充

- main/renderer 共用 `src/utils/songCoverUrl.ts` 纯规则；KG 持久化保留原始 `{size}` 模板，旧 KG CDN 固定尺寸路径仅在请求时兼容，不批量改写历史数据。未知域名 URL 保持原样。
- 请求尺寸统一使用实际像素：歌曲行、队列、底栏 240；卡片与弹窗 480；详情 720；大播放器和下载优先 1024。WY 通过 query `param=<size>y<size>` 设置，保留其他参数；旧 `coverSize` 仅作兼容读取，不新增协议。
- 大播放器与下载使用 1024→720→480→240 候选降档并去重；本地内嵌封面和默认资源保留原链路。下载封面有独立超时，nativeImage 解码校验后统一 PNG，封面失败不阻断音频。

## 用户图片上传统一预处理（强制）

- 遵守根规范「客户端用户图片上传」。IM 图片遵循独立附件策略。其余用户图片上传复用 Electron main 的 `electron/images/imageCompression.ts`：`readImageSource`、`compressImage`、`imagePolicies`，renderer 通过受控 IPC 交付有界字节，不传磁盘路径或凭证。不得以 nativeImage、Canvas 或直接 readFile/arrayBuffer 另行绕过上传前统一压缩。
- Sharp/libvips 异步解码并校验实际格式与尺寸、EXIF autoOrient、等比缩小、重新编码去元数据，质量 90/82/74/65/55 后逐步降尺寸。头像 1024px/300KiB、投稿 1024px/500KiB、反馈 1920px/1MiB 且服从后台更小限制，输出 WebP；歌单受管副本 1024px/500KiB JPEG；背景 2048px/1.5MiB WebP（保留 GIF 动画）。BMP 投稿通过有界 BMP 解码后统一重编码。原图最大 32MiB/16384px 单边/3200 万像素，动画按全部帧像素总量校验。
- 所有图片先完成压缩才申请上传凭证；上传字节、文件名、MIME 和长度保持一致，压缩失败不申请凭证、不原图回退。账号变化后放弃旧结果；已压缩的受管歌单副本重试仍复用原副本。音频/歌词流式上传不改变。
- `pnpm test:image-compression` 验证编码、方向、尺寸、体积、动画及投稿凭证声明与字节一致性；`electron-builder.config.js` 将 Sharp/@img 原生依赖解包至 asar.unpacked，新增平台需验证原生加载及打包产物。

## 三方会员判断（2026-12-15）
- KG/WY 个人账号通过会员详情接口确认有效期，QQ 以登录态及明确会员标记为依据；缺字段、网络故障或矛盾返回 null（会员待确认），不再依据 vipType 判定。KG/KL 网关会员检测 `/user/vip/detail` 的实际 HTTP 502（或明确业务错误 20017）判定凭证失效，其他接口 502 或未收到响应不套用该规则。KLAUTO 使用独立概念权益，领取前后查询失败不得视为空权益或以旧记录替代新结果。
