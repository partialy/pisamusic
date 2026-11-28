import {
  getCachedBootstrapSync,
  getStartupServiceState,
  requestSignedGateway,
} from "../system/systemClient";
import {
  canMusicSource,
  getKuwoRouteConfig,
  getMusicServiceBaseUrl,
  sanitizeMusicServiceExtra,
  type MusicCapability,
  type MusicServiceSource,
} from "../../src/musicQuality/musicSourceRuntime";

const MUSIC_SERVICE_WIRE_SOURCES: Record<MusicServiceSource, string> = {
  kw: "kuwo",
  qq: "qq",
  soda: "soda",
  migu: "migu",
  qianqian: "qianqian",
  fivesing: "fivesing",
  bilibili: "bilibili",
  apple: "apple",
};

const FIVESING_SONG_ID = /^([1-9][0-9]*)\|([a-z]+)$/;
const BILIBILI_SONG_ID = /^(BV[a-zA-Z0-9]{10})\|([1-9][0-9]*)$/;
const FIVESING_COVER_CONCURRENCY = 3;
const FIVESING_COVER_TIMEOUT_MS = 3500;

type MusicServiceSong = {
  id?: string | null;
  source?: string | null;
  name?: string | null;
  artist?: string | null;
  album?: string | null;
  cover?: string | null;
  duration?: number | null;
  extra?: Record<string, string | undefined> | null;
  album_id?: string | null;
};

type MusicServiceResponse<T> = {
  code?: number | null;
  success?: boolean | null;
  data?: T | null;
  msg?: string | null;
};

export type CanonicalMusicServiceTrack = {
  id: string;
  source: MusicServiceSource;
  urlParam: string;
  name: string;
  singer: string;
  album: string;
  cover: string;
  duration: number;
  durationMs: number;
  playable: true;
  showKuwoMusicServiceLabel?: boolean;
  musicServiceExtra?: Record<string, string>;
};

export function fivesingSongFields(id: string): Record<string, string> | null {
  const match = FIVESING_SONG_ID.exec(id.trim());
  if (!match) return null;
  return { songid: match[1], songtype: match[2] };
}

export function bilibiliSongFields(id: string): Record<string, string> | null {
  const match = BILIBILI_SONG_ID.exec(id.trim());
  if (!match) return null;
  return { bvid: match[1], cid: match[2] };
}

export function resolveMusicServiceBaseUrl(
  source: MusicServiceSource,
  capability: MusicCapability,
  acceptedDownload = false,
): string | null {
  const localMode = Boolean(getStartupServiceState().localMode);
  const bootstrap = getCachedBootstrapSync();
  const queuedDownload = acceptedDownload && capability === "download";
  if (localMode || (!queuedDownload && !canMusicSource(source, capability, bootstrap, localMode))) {
    return null;
  }
  if (source === "kw") {
    const kuwo = getKuwoRouteConfig(bootstrap);
    if (capability === "search" && !kuwo.musicServiceSearch) return null;
    if (capability !== "search" && kuwo.playbackRoute === "legacy") return null;
  }
  return getMusicServiceBaseUrl(source, bootstrap);
}

export function canFallbackFromMusicService(error: unknown): boolean {
  if (!error || typeof error !== "object") return false;
  const err = error as { status?: number; code?: string; message?: string; cause?: { code?: string } };
  if (typeof err.status === "number" && err.status >= 500 && err.status <= 599) {
    return true;
  }
  const code = err.code || err.cause?.code || "";
  if (/^(ECONNRESET|ECONNABORTED|ETIMEDOUT|EAI_AGAIN|ENOTFOUND|UND_ERR_)/i.test(code)) {
    return true;
  }
  return error instanceof TypeError || /fetch failed|network/i.test(err.message || "");
}

export async function searchMusicService(
  source: MusicServiceSource,
  keywords: string,
  page = 1,
  limit = 20,
): Promise<CanonicalMusicServiceTrack[]> {
  const trimmedKeyword = keywords.trim();
  if (!trimmedKeyword) return [];
  const baseUrl = resolveMusicServiceBaseUrl(source, "search");
  if (!baseUrl) {
    throw new Error("当前音源搜索未启用");
  }

  const searchUrl = buildServiceUrl(baseUrl, "api/v1/lib/song/search", {
    platform: source,
    keyword: trimmedKeyword,
    page,
    limit,
  });
  const response = await requestSignedGateway<MusicServiceResponse<MusicServiceSong[]>>(searchUrl);
  const songs = unwrapMusicServiceData(response) ?? [];
  const mapped: Array<{
    track: CanonicalMusicServiceTrack;
    fivesingFields?: Record<string, string>;
  }> = [];

  for (const item of songs) {
    const row = toCanonicalTrack(source, item);
    if (row) mapped.push(row);
  }
  if (songs.length > 0 && mapped.length === 0) {
    throw new Error("music-service 歌曲数据格式无效");
  }

  if (source === "fivesing") {
    await resolveFivesingCovers(baseUrl, mapped);
  }
  return mapped.map((entry) => entry.track);
}

