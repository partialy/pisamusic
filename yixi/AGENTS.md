# Pisa Music桌面端维护入口

继承[根规范](../AGENTS.md)。按任务查[跨模块契约](../agents/CROSS_MODULE.md)、[主题规范](agents/THEME.md)和[组件索引](agents/components.md)。源码路径相对 `yixi/`。

## 强制边界

- 账号、搜索、歌单及歌曲界面的平台显示复用 [客户端音源标签](../agents/CROSS_MODULE.md#客户端音源标签)。
- 文件、数据库、凭据与签名由 main 管理。renderer 只经声明过的 preload IPC 访问，新增能力同步维护调用类型、注册和权限。
- 系统 V2 与网关加签由 `pm_crypto_desktop.node` 执行。Bootstrap 网关签名配置由 main 使用系统安全存储保护后写入缓存，向 renderer 返回配置时剥离该字段。
- **IPC 跨 `contextBridge` 去代理（强制）**：Electron `contextBridge` 会在进入 `preload` 之前执行 HTML Structured Clone，`preload` 侧 `cloneIpcPayload` 以及浅层 `toRaw()` / 浅拷贝 `{ ...obj }` 均无法防止嵌套 Vue 3 响应式 `Proxy` 触发 `DataCloneError`。renderer 业务代码调用 IPC 统一使用 `@/utils/electron` 导出的 `electronAPI`（已自动深度去代理并保留二进制与顶层回调），禁止随意新增裸 `window.electronAPI.*` 调用；若确需直调 `window.electronAPI` 或其他 `contextBridge` 桥，传入对象/数组前必须通过 `cloneForIpc()` 深度去代理或构造显式纯 DTO，严禁直接传入 `ref` / `reactive` / Pinia 状态或浅层 `toRaw()`。
- 使用现有账号、启动、媒体和下载服务。启动支持本地模式，受保护资源先校验权限，异步结果按身份和代次消费。
- KLAUTO 实时鉴权与普通权限刷新共享请求。仅当前账号代次的实时拒绝可清理自动领取凭据。侧栏刷新按当前账号拉取，账号切换时失效旧启动侧栏快照。
- 「本地歌曲」统一承载导入歌曲与已完成下载，在线曲目优先播放经过主进程校验的本机文件，本地歌曲按有效 `pm-info` 或可信完成记录接入原曲评论、下载与分享。见[本地曲库](agents/LIBRARY.md#本地曲库与下载页规则补充)及[播放规则](agents/PLAYBACK.md#在线歌曲优先使用本机文件)。
- 普通模式取链失败按实际失败曲目自动跳过，内存计数允许连续 3 次跳过、第 4 次失败暂停，取链成功清零；特殊播放场景与队列边界见[播放规则](agents/PLAYBACK.md)。
- 听歌识曲复用[双源识曲调度](../server/apidoc/audio/match.md#调度与上游细节)。`src/components/recognition/SongRecognitionModal.vue` 管理会话和独立音源重试，`src/utils/audioMatchRecorder.ts` 最多缓存 15 秒音频，`electron/ipc/audioMatchIpc.ts` 服从客户端请求时限。
- 文件操作校验归属，移动和删除使用受管路径及确认流程。开发与打包的数据目录隔离。
- 用户图片按根规范处理。IM 默认压缩并有原图选项，原图同样受附件限制。凭证、实传字节和元数据以预处理结果为准。
- 界面复用现有组件和语义变量。视觉及交互改动检查实际 Electron 窗口。
- 自动更新由主进程上报本机版本，使用实际更新包对应版本的强更结果。见[更新规则](agents/SYSTEM.md)。

## 构建与验证

- 从根目录执行 `pnpm --dir yixi dev`、`pnpm --dir yixi build`。`build:t` 包含类型检查，Windows 打包用 `build:win` 和 `verify:asar`。
- 原生模块构建优先读取 `yixi/.env` 的发布密钥，缺项时读取进程环境，两处均缺失时中止构建。配置和验证见[桌面端打包](agents/ENGINEERING.md#常用命令)。
- 专项见 [package.json](package.json)。Vitest 配置集中在 `tests/vitest/`，新增专项沿用该目录，测试源码随对应业务模块维护。同步、IM、公共缓存分别用 `test:sync`、`test:im`、`test:request-cache`。

## 按任务阅读

- [界面、主题与导航](agents/UI.md)
- [曲库、下载与账号同步](agents/LIBRARY.md)，含三方账号歌单导入与分享链接解析
- [播放、歌词与实时联动](agents/PLAYBACK.md)
- [启动、网络与账号](agents/SYSTEM.md)
- [工程结构与发布说明](agents/ENGINEERING.md)
