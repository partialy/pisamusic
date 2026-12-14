# 自定义音源 V1 共享协议

- 仅 LX musicUrl，平台映射与路由枚举见 protocol-manifest.json。
- lx-preload.js 由隔离引擎执行，宿主保留 dispatch/deliver 引用；禁止在业务进程直接 eval 用户脚本。
- 已实现 inited/request/updateAlert 基础事件、HTTP 回调及取消协议；双端 Crypto、Buffer、Zlib、Timer 基础桥接已实现；完整协议兼容和平台 musicInfo 待适配。
- 官方协议：https://lxmusic.toside.cn/desktop/custom-source

## 当前管理接口（非 UI）
- 手机端：customsource/CustomSourceManager.kt；桌面端：electron/customSource/manager.ts。
- snapshot / configure / setEnabled / reorder / delete / readCode。
- preview(script, updateId?)、previewFile(可信宿主输入流/文件路径)、previewUrl(HTTPS URL)、checkUpdate(id)、previewRollback(id)：返回候选预览与一次性 token，不执行脚本。
- confirmImport(token) 交给注入的隔离验证器，验证后原子提交；cancel(token) 取消。更新保留 ID、排序及启用状态。
- 本地及远程脚本严格 UTF-8、5 MiB 上限。网络使用独立客户端，拒绝私网及危险重定向。桌面端已接入主窗口受限 IPC、系统文件选择与导出；手机端产品级实例与 ViewModel 待绑定。

## 运行与调度
- 桌面端 workerManager.ts / worker.ts：开发环境独立子进程，一次一 Runtime，最多 3 个运行任务；取消/超时终止。默认关闭脚本网络，显式注入 HTTP Bridge 才可用。
- 双端安全网络原语：不附带业务凭据、DNS 全答案检查、重定向检查、响应上限；桌面端 LX HTTP 回调已通过注入测试响应验证。实际公网音源与媒体连接仍待验收。
- 双端 ResourceProviderRouter：授权门、串行候选执行、总预算、终止错误与过时响应保护。未绑定现有播放链路，不得当作授权凭据或直接播放外部 URL。
- 手机端 QuickJS Native 及基础工具/HTTP/Timer 桥接已编码，隔离 Service、产品级绑定和真机验收待完成。桌面端新增有界队列、按版本熔断、管理 IPC 和构建 Worker 入口；正式安装包仍待验收。
- 两端均待完整 musicInfo 适配、播放入口、媒体传输安全、API Key/权限闭环、日志与 UI（用户负责）；V1.1 下载不在当前范围。

## 验证
- 桌面：pnpm --dir yixi test:custom-source（17 项通过），专项 TypeScript 类型检查通过。
- 手机：CustomSourceCoreTest、CustomSourceRoutingNetworkTest（Kotlin 独立编译与 JUnit 3 项通过）；新增 Native JNI 真实执行测试（1.0.13 JVM 验证 7 项通过）；现已切换 1.1.3、compileSdk 37.2 / AGP 9.4.0 / Gradle 9.6.0，AAR 检查通过，最新完整 APK/真机验收未完成。
