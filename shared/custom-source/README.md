# 自定义音源 V1 共享协议

- 仅 LX musicUrl，平台映射与路由枚举见 protocol-manifest.json。
- lx-preload.js 返回仅宿主持有的 dispatch；必须在隔离引擎内加载，禁止在宿主进程直接 eval 用户脚本。
- 目前仅公共事件适配器及测试样本；HTTP、工具、Timer、执行中断、权限授权及平台完整字段待接入。
- 官方协议：https://lxmusic.toside.cn/desktop/custom-source

## 当前管理接口（非 UI）
- 手机端：customsource/CustomSourceManager.kt；桌面端：electron/customSource/manager.ts。
- snapshot / configure / setEnabled / reorder / delete / readCode。
- preview(script, updateId?)：仅解析元数据，返回一次性 token；confirmImport(token) 调用注入的隔离验证器，验证后原子提交；cancel(token) 取消。
- previewRollback(id)：回滚候选同样必须重新验证并确认。
- 管理器当前没有产品级实例化、IPC、文件选择、URL 下载或 ViewModel 绑定；调用方不得绕过隔离验证。
- 桌面专项：pnpm --dir yixi test:custom-source；手机专项：在 pm 执行 gradlew.bat testDebugUnitTest --tests cn.partialy.pm.customsource.CustomSourceCoreTest。
- 现有播放与下载业务保持不变。未完成：Native Runtime、独立进程、网络/工具 Bridge、运行调度与授权闭环、日志、打包、UI。
