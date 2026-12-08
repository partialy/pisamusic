import { ScheduledTaskStore } from "../../db/scheduledTaskStore";
import type { TaskHandler, TaskRow, TaskType } from "./types";

function safeTaskErrorCode(error: unknown) {
  const code = error && typeof error === "object" && "code" in error ? String(error.code) : "";
  return /^(?:DB_[A-Z_]+|ER_[A-Z_]+|SQLITE_[A-Z_]+|ERR_SQLITE_ERROR|ECONNREFUSED|ETIMEDOUT)$/.test(code) ? code : "UNKNOWN";
}

export class ScheduledTaskScheduler {
  private timer?: ReturnType<typeof setInterval>;
  private scanning = false;
  private enabled = false;
  private readonly running = new Map<string, { controller: AbortController; promise: Promise<void> }>();
  private lastCleanup = 0;
  constructor(private readonly store: ScheduledTaskStore, private readonly handlers: Record<TaskType, TaskHandler>, private readonly concurrency = 3) {}
  start() {
    if (this.enabled) return;
    this.enabled = true;
    this.timer = setInterval(() => { void this.tick(); }, 1000);
    this.timer.unref();
    void this.tick();
  }
  async stop() {
    this.enabled = false;
    if (this.timer) clearInterval(this.timer);
    this.timer = undefined;
    for (const entry of this.running.values()) entry.controller.abort();
    while (this.scanning) await new Promise(resolve => setTimeout(resolve, 10));
    await Promise.allSettled([...this.running.values()].map(entry => entry.promise));
  }
  private async tick() {
    if (!this.enabled || this.scanning) return;
    this.scanning = true;
    try {
      if (Date.now() - this.lastCleanup > 3600000) { this.lastCleanup = Date.now(); await this.store.cleanRuns().catch(() => {}); }
      while (this.enabled && this.running.size < this.concurrency) {
        const task = await this.store.claim();
        if (!task) break;
        if (!this.enabled) { await this.store.release(task); break; }
        const controller = new AbortController();
        const promise = this.execute(task, controller).finally(() => this.running.delete(task.id));
        this.running.set(task.id, { controller, promise });
      }
    } catch { console.warn("[scheduled-task] 调度扫描失败"); }
    finally { this.scanning = false; }
  }
  private async execute(task: TaskRow, controller: AbortController) {
    const heartbeat = setInterval(() => {
      void this.store.renew(task).then(ok => { if (!ok) controller.abort(); }).catch(() => controller.abort());
    }, 5000);
    heartbeat.unref();
    try {
      const handler = this.handlers[task.type];
      let result;
      try { result = handler ? await handler(task, controller.signal) : { success: false, terminal: "failed" as const, detail: { reason: "未知任务类型" } }; }
      catch (error) { const code = safeTaskErrorCode(error); console.warn("[scheduled-task] 任务执行失败", { taskId: task.id, code }); result = { success: false, detail: { reason: "任务执行失败", errorCode: code } }; }
      if (controller.signal.aborted) await this.store.release(task);
      else if (!await this.store.finish(task, result)) await this.store.release(task);
    } catch { await this.store.release(task).catch(() => {}); }
    finally { clearInterval(heartbeat); }
  }
}
