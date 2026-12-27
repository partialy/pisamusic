import { recordDiagnostic } from "../clientLogs/capture";
import { getUserCookie } from "../cookie/cookieService";
import { requestSignedGatewayWithCookie } from "../cookie/cookieRequest";
import { readQqMusicSession } from "../cookie/qqWebLogin";
import { qqPythonCredential } from "../cookie/qqWebLoginPolicy";
import { publicRequestCache } from "../requestCache/cacheManager";
import {
  getRuntimeEndpointsCached,
  requestSignedGateway,
} from "../system/systemClient";
import { resolveMusicServiceBaseUrl } from "./musicServiceClient";
import { sanitizeMusicServiceExtra } from "../../src/musicQuality/musicSourceRuntime";
import { artistKey, createArtistRef, type ArtistRef } from "../../src/types/artist";
import type {
  KgConceptSceneDto,
  KgFmCatalogDto,
  KgFmStationDto,
  KgSceneTone,
  KgStationSongsPageDto,
  QqSimilarBundleDto,
  WyDailyStyleDimDto,
  WyFmMoodKey,
  WyFmSceneKey,
} from "../../src/types/fm";
import type { Song } from "../../src/types/song";

type JsonRecord = Record<string, unknown>;

export const FM_CATALOG_CACHE_TTL_MS = 24 * 60 * 60 * 1000;
export const FM_REQUEST_FAILED_MESSAGE = "请求失败，请登录对应三方账号。";
export const FM_DAILY_STYLE_MISMATCH_MESSAGE = "每日风格尚未生效，请重试。";

export const DEFAULT_KG_SCENES: KgConceptSceneDto[] = [
  { sceneId: "red_heart_radio", name: "红心", tagId: -1, freqMHz: 88.8, tone: "rose" },
  { sceneId: "niche_radio", name: "小众", tagId: -2, freqMHz: 91.2, tone: "violet" },
  { sceneId: "hot", name: "热门", tagId: 88104, freqMHz: 93.6, tone: "amber" },
  { sceneId: "focus", name: "专注", tagId: 112807, freqMHz: 96.4, tone: "sky" },
  { sceneId: "sport", name: "运动", tagId: 112815, freqMHz: 98.9, tone: "emerald" },
  { sceneId: "sleep", name: "睡前", tagId: 112806, freqMHz: 101.1, tone: "indigo" },
  { sceneId: "travel", name: "出行", tagId: 112816, freqMHz: 103.5, tone: "cyan" },
  { sceneId: "home", name: "宅家", tagId: 112817, freqMHz: 105.7, tone: "orange" },
  { sceneId: "party", name: "欢聚", tagId: 112818, freqMHz: 107.6, tone: "pink" },
];

const SCENE_TONES: KgSceneTone[] = [
  "rose",
  "violet",
  "amber",
  "sky",
  "emerald",
  "indigo",
  "cyan",
  "orange",
  "pink",
];

const SCENE_TONE_BY_ID: Record<string, { tone: KgSceneTone; freqMHz: number; shortName?: string }> = {
  red_heart_radio: { tone: "rose", freqMHz: 88.8, shortName: "红心" },
  niche_radio: { tone: "violet", freqMHz: 91.2, shortName: "小众" },
  hot: { tone: "amber", freqMHz: 93.6 },
  focus: { tone: "sky", freqMHz: 96.4 },
  sport: { tone: "emerald", freqMHz: 98.9 },
  sleep: { tone: "indigo", freqMHz: 101.1 },
  travel: { tone: "cyan", freqMHz: 103.5 },
  home: { tone: "orange", freqMHz: 105.7 },
  party: { tone: "pink", freqMHz: 107.6 },
};

export interface FmGatewayTransport {
  getKgBaseUrl: () => Promise<string>;
  getWyBaseUrl: () => Promise<string>;
  getQqBaseUrl: () => Promise<string>;
  requestKg: <T>(url: string) => Promise<T>;
  requestWy: <T>(url: string) => Promise<T>;
  requestQq: <T>(url: string) => Promise<T>;
  hasWyCookie?: () => boolean;
  now: () => number;
  loadCatalogCache?: <T>(
    namespace: string,
    params: readonly unknown[],
    valid: (value: T) => boolean,
    loader: () => Promise<T>,
    forceRefresh?: boolean,
  ) => Promise<T>;
}

function asRecord(value: unknown): JsonRecord {
  return value && typeof value === "object" && !Array.isArray(value)
    ? (value as JsonRecord)
    : {};
}

function asArray(value: unknown): unknown[] {
  return Array.isArray(value) ? value : [];
}

function asText(value: unknown): string {
  if (typeof value === "string") return value.trim();
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  return "";
}

function asNumber(value: unknown, fallback = 0): number {
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string" && value.trim()) {
    const parsed = Number(value.trim());
    if (Number.isFinite(parsed)) return parsed;
  }
  return fallback;
}

