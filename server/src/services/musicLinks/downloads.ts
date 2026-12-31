import { RemoteMusicLinkUncertainError } from "./types";
import { deviceRegularRemaining,lockDeviceDownload,rememberDeviceDownloadIdentity } from "../../db/deviceDownloadQuotaStore";
import { createHash, randomUUID } from "node:crypto";
import { getPlaybackQualityPolicy } from "../../config/playbackQualityPolicy";
import { readStoredMusicSources } from "../../db/system/musicSourcesStore";
import {
  KG_LITE_QUALITY_VALUE_SET,
  MUSIC_QUALITY_CATALOG,
  type MusicQualityTier,
} from "../../config/musicQualityCatalog";
import { QQ_QUALITY_PRESET_MAP } from "./qq";
import { getAppDb } from "../../db/appDb";
import { readAppConfig } from "../../db/configStore";
import { readAppConfigWithDb } from "../../db/system/systemConfigStore";
import type { DbTransaction } from "../../db/core/types";
import { insertMusicDownloadPlan, issueMusicDownloadTask, readMusicDownloadPlan } from "../../db/musicDownloadPlanStore";
import {
  acquireDownloadQuotaInTx, exceedsDailyDownloadLimit, getBatchDownloadPolicyConfig, lockQuotaUser,
  type SongDownloadAcquireItemInput, type SongDownloadQuotaSnapshot,
} from "../../db/songDownloadStore";
import { resolveUserPermissions } from "../../db/userPermissionStore";
import { parseSongDownloadRequest, resolveSubject, queryCurrentSongDownloadQuota, type SongDownloadCaller } from "../songDownloadService";
import { getPublicAudioFile } from "../cloudMusic/cloudMusicPublicService";
import { objectValue, parseLinkRequest } from "./adapter";
import type { MusicLinkTrace } from "./trace";
import { probeMusicMediaWithPolicy } from "./mediaProbe";
import { extractMediaUrl, resolveMusicLink } from "./service";
import { fullMusicMediaUrl } from "./fullMedia";
import { LINK_SOURCES, MusicLinkError, type LinkSource } from "./types";

import { createFallbackSnapshot, resolveFallbackCandidates, type PreparedDownloadCandidate, type DownloadFallbackSnapshot } from "./downloadFallback/plan";
import { issueV3, sameV3Issue, normalizedV3Download, type IssuedDownloadV3 } from "./downloadFallback/protocol";

type Candidate = PreparedDownloadCandidate;
type PreparedItem = { item: SongDownloadAcquireItemInput; candidates: Candidate[]; fallback?: DownloadFallbackSnapshot; requestFingerprint?: string };
type Issued = Record<string,string|IssuedDownloadV3>;
type Manifest = Record<string, PreparedItem>;
const SAFE_ID = /^[A-Za-z0-9_-]{8,128}$/;

export class MusicDownloadQuotaError extends MusicLinkError {
  constructor(public readonly quota: SongDownloadQuotaSnapshot, public readonly reason?: "DAILY_DOWNLOAD_LIMIT_EXCEEDED") {
    super(409, reason ? "今日下载次数已达上限，请明日再试" : "下载配额不足");
  }
}

function readId(value: unknown): string {
  if (typeof value !== "string" || !SAFE_ID.test(value)) throw new MusicLinkError(400, "下载批次或任务标识无效");
  return value;
}

function planKey(caller: SongDownloadCaller, batchId: string, protocol: 2|3 = 2) {
  const device = caller.deviceIdentity;
  return createHash("sha256").update(JSON.stringify([device.kind, device.deviceId, ...(device.instanceId?[device.instanceId]:[]), caller.user?.id ?? "", batchId, ...(protocol===3?["v3"]:[])])).digest("hex");
}

function supports(source: string): source is LinkSource {
  return source !== "apple" && LINK_SOURCES.some(id => id === source);
}

const DYNAMIC_DOWNLOAD_QUALITY_SOURCES = new Set<LinkSource>(["kg", "kg-lite", "wy", "qq"]);

