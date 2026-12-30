# 管理工作区与业务规则

入口见[模块规范](../AGENTS.md)。源码路径沿用模块相对路径或显式仓库路径。

## 管理功能约束

- **统一内容编辑器 `PMDoc v1` & 快捷动作 V2（2026-12-17）**：`components/pmDoc/`（`PmDocEditor.tsx`、`extensions.tsx`、`pmDocSerializer.ts`、`PmDocPreview.tsx`、`pmDocEditor.css`）基于 Tiptap v3 无头内核统一承载系统公告、关于/联系我们正文、常见问题编辑弹窗、用户提问转公开草稿抽屉及批量问答编辑，提供极简工具栏（加粗、6 色语义色、站内动作/HTTPS 链接、图片直传与按 Preset 裁剪的拓展块插入）+ 右侧手机端/桌面端实时预览，旧 `components/contentBlocks/` 已移除。`components/pmAction/PmActionEditor.tsx` 与 `ActionBindingField.tsx` 支持 17 种动作、分类分组搜索、平台标签、动态 `paramConstraints` 级联筛选与 `Segmented` 平台覆盖。
- 「音源配置」按「酷狗概念版」展示音源名称，歌曲分享和一起听均显示支持。基础服务地址和一键代理合用一张配置卡。音质目录在「文件管理 → 音质目录」查看。

- 用户管理（`/users`）在列表显示实际生效的账号状态。每行「账号状态」支持选择正常、临时封禁或永久封禁，经独立状态接口保存。临时封禁必须选择未来的到期时间，手动解封可立即恢复访问。见[账号状态接口](../../apidoc/admin/userAccountStatus.md)。

- 「系统与安全 → 应用基础 → 对象存储」（`/system/storage`）分别设置新上传的大文件、小文件供应商，并分组保存签名链接有效期和上传大小上限。沿用运行配置接口，七项字段的唯一编辑入口是对象存储页。文件管理提供跳转，旧运行策略链接按分组重定向。发布、云盘及后台图片复用 `utils/storageUpload.ts` 直传。PC 同批更新文件一次申请凭证，文件配齐并校验 latest.yml 后再激活。文件管理按实际供应商筛选，新旧对象混合展示。

