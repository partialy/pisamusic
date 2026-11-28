import { getCloudMusicPlayUrl } from "../cloudMusic/cloudMusicClient";
import type { PersistedDownloadTask } from "../database/downloadTypes";
import {
  canFallbackFromMusicService,
  getMusicServiceUrl,
  resolveMusicServiceBaseUrl,
} from "../music/musicServiceClient";
import { parseQualityKey } from "../music/quality";
import {
  getCachedBootstrapSync,
  getRuntimeEndpointsCached,
  requestSignedGateway,
} from "../system/systemClient";
import {
  getDownloadQualityCandidates,
  getDownloadQualityRank,
  normalizeQualityKeyForAccess,
} from "../../src/musicQuality/musicQualityPolicy";
import {
  getKuwoRouteConfig,
  isTrialMusicSource,
  sanitizeMusicServiceExtra,
  type OnlineMusicSource,
} from "../../src/musicQuality/musicSourceRuntime";
import {
  inferAudioExtension,
  normalizeSource,
  safeAudioExtension,
} from "./downloadAssets";
import { DownloadFailure } from "./downloadTransfer";

export type ResolvedDownloadUrl = {
  url: string;
  actualQualityKey: string;
  extension: string;
};

type DownloadFailureKind =
  | "ACCESS"
  | "AUTH"
  | "PAID"
  | "UNAVAILABLE"
  | "NETWORK"
  | "INVALID_URL"
  | "INVALID_SONG";

class DownloadResolutionError extends DownloadFailure {
  readonly kind: DownloadFailureKind;

  constructor(kind: DownloadFailureKind, message: string, recoverable = false) {
    super(message, recoverable);
    this.kind = kind;
  }
}

export async function resolveDownloadUrlForTask(
  task: PersistedDownloadTask,
  signal?: AbortSignal,
): Promise<ResolvedDownloadUrl> {
  const source = normalizeSource(task.source, { acceptedDownload: true });
  const bootstrap = getCachedBootstrapSync();
  const normalizedRequested = normalizeQualityKeyForAccess(
    source,
    task.qualityKey,
    "vip",
    bootstrap,
    true,
  );
  if (normalizedRequested !== task.qualityKey) {
    throw new DownloadFailure("音质权限已变化，请重新选择音质");
  }

  const candidates = getDownloadQualityCandidates(source, task.qualityKey, bootstrap);
  let lastFailure: DownloadResolutionError = new DownloadResolutionError(
    "UNAVAILABLE",
    "所选及可用较低音质均无资源",
    false,
  );

  for (const candidateKey of candidates) {
    if (signal?.aborted) throw signal.reason;
    try {
      return await resolveSingleCandidate(task, source, candidateKey, bootstrap, signal);
    } catch (error) {
      if (signal?.aborted) throw signal.reason;
      const mapped = toResolutionError(error);
      if (lastFailure.kind === "UNAVAILABLE" || mapped.kind !== "UNAVAILABLE") {
        lastFailure = mapped;
      }
    }
  }

  throw lastFailure;
}