export function resolveRequestedDownloadTier(
  source: LinkSource,
  qualityKey: string,
  tiers: readonly MusicQualityTier[],
): MusicQualityTier {
  const matched = tiers.find(tier => tier.key === qualityKey);
  if (matched) return matched;
  if (!DYNAMIC_DOWNLOAD_QUALITY_SOURCES.has(source)) {
    throw new MusicLinkError(400, "当前音质不支持下载");
  }
  const colon = qualityKey.indexOf(":");
  if (colon <= 0 || colon >= qualityKey.length - 1) {
    throw new MusicLinkError(400, "当前音质不支持下载");
  }
  const prefix = qualityKey.slice(0, colon);
  const value = qualityKey.slice(colon + 1);
  if (source === "wy") {
    if (prefix !== "wy-br" && prefix !== "wy-level") throw new MusicLinkError(400, "当前音质不支持下载");
  } else if (prefix !== source) {
    throw new MusicLinkError(400, "当前音质不支持下载");
  }
  if (source === "qq" && !QQ_QUALITY_PRESET_MAP.has(value)) {
    throw new MusicLinkError(400, "当前音质不支持下载");
  }
  if (source === "kg-lite" && !KG_LITE_QUALITY_VALUE_SET.has(value)) {
    throw new MusicLinkError(400, "当前音质不支持下载");
  }
  const known = source === "qq"
    ? QQ_QUALITY_PRESET_MAP.get(value)
    : MUSIC_QUALITY_CATALOG[source].find(entry => entry.key === qualityKey);
  if (known && "downloadable" in known && !known.downloadable) {
    throw new MusicLinkError(400, "当前音质不支持下载");
  }
  return {
    key: qualityKey,
    value,
    label: value,
    rank: known?.rank ?? -1,
    downloadable: true,
  };
}

async function checkPermission(caller: SongDownloadCaller, tx?: DbTransaction) {
  const permission = await resolveUserPermissions(caller.user?.id ?? null, tx);
  if (!permission.downloadEnabled) throw new MusicLinkError(403, "当前账号暂无下载权限");
  return permission;
}

function maximumBatch(caller: SongDownloadCaller): number {
  if (!caller.user) return 1;
  const vip = caller.user.vip && (caller.user.vipExpiresAt ?? 0) > Date.now();
  const policy = getBatchDownloadPolicyConfig();
  if (!vip) return policy.standardMax;
  const maxLevel = Object.keys(policy.vipLevelMax).map(Number).filter(level => level <= caller.user!.vipLevel).sort((a,b) => b-a)[0];
  return policy.vipLevelMax[String(maxLevel)] ?? policy.vipLevelMax["1"] ?? 100;
}

