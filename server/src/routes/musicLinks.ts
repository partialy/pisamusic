import {DeviceProofError,DeviceDownloadReviewError} from "../db/deviceInstanceStore";
import { MusicLinkTrace, safeLogText } from "../services/musicLinks/trace";
import { extractMediaUrl } from "../services/musicLinks/service";
import { Router, type Request, type Response } from "express";
import { getClientIp } from "../middleware/clientIp";
import { getClientTraceId, getRequestId } from "../middleware/requestId";
import { resolveDeviceCaller } from "../middleware/resolveDeviceCaller";
import { objectValue, parseLinkRequest } from "../services/musicLinks/adapter";
import { getPreparedDownloadLink, MusicDownloadQuotaError } from "../services/musicLinks/downloads";
import { GuestPlaybackQuotaError, resolvePlaybackWithQuota } from "../services/songPlaybackService";
import { resolveMusicLink } from "../services/musicLinks/service";
import { isDynamicQualitySource, queryDownloadQualities } from "../services/musicLinks/songQualities";
import { queryKgLiteQualities } from "../services/musicLinks/kgLitePrivilege";
import { isPlaybackVip, normalizePlaybackQuality } from "../services/musicLinks/playbackQualityPolicy";
import { getPlaybackQualityPolicy } from "../config/playbackQualityPolicy";
import { resolveUserPermissions } from "../db/userPermissionStore";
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
    const requestId = getRequestId(req, res);
    const clientTraceId = getClientTraceId(req);
    const trace = new MusicLinkTrace(
      req.params.source,
      req.query.purpose === "play" || req.query.purpose === "download" ? req.query.purpose : "unknown",
      getClientIp(req),
      null,
      requestId,
    );
    trace.setClientInput({
      method: req.method,
      path: req.originalUrl,
      query: req.query,
      ...(req.method === "POST" && req.body !== undefined ? { body: req.body } : {}),
      ...(clientTraceId ? { clientTraceId } : {}),
    });
    let resultStatus: 'success' | 'failed' | 'rejected' = 'failed';
    let failureMessage: string | undefined;
    let unexpected=false;
    await trace.begin();
    trace.add('request',{method:req.method, ...(clientTraceId ? { clientTraceId } : {})});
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
      trace.setStage('identity');
      const identity = await resolveDeviceCaller(req, res, (id,kind)=>trace.identify(null,id,kind));
      if (!identity) { resultStatus='rejected'; failureMessage='身份校验未通过'; return; }
      trace.identify(identity.user?.id??null,identity.deviceIdentity.deviceId,identity.deviceIdentity.kind);
      trace.add('account',{vip:isPlaybackVip(identity.user),loggedIn:Boolean(identity.user)});
      if (purpose === "download") {
        trace.setStage('download_plan');
        const result = await getPreparedDownloadLink({ ...identity, clientIp: getClientIp(req) }, source, req.body, () => res.destroyed, trace);
        resultStatus='success';
        res.set("x-pm-download-quality", result.quality);
        return res.status(result.status).json(result.body);
      }
      const wire = legacy ? req.query : objectValue(req.body);
      const quality = variant ?? (source === "wy" ? "br" : "quality");
      trace.setStage('request');
      const request = parseLinkRequest(source, wire[source === "kg" ? "hash" : "id"], wire[quality], quality, {
        realIp: wire.realIP,
        extra: wire.extra,
        allowFallback: wire.allowFallback,
        durationMs: wire.durationMs,
      });
      const requestedKey = request.value ? (source === "wy" ? "wy-" + quality : source) + ":" + request.value : null;
      trace.song(request.id, requestedKey);
      trace.setStage('quality');
      const permissions = await resolveUserPermissions(identity.user?.id ?? null);
      if (!permissions.playEnabled) {
        throw new MusicLinkError(403, "当前账号暂无播放权限");
      }
      const bypassLowestQuality = permissions.vipPrivileges.unrestrictedPlaybackQuality;
      if (source === "kg-lite") {
        trace.setStage('quota');
        const result = await resolvePlaybackWithQuota(
          identity,
          source,
          () => resolveMusicLink({ ...request, kgLiteVip: bypassLowestQuality }, "play", trace, identity.user ? { durationMs: request.durationMs ?? null } : undefined),
          trace,
        );
        resultStatus = result.status >= 200 && result.status < 300 && Boolean(extractMediaUrl(source, result.body)) ? 'success' : 'failed';
        const effectiveQuality = result.effectiveQuality;
        if (effectiveQuality) res.set("x-pm-playback-quality", effectiveQuality);
        return res.status(result.status).json(result.body);
      }
      const { bootstrap } = await readAppConfig();
      const effective = normalizePlaybackQuality(request, bypassLowestQuality, getPlaybackQualityPolicy(), bootstrap.musicSources?.qualities[source]);
      if (effective.routedToLowest) {
        trace.add("quality_route", { mode: "lowest", requested: requestedKey, effective: effective.quality ?? null });
      }
      trace.effective(effective.quality ?? null);
      trace.setStage('quota');
      const result = await resolvePlaybackWithQuota(identity, source, () => resolveMusicLink(effective.request, "play", trace, identity.user ? {} : undefined), trace);
      resultStatus=result.status>=200 && result.status<300 && Boolean(extractMediaUrl(source,result.body))?'success':'failed';

      if (effective.quality) res.set("x-pm-playback-quality", effective.quality);
      return res.status(result.status).json(result.body);
    } catch (error) {
      trace.error(error);
      if(error instanceof DeviceProofError||error instanceof DeviceDownloadReviewError){
        const status=error instanceof DeviceProofError?401:403;
        resultStatus="rejected";failureMessage=error.message;
        trace.row.error_code=status===401?"DEVICE_IDENTITY_INVALID":"DEVICE_INSTANCE_REVIEW_REQUIRED";
        return res.status(status).json({...fail(error.message,status),errorKey:trace.row.error_code});
      }
      if (error instanceof GuestPlaybackQuotaError || error instanceof MusicDownloadQuotaError) { resultStatus='rejected'; failureMessage=error.message; trace.row.error_message=safeLogText(error.message); trace.row.error_stage='quota'; trace.row.error_code=error instanceof GuestPlaybackQuotaError ? error.data.reason : (error.reason ?? "DOWNLOAD_QUOTA_EXCEEDED"); }
      else if (error instanceof MusicLinkError) { resultStatus=[400,401,403,404,409].includes(error.status)?'rejected':'failed'; failureMessage=error.message; }
      if (error instanceof GuestPlaybackQuotaError) return res.status(error.status).json({ ...fail(error.message, error.status), data: error.data });
      if (error instanceof MusicDownloadQuotaError) return res.status(error.status).json({ ...fail(error.message, error.status), data: { ...error.quota, ...(error.reason ? { reason: error.reason } : {}) } });
      if (error instanceof MusicLinkError) return res.status(error.status).json(fail(error.message, error.status));
      const cloudStatus = objectValue(error).statusCode;
      if (req.params.source === "cloud" && (cloudStatus === 403 || cloudStatus === 404) && error instanceof Error) {
        return res.status(cloudStatus).json(fail(error.message, cloudStatus));
      }
      unexpected=true;
      throw error;
    } finally {
      const interrupted=res.destroyed && !res.writableFinished;
      await trace.finish(interrupted?'interrupted':resultStatus,interrupted?null:unexpected?500:res.statusCode,failureMessage);
    }
  };
}

