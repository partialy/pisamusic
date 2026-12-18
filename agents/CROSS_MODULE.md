# 跨模块契约

本文件是客户端、Admin、Server 共同遵守的协议约束，只在修改相关接口或业务流程时按对应章节读取。各端实现细节保留在自己的 AGENTS.md，不要求日常任务通读本文件。以下源码路径均相对仓库根目录；接口详细定义见 [服务端接口索引](../server/apidoc/index.md)。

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

## 发现页与业务 H5

- PM/Yixi 共用动态宿主代理契约：[H5 通用宿主 API 代理](../server/apidoc/config/h5ApiProxy.md)。Admin 按 HTTPS Origin、精确路径、GET/POST、凭证模式及查询参数配置权限；客户端通过可信系统服务获取策略，缺失或过期拒绝，不接受 H5 提供的目标 URL 或凭证。原生 bootstrap 不对 H5 开放；新增 H5 专用业务数据接口统一使用 `/api/v1/biss/**`，由 Server 同源注册路由和 Manifest，Admin 支持枚举选择和手动填写；Manifest 不自动授权，已有接口不迁移。H5 页面 Manifest v2 的 `apiCalls` 登记实际调用的精确方法、路径及固定查询限制；Admin「业务页面 → 查看接口」用 Server 清单确定推荐鉴权，使用版本化白名单保存机制快捷授权当前正式 HTTPS 业务域名。

- Admin 通过「运营与增长 → 客户端展示 → 发现页配置」发布 PM 与 yixi 共用的原生布局，包含 9 个模块的显隐和排序、运营内容，以及[统一动作和红点配置](../server/apidoc/admin/discoverLayout.md)。两端读取 [发现页接口](../server/apidoc/config/getDiscover.md)的 `nativeLayout`，配置不可用时使用内置布局。
- `url`、`updatedAt`、`businessH5` 继续供旧版 WebView 发现页消费。`businessH5` 标识可接宿主的 HTTPS 业务页面，PM 使用来源限定的 WebMessage，yixi 使用桌面 WebHost。业务域名与 Admin「H5 配置 → 业务页面」的配置对齐，未配置时可使用官方站点的 `/h5`。

- KLAUTO 侧栏入口由 Admin「侧栏菜单 → 内置入口控制」配置。双端从启动快照或[侧栏菜单接口](../server/apidoc/config/getSidebarMenu.md)读取 `builtinItems` 中的 `kl_auto`，仅在在线模式且配置显式启用时展示。旧配置或旧服务端缺少该项时默认隐藏。

## 公告、内容排版协议（PMDoc v1）与专属消息