export async function prepareMusicDownloads(caller: SongDownloadCaller, body: unknown, protocol:2|3=2) {
  const input = parseSongDownloadRequest({ ...caller, body });
  const supportsKgLite = objectValue(body).supportsKgLiteFallback === true;
  if (input.items.some(item => !supports(item.source))) throw new MusicLinkError(403, "批次包含不支持下载的音源");
  const permission = await checkPermission(caller);
  const maximum = maximumBatch(caller);
  if (input.items.length > maximum) throw new MusicLinkError(400, `单次最多下载 ${maximum} 首`);

  const { bootstrap } = await readAppConfig();
  const rawItems = objectValue(body).items as unknown[];
  const key = planKey(caller, readId(objectValue(body).clientBatchId), protocol);
  let existing = await readMusicDownloadPlan(key);
  const existingManifest = protocol===3 && existing ? JSON.parse(existing.manifest_json) as Manifest : undefined;
  const manifest: Manifest = Object.create(null) as Manifest;
  for (const [i, item] of input.items.entries()) {
    const source = item.source as LinkSource;
    const raw = objectValue(rawItems[i]);
    const taskId = readId(raw.taskId);
    if (manifest[taskId]) throw new MusicLinkError(400, "下载批次含重复任务");
    const requestFingerprint = protocol===3 ? createHash("sha256").update(JSON.stringify([item, objectValue(raw.extra)])).digest("hex") : undefined;
    if (!bootstrap.musicSources?.sources[source].capabilities.includes("download")) throw new MusicLinkError(403, "音源暂不支持下载");
    if (existingManifest) {
      const saved = Object.hasOwn(existingManifest,taskId) ? existingManifest[taskId] : undefined;
      if (!saved || saved.requestFingerprint !== requestFingerprint) throw new MusicLinkError(409,"批次任务已变化，请重新创建");
      manifest[taskId] = saved;
      continue;
    }
    const tiers = bootstrap.musicSources?.qualities[source].filter(tier => tier.downloadable) ?? [];
    const requested = resolveRequestedDownloadTier(source, item.qualityKey, tiers);
    const candidates = [requested, ...tiers.filter(tier => tier.key !== requested.key && requested.rank >= 0 && tier.rank >= 0 && tier.rank < requested.rank)
      .sort((a, b) => b.rank - a.rank)];
    manifest[taskId] = {
      item,
      ...(protocol===3?{requestFingerprint,fallback:permission.vipPrivileges.bypassDownloadFallback?undefined:createFallbackSnapshot(bootstrap,item,supportsKgLite)}:{}),
      candidates: candidates.map(tier => {
        const variant = source === "wy" ? tier.key.startsWith("wy-br:") ? "br" : "level" : "quality";
        return {
          key: tier.key,
          rank: tier.rank,
          request: parseLinkRequest(source, item.songId, tier.value, variant, {
            extra: raw.extra,
            durationMs: source === "kg-lite" && item.durationMs ? item.durationMs : undefined,
            realIp: source === "wy" ? (getPlaybackQualityPolicy().wyRealIp || undefined) : undefined,
          }),
        };
      }),
    };
  }

  const serialized = JSON.stringify(Object.fromEntries(Object.entries(manifest).sort(([a], [b]) => a.localeCompare(b))));
  if (existing && existing.manifest_json !== serialized) throw new MusicLinkError(409, "批次任务已变化，请重新创建");
  const quota = await queryCurrentSongDownloadQuota(caller);
  const enforceDeviceQuota = !permission.vipPrivileges.bypassDeviceQuota;
  const enforceDailyHardLimit = !permission.vipPrivileges.bypassDailyHardLimit;
  const remaining = Math.min(enforceDeviceQuota ? deviceRegularRemaining(quota.deviceQuota) : Infinity,...[quota.daily, quota.weekly, quota.monthly, quota.total].map(part => part.remaining ?? Infinity));
  const hardExceeded = enforceDailyHardLimit && exceedsDailyDownloadLimit(quota, input.items.length);
  const allowed = !hardExceeded && (remaining + quota.extraRemaining >= input.items.length);
  if (allowed && !existing) {
    await insertMusicDownloadPlan(key, serialized);
    existing = await readMusicDownloadPlan(key);
    if (!existing || existing.manifest_json !== serialized) throw new MusicLinkError(409, "批次任务已变化，请重新创建");
  }
  return {
    allowed, deduplicated: false, batchId: allowed ? input.clientBatchId : null,
    chargedCount: 0, regularChargedCount: 0, extraChargedCount: 0, requiredCount: input.items.length, quota,
    ...(hardExceeded ? { reason: "DAILY_DOWNLOAD_LIMIT_EXCEEDED" } : {}),
  };
}

