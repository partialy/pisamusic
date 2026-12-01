import { Router, type Request, type Response } from "express";
import { getAppDb } from "../../db/appDb";
import { ScheduledTaskStore } from "../../db/scheduledTaskStore";
import { createScheduledTask, publicTask, TaskAdminError } from "../../services/scheduledTasks/taskService";
import { CredentialKeyError } from "../../services/musicCredentials/secret";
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
const paging = (req: Request) => {
  const offset = Math.max(0, Math.min(10000000, Math.floor(Number(req.query.offset) || 0)));
  const size = Math.max(1, Math.min(100, Math.floor(Number(req.query.limit) || 20)));
  return { offset, size };
};
adminScheduledTasksRouter.get("/", route(async req => {
  const { offset, size } = paging(req);
  const result = await new ScheduledTaskStore(getAppDb()).page(offset, size);
  return { list: result.rows.map(publicTask), total: result.total, offset, limit: size, hasMore: offset + size < result.total };
}));
adminScheduledTasksRouter.post("/", route(req => createScheduledTask(req.body)));
adminScheduledTasksRouter.get("/:id", route(async req => {
  const db = getAppDb(), id = String(req.params.id);
  const task = await new ScheduledTaskStore(db).read(id);
  if (!task) throw new TaskAdminError("任务不存在", 404);
  const session = await db.queryOne("SELECT id,task_id,source,credential_id,song_id,quality,fetched_at,first_checked_at,last_success_at,first_failed_at,last_probe_at,completed_at,success_count,failure_count,consecutive_failures,end_reason,gaps_json FROM link_probe_sessions WHERE task_id=?", [id]);
  return { task: publicTask(task), session };
}));
adminScheduledTasksRouter.get("/:id/runs", route(async req => {
  const { offset, size } = paging(req);
  const result = await new ScheduledTaskStore(getAppDb()).runs(String(req.params.id), offset, size);
  return { list: result.rows, total: result.total, offset, limit: size, hasMore: offset + size < result.total };
}));
adminScheduledTasksRouter.post("/:id/control", route(async req => {
  const { revision, action } = req.body ?? {};
  if (!Number.isSafeInteger(revision) || !["pause","resume","stop","run"].includes(action)) throw new TaskAdminError("任务操作参数无效");
  const store = new ScheduledTaskStore(getAppDb()), id = String(req.params.id);
  if (!await store.control(id, revision, action)) throw new TaskAdminError("任务状态已变化，请重新加载", 409);
  return publicTask((await store.read(id))!);
}));
