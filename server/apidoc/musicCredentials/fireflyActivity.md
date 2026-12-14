# 萤火计划活动配置 V2

活动展示配置独立保存在 runtime_configs 的 musicCredentials.firefly 中，缺失时使用默认值，不新增数据库表。运行策略和成长值结算保持原有逻辑。所有接口沿用统一响应信封、鉴权及 private, no-store。

## Admin

GET /api/admin/music-credentials/activity-settings 返回以下可编辑字段，以及只读 variables（当前变量映射）和 preview（渲染后的配置）。PUT 同路径完整提交可编辑字段，revision 为读取时的版本，版本冲突返回 409；成功递增 revision。

| 字段 | 默认值 | 说明 |
| --- | --- | --- |
| revision | 0 | 配置版本 |
| leaderboardEnabled | true | 展示榜单 |
| leaderboardLimit | 10 | 3～100 |
| maskNickname | true | 昵称脱敏，始终不回退联系信息 |
| maskAvatar | true | 匿名头像 |
| maskRewardCount | false | 隐藏其他人的真实奖励 |
| includeHistorical | true | 展示历史贡献者 |
| showRankGap | false | 次数脱敏时强制关闭 |
| rulesText | 内置规则 | 非空，最多 12000 字符 |
| consentText | 原授权说明 | 非空，最多 12000 字符 |

活动规则支持 {{leaderboardLimit}}、{{rewardRatio}}、{{settlementTime}}、{{dailyMin}}、{{dailyCap}}、{{nicknamePrivacy}}、{{avatarPrivacy}}、{{rewardPrivacy}}、{{growthRatio}}，仅纯文本插值，不执行表达式或 HTML。授权说明不使用模板；版本由实际正文哈希确定，默认正文保持旧版本。授权会话记录创建时同意的版本。

`{{settlementTime}}` 显示北京时间的每日巡检与下载奖励区间，默认 `03:30–04:30`。

## 客户端

GET /api/music-credentials/v2/leaderboard（User JWT）返回 list、limit、updatedAt、enabled、revision、rankGap。rankGap 为数值或 null；列表项目沿用 V1 字段并新增 rewardDisplay，totalDownloadsEarned 在其他人次数脱敏时返回 null，rewardDisplay 为四个星号。排名使用真实累计奖励，先过滤历史贡献者，再取前 N。本人私有成长值、累计奖励及明细不受影响。

GET /api/music-credentials/leaderboard 保留 V1，最多 10 条；关闭榜单或启用次数脱敏时返回空列表，不泄露真实值。旧客户端自身的硬编码标题与差距展示无法由配置改变。

GET /api/music-credentials/login/capabilities 增加 rulesText 和活动展示配置，原 sources、consentVersion、consentText 不变；POST 登录会话仍强制当前版本同意。PM、Yixi 启动授权前重新读取版本；在规则正文变更时无需重新同意。

管理接口保存后下次读取即时生效，不轮询、不改变累计奖励及成长值计算。头像关闭脱敏时通过公开头像解析器返回图片地址；开启时不返回真实头像。