export async function getMusicServiceUrl(
  source: MusicServiceSource,
  songId: string,
  quality?: string | null,
  options: {
    capability?: MusicCapability;
    acceptedDownload?: boolean;
    songExtra?: Record<string, string>;
  } = {},
): Promise<string> {
  const trimmedId = songId.trim();
  if (!trimmedId) {
    throw new Error("歌曲 ID 不能为空");
  }
  const capability = options.capability ?? "play";
  const baseUrl = resolveMusicServiceBaseUrl(source, capability, Boolean(options.acceptedDownload));
  if (!baseUrl) {
    throw new Error("当前音源服务未启用");
  }

  const wireSource = MUSIC_SERVICE_WIRE_SOURCES[source];
  const extra = buildUrlRequestExtra(source, trimmedId, options.songExtra);
  const requestedQuality = quality?.trim() || undefined;
  const mappedQuality = source === "kw" && requestedQuality === "exhigh" ? "high" : requestedQuality;
  const endpoint = mappedQuality ? "api/v1/lib/song/url/quality" : "api/v1/lib/song/url";

  const response = await requestSignedGateway<MusicServiceResponse<string>>(
    buildServiceUrl(baseUrl, endpoint),
    {
      method: "POST",
      body: {
        platform: source,
        song: {
          id: trimmedId,
          source: wireSource,
          ...(extra ? { extra } : {}),
        },
        ...(mappedQuality ? { quality: mappedQuality } : {}),
      },
    },
  );

  const rawUrl = unwrapMusicServiceData(response);
  if (typeof rawUrl !== "string" || !rawUrl.trim()) {
    throw new Error("music-service 未返回有效播放地址");
  }
  let parsed: URL;
  try {
    parsed = new URL(rawUrl.trim());
  } catch {
    throw new Error("music-service 未返回有效播放地址");
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
    throw new Error("music-service 未返回有效播放地址");
  }
  if (source === "soda" && parsed.hash.startsWith("#auth=")) {
    throw new Error("汽水该档位未返回可直接播放的音频");
  }
  return parsed.toString();
}

function buildUrlRequestExtra(
  source: MusicServiceSource,
  songId: string,
  songExtra?: Record<string, string>,
): Record<string, string> | undefined {
  switch (source) {
    case "qq":
      return { songmid: songId };
    case "soda":
      return { track_id: songId };
    case "migu":
      return sanitizeMusicServiceExtra("migu", songExtra);
    case "qianqian":
      return { tsid: songId };
    case "fivesing": {
      const fields = fivesingSongFields(songId);
      if (!fields) throw new Error("5sing 歌曲标识无效");
      return fields;
    }
    case "bilibili": {
      const fields = bilibiliSongFields(songId);
      if (!fields) throw new Error("B站歌曲标识无效");
      return fields;
    }
    case "kw":
    case "apple":
      return undefined;
  }
}

