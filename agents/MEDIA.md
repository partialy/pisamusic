# 取链、评论与音源账号

返回[跨模块契约索引](CROSS_MODULE.md)。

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
- 四源评论读取与写入均仅使用客户端官方原生接口，与 Server 取链、配额、代理隔离。认证读取捕获个人会话，不进公共缓存；KG/KL 独立账号与签名、共用公开池。SongComment 新增可选 ownedByMe，匿名或未知不得推断为本人；CommentPage 新增可选 resourceId、accountRevision、canSend。写入必须基于同账号、歌曲及楼层真实读取证据，删除仅允许已确认本人评论。写成功或结果未知按歌曲更新缓存 epoch，旧请求不得覆盖新状态。V1 写入仅发评、回复、删除；点赞数保留只读，不接入点赞或取消点赞。手机端 Debug 和 Release 均开放已登录账号写入。桌面端仅开发运行环境开放，正式包保持只读。
- 评论媒体仅允许实测 CDN 的 HTTPS URL，保留原始 path/query，独立匿名请求、不跟随重定向、不附加账号凭据；图片 16 MiB、语音 12 MiB 的传输上限，语音只在内存中使用，不入歌曲队列、历史、均衡器、频谱或一起听。
- 语音独立播放器通过主播放器接管令牌与意图代次进行条件恢复；外部播放意图、定时到点、加入一起听等取消接管且不恢复。滚动、分页、楼层展开与预览不停止，切排序、关闭、后台/最小化、播完或失败按条件恢复。一起听期间禁止语音播放，正文与转写仍可读。各端具体实现以对应 AGENTS.md 为准。

- 游客播放配额：客户端播放取链由 Server 按设备累计成功发放次数（默认 5，含服务端缓存命中），登录不限；403 `GUEST_PLAYBACK_QUOTA_EXCEEDED` 引导登录，409 `GUEST_PLAYBACK_QUOTA_BUSY` 提示重试。客户端停止此次失败路径，不降级或自动切歌。本地无需取链时不计次，下载额度独立。详见 [播放计次](../server/apidoc/music/playbackProxy.md#游客播放计次)。

- FAQ V2（Schema v41）由 `/api/client/qa` 提供原生列表、结构化答案、私有提问历史、主评论及楼中楼。客户端沿用系统加密、账号鉴权及 `ActionBinding`，遵循 `permission`、占位评论和图片 URL 运行时水合协议。H5 `/docs` 仍经 `/api/v1/biss/faq/*` 读取已公开 `scope=all` 条目。详见 [FAQ V2 接口](../server/apidoc/faq/overview.md)，客户端切换见[待适配清单](../CLIENT_ADAPTATION.md)。
- 酷狗概念版使用 `kg-lite` 协议键和 `KL` 展示标签，默认关闭。服务地址、DFID、取链及媒体缓存独立于标准酷狗。下载走既有 V2/V3 预检及发放，按实际档位保存和续传。单曲分享沿用 `/api/shares` 并保留原音源、FileHash、时长及专辑标识。播放和下载歌词以原始 FileHash 复用标准酷狗 KRC/LRC 请求。详见 [取链代理](../server/apidoc/music/playbackProxy.md) 与 [单曲分享](../server/apidoc/shares/createShare.md)。

- QQ 歌词专用接口 POST /api/v1/lib/song/lyric/qq 仅接受 qq 音源，保留原通用接口。结构化 data 为 format（qrc/lrc）、original、romanization、translation；PM/Yixi 各自独立解析，统一毫秒绝对字块时间，副轨缺失为空，现有副歌词对齐与显示设置复用。上线先升级 Music Service Go + Node，再升级双端；旧服务 404/501 时保守解析混合逐字 LRC，仅展示原文，不猜测音译与翻译。



## 萤火成长值 V37

成长值与下载奖励是独立账本，共用有效回源事件去重。API 成长值以数字表示，数据库以万分之一整数存储；客户端必须以 Server 等级/进度为准，并以 isContributor 控制等级标签。本人账户 contributorGrowth 可空，贡献榜昵称脱敏，允许展示账号公开头像 URL，不返回独立用户 ID、联系方式、凭据等账号私有字段。配置比例次日生效；历史比例保持不变。新客户端须兼容旧 Server 字段缺失；投稿、奖励请求绑定当前登录身份。契约见 server/apidoc/musicCredentials/contribute.md、server/apidoc/admin/musicCredentials.md。

- 萤火活动配置 V2（2026-12-09）：Server 权威展示配置、榜单脱敏和授权版本；PM 动态榜单，Yixi/PM 规则与授权正文分别渲染。公开榜单脱敏不影响私有奖励；旧版榜单在次数脱敏时返回空列表。详见 `server/apidoc/musicCredentials/fireflyActivity.md`。

- KL 萤火授权与 KG 使用同一接口契约，source=kg-lite；开关、上游、账号池及指纹独立，会员审核与刷新、巡检、奖励沿用既有业务流程。



## KL 概念会员与萤火双登录（开发中）
公共 Server 投稿、DFID 与 revision 同步契约统一维护于 [clientLoginSync.md](../server/apidoc/musicCredentials/clientLoginSync.md)。概念会员工作树不新增 Server 号池，不重复实现投稿与审核。
