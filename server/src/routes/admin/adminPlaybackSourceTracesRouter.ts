import { Router, type NextFunction, type Request, type Response } from "express";
import {
  getAdminPlaybackSourceTraceDetail,
  listAdminPlaybackSourceTraces,
  PLAYBACK_TRACE_OUTCOMES,
  PLAYBACK_TRACE_PLATFORMS,
  PlaybackSourceTraceValidationError,
  summarizeAdminPlaybackSourceTraces,
  TRACE_UUID_RE,
  type AdminPlaybackSourceTraceFilter,
  type PlaybackTraceOutcome,
  type PlaybackTracePlatform,
} from "../../db/playbackSourceTraceStore";
import {
  executeAdminPlaybackSourceTraceCleanup,
  PlaybackSourceTraceBusyError,
} from "../../services/playbackSourceTraceCleanup";
import { fail, ok } from "../../types/response";

export const adminPlaybackSourceTracesRouter = Router();

adminPlaybackSourceTracesRouter.use((_req, res, next) => {
  res.set("Cache-Control", "private, no-store");
  next();
});

function parseQuery(raw: Record<string, unknown>): AdminPlaybackSourceTraceFilter {
  const filter: AdminPlaybackSourceTraceFilter = {
    offset: raw.offset,
    limit: raw.limit,
  };
  if (typeof raw.platform === "string" && raw.platform.trim()) {
    const val = raw.platform.trim().toLowerCase();
    if (!PLAYBACK_TRACE_PLATFORMS.includes(val as PlaybackTracePlatform)) {
      throw new PlaybackSourceTraceValidationError("platform 筛选无效");
    }
    filter.platform = val as PlaybackTracePlatform;
  }
  if (typeof raw.finalOutcome === "string" && raw.finalOutcome.trim()) {
    const val = raw.finalOutcome.trim();
    if (!PLAYBACK_TRACE_OUTCOMES.includes(val as PlaybackTraceOutcome)) {
      throw new PlaybackSourceTraceValidationError("finalOutcome 筛选无效");
    }
    filter.finalOutcome = val as PlaybackTraceOutcome;
  }
  if (typeof raw.originSource === "string" && raw.originSource.trim()) {
    filter.originSource = raw.originSource.trim().slice(0, 32);
  }
  if (typeof raw.actualSource === "string" && raw.actualSource.trim()) {
    filter.actualSource = raw.actualSource.trim().slice(0, 32);
  }
  if (raw.enteredFallback === "true" || raw.enteredFallback === "1") {
    filter.enteredFallback = true;
  } else if (raw.enteredFallback === "false" || raw.enteredFallback === "0") {
    filter.enteredFallback = false;
  }
  if (typeof raw.policyRevision === "string" && raw.policyRevision.trim()) {
    const rev = Number(raw.policyRevision.trim());
    if (!Number.isInteger(rev) || rev < 0) {
      throw new PlaybackSourceTraceValidationError("policyRevision 筛选无效");
    }
    filter.policyRevision = rev;
  }
  if (typeof raw.userId === "string" && raw.userId.trim()) {
    filter.userId = raw.userId.trim().slice(0, 64);
  }
  if (typeof raw.keyword === "string" && raw.keyword.trim()) {
    filter.keyword = raw.keyword.trim().slice(0, 200);
  }
  if (typeof raw.from === "string" && raw.from.trim()) {
    const from = Number(raw.from.trim());
    if (!Number.isSafeInteger(from) || from < 0) {
      throw new PlaybackSourceTraceValidationError("from 时间戳无效");
    }
    filter.from = from;
  }
  if (typeof raw.to === "string" && raw.to.trim()) {
    const to = Number(raw.to.trim());
    if (!Number.isSafeInteger(to) || to < 0) {
      throw new PlaybackSourceTraceValidationError("to 时间戳无效");
    }
    filter.to = to;
  }
  return filter;
}

function handle(action: (req: Request, res: Response) => Promise<unknown>) {
  return async (req: Request, res: Response, next: NextFunction) => {
    try {
      await action(req, res);
    } catch (error) {
      if (error instanceof PlaybackSourceTraceValidationError) {
        res.status(400).json(fail(error.message, 400));
        return;
      }
      if (error instanceof PlaybackSourceTraceBusyError) {
        res.status(409).json(fail(error.message, 409));
        return;
      }
      next(error);
    }
  };
}

adminPlaybackSourceTracesRouter.get(
  "/",
  handle(async (req, res) => {
    const filter = parseQuery(req.query as Record<string, unknown>);
    const [page, summary] = await Promise.all([
      listAdminPlaybackSourceTraces(filter),
      summarizeAdminPlaybackSourceTraces(filter),
    ]);
    return res.json(ok({ ...page, summary }));
  }),
);

adminPlaybackSourceTracesRouter.get(
  "/overview",
  handle(async (req, res) => {
    const filter = parseQuery(req.query as Record<string, unknown>);
    return res.json(ok(await summarizeAdminPlaybackSourceTraces(filter)));
  }),
);

adminPlaybackSourceTracesRouter.get(
  "/:traceId",
  handle(async (req, res) => {
    const traceId = typeof req.params.traceId === "string" ? req.params.traceId.trim() : "";
    if (!TRACE_UUID_RE.test(traceId)) {
      return res.status(400).json(fail("traceId 无效", 400));
    }
    const detail = await getAdminPlaybackSourceTraceDetail(traceId);
    if (!detail) {
      return res.status(404).json(fail("换源流程记录不存在或已清理", 404));
    }
    return res.json(ok(detail));
  }),
);

adminPlaybackSourceTracesRouter.delete(
  "/",
  handle(async (req, res) => {
    const body =
      req.body && typeof req.body === "object" && !Array.isArray(req.body)
        ? (req.body as Record<string, unknown>)
        : {};
    const raw = Object.keys(body).length > 0 ? body : (req.query as Record<string, unknown>);
    const result = await executeAdminPlaybackSourceTraceCleanup(raw);
    return res.json(ok(result, "换源日志清理完成"));
  }),
);
