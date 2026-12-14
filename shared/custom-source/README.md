# 自定义音源 V1 共享协议

- 仅 LX musicUrl，平台映射与路由枚举见 protocol-manifest.json。
- lx-preload.js 返回仅宿主持有的 dispatch；必须在隔离引擎内加载，禁止在宿主进程直接 eval 用户脚本。
- 目前仅公共事件适配器及测试样本；HTTP、工具、Timer、执行中断、权限授权及平台完整字段待接入。
- 官方协议：https://lxmusic.toside.cn/desktop/custom-source