musicLinksRouter.get("/kw/song/search", async (req, res) => {
  try {
    const { bootstrap } = await readAppConfig();
    const sources = bootstrap.musicSources;
    if (!sources?.kuwo.legacySearch || !sources.sources.kw.enabled) {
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

musicLinksRouter.get("/kg-lite/song/qualities", async (req, res) => {
  res.set("Cache-Control", "private, no-store");
  try {
    const identity = await resolveDeviceCaller(req, res);
    if (!identity) return;
    const permissions = await resolveUserPermissions(identity.user?.id ?? null);
    const result = await queryKgLiteQualities(
      {
        hash: req.query.hash,
        album_id: req.query.album_id,
        album_audio_id: req.query.album_audio_id,
      },
      permissions.vipPrivileges.unrestrictedPlaybackQuality,
    );
    return res.json(ok(result));
  } catch (error) {
    if (error instanceof DeviceProofError || error instanceof DeviceDownloadReviewError) {
      const status = error instanceof DeviceProofError ? 401 : 403;
      const errorKey = status === 401 ? "DEVICE_IDENTITY_INVALID" : "DEVICE_INSTANCE_REVIEW_REQUIRED";
      return res.status(status).json({ ...fail(error.message, status), errorKey });
    }
    if (error instanceof MusicLinkError) return res.status(error.status).json(fail(error.message, error.status));
    throw error;
  }
});

musicLinksRouter.get("/:source/song/download-qualities", async (req, res) => {
  res.set("Cache-Control", "private, no-store");
  try {
    const identity = await resolveDeviceCaller(req, res);
    if (!identity) return;
    if (!isDynamicQualitySource(req.params.source)) return res.status(404).json(fail("音源暂不支持动态音质查询",404));
    const data = await queryDownloadQualities(req.params.source, req.query.id, req.query.album_id, req.query.album_audio_id);
    return res.json(ok(data));
  } catch (error) {
    if (error instanceof DeviceProofError || error instanceof DeviceDownloadReviewError) {
      const status = error instanceof DeviceProofError ? 401 : 403;
      return res.status(status).json({...fail(error.message,status), errorKey: status === 401 ? "DEVICE_IDENTITY_INVALID" : "DEVICE_INSTANCE_REVIEW_REQUIRED"});
    }
    if (error instanceof MusicLinkError) return res.status(error.status).json(fail(error.message,error.status));
    throw error;
  }
});

musicLinksRouter.get("/:source/song/url", linkRoute());
musicLinksRouter.get("/:source/song/url/v1", linkRoute("level"));
musicLinksRouter.post("/:source/song/url", linkRoute());
musicLinksRouter.post("/:source/song/url/v1", linkRoute("level"));
