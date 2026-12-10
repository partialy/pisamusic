import { Router, type Request, type Response } from "express";
import { getAppDb } from "../../db/appDb";
import { ScheduledTaskStore } from "../../db/scheduledTaskStore";
import { createScheduledTask, updateScheduledTask, deleteScheduledTask, publicTask, readProbeUrl, TaskAdminError } from "../../services/scheduledTasks/taskService";
import { CredentialKeyError } from "../../services/musicCredentials/secret";
import type { TaskStatus, TaskType } from "../../services/scheduledTasks/types";
import { normalizePagination, buildPaginatedList } from "../../utils/pagination";
import { ok, fail } from "../../types/response";

export const adminScheduledTasksRouter = Router();
adminScheduledTasksRouter.use((_req, res, next) => { res.set("Cache-Control", "private, no-store"); next(); });
function route(action: (req: Request) => Promise<unknown>) {
  return async (req: Request, res: Response) => {
    try { return res.json(ok(await action(req))); }
    catch (error) {
      if (error instanceof TaskAdminError) return res.status(error.status).json(fail(error.message, error.status));
      if (error instanceof CredentialKeyError) return res.status(503).json(fail(error.message, 503));
      return res.status(500).json(fail("定时任务操作失败", 500));
    }
  };
}
const paging = (req: Request) => normalizePagination(req.query.offset, req.query.limit);
adminScheduledTasksRouter.get("/", route(async req => {
  const { offset, limit } = paging(req);
  const { status, type } = req.query;
  if (status !== undefined && (typeof status !== "string" || !["waiting","running","paused","completed","failed","stopped"].includes(status))) throw new TaskAdminError("任务状态无效");
  if (type !== undefined && (typeof type !== "string" || !["COOKIE_REFRESH","LINK_HEALTH_CHECK","CREDENTIAL_VIP_CHECK","CREDENTIAL_REWARD_SETTLEMENT","CREDENTIAL_GROWTH_SETTLEMENT"].includes(type))) throw new TaskAdminError("任务类型无效");
  const result = await new ScheduledTaskStore(getAppDb()).page(offset, limit, { status: status as TaskStatus | undefined, type: type as TaskType | undefined });
  return buildPaginatedList(result.rows.map(publicTask),result.total,offset,limit);
}));
adminScheduledTasksRouter.patch("/:id", route(req => updateScheduledTask(String(req.params.id),req.body)));
adminScheduledTasksRouter.delete("/:id", route(req => deleteScheduledTask(String(req.params.id),req.body)));
adminScheduledTasksRouter.post("/", route(req => createScheduledTask(req.body)));
adminScheduledTasksRouter.get("/:id", route(async req => {
  const db = getAppDb(), id = String(req.params.id);
  const task = await new ScheduledTaskStore(db).read(id);
  if (!task) throw new TaskAdminError("任务不存在", 404);
  const session = await db.queryOne("SELECT id,task_id,source,credential_id,song_id,quality,fetched_at,first_checked_at,last_success_at,first_failed_at,last_probe_at,completed_at,success_count,failure_count,consecutive_failures,end_reason,gaps_json FROM link_probe_sessions WHERE task_id=?", [id]);
  return { task: publicTask(task), session, probeUrl: await readProbeUrl(task) };
}));
adminScheduledTasksRouter.get("/:id/runs", route(async req => {
  const { offset, limit } = paging(req);
  const result = await new ScheduledTaskStore(getAppDb()).runs(String(req.params.id), offset, limit);
  return buildPaginatedList(result.rows,result.total,offset,limit);
}));
adminScheduledTasksRouter.post("/:id/control", route(async req => {
  const { revision, action } = req.body ?? {};
  if (!Number.isSafeInteger(revision) || !["pause","resume","stop","run"].includes(action)) throw new TaskAdminError("任务操作参数无效");
  const store = new ScheduledTaskStore(getAppDb()), id = String(req.params.id);
  if (!await store.control(id, revision, action)) throw new TaskAdminError("任务状态已变化，请重新加载", 409);
  const task = await store.read(id);
  if (!task) throw new TaskAdminError("任务已删除",409);
  return publicTask(task);
}));
