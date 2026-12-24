# 一起听 Socket.IO 实时通信协议

一起听功能的实时音视频状态同步、房间广播和信令控制基于 Socket.IO 构建。

- **连接端点**：`ws://<host>:<port>` 或 `wss://<host>`（路径 `/socket.io/`）
- **鉴权方式**：连接握手时在 `auth.token` 或 `headers.authorization` 传入 `Bearer <UserToken>`

---

## 1. 客户端发送事件 (Client -> Server)

| 事件名 | 参数载荷 | 说明 |
| :--- | :--- | :--- |
| `listen:join_room` | `{ roomId: string }` | 加入指定房间，服务端向房间广播 `MEMBER_JOINED` |
| `listen:leave_room` | `{ roomId: string }` | 离开房间，服务端向房间广播 `MEMBER_LEFT` 或 `ROOM_DESTROYED` |
| `listen:change_song` | `{ song: object, transitionId?: string, queueItemId?: string }` | 房主或有权限成员发起切歌，服务端广播 `CHANGE_SONG` |
| `listen:play` | `{ songRef: { source, id }, position: number }` | 开始/恢复播放，服务端广播 `PLAY` |
| `listen:pause` | `{ songRef: { source, id }, position: number }` | 暂停播放，服务端广播 `PAUSE` |
| `listen:seek` | `{ songRef: { source, id }, position: number }` | 进度跳转，服务端广播 `SEEK` |
| `listen:ended` | `{ songRef: { source, id } }` | 歌曲自然播放结束通知 |
| `listen:sync_progress` | `{ songRef: { source, id }, position: number }` | 房主定期同步基准播放进度 |
| `listen:queue` | `{ event: string, data: any }` | 播放队列成员间转发同步（服务端不落库持久化） |
| `listen:sync_request` | `{ roomId: string }` | 成员请求重新同步房间完整状态，服务端单播回复 `SYNC_RESPONSE` |

---

## 2. 服务端广播事件 (Server -> Client)

所有广播均封装为统一广播结构体：

```typescript
interface ListenTogetherBroadcast<T> {
  event: string;      // 事件名称
  roomId: string;     // 房间号
  serverTime: number; // 服务端精准当前毫秒时间戳（用于客户端对齐时钟）
  version: number;    // 房间版本号
  data: T;            // 业务载荷
}
```

### 核心广播事件列表

| 广播事件名 | 载荷内容 (`data`) | 触发场景与客户端处理 |
| :--- | :--- | :--- |
| `MEMBER_JOINED` | `{ member, members }` | 新成员加入房间 |
| `MEMBER_LEFT` | `{ userId, member, newHostUserId, members }` | 成员离开或掉线超时 |
| `HOST_TRANSFERRED`| `{ oldHostUserId, newHostUserId, members }` | 房主转移给下一位资历最老的在线成员 |
| `ROOM_DESTROYED` | `{ room, removedUserId }` | 房间所有成员退出，房间自动销毁 |
| `CHANGE_SONG` | `{ song, operator, transitionId, queueItemId }` | 切歌指令，客户端切歌并预加载音频源 |
| `PLAY` | `{ position, operator, serverTime }` | 播放指令 |
| `PAUSE` | `{ position, operator, serverTime }` | 暂停指令 |
| `SEEK` | `{ position, operator, serverTime }` | 进度拖拽指令 |
| `PROGRESS_SYNC` | `{ position, serverTime, status }` | 房主周期性校准广播 |
| `SYNC_RESPONSE` | `{ room, serverTime }` | 房间快照全量对齐 |
| `QUEUE_EVENT` | `{ ...queueEventData }` | 房间共享队列同步 |

## 云盘歌曲与队列转发约束

- 歌曲 `source` 支持 `kg/kg-lite/wy/kw/cloud/qq/soda/migu/qianqian/fivesing/bilibili/apple/jamendo/joox`。`cloud` 的 `id` 为共享曲库 UUID，`kg-lite` 的 `id` 为 32 位十六进制 FileHash，两者的 `urlParam` 均固定为 `id`，`duration` 使用毫秒。
- `song` 始终清空 `url` 并剔除 `filePath`。每台设备通过 `/api/music/v2/cloud/song/url?purpose=play` 独立取签名链接；云盘停用/删除后的取链失败仅影响本机播放，不改变房间权威歌曲。
- 队列载荷为 `{roomId,data:{kind,targetUserId?,...}}`，`kind` 只允许 `SNAPSHOT_REQUEST/SNAPSHOT_CHUNK/QUEUE_COMMAND/QUEUE_DELTA`；快照与增量仅房主可发，命令受成员操作开关约束。转发按字段白名单裁剪，不允许夹带签名 URL 或路径；所有嵌套歌曲采用同一歌曲校验。
- 换碟命令 `QUEUE_COMMAND` 的 `command=SWAP_AND_PLAY` 必须携带 `currentItemId`、`queueItemId`、`queueVersion`、`transitionId`；服务端校验字段后按成员权限转发，房主按权威队列校验并互换两个队列项，播放成功后发送新版本 `QUEUE_DELTA` 和对应 `CHANGE_SONG`。
- 快照片最多 200 项；服务端不持久化队列，`QUEUE_EVENT.version` 恒为 0，排序使用 `queueVersion`。

- `ListenTogetherSong.musicServiceExtra` 可选。KL 保留 `album_id/album_audio_id`（1～64 个字母、数字、下划线或连字符）。咪咕保留 `content_id/resource_type/format_type/copyright_id/song_id/album_id`（1～191 个字母、数字、下划线或连字符）。QQ 保留现有歌曲标识白名单。房间与队列使用同一校验。
