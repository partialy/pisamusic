import { Router, type Request, type Response } from "express";
import { musicLinkProxyRollout } from "../config/musicLinkRollout";
import { getClientIp } from "../middleware/clientIp";
import { resolveDeviceCaller } from "../middleware/resolveDeviceCaller";
import { objectValue, parseLinkRequest } from "../services/musicLinks/adapter";
import { getPreparedDownloadLink, MusicDownloadQuotaError } from "../services/musicLinks/downloads";
import { resolveMusicLink } from "../services/musicLinks/service";
import { LINK_SOURCES, MusicLinkError, type LinkSource, type LinkVariant } from "../services/musicLinks/types";
import { fail } from "../types/response";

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
      if (!musicLinkProxyRollout()[identity.deviceIdentity.kind].includes(source)) {
        throw new MusicLinkError(404, "当前平台未启用该音源代理");
      }
      const wire = legacy ? req.query : objectValue(req.body);
      const quality = variant ?? (source === "wy" ? "br" : "quality");
      const request = parseLinkRequest(source, wire[source === "kg" ? "hash" : "id"], wire[quality], quality, {
        realIp: wire.realIP, extra: wire.extra,
      });
      const result = await resolveMusicLink(request);
      return res.status(result.status).json(result.body);
    } catch (error) {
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

musicLinksRouter.get("/:source/song/url", linkRoute());
musicLinksRouter.get("/:source/song/url/v1", linkRoute("level"));
musicLinksRouter.post("/:source/song/url", linkRoute());
musicLinksRouter.post("/:source/song/url/v1", linkRoute("level"));