- **统一内容协议 `PMDoc v1`（2026-12-17）**：全仓系统公告、联系我们、常见问题（FAQ / Q&A）及站内通知统一采用 `shared/pm-doc/schema.json` 定义的两层扁平 AST（`{ schemaVersion: 1, blocks: [...] }`），内置 6 种秩序语义色（`brand` / `emerald` / `amber` / `violet` / `rose` / `muted`）、行内样式与动作/HTTPS 外链、图片、小标题、列表、提示卡片（`callout`）、摘要信息卡（`kv_card`）、跳转按钮组（`action_bar`）与分割线；未知未来块客户端静默跳过。Server V48 迁移（`pmDocV48Migration.ts`）就地将存量公告/联系我们/FAQ 升级至 `PMDoc v1`；Admin 统一使用 `components/pmDoc/PmDocEditor.tsx`（Tiptap v3 无头内核 + `PmDocPreview.tsx`），Yixi 桌面端统一使用 `components/pmDoc/PmDocViewer.vue`，PM Android 统一使用纯原生 `cn.partialy.pm.pmdoc.PmDocRenderer`。
- **全仓统一站内通知中心（2026-12-18）**：Server Schema V49 新增 `notification_templates`（15 套内置预置事件模板，支持后台自定义覆写、恢复默认与通过 `PATCH /api/admin/notifications/templates/:code/enabled` 一键启停单事件自动发信）、`notification_campaigns`（管理员指定用户/VIP/全员群发批次）与 `user_notifications`（账号级收件箱，带 `(user_id, dedupe_key)` 幂等唯一去重与管理员软删除）；冷启动聚合（Android / Desktop）直接下发 `notifications: { unreadCount, latestAt }`；客户端仅通过加密 `/api/notifications/*`（`summary`、分页列表、详情自动已读、单条/分类全部已读）消费，禁止用户侧删除通知；已接入云盘投稿审核、萤火计划奖励结算/审核反馈/凭据失效停用、批量权益发放、VIP 变更、意见反馈回复、问答答复/评论回复、下载权限变更、联系作者禁言/解禁与账号解封等 15 类事件钩子。Admin 在「运营与增长 → 发布与内容 → 通知中心」（`/notifications`）统一管理事件开关/模板、定向群发、发送记录（支持删除批次并连带软删除关联用户通知）与用户通知明细（支持检索与单条删除）；Yixi 顶栏铃铛角标 + 右侧抽屉（`NotificationCenterDrawer.vue`）与 PM 侧栏/「我的」页顶栏铃铛入口角标 + 原生全页列表/详情（`NotificationCenterActivity`）均复用 `PMDoc v1` 渲染器，并通过统一动作协议 `open_page?page=notifications` 直达。
- 系统公告存储在 `announcements`，通过 `enabled` 控制客户端是否拉取；停用只是不返回公开公告列表，不删除公告或历史回执。客户端确认公告后通过加密 `POST /api/announcements/:id/read` 提交已读，使用设备上报返回的 30 天 `messageToken` 作为 `x-pm-device-token`，可选绑定 User Token；回执记录用户与设备公开快照，后台通过 `/api/admin/announcements/:id/reads` 分页查看，禁止使用原始设备 UUID、设备 ID 或 token 作为客户端凭据。
- 公告列表与冷启动统一按协议上限、平台和 App 版本匹配，旧客户端默认协议 V1。V2 支持前往动作、正文样式和自动弹出倒计时，字段见[公告 API](../server/apidoc/config/getAnnouncements.md)。
- 专属消息统一存储在 `server` SQLite 的 `direct_messages` 表；每条消息只可指向一个接收方（账号、Android 设备或桌面设备）。后台用 `/api/admin/messages` 发送和分页查看，客户端用加密的 `/api/messages/unread`、`/api/messages/:id/read` 读取与确认。未读查询合并有效账号与当前设备的消息，`read_at` 是唯一权威已读状态；不要新增客户端永久已读表。设备消息只能使用设备上报返回的 30 天 `messageToken` 作为 `x-pm-device-token`，不得传或暴露原始设备 UUID。
- 管理后台支持通过加密 `DELETE /api/admin/messages/:id` 删除用户、Android 设备或 PC 设备留言；删除为硬删除，不提供客户端撤回语义，前后端接口文档同步维护。

## 发布、更新与云盘

- PM 音源能力与取链路由由 Admin 音源配置发布，下发 `bootstrap.musicSources`，并从同一配置生成旧 `bootstrap.endpoints` 和 `bootstrap.musicService.enabledSources`。W（原接口）与 WN（music-service）分别请求搜索，歌曲身份共用 `kw`，播放和下载统一由 WN 取链。PM 使用每源 `trialLabel` 和 `musicSources.qualities` 展示试运行标签及音质。旧客户端可忽略新增字段。新下载在配额事务中先校验音源能力，已受理批次保持幂等。[启动配置协议](../server/apidoc/config/getBootstrap.md)。
- Android 和 PC 播放及下载统一走 Server 取链代理，共享媒体地址缓存。每次成功下载取链均独立扣次（含重签、同任务与缓存命中）；预检不扣次，旧本地任务缺批次时重新预检。不保留旧接口及直连回退。见[取链代理](../server/apidoc/music/playbackProxy.md)。
- 官网发布信息支持 Android / PC 双端配置，推荐接口为 `GET /api/config/releases`；旧 `GET /api/config/check-update` 必须保持 Android 更新信息兼容，不要改成多端结构。
- PC 自动升级使用 `electron-updater` 的 generic feed，服务端公开 `/api/config/desktop-updates/win32/x64/latest.yml` 和同目录文件下载入口；自动更新资源统一存储在 `file_records` 表，由后台上传 `latest.yml`、安装包 EXE 和可选 blockmap 后启用，不要手写 `latest.yml`。
- Android 首页第二个 Tab 固定为“云盘”，PC 桌面端左侧导航在“收藏”与“我的”之间固定为“云盘”Tab；双端均通过外层 `server` 的 `/api/cloud-music/*` 浏览、搜索和播放独立 `cloud` 音源；列表分页固定每页 20 条，音质只有 `cloud:default`。`active` 可播放，`disabled` 只允许搜索和查看；客户端实际播放、切歌和下载前即时获取签名 URL，不把临时 URL 写入收藏、歌单、分享、播放状态或持久缓存。云盘歌曲支持一起听，使用 `source=cloud` 与稳定 UUID 作为歌曲身份，各设备独立签发播放地址，房间歌曲及队列不得携带临时播放 URL 或本地路径；LOCAL 音源仍禁止一起听。

