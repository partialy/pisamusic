# PisaMusic 服务端 API 接口文档索引

欢迎使用 PisaMusic 服务端接口文档。本文档对服务端所有 REST 接口与实时通信协议进行了全量提取与分类索引。

> [!NOTE]
> 通信协议、响应结构、端到端 AES-GCM 加密机制与 Token 鉴权规则详见：[【全局通信与协议规范】](./common/overview.md)。

---

## 模块快速导航

- [站内通知](./notifications/overview.md)含客户端收件箱、管理模板及群发。
- [全局歌词字体](./lyricFonts/index.md)含 R2 字体直传、保存回执、后台同源预览与客户端按需下载目录（Schema V53）。
- [联系作者与 IM](./im/overview.md)含会话、附件、读取同步及后台管理。

- [对象存储、直传及反馈附件](./storage/overview.md)

- [服务端定时任务](./admin/scheduledTasks.md)：凭据刷新、链接健康检测及执行报告。
- [音源凭据管理](./admin/musicCredentials.md)：KG/WY/QQ/咪咕/5sing/千千托管账号、Cookie 写入、删除及平台级配置。KG/WY/QQ 支持登录检测、用户资料测试和最近结果读取。
- [用户投稿三方账号凭据](./musicCredentials/contribute.md)：`POST /api/music-credentials/contribute`，用户投稿 Cookie 入池（默认不启用）。
- [用户账号状态与封禁](./admin/userAccountStatus.md) 说明临时封禁、永久封禁、解封及客户端响应。
- [首次安装](./system/setup.md)：`GET /api/setup/status`、`POST /api/setup/complete`，当前库安装状态、首管创建与安装令牌。
- [独立数据库部署与双向复制](./databaseMigration/overview.md)：SQLite/MySQL 5.7 独立部署、双向全量覆盖、维护模式、源/目标备份与恢复。
- [App 分享配置与图标上传](./appShare/config.md)：兼容读取配置、设备/账号专属短码、管理保存、对象存储图标上传与删除保护。
- [用户歌单封面资源](./playlistCovers/overview.md)：用户JWT上传凭证/完成/资源查询，同步事务引用、七天延迟回收与Schema v5。
- [App 推广追踪](./appShare/tracking.md)：公开短码校验与访问上报、7天下载归因、管理员分享记录/详情/失效/CSV导出，Android/PC来源筛选与独立下载平台统计。
- [业务页面与后台预览](./businessPages/overview.md)：H5 页面清单代理、统一业务域名配置、后台预览及域名批量替换。
- [H5 通用宿主 API 代理](./config/h5ApiProxy.md)：动态授权规则、宿主请求协议及发布顺序。
- [账号注册限制与验证码防刷](./user/authGuard.md)：设备身份、注册额度、验证码限流及后台关联查询。
- [常见问题 FAQ](./faq/overview.md)：业务接口分页搜索、后台内容管理及对象存储图片生命周期。
- [自动换源流程追踪](./playbackSourceTraces/overview.md)：客户端批量上报、后台多维筛选与详情、30 天留存清理（Schema v32）。
- [客户端诊断日志与策略下发](./clientLogs/overview.md)：登录用户通用批量上报（拒绝访客）、Bootstrap 策略下发、Admin 3 页分区工作区、单删/批量删除/全量清空、定时清理与管理审计（Schema v33）。

