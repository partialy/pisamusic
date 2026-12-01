# 后台播放与 MediaSession 稳定性改造

- 基准 44d305be；工作树 .worktree/pm-media-session；分支 fix/pm-media-session。
- 仅修改本工作树，不合并、不删除工作树；保留 MusicController、PlayerEngine、PlaylistManager 及 Media3 默认通知。
- 不修改 UI、协议、一起听架构，不提高 minSdk。

## 实施步骤
1. 升级 Media3 至兼容稳定版，优先 1.11.1；验证 AAR 与 Kotlin 编译。
2. 统一 MusicService 生命周期和合法启动入口；播放服务就绪检查。
3. MediaSession.setPlayer 复用稳定会话；检查缓存、音效、旧 Player 释放顺序。
4. 事件驱动健康检查 + 30 秒兜底；正常不刷新通知、不联网、不抢焦点；暂停不伪造播放状态，按系统策略留存；尊重用户关闭通知。
5. MediaButtonReceiver + onPlaybackResumption，复用持久化队列、进度及取链；防止异步恢复覆盖新请求。
6. 保留三种音频共存模式；区分临时与永久焦点丢失、主动暂停及拔耳机。
7. WakeMode + WAKE_LOCK；复用诊断记录，只记录异常和状态变化。
8. 更新模块 AGENTS.md、功能清单，按历史格式分步提交。

## 验收
锁屏长时间播放、切歌、音频焦点抢占、暂停 30 秒/5 分钟/15 分钟/数小时、系统续播、音效切换、蓝牙控制、一起听、评论语音接管、清空队列及主动关闭通知。仅必要编译检查，真机待验收。

## 实施记录
- 依赖升级 Media3 1.11.1 / Gson 2.11.0：ff47d80a，AAR 检查及 Kotlin 编译通过。
- 会话复用、共享缓存、WakeMode、服务协调、双层健康检查、媒体按键续播及诊断已实现；不改变现有音频共存模式。已出现后消失的通知只记诊断，避免误把主动关闭当成故障。
- Android 系统 UI 完整冷启动续播卡片需要 MediaLibraryService，超出本次原定架构边界，待决策。服务恢复请求遵循系统后台限制；真机、OEM 通知和焦点交互待验收。
- Windows KSP 增量跨盘缓存失败时使用单次参数 `-Pksp.incremental=false`，不改变项目默认配置。
- 核心实现提交 99ed1607；最终 :app:compileDebugKotlin -Pksp.incremental=false 退出码 0，未执行完整测试及真机验收。

## B 方案：MediaLibraryService（用户已确认）
- 服务与会话迁移到 MediaLibraryService / MediaLibrarySession，注册 Media3 与平台 MediaBrowser 双入口；保留稳定会话、默认通知、30 秒心跳和现有播放器业务层。
- Media3 自带系统 recent root；普通浏览只返回空根。控制器按可信身份与本进程 UID 校验，不开放完整歌单、任意外部 URI 或队列插入。
- 仅元数据查询读取本地快照；真实续播恢复队列、刷新当前媒体项及云盘链接，校验请求代次/暂停代次/播放器/队列；主界面和播放页显式恢复普通冷启动。
- Android 系统 UI 和设备厂商决定续播卡片是否展示；锁屏、进程回收、重启后系统卡片和蓝牙控制仍需真机验收。
- 实现提交 0987b1a6；最终 `:app:compileDebugKotlin -Pksp.incremental=false` BUILD SUCCESSFUL，退出码 0；未运行完整测试、未生成安装包。