- 云盘投稿按[对象存储协议](../server/apidoc/storage/overview.md)直传并走既有审核。音频始终私有，新封面和歌词公开；下架停止新取链，已发音频签名按原有效期过期。封面确认时以服务端识别的图片类型为准，歌词支持 LRC、TXT、KRC、YRC。播放 KRC 时，客户端通过 `lyrics-url?includeText=1` 获取服务端解码的逐字歌词，响应保留原有签名地址。见[云盘投稿接口](../server/apidoc/cloudMusic/submit.md)和[歌词取链接口](../server/apidoc/cloudMusic/getLyricsUrl.md)。

## 扫码、音乐分享与一起听

- 一起听二维码统一编码 `https://pisamusic.partialy.cn/scan?type=listen-together-join&roomId=<房间号>`；Android App 与 `yixi/` 桌面端同时识别 `pisamusic://scan` Scheme。官网 `server/frontend/public/scan/` 负责浏览器唤起、复制房间号及安装后继续加入引导，`public/download/` 只按 Windows / Android 设备类型跳转官网并推荐对应下载项，不直接下载安装包；有效邀请参数需要贯穿下载页并可返回 `/scan/` 继续加入。
- 歌曲 / 歌单分享同样走统一扫码外链入口：二维码内容为 `https://pisamusic.partialy.cn/scan?type=music-share&uuid=<uuid>`，App 唤起为 `pisamusic://scan?type=music-share&uuid=<uuid>`，不要新增 `pisamusic://share` 或顶层 `/share` 分发路径。服务端接口挂载 `/api/shares`：`POST /api/shares` 走系统 AES-GCM 加密并要求账号 `Authorization`，创建或复用 `share_records` 记录；同一分享人、类型和 `subject_key=<source>:<id>` 的有效分享只保留一条 uuid，不同分享人各自独立。`GET /api/shares/public/:uuid` 是公开明文读取接口并递增访问次数，仅 `/api/shares/public/*` 允许进入明文白名单。官网 `server/frontend/public/scan/` 同时承载一起听和音乐分享展示。
- 扫码单曲分享可跳转 `/listen/?share=<uuid>` 网页试听；浏览器只以公开分享 DTO 中的 `wy` / `kg` / `kw` 单曲作为播放输入，歌单、云盘和本地歌曲仍走客户端。
- 一起听歌曲身份只允许 `listen:change_song` / `CHANGE_SONG` 改写；`PLAY`、`PAUSE`、`SEEK`、`ENDED` 必须携带当前 `songRef { source, id }`，服务端发现与 `room.song` 不一致时返回 `applied=false` 且不得修改版本、进度或广播。切歌使用 `transitionId` 关联成员命令、房主执行、广播与 ACK，`CHANGE_SONG` 同时携带 `queueItemId` 作为房间队列当前指针的权威标识。

## App 推广与归因

- 分享来源支持权威设备Token的 `android` / `desktop`，不同来源的相同设备ID隔离查询；Admin的 `deviceKind=all|android|desktop` 同时作用于列表、汇总、趋势和CSV。分享来源与实际Android/Windows下载平台独立，不能把PC分享码的所有下载都算PC下载。
- PC通过main的 `system:get-app-share` 请求上述原接口，renderer无JWT/设备Token。设备与账号/游客复合缓存仅在main内存保留，不跨身份复用；每次打开重新校验，离线同身份缓存标为未校验并禁用二维码/复制。401只做一次合法身份恢复，不移除凭据降游客；关闭/身份变化丢弃迟到响应。Header与关于共用App推广弹窗，和音乐分享弹窗独立。

