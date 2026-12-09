import { GROWTH_SETTLE_TASK } from "./contributorGrowthJobs";
import { getAppDb } from "../../db/appDb";
import { readContributionAdminPage, readContributionValidationLogById, type ContributionAdminView } from "../../db/musicContributionAdminStore";
import { settleContributionInTx } from "../../db/musicContributionRewardStore";
import { ScheduledTaskStore } from "../../db/scheduledTaskStore";
import { readContributionPolicy, validateContributionPolicy, writeContributionPolicy } from "../../db/system/credentialContributionPolicyStore";
import { CONTRIBUTION_CHECK_TASK, ensureContributionTasks, manuallyRecheckContribution, syncContributionTaskSchedule } from "./contributionJobs";
import { bodyRecord, CredentialContributeError } from "./contributeService";

export function getContributionPolicy() {
  return readContributionPolicy(getAppDb());
}

export async function saveContributionPolicy(input: unknown) {
  let policy;
  try { policy = validateContributionPolicy(input); }
  catch (error) { throw new CredentialContributeError(error instanceof Error ? error.message : "投稿策略无效"); }
  const now = Date.now();
  await getAppDb().transaction(async tx => {
    await writeContributionPolicy(tx, policy, now);
    await syncContributionTaskSchedule(tx, policy, now);
  });
  return policy;
}

export function pageContributionAdmin(kind: ContributionAdminView, query: Record<string, unknown>) {
  return readContributionAdminPage(getAppDb(), kind, query);
}

export function recheckContributionByAdmin(id: string, input: unknown, actor: string) {
  return manuallyRecheckContribution(getAppDb(), id, actor, bodyRecord(input).resume === true);
}

export async function getValidationLogDetail(id: string) {
  const row = await readContributionValidationLogById(getAppDb(), id);
  if (!row) throw new CredentialContributeError("校验记录不存在", 404);
  return row;
}

export async function getPoolTasks() {
  const db = getAppDb();
  await ensureContributionTasks(db);
  const store = new ScheduledTaskStore(db);
  const items = await Promise.all([CONTRIBUTION_CHECK_TASK,GROWTH_SETTLE_TASK].map(async id => {
    const [task, runsPage] = await Promise.all([store.read(id), store.runs(id, 0, 15)]);
    if (!task) return null;
    return {
      id: task.id,
      type: task.type,
      name: task.name,
      enabled: Boolean(task.enabled),
      status: task.status,
      lastRunAt: task.last_run_at == null ? null : Number(task.last_run_at),
      nextRunAt: task.next_run_at == null ? null : Number(task.next_run_at),
      updatedAt: Number(task.updated_at),
      runs: runsPage.rows,
    };
  }));
  return { list: items.filter((item): item is NonNullable<typeof item> => Boolean(item)) };
}

export async function runPoolTask(kind: string) {
  if (!["check","growth"].includes(kind)) throw new CredentialContributeError("任务类型无效");
  const id = kind==="growth"?GROWTH_SETTLE_TASK:CONTRIBUTION_CHECK_TASK;
  const db = getAppDb();
  await ensureContributionTasks(db);
  const store = new ScheduledTaskStore(db);
  const task = await store.read(id);
  if (!task) throw new CredentialContributeError("系统任务不存在", 404);
  if (task.status === "running" || task.lease_owner) {
    return { queued: false, message: "任务正在执行中", taskId: task.id };
  }
  if(kind==="check") await db.execute("UPDATE scheduled_tasks SET config_json=?,updated_at=? WHERE id=? AND revision=?",
    [JSON.stringify({ mode: "patrol", trigger: "manual" }), Date.now(), task.id, task.revision]);
  if (!await store.control(task.id, task.revision, "run")) {
    throw new CredentialContributeError("任务状态已变更，请刷新后重试", 409);
  }
  return { queued: true, message: "已触发立即执行", taskId: task.id };
}

export async function retryContributionReward(id: string, date: string) {
  if (!/^[\da-z-]{1,64}$/i.test(id) || !/^\d{4}-\d{2}-\d{2}$/.test(date)) throw new CredentialContributeError("奖励编号或日期无效");
  const db = getAppDb();
  const row = await db.queryOne<{ credential_id: string; day_key: string; user_id: string }>(
    "SELECT credential_id,day_key,user_id FROM music_credential_reward_logs WHERE credential_id=? AND day_key=? AND status='failed'", [id, date],
  );
  if (!row) throw new CredentialContributeError("可重试的奖励记录不存在", 404);
  return db.transaction(tx => settleContributionInTx(tx, row, Date.now()));
}
