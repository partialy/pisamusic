import { Router } from "express";
import {
  ClientLoggingPolicyValidationError,
  getClientLoggingPolicy,
  getClientLoggingPolicyHistory,
  rollbackClientLoggingPolicy,
  saveClientLoggingPolicy,
} from "../../config/clientLoggingPolicy";
import {
  appendClientLogAudit,
  executeClientLogCleanup,
  getClientLogOverview,
  previewClientLogCleanup,
  queryClientLogAudits,
  queryClientLogBatches,
  queryClientLogEvents,
  queryClientLogTrace,
} from "../../db/clientLogStore";
import { getAdminAuth } from "../../middleware/requireAdminJwt";
import { invalidateAppConfigCache } from "../../services/appConfigCache";
import { fail, ok } from "../../types/response";

export const adminClientLogsRouter = Router();

function parseOffsetLimit(query: Record<string, unknown>) {
  const rawOffset = Number(query.offset ?? 0);
  const rawLimit = Number(query.limit ?? 50);
  const offset = Number.isFinite(rawOffset) && rawOffset >= 0 ? Math.floor(rawOffset) : 0;
  const limit = Number.isFinite(rawLimit) ? Math.min(200, Math.max(1, Math.floor(rawLimit))) : 50;
  return { offset, limit };
}

adminClientLogsRouter.get("/overview", async (req, res) => {
  try {
    const rawDays = Number(req.query.rangeDays ?? 7);
    const rangeDays = rawDays === 1 || rawDays === 30 ? rawDays : 7;
    return res.json(ok(await getClientLogOverview(rangeDays)));
  } catch (e) {
    return res.status(500).json(fail(e instanceof Error ? e.message : "加载日志概览失败", 500));
  }
});

adminClientLogsRouter.get("/events", async (req, res) => {
  try {
    const { offset, limit } = parseOffsetLimit(req.query as Record<string, unknown>);
    const startTime = req.query.startTime ? Number(req.query.startTime) : undefined;
    const endTime = req.query.endTime ? Number(req.query.endTime) : undefined;
    const result = await queryClientLogEvents({
      category: typeof req.query.category === "string" ? req.query.category.trim() || undefined : undefined,
      level: typeof req.query.level === "string" ? req.query.level.trim() || undefined : undefined,
      platform: typeof req.query.platform === "string" ? req.query.platform.trim() || undefined : undefined,
      deviceId: typeof req.query.deviceId === "string" ? req.query.deviceId.trim() || undefined : undefined,
      appVersion: typeof req.query.appVersion === "string" ? req.query.appVersion.trim() || undefined : undefined,
      traceId: typeof req.query.traceId === "string" ? req.query.traceId.trim() || undefined : undefined,
      keyword: typeof req.query.keyword === "string" ? req.query.keyword.trim() || undefined : undefined,
      startTime: Number.isFinite(startTime) ? startTime : undefined,
      endTime: Number.isFinite(endTime) ? endTime : undefined,
      offset,
      limit,
    });
    return res.json(ok(result));
  } catch (e) {
    return res.status(500).json(fail(e instanceof Error ? e.message : "查询诊断日志失败", 500));
  }
});

adminClientLogsRouter.get("/traces/:traceId", async (req, res) => {
  try {
    const traceId = String(req.params.traceId ?? "").trim();
    if (!traceId) return res.status(400).json(fail("traceId 不能为空", 400));
    return res.json(ok({ list: await queryClientLogTrace(traceId) }));
  } catch (e) {
    return res.status(500).json(fail(e instanceof Error ? e.message : "查询链路失败", 500));
  }
});

adminClientLogsRouter.get("/batches", async (req, res) => {
  try {
    const { offset, limit } = parseOffsetLimit(req.query as Record<string, unknown>);
    const result = await queryClientLogBatches({
      platform: typeof req.query.platform === "string" ? req.query.platform.trim() || undefined : undefined,
      deviceId: typeof req.query.deviceId === "string" ? req.query.deviceId.trim() || undefined : undefined,
      triggerMode: typeof req.query.triggerMode === "string" ? req.query.triggerMode.trim() || undefined : undefined,
      offset,
      limit,
    });
    return res.json(ok(result));
  } catch (e) {
    return res.status(500).json(fail(e instanceof Error ? e.message : "查询上报记录失败", 500));
  }
});