- App 推广分享与歌曲/歌单分享独立：配置存于 SQLite 单条 `app_share_config`，获取入口仍为 `GET /api/config/app-share`。旧无设备凭证请求返回通用配置；新版通过 `x-pm-device-token` 和显式账号 Authorization 绑定设备与账号（游客独立），幂等获取六位 Base62 短码，不新增获取链接接口，认证失败不得降级游客。响应 `private, no-store`，新增 `shareCode` / `trackingEnabled`，原 `qrCodeText` / `copyText` 由服务端统一渲染专属链接。管理员通过 `/api/admin/app-share` 保存配置和上传图标，二维码地址仅允许本站 HTTPS `/app-share/`，禁止手填 code。图标核验后登记 `file_records`（`usage_type='app-share-icon'`），保存才切换引用，当前图标禁止删除。Android 按账号和设备隔离缓存，首次获取前禁用二维码、复制和系统分享，关闭或身份变化时丢弃迟到响应，不引入微信/QQ SDK。
- App 推广追踪独立使用 `app_share_records`、`app_share_visits`、`app_share_downloads`、`app_share_daily_stats` 四表；只有 `/app-share/` 页面成功上报 `/api/app-share/visits` 才计 PV/日 UV，`/download/`、首页、音乐分享和一起听不计推广访问。公开短码校验为 `/api/app-share/public/:code`；明文白名单只开放这两个浏览器接口，管理接口仍需 JWT 和加密。官网下载原入口 `/api/config/download/:platform` 在成功跳转时追加推广下载触发，显式 code 优先（无效码禁止回退 Cookie），否则使用 7 天签名 Cookie 的最后有效触点；不向外部安装包地址透传 code。下载触发不等于安装、注册或邀请成功。主记录和日报长期保留，明细按分析保留期清理；全站日 UV 单独去重，跨天汇总称累计日 UV。

## 故障上报与听歌统计

- 听歌足迹元数据 V2：V1 协议增加可选 coverUrl，Server Schema v40（片段和曲目封面及快照时间）；缺失/非法封面不影响统计，旧事件重试不得重复累计，非空有效新封面按片段结束时间更新。仅允许已知 KG/WY/KW 公开图片 CDN，不上传本地/私有资源或签名地址；/tracks 与 /insights.topTrack 同步返回，客户端旧数据或加载失败显示占位。

- 故障上报统一使用加密 `POST /api/fault-reports`：Android `playback_fault_logs` 以 `scene=play_url` 上报 KG / WY / KW 取链和播放器失败；PC `network_error_records` 以 `scene=desktop_network` 上报经过脱敏的主进程网络错误。两端均允许匿名提交，有效账号 token 只绑定用户 ID，成功后只按本批日志 UUID 精确标记；服务端 `fault_reports` / `fault_report_logs` 按客户端日志 UUID 去重，并通过 `platform/arch` 区分 Android 与 PC。后台 `/api/admin/fault-reports` 支持两种场景筛选、详情、`pending` / `processed` 状态流转、单条 JSON、批次 ZIP 和级联删除。
- 听歌时长与等级模块：服务端 `server/src/routes/listening.ts -> services/listeningService.ts -> db/listeningStore.ts` 保存不可变播放片段，并通过 `/api/listening/fragments/batch`、`/summary`、`/tracks` 提供账号级上报与查询；用户 ID 只取 User JWT，批量上报的设备 ID 只取必填 `x-pm-device-id`，V1 请求固定 `schemaVersion=1`、`platform=android|desktop`，不得携带播放器框架或本地路径等平台实现字段。时间统一为毫秒半开区间 `[startedAtMs, endedAtMs)`；权威总时长是同一用户所有设备、所有歌曲区间的并集，单曲统计是同一 `source + songId` 跨设备区间的并集，故单曲时长之和可以大于总时长。等级不写入用户表，后台 `/api/admin/listening/levels` 以 `expectedVersion` 乐观并发整组维护整数分钟闭区间：第一档从 0 开始、相邻档 `next.minMinutes=previous.maxMinutes+1`、只有最后一档为 `maxMinutes=null`，默认仅 Lv 1（0 分钟至无上限）；用户等级按 `floor(totalMs / 60000)` 动态推导。Android 与 PC 已接入同一 V1 契约，采集、补传与展示细节分别见 `pm/AGENTS.md` 和 `yixi/AGENTS.md`；不得再将其描述为尚未接入。

