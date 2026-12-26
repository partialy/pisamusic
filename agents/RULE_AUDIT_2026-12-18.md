# 规则自动验收盘点与文档瘦身建议

2026-12-18 · 基于 `dev` 工作区，基线 `e0e7f9e5`。这是一次盘点快照，供安排测试和整理文档时查阅。日常开发仍按[根索引](../AGENTS.md)选读。文中的行号对应盘点前版本。

**建议先修复测试入口，再补关键断言。** 优先验证下载扣次、同步过程中的数据完整性、账号隔离、图片上传和隐私输出。入口文档先处理手机端与桌面端，两份占六份 `AGENTS.md` 字节数的 84%。

| 可自动验收的场景 | 组数 | 本次找到的主要证据 |
| --- | ---: | --- |
| 有专项检查或命令 | 24 | 命令、配置或构建任务 |
| 有相关用例或样本 | 40 | 用例源码、测试向量或部分链路测试 |
| 需补关键链路 | 21 | 缺少相应验收或入口不完整 |
| 需先统一预期 | 3 | IM 图片、诊断日志、原始记录 |
| **合计** | **88** | 每组按证据列的首个标记只计一次 |

[现有入口](#现有自动化是否能在全新检出中使用) · [规则分歧](#先核准这些预期) · [验收清单](#可自动验收的规则) · [瘦身方案](#瘦身方案) · [实施顺序](#建议执行顺序和完成标准)

## 盘点范围与证据

- 核心 9 份为根、手机端、桌面端、Server、Admin、H5 六份 `AGENTS.md`，加后端细则、官网规范和跨模块契约。另查 14 份材料，包括双端 UI 与组件、Admin 一致性审计、缓存阶段记录、四份共享协议、两份流水线说明、功能清单和客户端适配清单。
- 扫描 `server/apidoc/` 下 203 份 Markdown 的链接和索引，按领域抽查接口、实现和测试。结合[集中验收表](../docs/2026-12-10/双端集中验收检查表.md)、[日志字典](../docs/2026-12-07/PM日志事件字典V1.md)及专项说明。历史计划、旧验收数字、发布记录不作为现行硬约束。根索引所指 `sites/pisa-workbench/AGENTS.md` 在本工作区缺失，`sites/` 受忽略，未评估其内部规则。
- 合并同一行为在不同模块的重复描述，按可独立安排的验收场景计组。未逐条审计全部接口参数。仅静态盘点，未运行测试、调用真实服务或执行部署。文件数、命令数都不能换算为规则覆盖率。

### 现有自动化是否能在全新检出中使用

| 范围 | 静态核对结果 | 首要处理 |
| --- | --- | --- |
| [手机端构建](../pm/app/build.gradle.kts) | Git 跟踪的 `src/test`、`src/androidTest` 中，含 `@Test` 的文件分别为 263、19，各含 1 个示例。`preBuild` 已挂轻提示和品牌加载两项检查 | 区分本机单测与设备测试。编译、预构建检查都不代表设备用例已执行 |
| [桌面端脚本](../yixi/package.json) | 34 个 `test:*`。134 个跟踪的 `*.test.* / *.case.* / *.spec.*` 中，按配置 include 和脚本显式路径匹配 123 个，另有 11 个未直接命中。默认配置仅选一起听 | `test:service-discovery`、`test:direct-message` 本地无匹配。`test:im`、`test:player-controls`、`test:power`、`test:playlist-tracks` 仅命中忽略文件。另查到本地未跟踪的 `*.test.ts` 共 23 份 |
| [Server 脚本](../server/package.json) | 27 条 `test / test:* / verify:* / check:*` 中，12 条直接目标均受跟踪，9 条依赖仅本地存在的目标，6 条本地也缺目标源。`src` 跟踪的 99 份测试候选中，脚本仅直接点名 16 份 | 用 `tsconfig.json` 的 `src → dist` 映射核对，不能拿残留 JS 兜底。未直接点名的 83 份先检查独立运行条件与间接引用 |
| [Admin](../server/admin/package.json) | 有 `test:faq-v2` 和 [`test:raw-records:browser`](../server/admin/tests/rawRecordSmoke/README.md)。另有 `pageApiAuthorization.case.ts`、`faqBatch.case.ts`、`faqMarkdown.case.ts` 未由这两个命令直接点名 | 沿用模拟请求的浏览器验收，扩到草稿、权限、分页。原始记录页面模拟结果与数据库投影分开核实 |
| [H5](../server/app-h5/package.json)、[官网](../server/agents/WEBSITE.md) | H5 有类型检查及构建，官网是静态目录。两处未发现受跟踪的同类测试文件。部分代理、数据统计由 Server 用例承接 | 补页面清单与请求比对、双宿主模拟、静态 SEO 和浏览器导航用例 |
| [Gitee Go](../.workflow/deploy-server.yml)、[GitHub Actions](../.github/workflows/deploy-server.yml) | 都安装三套锁定依赖并执行 `build:release`，未看到上述专项命令成为发布前置步骤 | 建独立的只读检查，与发布触发分离。不能用一次成功发布证明业务断言通过 |

Server 六条缺源命令为 `test`、`test:fault-reports`、`test:analytics`、`test:listening`、`test:listen-together`、`test:direct-messages`。九条依赖本地文件的命令为 `test:file-management`、`test:runtime-config`、`verify:sync`、`verify:mysql57`、`check:mysql57`、`test:mysql57:ddl`、`test:mysql57:migration`、`verify:databases`、`verify:setup-http`。

先核查[根忽略规则](../.gitignore)、[桌面端忽略规则](../yixi/.gitignore)和脚本目标。仅纳入经审查的测试源码、无敏感数据的样例和必要脚本。检查命令存在、匹配非空、文件受跟踪、实际执行数和跳过原因分别记录。Redis、MySQL 5.7 或设备不足时标记未验。

### 先核准这些预期

| 范围 | 当前分歧与证据 | 验收处理 |
| --- | --- | --- |
| 图片上传 | 根规则要求统一预处理。手机端 [ImAttachmentUploader](../pm/app/src/main/java/cn/partialy/pm/im/ImAttachmentUploader.kt) 96–148、桌面端 [imAttachmentService](../yixi/electron/im/imAttachmentService.ts) 207–252 有独立编码和原图分支。`ImAttachmentHelperTest` 还要求部分输入跳过压缩 | 区分显式原图、动画、小图和编码失败。按根规则记录偏差，不能从已有实现推定豁免。分别断言是否申请凭证、实际发出哪份字节 |
| 手机端诊断 | 手机端规范 644–645 要求脱敏凭据和搜索词等。[字段策略](../pm/app/src/main/java/cn/partialy/pm/logging/privacy/LogFieldPolicy.kt) 和 [单测](../pm/app/src/test/java/cn/partialy/pm/logging/LogSanitizerTest.kt) 保留多类诊断字段 | 对落库、导出、上报分别注入合成标记并比较允许字段。当前材料只能证明该层预期不同，不能推断线上泄漏 |
| Admin 原始记录 | [接口说明](../server/apidoc/admin/rawRecords.md) 70 要求隐藏未知列、过滤嵌套敏感值。[实际用例](../server/src/db/admin/rawRecordStore.case.ts) 29–37 要求部分此类值可见 | 单列可见性决策。先测管理员鉴权、密码哈希不可读、禁止缓存、关闭清空、审计不存值。勿以模拟前端占位代替真实响应检查 |
| 取链扣次 | 后端 151 与 158、253 相反。[下载协议](../server/apidoc/songDownloads/overview.md) 128、[发放实现](../server/src/services/musicLinks/downloads.ts) 和 [用例](../server/src/services/musicLinks/finalization.case.ts) 一致 | 模拟同任务预检、发链、缓存重签、未发链失败，累计扣次依次为 0、1、2、2。仅续传字节不重新发链时不再扣。本地自定义源成功不调用代理 |
| 评论写入 | 跨端 115 统一写开发态。手机端 841 已开放 Release，桌面端 [主进程](../yixi/electron/music/songCommentWrites.ts) 17 在打包态拒绝 | 用平台 × 发布形态矩阵。共用本人证据、账号世代和未知结果禁重发用例，开放开关分端测 |
| H5 导航 | Server 入口 18 写只读 `ready`，实际 [h5NavConfig](../server/app-h5/src/utils/h5NavConfig.ts) 74–80 优先显式开关。[清单](../server/app-h5/src/pages/manifest.ts) 已有 `/boost`，H5 路由清单漏列 | 覆盖总关、显式开关、缺省回退、预览覆盖。由清单生成路由表，子页依赖归父页 |

## 可自动验收的规则

每行给出可观察结果与可复用入口。**入口** 表示仓库已有相应命令或构建检查，**用例** 表示有相关测试文件或数据，**待补** 表示该关键链路仍需单独验证，**分歧** 表示先核准预期。相关用例只证明有基础，不保证覆盖整行。标注“提示”的项目仍由人判断。下表以文件短名定位测试，Server 省略 `.case.ts`，手机端省略 `.kt`，脚本按所属模块查找。

### 仓库、公共规范与共享协议

依据 [根规范](../AGENTS.md)、[API 通则](../server/apidoc/common/overview.md)、[动作协议](../shared/pm-action/README.md)、[内容协议](../shared/pm-doc/README.md)、[局域网协议](../shared/lan-link/README.md)和[自定义音源](../shared/custom-source/README.md)。

| 编号与主题 | 方法 | 可观察结果 | 依据与缺口 |
| --- | --- | --- | --- |
| G01 范围与资产 | Git 差异 | 提示受限目录变更、新嵌套仓库、签名资产、运行库、日志、上传和构建产物入库。仅检查变更元数据 | **待补**　显式授权和是否读取过受限目录无法从差异推定 |
| G02 维护联动 | 链接与差异 | 相对路径可解析、同仓引用在全新检出中存在、标题锚点有效。新功能查日期、模块和路径，v2 查受影响端和切换状态 | **待补**　[功能清单](../功能清单.md)和[适配表](../CLIENT_ADAPTATION.md)是否该改先提示，避免普通修复被误拦 |
| G03 代码规模 | 静态 | 分模块统计新增及变大的文件。通用规范建议不超过 1000 行，Server 500 行提醒、超过 1000 行按后端硬约束列出 | **待补**　存量、生成文件单列，生成文件改生成器 |
| G04 文案与名称 | 资源扫描、界面 | 中文显示映射覆盖枚举、空态和错误。注入英文异常后普通文案不透传。人类可读名称符合根规范 | **用例**　`localization.case.mjs` 仅动作元数据。品牌、协议预览、技术标识等例外人工抽查 |
| G05 分页 | 契约 | 首尾页、空页和越界验证 `offset/limit`、外层响应及 `list/total/offset/limit/hasMore`。保留旧客户端结构和独立 v2 | **待补**　建立通用断言。排除同步游标、未读队列、官网固定条数试听等特殊协议 |
| G06 协议生成 | 静态 | 分别运行 `node shared/pm-action/generate.mjs --check`、`node shared/pm-doc/generate.mjs --check`，任一产物与源定义不一致就报错 | **入口**　两个生成器。还应验证生成路径被跟踪 |
| G07 快捷动作 | 跨语言用例 | 同一输入在两端解析一致。空平台不投放，拒绝非法参数组合，语法可解析也必须通过宿主授权。普通浏览链接与原生动作来源权限分测 | **用例**　`protocol.case.mjs`、`host-security.case.mjs`、`PmActionProtocolV2Test`、`test:action` |
| G08 PMDoc | 契约、渲染 | 拒绝裸 HTML、CSS、非法层级与带凭据外链。模板安全插值，未知块跳过且后续内容正常，旧数据升级保留语义 | **用例**　`pmDocService`、`pmDocV48Migration`。补双端渲染共用样例 |
| G09 局域网联动 | 向量、模拟时钟 | 比对发现包、24 字节帧头、完整音频帧、单调时钟和漂移阈值，拒绝超长包与错误帧 | **入口**　`test:lan-link`，另有 `LanLinkProtocolTest` 和 `test-vectors.json` |
| G10 音源脚本 | 单测、隔离进程 | 超限或非法编码拒绝。预览不生效，确认令牌仅用一次，取消、超时、更新后旧任务不能回写。脚本不在主业务进程执行 | **入口**　`test:custom-source`，另有 `IsolatedRuntimeDeviceTest`。补安装态 Worker 资源加载 |
| G11 音源传输 | 受控网络 | 逐跳验证地址、响应类型和长度，无业务凭据。逐曲事实不足不伪造音质，权限拒绝或结果不明不盲目换源 | **用例**　`CustomMediaTransportTest`、`networkPolicy.test.ts`、`metadata-facts-cases.json`。用模拟解析和本地替身 |

### 跨端账号、同步与数据安全

依据 [跨模块契约](CROSS_MODULE.md) 5–52、[同步接口](../server/apidoc/sync/getSyncChanges.md)、[歌单封面](../server/apidoc/playlistCovers/overview.md)、根图片及缓存规则。缓存历史见[阶段记录](CLIENT_REQUEST_CACHE_V1.md)。

| 编号与主题 | 方法 | 可观察结果 | 依据与缺口 |
| --- | --- | --- | --- |
| C01 账号与设备 | 接口、模拟时钟 | 验证码各用途共用限额，429 返回等待时间且倒计时可恢复。单码只成功一次，注册限制不拦已有账号登录 | **用例**　`authGuard`、`deviceInstance`。补两端倒计时与重启 |
| C02 安装和会话 | 集成 | 跨独立库拒旧会话，未安装仅允许安装流程。设备封禁拦截，服务不可用进本地模式。账号封禁按到期时间生效，兼容旧端状态 | **用例**　`userAccount`、`schemaV2`。补冷启动、HTTP 和实时连接对照 |
| C03 资料与权益 | 契约 | 省略字段保留，显式 null 清除。公开分享、房间、H5 不泄露私有资料。系统 VIP 到期立即失效，与三方会员分离 | **待补**　同一账号在本人、公开、宿主三种响应中的字段集合 |
| C04 同步游标 | 状态机、双客户端 | 增量按实际消费版本推进。快照未齐不删除，版本变化 409 从头收集，保留 pending。push 返回版本不推进 pull，旧端能结束 | **用例**　`FavoriteSyncRulesTest`、`syncService.test.ts`。桌面端需单独选 `tests/vitest/vitest.sync.config.ts` |
| C05 冲突与删除 | 事务、乱序 | 同时提交父删除和子更新，交换顺序结果相同。迟到子项不能复活，重复 opId 不重复生效。登出不清另一账号待推送项 | **用例**　`librarySortSync`、`playlistSourceSync`。补两端离线重放 |
| C06 排序与收藏 | 共享样本 | 按账号、列表隔离，手动序移除失效键并追加新键，中文、同名与同歌手稳定排序，收藏时间不变，当前播放队列不重排 | **用例**　`librarySort.test.ts`、`LibrarySortUploadTest`。补两端同输入同输出 |
| C07 排序分块 | 事务 | 未协商不推，缺块不发布，重传和最后确认幂等，设备间不串块。旧客户端拉取能越过新实体 | **用例**　`librarySortSync`。补中断重启后再提交 |
| C08 本地占位 | 序列化 | 只同步稳定逻辑标识和允许的元数据。绝对路径、URI、私有播放标识、歌词、授权串不能进入公共载荷 | **用例**　`SyncPayloadsTest`、`librarySortSync`。补双端出站样本 |
| C09 封面归属 | 竞争、集成 | 新增末项无图不向前找。完成上传只建资源，旧代次不覆盖新编辑。引用中、宽限期内不得回收，受管副本重试不再编码 | **用例**　`LocalPlaylistAutoCoverRulesTest`、`fileImageReferences`。补并发替换与清理 |
| C10 图片编码 | 样本、设备 | 伪格式、超像素和超字节拒绝。校正方向、不放大、去元数据，按根策略验证各用途输出格式、尺寸、体积和更严服务端限制 | **入口**　`test:image-compression`，另有设备 `ImageUploadControllerTest`。音频内嵌封面不作独立上传处理 |
| C11 上传顺序 | 模拟上传 | 多图中间一张失败、取消或切号，旧批次凭证请求为零。成功时文件名、MIME、大小与真实字节一致，编辑取消保留原附件 | **分歧**　先核准 IM 原图分支。另补反馈、头像、投稿、歌单及桥接入口调用顺序 |
| C12 公共请求缓存 | 模拟时钟、网络 | 先能力检查后命中。明确公开才落盘，未证实不合并。无私有数据或临时链接。有效期不回源，上海零点、禁用、清理后迟到结果不能写回 | **入口**　`test:request-cache`，另有设备 `RequestCacheAcceptanceTest`。补远程失效与请求中切号 |
| C13 服务发现 | 模拟网络 | 拒绝带路径或凭据的服务 origin，开发例外独测。有效缓存优先，低版本不覆盖，失效节点按策略刷新，离线仍保留合法更新地址 | **用例**　`ServiceDiscoverySwrTest`。桌面端专项目前空匹配 |

### 播放、下载、发布与互动

依据 [跨模块契约](CROSS_MODULE.md) 54–142、[取链](../server/apidoc/music/playbackProxy.md)、[配额](../server/apidoc/songDownloads/overview.md)、[实时事件](../server/apidoc/listenTogether/realtimeEvents.md)、[设备实例](../server/apidoc/device/deviceInstanceV2.md)。

| 编号与主题 | 方法 | 可观察结果 | 依据与缺口 |
| --- | --- | --- | --- |
| B01 路由与预检 | 调用计数 | 跳过重复、无效和已有项，空批不预检。播放与下载模式独立。混合 10 首、本地成功 6 首，仅 4 首进入代理分支 | **入口**　`test:custom-source`。需另对数据库确认实际扣次，调用次数不能替代账本 |
| B02 下载扣次 | 接口、事务 | 每次成功发放独立扣，预检、未发放失败和事务回滚不扣。权限与归属先于缓存。V3 重试锁实际资源，保留原歌封面歌词 | **用例**　`musicLinks/finalization`、`userPermissionService`。补并发重签与旧批次 |
| B03 配额边界 | 模拟时钟、并发 | 上海日、周一、月初复位，终身不重置。常规取主体和设备最小余量，永久次数仍受双方单日硬上限，切号不重置设备用量 | **用例**　`songDownloadDailyHardLimit`、`extraQuotaLedger`。最后一份配额并发只能成功一次 |
| B04 游客与设备 | 接口 | 设备挑战不可重放，未核实实例不能发链。401 不降游客，游客播放额度不足和繁忙分别处理，不自动切歌或回退 | **用例**　`placeholderDeviceAndExport`、`deviceInstance`、`songPlaybackStore`。补双端提示 |
| B05 媒体缓存 | 模拟源站、文件 | 完整合法命中不发取链请求，损坏或不完整不能冒充完整命中。资源身份变化不拼旧字节，持久化不含真实授权地址 | **入口**　`test:media-cache`，另有 `PlaybackCacheFirstSelectorTest`、`RefreshingOriginDataSourceTest` |
| B06 云盘与版本 | 契约 | v2 分页和旧字段兼容，私有音频不公开，下架停止新取链。旧更新接口维持原结构，桌面更新清单、安装包和差分文件版本一致 | **用例**　`CloudMusicV2ContractTest`、`cloudMusicPage.test.ts`。补更新资源整体切换与回滚 |
| B07 二维码和一起听 | 跨端、双连接 | 扫码和 Scheme 保留邀请参数。拒绝本地、私有或未知源，房间不转发真实播放地址。旧 songRef 控制返回未应用，版本不变 | **入口**　`test:listen-together` 在此仅指桌面端。另有 `ListenTogetherSyncRulesTest`、`listenTogetherSources`。补断线重连与解散 |
| B08 评论 | 样本、时序 | QQ 楼层独立翻页，ID 去重，游标不跟展示排序改变。本人和会话证据不足拒删，未知结果不重发，旧读不覆盖写后状态 | **用例**　`CommentEvidenceTest`、`NativeCommentWriteTest`、`commentWrites.test.ts`。正式包按分端策略测 |
| B09 评论媒体 | 模拟网络、播放器 | 匿名、允许的 HTTPS CDN、不重定向，图片及语音按各自上限截断。语音不入歌曲队列，有新播放意图不恢复，一起听期间禁播语音 | **待补**　覆盖切排序、滚动、后台和定时结束的不同结果 |
| B10 公告与专属消息 | 契约、时钟 | 冷启动与列表按平台版本一致。停用保留回执，确认后才已读，重复回执幂等。专属消息仅一个接收主体 | **用例**　`announcementDelivery`、`DirectMessageQueueRulesTest`。补桌面客户端与服务端缺失入口 |
| B11 通知与 IM | 事务、断线重连 | 同账号通知去重、禁用模板不发信，软删后未读数一致。IM 同 UUID 同内容幂等、异内容冲突，已读单调，切换作者隔离 | **用例**　`notificationService`、`imMessaging`、`imRealtime`、`ImChatTimelineTest`。补未读角标联调 |
| B12 反馈、FAQ | 并发、界面 | 一次性回复只能成功一次，状态更新不能伪造已回复。回复未读按身份清除。FAQ 占位、权限、动作与图片水合正确 | **入口**　Server 和 Admin `test:faq-v2`，另有 `FeedbackUnreadStoreTest`。补反馈并发和图片失败 |
| B13 足迹和日志 | 重放、隐私 | 同片段不重复累加，缺封面照常统计，拒绝私有图片。游客不上传诊断，切号取消旧批次，上报自身不递归 | **分歧**　诊断字段见上。`listeningInsights`、`test:client-logs` 可复用 |
| B14 萤火与账号池 | 事务、并发 | 跨源、跨账号和设备凭据隔离，旧 revision 不覆盖新值。合格回源事件去重，缓存命中不重复奖励，成长值与次数分账，公开榜单不透出联系方式 | **用例**　`kgCredentialDevice`、`contributionJobs`、`musicContributorGrowthStore`、`test:concept-vip`。补多端撤回与重试 |

### Pisa Music手机端

行号指 [pm/AGENTS.md](../pm/AGENTS.md)，另见 [UI 规范](../pm/UI_DESIGN_SPEC.md)、[组件索引](../pm/components.md)及[轻提示迁移](../pm/MESSAGE_MIGRATION.md)。设备测试不能由 JVM 单测替代。

| 编号与出处 | 方法 | 可观察结果 | 依据与缺口 |
| --- | --- | --- | --- |
| P01 提示与加载 47–51、409–413 | 静态 | 禁业务直接 Toast、旧提示和普通不定进度转圈，确定进度等例外放行。内置网页品牌数据与昼夜 JSON 一致 | **入口**　`verifyMessageUsage`、`verifyBrandLoadingUsage`。补可见性与关闭动画时静帧 |
| P02 资源与布局 22–38、401–414 | XML、设备 | 通用单色图标随主题，保留语义彩标与通知特例。昼夜插画成对，加载后才显示空态。有内容时刷新失败不清屏，经典和焕新热切换 | **待补**　资源引用、组件重复、日夜截图及普通歌曲行不外露下载按钮 |
| P03 弹层与输入法 40–45 | 设备 | 小屏、横屏、大字体和键盘下确认按钮可达。整卡移动或仅正文压缩，导航栏不重复占位。取消危险确认不改数据 | **用例**　`PmSheetLayoutTest`、`PmImeAnimationControllerTest`。补强制窗、聊天面板切换 |
| P04 导航、设置与权限 3–12、663–687、779–783 | 单测、设备 | 引导中断不标完成，设置 ID 唯一，更新冷却和互斥有效，首启不索要全盘权限，拒绝后仍能进入可用功能 | **用例**　`FeatureGuideTest`、`SettingsRegistryTest`、`PermissionRegistryTest` |
| P05 队列和后台播放 145–221、657–659 | 状态机 | 同源同 ID 队列去重，插播顺序和历史恢复可重放。快速切歌只接受最新结果，外部接管或定时结束后旧请求不恢复播放 | **用例**　`PlayNextQueueRulesTest`、`LatestRequestGateTest`、`AudioCoexistenceStateMachineTest`。补通知栏与进程重建 |
| P06 传输和重启 226、455–501、584–599 | 模拟源站、数据库 | 最多两个任务。206 验证后追加，200 重写，416 走恢复策略。旧执行代次不落盘，保存中断、可读成品、普通中断分别恢复不同状态 | **用例**　`DownloadResumePolicyTest`、`DownloadTransferKernelTest`、`DownloadSaveStateTest`。补真实重启与目录授权失效 |
| P07 本地音乐 420、546、605–626、695–713 | 文件、设备 | 重复扫描不重复导入，移除引用不误删原音频，手动匹配优先，自动清理不删手工资源。元数据失败保留可读音频 | **用例**　`LocalMusicScanRulesTest`、`AudioFileTransactionTest`、`LocalMediaMigrationTest`。补 SAF 提供方异常 |
| P08 请求与账号 264–305、755–769、815–860 | 网络替身 | 自有服务头不带入第三方请求，路由切换生效。KL、KG、KLAUTO 按账号隔离，互导须显式操作，切号丢弃迟到结果 | **用例**　`MusicApiRoutePolicyTest`、`KlAccountImportTest`、`KgAccountDeviceStoreTest` |
| P09 歌词和外设 569–574、689–694、784–787 | 样本、设备 | 增强和普通歌词混排时间正确，缺副轨不伪造。NFC 非法载荷拒绝，车载歌词仅目标路由启用 | **用例**　`LyricParserTest`、`QQLyricParserTest`、`NfcActionProtocolTest`、`BluetoothLyricRulesTest`。实车显示另验 |
| P10 音频与主题 672–680、715–744 | 信号样本、文件 | 旁路保持样本，变速变调独立，分析停止释放资源，主题包越界或篡改不生效且旧主题可用 | **用例**　`DspEngineTest`、`PlaybackTuningControllerTest`、`AudioAnalysisDeviceTest`、`ThemePackageManagerTest` |
| P11 日志存储 640–656 | 故障注入 | 队列有界、崩溃文件重复导入不重复记账，迁移可重入，账号和 Trace 不串，备份排除日志库 | **用例**　`LogDispatcherTest`、`CrashSpoolTest`、`LegacyLogMigratorTest`。脱敏另按分歧表 |
| P12 编辑与聊天 UI 354–356、UI 340–357 | 设备、时序 | 连续切图和打码不串图，取消重编保留原顺序。重复消息只出现一次，键盘与附件面板互切不重复抬高 | **用例**　`PmImageEditorMathTest`、`ImChatTimelineTest`、`ImChatTrayPolicyTest`。补从选图到请求的完整链路 |

### Pisa Music桌面端

行号指 [yixi/AGENTS.md](../yixi/AGENTS.md)，另见 [THEME.md](../yixi/agents/THEME.md)、[组件索引](../yixi/agents/components.md)和[音频分析](../yixi/docs/audio-analysis-v1.md)。

| 编号与出处 | 方法 | 可观察结果 | 依据与缺口 |
| --- | --- | --- | --- |
| D01 进程边界 154–157、259–282 | 依赖图、IPC | renderer 不直接访问文件、数据库、凭据。preload、类型和主进程注册一致，非授权窗口和敏感 settings 键拒绝 | **待补**　注册表与实际窗口请求比对，`windowIpc.case.ts` 仅部分 |
| D02 打包 300–308、400–404 | 产物、进程 | 开发与正式目录分离，包内依赖和独立进程资源可加载。发布功能开关同时约束界面和特权入口 | **入口**　`verify:asar`。补安装包冷启动、升级及数据根隔离 |
| D03 启动与登录 96–106、141–152、327–336 | 模拟 IPC | 聚合快照不重复消费，协议版本变化需重新确认，退出或切号后旧登录结果不入库 | **入口**　`test:system-client`、`test:concept-vip`。补并行登录和窗口关闭 |
| D04 列表批量 83–93、554–569 | 边界值、界面 | 总数 150、301、600 对应页长 50、101、200，拉取期间页长固定。短页终止，失败不能当成功转存，批量按确认时目标执行 | **用例**　`playlistPaging.case.mjs`，未挂对应脚本。补筛选外勾选和切号 |
| D05 下载和文件 108–139、483–490、583–601 | 临时目录、模拟源站 | 校验续传身份、长度、文件容器和侧车。目录联接、失效预览、目标冲突不能越权替换或删除，重启后不复用过期链接 | **入口**　`test:download-metadata`。补目录边界和中断恢复 |
| D06 主题 34–42、421–436 | CSS、渲染 | 三种背景模式的语义变量完整。组件不按背景模式分支，图片亮度与用户主题分离，焕新使用独立样式 | **入口**　`test:theme`。补实际窗口主题切换和透明背景截图 |
| D07 设置和弹窗 492–520、704–707 | 路由、浏览器 | 分组、锚点唯一且能定位。旧路由打开正确弹窗，关闭返回来源。提交中按钮、遮罩和 Esc 同步受控 | **入口**　`test:settings-center`、`test:redemption`。补键盘焦点和窄窗 |
| D08 歌词、能耗 27–32、454–474 | 模拟时钟、渲染计数 | 行和字使用同一毫秒时钟，暂停、失焦或低功耗时按策略停绘，不逐帧测 DOM。鼠标交互期间不误隐藏控制条 | **用例**　`test:desktop-lyric` 部分文件未跟踪，能耗和控制条现有命令仅命中本地文件 |
| D09 播放和分析 670–675、708–712 | 信号样本、生命周期 | 分析采样不改变输出，队列有界，超时回退，最后一个订阅结束后释放资源。DSP 旁路与变速变调互不干扰 | **入口**　`test:audio-analysis`、`test:dsp`、`test:playback-tuning` |
| D10 曲库与云盘 663–669、689–703 | 数据库、模拟网络 | 歌手收藏按账号隔离，连续切歌手不串页，手工词图不被自动覆盖。私有云盘切号清理结果，禁止加入共享房间 | **入口**　`test:artist`、`test:music-library`。补跨窗口、分页尾项删除 |
| D11 发现与侧栏 714–741、765–817 | 配置样本 | 隐藏、缺省、离线、定时器运行中分别验证。一次性红点按周期与版本重置，KLAUTO 缺配置默认隐藏，菜单显隐不替代权限 | **入口**　`test:discover`、`test:firefly-sidebar`。补热刷新和跨端同一配置对照 |

### Server、数据与发布

行号指 [后端细则](../server/agents/SERVER.md)，另见 [Server 入口](../server/AGENTS.md)、[接口索引](../server/apidoc/index.md)、[Schema 校验](../server/apidoc/databaseMigration/schema.md)、[Gitee Go](../.workflow/README.md)与 [GitHub Actions](../.github/workflows/README.md) 说明。

| 编号与出处 | 方法 | 可观察结果 | 依据与缺口 |
| --- | --- | --- | --- |
| S01 分层 12–19 | 语法树、依赖图 | 检查新增路由直连数据库、内联 SQL、越层依赖和 `admin.ts` 超 5 行内联业务路由。历史大文件新增职责提示复核 | **待补**　工具不能判断“一行是否属于业务”，Store 职责归属靠评审 |
| S02 API 变更 86–95 | 路由比对 | 组合挂载前缀、方法和参数化路径，核对接口说明与索引。兼容别名、聚合文档、特殊协议单列 | **待补**　`businessApiRegistry.spec.ts` 仅覆盖业务 API 注册，不能代表全部路由 |
| S03 配置 56–66、285、293 | 静态、单测 | 定义和读取匹配，不在模块顶层取运行配置。分组保存不覆盖无关字段，旧 revision 拒绝，秘密字段不从通用响应回显 | **入口**　`verify:config`、`test:config-guard`。补并发保存和旧缓存迟到写回 |
| S04 启动与节点 21–32、293 | 隔离进程 | 启动失败非零退出，worker 不开业务路由、不迁移、不跑定时任务。节点失联停止分配，主机仍控制权限与计次 | **入口**　`test:nodes`。检查 Redis 相关跳过条件，另测失联重入 |
| S05 版本与升级 97–110、277–283 | 隔离数据库 | 首次或版本变化先完整校验，FAST/FULL 按基线执行。旧库升级保留数据，DDL 中断有账本且可续迁，MySQL 失败不降级 SQLite | **入口**　`test:schema-v2`、`test:schema-v2:mysql57`。真实 MySQL 5.7 单独验收 |
| S06 安装与复制 97–110 | 双库、HTTP | 复制未完成拒绝业务，维护期 503，完整恢复重建可信基线。同步与切换结束状态不同，不自动改环境或切库 | **待补**　`verify:databases`、`verify:setup-http`、迁移脚本目前只在本地，使用独立测试库 |
| S07 资产 35–54、135–140 | 存储替身 | 上传凭证绑定主体、用途和对象，校验实物后才建引用。迁移核验成功后切换，失败可回滚，受保护文件不得批删 | **用例**　`adminFileOperations`、`fileImageReferences`、`fileMigrations`。补分片中断和源仓删除失败 |
| S08 主题包 247–249 | 异常输入样本 | 非法路径、越界体积、损坏压缩包不发布。上传不等于上架，下架和不兼容版本不发下载链接 | **入口**　`test:player-themes`。补发布状态与客户端版本矩阵 |
| S09 权益与结算 153–165、251–268、315–320 | 事务、模拟时钟 | 同日同设备签到、重复兑换、重复发放按业务去重。预览不落账，失败回滚，余额和流水一致，过期权益不再生效 | **用例**　`redemptionHistory`、`benefitGrants/worker`、`extraQuotaLedger`。补跨日和并发 |
| S10 凭据与任务 222–232、297–309 | 模拟上游、定时器 | 刷新只更新目标凭据版本，会员未知按策略重试，迁移失败不部分写入，旧任务保留周期，暂停任务不误执行 | **用例**　`musicCredentials/refresh`、`transferService`、`scheduledTasks/taskService` |
| S11 审计与限流 209–214、285、315–320 | 接口、时钟 | 失败登录只取可信设备，同一组合 30 秒内只记首次，查询限定在所查主体范围内。主动登录与刷新区分。下载限流 429 返回等待值 | **待补**　[用户审计](../server/apidoc/user/authGuard.md)专测，`adminLoginAudit` 不能替代用户审计 |
| S12 发布包 | 配置与产物 | 触发分支和路径符合各自配置。对比两个归档清单，包含后端、Admin、H5、官网，排除测试、实际环境文件、运行数据，保留允许的示例 | **待补**　对归档实物列清单，不能只读 `tsconfig.build.json`，防止旧文件混入 |
| S13 部署回滚 | 隔离演练 | [部署脚本](../deploy/deploy-server.sh)在临时目录替身下保护配置、用户数据和站点保留文件，探活失败回滚并复查。发布保留产物快照，数据库备份独立 | **待补**　使用假的服务、文件和探活响应，禁止把生产部署当作验收步骤 |

### Admin、内嵌 H5 与官网

依据 [Admin 规范](../server/admin/AGENTS.md)、[控件历史审计](../server/admin/UI-CONSISTENCY-AUDIT.md)、[H5 规范](../server/app-h5/AGENTS.md)、[宿主代理](../server/apidoc/config/h5ApiProxy.md)、[官网规范](../server/agents/WEBSITE.md)和跨端 45–52、73–86。历史审计中的待决尺寸不作为现行规则。

| 编号与出处 | 方法 | 可观察结果 | 依据与缺口 |
| --- | --- | --- | --- |
| A01 Admin 10–21 | 静态、浏览器 | 构建基址与产物路径正确。按主表、子表、行内控件区分尺寸，模态框宽度、标题、滚动统一。切换主题后仍可读 | **待补**　按组件上下文检查，禁止对全部控件套同一尺寸 |
| A02 Admin 29–42、154–167 | 浏览器 | 旧路由正确定位，标签切换保留筛选和草稿，关闭或刷新确认。保存失败保留内容，独立配置仅提交本页变更 | **待补**　复用模拟请求，覆盖取消、请求乱序和冲突 |
| A03 Admin 48–53、138–149 | 接口、浏览器 | 分页总数和筛选一致，切换筛选重置有效页。趋势补零，下载、访问和来源平台不混算，CSV 使用已应用筛选 | **入口**　`test:website-records`、`test:app-share` 覆盖部分数据层。补页面筛选联动 |
| A04 Admin 54–63、156 | 浏览器、队列 | 关闭弹窗和切菜单不中断上传，失败可重试。发布先确认，批删先预检，取消不发请求，受保护项返回逐项结果 | **待补**　模拟传输、失败重试和二次确认 |
| A05 Admin 66–89、169–206 | 表单、预览 | 临时封禁时间须在未来。公告保存锁定版本，启用项分页前置顶。发现和侧栏按端预览，红点按北京时间周期变化。权益试发不落账 | **用例**　`discoverNative`、`announcementDelivery`。补草稿与最终请求差异 |
| A06 Admin 98–106、159–161 | 浏览器 | 安装状态未知时禁危险操作，库身份变化清旧会话。迁移需预检与确认。工具密钥不持久化，切换或关闭清理会话敏感内容 | **待补**　模拟未安装、复制中、超时、恢复四种状态 |
| A07 Admin 210–218 | 浏览器、HTTP | 右键绑定真实行，保留勾选和确认。只请求登记实体和真实主键，区分 null、空串、0 和大整数，关闭抽屉清快照 | **分歧**　可复用 `test:raw-records` 与 `test:raw-records:browser`，字段投影另核 |
| H01 H5 第 1、5 节 | 静态、构建 | 清单与双端路由、实际请求的 method、path、固定 query 双向比对，包含共享导航和子页。权限冲突不能自动扩权 | **用例**　`businessPageApiMetadata.spec.ts`、`pageApiAuthorization.case.ts`。补构建后清单和实际调用比对 |
| H02 H5 第 2–3 节 | CSS、浏览器 | 手机视图不使用不兼容的颜色混合和透明度语法，避让上下安全区。桌面仅一个外壳，宿主内背景透明，标题和返回联动 | **待补**　模拟平台、主题、不同安全区和窄屏，视觉质感人工判断 |
| H03 H5 第 4 节 | 代理契约 | 缺失或过期授权拒绝。仅准许授权来源、路径、方法和查询，不接受自带凭据或请求头。直开拦截，登录变化后刷新脱敏资料 | **用例**　`h5ApiProxyPolicy.spec.ts`、`WebHostApiPolicyTest`。桌面 `test:webhost` 未包含 `webHostApiRules.case.ts` |
| H04 H5 第 3–5 节 | 双宿主模拟 | 后台预览不真实兑换、不发真实 FAQ 业务请求。导航按开关回退，配额入口按 VIP、启用和顺序筛选，账号与设备额度分开展示 | **待补**　覆盖访客、普通、VIP，预览签名失效和关闭按钮 |
| W01 官网 5–21 | HTML、XML | 六个公开入口先加载 API 基址再加载统计。首页与试听含 canonical、社交卡片、结构化数据及 sitemap 条目。扫码和下载 noindex 且不入 sitemap | **待补**　将静态检查接入脚本。盘点时六页脚本顺序符合，未验实际加载 |
| W02 官网 13–19 | 浏览器、数据库 | 新导航和 BFCache 恢复生成新事件，重试复用 ID。锚点、普通可见性变化不新增 PV。日 UV 按域去重，事件不含查询和短码 | **用例**　`websiteAnalytics` 覆盖数据层。补浏览器历史与重试 |
| W03 官网 15、23 及跨端 75–86 | 浏览器、时钟 | 邀请参数贯穿扫码下载。来源与实际下载平台分离，七天归因边界正确。走统计入口，下载触发不算安装或注册 | **入口**　`test:app-share`。补跨源、本地存储不可用和过期码 |

## 瘦身方案

**先减少每次任务要读的文字，再减少仓库中的重复内容。** 计量按 UTF-8 文本去 BOM、换行统一为 LF，以字符长度统计，包含标点和路径。六份 `AGENTS.md` 合计 262,186 字符，加后端、官网、跨模块三份共 333,741 字符。单个任务并不需要通读这九份。下表的目标均为建议预算，不作提交限制。

| 现有位置 | 当前字符 | 入口建议 | 具体处理 |
| --- | ---: | ---: | --- |
| [根](../AGENTS.md) | 4,598 | 3,500 | 保留协作、资产、安全、中文命名、文档责任、最小验证、分页例外和图片与缓存的强制边界。参数表与反例只维护一处。私有工作台改为可选入口 |
| [手机端](../pm/AGENTS.md) | 124,388 | 6,000 | 保留构建、架构、生命周期、数据安全和任务导航。优先合并 455–501 与 584–599 下载章节，328–345 与 512–544 同步章节。再分播放、存储、账号、日志、UI |
| [桌面端](../yixi/AGENTS.md) | 98,686 | 6,000 | 保留主进程、IPC、存储和构建边界。主题只链 THEME，设置只链注册表。集中 16–25、96–106、268 的服务发现和 370–386、525–550 的同步说明 |
| [Server](../server/AGENTS.md) | 2,044 | 1,200 | 仅职责导航、产物保护、开发与发布入口。H5 配额和导航回 H5，审计链向用户接口，DB 和节点链向专题 |
| [Admin](../server/admin/AGENTS.md) | 27,280 | 3,500 | 保留控件规范、工作区草稿、请求封装、原始记录和危险操作。菜单从路由查，字段读接口。拆走 191 行主题标题下混入的台账、设备、日志等说明 |
| [H5](../server/app-h5/AGENTS.md) | 5,190 | 2,800 | 保留宿主安全、双视图、构建、授权与样式例外。路由、打开方式、请求来自 manifest，组件索引按需读 |
| [后端](../server/agents/SERVER.md) | 47,594 | 4,000 | 留分层、事务、启动准入、配置、验证和专题入口。接口字段读 `apidoc`，迁移顺序查注册表，历史版本移到发布记录 |
| [跨端](CROSS_MODULE.md) | 21,932 | 2,500 | 保留业务索引、跨端不变量和兼容例外。按账号同步、内容消息、取链、统计、实时等拆。评论章节 119–124 的配额、FAQ、音源和歌词各归其主 |
| [官网](../server/agents/WEBSITE.md) | 2,029 | 维持 | 已够短。保留 SEO、导航、归因、部署差异和可执行检查入口 |

六份入口目标合计约 **2.3 万字符**。以手机端为例，根和模块入口合计约 12.9 万，按预算约 9,500，再按任务读一份专题。这个估算只比较入口文本，不代表总资产减少或已经完成精简。

### 哪些内容可以从常读文档中移走

| 内容 | 验收落点 | 入口保留什么 |
| --- | --- | --- |
| 禁用组件、生成物一致性、资源配对、路由和清单一致性 | 静态检查或生成器，补至少一个应报错样例与合法例外 | 一句限制、例外、检查入口。移走文件枚举和重复命令 |
| 版本、开关、菜单、平台能力、阈值 | 代码注册表、Schema 或配置为唯一取值来源。用边界值和跨端样本检查行为 | 负责模块、变更顺序和兼容条件。移走手抄快照 |
| 扣次、身份、同步、事务和回滚 | 单测与隔离集成测试保存完整输入、失败路径和结果 | 保留业务不变量、禁止事项和适用范围。只移走重复过程描述 |
| 主题、输入法、窗口和真实设备体验 | 自动断言状态与几何，截图辅助复核，人工验收仍保留 | 保留设计意图、关键例外和实机验收条件 |
| 旧轮次、历史提交、某次通过数和未完成联调 | 已有发布记录、历史清单或适配表 | 只保留仍生效的迁移前提和未解除的发布限制 |

### 应当先清理的文档差异

| 证据 | 建议归属 |
| --- | --- |
| 手机端 79 仍为 Gradle 8.13、AGP 8.13.2、compileSdk 36。实际分别见 [wrapper](../pm/gradle/wrapper/gradle-wrapper.properties)、[版本表](../pm/gradle/libs.versions.toml)、[构建文件](../pm/app/build.gradle.kts) | 入口链接配置，避免再手抄版本。UI 规范 354 的三个占位入口已在 [聊天页面](../pm/app/src/main/java/cn/partialy/pm/activity/ImChatActivity.kt) 719–728 接入。组件索引 81 的 `activity_plain_text_content.xml` 已不存在 |
| 手机端 226 称重启全部失败，584–599 混写六批进度和互相覆盖的开关 | 以 [恢复函数](../pm/app/src/main/java/cn/partialy/pm/download/task/DownloadTaskRepository.kt) 1081–1106 及[切换开关](../pm/app/src/main/java/cn/partialy/pm/download/storage/DownloadStorageRollout.kt)为准，用状态表替换阶段流水账 |
| 桌面端 36、423 的两类主题、494 的八个标签、207 的固定页长、546 的旧存储键、639 的正式包禁用均已变化 | 指向[主题解析](../yixi/src/theme/resolveThemeProfile.ts)、[设置注册表](../yixi/src/settings/registry.ts)、[页长计算](../yixi/src/utils/playlistTracks.ts)、[账号状态迁移](../yixi/electron/database/syncStateSchema.ts)、[发布开关](../yixi/electron/core/releaseFeatures.ts)。历史验收表同步标注版本 |
| 后端 23、99 的 Node 要求相异。102、117、279 和 Schema 专文把多个历史版本写成当前版本。220 一起听列表漏 `kg-lite` | 唯一入口分别指向 [engines](../server/package.json)、[SCHEMA_VERSION](../server/src/db/schema/version.ts)、[音源常量](../server/src/realtime/listenTogether/listenTogetherTypes.ts)。保留历史升级条件及兼容义务 |
| 202 份非索引 API 文档有 198 份被索引直接链接。未直链的是 [云盘取链转引](../server/apidoc/cloudMusic/getPlayUrl.md)、[宿主动作](../server/apidoc/config/pmActionHost.md)、[逐曲音质](../server/apidoc/music/songDownloadQualities.md)、[登录同步](../server/apidoc/musicCredentials/clientLoginSync.md) | 区分跳转、补充协议与缺失接口。[客户端路由](../server/src/bootstrap/mainServer.ts) 299–300、[管理路由](../server/src/routes/admin.ts) 70–71 已挂 IM 和通知，API 目录未搜到对应完整路径。优先核对这两组接口 |
| 功能清单有 9 处相对链接指向 8 个不存在的目标。迁移说明还引用未跟踪的 SQL 脚本。两份流水线说明对 H5 产物描述不全 | 现行入口坏链先修。历史路径按原版本标注，避免误改历史事实。对照工作流生成归档清单 |
| `pm/components.md` 约 7.3 万字符、`功能清单.md` 约 13.3 万字符。前者 43 个二级标题中 29 个带日期，后者重复分组。缓存记录分七轮，尚混有旧分支和阶段结果 | 组件索引仅留场景、复用入口、例外，设计数值回 UI 规范。功能清单按模块与月份归档，保留新功能登记要求。适配清单分待接入、已接入待验收、已验收。缓存保留最终策略、反例、测试入口和未决项 |

### 示例 · 手机端下载规则如何缩写

> **下载和恢复**　任务统一由 `DownloadTaskRepository` 持久化，`DownloadQueueCoordinator` 最多同时处理两个任务。追加前校验 206 与资源身份，200 受控重写，416 完整重取。取消只清理能确认归属的临时文件。重启按状态和产物证据恢复，普通传输暂停，保存中断进入保存失败。旧流程处理中的目标文件经验证可读才允许标记完成。详见[恢复函数](../pm/app/src/main/java/cn/partialy/pm/download/task/DownloadTaskRepository.kt)、[下载契约](../server/apidoc/songDownloads/overview.md)及 [续传用例](../pm/app/src/test/java/cn/partialy/pm/download/DownloadResumePolicyTest.kt)。

入口只回答改哪里、不能破坏什么、如何验证。三种存储后端、URI 归属、恢复状态表、老版本迁移条件放到下载专题。每批实施记录归历史。这个片段只示范入口，不足以直接替换原章节。

### 建议执行顺序和完成标准

1. **恢复可重复执行的检查。** 先修空匹配、缺源码、被忽略的依赖和实际测试扩展名。`shared/pm-doc/README.md` 写 `pmDocService.spec.js`，当前 [源码](../server/src/services/pmDocService.case.ts) 对应 `pmDocService.case.js`。用受跟踪清单核对每个目标，区分未挂脚本、未运行、跳过、失败、通过。
2. **先做低成本的增量检查。** 变更触发 G01–G08、P01、S01–S02、H01、W01 中相关项。先对路径、生成物、标准契约等确定性失败报错，文案、职责、复用、存量超限先给提示。无需每次跑全仓。
3. **先保护数据再精简原文。** 固定 C04–C12、B01–B05 的失败与并发用例，单独确认图片和诊断字段分歧。优先拿手机端下载和桌面端同步试拆。旧段落逐项映射到现行规则、测试、专题或历史，遇到无法判断的例外保留原文和待决说明。
4. **按需展开专题。** 领域文档宜放入可跟踪的 `pm/agents/`、`yixi/agents/`、`server/agents/`、`agents/`，先复用已有文件。避免在默认忽略的 `docs/` 下新增无人能检出的规范。不要新增自动加载整套专题的入口。按专题核对链接、来源、默认阅读量和验证命令后，再移除重复副本。
5. **保留人工判断。** 架构是否合理、组件是否真的适合复用、中文语义、动效舒适度、音质听感、真实授权、车载与弱网体验仍需评审或实机。自动化可测布局越界、状态变化、调用次数、数据完整性和信号指标。外部账号与真实部署单列验收，不从模拟结果推断。

验收瘦身时同时抽查普通 UI 修改、同步契约变更和发布回滚三类任务。每类都应能从入口找到相应的强制规则、例外、实现与检查方式。迁移后的关键约束不得只剩一条测试名。
