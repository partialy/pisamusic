import { Router, type Request, type Response } from "express";
import { getClientIp } from "../middleware/clientIp";
import { resolveDeviceCaller } from "../middleware/resolveDeviceCaller";
import { objectValue, parseLinkRequest } from "../services/musicLinks/adapter";
import { getPreparedDownloadLink, MusicDownloadQuotaError } from "../services/musicLinks/downloads";
import { GuestPlaybackQuotaError, resolvePlaybackWithQuota } from "../services/songPlaybackService";
import { resolveMusicLink } from "../services/musicLinks/service";
import { isPlaybackVip, normalizePlaybackQuality } from "../services/musicLinks/playbackQualityPolicy";
import { getPlaybackQualityPolicy } from "../config/playbackQualityPolicy";
import { LINK_SOURCES, MusicLinkError, type LinkSource, type LinkVariant } from "../services/musicLinks/types";
import { fail, ok } from "../types/response";
import { readAppConfig } from "../db/configStore";
import { searchKuwoLegacy } from "../services/musicProxy/kuwoSearch";

export const musicLinksRouter = Router();

function parseSource(source: unknown): LinkSource {
  const supported = LINK_SOURCES.find(id => id === source);
  if (!supported) throw new MusicLinkError(404, "音源未接入取链代理");
  return supported;
}

function linkRoute(variant?: LinkVariant) {
  return async (req: Request, res: Response) => {
    res.set("Cache-Control", "private, no-store");
    try {
      const source = parseSource(req.params.source);
      const purpose = req.query.purpose;
      const legacy = source === "kg" || source === "wy";
      const playMethod = legacy ? "GET" : "POST";
      if ((purpose !== "play" && purpose !== "download") ||
          (purpose === "play" && req.method !== playMethod) ||
          (purpose === "download" && req.method !== "POST") ||
          (variant === "level" && source !== "wy")) {
        throw new MusicLinkError(400, "用途或请求方法无效");
      }
      const identity = await resolveDeviceCaller(req, res);
      if (!identity) return;
      if (purpose === "download") {
        const result = await getPreparedDownloadLink({ ...identity, clientIp: getClientIp(req) }, source, req.body, () => res.destroyed);
        res.set("x-pm-download-quality", result.quality);
        return res.status(result.status).json(result.body);
      }
      const wire = legacy ? req.query : objectValue(req.body);
      const quality = variant ?? (source === "wy" ? "br" : "quality");
      const request = parseLinkRequest(source, wire[source === "kg" ? "hash" : "id"], wire[quality], quality, {
        realIp: wire.realIP, extra: wire.extra,
      });
      const { bootstrap } = await readAppConfig();
      const effective = normalizePlaybackQuality(request, isPlaybackVip(identity.user),
        getPlaybackQualityPolicy().nonVipQualityCount, bootstrap.musicSources?.qualities[source]);
      const result = await resolvePlaybackWithQuota(identity, source, () => resolveMusicLink(effective.request));
      if (effective.quality) res.set("x-pm-playback-quality", effective.quality);
      return res.status(result.status).json(result.body);
    } catch (error) {
      if (error instanceof GuestPlaybackQuotaError) return res.status(error.status).json({ ...fail(error.message, error.status), data: error.data });
      if (error instanceof MusicDownloadQuotaError) return res.status(error.status).json({ ...fail(error.message, error.status), data: error.quota });
      if (error instanceof MusicLinkError) return res.status(error.status).json(fail(error.message, error.status));
      const cloudStatus = objectValue(error).statusCode;
      if (req.params.source === "cloud" && (cloudStatus === 403 || cloudStatus === 404) && error instanceof Error) {
        return res.status(cloudStatus).json(fail(error.message, cloudStatus));
      }
      throw error;
    }
  };
}

musicLinksRouter.get("/kw/song/search", async (req, res) => {
  try {
    const { bootstrap } = await readAppConfig();
    const sources = bootstrap.musicSources;
    if (!sources?.kuwo.legacySearch || !sources.sources.kw.enabled || !sources.sources.kw.capabilities.includes("search")) {
      return res.status(403).json(fail("酷我旧接口搜索未启用", 403));
    }
    if (typeof req.query.keywords !== "string" || (req.query.offset !== undefined && (typeof req.query.offset !== "string" || !/^\d+$/.test(req.query.offset))) ||
        (req.query.limit !== undefined && (typeof req.query.limit !== "string" || !/^\d+$/.test(req.query.limit)))) {
      return res.status(400).json(fail("搜索参数无效", 400));
    }
    const result = await searchKuwoLegacy(req.query.keywords, Number(req.query.offset ?? 0), Number(req.query.limit ?? 20));
    res.json(ok(result));
  } catch (error) {
    if (error instanceof MusicLinkError) return res.status(error.status).json(fail(error.message, error.status));
    throw error;
  }
});

musicLinksRouter.get("/:source/song/url", linkRoute());
musicLinksRouter.get("/:source/song/url/v1", linkRoute("level"));
musicLinksRouter.post("/:source/song/url", linkRoute());
musicLinksRouter.post("/:source/song/url/v1", linkRoute("level"));