## 歌曲下载统计与配额

- 下载 V3：启动配置 `downloadProtocolVersion: 3` 协商 `/api/song-downloads/v3/prepare` 和 `/api/song-downloads/v3/link`，已预检任务保持原协议。Server 独立决策换源，返回实际资源身份与原曲身份；客户端仅实际媒体传输使用目标源，不替换原曲歌词/封面/歌曲身份。完整约束见 [下载 V3 契约](../server/apidoc/songDownloads/overview.md)。

- 登录账号和设备分别执行单日硬上限，由 Admin `dailyHardLimit` 配置（默认 100），按北京时间成功下载取链流水累计，包含常规与永久次数。预检拒绝返回 `reason=DAILY_DOWNLOAD_LIMIT_EXCEEDED`，实际取链超限 HTTP 409 且 `data.reason` 同值；配额快照新增可选 `dailyHardLimit` 与 `deviceQuota.dailyHardLimit` 维度。PM/Yixi 复用原配额弹窗并暂停尚未取链任务，不中断已有传输；旧客户端仍受 Server 强制限制。详见[配额契约](../server/apidoc/songDownloads/overview.md)。

- 服务端 `POST /api/song-downloads/v2/prepare` 与 `GET /api/song-downloads/quota` 均要求有效 `x-pm-device-token`（`401` 不降级）；已登录账号（`Authorization`）以 `user` 为主体跨端共享配额，未登录游客以 `device`（`<kind>:<deviceId>`）为主体独立配额。
- 配额按北京时间（`Asia/Shanghai` UTC+8）计算：每日 00:00、每周一 00:00、每月 1 日 00:00 刷新周期计数，总次数不重置；四档优先级为 `账号/设备独立覆盖 > 有效 VIP 等级档位(1..N) > 大众用户 > 游客设备`，并支持注册赠送及兑换码获得的永久额外次数 `extraRemaining`（常规不足时自动拼额度抵扣，且不计入日/周/月/总已用）。`PublicUser.vipLevel` 仅用于客户端内部本地权益校验（如单次批量下载上限），客户端 UI 仍禁止展示 VIP 等级名称或推销标识。
- 设备实例 V2：PM Keystore / Yixi OS 加密软件密钥执行 P-256 一次性挑战。旧设备 ID 兼容；下载按设备类型、指纹及 Server 归属组核算。新实例默认原共享组，拆分后未核实实例不发链；拆分、合并和历史批次归属保留审计，实例凭证版本变化触发 401 自动重领。[协议](../server/apidoc/device/deviceInstanceV2.md)。
- 设备常规周期配额默认跟随当前认证主体生效档位（包括 VIP 升降级、账号独立覆盖、游客），后台可配置固定设备上限。设备用量按类型与指纹聚合全部账号/游客的常规扣次，切换身份不重置。实际常规余量取主体及设备日周月总有限余量最小值，永久次数仅从主体余额扣减且不占常规周期，仍受双主体单日硬上限。预检、查询、最终取链共用同一规则；取链事务按设备锁→账号锁顺序复核。
- 听歌与下载音质全面放开，不再按游客 / 普通用户 / VIP 设限；单次批量下载上限通过启动配置 `bootstrap.batchDownload`（`{ standardMax, vipLevelMax }`，默认注册用户 10 首、VIP1 100 首）下发至 `pm` 与 `yixi` 做本地校验：未登录用户禁止批量下载（按钮/菜单项置灰，点击提示“该功能需登录使用”并跳转登录，单曲下载仍走游客配额）；已登录用户按实际需下载数校验，超限提示“为防止触发接口限流，单次下载最多n首！”。服务端预检同步校验批量上限。
- 客户端（PC `yixi` 与 Android `pm`）在用户选择音质并确认下载后，先本地过滤无效与已存在跳过项，仅当实际需新建任务数 `> 0` 时按批次请求 1 次 `/api/song-downloads/v2/prepare`（携带 `clientBatchId` 和逐曲 `taskId`，仅预检不扣次）；联网失败或配额不足均阻断入队，并在弹窗中展示受限维度实时余量、额外次数余量以及游客模式登录引导按钮。双端原生兑换码中心使用 `POST /api/redemption-codes/redeem` 和 `GET /api/config/get?id=redeem_rule`，统一 Action 为 `open_page?page=redemption`，H5 `/h5/#/redeem` 保留。兑换后刷新账号权益，配额由业务按需查询；额外次数仍受单日硬上限限制。三端个人记录统一使用 `GET /api/redemption-codes/history`，只返回当前账号成功核销的脱敏快照，标准 offset/limit 分页，奖励与北京时间右对齐。规则仅渲染安全文本。详情见[歌曲下载契约](../server/apidoc/songDownloads/overview.md)与[兑换码契约](../server/apidoc/redemption/overview.md)。