function actualQuality(candidate: Candidate, task: PreparedItem, body: unknown, url: string): string | undefined {
  const data = objectValue(body).data;
  if (candidate.request.source !== "wy" || !Array.isArray(data)) return candidate.key;
  const item = data.map(objectValue).find(entry => typeof entry.url === "string" && entry.url.trim() === url);
  const levelKey = typeof item?.level === "string" ? `wy-level:${item.level.toLowerCase()}` : "";
  if (candidate.rank < 0) {
    return candidate.request.variant === "level" && levelKey && levelKey !== candidate.key ? undefined : candidate.key;
  }
  const reported = task.candidates.find(tier => tier.key === levelKey) ?? MUSIC_QUALITY_CATALOG.wy.find(tier => tier.key === levelKey);
  if (reported && reported.rank >= 0) {
    if (reported.rank > candidate.rank) return;
    return reported.rank === candidate.rank ? candidate.key : reported.key;
  }
  const br = Number(item?.br);
  if (!Number.isFinite(br) || br <= 0) return candidate.key;
  const rank = br <= 128_000 ? 0 : br <= 192_000 ? 1 : br <= 320_000 ? 2 : 3;
  if (rank > candidate.rank) return;
  if (rank < candidate.rank && rank <= 2) {
    if (candidate.request.variant === "br" && rank !== 1) return rank === 0 ? "wy-br:128000" : "wy-br:320000";
    return ["wy-level:standard", "wy-level:higher", "wy-level:exhigh"][rank];
  }
  return candidate.key;
}

