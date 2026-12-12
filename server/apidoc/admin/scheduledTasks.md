# 服务端定时任务

所有接口使用 Admin JWT，响应采用统一 ok/fail 结构，禁止缓存。媒体链接加密持久化，仅 Admin 单任务详情返回原链接（probeUrl），列表和执行日志不返回原链接，任何接口均不返回密文。

| Method | 路径（/api/admin/scheduled-tasks） | 参数 |
|---|---|---|
| GET | / | offset、limit、status（可选）、type（可选） |
| POST | / | 见下方任务参数 |
| GET | /:id | 无，返回 task、session、probeUrl（未取链为 null） |
| PATCH | /:id | revision、name、scheduleType、intervalMs 或 minIntervalMs/maxIntervalMs、可选 url（仅链接健康检测） |
| DELETE | /:id | revision |
| GET | /:id/runs | offset、limit |
| POST | /:id/control | revision、action（run/pause/resume/stop） |

列表及日志返回 `{list,total,offset,limit,hasMore}`。任务状态 waiting/running/paused/completed/failed/stopped。任务已变化时返回 409。停止后不能恢复；暂停可恢复。单账号只允许一个有效刷新任务。凭证的「任务」入口可查询或手动创建绑定任务，历史账号无需重新投稿。确认有效的投稿自动绑定周期任务。手动刷新安排同一任务立即执行，缺任务时先创建绑定任务。返回 success 表示已排队或已有执行，执行结果由轮询确认。音源凭据页使用 taskRevision/runId 查询最终结果。

## 创建任务

公共字段 name、type、enabled（默认 true）。COOKIE_REFRESH 指定 credentialId；scheduleType=fixed 时提供 intervalMs，random 时提供 minIntervalMs/maxIntervalMs。固定时长和随机区间的上下限均须在 1 小时至 180 天内。新任务默认按平台随机排期，酷狗 20～26 天，网易云 30～170 天，QQ 40～70 小时。QQ 仍受票据到期时间约束。Admin 提供「25 天」「175 天」按钮以复制纯小时数 600 或 4200，并保留表单值。已有任务保留保存的周期。

LINK_HEALTH_CHECK 指定 source、intervalMs（5 秒至 24 小时）。提供 url 则直接探测该媒体链接；否则提供 songId、variant、quality，必要时传 extra 或指定 credentialId（KG/WY/QQ）。回源只在会话初始化时进行，不使用业务缓存或下载配额；初始化完成后持久化同一原始链接。

## 生命周期及报告

Server 每秒扫描，默认每实例最多 3 个执行任务；任务租约 30 秒，续期 5 秒，过期可恢复。维护期间中止调度，恢复时不补跑历史周期。普通刷新日志保留 30 天；探测报告及执行历史保留。定时刷新使用账号版本及任务租约保护。凭证写回、执行记录和下次排期一起提交。暂时失败保留原凭证，按 5、15、30 分钟退避并加抖动，限流同时参考 Retry-After。明确授权失效或达到重试上限会暂停。服务重启后继续按已保存的时间执行。

媒体探测使用受信任域名、连接阶段 DNS 校验、GET Range 和媒体 Content-Type。明确 HTTP 不可用（401/403/404/410）结束会话；暂时异常每 10 秒复检，连续 3 次异常结束。不可用不等于精确过期。报告记录取链/首次检测、最后成功、当前失败区间、结束时间、计数和探测空窗。手动 URL 的真实签发时间未知，仅能报告观察到的有效时间下限。普通任务执行日志不返回原始 URL、Cookie 或网关密钥；刷新原始响应作为加密历史存储，仅通过音源凭据专用接口主动查看。

部署须配置 MUSIC_CREDENTIALS_KEY。当前实库 MySQL 5.7 升级和真实 KG/WY 平台响应仍需联调验收。

## 编辑与删除

支持状态、任务类型组合筛选，筛选后独立统计 total。PATCH 支持普通周期任务名称和周期，等待中按新周期重新计算下次执行；暂停任务保持暂停。不修改链接时保留原账号、链接配置和执行历史。健康检测可替换为指定 HTTP(S) URL（保持原音源），原链接不变时不重置会话；更换时原子重建当前探测会话、重新计算有效时长，保留执行流水（以 taskRevision 区分）。终态探测仅在更换链接时可重新启动；暂停任务换链仍保持暂停。单次、持有租约及系统巡检任务不可编辑。启停通过原 control 接口。

DELETE 按 revision 和租约原子校验，等待、暂停和终态的非系统巡检任务可删除，运行中不可删除；同时清除执行记录（包括关联 Cookie 刷新历史）和链接探测报告，释放任务资源键；不会删除账号或投稿奖励/下载配额。凭证绑定的周期任务可单独暂停，停用凭证时同步暂停，删除凭证时清除绑定任务和对应历史。废弃的独立结算历史任务可删除。当前号池每日巡检任务不可删除，运行策略在号池配置中调整。删除后不可恢复。

## 号池每日巡检与奖励结算

系统任务 `credential-contribution-check`，类型 `CREDENTIAL_VIP_CHECK`。按号池 `recheckHour` 定点运行（默认北京时间 4:00）。贡献奖励开启时，先根据账本追补已到期的成功调用和发放失败记录，再巡检启用账号。停用或失效账号的已入账次数继续结算，零调用保底仍要求巡检通过。执行明细的 `rewarded`、`granted` 和 `rewardFailures` 包含本轮账本结算结果。

## 萤火成长值结算

系统任务 credential-contribution-growth-settle，类型 CREDENTIAL_GROWTH_SETTLEMENT。与投稿奖励及账号巡检独立，自动追补历史未结算差量；北京时间每日按号池 recheckHour 执行。可手动执行、查看日志，不可暂停、停止或删除。任务 detail 包含 settled、requests、units（万分之一成长值）、hasMore。