## 歌曲评论契约

- PM / yixi 的 SongComment 在原八字段上向后兼容新增 images（CommentImage[]，url / 可选 width、height）、audioUrl、durationMs（毫秒）、transcript；缺失字段为 null / 可选。主列表 KG 映射图片，WY 映射 resourceType=1014 的语音、有效时长、已完成的转写；正文与转写分离。楼层回复保持无富媒体，主评沿用主列表字段。CommentPage 沿用 `items`、`total`、`hasMore` 和可选 `cursor`。
- 楼主徽章比较主评与回复的 `authorId`。回复楼主时比较 `replyToAuthorId` 或 `replyToCommentId` 与楼主对应 ID，匹配后省略称呼。回复其他人时，按用户 ID 或评论 ID 从同一楼层已加载的作者资料取得昵称，续页后重新解析；缺少作者资料时依次使用结构化目标昵称和「该用户」。KG 使用 `user_id`、`puser_id` 与 `pid`（为 0 时取楼层 `tid`），正文中的 `//@昵称:原内容` 仅用于分离引用。WY 使用 `user.userId`、`beReplied[0].user.userId` 和 `beReplied[0].beRepliedCommentId`。
- QQ 直连 music.globalComment.CommentRead 的 GetHotCommentList、GetNewCommentList、GetReplyCommentList，BizId 为歌曲数字 ID；RootCmId 为主评 CmId 原字符串。回复目标从 `RepliedComments` 或 `ParentComment` 读取 `CmId`、`EncryptUin` 和 `Nick`。旧代理 DTO 保留兼容映射，不作为运行时回退。
- QQ 每个楼层独立分页，客户端 page 从 1 开始、原生 PageNum 从 0 开始，PageSize=20，LastCommentSeqNo 原样传上一页末条 SeqNo 字符串。按 CmId 去重，HasMore、有效不重复游标共同决定续页。
- 楼中楼已加载的回复按点赞数降序展示，同赞保留加载顺序。追加分页后重新排序，续页仍使用源端游标。
- 四源评论读取与写入均仅使用客户端官方原生接口，与 Server 取链、配额、代理隔离。认证读取捕获个人会话，不进公共缓存；KG/KL 独立账号与签名、共用公开池。SongComment 新增可选 ownedByMe，匿名或未知不得推断为本人；CommentPage 新增可选 resourceId、accountRevision、canSend。写入必须基于同账号、歌曲及楼层真实读取证据，删除仅允许已确认本人评论。写成功或结果未知按歌曲更新缓存 epoch，旧请求不得覆盖新状态。V1 写入仅发评、回复、删除；点赞数保留只读，不接入点赞或取消点赞。写入当前仅开发环境开放；正式包须真实账号联调后解锁。
- 评论媒体仅允许实测 CDN 的 HTTPS URL，保留原始 path/query，独立匿名请求、不跟随重定向、不附加账号凭据；图片 16 MiB、语音 12 MiB 的传输上限，语音只在内存中使用，不入歌曲队列、历史、均衡器、频谱或一起听。
- 语音独立播放器通过主播放器接管令牌与意图代次进行条件恢复；外部播放意图、定时到点、加入一起听等取消接管且不恢复。滚动、分页、楼层展开与预览不停止，切排序、关闭、后台/最小化、播完或失败按条件恢复。一起听期间禁止语音播放，正文与转写仍可读。各端具体实现以对应 AGENTS.md 为准。