export async function getPreparedDownloadLink(
  caller: SongDownloadCaller, source: LinkSource|null, body: unknown, isClosed = () => false, trace?: MusicLinkTrace, protocol:2|3=2, signal?:AbortSignal,
) {
  const input = objectValue(body);
  const taskId = readId(input.taskId);
  const key = planKey(caller, readId(input.clientBatchId), protocol);
  const permission = await checkPermission(caller);
  const saved = await readMusicDownloadPlan(key);
  if (!saved) throw new MusicLinkError(404, "下载批次不存在或身份已变化");
  const manifest = JSON.parse(saved.manifest_json) as Manifest;
  const task = Object.prototype.hasOwnProperty.call(manifest, taskId) ? manifest[taskId] : undefined;
  if (!task || (protocol===2 && task.item.source !== source)) throw new MusicLinkError(404, "下载任务不存在或音源不匹配");
  const originSource=task.item.source as LinkSource;
  const liveBootstrap=(await readAppConfig()).bootstrap;
  if(!liveBootstrap.musicSources?.sources[originSource].capabilities.includes("download"))throw new MusicLinkError(403,"音源暂不支持下载");
  if(trace)trace.row.source=originSource;
  trace?.song(task.item.songId,task.candidates[0]?.key??null);
  const quota=await queryCurrentSongDownloadQuota(caller);
  const enforceDailyHardLimit = !permission.vipPrivileges.bypassDailyHardLimit;
  const enforceDeviceQuota = !permission.vipPrivileges.bypassDeviceQuota;
  if(enforceDailyHardLimit && exceedsDailyDownloadLimit(quota,1)) throw new MusicDownloadQuotaError(quota,"DAILY_DOWNLOAD_LIMIT_EXCEEDED");
  const regularRemaining=Math.min(enforceDeviceQuota ? deviceRegularRemaining(quota.deviceQuota) : Infinity,...[quota.daily,quota.weekly,quota.monthly,quota.total].map(d=>d.remaining??Infinity));
  if(regularRemaining+quota.extraRemaining<1) throw new MusicDownloadQuotaError(quota);
  const savedIssued = JSON.parse(saved.issued_json) as Issued;
  const previous = Object.prototype.hasOwnProperty.call(savedIssued, taskId) ? savedIssued[taskId] : undefined;
  if(previous && ((protocol===2)!==(typeof previous==="string")))throw new MusicLinkError(409,"下载任务协议不匹配");
  const deadline = Date.now() + 45_000;
  const budget=AbortSignal.any([AbortSignal.timeout(45000),...(signal?[signal]:[])]);
  const fallback=protocol===3 ? task.fallback : undefined;
  async function* candidates(): AsyncGenerator<Candidate> {
    if(typeof previous==="string"){yield* task!.candidates.filter(candidate=>candidate.key===previous.split("/")[0]);return;}
    if(previous){yield previous.candidate;return;}
    if(!fallback){
      // 概念版取链在音源内部处理降档，续传只请求已发放档位。
      yield* originSource === "kg-lite" ? task!.candidates.slice(0, 1) : task!.candidates;
      return;
    }
    if(fallback.rule.mode==="failure"){
      yield* await resolveFallbackCandidates(liveBootstrap,task!.item,fallback,budget,"origin");
      if(!budget.aborted)yield* await resolveFallbackCandidates(liveBootstrap,task!.item,fallback,budget,"target");
      return;
    }
    yield* await resolveFallbackCandidates(liveBootstrap,task!.item,fallback,budget);
  }
  const issuanceId = randomUUID();
  const probeEnabled = (await readStoredMusicSources(getAppDb()))?.linkCache?.probeEnabled !== false;
  let lastError: unknown;
  let attempts=0;
  for await (const candidate of candidates()) {
    const source=candidate.request.source;
    if(protocol===3 && task.fallback && !previous && source!=="kg" && (attempts>=20 || deadline-Date.now()<8000))continue;
    if(protocol===3 && attempts>=28)break;
    if(!liveBootstrap.musicSources?.sources[source].capabilities.includes("download"))continue;
    if(protocol===3 && !DYNAMIC_DOWNLOAD_QUALITY_SOURCES.has(source) && !liveBootstrap.musicSources.qualities[source].some(t=>t.key===candidate.key && t.value===candidate.request.value && t.downloadable))continue;
    attempts++;
    if (isClosed() || signal?.aborted) throw new MusicLinkError(499, "下载取链请求已关闭");
    if (Date.now() >= deadline) throw new MusicLinkError(504, "下载取链超时");
    let finalizing=false;
    try {
      trace?.setStage("download_attempt"); trace?.effective(candidate.key); trace?.add("download_attempt",{quality:candidate.key,source:candidate.request.source,matchScore:candidate.matchScore??null});
      const liteDownload = source === "kg-lite";
      const request = liteDownload ? { ...candidate.request, allowFallback: previous === undefined && !fallback } : candidate.request;
      const result = await resolveMusicLink(request, "download", trace, caller.user ? { durationMs: task.item.durationMs } : undefined, deadline);
      if (result.status < 200 || result.status >= 300) continue;
      const extractedUrl = extractMediaUrl(source, result.body);
      const requireFullMedia = liteDownload || probeEnabled || Boolean(fallback);
      const url = requireFullMedia ? fullMusicMediaUrl(source, result.body, extractedUrl, task.item.durationMs) : extractedUrl;
      if (!url) { trace?.add("fallback",{reason:requireFullMedia?"no_full_audio":"no_media_url",quality:candidate.key}); continue; }
      if (probeEnabled && !result.probed && source !== "qq") {
        trace?.setStage("media_probe");
        const status = await probeMusicMediaWithPolicy(url,source,true,[],data=>trace?.add("media_probe",data));
        if (status !== "skipped" && (typeof status !== "number" || status < 200 || status >= 300)) continue;
      }
      const quality = liteDownload ? result.effectiveQuality
        : actualQuality(candidate, task, result.body, url) ?? (requireFullMedia ? undefined : candidate.key);
      if (!quality || (task.fallback && quality!==candidate.key)) continue;
      const issuedCandidate = liteDownload && !fallback ? task.candidates.find(tier => tier.key === quality && tier.rank <= candidate.rank) : candidate;
      if (!issuedCandidate) continue;
      const chosen=protocol===3?issueV3(issuedCandidate,quality,result.assetVersion):issuedCandidate.key+"/"+quality;
      if(previous && (typeof previous==="string" ? previous!==chosen : typeof chosen==="string" || !sameV3Issue(previous,chosen)))continue;
      if(isClosed() || signal?.aborted)throw new MusicLinkError(499,"下载取链请求已关闭");
      if(Date.now()>=deadline)throw new MusicLinkError(504,"下载取链超时");
      const normalized=typeof chosen==="string"?undefined:normalizedV3Download(task.item,chosen,url,result.body,task.fallback?.policyRevision,task.fallback?.mappingRevision);
      finalizing=true;
      trace?.setStage("quota");
      await getAppDb().transaction(async tx => {
        // 设备配额锁先于用户配额锁；最终事务重新读取当前有效 VIP/独立配置与累计用量。
        await lockDeviceDownload(tx,caller.deviceIdentity);
        // 先锁用户行，再进行一致性读，防止 MySQL RR 下读取到排队前的旧流水。
        if (caller.user) await lockQuotaUser(tx, "user", caller.user.id);
        await rememberDeviceDownloadIdentity(tx,caller.deviceIdentity);
        if (isClosed() || signal?.aborted) throw new MusicLinkError(499, "下载取链请求已关闭");
        if(Date.now()>=deadline)throw new MusicLinkError(504,"下载取链超时");
        const live = await readMusicDownloadPlan(key, tx);
        if (!live) throw new MusicLinkError(404, "下载批次已失效");
        await checkPermission(caller, tx);
        const currentMusic=(await readAppConfigWithDb(tx)).bootstrap.musicSources;
        const currentSources=currentMusic?.sources;
        if (!currentSources?.[originSource].capabilities.includes("download") || !currentSources?.[source].capabilities.includes("download")) {
          throw new MusicLinkError(403, "音源暂不支持下载");
        }
        if(protocol===3 && !DYNAMIC_DOWNLOAD_QUALITY_SOURCES.has(source) && !currentMusic?.qualities[source].some(t=>t.key===candidate.key && t.value===candidate.request.value && t.downloadable))throw new MusicLinkError(409,"下载音质配置已变化，请重新下载");
        if (source === "cloud") {
          const audio = await getPublicAudioFile(task.item.songId, tx);
          if (`${audio.id}:${audio.hash}` !== result.assetVersion) throw new MusicLinkError(409, "网盘音频已更新，请重试");
        }
        const issued = JSON.parse(live.issued_json) as Issued;
        if (Object.prototype.hasOwnProperty.call(issued, taskId)) {
          const locked=issued[taskId];
          if (typeof locked==="string" ? locked!==chosen : typeof chosen==="string" || !sameV3Issue(locked,chosen)) {
            throw new MusicLinkError(409,"任务已有其他音源或音质的授权，请重试");
          }
        }
        const charge = await acquireDownloadQuotaInTx(tx, {
          ...resolveSubject(caller.deviceIdentity, caller.user),
          clientBatchId: `link:${key}:${issuanceId}`,
          userId: caller.user?.id ?? null,
          deviceKind: caller.deviceIdentity.kind,
          deviceId: caller.deviceIdentity.deviceId,
          deviceFingerprint: caller.deviceIdentity.fingerprint,
          deviceInstallationId:caller.deviceIdentity.installationId,
          deviceInstanceId:caller.deviceIdentity.instanceId,
          deviceInstanceVersion:caller.deviceIdentity.instanceVersion,
          platform: caller.deviceIdentity.kind,
          clientIp: caller.clientIp.slice(0, 128),
          items: [{ ...task.item, qualityKey: protocol===3?task.item.qualityKey:quality }],
        }, Date.now());
        if (!charge.allowed) throw new MusicDownloadQuotaError(charge.quota, charge.reason);
        await issueMusicDownloadTask(tx, key, { ...issued, [taskId]: chosen });
      });
      trace?.effective(quality); trace?.add("quota",{status:"committed"});
      if(typeof chosen!=="string")trace?.add("download_result",{originSource,actualSource:source,actualQuality:quality,switched:source!==originSource,policyRevision:task.fallback?.policyRevision??null});
      return { ...result, quality, ...(normalized?{download:normalized}:{}) };
    } catch (error) {
      if (error instanceof RemoteMusicLinkUncertainError || finalizing || (error instanceof MusicLinkError && (error.status===499 || (!fallback && [400,401,403,409].includes(error.status))))) throw error;
      if (!(error instanceof MusicLinkError)) throw error;
      trace?.error(error); trace?.add("fallback",{quality:candidate.key,reason:"attempt_failed"});
      lastError = fallback && [400,401,403,409].includes(error.status) ? new MusicLinkError(502,"候选音源暂不可下载") : error;
    }
  }
  throw lastError ?? new MusicLinkError(502, "所选及可用的较低音质暂无完整音频");
}
