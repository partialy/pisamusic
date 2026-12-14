# 自定义音源 V1 共享协议

- 仅 LX musicUrl，平台映射与路由枚举见 protocol-manifest.json。
- lx-preload.js 由隔离引擎执行，宿主保留 dispatch/deliver 引用；禁止在业务进程直接 eval 用户脚本。
- 已实现 inited/request/updateAlert 基础事件、HTTP 回调及取消协议；完整 Crypto、Buffer、Zlib、Timer、平台 musicInfo 待适配。
- 官方协议：https://lxmusic.toside.cn/desktop/custom-source

## 当前管理接口（非 UI）
- 手机端：customsource/CustomSourceManager.kt；桌面端：electron/customSource/manager.ts。
- snapshot / configure / setEnabled / reorder / delete / readCode。
- preview(script, updateId?)、previewFile(可信宿主输入流/文件路径)、previewUrl(HTTPS URL)、checkUpdate(id)、previewRollback(id)：返回候选预览与一次性 token，不执行脚本。
- confirmImport(token) 交给注入的隔离验证器，验证后原子提交；cancel(token) 取消。更新保留 ID、排序及启用状态。
- 本地及远程脚本严格 UTF-8、5 MiB 上限。网络使用独立客户端，拒绝私网及危险重定向。管理接口尚未绑定产品级实例、IPC、系统文件选择器或 ViewModel。

## 运行与调度
- 桌面端 workerManager.ts / worker.ts：开发环境独立子进程，一次一 Runtime，最多 3 个运行任务；取消/超时终止。默认关闭脚本网络，显式注入 HTTP Bridge 才可用。
- 双端安全网络原语：不附带业务凭据、DNS 全答案检查、重定向检查、响应上限；桌面端 LX HTTP 回调已通过注入测试响应验证。实际公网音源与媒体连接仍待验收。
- 双端 ResourceProviderRouter：授权门、串行候选执行、总预算、终止错误与过时响应保护。未绑定现有播放链路，不得当作授权凭据或直接播放外部 URL。
- 手机端 QuickJS Native、隔离 Service、运行 Bridge 绑定待实现；桌面端正式包 Worker/WASM、Runtime 池/熔断、工具 Bridge 待完善。
- 两端均待完整 musicInfo 适配、产品级管理绑定、媒体传输安全、API Key/权限闭环、日志与 UI（用户负责）；V1.1 下载不在当前范围。

## 验证
- 桌面：pnpm --dir yixi test:custom-source（13 项通过），专项 TypeScript 类型检查通过。
- 手机：CustomSourceCoreTest、CustomSourceRoutingNetworkTest（Kotlin 独立编译与 JUnit 3 项通过）；上轮 Gradle 专项通过，本轮未重跑完整 APK/真机测试。