- 游客播放配额：客户端播放取链由 Server 按设备累计成功发放次数（默认 5，含服务端缓存命中），登录不限；403 `GUEST_PLAYBACK_QUOTA_EXCEEDED` 引导登录，409 `GUEST_PLAYBACK_QUOTA_BUSY` 提示重试。客户端停止此次失败路径，不降级或自动切歌。本地无需取链时不计次，下载额度独立。详见 [播放计次](../server/apidoc/music/playbackProxy.md#游客播放计次)。

- FAQ V2（Schema v41）由 `/api/client/qa` 提供原生列表、结构化答案、私有提问历史、主评论及楼中楼。客户端沿用系统加密、账号鉴权及 `ActionBinding`，遵循 `permission`、占位评论和图片 URL 运行时水合协议。H5 `/docs` 仍经 `/api/v1/biss/faq/*` 读取已公开 `scope=all` 条目。详见 [FAQ V2 接口](../server/apidoc/faq/overview.md)，客户端切换见[待适配清单](../CLIENT_ADAPTATION.md)。
- 酷狗概念版使用 `kg-lite` 协议键和 `KL` 展示标签，默认关闭。服务地址、DFID、取链及媒体缓存独立于标准酷狗。下载走既有 V2/V3 预检及发放，按实际档位保存和续传。单曲分享沿用 `/api/shares` 并保留原音源、FileHash、时长及专辑标识。播放和下载歌词以原始 FileHash 复用标准酷狗 KRC/LRC 请求。详见 [取链代理](../server/apidoc/music/playbackProxy.md) 与 [单曲分享](../server/apidoc/shares/createShare.md)。

- QQ 歌词专用接口 POST /api/v1/lib/song/lyric/qq 仅接受 qq 音源，保留原通用接口。结构化 data 为 format（qrc/lrc）、original、romanization、translation；PM/Yixi 各自独立解析，统一毫秒绝对字块时间，副轨缺失为空，现有副歌词对齐与显示设置复用。上线先升级 Music Service Go + Node，再升级双端；旧服务 404/501 时保守解析混合逐字 LRC，仅展示原文，不猜测音译与翻译。

## 多音源分享与一起听补充（2026-12-01）

- 一起听接受 14 个在线音源，包括 `kg-lite`。KL 以 `kg-lite:FileHash` 保留独立歌曲身份，房间和队列传递原始文件哈希、毫秒时长及 `album_id` 和 `album_audio_id`。收藏、自建歌单和单曲分享复用同一歌曲身份及专辑标识，听歌足迹按 KL 统计。Server 与双端需要共同升级。
- 一起听 `ListenTogetherSong.musicServiceExtra` 按音源保留 [Socket.IO 协议](../server/apidoc/listenTogether/realtimeEvents.md)中的公开字段。各设备独立取链，房间和队列按白名单转发。

- KG 播放与下载的默认候选顺序为 KL、KW、WY、QQ，优先模式末尾使用 KG 原源。启动配置通过 `sourcesWithKgLite` 下发完整播放顺序，下载 V3 通过 `supportsKgLiteFallback` 协商同档候选。音乐接口代理模式随双端启动或手动刷新首页更新。

## 萤火成长值 V37

成长值与下载奖励是独立账本，共用有效回源事件去重。API 成长值以数字表示，数据库以万分之一整数存储；客户端必须以 Server 等级/进度为准，并以 isContributor 控制等级标签。本人账户 contributorGrowth 可空，贡献榜昵称脱敏，允许展示账号公开头像 URL，不返回独立用户 ID、联系方式、凭据等账号私有字段。配置比例次日生效；历史比例保持不变。新客户端须兼容旧 Server 字段缺失；投稿、奖励请求绑定当前登录身份。契约见 server/apidoc/musicCredentials/contribute.md、server/apidoc/admin/musicCredentials.md。

- 萤火活动配置 V2（2026-12-09）：Server 权威展示配置、榜单脱敏和授权版本；PM 动态榜单，Yixi/PM 规则与授权正文分别渲染。公开榜单脱敏不影响私有奖励；旧版榜单在次数脱敏时返回空列表。详见 `server/apidoc/musicCredentials/fireflyActivity.md`。

- KL 萤火授权与 KG 使用同一接口契约，source=kg-lite；开关、上游、账号池及指纹独立，会员审核与刷新、巡检、奖励沿用既有业务流程。

## KL 概念会员与萤火双登录（开发中）
公共 Server 投稿、DFID 与 revision 同步契约统一维护于 [clientLoginSync.md](../server/apidoc/musicCredentials/clientLoginSync.md)。概念会员工作树不新增 Server 号池，不重复实现投稿与审核。