async function resolveSingleCandidate(
  task: PersistedDownloadTask,
  source: OnlineMusicSource,
  qualityKey: string,
  bootstrap: ReturnType<typeof getCachedBootstrapSync>,
  signal?: AbortSignal,
): Promise<ResolvedDownloadUrl> {
  const parsed = parseQualityKey(qualityKey, bootstrap);
  if (!parsed) {
    throw new DownloadResolutionError("ACCESS", "无效下载音质");
  }
  if (source === "apple" || (parsed.kind === "ms" && parsed.quality === "preview")) {
    throw new DownloadResolutionError("ACCESS", "当前音质不支持下载");
  }

  let rawUrl = "";
  let actualQualityKey = qualityKey;
  let extension = "";

  if (source === "cloud") {
    const resource = await getCloudMusicPlayUrl(task.songId);
    rawUrl = typeof resource?.url === "string" ? resource.url.trim() : "";
    extension = safeAudioExtension(resource?.format)
      || inferAudioExtension(rawUrl, null, qualityKey, "cloud");
  } else if (parsed.kind === "kg") {
    const endpoints = await getRuntimeEndpointsCached();
    const res: any = await requestSignedGateway(
      buildUrl(endpoints.kgProxy, "/song/url", {
        hash: task.songId,
        quality: parsed.quality,
      }),
    );
    if (typeof res?.failProcess === "string" && res.failProcess.includes("buy")) {
      throw new DownloadResolutionError("PAID", "音乐源要求购买或授权");
    }
    rawUrl = firstString(res?.url) || firstString(res?.backupUrl);
    extension = safeAudioExtension(res?.extName)
      || (parsed.quality === "128" || parsed.quality === "320" ? "mp3" : "flac");
  } else if (parsed.kind === "wy-br" || parsed.kind === "wy-level") {
    const endpoints = await getRuntimeEndpointsCached();
    const endpoint = parsed.kind === "wy-level" ? "/song/url/v1" : "/song/url";
    const query = parsed.kind === "wy-level"
      ? { id: task.songId, level: parsed.level, realIP: "116.25.146.177" }
      : { id: task.songId, br: parsed.br, realIP: "116.25.146.177" };
    const res: any = await requestSignedGateway(buildUrl(endpoints.wyProxy, endpoint, query));
    const list: any[] = Array.isArray(res?.data) ? res.data : [];
    const item = list.find((entry) => typeof entry?.url === "string" && entry.url.trim());
    if (!item && (res?.code === 401 || res?.code === 403)) {
      throw new DownloadResolutionError("AUTH", "音乐源鉴权失败", true);
    }
    if (!item && list.some((entry) => entry?.code === -110 || entry?.code === 403)) {
      throw new DownloadResolutionError("PAID", "音乐源要求购买或授权");
    }
    rawUrl = typeof item?.url === "string" ? item.url.trim() : "";
    if (item) {
      actualQualityKey = resolveReportedWyKey(
        qualityKey,
        Number(item.br) || 0,
        typeof item.level === "string" ? item.level : undefined,
        bootstrap,
      );
    }
    const actualRank = getDownloadQualityRank(actualQualityKey, bootstrap);
    extension = safeAudioExtension(item?.type) || (actualRank >= 3 ? "flac" : "mp3");
  } else if (parsed.kind === "kw") {
    const resolvedKw = await resolveKwDownloadUrl(task.songId, qualityKey, parsed.quality, bootstrap);
    rawUrl = resolvedKw.url;
    actualQualityKey = resolvedKw.actualQualityKey;
    extension = actualQualityKey.endsWith(":lossless") ? "flac" : "mp3";
  } else if (parsed.kind === "ms" && isTrialMusicSource(source)) {
    rawUrl = await getMusicServiceUrl(source, task.songId, parsed.quality, {
      capability: "download",
      acceptedDownload: true,
      songExtra: sanitizeMusicServiceExtra(source, task.payload.musicServiceExtra),
    });
    extension = inferAudioExtension(rawUrl, null, qualityKey, source);
  } else {
    throw new DownloadResolutionError("UNAVAILABLE", "音质与歌曲来源不匹配");
  }

  if (signal?.aborted) throw signal.reason;
  if (!rawUrl || rawUrl === "error") {
    throw new DownloadResolutionError("UNAVAILABLE", "所选音质暂无可用资源");
  }
  if (rawUrl === "buy") {
    throw new DownloadResolutionError("PAID", "音乐源要求购买或授权");
  }

  let parsedUrl: URL;
  try {
    parsedUrl = new URL(rawUrl);
  } catch {
    throw new DownloadResolutionError("INVALID_URL", "音乐源返回无效下载地址");
  }
  if ((parsedUrl.protocol !== "http:" && parsedUrl.protocol !== "https:") || parsedUrl.username || parsedUrl.password) {
    throw new DownloadResolutionError("INVALID_URL", "音乐源返回无效下载地址");
  }

  return {
    url: rawUrl,
    actualQualityKey,
    extension: safeAudioExtension(extension) || inferAudioExtension(rawUrl, null, actualQualityKey, source),
  };
}

async function resolveKwDownloadUrl(
  songId: string,
  requestedKey: string,
  requestedQuality: string,
  bootstrap: ReturnType<typeof getCachedBootstrapSync>,
): Promise<{ url: string; actualQualityKey: string }> {
  const kuwo = getKuwoRouteConfig(bootstrap);
  const resolveLegacy = async () => {
    const endpoints = await getRuntimeEndpointsCached();
    const res: any = await requestSignedGateway(
      buildUrl(endpoints.kwProxy, "/song/url", {
        id: songId,
        quality: requestedQuality,
      }),
    );
    const url = typeof res?.url === "string" ? res.url.trim() : "";
    const actualQualityKey = resolveReportedKwKey(
      requestedKey,
      requestedQuality,
      typeof res?.quality === "string" ? res.quality : undefined,
      bootstrap,
    );
    return { url, actualQualityKey };
  };

  if (kuwo.playbackRoute === "legacy") {
    return resolveLegacy();
  }
  if (kuwo.playbackRoute === "music-service") {
    const url = await getMusicServiceUrl("kw", songId, requestedQuality, {
      capability: "download",
      acceptedDownload: true,
    });
    return { url, actualQualityKey: requestedKey };
  }
  if (!resolveMusicServiceBaseUrl("kw", "download", true)) {
    return resolveLegacy();
  }
  try {
    const url = await getMusicServiceUrl("kw", songId, requestedQuality, {
      capability: "download",
      acceptedDownload: true,
    });
    return { url, actualQualityKey: requestedKey };
  } catch (error) {
    if (canFallbackFromMusicService(error)) {
      return resolveLegacy();
    }
    throw error;
  }
}

