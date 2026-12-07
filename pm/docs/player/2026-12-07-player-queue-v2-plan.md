# 播放队列 V2
## 已确认范围
完整队列快照历史；恢复当前歌曲、进度并播放；随机播放仍保持随机；一起听不提供排序及历史恢复；本地 SQLite 最多保留 100 个会话；插播 FIFO 单独展示及排序。

## 文件级实现
- player/PlaylistManager.kt：队列版本、稳定身份移动、插播管理、会话和归档提交点。
- player/MusicController.kt、PlayerEngine.kt、PlayerStateStore.kt、MediaItemFactory.kt：历史恢复、异步索引重定位、冷启动持久化和本地文件检查。
- player/history/：历史模型、映射、SQLite schema、事务、分页及淘汰。
- player/queue/：排序规则。
- ui/player/queue/：共享面板、拖拽、分区、历史列表与详情。
- PlayerQueueBottomSheet、PlayerQueueSheetController：全屏与迷你播放器宿主。
- ListenTogetherManager：房间状态隔离，不修改同步协议。
- 各歌单入口：来源名称与封面元数据。

## 验收
正常/随机/单曲循环下拖拽；当前歌曲及进度保持；插播优先顺序；历史归档、删除、清空、恢复和上限；冷启动；房间隔离；本地文件失效；两入口 UI 一致。设备交互验收独立于 JVM 单元测试。
