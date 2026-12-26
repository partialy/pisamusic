# 曲库、下载与账号同步

入口见[模块规范](../AGENTS.md)。源码路径沿用模块相对路径或显式仓库路径。

## 歌曲/歌单详情与分享规则补充

- App 推广与歌曲/歌单分享独立：Header 设置菜单和关于页通过 `useAppShareDialog` 共用 Header 持有的 `common/AppShareDialog.vue` / `AppModal`。二维码和复制文案只用 Server 最终返回值，不在 renderer 构造统计身份或分享链接。
- `system:get-app-share` typed IPC 经 main `system/appShareService.ts` 请求原 `/api/config/app-share`；设备消息 Token 与 JWT 留在 main。首次缺设备 Token 先重上报；401 最多一次设备重上报及已登录会话刷新后重试，始终携带捕获身份，失败不得去凭据降游客。账号刷新发布新身份世代后，旧弹窗结果作废，用户重新获取。
- 推广缓存仅 main 内存、按长期设备 ID + 账号 ID/guest 隔离，不存任何凭据；响应须校验设备和账号 revision，同键迟到请求不能覆盖更新缓存。每次打开/重新获取都联网校验；失败仅可展示当前同身份缓存并明确未校验，禁止复制且不展示可扫描二维码。未启用 tracking（含旧 Server）明确提示，不能当作 guest 授权或专属分享成功。
- 弹窗关闭、销毁、身份变化都会递增 renderer 请求代次并清空旧内容；身份变化后需重新获取，复制前再查 main 权威 revision。离线缓存随进程退出释放；本功能未新增持久化表或通用设置键。

- Header 设置菜单的“链接导入歌单”复用 `playList/PlaylistLinkImportDialog.vue`。`utils/playlistShareLinkParser.ts` 解析 KG/WY 公开歌单。`playlist/musicServicePlaylistLink.ts` 支持 QQ 的 `y.qq.com/n/ryqq/playlist/{id}` 和 `y.qq.com/n3/other/pages/details/playlist.html?id={id}`，只保留唯一正整数 ID，经 main 固定分页获取曲目并打开在线详情。入口支持匿名访问，短链接暂不支持。
- QQ 和网易云在线歌单曲目优先使用 main 持有的个人 Cookie。私有网关请求绕过公共缓存，连续分页和 QQ 分享快照检查会话标识。两源拉取失败提示检查对应平台三方账号。
- 在线详情的“转为本地歌单”使用 `playlist/onlinePlaylistBatchLoader.ts` 固定页大小读取全集，核对身份、原始数量、首尾版本与可用曲目 ID，再调用 `onlinePlaylistConversion.ts` 单次组合事务。加载可取消、保存不可中断；每次转换产生新 UUID，携带加载开始的账号世代，禁止晚响应保存到新账号。歌曲去重，明确空歌单可保存，部分加载不能转存；转换只保存曲目信息。

- 桌面端歌曲/歌单详情统一使用 `common/MediaDetailDialog.vue` / `AppModal`，由 `MainLayout` 常驻挂载；`share/mediaDetailRoute.ts` 在 renderer 内存传递详情对象，不把本地路径与大对象写进路由。分享邀请只传 UUID，再由 main 读取公开分享接口。旧 `/media/detail` 仅消费历史 query 后回到来源页或首页，不再提供独立详情页面。
- 分享创建和公开读取只走 main/preload 暴露的 `share:*` IPC：`electron/system/systemClient.ts` 访问外层 `server` 的 `/api/shares` 和 `/api/shares/public/:uuid`，renderer 不直接拼接 server 地址、账号 token 或加密请求。
- 分享链接继续复用官网扫码入口 `https://pisamusic.partialy.cn/scan?type=music-share&uuid=<uuid>` 与 `pisamusic://scan?type=music-share&uuid=<uuid>`；解析规则集中在 `src/share/shareLink.ts`，不要新增 `pisamusic://share` 或顶层 `/share`。
- 分享 payload 必须通过 `src/share/shareModels.ts` 白名单裁剪；不得包含本地 `filePath`、播放 URL、歌词正文、内嵌封面二进制或 renderer 响应式对象。
- 详情弹窗的分享态不展示或强调音源：歌曲展示歌手、歌名、专辑、时长和访问次数；歌单展示描述、分享人和访问次数。本地 payload 详情仍可保留来源及本地统计信息。
- 详情弹窗同时承载本地歌曲/歌单与接收分享，保留播放、收藏、下载和分享操作；请求结果按打开代次隔离，关闭后不接受迟到响应。本地元信息可点击复制。歌单详情（含在线与自建）头部统一使用胶囊分段按钮组，默认显示文字：播放全部（主色背景）、多选（整组胶囊平滑变形为批量操作栏）、更多（下拉菜单统一容纳收藏/取消收藏、转换/编辑/删除、详情、分享，菜单项左侧配对应图标，收藏状态统一使用红心/灰心 `CollectIcon`）。
- 歌单歌曲分页拉取统一使用 `src/utils/playlistTracks.ts` 的 `resolveDynamicBatchSize(totalCount)` 动态计算单批大小（平摊约 3 批并限制在 `[50, 200]` 区间：`total <= 150` 取 50，`301` 取 101，`>= 600` 取 200）。歌单详情首屏以计算出的 `batchSize` 直接拉取第 1 页，无重复数据；流式后台加载与全量拉取全过程必须保持同一恒定 `pageSize`，尾页不缩小，规避酷狗服务端分页偏移错位。
- `fetchPlaylistTrackPageResult` 兼容 KG 曲目的新版 `data.songs` 与旧版 `data.info`，校验显式的 `begin_idx` 或 `page`，并将响应 `count` 用作展示及进度提示。分页以实际短页或空页结束，已知加载失败的 KG 部分曲目不可转存。
- Electron 外部扫码动作由 main 侧协调器缓冲冷启动/二次启动参数：一起听继续投递 `listen-together:invite`，音乐分享投递 `share:invite`，renderer 只消费只读事件并打开详情弹窗。

## 本地与下载补充

- 本地/下载歌曲封面展示优先通过 `library:local:cover` 在 main 侧读取音频元数据图片并缓存；renderer 不直接读磁盘，元数据无封面时才使用默认封面。
- 本地/下载歌曲右键移除统一走 `library:local:songs:remove`：普通“移除”只删除 SQLite 可见记录，“彻底删除”才删除磁盘文件；本地扫描歌曲下次重建曲库可以重新出现。
- 文件操作统一由 `electron/download/downloadFileService.ts` 按可信 `fileId/taskId`（本地扫描按 main 索引 `localId`）执行；旧 renderer 路径只作索引查找提示，未知路径拒绝。下载删除先冻结 main 预览，默认只移除记录，实体删除必须 `deleteFiles=true` 且二次 `confirmed=true`；清除全部读取 main 全集合，processing 不可中断，未终结任务需先取消。成功同事务删除对应 legacy 原行，避免旧 read model 复活；不删除 LOCAL 稳定同步 UUID 映射。
- 真实删除/修复复用 canonical path + dev/ino 锁、逐段 symlink/junction 拒绝及最终身份核验；其他文件/扫描实体、未完成候选、播放或暂停引用保护物理文件。实体删除共享/占用/失败时保留可重试记录；只移除记录可保留物理文件。仅准确记录、同目录同 basename 且无其他引用的 lrc/krc/yrc 可清理；未知候选/目录/缓存不扫描、不清除。
- LOCAL 取链在 main 可信解析后预留共享锁，瞬时 file URL 携带 main 随机 token；renderer commit 后再加载、卸载旧播放器后发布当前曲目完成锁交接。准备取消/失败按 token 释放，未提交预留 60 秒过期；暂停不释放。token 不写持久化歌曲 DTO，renderer 任意路径不能生成播放引用。
- `downloadRepairService.ts` 采用入队开关快照补缺，现存有效标签/图片/歌词不覆盖；复用歌词解析与 1024 封面候选。同目录排它副本写后验证可读性与已有字段、硬链接备份后原子替换，DB 同事务更新真实大小/时长/候选 identity。失败恢复原音频；无法安全回滚时保留备份路径与错误，不覆盖外部新文件。修复不触发重新下载或修改公共设置。
- 删除预览只向 renderer 返回 ID，main 私下冻结每个音频的 canonical path、identity、size、缺失/不可核验状态；实体删除在同一锁内比对，缺失后出现或同大小替换也拒绝。legacy 首次查看文件详情建立候选身份基线，无基线不接受直接修复；修复同时核验原生标签逐项多重计数，未映射的 FLAC 私有多值被折叠也拒绝副本。
- `retryDownload` 对 cancelled 明确生成新 UUID 任务并保留原取消终态，原配置不变、零字节重新授权入队，同源同质活跃任务仍复用；普通 resume 不恢复 cancelled。暂停任务可通过 `selectDownloadTaskDirectory(taskId)` 系统选择器重选目录，取消返回 null；选定后只重置传输与路径检查点，保留配置、旧候选归档，仍暂停待手动继续，不接受 renderer 提交目录路径。

