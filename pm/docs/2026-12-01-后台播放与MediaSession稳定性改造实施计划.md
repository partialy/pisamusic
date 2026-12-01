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