export function normalizeKgCoverUrl(raw: unknown, size = 400): string {
  const value = asText(raw);
  if (!value) return "";
  return value
    .replace(/\{size\}/gi, String(size))
    .replace(/^\/\//, "https://")
    .replace(/^http:\/\//i, "https://");
}

function normalizeHttpUrl(raw: unknown): string {
  const value = asText(raw);
  if (!value) return "";
  return value.replace(/^\/\//, "https://").replace(/^http:\/\//i, "https://");
}

function buildUrl(
  baseUrl: string,
  path: string,
  params: Record<string, string | number | undefined> = {},
): string {
  const normalizedBase = baseUrl.endsWith("/") ? baseUrl : `${baseUrl}/`;
  const url = new URL(path.replace(/^\//, ""), normalizedBase);
  for (const [key, val] of Object.entries(params)) {
    if (val !== undefined && val !== "") {
      url.searchParams.set(key, String(val));
    }
  }
  return url.toString();
}

function splitKgCombinedName(combined: string): { singer: string; name: string } {
  const trimmed = combined.trim();
  const idx = trimmed.indexOf(" - ");
  if (idx > 0) {
    return {
      singer: trimmed.slice(0, idx).trim(),
      name: trimmed.slice(idx + 3).trim() || trimmed,
    };
  }
  return { singer: "", name: trimmed };
}

function parseKgArtists(rawAuthors: unknown): ArtistRef[] {
  const result: ArtistRef[] = [];
  const seen = new Set<string>();
  for (const item of asArray(rawAuthors)) {
    const rec = asRecord(item);
    const base = asRecord(rec.base);
    const id = asText(base.author_id || rec.author_id);
    const name = asText(base.author_name || rec.author_name);
    const ref = createArtistRef("kg", id, name);
    if (ref && !seen.has(artistKey(ref.source, ref.id))) {
      seen.add(artistKey(ref.source, ref.id));
      result.push(ref);
    }
  }
  return result;
}

function mapKgSceneOrPersonalSong(raw: unknown): Song | null {
  const item = asRecord(raw);
  const audioInfo = asRecord(item.audio_info);
  const albumInfo = asRecord(item.album_info);
  const transParam = asRecord(audioInfo.trans_param || item.trans_param);

  const hash = asText(
    item.hash || audioInfo.hash || audioInfo.hash_128 || audioInfo.hash_320 || item.hash_320,
  ).toUpperCase();
  if (!hash) return null;

  const mixSongId = asText(
    item.album_audio_id || item.mixsongid || item.songid || asRecord(asArray(item.relate_goods)[0]).id,
  );

  let name = asText(item.ori_audio_name || item.songname);
  let singer = asText(item.author_name);
  if (!name) {
    const split = splitKgCombinedName(asText(item.filename || item.name));
    name = split.name;
    if (!singer) singer = split.singer;
  }
  if (!name) return null;

  const artists = parseKgArtists(item.authors);
  if (!singer && artists.length) {
    singer = artists.map((a) => a.name).join(" / ");
  }

  const cover = normalizeKgCoverUrl(
    item.cover || item.sizable_cover || albumInfo.sizable_cover || transParam.union_cover,
    400,
  );
  const rawDurationMs = asNumber(audioInfo.timelength || item.timelength || item.time, 0);
  const durationSec = asNumber(item.time_length, 0);
  const duration = rawDurationMs > 0 ? rawDurationMs : durationSec > 0 ? durationSec * 1000 : 0;

  return {
    id: hash,
    urlParam: hash,
    name,
    singer: singer || "未知歌手",
    album: asText(albumInfo.album_name || item.album_name),
    cover,
    duration,
    durationMs: duration,
    source: "kg",
    playable: true,
    ...(mixSongId ? { kgMixSongId: mixSongId } : {}),
    ...(artists.length ? { artists } : {}),
  };
}

export function mergeKgFmSongsWithKrmDetails(
  rawSongs: unknown[],
  rawKrmDetails: unknown[],
): Song[] {
  const detailByAlbumAudioId = new Map<string, JsonRecord>();
  for (const item of rawKrmDetails) {
    const rec = asRecord(item);
    const base = asRecord(rec.base);
    const key = asText(base.album_audio_id);
    if (key) {
      detailByAlbumAudioId.set(key, rec);
    }
  }

  const results: Song[] = [];
  for (const rawSong of rawSongs) {
    const item = asRecord(rawSong);
    const albumAudioId = asText(item.album_audio_id);
    const krm = albumAudioId ? detailByAlbumAudioId.get(albumAudioId) : undefined;
    const krmBase = asRecord(krm?.base);
    const krmAlbum = asRecord(krm?.album_info);
    const krmAudio = asRecord(krm?.audio_info);
    const transParam = asRecord(item.trans_param);

    const hash = asText(
      item.hash || krmAudio.hash || item["320hash"] || krmAudio.hash_320,
    ).toUpperCase();
    if (!hash) continue;

    const split = splitKgCombinedName(asText(item.name));
    const artists = parseKgArtists(krm?.authors);
    const name = asText(krmBase.songname) || split.name;
    if (!name) continue;

    const singer =
      asText(krmBase.author_name) ||
      (artists.length ? artists.map((a) => a.name).join(" / ") : "") ||
      split.singer ||
      "未知歌手";

    const album = asText(krmBase.album_name || krmAlbum.album_name);
    const cover = normalizeKgCoverUrl(
      krmAlbum.sizable_cover || transParam.union_cover,
      400,
    );
    const duration = asNumber(krmAudio.timelength || item.time || item["320time"], 0);

    results.push({
      id: hash,
      urlParam: hash,
      name,
      singer,
      album,
      cover,
      duration,
      durationMs: duration,
      source: "kg",
      playable: true,
      ...(albumAudioId ? { kgMixSongId: albumAudioId } : {}),
      ...(artists.length ? { artists } : {}),
    });
  }
  return results;
}

export function mapWyFmSong(raw: unknown): Song | null {
  const item = asRecord(raw);
  const id = asText(item.id);
  const name = asText(item.name);
  if (!id || !name) return null;

  const rawArtists = asArray(item.artists).length ? asArray(item.artists) : asArray(item.ar);
  const artists: ArtistRef[] = [];
  const seen = new Set<string>();
  const singerNames: string[] = [];
  for (const a of rawArtists) {
    const rec = asRecord(a);
    const aName = asText(rec.name);
    if (aName) singerNames.push(aName);
    const ref = createArtistRef("wy", asText(rec.id), aName);
    if (ref && !seen.has(artistKey(ref.source, ref.id))) {
      seen.add(artistKey(ref.source, ref.id));
      artists.push(ref);
    }
  }

  const albumObj = asRecord(item.album || item.al);
  const duration = asNumber(item.duration || item.dt, 0);

  return {
    id,
    urlParam: id,
    name,
    singer: singerNames.join(" / ") || "未知歌手",
    album: asText(albumObj.name),
    cover: normalizeHttpUrl(albumObj.picUrl || albumObj.blurPicUrl),
    duration,
    durationMs: duration,
    source: "wy",
    playable: true,
    ...(artists.length ? { artists } : {}),
  };
}

function sanitizeQqReasonOrTag(raw: string): string {
  return raw
    .replace(/QQ音乐/gi, "")
    .replace(/酷狗音乐|网易云音乐|酷我音乐/gi, "")
    .trim();
}

export function mapQqFmSong(raw: unknown): Song | null {
  const item = asRecord(raw);
  const album = asRecord(item.album);
  const file = asRecord(item.file);
  const id = asText(item.mid);
  const name = asText(item.name || item.title);
  if (!id || !name) return null;

  const numericId = asText(item.id);
  const albumMid = asText(album.mid);
  const albumPmid = asText(album.pmid);
  const singerRows = asArray(item.singer);

  const artists: ArtistRef[] = [];
  const seen = new Set<string>();
  const singerNames: string[] = [];
  let firstSingerMid = "";

  for (const s of singerRows) {
    const rec = asRecord(s);
    const sMid = asText(rec.mid);
    const sName = asText(rec.name || rec.title);
    if (!firstSingerMid && sMid) firstSingerMid = sMid;
    if (sName) singerNames.push(sName);
    const ref = createArtistRef("qq", sMid, sName);
    if (ref && !seen.has(artistKey(ref.source, ref.id))) {
      seen.add(artistKey(ref.source, ref.id));
      artists.push(ref);
    }
  }

  let cover = "";
  if (albumMid) {
    cover = `https://y.gtimg.cn/music/photo_new/T002R300x300M000${albumMid}.jpg`;
  } else if (albumPmid) {
    cover = `https://y.gtimg.cn/music/photo_new/T002R300x300M000${albumPmid}.jpg`;
  } else if (firstSingerMid) {
    cover = `https://y.gtimg.cn/music/photo_new/T001R300x300M000${firstSingerMid}.jpg`;
  }

  const extra = sanitizeMusicServiceExtra("qq", {
    songmid: id,
    song_id: /^\d+$/.test(numericId) ? numericId : undefined,
    media_mid: asText(file.media_mid) || id,
    song_type: item.type,
    album_mid: albumMid || undefined,
  });

  const intervalSec = asNumber(item.interval, 0);
  const duration = intervalSec > 0 ? intervalSec * 1000 : 0;

  return {
    id,
    urlParam: id,
    name,
    singer: singerNames.join(" / ") || "未知歌手",
    album: asText(album.name || album.title),
    cover,
    duration,
    durationMs: duration,
    source: "qq",
    playable: true,
    ...(extra ? { musicServiceExtra: extra } : {}),
    ...(artists.length ? { artists } : {}),
  };
}

function optionalNumber(value: unknown): number | null {
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string" && value.trim()) {
    const parsed = Number(value.trim());
    if (Number.isFinite(parsed)) return parsed;
  }
  return null;
}

function recordFmBusinessError(
  source: "kg" | "wy" | "qq",
  url: string,
  businessCode: number | undefined,
  errorMessage: string,
): void {
  try {
    recordDiagnostic("network_gateway", "failed", {
      source,
      status: 200,
      businessCode,
      errorMessage,
      httpFailure: { url, method: "GET" },
    });
  } catch {
    // 诊断日志不影响业务主流程
  }
}

function assertKgResponseOk(res: JsonRecord, url: string): JsonRecord {
  const status = optionalNumber(res.status);
  const errorCode = optionalNumber(res.error_code) ?? optionalNumber(res.errcode);
  if ((status !== null && status !== 1) || (errorCode !== null && errorCode !== 0)) {
    const bizCode = errorCode ?? status ?? -1;
    recordFmBusinessError("kg", url, bizCode, `KG FM status=${status} error_code=${errorCode}`);
    throw new Error(FM_REQUEST_FAILED_MESSAGE);
  }
  return res;
}

function assertWyResponseOk(res: JsonRecord, url: string): JsonRecord {
  const code = optionalNumber(res.code);
  if (code !== null && code !== 200) {
    const msg = asText(res.msg || res.message);
    recordFmBusinessError("wy", url, code, `WY FM code=${code}${msg ? ` ${msg.slice(0, 120)}` : ""}`);
    throw new Error(FM_REQUEST_FAILED_MESSAGE);
  }
  return res;
}

function assertQqResponseOk(res: JsonRecord, url: string): JsonRecord {
  const code = optionalNumber(res.code);
  if (code !== null && code !== 0) {
    const msg = asText(res.message || res.msg);
    recordFmBusinessError("qq", url, code, `QQ FM code=${code}${msg ? ` ${msg.slice(0, 120)}` : ""}`);
    throw new Error(FM_REQUEST_FAILED_MESSAGE);
  }
  return res;
}

function matchesWyDailyStyleTag(res: JsonRecord, categoryId: number, tagId: number): boolean {
  const returned = asRecord(asRecord(res.data).tags);
  if (optionalNumber(returned.categoryId) !== categoryId) return false;
  const tagList = asArray(returned.tagVOList);
  if (tagList.length !== 1) return false;
  return optionalNumber(asRecord(tagList[0]).tagId) === tagId;
}

export function createFmService(transport: FmGatewayTransport) {
  let kgScenesCache: { data: KgConceptSceneDto[]; expiresAt: number } | null = null;
  let kgCatalogCache: { data: KgFmCatalogDto; expiresAt: number } | null = null;
  let wyStyleCache: { data: WyDailyStyleDimDto[]; expiresAt: number } | null = null;
  let wyDailyStyleChain: Promise<unknown> = Promise.resolve();

  function runWyDailyStyleSerialized<T>(task: () => Promise<T>): Promise<T> {
    const next = wyDailyStyleChain.then(task, task);
    wyDailyStyleChain = next.then(
      () => undefined,
      () => undefined,
    );
    return next;
  }

  async function requestKgChecked(url: string): Promise<JsonRecord> {
    try {
      const raw = asRecord(await transport.requestKg<unknown>(url));
      return assertKgResponseOk(raw, url);
    } catch (err) {
      if (err instanceof Error && err.message === FM_REQUEST_FAILED_MESSAGE) throw err;
      const msg = err instanceof Error ? err.message : String(err);
      recordFmBusinessError("kg", url, undefined, msg.slice(0, 160));
      throw new Error(FM_REQUEST_FAILED_MESSAGE);
    }
  }

  async function requestWyChecked(url: string): Promise<JsonRecord> {
    try {
      const raw = asRecord(await transport.requestWy<unknown>(url));
      return assertWyResponseOk(raw, url);
    } catch (err) {
      if (err instanceof Error && err.message === FM_REQUEST_FAILED_MESSAGE) throw err;
      const msg = err instanceof Error ? err.message : String(err);
      recordFmBusinessError("wy", url, undefined, msg.slice(0, 160));
      throw new Error(FM_REQUEST_FAILED_MESSAGE);
    }
  }

  async function requestQqChecked(url: string, suppressLog = false): Promise<JsonRecord> {
    try {
      const raw = asRecord(await transport.requestQq<unknown>(url));
      return assertQqResponseOk(raw, url);
    } catch (err) {
      if (err instanceof Error && err.message === FM_REQUEST_FAILED_MESSAGE) throw err;
      if (!suppressLog) {
        const msg = err instanceof Error ? err.message : String(err);
        recordFmBusinessError("qq", url, undefined, msg.slice(0, 160));
      }
      throw new Error(FM_REQUEST_FAILED_MESSAGE);
    }
  }

  async function fetchKgConceptScenesRemote(baseUrl: string): Promise<KgConceptSceneDto[]> {
    const url = buildUrl(baseUrl, "/ai/free/scene");
    const res = await requestKgChecked(url);
    const scenes = asArray(asRecord(res.data).scenes);
    if (!scenes.length) return [];

    const mapped: KgConceptSceneDto[] = [];
    scenes.forEach((raw, idx) => {
      const rec = asRecord(raw);
      const sceneId = asText(rec.scene_id) || `scene_${idx}`;
      const rawName = asText(rec.scene_name);
      const tagId = asNumber(rec.tagid, Number.NaN);
      if (!rawName || !Number.isFinite(tagId)) return;
      const preset = SCENE_TONE_BY_ID[sceneId];
      mapped.push({
        sceneId,
        name: preset?.shortName || rawName.replace(/Radio$/i, "").trim() || rawName,
        tagId,
        freqMHz: preset?.freqMHz ?? Number((88.8 + idx * 2.2).toFixed(1)),
        tone: preset?.tone ?? SCENE_TONES[idx % SCENE_TONES.length],
        iconUrl: normalizeHttpUrl(rec.icon_url) || undefined,
        homeIconUrl: normalizeHttpUrl(rec.home_icon_url) || undefined,
        homeIconDarkUrl: normalizeHttpUrl(rec.home_icon_dark_url) || undefined,
      });
    });
    return mapped;
  }

  async function getKgConceptScenes(forceRefresh = false): Promise<KgConceptSceneDto[]> {
    const now = transport.now();
    if (!forceRefresh && kgScenesCache && kgScenesCache.expiresAt > now) {
      return kgScenesCache.data;
    }

    try {
      const baseUrl = await transport.getKgBaseUrl();
      const loader = () => fetchKgConceptScenesRemote(baseUrl);
      const scenes = transport.loadCatalogCache
        ? await transport.loadCatalogCache(
            `kg|fm-scenes|${baseUrl}`,
            ["kg_fm_scenes_v2"],
            (rows) => Array.isArray(rows) && rows.length > 0,
            loader,
            forceRefresh,
          )
        : await loader();
      if (scenes.length) {
        kgScenesCache = { data: scenes, expiresAt: now + FM_CATALOG_CACHE_TTL_MS };
        return scenes;
      }
      return DEFAULT_KG_SCENES;
    } catch {
      return DEFAULT_KG_SCENES;
    }
  }

  async function getKgSceneSongs(tagId: number): Promise<Song[]> {
    const baseUrl = await transport.getKgBaseUrl();
    const ts = transport.now();

    if (tagId < 0) {
      const mode = tagId === -2 ? "small" : "normal";
      const url = buildUrl(baseUrl, "/personal/fm", {
        action: "login",
        platform: "android",
        mode,
        remain_songcnt: 0,
        timestamp: ts,
      });
      const res = await requestKgChecked(url);
      const data = asRecord(res.data);
      const list = asArray(data.song_list).length ? asArray(data.song_list) : asArray(data.list);
      return list.map(mapKgSceneOrPersonalSong).filter((s): s is Song => Boolean(s));
    }

    const url = buildUrl(baseUrl, "/ai/free/scene/song", {
      tagid: tagId,
      pagesize: 6,
      timestamp: ts,
    });
    const res = await requestKgChecked(url);
    const list = asArray(asRecord(res.data).list);
    return list.map(mapKgSceneOrPersonalSong).filter((s): s is Song => Boolean(s));
  }

  async function fetchKgFmCatalogRemote(baseUrl: string): Promise<KgFmCatalogDto> {
    const [classResRaw, recommendResRaw] = await Promise.all([
      requestKgChecked(buildUrl(baseUrl, "/fm/class")).catch(() => ({})),
      requestKgChecked(buildUrl(baseUrl, "/fm/recommend")).catch(() => ({})),
    ]);

    const classRes = asRecord(classResRaw);
    const classList = asArray(asRecord(classRes.data).class_list);
    const categories: KgFmCatalogDto["categories"] = [];
    const stationById = new Map<string, KgFmStationDto>();

    for (const rawCls of classList) {
      const cls = asRecord(rawCls);
      const className = asText(cls.classname || cls.class_name || cls.name) || "其他";
      const fmList = asArray(cls.fmlist);
      const stations: KgFmStationDto[] = [];

      for (const rawFm of fmList) {
        const fm = asRecord(rawFm);
        const fmId = asText(fm.fmid);
        const name = asText(fm.fmname);
        if (!fmId || !name) continue;
        const firstSong = asRecord(asArray(fm.songlist)[0]);
        const previewSplit = splitKgCombinedName(asText(firstSong.name));
        const dto: KgFmStationDto = {
          fmId,
          fmType: asNumber(fm.fmtype, 2),
          name,
          className,
          coverUrl: normalizeKgCoverUrl(fm.imgurl || fm.banner, 400) || undefined,
          previewSongName: previewSplit.name || undefined,
        };
        stations.push(dto);
        if (!stationById.has(fmId)) {
          stationById.set(fmId, dto);
        }
      }

      if (stations.length) {
        categories.push({ className, stations });
      }
    }

    const recommendRes = asRecord(recommendResRaw);
    const recommended: KgFmStationDto[] = [];
    const seenRec = new Set<string>();
    for (const rawRec of asArray(recommendRes.data)) {
      const rec = asRecord(rawRec);
      const fmId = asText(rec.fmid);
      if (!fmId || seenRec.has(fmId)) continue;
      seenRec.add(fmId);

      const matched = stationById.get(fmId);
      const name = asText(rec.fmname) || matched?.name;
      if (!name) continue;
      const firstSong = asRecord(asArray(rec.rcmdlist)[0]);
      const previewSplit = splitKgCombinedName(asText(firstSong.name));

      recommended.push({
        fmId,
        fmType: asNumber(rec.fmtype, matched?.fmType ?? 2),
        name,
        className: matched?.className || "精选",
        coverUrl: normalizeKgCoverUrl(rec.imgurl || matched?.coverUrl, 400) || undefined,
        previewSongName: previewSplit.name || matched?.previewSongName,
      });
    }

    if (!recommended.length && categories.length) {
      recommended.push(...categories[0].stations.slice(0, 10));
    }

    return { recommended, categories };
  }

  async function getKgFmCatalog(forceRefresh = false): Promise<KgFmCatalogDto> {
    const now = transport.now();
    if (!forceRefresh && kgCatalogCache && kgCatalogCache.expiresAt > now) {
      return kgCatalogCache.data;
    }

    const baseUrl = await transport.getKgBaseUrl();
    const loader = () => fetchKgFmCatalogRemote(baseUrl);
    const data = transport.loadCatalogCache
      ? await transport.loadCatalogCache(
          `kg|fm-catalog|${baseUrl}`,
          ["kg_fm_catalog_v1"],
          (catalog) =>
            Boolean(catalog) &&
            (catalog.recommended.length > 0 || catalog.categories.length > 0),
          loader,
          forceRefresh,
        )
      : await loader();

    if (data.recommended.length > 0 || data.categories.length > 0) {
      kgCatalogCache = { data, expiresAt: now + FM_CATALOG_CACHE_TTL_MS };
    }
    return data;
  }

  async function getKgStationSongs(
    fmId: string,
    fmType = 2,
    offset = 0,
    size = 20,
  ): Promise<KgStationSongsPageDto> {
    const baseUrl = await transport.getKgBaseUrl();
    const songsUrl = buildUrl(baseUrl, "/fm/songs", {
      fmid: fmId,
      fmtype: fmType,
      fmoffset: offset,
      fmsize: size,
    });
    const songsRes = await requestKgChecked(songsUrl);
    const firstBucket = asRecord(asArray(songsRes.data)[0]);
    const rawSongs = asArray(firstBucket.songs);
    if (!rawSongs.length) {
      return { songs: [], nextOffset: offset, hasMore: false };
    }

    const albumAudioIds = rawSongs
      .map((item) => asText(asRecord(item).album_audio_id))
      .filter(Boolean);

    let krmDetails: unknown[] = [];
    if (albumAudioIds.length) {
      try {
        const krmUrl = buildUrl(baseUrl, "/krm/audio", {
          album_audio_id: albumAudioIds.join(","),
          fields: "base,album_info,authors.base,audio_info",
        });
        const krmRes = await requestKgChecked(krmUrl);
        krmDetails = asArray(krmRes.data);
      } catch {
        krmDetails = [];
      }
    }

    const songs = mergeKgFmSongsWithKrmDetails(rawSongs, krmDetails);
    const reportedOffset = asNumber(firstBucket.offset, offset + rawSongs.length);
    const nextOffset = reportedOffset > offset ? reportedOffset : offset + rawSongs.length;

    return {
      songs,
      nextOffset,
      hasMore: rawSongs.length >= Math.min(size, 5),
    };
  }

  async function getWyPersonalFm(
    mode: WyFmMoodKey | "SCENE_RCMD",
    submode?: WyFmSceneKey,
  ): Promise<Song[]> {
    const baseUrl = await transport.getWyBaseUrl();
    const url = buildUrl(baseUrl, "/personal/fm/mode", {
      mode,
      submode,
      limit: 10,
      timestamp: transport.now(),
    });
    const res = await requestWyChecked(url);
    const rows = asArray(res.data);
    return rows.map(mapWyFmSong).filter((s): s is Song => Boolean(s));
  }

  async function getWySportBpm(bpm: number): Promise<Song[]> {
    const baseUrl = await transport.getWyBaseUrl();
    const clampedBpm = Math.max(100, Math.min(180, Math.round(bpm)));
    const url = buildUrl(baseUrl, "/radio/sport/get", {
      bpm: clampedBpm,
      timestamp: transport.now(),
    });
    const res = await requestWyChecked(url);
    const rows = asArray(res.data);
    return rows.map(mapWyFmSong).filter((s): s is Song => Boolean(s));
  }

  async function getWyDailyStyleConfigs(forceRefresh = false): Promise<WyDailyStyleDimDto[]> {
    const now = transport.now();
    if (!forceRefresh && wyStyleCache && wyStyleCache.expiresAt > now) {
      return wyStyleCache.data;
    }

    const baseUrl = await transport.getWyBaseUrl();
    const loader = async (): Promise<WyDailyStyleDimDto[]> => {
      const url = buildUrl(baseUrl, "/recommend/category/configs");
      const res = await requestWyChecked(url);
      const categories = asArray(asRecord(res.data).categorys);
      const result: WyDailyStyleDimDto[] = [];

      for (const rawCat of categories) {
        const cat = asRecord(rawCat);
        const categoryId = asNumber(cat.categoryId, 0);
        const categoryName = asText(cat.categoryName);
        if (!categoryId || !categoryName) continue;
        const tags = asArray(cat.tagVOList)
          .map((rawTag) => {
            const tag = asRecord(rawTag);
            const tagId = asNumber(tag.tagId, 0);
            const tagName = asText(tag.tagName);
            return tagId && tagName ? { tagId, tagName } : null;
          })
          .filter((t): t is { tagId: number; tagName: string } => Boolean(t));
        if (tags.length) {
          result.push({ categoryId, categoryName, tags });
        }
      }
      return result;
    };

    const result = transport.loadCatalogCache
      ? await transport.loadCatalogCache(
          `wy|fm-daily-style|${baseUrl}`,
          ["wy_daily_style_configs_v1"],
          (rows) => Array.isArray(rows) && rows.length > 0,
          loader,
          forceRefresh,
        )
      : await loader();

    if (result.length > 0) {
      wyStyleCache = { data: result, expiresAt: now + FM_CATALOG_CACHE_TTL_MS };
    }
    return result;
  }

  async function getWyDailyStyleSongs(categoryId: number, tagId: number): Promise<Song[]> {
    const baseUrl = await transport.getWyBaseUrl();
    if (transport.hasWyCookie && !transport.hasWyCookie()) {
      const songsUrl = buildUrl(baseUrl, "/recommend/category/songs");
      recordFmBusinessError("wy", songsUrl, undefined, "WY daily style requires login");
      throw new Error(FM_REQUEST_FAILED_MESSAGE);
    }

    return runWyDailyStyleSerialized(async () => {
      const setUrl = buildUrl(baseUrl, "/recommend/category/set", {
        category: categoryId,
        tags: tagId,
        timestamp: transport.now(),
      });
      await requestWyChecked(setUrl);

      const songsUrl = buildUrl(baseUrl, "/recommend/category/songs", {
        timestamp: transport.now(),
      });
      const res = await requestWyChecked(songsUrl);
      if (!matchesWyDailyStyleTag(res, categoryId, tagId)) {
        recordFmBusinessError(
          "wy",
          songsUrl,
          undefined,
          `WY daily style mismatch category=${categoryId} tag=${tagId}`,
        );
        throw new Error(FM_DAILY_STYLE_MISMATCH_MESSAGE);
      }
      const data = asRecord(res.data);
      const rows = asArray(data.dailySongs).length ? asArray(data.dailySongs) : asArray(data.songs);
      return rows.map(mapWyFmSong).filter((s): s is Song => Boolean(s));
    });
  }

  async function getQqGuessRecommend(): Promise<Song[]> {
    const baseUrl = await transport.getQqBaseUrl();
    const parseRows = (raw: unknown): Song[] => {
      const res = asRecord(raw);
      const data = asRecord(res.data);
      const rows = asArray(data.songs).length ? asArray(data.songs) : asArray(data.song);
      return rows.map(mapQqFmSong).filter((s): s is Song => Boolean(s));
    };

    try {
      const url = buildUrl(baseUrl, "/qq/recommend/get_guess_recommend");
      const songs = parseRows(await requestQqChecked(url, true));
      if (songs.length) return songs;
    } catch {
      // Upstream QQ CGI occasionally rejects get_guess_recommend with code=700000;
      // fall back to radar recommend so seed selection remains available.
    }

    const page = (Math.floor(transport.now() / 1000) % 3) + 1;
    const fallbackUrl = buildUrl(baseUrl, "/qq/recommend/get_radar_recommend", { page });
    const radarSongs = parseRows(await requestQqChecked(fallbackUrl));
    return radarSongs.slice(0, 5);
  }

  async function getQqSimilarSongs(seedSong: Song): Promise<QqSimilarBundleDto> {
    const baseUrl = await transport.getQqBaseUrl();
    const querySongId = seedSong.musicServiceExtra?.song_id || seedSong.id;
    const url = buildUrl(baseUrl, `/qq/song/${encodeURIComponent(querySongId)}/similar`);
    const res = await requestQqChecked(url);
    const data = asRecord(res.data);

    const tags: string[] = [];
    const seenTags = new Set<string>();
    for (const rawTag of asArray(data.tag)) {
      const label = sanitizeQqReasonOrTag(asText(asRecord(rawTag).tag));
      if (label && !seenTags.has(label)) {
        seenTags.add(label);
        tags.push(label);
      }
    }

    const songGroups = asArray(data.song);
    let reasonTitle = "";
    const songs: Song[] = [];
    const seenSongs = new Set<string>();

    for (const rawGroup of songGroups) {
      const group = asRecord(rawGroup);
      if (!reasonTitle) {
        const template = asText(group.title_template);
        const content = asText(group.title_content);
        if (template && content) {
          reasonTitle = sanitizeQqReasonOrTag(template.replace(/\{String\}/gi, content));
        } else if (content) {
          reasonTitle = `听「${content}」的也在听`;
        }
      }
      for (const rawTrack of asArray(group.song)) {
        const mapped = mapQqFmSong(rawTrack);
        if (mapped && !seenSongs.has(mapped.id)) {
          seenSongs.add(mapped.id);
          songs.push(mapped);
        }
      }
    }

    if (!reasonTitle) {
      reasonTitle = `听「${seedSong.singer || seedSong.name}」的也在听`;
    }

    return {
      seedSong,
      reasonTitle,
      tags: tags.slice(0, 6),
      songs,
    };
  }

  return {
    getKgConceptScenes,
    getKgSceneSongs,
    getKgFmCatalog,
    getKgStationSongs,
    getWyPersonalFm,
    getWySportBpm,
    getWyDailyStyleConfigs,
    getWyDailyStyleSongs,
    getQqGuessRecommend,
    getQqSimilarSongs,
  };
}

async function requestWithOptionalCookie<T>(source: "kg" | "wy", url: string): Promise<T> {
  const cookie = getUserCookie(source);
  if (cookie) {
    return (await requestSignedGatewayWithCookie<T>(url, { cookie, bypassCache: true })).data;
  }
  return requestSignedGateway<T>(url);
}

async function requestQqWithOptionalCredential<T>(url: string): Promise<T> {
  const session = readQqMusicSession();
  if (session) {
    let credential = "";
    try {
      credential = qqPythonCredential(session);
    } catch {
      credential = "";
    }
    if (credential) {
      return (
        await requestSignedGatewayWithCookie<T>(url, {
          cookie: credential,
          credentialHeader: "X-Music-Credential",
          privateRequest: true,
          bypassCache: true,
        })
      ).data;
    }
  }
  return requestSignedGateway<T>(url);
}

const defaultFmService = createFmService({
  getKgBaseUrl: async () => {
    const endpoints = await getRuntimeEndpointsCached();
    if (!endpoints.kgServer) throw new Error("K 音源服务未配置");
    return endpoints.kgServer;
  },
  getWyBaseUrl: async () => {
    const endpoints = await getRuntimeEndpointsCached();
    if (!endpoints.wyServer) throw new Error("Y 音源服务未配置");
    return endpoints.wyServer;
  },
  getQqBaseUrl: async () => {
    const baseUrl =
      resolveMusicServiceBaseUrl("qq", "play") ||
      resolveMusicServiceBaseUrl("qq", "search");
    if (!baseUrl) throw new Error("Q 音源服务未启用");
    return baseUrl;
  },
  requestKg: <T>(url: string) => requestWithOptionalCookie<T>("kg", url),
  requestWy: <T>(url: string) => requestWithOptionalCookie<T>("wy", url),
  requestQq: <T>(url: string) => requestQqWithOptionalCredential<T>(url),
  hasWyCookie: () => Boolean(getUserCookie("wy")?.trim()),
  now: () => Date.now(),
  loadCatalogCache: <T>(
    namespace: string,
    params: readonly unknown[],
    valid: (value: T) => boolean,
    loader: () => Promise<T>,
    forceRefresh = false,
  ) =>
    publicRequestCache.load(
      "fmCatalog",
      namespace,
      params,
      valid,
      loader,
      (value) => value,
      true,
      forceRefresh,
    ),
});

export const {
  getKgConceptScenes,
  getKgSceneSongs,
  getKgFmCatalog,
  getKgStationSongs,
  getWyPersonalFm,
  getWySportBpm,
  getWyDailyStyleConfigs,
  getWyDailyStyleSongs,
  getQqGuessRecommend,
  getQqSimilarSongs,
} = defaultFmService;