- [1. 用户与认证模块 (`user`)](#1-用户与认证模块-apiuser)
- [2. 客户端配置与发布模块 (`config`)](#2-客户端配置与发布模块-apiconfig)
- [系统公告已读回执模块 (`announcements`)](#系统公告已读回执模块-apiannouncements)
- [3. 设备管理与上报模块 (`device`)](#3-设备管理与上报模块-apidevice)
- [专属消息模块 (`messages`)](#专属消息模块-apimessages)
- [4. 用户数据云同步模块 (`sync`)](#4-用户数据云同步模块-apisync)
- [5. 外链与扫码分享模块 (`shares`)](#5-外链与扫码分享模块-apishares)
- [6. 一起听实时通信模块 (`listenTogether`)](#6-一起听实时通信模块-apilisten-together)
- [7. 用户反馈模块 (`feedback`)](#7-用户反馈模块-apifeedback)
- [8. 故障排障日志上报模块 (`faultReports`)](#8-故障排障日志上报模块-apifault-reports)
- [9. 官网数据统计模块 (`analytics`)](#9-官网数据统计模块-apianalytics)
- [10. 独立网盘音乐源模块 (`cloudMusic`)](#10-独立网盘音乐源模块-apicloud-music)
- [11. 听歌时长与等级模块 (`listening`)](#11-听歌时长与等级模块-apilistening)
- [12. 系统基础与健康检查 (`system`)](#12-系统基础与健康检查-system)
- [13. 管理后台 API (`admin`)](#13-管理后台-api-apiadmin)
- [14. 网页版试听代理模块 (`webMusic`)](#14-网页版试听代理模块-apiwebmusic)
- [15. 歌曲下载统计与配额模块 (`songDownloads`)](#15-歌曲下载统计与配额模块-apisong-downloads)
- [16. 兑换码核销模块 (`redemptionCodes`)](#16-兑换码核销模块-apiredemption-codes)
- [17. 每日签到模块 (`checkin`)](#17-每日签到模块-apicheckin)
- [18. 听歌识曲模块 (`audio`)](#18-听歌识曲模块-apiaudio)

---

## 1. 用户与认证模块 (`/api/auth`)

提供用户邮箱验证码发送、注册、密码登录、验证码登录、修改密码、重置密码、令牌刷新、个人资料管理及头像上传等服务。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 发送邮箱验证码 | `POST` | `/api/auth/email-code` | 设备 Token | [./user/sendEmailCode.md](./user/sendEmailCode.md) |
| 发送手机号验证码 | `POST` | `/api/auth/phone-code` | 设备 Token | [./user/sendPhoneCode.md](./user/sendPhoneCode.md) |
| 邮箱验证码注册 | `POST` | `/api/auth/register` | 设备 Token | [./user/register.md](./user/register.md) |
| 用户名/邮箱密码登录 | `POST` | `/api/auth/login/password` | 设备 Token | [./user/loginByPassword.md](./user/loginByPassword.md) |
| 邮箱/手机号验证码快捷登录 | `POST` | `/api/auth/login/code` | 设备 Token | [./user/loginByCode.md](./user/loginByCode.md) |
| 登录态修改密码 | `POST` | `/api/auth/password/change` | User Token | [./user/changePassword.md](./user/changePassword.md) |
| 邮箱验证码重置密码 | `POST` | `/api/auth/password/reset` | 设备 Token | [./user/resetPassword.md](./user/resetPassword.md) |
| 刷新登录令牌 | `POST` | `/api/auth/refresh` | User Token | [./user/refreshToken.md](./user/refreshToken.md) |
| 获取当前登录用户信息 | `GET` | `/api/auth/me` | User Token | [./user/getMe.md](./user/getMe.md) |
| 获取头像上传凭证 | `POST` | `/api/auth/avatar/upload-token` | User Token | [./user/getAvatarUploadToken.md](./user/getAvatarUploadToken.md) |
| 发送换绑新邮箱验证码 | `POST` | `/api/auth/profile/email-code` | User Token | [./user/sendProfileEmailCode.md](./user/sendProfileEmailCode.md) |
| 发送换绑新手机号验证码 | `POST` | `/api/auth/profile/phone-code` | User Token | [./user/sendProfilePhoneCode.md](./user/sendProfilePhoneCode.md) |
| 更新用户资料 | `PATCH` | `/api/auth/profile` | User Token | [./user/updateProfile.md](./user/updateProfile.md) |

---

## 2. 客户端配置与发布模块 (`/api/config`)

提供客户端启动网关端点拉取、双端版本更新检查、PC 自动更新 feed、安装包临时签名下载、动态配置、协议与关于软件等数据。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| Android 冷启动聚合初始化 (V2) | `POST` | `/api/config/v2/startup` | 可选 User Token (仅 V2 加密) | [./config/startup.md](./config/startup.md) |
| PC 桌面端冷启动聚合初始化 (V2) | `POST` | `/api/config/v2/desktop-startup` | 可选 User Token (仅 V2 加密) | [./config/desktopStartup.md](./config/desktopStartup.md) |
| 获取启动配置与服务网关 (V2) | `GET` | `/api/config/v2/bootstrap` | 无 (仅 V2 加密) | [./config/getBootstrap.md](./config/getBootstrap.md) |
| 检查 Android 更新 (V2) | `GET` | `/api/config/v2/check-update` | 无 (仅 V2 加密) | [./config/checkUpdate.md](./config/checkUpdate.md) |
| Android 冷启动聚合初始化 (兼容 3.8 旧版更新检查) | `POST` | `/api/config/startup` | 可选 User Token (V1 仅返回更新骨架) | [./config/startup.md](./config/startup.md) |
| PC 桌面端冷启动聚合初始化 (兼容 3.8 旧版更新检查) | `POST` | `/api/config/desktop-startup` | 可选 User Token (V1 仅返回更新骨架) | [./config/desktopStartup.md](./config/desktopStartup.md) |
| 获取启动配置与服务网关 (兼容 3.8 旧版更新检查) | `GET` | `/api/config/bootstrap` | 无 (非 V2 仅返回占位端点与桌面更新配置) | [./config/getBootstrap.md](./config/getBootstrap.md) |
| 酷我 W 单曲搜索 | GET | `/api/music/v2/kw/song/search` | 系统加密 | [酷我搜索](./music/kuwoSearch.md) |
| 在线音源播放与下载取链代理 | `GET / POST` | `/api/music/v2/{source}/song/url`、`/api/music/v2/wy/song/url/v1` | 设备凭证、可选 User Token (加密) | [取链代理](./music/playbackProxy.md) |
| 酷狗概念版按需音质权限查询 | `GET` | `/api/music/v2/kg-lite/song/qualities` | 设备凭证、可选 User Token (加密) | [酷狗概念版协议](./music/playbackProxy.md#酷狗概念版kg-lite独立协议) |
| 新版下载批次预检 | `POST` | `/api/song-downloads/v2/prepare` | 设备凭证、可选 User Token (加密) | [下载计次](./music/playbackProxy.md#新版下载计次) |
| 检查 Android 更新 (兼容 3.8 旧版更新检查) | `GET` | `/api/config/check-update` | 无 (V1 兼容更新检查) | [./config/checkUpdate.md](./config/checkUpdate.md) |
| 获取双端最新发布信息 | `GET` | `/api/config/releases` | 无 (明文) | [./config/getReleases.md](./config/getReleases.md) |
| 获取当前版本加速代理直链 | `GET` | `/api/config/releases/backup-download` | 无 (明文) | [./admin/updateDownloadProxy.md](./admin/updateDownloadProxy.md) |
| 获取 PC 自动更新配置文件 | `GET` | `/api/config/desktop-updates/:platform/:arch/latest.yml` | 无 (明文重定向) | [./config/getDesktopUpdateLatestYml.md](./config/getDesktopUpdateLatestYml.md) |
| 下载 PC 自动更新资源文件 | `GET` | `/api/config/desktop-updates/:platform/:arch/:fileName` | 无 (明文重定向) | [./config/getDesktopUpdateAsset.md](./config/getDesktopUpdateAsset.md) |
| PC 自动更新加速代理源 | `GET` | `/api/config/desktop-updates/backup/:platform/:arch/*` | 无 (明文重定向) | [./admin/updateDownloadProxy.md](./admin/updateDownloadProxy.md) |
| 安装包签名下载入口 | `GET` | `/api/config/release-files/:id/download` | 无 (明文重定向) | [./config/downloadReleaseFile.md](./config/downloadReleaseFile.md) |
| 获取安装包加速代理直链 | `GET` | `/api/config/release-files/:id/backup-url` | 无 (明文) | [./admin/updateDownloadProxy.md](./admin/updateDownloadProxy.md) |
| 官网安装包下载重定向与统计 | `GET` | `/api/config/download/:platform` | 无 (明文重定向) | [./config/downloadPlatformRelease.md](./config/downloadPlatformRelease.md) |
| 获取发现页配置 | `GET` | `/api/config/discover` | 无 (明文) | [./config/getDiscover.md](./config/getDiscover.md) |
| 获取当前身份用户权限与音源投影 | `GET` | `/api/config/user-permissions` | 可选 User Token (加密) | [./config/getUserPermissions.md](./config/getUserPermissions.md) |
| 获取侧栏动态菜单配置 | `GET` | `/api/config/sidebar-menu` | 无 (加密) | [./config/getSidebarMenu.md](./config/getSidebarMenu.md) |
| 校验后台 H5 预览令牌 | `GET` | `/api/config/h5-preview/verify` | 无 (明文) | [./businessPages/overview.md](./businessPages/overview.md) |
| 获取单条动态配置 | `GET` | `/api/config/get` | 无 (明文) | [./config/getDynamicConfig.md](./config/getDynamicConfig.md) |
| H5 音质说明 | `GET` | `/api/config/h5-music-sources` | 无 (强制明文) | [./config/getH5MusicSources.md](./config/getH5MusicSources.md) |
| 获取用户服务协议 | `GET` | `/api/config/agreement` | 无 (明文) | [./config/getAgreement.md](./config/getAgreement.md) |
| 获取隐私政策 | `GET` | `/api/config/privacy-policy` | 无 (明文) | [./config/getPrivacyPolicy.md](./config/getPrivacyPolicy.md) |
| 获取系统公告列表 | `GET` | `/api/config/announcements` | 无 (明文) | [./config/getAnnouncements.md](./config/getAnnouncements.md) |
| 获取版本更新历史列表（分页） | `GET` | `/api/config/releases/history` | 无 (明文) | [./config/getReleaseHistory.md](./config/getReleaseHistory.md) |
| 获取指定版本详细信息 | `GET` | `/api/config/releases/detail` | 无 (明文) | [./config/getReleaseDetail.md](./config/getReleaseDetail.md) |
| 获取关于软件信息 | `GET` | `/api/config/about` | 无 (明文) | [./config/getAbout.md](./config/getAbout.md) |
| 获取反馈表单配置 | `GET` | `/api/config/feedback-form` | 无 (明文) | [./config/getFeedbackForm.md](./config/getFeedbackForm.md) |

---

## 系统公告已读回执模块 (`/api/announcements`)

客户端确认公告后以设备消息凭证提交回执；登录用户会绑定用户公开快照，未登录回执的用户信息为空。后台可分页查看指定公告的用户与设备信息。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 提交公告已读回执 | `POST` | `/api/announcements/:id/read` | 设备消息凭证，可选 User Token (加密) | [./announcements/markRead.md](./announcements/markRead.md) |

---

## 3. 设备管理与上报模块 (`/api/device`)

记录 Android 与 PC 桌面设备硬件、系统版本及日活统计，并提供设备封禁状态校验。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 设备实例验签、Admin 拆分/合并及旧批次归属 | 多接口 | 详见契约 | 现有设备 / Admin 鉴权 | [设备实例 V2](./device/deviceInstanceV2.md) |
| Android 设备信息上报与日活记录 | `POST` | `/api/device/report` | 无 (加密) | [./device/reportAndroidDevice.md](./device/reportAndroidDevice.md) |
| 查询 Android 设备状态 | `GET` | `/api/device/:id` | 无 (加密) | [./device/getAndroidDeviceStatus.md](./device/getAndroidDeviceStatus.md) |
| PC 桌面设备信息上报与日活记录 | `POST` | `/api/device/desktop/report` | 无 (加密) | [./device/reportDesktopDevice.md](./device/reportDesktopDevice.md) |
| 查询 PC 桌面端设备状态 | `GET` | `/api/device/desktop/:id` | 无 (加密) | [./device/getDesktopDeviceStatus.md](./device/getDesktopDeviceStatus.md) |

---

## 专属消息模块 (`/api/messages`)

向已登录账号或单一 Android / PC 设备发送的专属消息。客户端读取账号和当前设备的未读并集，点击“我知道了”后异步确认已读。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 获取当前身份未读专属消息 | `GET` | `/api/messages/unread` | User Token 或设备消息凭证 | [./messages/listUnread.md](./messages/listUnread.md) |
| 确认指定专属消息已读 | `POST` | `/api/messages/:id/read` | User Token 或设备消息凭证 | [./messages/markRead.md](./messages/markRead.md) |

---

## 4. 用户数据云同步模块 (`/api/sync`)

基于快照/操作日志与游标版本机制，提供四类实体同步；protocol=2 支持一致性快照分页、日志裁剪后的对账及收藏时间 favoritedAt；支持歌单排序/封面扩展缺省保留与null清除、LOCAL安全占位、父删除派生子墓碑。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 拉取快照/增量同步变更 | `GET` | `/api/sync/changes` | User Token + Device ID | [./sync/getSyncChanges.md](./sync/getSyncChanges.md) |
| 推送增量同步变更 | `POST` | `/api/sync/changes` | User Token + Device ID | [./sync/pushSyncChanges.md](./sync/pushSyncChanges.md) |

---

## 5. 外链与扫码分享模块 (`/api/shares`)

支持移动端和桌面端将单曲或歌单生成扫码外链及 App 唤起 Scheme。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 创建歌曲/歌单分享 | `POST` | `/api/shares` | User Token | [./shares/createShare.md](./shares/createShare.md) |
| 公开读取分享内容 (递增访问次数) | `GET` | `/api/shares/public/:uuid` | 无 (明文) | [./shares/getPublicShare.md](./shares/getPublicShare.md) |

---

## 6. 一起听实时通信模块 (`/api/listen-together`)

提供一起听房间的创建、查询与配置获取，以及基于 Socket.IO 的多成员低延迟实时协同播放与信令广播。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 获取一起听配置 | `GET` | `/api/listen-together/config` | 无 (明文) | [./listenTogether/getListenTogetherConfig.md](./listenTogether/getListenTogetherConfig.md) |
| 创建一起听房间 | `POST` | `/api/listen-together/rooms` | User Token | [./listenTogether/createRoom.md](./listenTogether/createRoom.md) |
| 查询房间详情 | `GET` | `/api/listen-together/rooms/:roomId` | User Token | [./listenTogether/getRoom.md](./listenTogether/getRoom.md) |
| 一起听 Socket.IO 实时通信协议（14 个在线音源） | `WS` | `/socket.io/` | User Token | [./listenTogether/realtimeEvents.md](./listenTogether/realtimeEvents.md) |

---

## 7. 用户反馈模块 (`/api/feedback`)

收集登录用户反馈问题、截图凭证及设备环境，支持后台一次性回复与未读提醒。提交、记录与已读接口均强制账号 JWT。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 提交用户反馈 v2（配置驱动，推荐） | `POST` | `/api/feedback/v2` | User Token (Form-Data) | [./feedback/submitFeedbackV2.md](./feedback/submitFeedbackV2.md) |
| 提交用户反馈（旧路径，已强制登录） | `POST` | `/api/feedback` | User Token (Form-Data) | [./feedback/submitFeedback.md](./feedback/submitFeedback.md) |
| 分页查询我的反馈记录 | `GET` | `/api/feedback` | User Token | [./feedback/listFeedback.md](./feedback/listFeedback.md) |
| 查看单条反馈详情 | `GET` | `/api/feedback/:id` | User Token | [./feedback/getFeedbackDetail.md](./feedback/getFeedbackDetail.md) |
| 标记反馈回复已读 | `POST` | `/api/feedback/replies/mark-read` | User Token | [./feedback/markFeedbackRepliesRead.md](./feedback/markFeedbackRepliesRead.md) |

---

## 8. 故障排障日志上报模块 (`/api/fault-reports`)

收集客户端播放取链失败或主进程网络请求异常的详细堆栈与日志批次。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 批量上报播放/网络故障日志 | `POST` | `/api/fault-reports` | 可选 User Token | [./faultReports/reportFault.md](./faultReports/reportFault.md) |

---

## 9. 官网数据统计模块 (`/api/analytics`)

官网前端页面浏览统计与日 UV 精确去重上报。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 官网页面 PV 与每日域名 UV 上报 | `POST` | `/api/analytics/page-view` | 无 (明文) | [./analytics/reportPageView.md](./analytics/reportPageView.md) |
| 官网页面访问与日 UV 统计上报 | `POST` | `/api/analytics/site-visit` | 无 (明文) | [./analytics/reportSiteVisit.md](./analytics/reportSiteVisit.md) |

---

## 10. 独立网盘音乐源模块 (`/api/cloud-music`)

提供平台独立网盘曲库（`source: "cloud"`）的概览、曲目检索、详情查询、稳定封面重定向、1 小时播放签名 URL 与歌词签名下载 URL。网盘曲目独立于第三方音乐源，不参与其他平台聚合。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 获取网盘音乐概览 | `GET` | `/api/cloud-music/summary` | 可选 User Token (加密) | [./cloudMusic/getSummary.md](./cloudMusic/getSummary.md) |
| 搜索网盘音乐（旧版兼容） | `GET` | `/api/cloud-music/search` | 无 (加密) | [./cloudMusic/searchTracks.md](./cloudMusic/searchTracks.md) |
| 搜索网盘音乐（v2 标准分页） | `GET` | `/api/cloud-music/v2/search` | 无 (加密) | [./cloudMusic/searchTracks.md](./cloudMusic/searchTracks.md) |
| 获取网盘音乐详情 | `GET` | `/api/cloud-music/tracks/:uuid` | 无 (加密) | [./cloudMusic/getTrack.md](./cloudMusic/getTrack.md) |
| 获取网盘音乐稳定封面 | `GET` | `/api/cloud-music/tracks/:uuid/cover` | 无 (明文重定向) | [./cloudMusic/getCover.md](./cloudMusic/getCover.md) |
| 获取网盘音乐播放地址 | `POST` | `/api/music/v2/cloud/song/url?purpose=play` | 设备消息凭证，可选 User Token (加密) | [./music/playbackProxy.md](./music/playbackProxy.md) |
| 获取网盘音乐歌词地址 | `GET` | `/api/cloud-music/tracks/:uuid/lyrics-url` | 无 (加密) | [./cloudMusic/getLyricsUrl.md](./cloudMusic/getLyricsUrl.md) |
| 用户投稿网盘音乐 (会话/直传/元数据/审核) | `POST/DELETE` | `/api/cloud-music/submit/*` | User Token (加密) | [./cloudMusic/submit.md](./cloudMusic/submit.md) |
| 查询当前用户投稿历史（v2 标准分页） | `GET` | `/api/cloud-music/v2/submit/my-history` | User Token (加密) | [./cloudMusic/submit.md](./cloudMusic/submit.md) |

---

## 11. 听歌时长与等级模块 (`/api/listening`)

记录跨 Android 与未来 PC 的真实连续播放片段，按用户全设备、全歌曲时间并集计算权威累计时长，并按同曲跨设备并集提供单曲统计；等级由管理员维护的分钟闭区间实时推导。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 批量上报听歌片段 | `POST` | `/api/listening/fragments/batch` | User Token + Device ID (加密) | [./user/listening.md](./user/listening.md) |
| 获取听歌汇总与当前等级 | `GET` | `/api/listening/summary` | User Token (加密) | [./user/listening.md](./user/listening.md) |
| 分页查询单曲听歌统计 | `GET` | `/api/listening/tracks` | User Token (加密) | [./user/listening.md](./user/listening.md) |

---

## 12. 系统基础与健康检查 (`system`)

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 服务健康检查 | `GET` | `/api/health` | 无 (明文) | [./system/health.md](./system/health.md) |

---

## 13. 管理后台 API (`/api/admin`)

管理后台全套管理控制接口，除登录接口外统一要求 Header `Authorization: Bearer <AdminToken>`。

### 13.1 认证与系统设置
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 管理员登录 | `POST` | `/api/admin/login` | [./admin/login.md](./admin/login.md) |
| 管理员修改密码 | `POST` | `/api/admin/change-password` | [./admin/changePassword.md](./admin/changePassword.md) |
| 读取系统完整配置 | `GET` | `/api/admin/app-config` | [./admin/getAppConfig.md](./admin/getAppConfig.md) |
| 保存系统配置片段 | `POST` | `/api/admin/app-config-sections` | [./admin/saveAppConfigSections.md](./admin/saveAppConfigSections.md) |
| 读取音源配置及能力矩阵 | `GET` | `/api/admin/music-sources` | [./admin/musicSources.md](./admin/musicSources.md) |
| 保存音源配置及能力矩阵 | `PUT` | `/api/admin/music-sources` | [./admin/musicSources.md](./admin/musicSources.md) |
| 取链日志查询、详情、保留策略与清理 | `GET/PUT/POST` | `/api/admin/music-link-logs` | [./admin/musicLinkLogs.md](./admin/musicLinkLogs.md) |
| 换源流程日志上报、查询、详情与清理 | `POST/GET/DELETE` | `/api/playback-source-traces`、`/api/admin/playback-source-traces` | [./playbackSourceTraces/overview.md](./playbackSourceTraces/overview.md) |
| 客户端通用诊断日志上报、查询、策略下发、清理与审计 | `POST/GET/PUT` | `/api/client-logs/batches`、`/api/admin/client-logs/*` | [./clientLogs/overview.md](./clientLogs/overview.md) |
| 读取取链缓存统计概览 | `GET` | `/api/admin/music-sources/cache-overview` | [./admin/musicLinkCache.md](./admin/musicLinkCache.md) |
| 读取进程内存取链缓存明细 | `GET` | `/api/admin/music-sources/cache-entries` | [./admin/musicLinkCache.md](./admin/musicLinkCache.md) |
| 删除指定取链缓存 | `POST` | `/api/admin/music-sources/cache-entries/delete` | [./admin/musicLinkCache.md](./admin/musicLinkCache.md) |
| 清空全部取链缓存 | `POST` | `/api/admin/music-sources/cache-entries/clear` | [./admin/musicLinkCache.md](./admin/musicLinkCache.md) |
| 获取加密白名单配置 | `GET` | `/api/admin/encryption-config` | [./admin/getEncryptionConfig.md](./admin/getEncryptionConfig.md) |
| 更新加密白名单配置 | `POST` | `/api/admin/encryption-config` | [./admin/saveEncryptionConfig.md](./admin/saveEncryptionConfig.md) |

### 13.2 公告管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 获取后台公告列表 | `GET` | `/api/admin/announcements` | [./admin/getAnnouncements.md](./admin/getAnnouncements.md) |
| 创建公告 | `POST` | `/api/admin/announcements` | [./admin/createAnnouncement.md](./admin/createAnnouncement.md) |
| 修改公告 | `PUT` | `/api/admin/announcements/:id` | [./admin/updateAnnouncement.md](./admin/updateAnnouncement.md) |
| 获取公告已读列表 | `GET` | `/api/admin/announcements/:id/reads` | [./admin/getAnnouncementReads.md](./admin/getAnnouncementReads.md) |
| 删除公告 | `DELETE` | `/api/admin/announcements/:id` | [./admin/deleteAnnouncement.md](./admin/deleteAnnouncement.md) |
| 获取公告图片上传凭证 | `POST` | `/api/admin/announcements/images/upload-token` | [./admin/announcementImageUploadToken.md](./admin/announcementImageUploadToken.md) |
| 登记公告图片 | `POST` | `/api/admin/announcements/images/complete` | [./admin/announcementImageComplete.md](./admin/announcementImageComplete.md) |

### 13.3 版本发布与文件管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 读取/保存版本下载加速代理配置 | `GET/PUT` | `/api/admin/update-download-proxy` | [./admin/updateDownloadProxy.md](./admin/updateDownloadProxy.md) |
| 读取后台发布更新历史（分页） | `GET` | `/api/admin/update-history` | [./admin/getUpdateHistory.md](./admin/getUpdateHistory.md) |
| 导出全部发行历史记录 (JSON/CSV) | `GET` | `/api/admin/update-history/export` | [./admin/exportUpdateHistory.md](./admin/exportUpdateHistory.md) |
| 发布新版本 (Android/PC) | `POST` | `/api/admin/publish-update` | [./admin/publishUpdate.md](./admin/publishUpdate.md) |
| 修改已发布的历史版本 | `PUT` | `/api/admin/update-history/:id` | [./admin/updateHistoryItem.md](./admin/updateHistoryItem.md) |
| 预览历史版本删除影响 | `GET` | `/api/admin/update-history/:id/delete-preview` | [./admin/deleteHistoryPreview.md](./admin/deleteHistoryPreview.md) |
| 删除历史发布版本及关联文件 | `DELETE` | `/api/admin/update-history/:id` | [./admin/deleteHistory.md](./admin/deleteHistory.md) |
| 仅删除发布版本关联的安装包文件 | `DELETE` | `/api/admin/update-history/:id/release-file` | [./admin/deleteHistoryReleaseFile.md](./admin/deleteHistoryReleaseFile.md) |
| 分页查询统一文件登记记录（含 App 分享图标筛选） | `GET` | `/api/admin/files` | [./admin/listFiles.md](./admin/listFiles.md) |
| 图片文件预览 | `GET` | `/api/admin/files/:id/preview` | [文件迁移及图片预览](./admin/fileMigrations.md) |
| 七牛与 R2 文件迁移、回滚及手动删源 | `GET/POST` | `/api/admin/files/migrations/*` | [文件迁移及图片预览](./admin/fileMigrations.md) |
| 删除统一文件及七牛对象（保护当前 App 分享图标） | `DELETE` | `/api/admin/files/:id` | [./admin/deleteFile.md](./admin/deleteFile.md) |
| 获取安装包直传七牛上传凭证 | `POST` | `/api/admin/release-files/upload-token` | [./admin/getReleaseFileUploadToken.md](./admin/getReleaseFileUploadToken.md) |
| 登记已上传七牛的安装包 | `POST` | `/api/admin/release-files/complete` | [./admin/completeReleaseFileUpload.md](./admin/completeReleaseFileUpload.md) |
| 获取 PC 自动更新文件上传凭证 | `POST` | `/api/admin/desktop-updates/upload-token` | [./admin/getDesktopUpdateUploadToken.md](./admin/getDesktopUpdateUploadToken.md) |
| 登记已上传七牛的 PC 自动更新文件 | `POST` | `/api/admin/desktop-updates/complete` | [./admin/completeDesktopUpdateUpload.md](./admin/completeDesktopUpdateUpload.md) |
| 查询指定版本的 PC 自动更新文件资产 | `GET` | `/api/admin/desktop-updates/assets` | [./admin/getDesktopUpdateAssets.md](./admin/getDesktopUpdateAssets.md) |
| 启用 PC 自动更新版本 | `POST` | `/api/admin/desktop-updates/activate` | [./admin/activateDesktopUpdate.md](./admin/activateDesktopUpdate.md) |

### 13.4 设备管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 分页查询 Android 设备列表 | `GET` | `/api/admin/device/list` | [./admin/listAndroidDevices.md](./admin/listAndroidDevices.md) |
| 获取 Android 设备详情 | `GET` | `/api/admin/device/:id` | [./admin/getAndroidDeviceDetail.md](./admin/getAndroidDeviceDetail.md) |
| 锁定/解锁 Android 设备 | `POST` | `/api/admin/device/:id/lock` | [./admin/lockAndroidDevice.md](./admin/lockAndroidDevice.md) |
| 删除 Android 设备记录 | `DELETE` | `/api/admin/device/:id` | [./admin/deleteAndroidDevice.md](./admin/deleteAndroidDevice.md) |
| 导出 Android 设备档案 (JSON/CSV/MD) | `GET` | `/api/admin/device/:id/export` | [./admin/exportDeviceArchive.md](./admin/exportDeviceArchive.md) |
| 分页查询 PC 桌面设备列表 | `GET` | `/api/admin/desktop-device/list` | [./admin/listDesktopDevices.md](./admin/listDesktopDevices.md) |
| 获取 PC 桌面设备详情 | `GET` | `/api/admin/desktop-device/:id` | [./admin/getDesktopDeviceDetail.md](./admin/getDesktopDeviceDetail.md) |
| 锁定/解锁 PC 桌面设备 | `POST` | `/api/admin/desktop-device/:id/lock` | [./admin/lockDesktopDevice.md](./admin/lockDesktopDevice.md) |
| 删除 PC 桌面设备记录 | `DELETE` | `/api/admin/desktop-device/:id` | [./admin/deleteDesktopDevice.md](./admin/deleteDesktopDevice.md) |
| 导出 PC 桌面设备档案 (JSON/CSV/MD) | `GET` | `/api/admin/desktop-device/:id/export` | [./admin/exportDeviceArchive.md](./admin/exportDeviceArchive.md) |

### 13.5 仪表盘与统计
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 获取仪表盘聚合数据 | `GET` | `/api/admin/dashboard` | [./admin/getDashboard.md](./admin/getDashboard.md) |
| 分页查询官网访问/下载记录摘要 | `GET` | `/api/admin/website-records` | [./admin/listWebsiteRecords.md](./admin/listWebsiteRecords.md) |
| 官网域名 UV/PV/下载聚合统计 | `GET` | `/api/admin/website-records/stats` | [./admin/websiteStats.md](./admin/websiteStats.md) |
| 获取官网记录详情 | `GET` | `/api/admin/website-records/:type/:id` | [./admin/getWebsiteRecordDetail.md](./admin/getWebsiteRecordDetail.md) |

### 13.6 动态配置管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 获取动态配置列表 | `GET` | `/api/admin/dynamic-configs` | [./admin/listDynamicConfigs.md](./admin/listDynamicConfigs.md) |
| 获取/保存侧栏菜单与上传图标 | `GET/PUT/POST` | `/api/admin/sidebar-menu/*` | [./admin/sidebarMenu.md](./admin/sidebarMenu.md) |
| 获取/保存发现页原生布局与上传图片 | `GET/PUT/POST` | `/api/admin/discover-layout/*` | [./admin/discoverLayout.md](./admin/discoverLayout.md) |
| 创建动态配置 | `POST` | `/api/admin/dynamic-configs` | [./admin/createDynamicConfig.md](./admin/createDynamicConfig.md) |
| 更新动态配置 | `PUT` | `/api/admin/dynamic-configs/:id` | [./admin/updateDynamicConfig.md](./admin/updateDynamicConfig.md) |
| 删除动态配置 | `DELETE` | `/api/admin/dynamic-configs/:id` | [./admin/deleteDynamicConfig.md](./admin/deleteDynamicConfig.md) |

### 13.7 用户管理与权限
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 查询默认头像 | `GET` | `/api/admin/users/default-avatar` | [./admin/defaultAccountAvatar.md](./admin/defaultAccountAvatar.md) |
| 默认头像 OSS 上传凭证 / 确认 | `POST` | `/api/admin/users/default-avatar/upload-token`、`/api/admin/users/default-avatar/complete` | [./admin/defaultAccountAvatar.md](./admin/defaultAccountAvatar.md) |
| 读取 / 保存接口管理面板地址 | GET / PUT | `/api/admin/interface-management/config` | [接口管理](./admin/interfaceManagement.md) |
| 查询原始数据库单行（只读安全快照） | `GET` | `/api/admin/raw-records/:entity/:id` | [./admin/rawRecords.md](./admin/rawRecords.md) |
| 分页查询用户列表 | `GET` | `/api/admin/users` | [./admin/listUsers.md](./admin/listUsers.md) |
| 获取用户详情与统计 | `GET` | `/api/admin/users/:id` | [./admin/getUserDetail.md](./admin/getUserDetail.md) |
| 分页获取用户歌单/歌曲/听歌历史/墓碑数据 | `GET` | `/api/admin/users/:id/library` | [./admin/getUserLibrary.md](./admin/getUserLibrary.md) |
| 分页查询用户同步变更日志 | `GET` | `/api/admin/users/:id/sync-logs` | [./admin/getUserSyncLogs.md](./admin/getUserSyncLogs.md) |
| 更新用户资料与 VIP 权益 | `PUT` | `/api/admin/users/:id` | [./admin/updateUser.md](./admin/updateUser.md) |
| 批量 VIP 用户查询与赋予（兼容） | `POST` | `/api/admin/users/vip/resolve` / `vip/batch` | [./admin/updateUser.md](./admin/updateUser.md) |
| 批量权益发放、预览、进度、历史与重试 | `GET/POST` | `/api/admin/users/benefits/*` | [./admin/userBenefitGrants.md](./admin/userBenefitGrants.md) |
| 硬删除用户 | `DELETE` | `/api/admin/users/:id` | [./admin/deleteUser.md](./admin/deleteUser.md) |
| 读取/保存全局默认下载权限开关与统计 | `GET/PUT` | `/api/admin/user-permissions/global` | [./admin/userPermissions.md](./admin/userPermissions.md) |
| 分页查询账号下载权限列表 | `GET` | `/api/admin/user-permissions/users` | [./admin/userPermissions.md](./admin/userPermissions.md) |
| 设置单个/批量账号下载权限模式 | `PUT` | `/api/admin/user-permissions/users/:userId` / `users/batch` | [./admin/userPermissions.md](./admin/userPermissions.md) |

### 13.8 验证码记录管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 用户认证及设备审计日志（筛选、分页） | `GET` | `/api/admin/users/:id/auth-logs`、`/api/admin/device/:id/audit-logs`、`/api/admin/desktop-device/:id/audit-logs` | [账号防刷与设备审计](./user/authGuard.md) |
| 分页查询验证码记录列表（含消费用户与设备关联） | `GET` | `/api/admin/verification-codes` | [./admin/listVerificationCodes.md](./admin/listVerificationCodes.md) |

### 13.9 反馈管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 分页查询用户反馈列表 | `GET` | `/api/admin/feedback` | [./admin/listFeedback.md](./admin/listFeedback.md) |
| 查看用户反馈详情 | `GET` | `/api/admin/feedback/:id` | [./admin/getFeedbackDetail.md](./admin/getFeedbackDetail.md) |
| 回复用户反馈（一次性） | `POST` | `/api/admin/feedback/:id/reply` | [./admin/replyFeedback.md](./admin/replyFeedback.md) |
| 获取反馈回复图片上传凭证 | `POST` | `/api/admin/feedback/:id/reply-images/upload-token` | [./admin/feedbackReplyImageUploadToken.md](./admin/feedbackReplyImageUploadToken.md) |
| 登记反馈回复图片 | `POST` | `/api/admin/feedback/:id/reply-images/complete` | [./admin/feedbackReplyImageComplete.md](./admin/feedbackReplyImageComplete.md) |
| 更新用户反馈处理状态 | `PATCH` | `/api/admin/feedback/:id/status` | [./admin/updateFeedbackStatus.md](./admin/updateFeedbackStatus.md) |
| 删除用户反馈记录及附件 | `DELETE` | `/api/admin/feedback/:id` | [./admin/deleteFeedback.md](./admin/deleteFeedback.md) |
| 读取反馈表单配置 | `GET` | `/api/admin/feedback-form` | [./admin/getFeedbackFormConfig.md](./admin/getFeedbackFormConfig.md) |
| 保存反馈表单配置 | `PUT` | `/api/admin/feedback-form` | [./admin/saveFeedbackFormConfig.md](./admin/saveFeedbackFormConfig.md) |

### 13.10 故障上报管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 分页查询故障上报批次列表 | `GET` | `/api/admin/fault-reports` | [./admin/listFaultReports.md](./admin/listFaultReports.md) |
| 获取故障上报批次详情 | `GET` | `/api/admin/fault-reports/:id` | [./admin/getFaultReportDetail.md](./admin/getFaultReportDetail.md) |
| 更新故障上报处理状态 | `PATCH` | `/api/admin/fault-reports/:id/status` | [./admin/updateFaultReportStatus.md](./admin/updateFaultReportStatus.md) |
| 删除故障上报批次及日志 | `DELETE` | `/api/admin/fault-reports/:id` | [./admin/deleteFaultReport.md](./admin/deleteFaultReport.md) |

### 13.11 外链分享管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 分页查询分享记录 | `GET` | `/api/admin/shares` | [./admin/listShares.md](./admin/listShares.md) |
| 标记指定分享失效 | `PATCH` | `/api/admin/shares/:uuid/invalid` | [./admin/invalidateShare.md](./admin/invalidateShare.md) |

### 13.12 网盘音乐管理与审核
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 创建网盘音乐上传会话 | `POST` | `/api/admin/cloud-music/upload-sessions` | [./admin/createCloudMusicUploadSession.md](./admin/createCloudMusicUploadSession.md) |
| 预登记网盘音乐资产 | `POST` | `/api/admin/cloud-music/:uuid/assets/:kind/reserve` | [./admin/reserveCloudMusicAsset.md](./admin/reserveCloudMusicAsset.md) |
| 确认网盘音乐资产上传完成 | `POST` | `/api/admin/cloud-music/:uuid/assets/:kind/complete` | [./admin/completeCloudMusicAsset.md](./admin/completeCloudMusicAsset.md) |
| 获取网盘音乐列表 | `GET` | `/api/admin/cloud-music` | [./admin/listCloudMusic.md](./admin/listCloudMusic.md) |
| 获取网盘音乐完整详情 | `GET` | `/api/admin/cloud-music/:uuid` | [./admin/getCloudMusicDetail.md](./admin/getCloudMusicDetail.md) |
| 获取网盘音乐歌词原文 | `GET` | `/api/admin/cloud-music/:uuid/lyrics` | [./admin/getCloudMusicLyrics.md](./admin/getCloudMusicLyrics.md) |
| 编辑并保存网盘音乐草稿 | `PUT` | `/api/admin/cloud-music/:uuid` | [./admin/updateCloudMusic.md](./admin/updateCloudMusic.md) |
| 审核网盘音乐曲目 | `POST` | `/api/admin/cloud-music/:uuid/review` | [./admin/reviewCloudMusic.md](./admin/reviewCloudMusic.md) |
| 获取管理端试听/预览地址 | `GET` | `/api/admin/cloud-music/:uuid/preview-url` | [./admin/getCloudMusicPreviewUrl.md](./admin/getCloudMusicPreviewUrl.md) |
| 获取临时文件统计摘要 | `GET` | `/api/admin/cloud-music/temp-summary` | [./admin/getCloudMusicTempSummary.md](./admin/getCloudMusicTempSummary.md) |
| 一键清理临时网盘文件 | `POST` | `/api/admin/cloud-music/temp-cleanup` | [./admin/cleanupCloudMusicTemp.md](./admin/cleanupCloudMusicTemp.md) |
| 删除网盘音乐曲目 | `DELETE` | `/api/admin/cloud-music/:uuid` | [./admin/deleteCloudMusic.md](./admin/deleteCloudMusic.md) |

### 13.13 听歌等级管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 获取听歌等级完整配置 | `GET` | `/api/admin/listening/levels` | [./admin/listeningLevels.md](./admin/listeningLevels.md) |
| 整体替换听歌等级配置 | `PUT` | `/api/admin/listening/levels` | [./admin/listeningLevels.md](./admin/listeningLevels.md) |

### 13.14 运行时策略配置管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 获取运行时策略配置 | `GET` | `/api/admin/runtime-config` | [./admin/getRuntimeConfig.md](./admin/getRuntimeConfig.md) |
| 批量修改运行时策略配置 | `PATCH` | `/api/admin/runtime-config` | [./admin/updateRuntimeConfig.md](./admin/updateRuntimeConfig.md) |
| 修改运行时敏感密钥配置 | `PUT` | `/api/admin/runtime-config/secrets` | [./admin/updateRuntimeConfig.md](./admin/updateRuntimeConfig.md) |

### 13.15 一起听房间管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 查询在线一起听房间列表 | `GET` | `/api/admin/listen-together/online` | [./admin/listOnlineListeningRooms.md](./admin/listOnlineListeningRooms.md) |
| 获取在线一起听房间详情 | `GET` | `/api/admin/listen-together/online/:recordId` | [./admin/getOnlineListeningRoom.md](./admin/getOnlineListeningRoom.md) |
| 安全解散在线一起听房间 | `POST` | `/api/admin/listen-together/online/:recordId/dissolve` | [./admin/dissolveOnlineListeningRoom.md](./admin/dissolveOnlineListeningRoom.md) |
| 分页查询一起听房间历史记录 | `GET` | `/api/admin/listen-together/history` | [./admin/listListeningRoomHistory.md](./admin/listListeningRoomHistory.md) |
| 获取一起听房间历史详情 | `GET` | `/api/admin/listen-together/history/:recordId` | [./admin/getListeningRoomHistoryDetail.md](./admin/getListeningRoomHistoryDetail.md) |

### 13.16 专属消息管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 向用户或设备发送专属消息 | `POST` | `/api/admin/messages` | [./admin/sendDirectMessage.md](./admin/sendDirectMessage.md) |
| 分页查询专属消息发送记录 | `GET` | `/api/admin/messages` | [./admin/listDirectMessages.md](./admin/listDirectMessages.md) |
| 删除专属消息记录 | `DELETE` | `/api/admin/messages/:id` | [./admin/deleteDirectMessage.md](./admin/deleteDirectMessage.md) |

### 13.17 歌曲下载统计与配额管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 读取/保存游客播放策略 | `GET/PUT` | `/api/admin/song-playback/policy` | [播放计次](./music/playbackProxy.md#游客播放计次) |
| 获取下载统计概览与日趋势 | `GET` | `/api/admin/song-downloads/overview` | [./songDownloads/overview.md](./songDownloads/overview.md) |
| 获取歌曲下载 Top 排行 | `GET` | `/api/admin/song-downloads/top-songs` | [./songDownloads/overview.md](./songDownloads/overview.md) |
| 获取账号/游客设备下载排行榜 | `GET` | `/api/admin/song-downloads/top-subjects` | [./songDownloads/overview.md](./songDownloads/overview.md) |
| 分页查询用户/设备下载动态 | `GET` | `/api/admin/song-downloads/records` | [./songDownloads/overview.md](./songDownloads/overview.md) |
| 读取/保存四档配额与 VIP 档位策略 | `GET/PUT` | `/api/admin/song-downloads/tier-policies` | [./songDownloads/overview.md](./songDownloads/overview.md) |
| 读取/保存默认下载配额（兼容游客） | `GET/PUT` | `/api/admin/song-downloads/default-quota` | [./songDownloads/overview.md](./songDownloads/overview.md) |
| 分页查询用户/设备配额状态 | `GET` | `/api/admin/song-downloads/quotas` | [./songDownloads/overview.md](./songDownloads/overview.md) |
| 批量设置多主体配额覆盖、额外次数与重置 | `PUT` | `/api/admin/song-downloads/quotas/batch` | [./songDownloads/overview.md](./songDownloads/overview.md) |
| 永久次数流水、汇总、详情、导出及对账 | `GET` | `/api/admin/song-downloads/extra-logs/*` | [永久次数流水](./songDownloads/extraLedger.md) |
| 读取/设置单个主体配额覆盖、额外次数与重置 | `GET/PUT` | `/api/admin/song-downloads/quotas/:subjectType/:subjectKey` | [./songDownloads/overview.md](./songDownloads/overview.md) |

### 13.18 兑换码管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 按批次聚合分页查询（支持搜码定位批次） | `GET` | `/api/admin/redemption-codes/batches` | [./redemption/overview.md](./redemption/overview.md) |
| 修改兑换码批次名称 | `PATCH` | `/api/admin/redemption-codes/batches/:batchId` | [./redemption/overview.md](./redemption/overview.md) |
| 分页查询兑换码明细（支持按批次/全部直查） | `GET` | `/api/admin/redemption-codes` | [./redemption/overview.md](./redemption/overview.md) |
| 批量生成唯一码或通用口令码 | `POST` | `/api/admin/redemption-codes` | [./redemption/overview.md](./redemption/overview.md) |
| 启用或停用指定兑换码 | `PATCH` | `/api/admin/redemption-codes/:id` | [./redemption/overview.md](./redemption/overview.md) |
| 删除未使用的指定兑换码 | `DELETE` | `/api/admin/redemption-codes/:id` | [./redemption/overview.md](./redemption/overview.md) |
| 批量启用或停用兑换码 | `POST` | `/api/admin/redemption-codes/batch-status` | [./redemption/overview.md](./redemption/overview.md) |
| 批量删除未使用的兑换码 | `POST` | `/api/admin/redemption-codes/batch-delete` | [./redemption/overview.md](./redemption/overview.md) |
| 分页查询兑换核销流水 | `GET` | `/api/admin/redemption-codes/logs` | [./redemption/overview.md](./redemption/overview.md) |

### 13.19 业务页面管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 读取/保存 H5 业务域名配置 | `GET/PUT` | `/api/admin/business-pages/config` | [./businessPages/overview.md](./businessPages/overview.md) |
| 拉取 H5 页面清单（远程/本地回落） | `GET` | `/api/admin/business-pages/manifest` | [./businessPages/overview.md](./businessPages/overview.md) |
| 签发后台 iframe 预览 HMAC 令牌 | `POST` | `/api/admin/business-pages/preview-token` | [./businessPages/overview.md](./businessPages/overview.md) |
| 预览批量替换旧业务域名影响范围 | `POST` | `/api/admin/business-pages/replace-domain/preview` | [./businessPages/overview.md](./businessPages/overview.md) |
| 执行批量替换旧业务域名 | `POST` | `/api/admin/business-pages/replace-domain/apply` | [./businessPages/overview.md](./businessPages/overview.md) |

### 13.20 每日签到管理
| 接口名称 | Method | 请求路径 | 接口文档链接 |
| :--- | :--- | :--- | :--- |
| 读取/保存每日签到规则与 7 天阶梯配置 | `GET/PUT` | `/api/admin/checkin/config` | [./checkin/overview.md](./checkin/overview.md) |
| 获取签到统计概览 | `GET` | `/api/admin/checkin/stats` | [./checkin/overview.md](./checkin/overview.md) |
| 分页查询用户签到记录 | `GET` | `/api/admin/checkin/logs` | [./checkin/overview.md](./checkin/overview.md) |

---

## 14. 网页版音乐代理模块 (`/api/web/music`)

为官网在线收听专区（网页版）提供的免密轻量音乐代理接口，由服务端统一签名代理请求音乐网关，限制搜索结果、最低码率与单 IP 请求频率。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 音乐搜索（限 10 首） | `GET` | `/api/web/music/search` | 无 (明文) | [./web/webMusic.md](./web/webMusic.md) |
| 热门/推荐歌曲 | `GET` | `/api/web/music/recommend` | 无 (明文) | [./web/webMusic.md](./web/webMusic.md) |
| 获取播放地址（最低码率） | `GET` | `/api/web/music/url` | 无 (明文) | [./web/webMusic.md](./web/webMusic.md) |
| 获取歌曲歌词 | `GET` | `/api/web/music/lyric` | 无 (明文) | [./web/webMusic.md](./web/webMusic.md) |

---

## 15. 歌曲下载统计与配额模块 (`/api/song-downloads`)

统计并限制客户端（Android / PC）单曲与批量歌曲下载次数，支持四档优先级（独立覆盖 > 有效 VIP > 大众 > 游客）、日/周/月/总次数四维度及永久额外次数混合扣减。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 预检下载配额与任务清单 | `POST` | `/api/song-downloads/v2/prepare` | 设备消息凭证，可选 User Token (加密) | [./songDownloads/overview.md](./songDownloads/overview.md) |
| 查询当前主体下载配额 | `GET` | `/api/song-downloads/quota` | 设备消息凭证，可选 User Token (加密) | [./songDownloads/overview.md](./songDownloads/overview.md) |

---

## 16. 兑换码核销模块 (`/api/redemption-codes`)

为用户提供加密的兑换码核销入口，支持领取永久额外下载次数或 VIP 时长（叠加时间并升档）。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 核销兑换码 | `POST` | `/api/redemption-codes/redeem` | User Token (加密) | [./redemption/overview.md](./redemption/overview.md) |
| 查询个人兑换记录 | `GET` | `/api/redemption-codes/history` | User Token (加密) | [./redemption/overview.md](./redemption/overview.md) |

---

## 17. 每日签到模块 (`/api/checkin`)

提供每日签到（北京时间 00:00 刷新）、7 天连签循环阶梯奖励（永久额外下载次数 / VIP 时长）与个人签到历史查询。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 查询签到状态与 7 天奖励预览 | `GET` | `/api/checkin/status` | 可选 User Token (加密) | [./checkin/overview.md](./checkin/overview.md) |
| 执行今日签到 | `POST` | `/api/checkin` | User Token + 设备消息凭证 (加密) | [./checkin/overview.md](./checkin/overview.md) |
| 分页查询个人签到历史 | `GET` | `/api/checkin/history` | User Token (加密) | [./checkin/overview.md](./checkin/overview.md) |

---

## 18. 听歌识曲模块 (`/api/audio`)

提供跨客户端（Android / PC）统一的双源听歌识曲聚合匹配接口，由服务端统一代算网易云 `afp.wasm` 3 秒指纹并调度酷狗最长 10 秒裸 PCM 识别，返回归一化主结果与去重候选列表。

| 接口名称 | Method | 请求路径 | 鉴权要求 | 接口文档链接 |
| :--- | :--- | :--- | :--- | :--- |
| 双源聚合听歌识曲匹配 | `POST` | `/api/audio/match` | 无 (加密，IP 限流 30 次/分) | [./audio/match.md](./audio/match.md) |

- [音源凭据接口登录](./admin/musicCredentialLogin.md)：KG/WY/QQ 独立登录会话、扫码及短信、授权后安全保存。

- [萤火计划：独立授权投稿](./musicCredentials/login.md)；[贡献榜、成长值与奖励](./musicCredentials/contribute.md)：昵称脱敏、公开头像及个人奖励流水。

- [播放器在线主题包 V2](./playerThemes.md)：公开目录、下载、Admin 分类和不可变版本管理。

- [萤火计划活动配置 V2](./musicCredentials/fireflyActivity.md)：动态榜单、服务端脱敏、规则变量及授权版本。

- [数据库升级与版本校验 V2](databaseMigration/schema.md)：Admin 版本状态、迁移记录与只读校验报告。

- [节点管理与功能分离部署 V1](admin/nodes.md)

- [后台登录审计与系统日志](./admin/systemLogs.md)：GET /api/admin/system-logs/login。
