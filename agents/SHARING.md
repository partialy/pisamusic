# 发布、分享与实时联动

返回[跨模块契约索引](CROSS_MODULE.md)。

## 发布、更新与云盘

- `GET /api/config/releases` 返回 Android (`android`)、Windows (`desktop`)、iOS (`ios`) 与 Mac (`mac`) 当前发布信息。管理端发布后，官网根据版本的下载状态自动启用对应按钮。官网加速使用现有 R2 备用线路，普通下载与加速下载共用统计和分享归因。[发布接口](../server/apidoc/config/getReleases.md)

- PM 音源能力与取链路由由 Admin 音源配置发布，下发 `bootstrap.musicSources`，并从同一配置生成旧 `bootstrap.endpoints` 和 `bootstrap.musicService.enabledSources`。W（原接口）与 WN（music-service）分别请求搜索，歌曲身份共用 `kw`，播放和下载统一由 WN 取链。PM 使用每源 `trialLabel` 和 `musicSources.qualities` 展示试运行标签及音质。旧客户端可忽略新增字段。新下载在配额事务中先校验音源能力，已受理批次保持幂等。[启动配置协议](../server/apidoc/config/getBootstrap.md)。
- 双端的 Server 管理取链共用媒体地址缓存。已授权的本地和自定义音源按独立策略解析，不申请 Server 代理配额。每次成功下载取链均独立扣次（含重签、同任务与缓存命中）；预检不扣次，旧本地任务缺批次时重新预检。各音源的路由和回退条件见[取链代理](../server/apidoc/music/playbackProxy.md)。
- 官网发布信息支持 Android / PC 双端配置，推荐接口为 `GET /api/config/releases`；旧 `GET /api/config/check-update` 必须保持 Android 更新信息兼容，不要改成多端结构。
- 更新弹窗三类按钮的可选文案与颜色按版本存储在 `update_history`（Schema V55），由 Admin 发布并供双端展示；字段与默认回退规则见[检查更新](../server/apidoc/config/checkUpdate.md)。
- Android 最新版本与最低可用版本独立配置。新版本默认继承门槛，服务端按启动或检查请求的当前版本计算 `forceUpdate`。3.8 时代的旧检查入口缺省按 3.8.0 判定。见[检查更新](../server/apidoc/config/checkUpdate.md)。
- PC 自动升级使用 `electron-updater` 的 generic feed，服务端公开 `/api/config/desktop-updates/win32/x64/latest.yml` 和同目录文件下载入口；自动更新资源统一存储在 `file_records` 表，由后台上传 `latest.yml`、安装包 EXE 和可选 blockmap 后启用，不要手写 `latest.yml`。
- Windows 发布门槛默认继承。当前发布信息与指定版本详情通过 `currentVersion` 计算 `forceUpdate`，桌面端按更新源实际指向的目标版本消费结果。见[发布详情](../server/apidoc/config/getReleaseDetail.md)。
- Android 首页第二个 Tab 固定为“云盘”，PC 桌面端左侧导航在“收藏”与“我的”之间固定为“云盘”Tab；双端均通过外层 `server` 的 `/api/cloud-music/*` 浏览、搜索和播放独立 `cloud` 音源；列表分页固定每页 20 条，音质只有 `cloud:default`。`active` 可播放，`disabled` 只允许搜索和查看；客户端实际播放、切歌和下载前即时获取签名 URL，不把临时 URL 写入收藏、歌单、分享、播放状态或持久缓存。云盘歌曲支持一起听，使用 `source=cloud` 与稳定 UUID 作为歌曲身份，各设备独立签发播放地址，房间歌曲及队列不得携带临时播放 URL 或本地路径；LOCAL 音源仍禁止一起听。

- 云盘投稿按[对象存储协议](../server/apidoc/storage/overview.md)直传并走既有审核。音频始终私有，新封面和歌词公开；下架停止新取链，已发音频签名按原有效期过期。封面确认时以服务端识别的图片类型为准，歌词支持 LRC、TXT、KRC、YRC。播放 KRC 时，客户端通过 `lyrics-url?includeText=1` 获取服务端解码的逐字歌词，响应保留原有签名地址。见[云盘投稿接口](../server/apidoc/cloudMusic/submit.md)和[歌词取链接口](../server/apidoc/cloudMusic/getLyricsUrl.md)。



## 扫码、音乐分享与一起听