adminClientLogsRouter.get("/export", async (req, res) => {
  try {
    const admin = getAdminAuth(req);
    const category = typeof req.query.category === "string" ? req.query.category.trim() || undefined : undefined;
    const level = typeof req.query.level === "string" ? req.query.level.trim() || undefined : undefined;
    const traceId = typeof req.query.traceId === "string" ? req.query.traceId.trim() || undefined : undefined;
    const page = await queryClientLogEvents({ category, level, traceId, offset: 0, limit: 1000 });
    await appendClientLogAudit(admin.username, "export_logs", `导出客户端日志 ${page.list.length} 条`, { category, level, traceId });
    return res.json(ok({ exportedAt: Date.now(), count: page.list.length, list: page.list }));
  } catch (e) {
    return res.status(500).json(fail(e instanceof Error ? e.message : "导出失败", 500));
  }
});

adminClientLogsRouter.post("/cleanup/preview", async (req, res) => {
  try {
    const body = (req.body ?? {}) as Record<string, unknown>;
    const days = typeof body.olderThanDays === "number" && body.olderThanDays > 0 ? body.olderThanDays : 30;
    const olderThanMs = Date.now() - days * 86_400_000;
    const category = typeof body.category === "string" && body.category.trim() ? body.category.trim() : undefined;
    return res.json(ok(await previewClientLogCleanup({ category, olderThanMs })));
  } catch (e) {
    return res.status(500).json(fail(e instanceof Error ? e.message : "预览清理失败", 500));
  }
});

adminClientLogsRouter.post("/cleanup/execute", async (req, res) => {
  try {
    const admin = getAdminAuth(req);
    const body = (req.body ?? {}) as Record<string, unknown>;
    const days = typeof body.olderThanDays === "number" && body.olderThanDays > 0 ? body.olderThanDays : 30;
    const olderThanMs = Date.now() - days * 86_400_000;
    const category = typeof body.category === "string" && body.category.trim() ? body.category.trim() : undefined;
    const result = await executeClientLogCleanup({ category, olderThanMs });
    await appendClientLogAudit(admin.username, "cleanup_logs", `清理 ${category ?? "全部"} ${days} 天前日志 ${result.deletedCount} 条`, { category, days, deletedCount: result.deletedCount });
    return res.json(ok(result, "日志清理完成"));
  } catch (e) {
    return res.status(500).json(fail(e instanceof Error ? e.message : "执行清理失败", 500));
  }
});

adminClientLogsRouter.get("/policy", (_req, res) => {
  return res.json(ok(getClientLoggingPolicy()));
});

adminClientLogsRouter.put("/policy", async (req, res) => {
  try {
    const admin = getAdminAuth(req);
    const saved = await saveClientLoggingPolicy(req.body, admin.username);
    invalidateAppConfigCache();
    await appendClientLogAudit(admin.username, "publish_policy", `发布日志策略 revision=${saved.revision}`, { revision: saved.revision, enabled: saved.enabled, autoUploadEnabled: saved.autoUploadEnabled });
    return res.json(ok(saved, "日志策略已保存并发布"));
  } catch (e) {
    if (e instanceof ClientLoggingPolicyValidationError) {
      return res.status(400).json(fail(e.message, 400));
    }
    return res.status(500).json(fail(e instanceof Error ? e.message : "保存日志策略失败", 500));
  }
});

adminClientLogsRouter.get("/policy/history", (_req, res) => {
  return res.json(ok({ list: getClientLoggingPolicyHistory() }));
});

adminClientLogsRouter.post("/policy/rollback", async (req, res) => {
  try {
    const admin = getAdminAuth(req);
    const revision = Number((req.body as Record<string, unknown>)?.revision);
    if (!Number.isInteger(revision) || revision <= 0) {
      return res.status(400).json(fail("目标 revision 无效", 400));
    }
    const saved = await rollbackClientLoggingPolicy(revision, admin.username);
    invalidateAppConfigCache();
    await appendClientLogAudit(admin.username, "rollback_policy", `回滚历史策略 ${revision} 为新版本 revision=${saved.revision}`, { targetRevision: revision, newRevision: saved.revision });
    return res.json(ok(saved, "已回滚并发布新版本策略"));
  } catch (e) {
    if (e instanceof ClientLoggingPolicyValidationError) {
      return res.status(400).json(fail(e.message, 400));
    }
    return res.status(500).json(fail(e instanceof Error ? e.message : "回滚策略失败", 500));
  }
});

adminClientLogsRouter.get("/audits", async (req, res) => {
  try {
    const { offset, limit } = parseOffsetLimit(req.query as Record<string, unknown>);
    return res.json(ok(await queryClientLogAudits(offset, limit)));
  } catch (e) {
    return res.status(500).json(fail(e instanceof Error ? e.message : "查询审计记录失败", 500));
  }
});
