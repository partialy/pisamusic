# 永久下载次数流水（Schema v35）

永久次数不是普通诊断日志，继续使用主数据库 `song_download_quota_states.extra_balance` 和 `song_download_extra_logs`。新增 `song_download_extra_log_meta` 保存新流水的变动前余额、主体内序号、操作幂等键、管理员名称和批次 ID。同一事务提交余额、流水与元数据；旧流水不补造序号或操作者，`legacy=true`，变动前余额由 balanceAfter - delta 推算。常规配额不属于永久次数流水。

## Admin 接口

统一管理员 JWT、加密协议、Cache-Control: private, no-store。分页遵循 offset/limit 及 `{ list,total,offset,limit,hasMore }`。

| Method | Path | 说明 |
|---|---|---|
| GET | /api/admin/song-downloads/extra-logs | 筛选分页 |
| GET | /api/admin/song-downloads/extra-logs/summary | 筛选收入、支出、流水数及来源汇总；currentBalance 按主体类型/ID/昵称匹配当前余额，不受日期、方向、来源筛选影响 |
| GET | /api/admin/song-downloads/extra-logs/reconcile | 按主体类型/ID 查询完整历史净额与当前余额不符的主体，只读 |
| GET | /api/admin/song-downloads/extra-logs/export | 同筛选导出 CSV，JSON 包装 filename、csv、total；最多 10000 行 |
| GET | /api/admin/song-downloads/extra-logs/:id | 单条详情，含关联下载批次摘要（若存在） |

筛选参数：subjectType=user/device、subjectKey、keyword（用户昵称/登录名/主体 ID/关联 ID/批次）、sourceType、direction=income/expense、startDay/endDay（北京时间 YYYY-MM-DD，含起止日）。对账不使用来源、日期及方向筛选。单主体按新流水序号倒序，历史按时间/ID 倒序；全局按时间倒序。

列表记录：id、subjectType、subjectKey、displayName、username、delta、balanceBefore、balanceAfter、sourceType、refId、remark、createdAt（毫秒）、sequence（旧记录 null）、actor（历史未知或系统 null）、batchId、legacy。来源：register_gift、redeem_code、daily_checkin、credential_contribution、admin_adjust、download_charge、subject_closed、correction（预留）。收入为正、支出为负；一次批量获得或扣减按主体和业务批次一条记录。实际余额不变不追加流水。

管理员配额 PUT 接口新增可选 operationId（8~128 字符，由前端产生的提交 ID）。同一主体实际发生余额变动后，该操作 ID 重试不重复调整；每次多主体操作共用批次 ID。缺省由服务端生成，兼容旧客户端。管理员设置/增减次数可用于人工修正，历史流水不可编辑或删除。删除主体时先对剩余余额追加注销流水，再删除配额状态。

## 用户接口（PM 已接入，Yixi 待接入）

GET /api/song-downloads/extra-logs，使用现有设备身份与用户登录 token，未登录返回 401。仅本人，忽略传入主体 ID；可选 sourceType、direction、startDay、endDay、offset、limit。返回 id、delta、balanceBefore、balanceAfter、sourceType、createdAt，不返回内部关联 ID、操作者、备注或其他用户信息。PM 在发现 → 签到 → 永久额外配额使用此接口，默认每页 20 条，不缓存个人流水。

## 迁移与对账

SQLite / MySQL 5.7 增量新建元数据表，既有流水数据不迁移、不重写。MySQL v34 指纹保持不变，v35 迁移账本支持续迁；备份恢复 v35 要求元数据表存在，旧备份补空。应先停止旧实例写入并备份，再升级。历史账本可能存在期初余额差异或旧注销缺口，后台显示差额，不自动修复。对账仅验证累计净额，不等同于逐条历史审计。普通诊断日志分库不在本期范围。

取链授权改为显式传递同一 tx；每次成功取链独立扣次、普通配额优先、失败不扣次的契约不变。

- `benefit_grant`：管理员统一权益发放；`refId` 为用户发放记录 ID、`batchId` 为权益批次 ID，`actor` 和 `remark` 分别记录初始操作者及发放原因。详见 [用户权益发放](../admin/userBenefitGrants.md)。
