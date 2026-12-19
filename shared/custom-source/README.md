# 自定义音源 V1 共享协议

- LX musicUrl、平台映射、路由枚举见 protocol-manifest.json。
- lx-preload.js 仅由隔离 Runtime 执行，主端保留 dispatch/deliver 引用；禁止主进程、Renderer 或业务进程直接 eval 用户脚本。
- 基础 LX 事件、HTTP 回调、取消、Crypto、Buffer、Zlib、Timer 已实现；updateAlert 产品提示、完整脚本兼容仍需验收。
- KG/WY/QQ/KW/MG musicInfo 转换已实现，共享 fixtures/music-info-cases.json 双端验证；要求真实 ID 和音质事实，缺失拒绝，不猜测。新增 KG/WY/QQ/KW 逐首元数据适配，MG 逐首音质待补全；已接入主业务播放链，实际音源待验收。
- 官方协议：https://lxmusic.toside.cn/desktop/custom-source

## 管理接口（UI 对接）
- PM：Hilt 注入 CustomSourceManager 单例，registry 为只读 StateFlow<CustomSourceRegistry>；snapshot() 可取快照。实例和隔离验证器由 CustomSourceModule 提供，无需 UI 创建 Runtime。同步磁盘操作放 IO dispatcher；test(id) 仅初始化测试并返回能力，不代表真实播放成功。
- Yixi：window.electronAPI.customSource*，主窗口受限 IPC；见 electron/customSource/manager.ts、IPC 类型声明及 preload。保留现有 API，不让 Renderer 直接访问脚本 Runtime。
- 双端支持 snapshot / configure / setEnabled / reorder / delete / readCode。
- preview(script, updateId?)、previewFile（可信选择器输入流/文件）、previewUrl（HTTPS）、checkUpdate(id)、previewRollback(id) 仅预览，返回一次性 token；confirmImport(token) 经隔离初始化验证后提交，cancel(token) 放弃；更新保留 ID、排序和启用状态。
- 本地/远程脚本严格 UTF-8、5 MiB 上限；独立 HTTP 客户端检查公网地址与重定向，不携带业务凭据。

## Runtime、安全与播放边界
- PM：QuickJS Native 1.1.3、非导出 isolatedProcess Service、每次执行绑定独立实例、只读共享内存传输脚本/HTTP 数据；脚本网络由主端安全代理处理。单 Runtime + 最多 4 个排队任务，按版本熔断；退出、超时和版本失效取消。新增设备测试，未运行真机。
- Yixi：QuickJS-WASM、独立子进程、有界队列、最多 3 个运行任务、超时/取消和按版本熔断，音源失效时取消旧任务。
- 双端 HTTP Bridge 拦截私网、校验全部 DNS 结果及重定向、限制响应；新增独立媒体字节传输原语，实际播放器及下载已接入。
- 双端 ResourceProviderRouter 与本地 resolver 区分 LOCAL_EXEMPT / local_exempt 和 BUILTIN_MANAGED / builtin_managed。本地自定义播放、下载不申请或扣减 Server 代理配额；仅明确的代理配额不足可继续尝试已允许的本地候选。全局资源访问权限仍有效。
- 运行诊断沿用现有 system 日志分类，事件 custom_source_operation；只记录固定事件/结果、耗时、版本指纹前缀等白名单字段，PM 捕获账号作用域，不记录脚本、原始错误、凭据或 URL。独立日志分类及 UI 不在本轮范围。

## 验证状态
- PM：Kotlin 模块专项编译（Android 37.2 API stubs）、QuickJS 1.1.3 Windows JVM/JNI JUnit 22/22。不是 Android 真机验收；完整 APK 构建前轮受 JVM 原生内存不足阻塞。
- Yixi：test:custom-source 29/29，专项 TypeScript 检查通过。安装包 Worker/WASM、真实公网音源仍待验收。
- 待完成：MG 逐首音质证据（当前 SDK 仅有平台音质目录）、自定义物理缓存、真实媒体流与 Server 实际计次联调、Android 隔离进程真机回归、桌面安装包验收；UI 并行独立实现，下载已接入主业务入口。

## 双端 UI 合入
- UI 分支 ddb688ec 已合入逻辑分支（d77fd1af）；PM Gateway 使用 Hilt 单例及隔离测试，StateFlow 同步；Yixi 保留 IPC 并拒绝旧 revision 回包。实际播放已接入，待验收。

## 计次与独立下载策略
- 用户确认：自定义音源播放、下载不计次，仅 Server 代理取链按既有成功规则计次。内置路由自行处理实际计次，不一概视为收费。
- downloadMode 独立于 playbackMode，旧注册表默认 builtin；UI 与下载任务入口已接通，禁止直接将本地 URL 塞入已预检的 Server 批次。
- 自定义媒体传输禁用业务请求头、Cookie 和代理，校验公网 DNS、重定向、Range、长度与响应类型。实际媒体消费者已调用独立传输，不能仅校验 URL 后交给普通客户端。

## 主业务路由（9ff50754）
- 播放/下载独立四模式，按 Provider 顺序串行取链；混合批次延迟到 worker 逐首预检，仅 Server 候选申请代理配额。10 首中本地成功 6 首、Server 成功 4 首的模拟用例验证仅 4 次 Server 分支调用；尚未实测 Server 数据库扣减。明确配额不足或无资源可回退，不确定失败、权限拒绝和取消不盲目回退。
- 自定义资源使用独立逻辑播放 URI、受控流读取和 custom: 资源身份；不落物理缓存，下载恢复从零开始（不实现断点续传）并锁定原脚本版本，不与内置资源拼接。现有内置缓存及跨源匹配策略保留。
- PM：业务 Kotlin 独立编译及 JVM/JNI 测试；Android Activity/HeaderAdapter 完整生成绑定与 APK 尚未验收（此前全量构建 JVM 堆不足）。Yixi：专项与 Vue 类型检查；完整 node 类型检查仍有其他模块既有错误。

## 兼容性回归（e421a831）
- KG 拒绝全零 Hash，不把占位 Hash 当作可用音质；PM 在 dispatch 前校验已声明能力，LX console 缺失时提供隔离空实现；不输出脚本日志。
- Yixi 切歌/清除句柄主动取消旧媒体请求，下载失败路径关闭本地媒体流；内置优先仅对明确无资源或代理配额错误回退，不把通用 502、超时及不确定错误当作无资源。
- MG 当前 SDK 的 song/quality 是平台级目录，非逐首可用音质；暂不伪造数据，混合模式保留内置回退。真实第三方 LX 脚本、实际 Server 数据库计次和 Android 安装验收未完成。
- 最新生产构建：Electron main 与 preload 成功；renderer 在限制 768 MiB 的 Node 堆内存下 OOM（exit 134），完整生产构建未通过。未重复构建，避免挤占其他工作树内存。