function toCanonicalTrack(
  source: MusicServiceSource,
  item: MusicServiceSong,
): { track: CanonicalMusicServiceTrack; fivesingFields?: Record<string, string> } | null {
  const wireSource = MUSIC_SERVICE_WIRE_SOURCES[source];
  const name = typeof item.name === "string" ? item.name.trim() : "";
  if (item.source !== wireSource || !name) return null;

  const extra = item.extra ?? undefined;
  let sourceId: string | undefined;
  switch (source) {
    case "kw":
      sourceId = extra?.rid;
      break;
    case "qq":
      sourceId = extra?.songmid;
      break;
    case "soda":
      sourceId = extra?.track_id;
      break;
    case "qianqian":
      sourceId = extra?.tsid;
      break;
    case "migu":
    case "fivesing":
    case "bilibili":
    case "apple":
      sourceId = item.id ?? undefined;
      break;
  }

  const trimmedSourceId = typeof sourceId === "string" ? sourceId.trim() : "";
  const trimmedFallbackId = typeof item.id === "string" ? item.id.trim() : "";
  const playId = (trimmedSourceId && trimmedSourceId !== "0" ? trimmedSourceId : "")
    || (trimmedFallbackId && trimmedFallbackId !== "0" && (source !== "qq" || !/^\d+$/.test(trimmedFallbackId))
      ? trimmedFallbackId
      : "");
  if (!playId) return null;

  if (source === "bilibili" && !bilibiliSongFields(playId)) return null;
  let fivesingFields: Record<string, string> | undefined;
  if (source === "fivesing") {
    const parsed = fivesingSongFields(playId);
    if (!parsed) return null;
    fivesingFields = parsed;
  }

  let miguExtra: Record<string, string> | undefined;
  if (source === "migu") {
    const merged: Record<string, unknown> = { ...(extra ?? {}) };
    const albumId = typeof item.album_id === "string" ? item.album_id.trim() : "";
    if (albumId && !merged.album_id) {
      merged.album_id = albumId;
    }
    miguExtra = sanitizeMusicServiceExtra("migu", merged);
  }

  const durationSec = typeof item.duration === "number" && Number.isFinite(item.duration) && item.duration > 0
    ? item.duration
    : 0;
  const durationMs = durationSec > 0 ? Math.round(durationSec * 1000) : 0;

  return {
    track: {
      id: playId,
      source,
      urlParam: playId,
      name,
      singer: typeof item.artist === "string" ? item.artist.trim() : "",
      album: typeof item.album === "string" ? item.album.trim() : "",
      cover: normalizeRemoteCover(item.cover),
      duration: durationMs,
      durationMs,
      playable: true,
      ...(source === "kw" ? { showKuwoMusicServiceLabel: true } : {}),
      ...(miguExtra ? { musicServiceExtra: miguExtra } : {}),
    },
    ...(fivesingFields ? { fivesingFields } : {}),
  };
}

async function resolveFivesingCovers(
  baseUrl: string,
  entries: Array<{ track: CanonicalMusicServiceTrack; fivesingFields?: Record<string, string> }>,
) {
  const targets = entries.filter((entry) => !entry.track.cover && entry.fivesingFields);
  if (!targets.length) return;

  const deadline = Date.now() + FIVESING_COVER_TIMEOUT_MS;
  let cursor = 0;

  async function worker() {
    while (cursor < targets.length && Date.now() < deadline) {
      const entry = targets[cursor++];
      const fields = entry?.fivesingFields;
      if (!entry || !fields) continue;
      const link = `https://5sing.kugou.com/${fields.songtype}/${fields.songid}.html`;
      try {
        const parseUrl = buildServiceUrl(baseUrl, "api/v1/lib/song/parse", {
          platform: "fivesing",
          link,
        });
        const response = await requestSignedGateway<MusicServiceResponse<MusicServiceSong>>(parseUrl);
        if (response?.code !== 0 || response.success !== true || !response.data) continue;
        const detail = response.data;
        if (detail.source === "fivesing" && detail.id === entry.track.id) {
          const cover = normalizeRemoteCover(detail.cover);
          if (cover) entry.track.cover = cover;
        }
      } catch {
        // 封面补充失败不影响主搜索结果
      }
    }
  }

  const workers = Array.from(
    { length: Math.min(FIVESING_COVER_CONCURRENCY, targets.length) },
    () => worker(),
  );
  await Promise.race([
    Promise.all(workers),
    new Promise<void>((resolve) => setTimeout(resolve, FIVESING_COVER_TIMEOUT_MS)),
  ]);
}

function normalizeRemoteCover(raw: string | null | undefined): string {
  const trimmed = typeof raw === "string" ? raw.trim() : "";
  if (!trimmed) return "";
  return trimmed.startsWith("//") ? `https:${trimmed}` : trimmed;
}

function unwrapMusicServiceData<T>(response: MusicServiceResponse<T> | null | undefined): T | null {
  if (!response || response.code !== 0 || response.success !== true) {
    throw new Error(`music-service 请求失败（${response?.code ?? "响应格式无效"}）`);
  }
  return response.data ?? null;
}

function buildServiceUrl(
  baseUrl: string,
  path: string,
  params?: Record<string, string | number | undefined>,
) {
  const normalizedBase = baseUrl.endsWith("/") ? baseUrl : `${baseUrl}/`;
  const url = new URL(path.replace(/^\/+/, ""), normalizedBase);
  if (params) {
    Object.entries(params).forEach(([key, value]) => {
      if (value !== undefined) url.searchParams.set(key, String(value));
    });
  }
  return url.toString();
}