function resolveReportedWyKey(
  requestedKey: string,
  bitrate: number,
  level: string | undefined,
  bootstrap: ReturnType<typeof getCachedBootstrapSync>,
): string {
  const requestedRank = getDownloadQualityRank(requestedKey, bootstrap);
  if (requestedRank < 0) {
    if (requestedKey.startsWith("wy-level:") && level?.trim()) {
      const requestedLevel = requestedKey.slice("wy-level:".length);
      if (level.trim().toLowerCase() !== requestedLevel.toLowerCase()) {
        throw new DownloadResolutionError("UNAVAILABLE", "返回音质与请求音质不一致");
      }
    }
    return requestedKey;
  }

  if (level?.trim()) {
    const reportedLevelKey = `wy-level:${level.trim().toLowerCase()}`;
    const reportedRank = getDownloadQualityRank(reportedLevelKey, bootstrap);
    if (reportedRank >= 0) {
      if (reportedRank > requestedRank) {
        throw new DownloadResolutionError("UNAVAILABLE", "音乐源返回音质超出请求档位");
      }
      return reportedRank === requestedRank ? requestedKey : reportedLevelKey;
    }
  }

  if (bitrate <= 0) return requestedKey;
  const brRank = bitrate <= 128_000 ? 0 : bitrate <= 192_000 ? 1 : bitrate <= 320_000 ? 2 : 3;
  if (brRank > requestedRank) {
    throw new DownloadResolutionError("UNAVAILABLE", "音乐源返回码率超出请求档位");
  }
  if (brRank >= 3 || brRank === requestedRank) return requestedKey;
  if (requestedKey.startsWith("wy-br:") && brRank !== 1) {
    return brRank === 0 ? "wy-br:128000" : "wy-br:320000";
  }
  const levels = ["standard", "higher", "exhigh"] as const;
  return `wy-level:${levels[brRank as 0 | 1 | 2]}`;
}

function resolveReportedKwKey(
  requestedKey: string,
  requestedQuality: string,
  reportedQuality: string | undefined,
  bootstrap: ReturnType<typeof getCachedBootstrapSync>,
): string {
  const normalized = reportedQuality?.trim().toLowerCase();
  if (!normalized) return requestedKey;
  const requestedRank = getDownloadQualityRank(requestedKey, bootstrap);
  if (requestedRank < 0) {
    if (normalized !== requestedQuality.toLowerCase()) {
      throw new DownloadResolutionError("UNAVAILABLE", "返回音质与请求音质不一致");
    }
    return requestedKey;
  }
  const reportedKey = `kw:${normalized}`;
  const reportedRank = getDownloadQualityRank(reportedKey, bootstrap);
  if (reportedRank > requestedRank) {
    throw new DownloadResolutionError("UNAVAILABLE", "音乐源返回音质超出请求档位");
  }
  return reportedRank >= 0 && reportedRank <= requestedRank ? reportedKey : requestedKey;
}

function toResolutionError(error: unknown): DownloadResolutionError {
  if (error instanceof DownloadResolutionError) return error;
  const err = error as { status?: number; code?: string; message?: string; cause?: { code?: string } } | null;
  if (err?.status === 401 || err?.status === 403) {
    return new DownloadResolutionError("AUTH", "音乐源鉴权失败", true);
  }
  if ((typeof err?.status === "number" && err.status >= 500) || /^(ECONNRESET|ECONNABORTED|ETIMEDOUT|EAI_AGAIN|ENOTFOUND|UND_ERR_)/i.test(err?.code || err?.cause?.code || "")) {
    return new DownloadResolutionError("NETWORK", "取链网络请求失败", true);
  }
  if (error instanceof DownloadFailure) {
    return new DownloadResolutionError("UNAVAILABLE", error.message, error.recoverable);
  }
  return new DownloadResolutionError(
    "UNAVAILABLE",
    error instanceof Error && error.message ? error.message : "所选及可用较低音质均无资源",
    false,
  );
}

function buildUrl(baseUrl: string, path: string, params: Record<string, string | number | undefined>) {
  const normalizedBase = baseUrl.endsWith("/") ? baseUrl : `${baseUrl}/`;
  const url = new URL(path.replace(/^\/+/, ""), normalizedBase);
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined) url.searchParams.set(key, String(value));
  });
  return url.toString();
}

function firstString(values: unknown) {
  if (!Array.isArray(values)) return "";
  const value = values.find((item) => typeof item === "string" && item.trim().length > 0);
  return typeof value === "string" ? value.trim() : "";
}
