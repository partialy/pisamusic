# 用户权益发放（Admin V1）

统一前缀：`/api/admin/users/benefits`。沿用管理员 JWT、安装身份和现有加密请求链路，所有响应为 `{code,msg,success,data}`，私有响应 no-store。本功能不新增客户端接口。

## 接口

| Method | 路径（相对前缀） | 说明 |
|---|---|---|
| GET | /types | 类型能力目录：vip、extra_downloads；notification 禁用 |
| POST | /preview | 校验并计算预计发放量；无副作用 |
| POST | /batches | 确认发放，创建持久化异步批次，返回批次 DTO |
| GET | /batches | 批次历史分页 |
| GET | /summary | 按匹配批次聚合统计 |
| GET | /batches/:id | 批次进度及配置 |
| GET | /batches/:id/records | 单批次用户记录分页 |
| POST | /batches/:id/retry | 仅终态失败用户重新入队 |
| GET | /records | 用户记录分页（支持 userId） |
| GET | /records/:id | 用户发放结果详情 |

## 预览、确认和防重

```json
{
  "userIds": ["user-001", "user-002"],
  "benefits": [
    {"type":"vip","vipLevel":1,"mode":"duration_days","durationDays":30},
    {"type":"extra_downloads","amount":100}
  ],
  "remark":"活动奖励"
}
```

仅显式 ID（1–500 个，去重排序），备注去空白后 1–200 字符，类型不可重复，VIP 档位必须为现有配置。赠送天数 1–36500；或 mode=expires_at、expiresAt=未来毫秒时间戳。次数为 1–100000000 的安全整数，余额超限整用户回滚。未知及禁用类型拒绝提交。

预览返回 requestId、previewToken、expiresAt（5 分钟）、totalCount、eligibleCount、missingCount、missingIds、summary={vipUserCount,extraDownloadTotal}。预计量不包含当前不存在的用户；确认后仍保留所有目标记录，不存在的用户在执行时记为失败。预览不发放、不创建批次。Token 绑定安装身份、管理员、规范化请求摘要、requestId 和有效期。

POST /batches 提交原始配置并附带预览返回的 requestId 和 previewToken。同一 ID、同一管理员、相同规范化请求返回原批次（即使预览过期）；不同内容或操作者返回 409。已创建不等于发放成功，网络失败必须重试原 requestId，不重新创建批次。预览已过期且未创建时返回 409，需要重新预览。

## 状态和响应

批次 DTO：id、benefits、remark、operator、status、totalCount、successCount、failedCount、retryCount、createdAt、startedAt、completedAt、updatedAt。

批次状态：pending、running、succeeded、partial_failed、failed。记录状态：pending、succeeded、failed。记录 DTO：id、batchId、userId、username、nickname、status、before、after、result、attemptCount、errorCode、errorMessage、attemptHistory、createdAt、completedAt。快照含 vipEnabled、vipLevel、vipExpiresAt、extraBalance；result.extra_downloads 含 amount、balanceAfter、ledgerId。尝试历史保留最近 20 项，记录重试操作者；原始发放操作者、配置、原因不随重试改变。

所有分页使用 offset/limit，data={list,total,offset,limit,hasMore}。批次列表与 summary 支持 batchId、operator、status、remark、type、userId、startAt、endAt（毫秒时间戳）。userId 筛选匹配包含该用户的批次，summary 是这些批次整体的累计人数次及成功发放次数。单批次记录可按 userId、status 筛选。管理员只读查询，无删除、修改历史或撤销接口。

## 执行一致性

主库 Schema v36：user_benefit_grant_batches / user_benefit_grant_records。用户注销不级联删除发放记录。Worker 每秒扫描、单实例每次认领一批、串行处理用户，30 秒租约并在每个用户事务之前续租。数据库行锁及 revision 防止多实例重复执行；租约失效拒绝提交。数据库切换前等待当前事务结束，重启接管过期租约。VIP、永久次数、流水、用户成功记录、批次计数原子提交；某用户失败独立记账，其他用户继续。临时锁冲突最多三次尝试；人工重试仅重置失败记录，成功记录不执行。

VIP 复用 applyVipGrantInTx，保留原叠加与只升档规则。永久次数复用 adjustExtraQuotaInTx，sourceType=benefit_grant，refId=记录 ID，operationId=记录 ID，batchId=批次 ID，actor=初始管理员，remark=发放原因。旧 VIP 接口兼容，批量取消 VIP 是独立账号管理操作，不经过权益发放引擎。通知能力暂禁用。

## 验证

`pnpm --dir server build`；在 server 目录执行 `node --test dist/services/benefitGrants/*.case.js dist/db/schema/userBenefitGrantMigration.case.js`（Windows 可显式指定各文件）。实际 MySQL 5.7 验收：先配置仅本机的 `PISA_MYSQL_TEST_URL`（不要提交连接串），再 `pnpm --dir server verify:benefits:mysql57`。脚本创建随机隔离库，验证 v34→v35→v36、新库、并发认领、重试、回滚及流水对账，结束只清理自己创建的库。真实 MySQL 回归及浏览器验收通过前不得将本次构建结果视为可安全上线。