## 播放音质与下载规则补充

- 播放和下载由 main 统一通过 Server 取链代理，下载预检后保存批次及任务 ID，每次成功下载取链独立扣次。旧本地任务缺少批次时重新预检，不保留直连回退。renderer 不接触凭证。见[跨端契约](../../agents/CROSS_MODULE.md)。

- 播放/下载音质偏好统一写入 SQLite settings 的 `playback-quality-preference`，按来源保存 `kg:*`、`wy-br:*`、`wy-level:*`、`kw:*` 这类 qualityKey；不要再新增 localStorage 音质记忆。
- 播放与下载音质分离：取消系统会员档位限制，旧 Bootstrap nonVipQualityCount 仅兼容（固定 5）。前端音质选择器不锁定，允许保存高音质偏好并保持显示用户所选偏好；开启路由时主进程取链与本地媒体缓存键直接映射到最低档位，VIP、下载、本地及网盘维持各自原有规则，播放自动回退不覆盖偏好。Electron 主进程在缓存读、源站取链、流式传输及缓存持久化前校验音质与路由；使用 `X-PM-Playback-Quality`（比对前对 `wy-br` / `wy-level` 做等价归一化，自动音质不触发误刷）确定缓存键及生效档位，新版本键隔离旧缓存，降档重新绑定不混写；**权限刷新由主进程统一管理（启动聚合、账号实质变化、手动刷新及服务端音质策略不一致时纠偏），移除播放期间 60s 轮询、窗口 `focus` 刷新以及 `pisacache://` Range 请求刷权限。** 即使关闭媒体缓存也通过受控协议在线播放，不写入缓存。WY 播放取链统一读取下发的 `playbackQuality.wyRealIp`（默认 `116.25.146.177`）。
- PisaMusic VIP 只允许在桌面端 Header 昵称尾部显示金色斜体方块 `V`，并在 `/user/profile` 为有效 VIP 显示“特权到期时间”；不得扩展为等级名称、会员中心或其他 VIP 标识。有效性统一实时判断 `vip === true && vipExpiresAt > Date.now()`，`vipLevel` 仅在内部持久化供批量下载上限等本地权益匹配使用。
- 批量下载由启动配置 `bootstrap.batchDownload`（经 `useRuntimeConfigStore.batchDownloadPolicy` 同步）结合 `src/batch/batchDownloadPolicy.ts` 本地校验：`BatchActionBar.vue` 中未登录用户的“下载”按钮置灰（`.is-dimmed` 且保持可点击），点击提示“该功能需登录使用”并打开登录弹窗（单曲下载仍允许走游客配额）；已登录用户按实际需下载数（`planBatchDownloads(songs).count`）校验上限（注册用户默认 10 首、VIP1 默认 100 首，高阶 VIP 按 `vipLevel` 匹配并向下回落），超出时提示“为防止触发接口限流，单次下载最多n首！”并阻断打开弹窗/入队；超过 100 首且未超当前 VIP 上限时保留二次确认复选框。
- `music:resolve-playable-url` 支持 `qualityKey`；KG/WY 播放取链统一使用对应 proxy 地址且不注入 Cookie（无论是否登录第三方账号）；renderer 不直接持有 service URL 或 Cookie。
- 下载能力集中在 `electron/download/` 和 `download:*` IPC，renderer 只能传规范化歌曲、qualityKey 和下载目录；不要在页面组件里直接写文件或嵌入音频标签。
- 下载任务由 main `electron/download/downloadService.ts` 和 AppDatabase 私有下载仓库持久化管理，单曲 `download:start` 也包装同一批量 `download:enqueue`；renderer 不另建执行器。FIFO 默认并发 2，`local-setting.downloadConcurrency` 支持 1–5；新任务锁定目录、命名及标签/封面/内嵌和外置歌词配置。
- 入队前由 `enqueueBatch` 先做本地查重与权限过滤，再对实际新增曲目调用 `electron/system/songDownloadQuotaClient.ts` 请求加密 `POST /api/song-downloads/v2/prepare` 预检配额（不扣次）；联网失败或配额不足时阻断落库，由 `DownloadSongDialog.vue` / `BatchDownloadDialog.vue` 挂载 `DownloadQuotaExceededModal.vue`（基于 `AppModal.vue`）展示剩余配额。
- schema 10 新建 `download_tasks`（UUID 任务/完整检查点）与 `download_files`（独立 fileId 文件实体），保留 `download_records`，只按现存 legacy id 幂等导入；旧单键已覆盖的历史不扫描或臆造。启动不联网，未完成任务统一暂停；迁移记录的缺失文件保留失败原因，不改旧表或用户音频。
- `download:enqueue` 支持可选 main 权威 `identityRevision` 检查；`tasks/files/detail/pause/resume/pause-all/resume-all/cancel/retry` 通过 typed preload。暂停等待句柄关闭和实际字节检查点；PROCESSING 不接受暂停/取消；有限网络重试最多 2 次，迟到回调按 generation 丢弃。
- 下载换源 V3：启动配置协商协议，新任务在 JSON 检查点持久化协议及实际音源/音质/资源身份，不保存 URL；传输按实际音源设置请求头，原曲标签和歌词不变，仅详情展示实际源。旧任务继续 V2。共享规则见 [下载契约](../../server/apidoc/songDownloads/overview.md)。
- `downloadTransfer.ts` 的受管 `downloads/tasks/<taskId>.part` 与播放 mediaCache 完全分离；不持久播放 URL，每次恢复重新授权取链。仅实际 part 长度、严格 206/Content-Range/总长及强 ETag 或 Last-Modified 一致才追加；200/416/缺失或变化校验器从零重取。未知总长、错误内容、空文件或不可读音频不能完成。
- 完整音频排它复制后才后处理，所有音频/歌词/sidecar 不覆盖既有文件；candidate file identity 和资产 journal 记录恢复证据，未知同名文件保留并另取名字。既有下载歌词解析、元数据写入及高清封面降档由 `downloadAssets.ts` 复用。新文件实体纳入下载歌曲读取，旧 records 仅作兼容 read model，新增文件操作应使用 fileId。
- `downloadFileLocks.ts` 按 canonical realpath 与 dev/ino 提供 shared/exclusive lease，拒绝路径中的 symlink/junction；下载、修复、统一删除和 main 播放预留共用该锁。旧本地路径删除入口已改为可信索引查找，暂停播放仍保留引用；具体文件行为仍待用户运行验收。
- `before-quit` 先禁止入队、暂停网络、等待句柄/检查点和后处理，正常完成后才关闭数据库；重复退出有保护，30 秒异常超时直接结束进程且不提前显式关闭 DB，下次启动保守恢复。
- 原“本地与下载”已并入 `我的` 页（`/local-download` 重定向至 `/mine?tab=local`），拆分为 `本地歌曲`（`MineLocalSongsPanel.vue`）与 `下载`（`MineDownloadPanel.vue`，内含已下载歌曲、正在下载、下载记录三个二级切换）；`DownloadTaskList.vue` 采用紧凑双行 + 40px 封面 + 整行进度底色，行尾仅保留极简控制图标（进行中：暂停/继续 + 取消；终态可播：播放 + 更多），其余操作（修复信息、详情、定位文件、换目录、重试、删除等）收进右键/更多菜单，多选栏支持批量修复信息。本地歌曲合并扫描曲库与已下载歌曲，下载歌曲读取 `download_files` 完成实体及未映射的旧 `download_records` 兼容记录，不重复计数。
- 下载歌曲优先用 `@yortyrh/tagpilot-lib` 写入标题、歌手、专辑、封面等音频标签；外置歌词按下载模式保存真实 `.krc/.yrc/.lrc`，内嵌歌词使用标准 LRC，标签写入失败保留缓存资产并在文件实体标记 `sidecar`。