- 菜单采用「业务分组 → 可折叠子组 → 页面」，概览包含仪表盘、接口管理、接口文档和任务中心。`src/layouts/AdminSidebar.tsx` 从 `src/router/adminRoutes.tsx` 生成菜单，星标常用保存在当前浏览器。新增页面同步路由元数据与 `src/App.tsx` 的路由挂载。
- 主控制台采用 248 px 侧栏、48 px 顶栏和 40 px 工作标签栏，主内容区独立滚动，720 px 及以下使用侧滑导航。`src/layouts/AdminShellHeader.tsx` 保留面包屑、外观、刷新、导出及账号动作，`AdminLayout.tsx` 维持单个路由内容区及既有上传、发布队列入口。
- 工作区以路由为标签身份，支持刷新、单个与批量关闭。`src/router/adminSearch.ts` 维护路由别名和配置分组定位，顶栏和侧栏共用 `Ctrl/Cmd+K` 搜索。认证配置、官网限流及基础配置的数据同步 Tab 通过 `section` 查询参数定位分组，旧运行策略链接按分组重定向。七牛和 R2 定位到独立对象存储页的供应商分组。
- 音源配置、缓存管理和对象存储通过 `src/hooks/useAdminWorkspaceStore.ts` 在工作区内存保存基线与草稿。刷新与关闭经未保存确认，保存失败保留草稿。音源配置和缓存管理沿用服务端 revision 校验；对象存储沿用按变更字段 PATCH。
- 用户与账号：账号治理（用户管理 `/users`、VIP 批量运营 `/vip-operations`、验证码记录 `/verification-codes`、听歌等级 `/listening-levels`）；权限与配额（播放与下载 `/download-quota`，内置播放与下载配置、下载权限、概览与排行、下载流水、配额用量明细五个同级 Tab）；设备与消息（设备管理 `/devices`、私信中心 `/messages`）。
- 内容与资源：资源与文件（音源配置 `/music-sources`、缓存管理 `/music-cache`、网盘音乐 `/cloud-music`、文件管理 `/files`）；互动与治理（分享管理 `/shares`、一起听管理 `/listen-together`）。
- 文件管理支持七牛和 R2 双向迁移。后台复制校验通过后自动切换，原仓副本默认保留。App 验证后可在迁移记录整批回滚，或单个、批量提交删原仓。批量操作只处理已切换且原仓仍保留的文件，跳过已取消等状态。详情抽屉用 Ant Design Image 展示图片，点击可查看大图。详见[文件迁移接口](../../apidoc/admin/fileMigrations.md)。
- 运营与增长：发布与内容（版本发布 `/updates`、公告管理 `/announcements`、内容与协议 `/content`）；客户端展示（侧栏菜单 `/sidebar-menus`、H5配置 `/business-pages`（业务页面、H5 请求代理两个 Tab）、发现页配置 `/discover-config`）；增长活动（兑换码管理 `/redemption-codes`、签到管理 `/checkin`）。
- 数据与监测：访问与推广（官网记录 `/website-records`、分享记录 `/app-share-records`，内置分享记录、App分享两个 Tab）；反馈与故障（反馈管理 `/feedback`、故障管理 `/fault-reports`）。
- 系统与安全包括应用基础（基础配置 `/system/basic`，内置应用可用性、邮件服务、启动与更新、数据同步四个 Tab；对象存储 `/system/storage`、数据迁移 `/database-migration`、动态配置 `/dynamic-configs`）和安全配置（网关与端点 `/system/gateway`，内置网关与端点及加解密工具两个 Tab；认证配置 `/system/auth`、官网限流 `/system/website-rate-limit`、加密白名单 `/encryption`）。定时任务 `/scheduled-tasks` 提升为概览区一级入口，与任务中心同级。
- 基础配置的三个子页及反馈管理的配置子页通过 `SystemSettingsPage.tsx` 和 `useSystemSettingsEditor.ts` 独立读取、保存，并在工作区内存保留草稿。搜索可定位各页的表单分组。可用性、邮件、启动与更新沿用应用配置的分段保存接口。启动与更新页拥有 `bootstrap.version`、`bootstrap.updatedAt`、`bootstrap.updater`，保存时保留网关签名与端点的草稿。反馈类型和限制沿用独立的 `/api/admin/feedback-form` 接口。
- 「网关与安全」包含网关与端点（含加解密工具 Tab）和加密白名单。网关与端点页只保存 `bootstrap.gatewaySign`，密钥默认遮盖，音源端点跳转到音源配置。H5 请求代理沿用 `/api/admin/system/h5-api-proxy` 的版本校验，冲突时保留草稿。加密白名单沿用 `/api/admin/encryption-config`，保存后按后端返回的完整路径回显。三个编辑页使用 `useSystemSettingsEditor.ts`，按标签保留草稿。
- 动态配置通过 `/api/admin/dynamic-configs` 独立读取和逐条编辑，弹窗关闭前确认放弃未保存的修改，数组表单草稿随标签恢复。`feedback_form` 在 Admin 由反馈表单配置页统一编辑。全局配置工作区负责应用配置和公告，动态配置、加密白名单各自处理读取失败。
- 任务中心 `/tasks` 提供「上传与发布」和「文件迁移」两个页签。上传发布队列和右下角悬浮状态条共用原 Context。「文件迁移」读取服务端分页记录，展示方向、复制校验、自动切换和删源状态，点开单项可查看明细并整批回滚或删原仓。私信中心为零后端方案：选择用户或设备目标后查询现有私信，不新增全量消息接口。原 `/system`、`/user-permissions` 路由已废弃，不做重定向。
- 「内容与资源 → 资源与文件 → 缓存管理」（`/music-cache`，页面 `MusicCacheManagementPage.tsx` + `components/musicCache/`）集中管理取链缓存。顶部为缓存策略：默认、酷狗及各音源有效期统一按分钟设置，最多 43200 分钟（30 天）。酷狗、汽水、咪咕和 5sing 固定持久化，新配置默认 720 分钟。其他音源未设置覆盖时继承全局默认值（初始 10 分钟），网盘可独立设置，酷狗 DFID 支持手动覆盖；配置仍随音源保存接口 `PUT /api/admin/music-sources` 提交，因此保存时会带上完整音源配置与 `revision`，版本冲突按 409 提示。中部为统计图表：命中率与取链趋势（24 小时按小时、7 天按 6 小时、30 天按天）、分音源命中率、累计 Top 10；统计口径只含进入缓存流程的取链请求，直链探测通过才计为命中，未命中即触发一次真实取链。底部为内存缓存明细：一次拉取当前进程全部条目（含尚未命中的新写入）后前端分页，支持搜索、单条失效、多选删除与全部清空，删除会同时清理进程内存、Redis 共享层与 `music_link_cache` 持久层；多实例部署时列表只反映当前实例，Redis 键数量为 SCAN 概览值（上限 5000，60 秒缓存）。
- 音源配置页只保留「缓存管理」跳转入口，不再内嵌缓存策略与统计弹窗。
- 网盘签名音频按当前资产版本缓存，可独立覆盖通用 TTL，统计显示为「网盘」。