- 一起听二维码统一编码 `https://pisamusic.partialy.cn/scan?type=listen-together-join&roomId=<房间号>`；Android App 与 `yixi/` 桌面端同时识别 `pisamusic://scan` Scheme。官网 `server/frontend/public/scan/` 负责浏览器唤起、复制房间号及安装后继续加入引导，`public/download/` 只按 Windows / Android 设备类型跳转官网并推荐对应下载项，不直接下载安装包；有效邀请参数需要贯穿下载页并可返回 `/scan/` 继续加入。
- 歌曲 / 歌单分享同样走统一扫码外链入口：二维码内容为 `https://pisamusic.partialy.cn/scan?type=music-share&uuid=<uuid>`，App 唤起为 `pisamusic://scan?type=music-share&uuid=<uuid>`，不要新增 `pisamusic://share` 或顶层 `/share` 分发路径。服务端接口挂载 `/api/shares`：`POST /api/shares` 走系统 AES-GCM 加密并要求账号 `Authorization`，创建或复用 `share_records` 记录；同一分享人、类型和 `subject_key=<source>:<id>` 的有效分享只保留一条 uuid，不同分享人各自独立。`GET /api/shares/public/:uuid` 是公开明文读取接口并递增访问次数，仅 `/api/shares/public/*` 允许进入明文白名单。官网 `server/frontend/public/scan/` 同时承载一起听和音乐分享展示。
- 扫码单曲分享可跳转 `/listen/?share=<uuid>` 网页试听；浏览器只以公开分享 DTO 中的 `wy` / `kg` / `kw` 单曲作为播放输入，歌单、云盘和本地歌曲仍走客户端。
- 一起听歌曲身份只允许 `listen:change_song` / `CHANGE_SONG` 改写；`PLAY`、`PAUSE`、`SEEK`、`ENDED` 必须携带当前 `songRef { source, id }`，服务端发现与 `room.song` 不一致时返回 `applied=false` 且不得修改版本、进度或广播。切歌使用 `transitionId` 关联成员命令、房主执行、广播与 ACK，`CHANGE_SONG` 同时携带 `queueItemId` 作为房间队列当前指针的权威标识。
- 拟真 CD 换碟使用 `QUEUE_COMMAND/SWAP_AND_PLAY`，携带当前 `currentItemId`、目标 `queueItemId`、`queueVersion`、`transitionId`。房主校验成员权限、队列版本及指针，播放准备成功后互换两项、递增版本并广播 `QUEUE_DELTA` 与 `CHANGE_SONG`。旧房主无法处理新命令时，发起端超时后按实际队列恢复；完整成员换碟需要服务端及房主客户端升级。



## App 推广与归因

- 分享来源支持权威设备Token的 `android` / `desktop`，不同来源的相同设备ID隔离查询；Admin的 `deviceKind=all|android|desktop` 同时作用于列表、汇总、趋势和CSV。分享来源与实际Android/Windows下载平台独立，不能把PC分享码的所有下载都算PC下载。
- PC通过main的 `system:get-app-share` 请求上述原接口，renderer无JWT/设备Token。设备与账号/游客复合缓存仅在main内存保留，不跨身份复用；每次打开重新校验，离线同身份缓存标为未校验并禁用二维码/复制。401只做一次合法身份恢复，不移除凭据降游客；关闭/身份变化丢弃迟到响应。Header与关于共用App推广弹窗，和音乐分享弹窗独立。

- App 推广分享与歌曲/歌单分享独立：配置存于 SQLite 单条 `app_share_config`，获取入口仍为 `GET /api/config/app-share`。旧无设备凭证请求返回通用配置；新版通过 `x-pm-device-token` 和显式账号 Authorization 绑定设备与账号（游客独立），幂等获取六位 Base62 短码，不新增获取链接接口，认证失败不得降级游客。响应 `private, no-store`，新增 `shareCode` / `trackingEnabled`，原 `qrCodeText` / `copyText` 由服务端统一渲染专属链接。管理员通过 `/api/admin/app-share` 保存配置和上传图标，二维码地址仅允许本站 HTTPS `/app-share/`，禁止手填 code。图标核验后登记 `file_records`（`usage_type='app-share-icon'`），保存才切换引用，当前图标禁止删除。Android 按账号和设备隔离缓存，首次获取前禁用二维码、复制和系统分享，关闭或身份变化时丢弃迟到响应，不引入微信/QQ SDK。
- App 推广追踪独立使用 `app_share_records`、`app_share_visits`、`app_share_downloads`、`app_share_daily_stats` 四表；只有 `/app-share/` 页面成功上报 `/api/app-share/visits` 才计 PV/日 UV，`/download/`、首页、音乐分享和一起听不计推广访问。公开短码校验为 `/api/app-share/public/:code`；明文白名单只开放这两个浏览器接口，管理接口仍需 JWT 和加密。官网下载原入口 `/api/config/download/:platform` 在成功跳转时追加推广下载触发，显式 code 优先（无效码禁止回退 Cookie），否则使用 7 天签名 Cookie 的最后有效触点；不向外部安装包地址透传 code。下载触发不等于安装、注册或邀请成功。主记录和日报长期保留，明细按分析保留期清理；全站日 UV 单独去重，跨天汇总称累计日 UV。



## 多音源分享与一起听补充（2026-12-01）

- 一起听接受 14 个在线音源，包括 `kg-lite`。KL 以 `kg-lite:FileHash` 保留独立歌曲身份，房间和队列传递原始文件哈希、毫秒时长及 `album_id` 和 `album_audio_id`。收藏、自建歌单和单曲分享复用同一歌曲身份及专辑标识，听歌足迹按 KL 统计。Server 与双端需要共同升级。
- 一起听 `ListenTogetherSong.musicServiceExtra` 按音源保留 [Socket.IO 协议](../server/apidoc/listenTogether/realtimeEvents.md)中的公开字段。各设备独立取链，房间和队列按白名单转发。

- KG 播放与下载的默认候选顺序为 KL、KW、WY、QQ，优先模式末尾使用 KG 原源。启动配置通过 `sourcesWithKgLite` 下发完整播放顺序，下载 V3 通过 `supportsKgLiteFallback` 协商同档候选。音乐接口代理模式随双端启动或手动刷新首页更新。
