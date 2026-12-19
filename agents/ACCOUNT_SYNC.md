# 账号、权益与同步

返回[跨模块契约索引](CROSS_MODULE.md)。

## 账号、权益与同步

- 注册、密码/验证码登录、验证码发送及重置密码统一携带可信 Device Token；新账号含验证码自动注册按平台与指纹限制，既有账号登录不受注册数量影响。用户设备关系和注册历史独立；验证码全用途共享用户/设备/IP/联系人双窗口，HTTP 429 返回 retryAfterSeconds，客户端使用 nextSendAt / retryAfterSeconds 倒计时。详见 [账号防刷契约](../server/apidoc/user/authGuard.md)。

- PM 和 yixi 系统账号登录入口异步读取 [`login_page_notice`](../server/apidoc/config/getDynamicConfig.md#登录通知)。两端提取首条有效 `title="1"` 条目作为左上角标题，正文最多展示三行，溢出区域可滚动。无有效通知时隐藏该区域。

- Server管理员与用户JWT均绑定当前数据库的 `installationId`。独立安装的数据库隔离登录态，完整复制保留源身份；升级前不带该字段的旧token需要重新登录，用户DTO与同步协议不变。未安装或复制未完成时业务HTTP/Socket返回不可用，安装流程仅由Admin处理，见[首次安装](../server/apidoc/system/setup.md)。

- 手机端与桌面端账号由外层 `server/` 的 `/api/auth/*` 提供服务，支持邮箱/手机号验证码注册、用户名/邮箱/手机号密码登录、邮箱/手机号验证码登录和 7 天 token 刷新。收藏/歌单同步由 `/api/sync/*` 提供服务，使用账号 `Authorization: Bearer <userToken>` 鉴权并按用户隔离数据；两端同步入口均基于账号登录，账号切换时同步游标必须按账号隔离并重新 seed 本地 outbox；旧同步码绑定空间流程已废弃，不要恢复 `/api/sync/spaces*`。
- 账号资料由 `/api/auth/profile*` 提供服务，支持修改登录名（`username`）、昵称（`nickname`，对应 DB `display_name`）、头像 key 和经新邮箱验证码确认后的邮箱；公开用户字段包含 `id`、`username`、`nickname`、`email`、`avatarKey`、`avatarUrl`、`vip`、`vipExpiresAt`、`createdAt`。登录名与昵称完全解耦：注册时仅填登录名并自动同步初始化 `nickname = username`；登录名全库不区分大小写唯一、禁止含 `@` 与纯 11 位数字，用户自助修改每自然日（UTC+8 00:00 重置）最多 5 次（同值不计次、仅改大小写计次，超限返回 429），管理员修改豁免 5 次限制；本人会话额外下发 `usernameChangesRemainingToday`（公开脱敏 DTO 不下发）；昵称允许重复，各端对外展示优先使用 `nickname` 并兜底 `username`。`vip` 与 `vipExpiresAt` 主要用于客户端内部音质/功能权益判断；允许的前端展示仅包括 Android“我的”页为有效 VIP 在邮箱下显示金色纯到期时间标签，以及 PC Header 昵称尾部的金色斜体方块 `V` 和用户资料页“特权到期时间”，不得扩展展示 VIP 等级、会员名称或其他标识。默认头像由 `avatarKey=default` 共享引用，初始使用 `server/static/account-avatars/default.jpg`；Admin 更换时由浏览器直传七牛/R2 公开图片空间，Server 验证并持久化文件 ID，旧静态路径附版本号并跳转 OSS，客户端下次刷新账号资料时更新缓存键，不影响已上传的自定义头像；自定义头像通过 `/api/auth/avatar/upload-token` 获取七牛 token 后由客户端直传到 `QINIU_PUBLIC_IMAGE_BUCKET` 公开图片空间，用户表 `avatar_key` 记录七牛对象 key，`avatarUrl` 直接返回公开直链；旧的多张内置头像自选功能已废弃，不要恢复。
- PisaMusic 系统账号 VIP 与 KG / WY 第三方音乐账号 VIP 完全分离。系统权益仅存 `users.vip_enabled`、`users.vip_expires_at`：有效 VIP 必须同时启用且到期毫秒时间戳晚于当前时间，公开 DTO 的 `vip` 由服务端实时计算并保留 `vipExpiresAt` 原值；不支持永久 VIP。后台仅可通过 `PUT /api/admin/users/:id` 以 `vipEnabled` 与未来的 `vipExpiresAt` 设置，关闭时必须写入 `0 / NULL`，不要把第三方 Cookie、VIP 字段或展示逻辑混入系统账号。
- 手机端和桌面端启动时如果外层服务不可用、没网或后台关闭 `appAvailable`，应进入本地模式并在主界面给非阻塞提示；设备被封禁仍然阻止进入。
- 桌面端设备上报使用服务端 `desktop_device_info` 表和 `/api/device/desktop/report`，不要复用 Android 的 `device_info` 表；后台通过 `/api/admin/desktop-device/*` 管理 PC 设备。
- 服务协议与隐私政策统一为纯文本，正文中的换行由 Android 原生页面、PC 弹窗和官网按原文显示；服务协议/隐私政策返回 `version`，标题或正文实际修改时递增，重复保存不递增。Android 启动协议接受状态必须绑定版本，PC 启动协议状态同样绑定版本。
- 账号接口：`/api/auth/email-code` 与 `/api/auth/phone-code` 发送注册/登录/重置密码验证码；`/api/auth/register` 支持邮箱或手机号注册；`/api/auth/login/password` 支持用户名/邮箱/手机号+密码登录；`/api/auth/login/code` 支持邮箱或手机号验证码登录，未注册联系人校验成功后自动注册；`/api/auth/password/change` 登录态修改密码；`/api/auth/password/reset` 支持邮箱或手机号验证码重置密码；`/api/auth/refresh` 刷新 7 天 token；`/api/auth/me` 获取当前账号；`/api/auth/profile/email-code`、`/api/auth/profile/phone-code` 和 `PATCH /api/auth/profile` 修改资料或绑定手机号。
- 本人资料和账号会话响应包含可空的 `gender`、`birthday`、`bio`。资料更新保留省略字段，显式传 `null` 清除，分享、一起听公开身份和 H5 脱敏资料均不下发。枚举、日期和签名校验见[更新资料](../server/apidoc/user/updateProfile.md)。PM 与 yixi 的改密表单验证两次新密码相同后提交旧密码和新密码，成功后退出当前客户端的登录态。见[修改密码](../server/apidoc/user/changePassword.md)。
- Admin 管理账号临时封禁、永久封禁和解封。账号鉴权按状态及到期时间实时判定。登录和受保护接口返回 `403 / ACCOUNT_BANNED`；启动聚合保留旧客户端可识别的 `account.status=expired`，可选 `account.restriction` 告知原因和到期时间。见[账号状态](../server/apidoc/admin/userAccountStatus.md)。
- 同步接口：`/api/sync/changes` 通过账号 token 拉取/推送增量，DTO 以 PC 端 `Song` / `CommonPlaylist` 字段为准；旧同步码创建、加入、重置和解绑设备接口已移除。
- 歌单同步扩展统一使用 `sortOrder?:number|null`、`coverResource?:{resourceId:string}|null`、`coverPreset?:string|null`；缺字段保留、null清除，基础字段仍覆盖，delete不合并。排序同位按外层权威version再trackKey；封面类型切换显式清互斥字段，旧端仍读取cover。服务端在同步同一用户事务内校验资源本人归属、ready状态与对象可引用性，将cover规范化为权威公共URL并更新共享引用；失败整批回滚。
- 用户歌单封面使用 `/api/playlist-covers/upload-token`、`/complete`、`/:resourceId`，仅本人JWT访问。会话绑定用户/歌单/编辑代次，真实JPG/PNG/WebP不超过5MiB，完成先核验对象和图像信息，只产生资源、不提前改歌单。`file_records`为唯一对象账本，资源/引用见Server Schema v5；最后解除引用或未引用完成满七天且上传Token过期后才认领回收。deleting不可重新引用，失败留账重试；Admin删除与账号硬删除不得绕过引用和保护期。接口DTO见[封面契约](../server/apidoc/playlistCovers/overview.md)。
- Admin 压缩受管歌单封面时保持文件 ID 和封面资源 ID，并通过歌单快照和增量同步发布新 URL。切换成功后原对象仅作为压缩备份，可由管理员立即删除。
- LOCAL仅同步自建歌单安全占位：source=local，id为deviceScopeUuid:localSongUuid，urlParam=id，itemKey为playlistId|local:id；私有播放ID与文件映射留客户端，不传真实绝对路径/盘符路径/UNC/URI/歌词/Token/临时链接；公开元信息允许普通斜杠或反斜杠（如AC/DC），不得要求改写名称。新LOCAL发送可选durationMs（非负有限毫秒），消费端优先它并显式转换本机单位；duration仅保留旧字段兼容，不猜或改变在线旧payload的duration单位。白名单及长度见[推送契约](../server/apidoc/sync/pushSyncChanges.md#歌单扩展与-local-占位p1)。
- PC schema 9 和 PM V15 起使用账号复合歌单/收藏关系，旧无归属数据保留在未关联区；登录不自动 seed 全库，显式确认导入创建新 UUID 账号歌单副本并保留原件。账号 pending 长期分区保留；favorite_playlist.favoritedAt 与 favorite_song 同为可选关系毫秒时间，不因旧端缺字段重置已知时间。
- 两端用户封面均先保留私有本地图再排队上传（PC main 私有 settings、PM V16 私有队列表），公共 payload 不含本机位置。上传完成沿该代次最近真实用户文档编辑时钟发送引用，不以上传完成时刻压过远端新编辑；同设备空图回声保留 fallback，其他设备权威新默认图撤销旧代次。失效资源允许从本地图重传或恢复默认，云对象只由 Server 生命周期回收。
- 自动封面两端只看最后一首真正新增歌曲：最后项为 LOCAL 或无有效远程图时保留旧封面，不向前寻找；重复项不参与选择。此边界经用户在本轮实施时进一步确认。
- 父歌单delete同事务派生所有存活曲目墓碑；最终父墓碑阻止迟到/同批子upsert，不依赖输入顺序。派生日志各占权威version，并使用父opId与实体身份确定性派生的独立opId。accepted/skipped仅计输入，不能据push版本推进pull游标。
- 收藏歌曲同步 payload 可选 `favoritedAt`（毫秒时间戳），表示收藏关系的创建时间；新增和 seed 从持久化记录取值，下行用于排序，缺失兼容旧端。元数据更新不得无故重置收藏时间。
- PM 的咪咕收藏可通过 `musicServiceExtra` 同步稳定取链字段；服务端保留旧客户端省略的字段。PC 当前收藏界面仅展示已接入的音源。
- 新端以 `protocol=2` 拉取同步；`mode=delta` 按实际返回的日志版本推进游标，不能直接跳到账号全局 `version` 或 push 返回版本。`mode=snapshot` 必须完整收集同一 `snapshotVersion` 的全部分页后再对账，版本变化时重启；快照含有的项更新、本地多余且无 pending 的项移除，未完成分页不能删除本地数据。同账号同 key 的本机待同步操作优先。
- 上行支持可选 `baseVersion`（实体已知最近 `server_version`）与服务端 `serverTime` 对齐的 HLC 时钟：`baseVersion >= item.server_version` 判定为因果快进，并发冲突（`baseVersion < item.server_version`）仍按 `itemKey` 集合独立合并 + LWW 裁决并返回 `appliedItems` / `rejectedItems` / `conflicts`；客户端须将同步水位、实体版本表与本地操作日志持久化到 SQLite（`pm` DB v18 / `yixi` Schema v11），同账号登出保留水位与已 seed 状态（避免重登全量 re-seed 用当前时间复活云端删除），首次 seed 沿用本地持久化历史时间。
- 服务端兼容旧端 `changes` 字段；旧端无快照能力声明时，日志不足需返回可完整消费的兼容快照。回声过滤只应用于 delta，快照必须包含本设备来源的权威状态。设备标识使用稳定持久化身份，不能以厂商和型号作为去重身份。
- Android“删除全部数据”只清本机，不删除云端；同时清理本机 pending 并将当前账号游标重置到 0、保持无需重新 seed，下次同步可恢复云端数据。收藏备份 ZIP 继续使用 `loveList.json` 条目，由 SQLite 按需生成，应用不再维护该文件的运行时镜像。

### 歌曲列表排序（2026-12-15）

- 自建歌单按账号及歌单 ID 隔离，“我的收藏”按账号隔离。两端从同一排序结果生成详情、批量页、搜索和新播放队列。调整列表不重排正在播放的队列。扫描曲库、分组与未登录数据仅本机保存。
- `default` 保留原始顺序，`manual` 按稳定歌曲键的顺序排列，已移除键忽略，新增项按原始顺序追加。`title_asc/title_desc/artist_asc/artist_desc` 按歌名或歌手排序，中文拼音、英文忽略大小写，主字段同值时按另一字段升序、稳定键升序。切换模式保留上次手动顺序。只有实际移动才基于当前完整排序覆盖手动顺序，筛选时禁用拖动。
- 同步复用 `/api/sync/changes`。GET 带 `librarySort=1`，收到 `data.librarySort=true` 才可推送排序；升级首次启用按账号完整拉取。新实体 `library_sort`，键为 `favorites` 或 `local:<playlistId>`。载荷 `{mode, orderedKeys?: string[]}`，省略数组时服务端保留原顺序，空数组清空手动记录。歌曲键为协议 `source:id`，自建歌单内的 LOCAL 只传 `local:<deviceScopeUuid>:<localSongUuid>`，LOCAL 收藏仅在本机保留位置。
- 排序按列表独立使用现有 opId、baseVersion、服务端版本与 LWW。大列表先以同一设备、opId、itemKey 分批上传 `library_sort_part`（每次仅一条，载荷 `{index, orderedKeys}`，索引从 0 起），最终 `library_sort` 使用 `{mode, partCount}` 代替数组。所有分块到齐才一次性发布版本，失败从第 0 块重传。父歌单删除同时删除其排序。排序不改原歌单曲目 sortOrder、收藏时间或封面。



## 故障上报与听歌统计

- 听歌足迹元数据 V2：V1 协议增加可选 coverUrl，Server Schema v40（片段和曲目封面及快照时间）；缺失/非法封面不影响统计，旧事件重试不得重复累计，非空有效新封面按片段结束时间更新。仅允许已知 KG/WY/KW 公开图片 CDN，不上传本地/私有资源或签名地址；/tracks 与 /insights.topTrack 同步返回，客户端旧数据或加载失败显示占位。

- 故障上报统一使用加密 `POST /api/fault-reports`：Android `playback_fault_logs` 以 `scene=play_url` 上报 KG / WY / KW 取链和播放器失败；PC `network_error_records` 以 `scene=desktop_network` 上报经过脱敏的主进程网络错误。两端均允许匿名提交，有效账号 token 只绑定用户 ID，成功后只按本批日志 UUID 精确标记；服务端 `fault_reports` / `fault_report_logs` 按客户端日志 UUID 去重，并通过 `platform/arch` 区分 Android 与 PC。后台 `/api/admin/fault-reports` 支持两种场景筛选、详情、`pending` / `processed` 状态流转、单条 JSON、批次 ZIP 和级联删除。
- 听歌时长与等级模块：服务端 `server/src/routes/listening.ts -> services/listeningService.ts -> db/listeningStore.ts` 保存不可变播放片段，并通过 `/api/listening/fragments/batch`、`/summary`、`/tracks` 提供账号级上报与查询；用户 ID 只取 User JWT，批量上报的设备 ID 只取必填 `x-pm-device-id`，V1 请求固定 `schemaVersion=1`、`platform=android|desktop`，不得携带播放器框架或本地路径等平台实现字段。时间统一为毫秒半开区间 `[startedAtMs, endedAtMs)`；权威总时长是同一用户所有设备、所有歌曲区间的并集，单曲统计是同一 `source + songId` 跨设备区间的并集，故单曲时长之和可以大于总时长。等级不写入用户表，后台 `/api/admin/listening/levels` 以 `expectedVersion` 乐观并发整组维护整数分钟闭区间：第一档从 0 开始、相邻档 `next.minMinutes=previous.maxMinutes+1`、只有最后一档为 `maxMinutes=null`，默认仅 Lv 1（0 分钟至无上限）；用户等级按 `floor(totalMs / 60000)` 动态推导。Android 与 PC 已接入同一 V1 契约，采集、补传与展示细节分别见 `pm/AGENTS.md` 和 `yixi/AGENTS.md`；不得再将其描述为尚未接入。