- 管理接口继续使用现有管理员 JWT 与加密请求链路；字段及规则以 [API 索引](../../apidoc/index.md)及对应模块文档为准。
- **统一分页规范**：所有 Admin 分页列表统一传 `offset` / `limit`，响应 `data` 均已统一为 `{ list, total, offset, limit, hasMore }`（类型复用 `src/types/config.ts` 的 `PaginatedListData<T>`）。
- 仪表盘采用 Recharts 懒加载并作为默认主页；支持 7 / 30 / 90 天零填充趋势。“官网记录”位于「数据与监测 → 访问与推广」，列表显示摘要，详情再读取完整字段；仪表盘聚合响应不得暴露明细 IP、访客 hash 或 User-Agent。 「云盘待审」展示未删除待审歌曲总数，点击进入网盘音乐并覆盖旧筛选为待审核、清空关键词及上传状态、回到第一页；消费快捷入口参数后保留正常工作区筛选行为。
- “接口文档”（路由 `/api-docs`，页面 `ApiDocsPage.tsx`）位于顶层快捷入口，紧随「仪表盘」之后；通过 `vite.config.ts` 的 `server.fs.allow` 与 `src/utils/apidocRegistry.ts` 编译期打包 `server/apidoc/**/*.md` 为懒加载 chunk，解析 `index.md` 生成模块化目录树，支持全文检索、Method 筛选、代码复制、右侧 TOC 大纲与文档内相对链接跳转。
- “官网记录”保留每日域名 UV 访问列表、下载触发列表，支持域名（全部 / 未知 / 指定）和北京时间日期范围筛选；历史空域名展示“未知域名”。第三标签“域名统计”懒加载 `WebsiteDomainStats`，通过 `/api/admin/website-records/stats` 展示 7 / 30 / 90 天 UV/PV/Android 与 PC 下载触发、补零趋势、域名占比及页面 PV 排行。累计日 UV 与仪表盘口径一致，按各域名每日 UV 相加，同访客跨域/跨日可能重复；下载触发不代表安装完成。
- “数据与监测 → 访问与推广 → 分享记录”维护 App 推广记录，支持筛选、排序、详情事件分页、趋势、CSV 导出和单向失效；分享来源支持全部/Android/PC，列表与详情显示来源，来源筛选统一影响汇总/趋势/CSV；来源表示生成链接设备，与Android/Windows下载平台分开。筛选后UV为选中短码累计日UV之和；失效不删除、不恢复、不修改计数。推广隐私条款通过现有内容管理发布，不通过数据库迁移覆盖管理员内容。
- 歌曲 / 歌单分享记录使用独立 `/api/admin/shares`，支持类型、分享人关键词、有效性筛选和预览 / 复制扫码链接；只支持标记失效，保留历史。
- 网盘音乐管理支持批量上传与全局后台队列（`CloudMusicUploadQueueContext`，并发 3，关闭弹窗或切换菜单不中断，支持查看任务进度、失败重试与列表联动刷新）：第一步在浏览器本地通过 `music-metadata` 解析音频标签、时长、内嵌封面与内嵌歌词（支持同时选入同名外置歌词/封面图片自动配对）；第二步采用左右主从分栏逐项设置歌名、歌手、专辑、时长、状态、封面及在线编辑歌词文本（支持顶部一键批量填充歌手/专辑/状态）；第三步入队后自动执行会话创建、七牛直传、服务端 `stat` 轻量确认及正式状态落库。
- 网盘歌词转换集中于 `utils/cloudMusicLyrics.ts`：优先保留 native 原始 LRC（含 offset、多时间标签），其次使用 `timeStampFormat=milliseconds` 的 `syncText`，不将 `common.lyrics.text` 的去时间轴文本覆盖同步歌词；MPEG 帧时间戳不猜单位。文件扩展名按实际时间标签自动判定 LRC/TXT，无时间轴明确显示纯文本。编辑弹窗通过 `GET /api/admin/cloud-music/:uuid/lyrics` 懒加载当前已上传歌词原文，提供只读查看、复制和失败重试；不直接请求任意 URL。聚焦样本检查 `node server/admin/scripts/verify-cloud-music-lyrics.mjs`。
- 网盘音乐列表点击歌词格式标签复用同一个歌词原文弹窗。试听通过 `CloudMusicPlayerContext` 在后台布局全局持有，复用私有试听取链接口，右下角显示封面、歌名、播放/暂停和进度，切换后台页面继续播放。
- 用户投稿的 KRC/YRC 在同一个歌词原文弹窗查看，二进制 KRC 由服务端解码，弹窗根据歌词内容识别逐字时间轴。
- 版本发布（Android / PC）统一采用单上传按钮多选自动匹配 + 全局后台发布队列（`ReleasePublishQueueContext`，关闭弹窗或切换菜单不中断，支持查看任务进度、失败重试与列表联动刷新）：新建打开自动读取当前平台最新版本号递增预填（统一保留 `v` 前缀）；Android 优先匹配第一个 `.apk`（无 `.apk` 时兜底 `.aab`）；PC 强制匹配并暂存 `latest.yml`、`.exe` 和 `.blockmap`（缺项报错并暂存已选文件，选入 `latest.yml` 时解析其 `version` 忽略前导 `v` 比对，不一致时以 `v` 前缀格式绝对覆盖并提示检查）；点击保存入队后再并发直传所配置的对象存储供应商（七牛 / R2）并自动执行启用/发布。应用图标与「新功能截图」（截图支持多选或 Ctrl+V 粘贴）选择后仅作浏览器本地预览，不立即上传；在核对页点「加入发布队列」后，队列内先按固定 WebP 90% 质量压缩（图标长边 1024px / 2MB，截图长边 1920px / 5MB，不放大、超限逐步降尺寸），再与安装包一起上传并登记，按预览顺序合并到发布配置；压缩或上传失败使整个任务失败，重试复用已压缩与已上传结果。编辑模式支持通过 `GET /api/admin/desktop-updates/assets` 回显已有 PC 资产，仅重选对应槽位时覆盖替换。版本历史列表采用 `GET /api/admin/update-history` 分页与平台筛选，支持「导出记录」下载全部有效历史的 JSON 或 CSV。
- 文件管理增加用户歌单封面（playlist-cover）用途/标签/引用展示，pending可筛选；封面有引用或未满七天宽限期时禁止删除，不强制清引用。文件管理允许删除被版本引用的对象；界面应反映接口返回的删除状态与引用清理结果。完整删除发布历史仅允许非当前版本，当前版本须先发布替代版本。
- 文件管理支持按大小服务端分页排序、跨供应商勾选批量删除和二次确认。预检和执行返回逐项结果，关联曲目的网盘文件等受保护项需在相应业务页面处理。头像归属列与详情复用用户详情抽屉。
- 文件管理按实际文件类型为各用途的已上传图片提供压缩预览与确认替换。默认 WebP、质量 90%，可选 JPEG、调质量和长边上限；格式和质量记在当前浏览器。原图在列表标记「压缩前原图」，成功后可立即单条或批量删除。
- 勾选列表里的图片后可点「压缩所选」。`FileBatchCompressionModal` 对选中的可压缩图片应用同一套输出格式、质量和长边上限，继续遵循各文件的体积与用途限制。浏览器逐张压缩、上传和确认替换，逐项显示结果及节省体积，失败后可重试该项。默认跳过可能包含动画或多帧的图片，须明确同意才转静态图。
- App 推广图标保存才切换引用，当前图标禁止删除；二维码地址仅允许本站 HTTPS `/app-share/`，不允许手填 code。
- 用户详情 Drawer 的「资产与同步」按 `/api/admin/users/:id/library` 分页查看分类曲库，默认 20 条（可切换 10/20/50/100）（支持 `favoriteSongs` / `favoritePlaylists` / `userPlaylists` / `playlistTracks` / `listeningHistory` 与 `active/deleted/all` 墓碑筛选），并通过 `UserSyncLogsPanel`（`/api/admin/users/:id/sync-logs`）只读排查同步变更日志与 `syncLogFloor`；不暴露密码 hash。系统 VIP 与第三方音乐账号分离，不支持永久 VIP；启用必须设置未来到期时间，关闭写入 `0 / NULL`。
- “验证码记录”位于「用户与账号 → 账号治理」，支持多维筛选、分页和删除；保留 email / phone、用途与发送 / 验证 / 过期 / 失败状态语义。
- 反馈管理使用 `pending`（进行中）/ `replied`（已回复）/ `processed`（已关闭）三态：`replied` 只能由一次性回复动作产生，`PATCH /status` 只接受 `pending` / `processed`；已回复记录不可恢复为进行中。详情支持回复文字 + 最多 9 张回复图（对象存储凭证、直传、登记，单张 10MB），关闭已回复记录前必须提示「用户不再收到回复提醒」。类型文案与筛选项读取「反馈表单配置」，未知类型回落原始值；列表不再展示联系方式，详情保留历史只读。故障页支持 Android `play_url`、PC `desktop_network` 与崩溃 `app_crash` 筛选、详情、JSON / ZIP 导出和级联删除。
- 一起听后台支持在线 / 历史列表详情与在线房间安全解散，不影响普通用户接口契约。专属消息硬删除不提供客户端撤回语义；公告停用不删除历史及回执。
- 「系统公告」支持按手机端 / PC / 全部平台和 App 版本投放。当前版本在保存时锁定发布版本，常规编辑保留快照，可手动重新选择。新公告统一为投放协议 V3 / 内容 Schema v2，历史记录由服务端迁移，不支持旧动作模型。列表与预览显示投放条件、等待时间与前往动作，正文编辑器支持文字颜色、斜体和高亮块 App 页面跳转。共享规则见[跨模块契约](../../../agents/CROSS_MODULE.md)。
- 公告管理独立读取 `/api/admin/announcements`，工作区保留列表筛选、页码和编辑草稿。列表分页前将启用公告置顶，同一状态按展示时间从新到旧排列。编辑弹窗与列表共用 `AnnouncementPreview.tsx`，桌面并排、窄屏可切换。图片沿用对象存储直传和完成登记，上传中禁用保存。删除通过列表确认并按公告 ID 执行。已读回执沿用原分页接口。
- 邮件 provider 默认含 `aliyun / 阿里云`、`resend / Resend`。端点批量替换只修改 hostname，保留协议、端口、路径，替换后仍须“保存端点”。
- 「内容与资源 → 资源与文件 → 音源配置」（`/music-sources`）管理音源启用、试运行、下载开关、服务地址及代理模式。基础服务地址支持公共 music-service 地址和逐源覆盖，酷狗概念版单独配置地址。酷我 W/WN 搜索可独立开关并统一通过 WN 取链。其余能力列只读，支持单源试运行文案与地址差异检查。网关签名配置仍通过「网关与端点」维护，批量域名替换仍在音源配置。
- 服务发现的 API / realtime 地址须为纯 origin，仅 HTTPS（开发 localhost 可用 HTTP），不带认证信息、路径、query 或 hash；更新 feed 可含路径，但必须是无认证信息、query、hash 的 HTTPS URL，后端保存时也须校验。
- 「数据与监测 → 反馈与故障 → 反馈管理 → 反馈表单配置」（`/feedback?tab=config`，页面 `src/pages/system/SystemFeedbackFormPage.tsx`）维护反馈类型（value/label/hint，1-12 项）与描述字数、单张图片大小、图片数量三项限制，通过 `GET/PUT /api/admin/feedback-form` 读写 `dynamic_configs.feedback_form`，前端校验与服务端一致；不再使用 `runtime_configs` 的 `feedback.*` 定义。
- 动态配置支持 `html / string / number / url / object_array / string_array`。对象数组逐个对象填写键和字符串值，字符串数组逐项填写单个输入框，由表单编码为 JSON 文本提交。`gain_method` 对象使用「显示状态」下拉框设置 `enable`，字段见[公开读取接口](../../apidoc/config/getDynamicConfig.md#提升配额获取方式)。运行时策略通过 `/api/admin/runtime-config` 维护。听歌等级配置按 `expectedVersion` 乐观并发整组提交，区间规则查阅[跨模块契约](../../../agents/CROSS_MODULE.md)。
- 下载换源独立配置面板 `components/songDownloads/DownloadSourceFallbackSection.tsx` / `DownloadQualityMappingSection.tsx`，默认关闭，独立读取保存策略及映射，复用 `useDownloadQuotaWorkspace` 草稿管理。
- 「用户与账号 → 权限与配额 → 播放与下载」（`/download-quota`）包含下载权限和下载统计的平级 Tab。下载权限维护全局下载开关及按账号查询和批量设置三态（`inherit` / `allow` / `deny`）。播放与下载独立保存游客播放、音质和下载配额，三组分别沿用 `/api/admin/song-playback/policy`、`/api/admin/song-playback/quality-policy`、`/api/admin/song-downloads/tier-policies`。`src/constants/playbackDownloadSettings.ts` 的 16 个配置键在 Admin 由该页统一编辑。原运行策略独立入口已移除，旧链接按分组跳转至新配置页面。`useDownloadQuotaWorkspace` 保留跨标签草稿，对读取失败的分组提供单独重试。原 `/user-permissions` 路由已废弃。
- 「用户与账号 → 权限与配额 → 播放与下载」的概览与排行、下载流水、配额用量明细三个平级 Tab（复用 `SongDownloadsPage.tsx`）提供下载概览与 Recharts 趋势、Top 排行、用户/设备下载流水及配额用量明细列表（四档配额与单次批量下载上限策略配置已迁移至「用户与账号 → 权限与配额 → 播放与下载 → 播放与下载配置」，用量列表与单/批量覆盖弹窗仍保留在本页），Top 排行和下载流水均可按 QQ、汽水、咪咕、千千、5sing 和哔哩哔哩筛选。支持多选 Modal 与列表多选批量配置。「用户与账号 → 账号治理 → VIP 批量运营」（`/vip-operations`，页面 `VipOperationsPage.tsx` + `components/users/AdminUserPicker.tsx`）选人与策略平铺在同一页面、不再套弹窗：第一步在用户列表内搜索（用户名 / 邮箱 / 用户 ID）并勾选，服务端分页、跨页保留勾选，列表直接显示当前 VIP 状态；第二步叠加时间与升档，提交前用确认框汇总人数与策略，不再要求手工粘贴邮箱或 ID。用户编辑弹窗隐藏 VIP 档位选择；「运营与增长 → 增长活动 → 兑换码管理」（`/redemption-codes`，页面 `RedemptionCodesPage.tsx` + `components/redemption/RedemptionCodeTable.tsx`）支持按批次命名与聚合管理（左栏批次列表、右栏批次内码分页与搜码定位）及「全部兑换码」直查切换、批量停用与删除（已使用码禁止删除、已核销完锁定状态），以及核销流水查询。
- 「运营与增长 → 客户端展示 → 侧栏菜单」（`/sidebar-menus`，页面 `SidebarMenuManagementPage.tsx`）维护【内置入口控制】（显隐、名称覆盖、图标及颜色，KLAUTO 默认关闭并控制双端侧栏）、【横栏区块】（有序多区块 `listSections`，支持标题或自动分割线）、【宫格入口】（每行固定四列，手机侧栏可选顶部或底部位置，桌面从顶栏打开），支持七牛图片直传 `usageType='sidebar-menu-icon'` / HTTPS 图片 / SVG 源码 / 预置图标、文字/一次性红点/常驻红点及版本号重置，以及统一 ActionBinding 动作配置（支持 Android / PC 独立覆盖）；右侧 `SidebarMenuPreview.tsx` 对齐最新客户端样式（固定头像区与扫一扫胶囊、可滚动四列宫格与列表、底部「扫一扫/反馈/设置」）实时预览。
- 「运营与增长 → 客户端展示 → H5配置 → 业务页面」（`/business-pages`，页面 `BusinessPagesPage.tsx` + `BusinessDomainReplaceModal.tsx` + `BusinessPageLinkPicker.tsx`）集中配置 H5 业务域名（`businessPages.domain`）、拉取 `app-h5` 页面清单（优先远程 `{domain}/h5/pages-manifest.json`，不可达回落本地 `web-h5/pages-manifest.json`）、配置 H5 顶栏右上角导航总开关与按页面枚举显隐开关（`businessPages.nav`），通过后台 HMAC 签名令牌 `previewType=admin` 在右侧 iframe 内交互预览真实 H5 页面并切换视口/深浅色/原生顶栏与模拟身份（`guest`/`standard`/`vip`）以及实时联动右上角导航配置，同时支持先预览 Diff 再批量替换侧栏/九宫格、公告、动态配置（`url`）与发现页中的旧业务域名，并在公告、侧栏/九宫格、动态配置与系统发现页表单中提供业务页面快捷选取填入与推荐打开模式自动联动。
- 业务页面的域名、导航、清单和预览授权各自加载并显示错误。域名与导航分别保存，切换工作标签保留草稿、清单筛选和选中页，关闭及刷新有统一确认。H5 预览使用已保存域名和当前导航草稿，窄屏可切换目录与实时预览。配置搜索定位到「H5 业务域名」和「H5 业务导航」。
- 「运营与增长 → 增长活动 → 签到管理」（`/checkin`，页面 `CheckinManagementPage.tsx` + `components/checkin/CheckinLogsTab.tsx` + `CheckinConfigTab.tsx`）提供今日/近7天/累计签到与奖励发放统计、多维流水筛选分页，以及总开关、同设备每日限签账号数、规则说明与第 1~7 天循环阶梯奖励（额外下载次数 / VIP 时长 / 两者兼得，联动 `song_download_vip_tiers`）配置。

- 「侧栏菜单」的横栏与宫格入口均支持 item 级「定时红点规则」（2026-11-30）：`SidebarMenuItemModal.tsx` 配置 `badgeRule` 的 `mode`（`off` / `always` / `scheduled`）、`period`（`hourly` / `daily` / `weekly` / `monthly`）与周期内起止分钟，`types/sidebarMenu.ts` 提供默认值与中文摘要，列表展示规则标签；`SidebarMenuPreview.tsx` 按 UTC+8 当前时间对两类入口分别判定并每 60 秒刷新预览。`scheduled` 表示周期起点显示、本周期点击该入口后隐藏、下个周期自动重现，点击消除只与红点自身有关；`always` 常显不消除，`mode=off` 兼容旧 `badgeType`。预览按当前周期显隐，不模拟客户端点击消除状态。字段说明见[侧栏菜单接口](../../apidoc/config/getSidebarMenu.md)。

- 用户管理顶部「批量 VIP 操作」左侧显示默认头像圆形预览与「更换默认头像」按钮；选 JPG/PNG/WebP 后直接裁切压缩，复用小文件上传凭证直传七牛/R2 公开图片空间，完成核验后自动生效，无需二次弹窗，成功立即刷新预览和用户列表。仅影响使用默认头像的账户及后续注册用户，保留自定义头像。

## 号池配置、凭据来源与投稿人展示（2026-12-06）

- 新增「号池配置」页（`/music-credential-pool`，`MusicCredentialPoolPage.tsx`），包含运行策略（自动审核/复检/奖励/预查限流）、投稿审核、校验日志（含 `ValidationDetailDrawer` 脱敏快照详情）、发放记录（失败重试）、投稿人及任务记录（`PoolTasksPanel` 手动触发复检与结算）。
- KG/WY/QQ 待审投稿支持「手动检查」，弹窗即时展示本次投稿凭据的登录状态、VIP 结果、按北京时间格式化的逐项 VIP 明细（含有效/已过期状态）及脱敏上游响应；原始响应默认全部折叠，仅供排错展开。托管账号「账号检测」弹窗在用户信息模式下同样展示 VIP 明细并默认折叠原始响应。关闭弹窗后通过或拒绝，点击通过会重新校验。
- `ScheduledTaskDetailDrawer.tsx` 映射 `CREDENTIAL_VIP_CHECK`（投稿凭据复检）与 `CREDENTIAL_REWARD_SETTLEMENT`（投稿下载次数结算）；`MusicCredentialsPage.tsx` 支持按来源（全部/用户投稿/管理员）筛选、展示投稿者/审核/会员校验/今日调用列及重检操作；`UserManagementTab.tsx` 在 VIP 列旁展示「投稿人」纯身份标签与累计奖励 Tooltip。

音源凭据「接口登录」由 CredentialLoginPanel 管理，与「平台调度与客户端参数」并排等宽展示，窄屏上下排列。酷狗音乐、酷狗概念版、网易云音乐、QQ 音乐共用音源切换栏和地址配置、扫码、短信、凭据保存表单，通过 `api/credentialLogin.ts` 对接各自接口。配置保存在服务端数据库，保存配置或切换音源时结束旧会话，未保存配置需先保存或撤销。

- 「接口登录 → 酷狗概念版 → 查看原始响应」打开 `KgLiteLoginResponseModal`，按阶段展示 HTTP 状态、完整 `Set-Cookie`、原始 JSON 与会话 Cookie。界面只在当前登录会话内存展示，切换音源、取消、保存或本地会话超时会清除。保存后切到「托管账号 → 酷狗概念版」列表。见 [音源凭据接口登录](../../apidoc/admin/musicCredentialLogin.md#酷狗概念版登录联调)。

## 播放器主题管理
- 运营与增长 → 客户端展示 → 播放器主题；支持分类、排序、ZIP 直传、可视化搭配生成同一 ZIP、版本发布/下架/回滚。上传不自动上架；复用存储上传与统一响应。

- 播放与下载新增同级「永久次数流水」Tab（ExtraQuotaLedgerTab），支持用户/设备、来源、收支、日期、关键词筛选、汇总、分页、详情、CSV（最多 10000 条）、完整历史余额对账。配额用量的额外次数和用户列表图标直达指定主体，使用独立工作区状态。流水禁止编辑/删除；管理员通过现有配额调整纠正余额，提交 ID 防重复实际增减。

- 「用户管理」`/users` 为用户列表与权益发放记录双 Tab；批量权益入口复用 AdminUserPicker（最多 500 人），单用户入口同弹窗。发放预览、任务确认、历史筛选、失败重试和详情组件集中 `src/components/benefitGrants/`；旧批量取消 VIP 独立保留，通知为禁用预留项。批次与永久次数流水通过 ID 双向跳转，进行中的历史/详情每 2 秒刷新，隐藏页面不请求。见 [权益发放接口](../../apidoc/admin/userBenefitGrants.md)。

- 「播放与下载配置 → 下载配额策略」复用 `TierPoliciesSection` 的数字输入和保存机制管理全局 `dailyHardLimit`（默认100），区别于常规日配额和单次批量上限。

- 「号池配置」重命名「萤火计划」，原 `/music-credential-pool` 路由保持不变。`FireflyActivitySettingsPanel` 负责活动配置、隐私开关、规则变量快捷插入/复制与预览，独立于运行策略、成长值配置。

- 用户详情认证日志和设备详情审计日志复用 UserDeviceAuditPanel，按 offset/limit 分页；安装实例和 IP 变化只提示审计线索，不视为硬件身份或自动封禁依据。

- 设备与账号下载周期配额同时约束常规下载，设备上限默认动态跟随当前有效账号/游客档位（含 VIP 与独立覆盖），Admin 可切换固定设备模式，设备累计使用量不随身份变化而重置；常规扣次取两主体可用额度的最小值；余额不足可用账号永久额外次数补足，额外不计入任一普通周期，仍受全局单日最大下载量（账号和设备各自累计）限制。历史设备 ID 按指纹归并，成功取链只记录一次，失败不扣次。关联账号数量仅用于审计。

- 设备详情的安装实例、历史批次 Tab 由 DeviceInstancePanel / DeviceLegacyBatchPanel 提供验签实例列表、人工拆分合并、历史批次归属和分页操作流水，核实原因必填；不自动按 IP 或账号拆分。

- 缓存管理 V2（`/music-cache`）：MusicCacheRuntimeCard 展示本地容量、有效/过期、进程内存、Redis 实例/业务占用和分层计数；MusicCacheConfigCard 复用音源配置 revision 保存容量策略；明细走 offset/limit 分页，分层清理明确作用域与截断提示。Redis 全局配置只读。

- 用户与设备详情统一由 AdminDetailDrawerProvider 管理单一右侧 Drawer，支持双向导航与返回，按 Tab 懒加载并使用服务端分页。原 /user-assets 路由已废弃，不提供重定向；曲库及同步日志归入用户详情。

- 右键只绑定真实行，保留操作列、选中状态和二次确认。复用 `useRowContextMenu`、`RowContextMenu` 与 `RawRecordProvider`。关闭时清理快照，字段可见性见[原始记录接口](../../apidoc/admin/rawRecords.md)。

- 数据库管理沿用 `/database-migration`，新增「版本与校验」Tab，显示代码/数据库版本、可信基线、启动耗时及版本记录分页、详情 Drawer、只读完整校验任务和报告导出。原数据迁移与备份流程保留。接口见 [Schema V2](../../apidoc/databaseMigration/schema.md)。

- 应用基础 → 节点管理（/system/nodes）：从机主动注册、主机独占接管、心跳开关与间隔及超时设置，保存后动态生效。参见 [节点管理](../../apidoc/admin/nodes.md)。

- 原始记录 V2：普通数据库单行表格优先复用 `components/table/RawRecordTable.tsx`，使用已登记实体和真实 rowKey，复用既有业务回调，不重复实现菜单或从 DTO 拼装原始数据。已覆盖反馈、故障、公告/已读、文件、版本、网盘、歌曲分享、签到、下载及永久次数流水、兑换码/兑换流水、权益批次/明细、私信、官网访问/下载、推广及明细、定时任务/执行、FAQ/用户提问、取链及客户端日志/上报/审计、用户设备审计、音源凭据账号及刷新历史。原始数据 Provider 必须覆盖用户/设备详情侧栏。聚合、配置、运行时、复合主键及非表格列表另行适配；危险操作继续使用原操作列及确认。

- 「概览 → 接口管理」（/interface-management）在独立工作标签中 iframe 嵌入 music-service 管理面板，地址由管理员手动保存到 Server 的专属运行配置，支持修改、清除、复制地址及刷新。使用独立受信任 Origin，HTTPS 后台不允许 HTTP iframe；不转发 Pisa 登录凭证。music-service 与其反代须配置父级 Origin 白名单，管理 API 的网关鉴权仍由其自身部署保障。详见 [接口管理](../../apidoc/admin/interfaceManagement.md)。

- 一键代理与基础服务地址随音源草稿、保存与 revision 校验一起提交。客户端启动或手动刷新首页时读取生效模式。覆盖 KG、WY、QQ、KL 的歌曲搜索、评论、歌词、下载音质查询，以及 KG 联想词和搜索热词。

- 播放路由策略只保留最低档播放路由与 WY realIP；旧 nonVipQualityCount 固定 5，仅用于兼容旧版客户端。

- 系统与安全 → 系统日志（/system/logs），使用 AdminTabbedPage 扩展，首个「登录日志」Tab 支持账号/IP/结果/日期筛选、分页、详情抽屉、右键原始数据。只读。

- KL 接口登录可独立开启萤火计划投稿；托管账号与号池管理支持 KL 来源筛选、检测、刷新任务、历史、会员重检、审核和奖励明细，独立调度模式。

- KG/KL 凭据设备绑定 V2：托管账号的检测弹窗展示脱敏 DFID、绑定状态、注册及最近使用时间；音乐缓存配置的全局 KG DFID 仅供匿名请求。完整设备绑定不对普通接口公开。

- 萤火双登录 V1：KL 登录配置支持 server_login/client_login/both 及默认模式；号池列表按登录方式筛选，按音源显示渠道计数和刷新结果。诊断弹窗仅显示白名单脱敏响应，已审核凭据的设备信息及授权观察周期单独展示。待审复检按现行自动审核策略自动入库，关闭弹窗刷新列表。

- 「文件管理」（`/files`）正下方新增【音质目录】（`/quality-catalog`，`QualityCatalogPage.tsx`），调用 `GET /api/admin/music-sources/quality-catalog` 只读汇总全系统所有音源支持的音质名称、协议键、枚举值、排序权重、可下载状态及直连/服务端查询方式，支持按音源/方式/关键词筛选及导出 Markdown / JSON 便于排查与扩展；KG 与 KL（`kg-lite`）均已扩展至 12 档（含 `viper_atmos`、`viper_clear`、`viper_tape`、`viper_hifi`、`dolby`、`multichannel`、`acappella`、`super`），WY 补充 `wy-level:vivid`。

- 「播放与下载」（`/download-quota`）新增「下载排行榜」Tab（`DownloadLeaderboardTab.tsx`），对接 `GET /api/admin/song-downloads/top-subjects`，提供账号榜与游客设备榜切换、时间周期与自定义北京时间日期范围、音源/平台/关键词筛选，按下载次数、活跃天数、下载批次、最近下载排序及分页、CSV 导出（最多 10000 条）；账号行可直达用户详情的「下载记录」Tab，游客设备行可跳设备详情。用户详情抽屉新增「下载记录」Tab（`UserDownloadsPanel.tsx` 复用 `SongDownloadRecordsTab` 的 `fixedUserId` 模式），仅查询该 `user_id` 的下载流水，支持日期/音源/平台/关键词筛选、分页、详情抽屉与原始记录。排行榜为只读聚合，不提供统计结果增改删。
