import express from "express";
import { sharedMusicCacheReady } from "../services/musicLinks/cache";
import { requireInternalToken } from "../services/nodes/auth";
import { NODE_PROTOCOL_VERSION } from "../services/nodes/config";
import { assertControl, readControl } from "../services/nodes/controlState";
import { executeFreshMusicLink } from "../services/musicLinks/executor";
import { executeOriginMusicLink, OriginMusicLinkError } from "../services/musicLinks/origin";
import { parseLinkRequest } from "../services/musicLinks/adapter";
import { LINK_SOURCES, MusicLinkError } from "../services/musicLinks/types";
import { ok, fail } from "../types/response";

export function createWorkerHttp(options: {
  id: string;
  masterIp: string;
  refreshConfig: () => Promise<void>;
  databaseReady?: () => Promise<boolean>;
  origin?: typeof executeOriginMusicLink;
  fresh?: typeof executeFreshMusicLink;
}) {
  const originExecute = options.origin ?? executeOriginMusicLink;
  const freshExecute = options.fresh ?? executeFreshMusicLink;
  let ready = false, active = 0;
  const app = express();
  app.use("/internal", (req, res, next) => {
    if (req.socket.remoteAddress?.replace(/^::ffff:/, "") !== options.masterIp) {
      res.status(403).json(fail("仅允许主机访问", 403));
      return;
    }
    next();
  }, requireInternalToken, express.json({ limit: "64kb" }));

  app.get("/internal/health", async (_req, res) => {
    active++;
    const gate = await readControl().catch(() => undefined);
    let mysqlReady: boolean | null = null;
    try {
      if (ready && gate && !gate.paused) {
        mysqlReady = await (options.databaseReady?.() ?? Promise.resolve(true)).catch(() => false);
      }
    } finally { active--; }
    res.set("Cache-Control", "no-store");
    res.json(ok({
      nodeId: options.id,
      role: "worker",
      protocol: NODE_PROTOCOL_VERSION,
      modules: ["music-link"],
      ready: ready && sharedMusicCacheReady() && !!gate && !gate.paused && mysqlReady === true,
      redisReady: sharedMusicCacheReady(),
      mysqlReady,
      active,
      epoch: gate?.epoch,
      paused: gate?.paused ?? true,
    }));
  });

  app.post(["/internal/music/link", "/internal/music/link/fresh"], async (req, res) => {
    if (!ready || !sharedMusicCacheReady()) {
      res.status(503).json({ ...fail("从机未就绪", 503), data: { nodeId: options.id } });
      return;
    }
    active++;
    try {
      const { request, purpose, credentialId, deadline, epoch } = req.body || {};
      if (!request || !LINK_SOURCES.includes(request.source) || request.source === "cloud" ||
          !["quality", "br", "level"].includes(request.variant) || !["play", "download"].includes(purpose) ||
          typeof epoch !== "string" || typeof deadline !== "number" || !Number.isFinite(deadline) ||
          deadline <= Date.now() || deadline > Date.now() + 50000) {
        throw new MusicLinkError(400, "内部取链参数无效");
      }
      // 先占用 active 再校验 epoch，避免暂停与任务准入竞态。
      await assertControl(epoch);
      await options.refreshConfig();
      const parsed = parseLinkRequest(request.source, request.id, request.value, request.variant, {
        realIp: request.realIp,
        extra: request.extra,
        allowFallback: request.allowFallback,
        durationMs: request.durationMs,
      });
      if (parsed.source === "kg-lite") parsed.kgLiteVip = request.kgLiteVip === true;
      if (Date.now() >= deadline) throw new MusicLinkError(504, "内部取链请求已超时");
      if (req.path.endsWith("/fresh")) {
        const result = await freshExecute(parsed, typeof credentialId === "string" ? credentialId : undefined);
        res.json(ok({ result, nodeId: options.id }));
        return;
      }
      const result = await originExecute(parsed, { purpose });
      res.json(ok({
        result,
        events: result.events,
        credentialIds: result.credentialIds,
        nodeId: options.id,
      }));
    } catch (e) {
      if (e instanceof OriginMusicLinkError) {
        res.status(e.status).json({
          ...fail(e.message, e.status),
          data: { events: e.events, credentialIds: e.credentialIds, nodeId: options.id },
        });
        return;
      }
      const status = e instanceof MusicLinkError ? e.status : 502;
      res.status(status).json({
        ...fail(e instanceof MusicLinkError ? e.message : "从机取链失败", status),
        data: { nodeId: options.id },
      });
    } finally {
      active--;
    }
  });

  return { app, setReady: (value: boolean) => { ready = value; }, active: () => active };
}