## 歌曲列表排序（2026-12-15）

- 自建歌单、收藏单曲、设备本地歌曲在详情和多选工具栏共用 `LibrarySortMenu.vue` 与 `useLibrarySort.ts`。分组、在线歌单和云盘不接入此入口。多选时 `CommonSongItem.vue` 右侧手柄由 `AnimatedSortableList.vue` 统一接入 `vue-virtual-sortable@3.2.0`，150ms 让位、边缘自动滚动，搜索或操作忙碌时隐藏手柄，拖动期间列表变化则拒绝提交。放手确实移动后才按完整列表保存手动顺序，不直接变更当前播放队列。播放队列和插播列表由 `PlaySequence.vue` 工具栏的「排序 / 完成」切换同一虚拟排序组件；一起听、搜索及不足两首时禁用，切换队列退出排序，继续通过原播放命令提交绝对索引。普通浏览保留 VirtList，切换时恢复滚动位置。
- `src/utils/librarySort.ts` 只排序副本。收藏与自建歌单在 `persistenceIpc.ts` 的统一列表读取入口排序，使搜索、详情和新队列使用相同顺序。扫描与下载合并的本地歌曲在 `MineLocalSongsPanel.vue` 仅对本机结果排序。
- `library:sort:get/set` 由 main 捕获账号并校验身份代次、排序修订号、列表成员。SQLite `account_library_items` 复用独立 `library_sort` 行，键为 `favorites`、`local:<playlistId>`，设备本地歌曲为无账号的 `device`。顺序和模式由 `electron/database/librarySortStore.ts` 在事务内保存，保留原始曲目位置及收藏时间；切换自动排序仍保留历史手动顺序。删除曲目、歌单及清空本机库时清理对应记录。
- 同步遵循[歌曲列表排序契约](../../agents/CROSS_MODULE.md#歌曲列表排序2026-12-15)。`syncService.ts` 首次识别服务端能力后按账号补拉快照，旧服务端跳过排序推送、保留本机 outbox。未确认的手动顺序与后续模式变更合并，`librarySortUpload.ts` 负责大列表分块。收藏中的 LOCAL 键仅在当前设备保留，自建歌单使用逻辑 UUID 映射，禁止向外发送私有路径、设备曲库或未登录顺序。

## 本地曲库与下载页规则补充

- 本地与下载能力已合并至 `src/views/mine/index.vue`（`/local-download` 重定向至 `/mine?tab=local`），由 `src/composables/useLocalDownloadLibrary.ts` 管理共享状态、`MineLocalSongsPanel.vue` 承载本地曲库、`MineDownloadPanel.vue` 承载已下载歌曲/正在下载/下载记录三个子切换；下载通过 main 侧真实落盘与 `download_files` / `download_records` 展示，支持 KG/WY/KW、共享云盘（`cloud`）及能力矩阵允许的试运行音源，并受 `userPermissions.downloadEnabled` 门控。
- 本地扫描目录统一存入 SQLite settings 的 `local-setting.scanDirectories`，最多 10 个；旧 `scanDirectory` 读取时只能作为兼容迁移来源，不要继续写入旧字段。
- 本地曲库扫描只允许在 main 侧实现，入口集中在 `electron/localLibrary/localLibraryService.ts` 和 `library:local:*` IPC；renderer 不直接访问文件系统或 SQLite。
- 本地歌曲写入 SQLite `local_songs`，扫描指纹写入 `local_library_scan_meta`；启动时智能扫描，设置变更和页面“立即刷新”强制重建。扫描失败必须保留旧库，不要先清空旧数据。
- 本地歌曲来源使用 `source: "local"`，播放时通过 `music:resolve-playable-url` 直接转换本地文件路径，不要走 KG/WY/KW 在线取链。

## 我的页、自建歌单与云盘缓存补充
- `我的` 页顶层入口顺序为 `本地歌曲`（默认）、`歌单`、`下载`、`云盘`（仅 WY 已登录时显示）、`账号`：账号卡片保留，各子模块分别拆到 `src/components/mine/MineLocalSongsPanel.vue`、`MinePlaylistPanel.vue`、`MineDownloadPanel.vue`、`MineCloudPanel.vue`、`MineAccountCards.vue` 内，不要再把大量业务逻辑堆回 `src/views/mine/index.vue`。
- 歌单右侧下拉过滤包含 `全部 / 自建 / KG / WY`，左侧为 `添加 / 导入歌单 / 多选` 胶囊组；云盘页已收敛为 WY 单源。
- 自建歌单使用 `source: "local"`，与已导入的 KG/WY 歌单统一写入 SQLite `user_playlists`（其中仅 `local` 歌单写入 `sync_outbox` 参与跨端同步）；自建歌单歌曲写入 `user_playlist_tracks`，云盘歌曲缓存写入 `user_cloud_songs`。
- 「三方账号 → 导入歌单」和「我的 → 歌单 → 导入歌单」打开同一 `ThirdPartyPlaylistImportModal.vue`，支持全部/KG/WY/QQ 筛选、搜索、刷新和多选。KG/WY 沿用 `useMineLibraryStore` 的分页与 SQLite 候选缓存；QQ 由 main 使用当前个人凭据拉取自建（uin）及收藏（euin），合并后使用按 Pisa 和 QQ 账号隔离的 main 私有缓存。更换 QQ 账号或注销会清理原候选。导入经 `library:playlists:import` 按来源及 ID 增量写入，QQ 写入前校验会话。
- 三方账号区将自动刷新周期单列在控制区下方。`ThirdPartyLoginModal.vue` 打开 KG/KL/WY/QQ 登录弹窗时，在顶部以次要小字副标题展示对应平台的限流与登录方式说明（不再弹出轻提示）。
- 自建歌单标签存入 `payload_json.tags`，最多 3 个，保存前需要过滤空标签并去重。
- 歌曲右键 `添加到歌单` 只允许添加到自建歌单；无自建歌单时从弹窗内引导新建，创建完成后继续执行添加。
- 自建歌单封面通过 `dialog:select-playlist-cover` 选择并缓存到 `app.getPath("userData")/data/covers/playlists`；renderer 不直接读写文件系统。
- 歌单播放全部/添加到播放列表统一走 `src/utils/playlistTracks.ts`：自建歌单从 SQLite 读取，KG/WY 从网络分页获取，QQ/KW 等未支持来源需要明确提示暂不支持。

## 数据库模块拆分补充

- `electron/database/appDatabase.ts` 只保留 SQLite 连接生命周期与对外读写 API；公共类型放在 `types.ts`，建表与迁移放在 `schema.ts`，JSON / limit 工具放在 `json.ts`，DTO 归一化放在 `normalizers.ts`，数据库行到业务对象的映射放在 `mappers.ts`。
- 服务发现缓存只能通过 `AppDatabase.getServiceDiscoveryCache()` / `setServiceDiscoveryCache()` 在 main 进程访问；写入必须以 `configVersion` 条件更新，禁止通过 settings IPC 暴露。
- 后续新增 SQLite 表、字段或本地持久化能力时，按职责更新上述模块，不要把 schema、row type、mapper、normalizer 重新堆回 `appDatabase.ts`。

## 收藏与歌单同步

- 桌面端账号登录由 main 侧 `electron/system/systemClient.ts` 统一访问外层 `server/` 的 `/api/auth/*`，renderer 只能通过 preload 暴露的账号 IPC 发送验证码、注册、登录、刷新和退出；不要在页面、store 或旧 `mainAPI` 中直接持有 server baseURL、token 加密细节或 `/api/system/login/register` 旧接口。
- 账号登录状态持久化到 main 侧 SQLite settings 的 `account-session`，启动后由 `useUserStore().init()` 通过 IPC 刷新 7 天账号 token；刷新失败必须清理账号态但不阻塞本地播放。
- 用户资料页面固定为 `/user/profile` 和 `/user/editProfile`；资料读写走 main 侧账号 IPC，支持昵称、邮箱验证码换绑、上传自定义头像和恢复默认头像。自定义头像由 main 侧选择本地图片、请求 `/api/auth/avatar/upload-token`、直传七牛公开图片空间后再写入服务端资料；renderer 不直接拼 server baseURL、不持有七牛 token，也不要恢复旧的多张内置头像自选功能。
- `ProfileView.vue` 支持复制用户 ID、显示账号返回的 `lastLoginAt` 以及绑定或换绑手机号。资料页手机号脱敏展示。绑定通过现有 `/api/auth/profile/phone-code` 和 `PATCH /api/auth/profile` 完成并应用新会话。资料页与登录卡共用 `AccountSecurityDialog.vue`，重置密码可选邮箱或手机验证码，手机号走 `/api/auth/phone-code` 与 `/api/auth/password/reset`，由 main 统一处理设备鉴权和验证码限流响应。
- 桌面端同步能力由 main 侧 `electron/sync/syncService.ts` 统一编排，使用账号 token 调用服务端 `/api/sync/changes`，按账号 `user_id` 隔离数据；renderer 只能通过 preload 暴露的 `sync:state`、`sync:now`、`sync:clear-state` typed IPC 查看状态、手动同步和清理本地同步状态，不再提供同步码创建、加入或重置流程；本地同步游标必须按账号隔离，账号切换时重新 seed 本地 outbox。
- `sync_outbox` 是本地待推送队列，SQLite Schema v11 新增 `sync_account_state`（取代 `settings` 的 `sync-state:<accountId>`）、`sync_entity_versions`（上行 `baseVersion`）与 `sync_op_history`（本地操作日志）；退出账号仅清理内存定时器和代次（`onAccountLogout()`），保留 SQLite 按账号隔离的 `sync_account_state` 与 `sync_outbox`，避免重登误 re-seed 复活云端删除；断网后通过指数退避及 `online` / `powerMonitor.resume` 触发补传。
- 同步状态保存到 SQLite `sync_account_state`，本地待推送变更保存到 SQLite `sync_outbox`，本地操作历史记录到 `sync_op_history`；收藏歌曲、收藏歌单、自建歌单和自建歌单曲目变更后需要同事务写入 outbox 与操作日志并触发后台增量同步。
- 同步 payload 只使用 `Song` / `CommonPlaylist` canonical 字段；不推送 `source=local` 歌曲，不推送播放 URL、filePath、歌词正文、内嵌封面；自建歌单本地文件封面同步时置空。
- 远端 tombstone 应在 main 侧应用到 SQLite 后通知 renderer 刷新 `favorites:changed` / `mine-library:changed`，不要让页面组件直接写同步状态或数据库。
- `favorite_song.payload.favoritedAt` 为正毫秒时间戳；本地收藏及 seed 从 SQLite `created_at` 取值，下行存在合法时间时覆盖该字段，缺失时保留已收藏时间，新记录回退当前时间；收藏查询按 `created_at DESC, favorite_key ASC` 排序。
- 拉取使用 `protocol=2&limit=1000`。`mode=snapshot` 按 `snapshotVersion/cursor` 收齐分页，409 最多重启 3 次；只在完整快照到达后于单次 SQLite 事务内对收藏歌曲、收藏歌单、自建歌单及曲目全量对账，空快照同样具有删除权威。同设备快照仍须应用；只有 delta 可过滤本设备回声。
- 快照/增量应用前读取全部 SQLite outbox key，保留未推送本地新增、删除与元数据；未推送歌单曲目同时保护父歌单免于级联删除。快照收集中途失败或账号/token 变化时不应用旧快照；退出/清理同步状态通过 generation 防止旧请求回写。
- 增量游标只推进至实际收到的最大 `change.version`，不使用服务端全局版本或推送返回版本；旧服务端没有分页标记时拉到空页。outbox 按 200 条连续排空，推送完成后从本轮原始游标重新拉取，恢复此前因 pending 保护而跳过的远端权威数据。
- 推送任何一批返回 `skipped > 0` 时，排空后改为 `since=0` 拉完整权威快照，恢复因 LWW 过期而被拒绝、且远端胜出版本已落在起始游标之前的本地状态。
- 同步聚焦检查：`pnpm --dir yixi exec vitest run --config tests/vitest/vitest.sync.config.ts`；main 类型检查：`pnpm --dir yixi exec tsc -p tsconfig.node.json --noEmit`。

## 共享云盘模块规则补充

- 桌面端左侧导航在“收藏”与“我的”之间固定包含“云盘”Tab，主路由为 `/cloud`，投稿路由为 `/cloud/submit`。新增投稿、编辑和重审共用封面与歌词选择范围，歌词支持 LRC、TXT、KRC、YRC。音频/歌词缺少 MIME 时按原有协议提交；用户选择的投稿封面必须通过 `cloudSubmitAPI.ts` 的 `createAndUploadSubmission` 或 `replaceSubmitCover` 调用 `image:compress-cover`，在申请凭证之前生成 WebP File，并用同一产物提交文件名、大小、MIME 和实际字节。
- 云盘数据通信统一走 main 侧 `electron/cloudMusic/cloudMusicClient.ts` 和 `cloud-music:*` IPC（`cloud-music:summary`、`cloud-music:search`、`cloud-music:detail`）；renderer 不直接持有服务端地址或加密请求细节。
- 搜索与分页固定每页 20 条，支持最新优先（latest-wins）与 300ms 防抖；歌曲来源为独立 `source: "cloud"`，标签显示青绿色方块 `C`（`--color-source-cloud: #10b981` / `#34d399`），音质固定为唯一默认档 `cloud:default`。
- 播放取链与歌词获取由 main 侧 `musicService.ts` 直接请求 `/api/music/v2/cloud/song/url?purpose=play` 与 `/api/cloud-music/tracks/:uuid/lyrics-url` 签名 URL；每次播放与下载即时获取，不写入持久媒体缓存（`PlaybackMediaCache`），确保服务端禁用后立即不可播。
- KRC 播放优先读取取链接口返回的解码文本，KRC/YRC 交给现有逐字歌词解析器。
- `musicService.ts` 通过 `LyricParser.parseEnhancedLrc` 按内容识别 `<分:秒.小数>` 绝对逐字标签，保留混排逐行歌词和词间空格，使用行尾标签结束末字。播放和下载共用转换后的逐字 YRC 与普通逐行 LRC。
- 共享云盘增强 LRC 按行首时间戳归组，原词之后依次是可省略的音译和翻译。仅一条副词时按是否带逐字标签识别音译或翻译。主进程用 `romalrc` 和 `tlyric` 传递副词，播放器优先匹配相同时间戳，逐字与逐行模式共用副词。
- 禁用歌曲（`playable: false`）允许搜索、收藏、加入歌单、分享与查看详情，但双击、播放按钮、下一首、加入队列与下载均被禁用并提示“已禁用/不可播”；批量“播放全部”与“添加到播放列表”自动过滤禁用项并提示跳过数量。
- 一起听支持 `cloud` 音源，以共享 UUID 为身份，各设备独立获取签名 URL，房间不传真实播放链接；禁用云盘歌曲和 LOCAL 均由统一播放命令层及房间动作守卫拦截。共享云盘下载支持按即时签名直链落盘（`cloud:default`，受 `userPermissions.downloadEnabled` 门控）。

## 下载设置与歌词资产规则补充

- `src/utils/downloadSettings.ts` 统一 main/renderer 下载策略。外置歌词 `downloadLyricsMode` 为 `off/word/line/all`，新用户默认关闭；旧 `saveDownloadLyricsFile=true/false` 分别迁移为逐行/关闭。保留四项 PC 命名规则与扫描、缓存、下载目录设置。
- `embedDownloadTags/embedDownloadCover/embedDownloadLyrics` 独立控制普通歌曲标签、封面和内嵌歌词，关闭即跳过该类写入，保留音频原有资产；`audioMetadataWriter.ts` 独立于普通标签开关向 MP3（ID3 `TXXX`）、FLAC（Vorbis `pm-info`）与 M4A/AAC/MP4（`----:cn.partialy.pm:pm-info`）写入与手机端对齐的 `pm-info`（`<source>:<songId>`），不再写入标准 `comment` 备注，修复时缺失歌词支持联网拉取补缺并保留既有标签与历史自定义字段。
- `electron/download/downloadLyrics.ts` 按实际语法识别 KG KRC / WY YRC / LRC，复用 `LyricParser` 转标准逐行 LRC供内嵌。外置逐字缺失回退 LRC，全部模式保存实际可用逐字版本及逐行版本，不用 `.lrc` 冒充逐字格式。
- 歌词 sidecar 使用音频最终 basename 与真实扩展名，排除已有音频/歌词命名冲突，独占创建避免覆盖；下载缓存使用 taskId 隔离并发。sidecar 失败记录可选资产警告，不影响已落盘音频成功状态。
- 多歌词路径放在下载记录 `payload.downloadLyricPaths`，兼容旧 `lyricPath`，不新增数据库列；从列表移除不删文件，安全文件服务只清理记录中与音频同目录同 basename 且未被其他音频引用的 `.lrc/.krc/.yrc`（旧 `lyricPath` 与多路径字段均参与引用保护）。任务取消、删除与修复统一遵循上文持久下载及安全文件服务规则。
- MP3 自定义 UTF-16 帧各字符串补 BOM；普通标签库重写歌词帧时，关闭歌词写入须恢复原 USLT，FLAC/M4A 同样不得删除既有歌词。

## 账号歌单与收藏数据层（schema 9）

- `electron/database/accountLibrarySchema.ts` 将旧收藏/歌单/曲目一次性复制到空账号未关联区，保留历史表用于回溯；运行权威改为 `account_library_items` / `account_playlist_tracks`，不能再直接写旧表。账号复合主键允许不同账号收藏同歌或缓存相同远端歌单 ID。
- `AppDatabase.accountLibrary({accountId, deviceIdentity})` 创建捕获 main 可信身份的 Repository，所有 list/pending/remove/import 都限制该账号。旧 AppDatabase API 固定适配未关联区，不根据当前登录态猜归属；运行 IPC/sync 统一从 `electron/account/accountLibraryContext.ts` 捕获 main 当前账号、长期设备身份及公开 identityRevision；禁止 renderer 指定账号或回到旧全库 seed。
- `accountLibraryRepository.ts` 统一收藏关系、自建歌单 create/update/bulkAdd/bulkRemove/delete、数量/自动封面/outbox 同事务。通知与同步调度只能在成功返回后执行；远端 apply 使用 fromSync，排序单独传入 `sortOrder` 与权威 `serverVersion`，不得自行生成服务端版本。
- 曲目重复添加不改变元信息、排序或自动封面，返回 added/existing；排序为 COALESCE(sort_order,fallback_order) → server_version → track_key。历史 fallback 为旧自增 ID；扩展缺省保留，null 显式清除。在线自动封面只检查最后一首实际新增歌曲：仅其为有有效远程图的非 LOCAL 歌曲时更新；最后新增为 LOCAL/无图则保留原封面，不能向前寻找，清空 coverResource/coverPreset；KG 模板原样保留。
- `localTrackIdentityRepository.ts` 为原本机歌曲键维护长期 UUID 映射，与扫描记录删除无级联关系；不修改播放 ID、不按歌名时长猜匹配。双向查询与显式 associateLocalKey 供移动文件后确认关联；下行 resolveIncomingTrack 在原设备映射回原键，异机仍为不可播放占位。`electron/localLibrary/localTrackAccess.ts` 只按 main 索引/下载记录与显式别名恢复可读文件，不把远端 ID 当路径；缺文件不删除关系/映射。
- `importUnassociated()` 只能在用户明确确认后调用；保留未关联原件、收藏去重且保留关系时间、自建歌单创建新 UUID 账号副本。未关联 pending 不随导入搬移或上传，其他账号 pending 永远不清除。
- `syncService` / 收藏歌单 IPC / 托盘 / preload / renderer 已接 schema 9 账号范围；运行验收仍由用户进行。关系与 outbox 在 Repository 同事务提交，IPC 只在提交后通知与调度，不再事务外 record* 重复入队。`sync/syncPayload.ts` 为出站最终白名单，禁止发送原始 TrackSnapshot。

- LOCAL新增显式 `durationMs`（非负有限毫秒）；不从历史 `duration` 数值大小猜单位。出站有可信durationMs则使用，无则duration=0并省略durationMs；本地扫描/index 的秒显式 ×1000，可信下载 metadata 仅复用明确 durationMs，未知不猜。renderer LOCAL 优先 durationMs 转为 Song 毫秒；在线 duration 保持原契约。

- LOCAL收藏仅保留本机/当前账号关系，新增、删除和未关联导入均不产生favorite_song outbox或创建同步UUID；LOCAL跨端只允许playlist_track。安全源字段的私有位置检查与公共HTTPS封面尺寸参数规则须与Server同步policy一致，不合规封面置空，禁止先泄露再依赖服务端400。

## PC 统一批量操作

- `useBatchToolbarMorph` 统一多选入口与批量组的背景变形：点击先捕获带 `data-batch-trigger` 按钮的位置/颜色，组就绪后以约 380ms 过渡到实际组宽，后段淡入内容；退出反向收缩。仅背景伸缩，图标文字不拉伸；窗口边界按真实目标位置偏移，准备全集阶段保留取消入口。切 Tab/路由、重复触发及卸载清理临时动画，减少动态效果时直接切换。退出时同步保留旧组快照，DOM 更新完成后读取恢复的多选按钮，禁止在同步监听器内直接等待一次 nextTick 后测量，避免按钮尚未恢复而漏动画。同区播放全部按钮标记 `data-batch-play-all`，进入多选时从右向左收至左边缘，退出时从左向右展开，复用同一动画代次与清理流程，固定文字/图标尺寸，仅伸缩裁切容器。
- `batch/BatchSegmentedActions.vue` 为共享连续分段条，两端药丸、内部图标分段；默认仅图标，悬停或键盘聚焦时只展开当前项文案，移出收起；文字实际宽度、间距及透明度统一 300ms 过渡，保留减少动态效果设置。所有项有 title/aria-label，已选总数显示在组外；业务按钮组不再另起风格。多选入口默认使用与批量组一致的 `--surface-card` 底色且无边框，不能恢复 secondary 灰底或描边。外部工具栏按钮、取消加载按钮与批量组外框共享 `--batch-control-height: 36px`（`styles/batchToolbar.css`），外框高度包含边框，组内按钮填满内容区，不在 36px 外叠加边框造成切换跳动。多选和播放全部的端帽圆角固定为高度的一半，不参与 transition；播放全部缩至小于自身高度时使用外层裁切，内层药丸保持最小直径，避免宽度动画把圆角压扁。
- 在线歌单详情播放全部右侧直接显示编辑图标 + 多选，收藏/取消收藏收进更多；收藏单曲/歌单的多选在播放全部右侧（歌单无播放全部）；本地/下载四 Tab 多选在原工具栏。进入后隐藏原操作按钮并在同位置显示批量组，搜索保留。`SongList` 用 `batchExternal`、`batchToolbarTarget` 与 `enterBatch/exitBatch` 暴露外置入口，在线完整加载期间也进入准备状态并允许取消；其他未点名页面保留原能力与内部入口。
- 在线歌单批量组：全选、反选、收藏、下载、添加到、退出；收藏单曲：全选、反选、移除、下载、添加到、退出；收藏歌单：全选、反选、移除、退出，不新增整歌单下载/添加；自建歌单详情保留原批量能力。
- 本地歌曲/下载歌曲普通组：播放全部、刷新、多选；批量组：刷新、全选、反选、移除、添加到、退出。正在下载/下载记录普通组：刷新、多选；批量组：刷新、全选、反选、移除、退出；暂停/继续/重试等仍保留行内入口，不显示顶部全部暂停/继续/清除全部。
- 全选/反选只影响当前搜索结果，保留筛选外选择并显示总数；刷新剔除已不存在的选择，切换 Tab 或退出清空。收藏、下载、添加完成后保持多选；移除只剔除已移除项。下载移除继续默认只记录、物理删除二次确认，占用/共享/处理中的目标按现有安全规则报告，不强制取消任务。
- 批量“添加到”调用 `AddToPlaylistDialog.openMany(songs, { includeQueue: true })`，统一列出当前播放队列、自建歌单、新建歌单，创建后继续添加。旧单曲入口仍可只提供歌单。重复按 source:id 跳过，反馈实际添加/已存在结果；队列始终经统一播放命令 `appendUniqueToPlaylist`，可用性解析完成后读取最新队列同步去重追加，返回真实 added/existing/unavailable，不替换、不自动播放，一起听时禁用队列目标并说明原因。
- 下载列表后台更新与手动刷新状态分离：1.5 秒静默更新进度，不切换刷新按钮 loading；同一刷新请求复用 pending promise，避免并行请求。仅用户刷新展示 loading，切 Tab 清空多选状态。

- `useBatchSelection` 使用 `source:id` 稳定身份，Ctrl/Shift 选择、右键保留已选、全选/反选仅影响当前筛选全集，筛选外选择保留。`SongList` 的虚拟行 key 同时包含来源和 ID，不能只用 id 混淆不同音源。
- 在线歌单进入批量模式前，`prepareBatch` 必须经严格全集 loader 核验，支持取消加载，不以当前滚动已加载页冒充完整结果；收藏/本地完整列表直接复用。操作开始冻结目标快照，`BatchActionCoordinator` 分别计成功、跳过、失败和未执行；停止只影响后续项，不回滚已提交项，账号变化停止后续并清除旧界面状态。
- `BatchActionBar/BatchActionMenu` 复用明确幂等收藏/取消、持久下载入队、`AddToPlaylistDialog.openMany` 单事务添加及统一播放命令追加队列；不循环 toggle，不替换队列或自动播放。一起听中禁用仅追加队列，自建歌单移除曲目和删除歌单均单独确认，不删除音频。
- `BatchDownloadPlanner` 跳过 LOCAL、不可播、不支持和重复项；KG/WY/KW 各自选择当前账号可用音质，超过 100 首需明确确认。全部入队只调用持久 `enqueueDownloads`，大批次按接口上限分批并汇总未执行项，不创建第二下载执行器；重新下载必须用户勾选，默认复用已存在任务/完成实体，原文件不覆盖。
- 收藏歌单和自建歌单管理沿同一稳定选择规则；删除/取消收藏冻结确认前目标并校验账号世代，报告真实部分成功和取消结果。多曲添加歌单支持在选择器内新建目标，返回实际新增/重复数量。

## 自建歌单编辑与封面上传

- `mine/PlaylistEditDialog.vue` 统一新建与编辑外壳，`CreatePlaylistDialog` 保留 open/created 接口供添加歌单流程复用；标题、描述和最多 3 个标签保持，修改未保存关闭需确认。我的歌单与自建详情提供编辑/二次确认删除，成功后刷新索引和详情；删除仅移除关系，不删音频。
- `playlist-cover:*` typed IPC 走 API/store，再由 main `playlistCover/coverUploadManager.ts` 组合 Repository create/update 和本机私有状态事务；renderer 只能提供受管 assetId、表单和 identityRevision，不能指定账号、磁盘路径或 JWT。列表返回仅附加本机 preview/status，不持久化到歌单公共 payload 或 sync。
- `coverAssets.ts` 通过系统选择器收 JPG/PNG/WebP，校验扩展名、魔数、32MiB 原图和解码像素上限；main 复用 `imagePolicies.playlist` 重编码为最大 1024px/500KiB JPEG 去附带元数据，存 `covers/playlists/<UUID>.jpg`。renderer 获得受管 ID 与预览 Data URL，不读磁盘。取消草稿不创建上传任务，不删除共享/原图。
- 私有 `main/private/playlist-cover-assets` 与 `main/private/playlist-cover-jobs` 保存账号归属、playlistId、editGeneration、expectedLocalCover、assetId、编辑时间与有界重试检查点；不存上传 token/key/JWT，不新增 schema。未关联歌单保留本机图，不自动搬给登录账号。用户明确确认导入时，在导入事务内为新歌单复制私有封面引用、独立账号/歌单/上传代次，并显式授权新账号读取共享受管副本；源 guest 原件及其引用保留，不直接删除共享图片。重启、身份变化及每分钟网络恢复检查只恢复当前账号，最多 3 次自动尝试后需用户重试，不热循环。
- `coverClient.ts` 沿用 requestSystem/unwrapResponse 与 main 捕获会话，请求 token→七牛实际直传→complete，核对 userId/playlistId/editGeneration/uploadId 与真实回执；401 保留失败项及会话，不调用失败会清会话的刷新入口、不降游客。每个 await 后检查身份/封面代次，停机停止回写。
- uploadId/上传已完成/ready DTO 分别持久化；上传后未 complete 可幂等续 complete，ready 但引用未落库可重试短事务。引用更新与 outbox、本机状态原子提交；尚未引用的迟到上传留 Server 七天生命周期回收，不复活被替换/自动封面/删除的状态。已上传资源同步400时，编辑弹窗可用本机副本显式解绑重传（生成新 outbox）或恢复默认。
- 上传引用的 outbox 沿用该封面代次最近真实用户编辑时钟（含同机后续改名/曲目修改），不能使用上传完成时刻压过他端编辑；Repository 原子维护 row/outbox/私有 editedAt，同设备远端回声不推进该时钟。每次明确本机图/默认/预设切换都生成或取消私有代次，资源/预设互斥清 null；本机图在公共歌单中 cover 为空，私有 fallback 不被同设备空 cover 回声/快照抹掉。实际应用其他设备更新时对照 deviceId/clientUpdatedAt 与本机编辑时间，较新明确恢复默认即使同为空 cover 也撤销旧上传；公共封面指纹变化同样阻止晚引用。
- `playlist/playlistCover.ts` 解析 PM 相同逻辑预设 local_chill/focus/gaming/jazz/pop/workout（PC 使用自身矢量资源），普通自建歌单 KG 模板也按调用尺寸解析；卡片 480、详情 720，远程图加载失败回退本机副本。最后一首实际新增歌曲的自动封面规则始终生效，重复项不参与，LOCAL/无图保留原图；有有效远程图则清资源/预设使旧上传指纹失配。

## PC 下载管理四分区 UI（P5c）

- `MineLocalSongsPanel.vue` 与 `MineDownloadPanel.vue`（合并自原 `localDownload.vue`）分别承载本地歌曲与已下载歌曲/正在下载/下载记录；任务列表只读 typed main 快照，未完成与全部历史分别展示，不再通过旧负数 records id 操作文件。轮询按面板挂载引用计数串行执行、卸载停止，错误保留可重试提示。
- `components/download/DownloadTaskList.vue` 负责九种中文状态、字节/速度/进度与单条操作；勾选按 taskId，搜索不丢筛选外选择。全部暂停/继续和清除全部覆盖 main 全集，与搜索过滤无关；PROCESSING 禁止中断。
- 暂停任务的“更换目录（从零开始）”只传 taskId 调用 main `selectDownloadTaskDirectory` 系统选择器；取消返回 null 不报成功或失败。选定后保持暂停并明确提示零起点，其他入队配置不变，再由用户继续下载。
- `DownloadRecordDetail.vue` 仅传 fileId/taskId 查询真实详情、定位/打开可信目录及修复；可信时长来自 file.durationMs，不推断历史未知时长；字段有效才展示并支持复制，修复失败保留错误提示。
- `DownloadDeleteConfirm.vue` 统一 AppModal，先 main preview 冻结范围，默认仅记录，勾选物理删除再二次明确确认。执行消费 previewId，分别展示 recordsRemoved/filesDeleted/sharedSkipped/occupied/failed/notExecuted；扫描歌曲经可信索引 lookup 的旧 store 入口，保留失败与占用/共享记录并可重新确认重试，不传任意路径给系统执行。
- 本地/下载 SongList 传完整歌曲源和 search-key，使用 local/download batch-context 与独立 key 隔离选择；行播放保留 append 行为，批量移除不受后续筛选变化影响。
- `settingStore.local.downloadConcurrency` 默认 2，持久化归一为 1–5 整数；LocalSetting 歌曲下载组可调整，并由 main 在后续排队调度读取。目录/四种命名/标签/封面/内嵌歌词及 off/word/line/all 外置歌词仍保留，文件配置只影响新入队任务。

## 多音源、云盘下载与权限对齐补充（Stage 1.2–3）

- **用户级下载权限与热刷新**：`bootstrap.userPermissions.downloadEnabled`（SQLite `desktop-bootstrap-cache` v11+，默认值 `true`）控制账号级下载开关；账号切换（登录/退出/刷新）调用 `GET /api/config/user-permissions` 轻刷权限，顶栏刷新仅在 `/`、`/playlist`、`/cloud` 触发 `POST /api/config/desktop-startup` 全量热刷新并通过 `system:runtime-config-changed` 同步 `runtimeConfig`、`sidebarMenu` 与启动弹窗门控（旧 Server 返回 404 时由 `systemClient` 按默认全放行回退）。main 侧 `downloadService.ts` 在入队/恢复/执行阶段同步门控，`BatchActionBar`、`ContextMenu`、`MediaDetailDialog`、`PlayerBar`、`ControlPanel`、`DownloadSongDialog` 与 `BatchDownloadDialog` 统一受 `runtimeConfig.downloadEnabled` 约束。
- **边角对齐**：自建歌单标题与描述上限统一为 `50 / 500`（标签保持 PC 独有最多 3 个）；`syncService.ts` 与 `coverUploadManager.ts` 支持推送 400 失效 `coverResource` 查检恢复（有完整本地资产则解绑重排队重传，否则降级默认封面，最多 2 轮）；`HomeAnnouncementDetailModal.vue` 对 `!automatic` 弹窗恢复右上角关闭、遮罩/Esc 关闭与 `@update:show`；`fetchLocalLyrics` 支持读取音频同目录 `.krc / .yrc / .lrc / .txt` 侧车（最大 2MiB），云盘与本地纯文本歌词统一走 `LyricParser.parsePlainText(..., 5000)` 兜底。
- **多音源能力矩阵与动态音质**：共享纯规则模块 `src/musicQuality/musicSourceRuntime.ts` 本地内置 14 个来源的固有能力表，不再根据后端 `capabilities` 限制搜索、播放、歌词、收藏、歌单、歌单分享、QQ 登录等非下载能力，后端仅控制**启用**、**试运行**与**下载**；`musicQualityPolicy.ts` 取消静态 VIP 阶梯默认限档，优先消费 `bootstrap.musicSources.qualities` 并过滤 `apple` 与 `preview` 下载，新增 `getDownloadQualityCandidates` 按同档/降档候选回退并校验 WY `br`/`level` 与 KW `quality` 不静默升档。`PlayListDetailLayout.vue` 与 `MediaDetailDialog.vue` 按 `canMusicSource(..., "share")` 控制歌单分享入口（覆盖 10 个支持在线歌单详情的音源，排除 `local`/`fivesing`/`joox`）。
- **music-service 路由与协议**：`electron/music/musicServiceClient.ts` 接入酷我 `W`（旧接口 2×10 合并翻页至 20 条/页）与 `WN`（`music-service`），两个搜索入口分别请求，播放与下载统一走 WN（`exhigh` 自动映射 `high`）；千千空页向后探查最多 2 页，5sing 3 并发 3.5 秒预算补拉创作者头像封面，咪咕仅持久化/同步 `MIGU_EXTRA_KEYS` 6 个合法字段，搜索分页统一为 20 条/页。
- **下载、播放缓存与 B 站兼容**：`electron/download/downloadUrlResolver.ts` 独立负责 `cloud`（即时取链，`cloud:default`）、KG/WY/KW 与可下载试运行音源下载取链（与 `PlayUrlGetter` / `MediaCache` 隔离）；`main.ts` 在 `session.defaultSession.webRequest.onBeforeSendHeaders`、且 `mediaCacheManager.ts` 与 `downloadTransfer.ts` 均对 `*.bilivideo.{com,cn,net}` 自动注入 `Referer: https://www.bilibili.com/`；`audioPlaybackPolicy.ts` 为 `.m4s` 及无后缀流媒体提供 Howler format hint；`audioMetadataWriter.ts` 对 `.m4a/.mp4/.aac`（如 B 站 DASH fMP4）写入前后备份并在 `parseFile` 校验失败时无损回滚降级为侧车。
- **媒体缓存键与安全边界**：`cacheKey.ts` 保留 `songId` 原始大小写（区分 B 站 `BV...|cid`）并为酷我/试运行音源混入路由与 `serviceBaseUrl` 指纹；`canShareSong` 与 `listenTogetherSong.ts` 严格限制仅 `LISTEN_TOGETHER_ALLOWED_SOURCES`（`kg/qq/wy/kw/cloud`）可进入一起听；`search.vue` 改用短标签 + `trialLabel` 的紧凑 `n-select` 音源下拉框（全局音源显示统一使用短标签，不展示平台中文全称），所有新试运行源严格按能力矩阵裁剪播放/选档/下载/收藏/加歌单/分享入口。
- **意见反馈双向闭环（2026-11-29 重构）**：`systemClient.ts` 的 `submitFeedback` 改走 `POST /api/feedback/v2` 并强制账号 `Authorization`；记录查询 `system:list-feedback` / `system:get-feedback-detail` 仅用账号 JWT（401 刷新一次账号 Token 后重试，`normalizeFeedbackItem` 同时归一化 `replyImages` 绝对地址）。新增 `system:get-feedback-form`（配置下发）、`system:mark-feedback-replies-read`（`{ ids: [id] }`）与 `system:take-unread-feedback-replies`（快照 peek/consume，账号切换和写回失效，必要时分页查询）。
- **反馈未读提醒**：启动聚合 `unreadFeedbackReplies` 写入 `src/store/feedbackUnread.ts`（唯一状态源）；`AppFeedbackReplyPopup.vue` 在专属消息之后、公告之前汇总弹一次（同账号会话只出示一次；弹窗、关闭、查看列表均不标读，下一次启动仅提示仍未读回复）。顶栏在 `HeaderGridMenuEntry` 与 `SleepTimerEntry` 之间按 `total > 0` 条件渲染 `FeedbackUnreadEntry.vue`，无未读完全不渲染。
- **反馈记录页**：`AboutFeedbackHistoryDialog.vue` 由 `useFeedbackHistoryDialog` 统一挂载在 `App.vue`，状态三态（进行中 / 已回复 / 已关闭），详情展示备注、回复文字与回复图片；详情实际打开后仅提交该 ID，确认后更新列表、详情及红点，marked=0 查询详情核实，失败保留未读可重试。
- **三方账号校验与 24h 自动刷新**：`cookieService.ts` 对 KG（502/无效状态）与 WY（`/user/account` `code=301/401` 或空 `userId`）区分 `valid / expired / unchecked`（过期与断网均不删 Cookie）；手动 KG 刷新强制执行 `/login/token`，WY 刷新调用 `/login/refresh` 并仅合并响应 `data.cookie` 中的 `MUSIC_U`；新增 24 小时自动刷新开关与尝试时间/结果持久化（`cookie-auto-refresh-state`），`main.ts` 显窗后执行到点自动刷新，`AllAccount.vue` 与 `MineAccountCards.vue` 展示失效标签、单源刷新与自动刷新状态栏。
- **内嵌网页错误覆盖页与原位重试**：`WebPage.vue` 与 `Discover.vue` 统一接入 `src/utils/webViewError.ts` 与 `src/components/common/WebViewErrorOverlay.vue`（严格使用主题语义变量）；网络、HTTP >= 400 或 20s 超时故障时保留 `<webview>` 挂载并以覆盖页遮罩展示原因，重试期间维持覆盖页可见并原位导航/重载，直至 `did-finish-load` 成功（过滤 `pendingAttemptFailed` 避免 Chromium 错误页闪回）再平滑显露内容。

## KG/WY/QQ 三源歌手主页、专辑详情与本地收藏歌手（2026-12-09）

- **严格三源边界**：歌手主页、独立专辑详情、搜索「歌手」类型与歌曲「查看歌手」入口仅开放 `kg / wy / qq` 三源（同时遵循运行时 `search` 能力开关），严禁包含汽水（`soda`）或其他试运行音源。所有公开读取走现有普通转发（`requestSignedGateway` / `resolveMusicServiceBaseUrl("qq", "search")`）与 `publicRequestCache`，不修改 `music-service` 或 `server/`；WY `artist/follow/count` 含账号态，仅实时读取 `fansCnt` 不入公共缓存；QQ 百科 XML 解析严格拒绝 `<!DOCTYPE` / `<!ENTITY`。
- **网络层与 IPC**：领域模型集中在 `src/types/artist.ts`，网络适配位于 `electron/music/artist/`（`artistMappers.ts` / `artistResolver.ts` / `artistRepository.ts`），IPC 独立注册于 `electron/ipc/artistIpc.ts` 并在 `preload.ts` / `src/types/electron.d.ts` 暴露最小 typed API；`Song` 末尾向后兼容新增可选 `artists?: ArtistRef[]`，在 KG/WY/QQ 搜索与歌单转换源头及归一化链保留同源歌手 ID。跨源切源仅精确同名匹配并按同源热度排序，无精确同名时保留原页并提示，命中多位同名提供切换入口。
- **本地收藏歌手（SQLite Schema v12）**：`electron/database/favoriteArtistsSchema.ts` 幂等建表 `favorite_artists`（主键 `(account_id, source, artist_id)`），`FavoriteArtistRepository` 经 `captureAccountLibrary()` 实现游客与登录账号隔离，纯本机持久化，严禁写入 `sync_outbox` 或触发云同步。
- **页面与入口**：新增 `/artist/:source/:id`（`ArtistProfileView.vue`，Hero 头部 + 三源切源下拉 + `歌曲 / 专辑 / 百科` 三 Tab + QQ 6 档创作角色 + 页内筛选已加载项）与 `/album/:source/:id`（`AlbumDetailView.vue`，独立专辑详情不伪装为歌单），复用 `SongList`、`playbackCommands.ts` 与基于 `AppModal.vue` 的 `ArtistPickerModal.vue`；`search.vue` 按顶栏所选音源搜索，支持单曲、歌单和歌手类别；`ContextMenu.vue`、`MainPlayer.vue` 与 `favorite.vue`（新增「收藏歌手」Tab）接入对应入口。验证命令：`pnpm --dir yixi test:artist`、`pnpm --dir yixi test:theme`、`pnpm --dir yixi build:t`。

## 本地词图、个人/共享云盘和三方账号（2026-12-09）

- `pisamusic.db` Schema v13 的 `local_lyric_match` 是独立本机手动记录，按可信本地歌曲 ID/规范路径识别，不进 `sync_outbox`，不改音频和侧车。播放读取优先级：手动匹配 > 原侧车 > 自动匹配；保存/解除触发当前同曲歌词重新读取，保留翻译/音译。歌曲列表的匹配菜单仅对本地歌曲开放。
- 主播放器歌词区右侧放大镜及右键「匹配歌词」复用歌词匹配 Modal。Schema v14 的 `online_lyric_match` 按原音源和歌曲 ID 持久保存在线手动匹配，播放优先读取本机记录并按歌词内容识别格式。Modal 的「恢复原歌词」删除对应记录并热重载；匹配仅影响播放歌词，保留原音频和下载歌词流程。
- 主播放器歌词右键菜单始终传入数值坐标。当前曲目手动匹配优先采用播放器实际时长并换算成毫秒，缺失时使用可信曲目时长。未知或疑似秒数残留的在线时长不参与候选差值判断，列表、预览及确认弹窗共用同一规则。
- 本地批量词图按账号/设备保留任务和单曲检查点，KG/WY 原生直连、1–3 并发，429 共享退避，暂停/取消在在途请求检查点生效，重启恢复暂停任务。人工确认保留 MANUAL、原音频及已有侧车；清理仅删除 AUTO。个人云盘上传、批量词图统一由 `electron/core/releaseFeatures.ts` 控制，打包版默认关闭，主进程 IPC 同时校验。匹配封面以本机压缩资源保存，不覆盖内嵌封面。
- `MineCloudPanel.vue` 复用 SongList/ContextMenu，当前页搜索、排序、多选删除，上传队列按源/账号隔离、内存维护，暂停与取消不强行中断已发出的单文件上传；私有 `pc:` 禁止公共缓存/同步/公共下载队列/一起听。共享云盘搜索和投稿历史使用 v2 `list,total,offset,limit,hasMore`。
- QQ 校验与刷新经 QQ Python 私有网关请求（X-Music-Credential、no-store、不记录凭据），刷新后校验账号一致及有效性再原子替换；过期/断网保留原凭据。QQ 加入 24 小时自动刷新，咪咕/5sing/千千仅显式启用 accountLogin 才开放网页登录，按设备/账号/音源加密隔离；未取得校验结果不得显示有效。QQ 与其他网页凭据不进入通用 KG/WY Cookie 导出接口。
- 进入个人账号时，KG/WY 缺少登录凭据由主进程直接返回状态，卡片显示未登录或过期。缺少凭据的账号不弹未登录提示，无已保存凭据时禁用单独刷新按钮。
- 验收命令：`pnpm --dir yixi test:music-library`、`pnpm --dir yixi test:kg-wy-native`、`pnpm --dir yixi test:theme`、`pnpm --dir yixi build:t`。真实账号登录、云盘读写及桌面交互须独立验收。

- 下载配额 V2：配额快照可选 `deviceQuota` 展示设备共享周期余量及单日硬上限，动态跟随当前有效档位（或后台固定设备配置），不因切换账号清空；普通次数取账号及设备余量最小值，永久次数只受余额和单日硬上限，服务端取链权威裁决。旧 Server 省略该字段时兼容原界面。

- 设备实例 V2：electron/system/deviceInstanceIdentity.ts 在主进程使用 P-256 + Electron safeStorage，启动/重领挑战签名；不将密钥交给 renderer。协议见 [设备实例 V2](../../server/apidoc/device/deviceInstanceV2.md)。
