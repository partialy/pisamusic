import { recordDiagnostic } from "../clientLogs/capture";
import { publicRequestCache, type PublicRequestCache } from "../requestCache/cacheManager";
import {
  getRuntimeEndpointsCached,
  requestSignedGateway,
} from "../system/systemClient";
import { resolveMusicServiceBaseUrl } from "./musicServiceClient";
import { sanitizeMusicServiceExtra } from "../../src/musicQuality/musicSourceRuntime";
import { artistKey, createArtistRef, type ArtistRef } from "../../src/types/artist";
import type {
  KgNewSongTab,
  RankingArtistItem,
  RankingDetailPage,
  RankingHubData,
  RankingNewAlbumItem,
  RankingPreviewTrack,
  RankingSection,
  RankingSource,
  RankingSummaryItem,
  RankingTrackItem,
  RankingVolOption,
  RankingWyNewAlbumsData,
  WyNewSongArea,
} from "../../src/types/ranking";
import type { Song } from "../../src/types/song";

type JsonRecord = Record<string, unknown>;

export const RANKING_REQUEST_FAILED_MESSAGE = "榜单数据加载失败，请稍后重试。";

export interface RankingGatewayTransport {
  getKgBaseUrl: () => Promise<string>;
  getWyBaseUrl: () => Promise<string>;
  getQqBaseUrl: () => Promise<string>;
  requestKg: <T>(url: string) => Promise<T>;
  requestWy: <T>(url: string) => Promise<T>;
  requestQq: <T>(url: string) => Promise<T>;
  now: () => number;
  cache?: PublicRequestCache;
}

/**
 * 依据榜单更新频率将详情请求分流到三档公共缓存（5m / 20m / 60m）。
 */
export function resolveRankingDetailCacheOperation(
  source: RankingSource,
  updateText?: string,
  updateCycleSec = 0,
  isHistoricalVol = false,
): "rankingFast" | "rankingMedium" | "rankingSlow" {
  if (isHistoricalVol) return "rankingSlow";
  if (updateCycleSec > 0 && updateCycleSec < 1800) return "rankingFast";
  if (updateCycleSec >= 1800) return "rankingMedium";
  const text = (updateText ?? "").trim();
  if (
    text.includes("刚刚更新") ||
    text.includes("实时") ||
    text.includes("分钟") ||
    /更新\d+首/.test(text)
  ) {
    return "rankingFast";
  }
  if (
    text.includes("半小时") ||
    text.includes("小时") ||
    /\b\d{1,2}:\d{2}\b/.test(text)
  ) {
    return "rankingMedium";
  }
  if (
    text.includes("每天") ||
    text.includes("每日") ||
    text.includes("工作日") ||
    text.includes("每周") ||
    text.includes("周") ||
    text.includes("每月") ||
    text.includes("每年") ||
    text.includes("年底") ||
    /^\d{4}-\d{1,2}-\d{1,2}$/.test(text)
  ) {
    return "rankingSlow";
  }
  if (source === "wy" && !text) return "rankingFast";
  return "rankingMedium";
}

function mapWyNewAlbumItem(rawAlbum: unknown): RankingNewAlbumItem | null {
  const a = asRecord(rawAlbum);
  const id = asText(a.id);
  const name = asText(a.name);
  if (!id || !name) return null;
  const artistObj = asRecord(a.artist);
  const artistName =
    asText(artistObj.name) ||
    asArray(a.artists)
      .map((x) => asText(asRecord(x).name))
      .filter(Boolean)
      .join(" / ");
  return {
    id,
    name,
    artist: artistName,
    coverUrl: normalizeHttpUrl(a.picUrl || a.blurPicUrl),
    areaId: asNumber(a.areaId, 0),
    publishTime: asNumber(a.publishTime, 0),
    albumType: asText(a.type),
  };
}

/**
 * 将 WY /top/album 原始响应映射为精简的本周/本月新碟目录并去重。
 */
export function mapWyNewAlbumsCatalog(raw: unknown): RankingWyNewAlbumsData {
  const data = asRecord(raw);
  const rawWeek = asArray(data.weekData);
  const rawMonth = asArray(data.monthData);
  const fallbackAlbums = !rawWeek.length && !rawMonth.length ? asArray(data.albums) : [];

  const weekAlbums: RankingNewAlbumItem[] = [];
  const weekIds = new Set<string>();
  for (const item of rawWeek.length ? rawWeek : fallbackAlbums) {
    const mapped = mapWyNewAlbumItem(item);
    if (!mapped || weekIds.has(mapped.id)) continue;
    weekIds.add(mapped.id);
    weekAlbums.push(mapped);
  }

  const monthAlbums: RankingNewAlbumItem[] = [];
  const monthIds = new Set<string>();
  for (const item of rawMonth) {
    const mapped = mapWyNewAlbumItem(item);
    if (!mapped || weekIds.has(mapped.id) || monthIds.has(mapped.id)) continue;
    monthIds.add(mapped.id);
    monthAlbums.push(mapped);
  }

  return { weekAlbums, monthAlbums };
}

const KG_CLASSIFY_META: Array<{
  classify: number;
  key: string;
  title: string;
  displayMode: "wide" | "grid";
}> = [
  { classify: 1, key: "kg_official", title: "官方榜", displayMode: "wide" },
  { classify: 2, key: "kg_region", title: "地区榜", displayMode: "grid" },
  { classify: 5, key: "kg_genre", title: "曲风榜", displayMode: "grid" },
  { classify: 3, key: "kg_feature", title: "特色榜", displayMode: "grid" },
  { classify: 4, key: "kg_global", title: "全球榜", displayMode: "grid" },
];

const MV_CHART_PATTERN = /\bmv\b|mv榜/i;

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

function optionalNumber(value: unknown): number | null {
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string" && value.trim()) {
    const parsed = Number(value.trim());
    if (Number.isFinite(parsed)) return parsed;
  }
  return null;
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

export function cleanQqIntro(raw: unknown): string {
  const text = asText(raw);
  if (!text) return "";
  return text
    .replace(/<br\s*\/?>/gi, "\n")
    .replace(/<[^>]+>/g, "")
    .replace(/\r\n/g, "\n")
    .split("\n")
    .map((line) => line.trim())
    .filter(Boolean)
    .join("\n");
}

function cleanMultilineText(raw: unknown): string {
  const text = asText(raw);
  if (!text) return "";
  return text
    .replace(/\r\n/g, "\n")
    .split("\n")
    .map((line) => line.trim())
    .filter(Boolean)
    .join("\n");
}

export function formatPlayCount(value: unknown): string {
  const count = asNumber(value, 0);
  if (!Number.isFinite(count) || count <= 0) return "";
  if (count >= 100_000_000) {
    const num = count / 100_000_000;
    return `${num >= 10 ? Math.round(num) : Number(num.toFixed(1))}亿`;
  }
  if (count >= 10_000) {
    const num = count / 10_000;
    return `${num >= 100 ? Math.round(num) : Number(num.toFixed(1))}万`;
  }
  return String(Math.round(count));
}

function buildUrl(
  baseUrl: string,
  path: string,
  params: Record<string, string | number | undefined> = {},
): string {
  const normalizedBase = baseUrl.endsWith("/") ? baseUrl : `${baseUrl}/`;
  const url = new URL(path.replace(/^\/+/, ""), normalizedBase);
  for (const [key, val] of Object.entries(params)) {
    if (val !== undefined && val !== "") {
      url.searchParams.set(key, String(val));
    }
  }
  return url.toString();
}

/**
 * 避免 baseUrl 已包含 /qq 时出现 /qq/qq/... 重复路径。
 */
function buildQqUrl(
  baseUrl: string,
  path: string,
  params: Record<string, string | number | undefined> = {},
): string {
  const cleanBase = baseUrl.replace(/\/+$/, "").replace(/\/qq$/i, "");
  return buildUrl(cleanBase, `qq/${path.replace(/^\/+/, "")}`, params);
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

function mapKgRankAudioSong(raw: unknown): {
  song: Song;
  rank: number | null;
  issue: string;
  publishDate: string;
} | null {
  const item = asRecord(raw);
  const audioInfo = asRecord(item.audio_info);
  const albumInfo = asRecord(item.album_info);
  const deprecated = asRecord(item.deprecated);
  const transParam = asRecord(item.trans_param);
  const transObj = asRecord(item.trans_obj);
  const business = asRecord(item.business);

  const hash = asText(
    deprecated.hash ||
      audioInfo.hash_128 ||
      audioInfo.hash_320 ||
      audioInfo.hash ||
      item.hash ||
      item.hash_128,
  ).toUpperCase();
  if (!hash) return null;

  let name = asText(item.songname || item.ori_audio_name);
  let singer = asText(item.author_name);
  if (!name) {
    const split = splitKgCombinedName(asText(business.filename || item.filename || item.name));
    name = split.name;
    if (!singer) singer = split.singer;
  }
  if (!name) return null;

  const artists = parseKgArtists(item.authors);
  if (!singer && artists.length) {
    singer = artists.map((a) => a.name).join(" / ");
  }

  const mixSongId = asText(item.album_audio_id || item.mixsongid || item.audio_id);
  const cover = normalizeKgCoverUrl(
    albumInfo.sizable_cover ||
      item.album_sizable_cover ||
      item.sizable_cover ||
      transParam.union_cover ||
      item.cover,
    400,
  );
  const duration = asNumber(
    audioInfo.duration_128 ||
      audioInfo.duration_320 ||
      audioInfo.timelength ||
      item.timelength ||
      item.duration,
    0,
  );

  const businessSort = optionalNumber(business.sort);
  const showSort = optionalNumber(transObj.rank_show_sort);
  const directSort = optionalNumber(item.sort);
  const rank =
    businessSort !== null && businessSort > 0
      ? businessSort
      : showSort !== null && showSort > 0
        ? showSort
        : directSort !== null && directSort > 0
          ? directSort
          : null;

  const song: Song = {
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

  return {
    song,
    rank,
    issue: asText(business.issue),
    publishDate: asText(business.rank_id_publish_date || item.publish_date),
  };
}

function mapWyRankingSong(raw: unknown): Song | null {
  const item = asRecord(raw);
  const id = asText(item.id);
  const name = asText(item.name);
  if (!id || !name) return null;

  const rawArtists = asArray(item.ar).length ? asArray(item.ar) : asArray(item.artists);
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

  const albumObj = asRecord(item.al || item.album);
  const duration = asNumber(item.dt || item.duration, 0);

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

function mapQqRankingSong(raw: unknown): Song | null {
  const item = asRecord(raw);
  const album = asRecord(item.album);
  const file = asRecord(item.file);
  const id = asText(item.mid);
  const name = asText(item.name || item.title);
  if (!id || !name) return null;

  const numericId = asText(item.id);
  const albumPmid = asText(album.pmid);
  const albumMid = asText(album.mid);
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

  let cover = normalizeHttpUrl(item.cover);
  if (!cover && albumPmid) {
    cover = `https://y.gtimg.cn/music/photo_new/T002R300x300M000${albumPmid}.jpg`;
  } else if (!cover && albumMid) {
    cover = `https://y.gtimg.cn/music/photo_new/T002R300x300M000${albumMid}.jpg`;
  } else if (!cover && firstSingerMid) {
    cover = `https://y.gtimg.cn/music/photo_new/T001R300x300M000${firstSingerMid}.jpg`;
  }

  const extra = sanitizeMusicServiceExtra("qq", {
    songmid: id,
    song_id: /^\d+$/.test(numericId) && numericId !== "0" ? numericId : undefined,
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

function recordRankingBusinessError(
  source: RankingSource,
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
    // 诊断日志不影响主流程
  }
}

function assertKgResponseOk(res: JsonRecord, url: string): JsonRecord {
  const status = optionalNumber(res.status);
  const errorCode = optionalNumber(res.error_code) ?? optionalNumber(res.errcode);
  if ((status !== null && status !== 1) || (errorCode !== null && errorCode !== 0)) {
    const bizCode = errorCode ?? status ?? -1;
    recordRankingBusinessError("kg", url, bizCode, `KG ranking status=${status} error_code=${errorCode}`);
    throw new Error(RANKING_REQUEST_FAILED_MESSAGE);
  }
  return res;
}

function assertWyResponseOk(res: JsonRecord, url: string): JsonRecord {
  const code = optionalNumber(res.code);
  if (code !== null && code !== 200) {
    const msg = asText(res.msg || res.message);
    recordRankingBusinessError("wy", url, code, `WY ranking code=${code}${msg ? ` ${msg.slice(0, 120)}` : ""}`);
    throw new Error(RANKING_REQUEST_FAILED_MESSAGE);
  }
  return res;
}

function assertQqResponseOk(res: JsonRecord, url: string): JsonRecord {
  const code = optionalNumber(res.code);
  if (code !== null && code !== 0) {
    const msg = asText(res.message || res.msg);
    recordRankingBusinessError("qq", url, code, `QQ ranking code=${code}${msg ? ` ${msg.slice(0, 120)}` : ""}`);
    throw new Error(RANKING_REQUEST_FAILED_MESSAGE);
  }
  return res;
}

function formatDateFromMs(ms: number): string {
  if (!Number.isFinite(ms) || ms <= 0) return "";
  const d = new Date(ms);
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, "0");
  const day = String(d.getDate()).padStart(2, "0");
  return `${y}-${m}-${day}`;
}

export function createRankingService(transport: RankingGatewayTransport) {
  const cache = transport.cache ?? publicRequestCache;

  async function requestKgChecked(url: string): Promise<JsonRecord> {
    try {
      const raw = asRecord(await transport.requestKg<unknown>(url));
      return assertKgResponseOk(raw, url);
    } catch (err) {
      if (err instanceof Error && err.message === RANKING_REQUEST_FAILED_MESSAGE) throw err;
      recordRankingBusinessError("kg", url, undefined, (err instanceof Error ? err.message : String(err)).slice(0, 160));
      throw new Error(RANKING_REQUEST_FAILED_MESSAGE);
    }
  }

  async function requestWyChecked(url: string): Promise<JsonRecord> {
    try {
      const raw = asRecord(await transport.requestWy<unknown>(url));
      return assertWyResponseOk(raw, url);
    } catch (err) {
      if (err instanceof Error && err.message === RANKING_REQUEST_FAILED_MESSAGE) throw err;
      recordRankingBusinessError("wy", url, undefined, (err instanceof Error ? err.message : String(err)).slice(0, 160));
      throw new Error(RANKING_REQUEST_FAILED_MESSAGE);
    }
  }

  async function requestQqChecked(url: string): Promise<JsonRecord> {
    try {
      const raw = asRecord(await transport.requestQq<unknown>(url));
      return assertQqResponseOk(raw, url);
    } catch (err) {
      if (err instanceof Error && err.message === RANKING_REQUEST_FAILED_MESSAGE) throw err;
      recordRankingBusinessError("qq", url, undefined, (err instanceof Error ? err.message : String(err)).slice(0, 160));
      throw new Error(RANKING_REQUEST_FAILED_MESSAGE);
    }
  }

  async function fetchKgHub(): Promise<RankingHubData> {
    const baseUrl = await transport.getKgBaseUrl();
    const url = buildUrl(baseUrl, "/rank/list", {
      withsong: 1,
    });
    const res = await requestKgChecked(url);
    const list = asArray(asRecord(res.data).info);

    const grouped = new Map<number, RankingSummaryItem[]>();
    for (const rawItem of list) {
      const rec = asRecord(rawItem);
      const rankId = asText(rec.rankid);
      const name = asText(rec.rankname);
      if (!rankId || !name || MV_CHART_PATTERN.test(name)) continue;

      const classify = asNumber(rec.classify, 0);
      const rankCid = optionalNumber(rec.rank_cid);
      const extraResp = asRecord(asRecord(rec.extra).resp);
      const previewTracks: RankingPreviewTrack[] = asArray(rec.songinfo)
        .slice(0, 3)
        .map((rawSong, idx) => {
          const s = asRecord(rawSong);
          const rawSongname = asText(s.songname);
          const split = splitKgCombinedName(rawSongname);
          const title = asText(s.name) || split.name || rawSongname;
          const artist = asText(s.author) || split.singer;
          return title ? { rank: idx + 1, title, artist } : null;
        })
        .filter((t): t is RankingPreviewTrack => Boolean(t));

      const firstSongCover = normalizeKgCoverUrl(
        asRecord(asRecord(asArray(rec.songinfo)[0]).trans_param).union_cover,
        240,
      );
      const wideCoverUrl = firstSongCover || normalizeKgCoverUrl(
        rec.album_img_9 || rec.img_cover || rec.imgurl || rec.img_9,
        240,
      );
      const cardCoverUrl = normalizeKgCoverUrl(
        rec.img_9 || rec.banner_9 || rec.img_cover || rec.album_img_9 || rec.imgurl,
        400,
      );
      const item: RankingSummaryItem = {
        source: "kg",
        id: rankId,
        ...(rankCid !== null && rankCid > 0 ? { secondaryId: rankCid } : {}),
        name,
        updateText: asText(rec.update_frequency),
        updateCycleSec: asNumber(rec.new_cycle, 0),
        playCountText: formatPlayCount(rec.play_times),
        coverUrl: classify === 1 ? wideCoverUrl : normalizeKgCoverUrl(rec.imgurl || rec.img_cover || rec.img_9, 400),
        cardCoverUrl,
        ...(asText(rec.album_cover_color) ? { coverColor: asText(rec.album_cover_color) } : {}),
        totalCount: asNumber(extraResp.all_total, 0),
        ...(asText(rec.intro) ? { intro: cleanMultilineText(rec.intro) } : {}),
        supportsVol: asNumber(rec.isvol, 0) === 1,
        previewTracks,
      };

      const bucket = grouped.get(classify) ?? [];
      bucket.push(item);
      grouped.set(classify, bucket);
    }

    const sections: RankingSection[] = [];
    for (const meta of KG_CLASSIFY_META) {
      const items = grouped.get(meta.classify);
      if (items && items.length > 0) {
        sections.push({
          key: meta.key,
          title: meta.title,
          displayMode: meta.displayMode,
          items,
        });
      }
    }

    return { source: "kg", sections };
  }

  function mapWyArtistList(rawArtists: unknown[]): RankingArtistItem[] {
    const result: RankingArtistItem[] = [];
    rawArtists.forEach((raw, idx) => {
      const rec = asRecord(raw);
      const id = asText(rec.id);
      const name = asText(rec.name);
      if (!id || !name) return;
      result.push({
        rank: idx + 1,
        id,
        name,
        picUrl: normalizeHttpUrl(rec.picUrl || rec.img1v1Url),
        scoreText: formatPlayCount(rec.score),
      });
    });
    return result;
  }

  async function fetchWyHub(): Promise<RankingHubData> {
    const baseUrl = await transport.getWyBaseUrl();

    // 首屏仅等待轻量的榜单目录接口（/top/album 上游忽略 limit 约 3.5MB，改由 getWyNewAlbumsCatalog 异步按需拉取）
    const [detailRes, v2Res] = await Promise.all([
      requestWyChecked(buildUrl(baseUrl, "/toplist/detail")),
      requestWyChecked(buildUrl(baseUrl, "/toplist/detail/v2")),
    ]);

    const detailList = asArray(detailRes.list);
    const detailById = new Map<string, JsonRecord>();
    for (const raw of detailList) {
      const rec = asRecord(raw);
      const id = asText(rec.id);
      if (id) detailById.set(id, rec);
    }

    const v2SongCoverById = new Map<string, string>();
    for (const rawGroup of asArray(v2Res.data)) {
      const group = asRecord(rawGroup);
      for (const rawItem of asArray(group.list)) {
        const rec = asRecord(rawItem);
        const idNum = asNumber(rec.id, 0);
        const songCover = normalizeHttpUrl(rec.songCoverImgUrl);
        if (idNum > 0 && songCover && !v2SongCoverById.has(String(idNum))) {
          v2SongCoverById.set(String(idNum), songCover);
        }
      }
    }

    const seenIds = new Set<string>();
    const officialItems: RankingSummaryItem[] = [];
    for (const raw of detailList.slice(0, 4)) {
      const rec = asRecord(raw);
      const idNum = asNumber(rec.id, 0);
      const name = asText(rec.name);
      if (idNum <= 0 || !name || MV_CHART_PATTERN.test(name)) continue;

      const idStr = String(idNum);
      seenIds.add(idStr);
      const officialCover = normalizeHttpUrl(rec.coverImgUrl);

      const previewTracks: RankingPreviewTrack[] = asArray(rec.tracks)
        .slice(0, 3)
        .map((t, idx) => {
          const track = asRecord(t);
          const title = asText(track.first);
          const artist = asText(track.second);
          return title ? { rank: idx + 1, title, artist } : null;
        })
        .filter((t): t is RankingPreviewTrack => Boolean(t));

      officialItems.push({
        source: "wy",
        id: idStr,
        name,
        updateText: asText(rec.updateFrequency),
        playCountText: formatPlayCount(rec.playCount),
        coverUrl: v2SongCoverById.get(idStr) || officialCover,
        cardCoverUrl: officialCover,
        totalCount: asNumber(rec.trackCount, 0),
        ...(asText(rec.description) ? { intro: cleanMultilineText(rec.description) } : {}),
        previewTracks,
      });
    }

    const sections: RankingSection[] = [];
    if (officialItems.length > 0) {
      sections.push({
        key: "wy_official",
        title: "官方榜",
        displayMode: "wide",
        items: officialItems,
      });
    }

    for (const rawGroup of asArray(v2Res.data)) {
      const group = asRecord(rawGroup);
      const categoryCode = asText(group.categoryCode);
      if (categoryCode === "OFFICIAL") continue;
      const groupTitle = asText(group.name) || "更多榜单";
      const items: RankingSummaryItem[] = [];

      for (const rawItem of asArray(group.list)) {
        const rec = asRecord(rawItem);
        const targetType = asText(rec.targetType);
        const idNum = asNumber(rec.id, 0);
        const name = asText(rec.name);
        if (targetType !== "PLAYLIST" || idNum <= 0 || !name || MV_CHART_PATTERN.test(name)) {
          continue;
        }
        seenIds.add(String(idNum));
        const detail = detailById.get(String(idNum));
        const previewSource = asArray(rec.tracks).length
          ? asArray(rec.tracks)
          : asArray(detail?.tracks);
        const previewTracks: RankingPreviewTrack[] = previewSource
          .slice(0, 3)
          .map((t, idx) => {
            const track = asRecord(t);
            const title = asText(track.first || track.name);
            const artist = asText(track.second || track.artistName);
            return title ? { rank: idx + 1, title, artist } : null;
          })
          .filter((t): t is RankingPreviewTrack => Boolean(t));

        const coverUrl = normalizeHttpUrl(
          rec.coverUrl || detail?.coverImgUrl || rec.songCoverImgUrl,
        );
        const cardCoverUrl = normalizeHttpUrl(
          rec.coverUrl || rec.firstCoverUrl || detail?.coverImgUrl,
        );

        items.push({
          source: "wy",
          id: String(idNum),
          name,
          updateText: asText(rec.updateFrequency || detail?.updateFrequency),
          playCountText: formatPlayCount(detail?.playCount),
          coverUrl,
          cardCoverUrl,
          totalCount: asNumber(detail?.trackCount, 0),
          ...(asText(detail?.description)
            ? { intro: cleanMultilineText(detail?.description) }
            : {}),
          previewTracks,
        });
      }

      if (items.length > 0) {
        sections.push({
          key: `wy_${(categoryCode || groupTitle).toLowerCase()}`,
          title: groupTitle,
          displayMode: "grid",
          items,
        });
      }
    }

    const moreItems: RankingSummaryItem[] = [];
    for (const raw of detailList) {
      const rec = asRecord(raw);
      const idNum = asNumber(rec.id, 0);
      const name = asText(rec.name);
      const idStr = String(idNum);
      if (idNum <= 0 || seenIds.has(idStr) || !name || MV_CHART_PATTERN.test(name)) continue;
      seenIds.add(idStr);
      const coverUrl = normalizeHttpUrl(rec.coverImgUrl);
      moreItems.push({
        source: "wy",
        id: idStr,
        name,
        updateText: asText(rec.updateFrequency),
        playCountText: formatPlayCount(rec.playCount),
        coverUrl,
        cardCoverUrl: coverUrl,
        totalCount: asNumber(rec.trackCount, 0),
        ...(asText(rec.description) ? { intro: cleanMultilineText(rec.description) } : {}),
        previewTracks: [],
      });
    }
    if (moreItems.length > 0) {
      sections.push({
        key: "wy_more_all",
        title: "更多榜单",
        displayMode: "grid",
        items: moreItems,
      });
    }

    const artistToplistMeta = asRecord(detailRes.artistToplist);
    const wyArtistUpdateText = asText(artistToplistMeta.updateFrequency) || "每天更新";

    return {
      source: "wy",
      sections,
      wyArtistUpdateText,
    };
  }

  async function getWyNewAlbumsCatalog(
    forceRefresh = false,
  ): Promise<RankingWyNewAlbumsData> {
    return cache.load(
      "rankingSlow",
      "ranking|wy",
      ["wy_new_albums_v2"],
      (value) => value.weekAlbums.length > 0 || value.monthAlbums.length > 0,
      async () => {
        const baseUrl = await transport.getWyBaseUrl();
        const albumRes = await requestWyChecked(
          buildUrl(baseUrl, "/top/album", { area: "ALL", limit: 12, offset: 0 }),
        );
        // 仅缓存映射后的精简 DTO，避免把 ~3.5MB 原始响应写入缓存
        return mapWyNewAlbumsCatalog(albumRes);
      },
      (value) => value,
      true,
      forceRefresh,
    );
  }

  async function getWyNewAlbums(forceRefresh = false): Promise<RankingNewAlbumItem[]> {
    const catalog = await getWyNewAlbumsCatalog(forceRefresh);
    return (catalog.weekAlbums.length ? catalog.weekAlbums : catalog.monthAlbums).slice(0, 12);
  }

  async function fetchQqHub(): Promise<RankingHubData> {
    const baseUrl = await transport.getQqBaseUrl();
    const url = buildQqUrl(baseUrl, "/top/get_category");
    const res = await requestQqChecked(url);
    const data = asRecord(res.data);
    const groups = asArray(data.group).length ? asArray(data.group) : asArray(data.groups);

    const sections: RankingSection[] = [];
    for (const rawGroup of groups) {
      const group = asRecord(rawGroup);
      const groupTitle = asText(group.name || group.title) || "排行榜";
      const groupId = asText(group.id || group.group_id);
      const isPeakGroup = groupTitle === "巅峰榜" || groupId === "0";
      const toplist = asArray(group.toplist).length ? asArray(group.toplist) : asArray(group.list);

      const items: RankingSummaryItem[] = [];
      for (const rawItem of toplist) {
        const rec = asRecord(rawItem);
        const topId = asText(rec.id || rec.top_id);
        const name = asText(rec.name || rec.title);
        if (!topId || !name || MV_CHART_PATTERN.test(name)) continue;

        const rawSongs = asArray(rec.songs);
        // 过滤预览歌曲全部 id === 0 的异常榜（如 Global-K Chart、畅销专辑、MV榜等）
        if (rawSongs.length > 0 && rawSongs.every((s) => asNumber(asRecord(s).id, 0) === 0)) {
          continue;
        }

        const previewTracks: RankingPreviewTrack[] = rawSongs
          .slice(0, 3)
          .map((s, idx) => {
            const track = asRecord(s);
            const title = asText(track.name || track.title);
            const artist = asText(track.singer_name);
            const rank = asNumber(track.rank, idx + 1);
            return title ? { rank, title, artist } : null;
          })
          .filter((t): t is RankingPreviewTrack => Boolean(t));

        const cleanedIntro = cleanQqIntro(rec.intro);
        const frontCover = normalizeHttpUrl(rec.front_pic_url || rec.head_pic_url);
        const headCover = normalizeHttpUrl(rec.head_pic_url || rec.front_pic_url);
        const firstSongCover = normalizeHttpUrl(asRecord(rawSongs[0]).cover);
        items.push({
          source: "qq",
          id: topId,
          name,
          updateText: asText(rec.period || rec.update_time),
          playCountText: formatPlayCount(rec.listen_num),
          coverUrl: isPeakGroup ? (firstSongCover || frontCover) : frontCover,
          cardCoverUrl: headCover,
          totalCount: asNumber(rec.total_num, 0),
          ...(cleanedIntro ? { intro: cleanedIntro } : {}),
          previewTracks,
        });
      }

      if (items.length > 0) {
        sections.push({
          key: `qq_${groupId || groupTitle}`,
          title: groupTitle,
          displayMode: isPeakGroup ? "wide" : "grid",
          items,
        });
      }
    }

    return { source: "qq", sections };
  }

  async function getRankingHub(
    source: RankingSource,
    forceRefresh = false,
  ): Promise<RankingHubData> {
    return cache.load(
      "rankingMedium",
      `ranking|${source}`,
      ["hub"],
      (value) => value.sections.length > 0,
      async () => {
        if (source === "kg") return fetchKgHub();
        if (source === "wy") return fetchWyHub();
        return fetchQqHub();
      },
      (value) => value,
      true,
      forceRefresh,
    );
  }

  async function getRankingDetail(params: {
    source: RankingSource;
    id: string;
    secondaryId?: number;
    page?: number;
    pageSize?: number;
    updateText?: string;
    updateCycleSec?: number;
    isHistoricalVol?: boolean;
    forceRefresh?: boolean;
  }): Promise<RankingDetailPage> {
    const page = Math.max(1, Math.floor(params.page ?? 1));
    const pageSize = Math.max(1, Math.min(100, Math.floor(params.pageSize ?? 30)));
    const operation = resolveRankingDetailCacheOperation(
      params.source,
      params.updateText,
      params.updateCycleSec ?? 0,
      Boolean(params.isHistoricalVol),
    );

    return cache.load(
      operation,
      `ranking|${params.source}`,
      ["detail", params.id, params.secondaryId ?? null, page, pageSize],
      (value) => value.tracks.length > 0,
      async () => {
        if (params.source === "kg") {
          const baseUrl = await transport.getKgBaseUrl();
          const url = buildUrl(baseUrl, "/rank/audio", {
            rankid: params.id,
            rank_cid: params.secondaryId,
            page,
            pagesize: pageSize,
          });
          const res = await requestKgChecked(url);
          const data = asRecord(res.data);
          const rawList = asArray(data.songlist);
          const total = asNumber(data.total, asNumber(res.total, rawList.length));

          let issueText: string | undefined;
          let updateText: string | undefined;
          const tracks: RankingTrackItem[] = [];

          rawList.forEach((raw, idx) => {
            const mapped = mapKgRankAudioSong(raw);
            if (!mapped) return;
            if (!issueText && mapped.issue) issueText = `第${mapped.issue}期`;
            if (!updateText && mapped.publishDate) updateText = mapped.publishDate.slice(0, 10);
            tracks.push({
              rank: mapped.rank ?? (page - 1) * pageSize + idx + 1,
              song: mapped.song,
            });
          });

          return {
            total,
            hasMore: page * pageSize < total && rawList.length > 0,
            tracks,
            ...(issueText ? { issueText } : {}),
            ...(updateText ? { updateText } : {}),
          };
        }

        if (params.source === "wy") {
          const baseUrl = await transport.getWyBaseUrl();
          const url = buildUrl(baseUrl, "/top/list", {
            id: params.id,
          });
          const res = await requestWyChecked(url);
          const playlist = asRecord(res.playlist);
          const rawTracks = asArray(playlist.tracks);
          const tracks: RankingTrackItem[] = [];

          rawTracks.forEach((raw, idx) => {
            const song = mapWyRankingSong(raw);
            if (song) {
              tracks.push({ rank: idx + 1, song });
            }
          });

          const updateTime = asNumber(playlist.updateTime, 0);
          const updateText =
            asText(playlist.updateFrequency) || (updateTime > 0 ? formatDateFromMs(updateTime) : "");
          const playCountText = formatPlayCount(playlist.playCount);
          const coverUrl = normalizeHttpUrl(playlist.coverImgUrl);
          const intro = cleanMultilineText(playlist.description);

          return {
            total: tracks.length,
            hasMore: false,
            tracks,
            ...(asText(playlist.name) ? { titleDetail: asText(playlist.name) } : {}),
            ...(updateText ? { updateText } : {}),
            ...(playCountText ? { playCountText } : {}),
            ...(coverUrl ? { coverUrl } : {}),
            ...(intro ? { intro } : {}),
          };
        }

        // QQ
        const baseUrl = await transport.getQqBaseUrl();
        const url = buildQqUrl(baseUrl, `/top/${encodeURIComponent(params.id)}/detail`, {
          num: pageSize,
          page,
        });
        const res = await requestQqChecked(url);
        const data = asRecord(res.data);
        const info = asRecord(data.info);
        const rawSongs = asArray(data.songs);
        const offset = (page - 1) * pageSize;

        const tracks: RankingTrackItem[] = [];
        rawSongs.forEach((raw, idx) => {
          const song = mapQqRankingSong(raw);
          if (song) {
            tracks.push({ rank: offset + idx + 1, song });
          }
        });

        const total = asNumber(info.total_num, rawSongs.length);
        const intro = cleanQqIntro(info.intro);
        const coverUrl = normalizeHttpUrl(info.head_pic_url || info.front_pic_url);
        const updateText = asText(info.period || info.update_time);
        const playCountText = formatPlayCount(info.listen_num);

        return {
          total,
          hasMore: offset + rawSongs.length < total && rawSongs.length > 0,
          tracks,
          ...(asText(info.title_detail) ? { titleDetail: asText(info.title_detail) } : {}),
          ...(updateText ? { updateText } : {}),
          ...(playCountText ? { playCountText } : {}),
          ...(coverUrl ? { coverUrl } : {}),
          ...(intro ? { intro } : {}),
        };
      },
      (value) => value,
      true,
      Boolean(params.forceRefresh),
    );
  }

  async function getKgRankingVols(params: {
    rankId: string;
    rankCid?: number;
    forceRefresh?: boolean;
  }): Promise<RankingVolOption[]> {
    return cache.load(
      "rankingSlow",
      "ranking|kg",
      ["kg_vols", params.rankId, params.rankCid ?? null],
      (value) => value.length > 0,
      async () => {
        const baseUrl = await transport.getKgBaseUrl();
        const url = buildUrl(baseUrl, "/rank/vol", {
          rankid: params.rankId,
          rank_cid: params.rankCid,
        });
        const res = await requestKgChecked(url);
        const yearGroups = asArray(asRecord(res.data).info);
        const options: RankingVolOption[] = [];

        for (const rawGroup of yearGroups) {
          const group = asRecord(rawGroup);
          const year = asNumber(group.year, 0);
          for (const rawVol of asArray(group.vols)) {
            const vol = asRecord(rawVol);
            const volId = asNumber(vol.volid, 0);
            if (volId <= 0) continue;
            const label =
              asText(vol.volname) || asText(vol.voltitle) || asText(vol.outer_text) || String(volId);
            options.push({
              year,
              volId,
              label,
              publishTime: asText(vol.voltime),
            });
          }
        }

        return options;
      },
      (value) => value,
      true,
      Boolean(params.forceRefresh),
    );
  }

  async function getKgNewSongs(params: {
    tab: KgNewSongTab;
    page?: number;
    pageSize?: number;
    forceRefresh?: boolean;
  }): Promise<RankingTrackItem[]> {
    const tab = params.tab || "all";
    const page = Math.max(1, Math.floor(params.page ?? 1));
    const pageSize = Math.max(1, Math.min(100, Math.floor(params.pageSize ?? 30)));
    return cache.load(
      "rankingFast",
      "ranking|kg",
      ["kg_new_songs", tab, page, pageSize],
      (value) => value.length > 0,
      async () => {
        const baseUrl = await transport.getKgBaseUrl();
        const url = buildUrl(baseUrl, "/top/song", {
          tab,
          page,
          pagesize: pageSize,
        });
        const res = await requestKgChecked(url);
        // 分页越界时 KG /top/song 的 data 会变为 {}，必须先做数组校验
        if (!Array.isArray(res.data)) {
          return [];
        }

        const tracks: RankingTrackItem[] = [];
        res.data.forEach((raw, idx) => {
          const mapped = mapKgRankAudioSong(raw);
          if (!mapped) return;
          tracks.push({
            rank: mapped.rank ?? (page - 1) * pageSize + idx + 1,
            song: mapped.song,
          });
        });
        return tracks;
      },
      (value) => value,
      true,
      Boolean(params.forceRefresh),
    );
  }

  async function getWyNewSongs(params: {
    type?: WyNewSongArea;
    forceRefresh?: boolean;
  }): Promise<RankingTrackItem[]> {
    const type = params.type ?? 0;
    return cache.load(
      "rankingFast",
      "ranking|wy",
      ["wy_new_songs", type],
      (value) => value.length > 0,
      async () => {
        const baseUrl = await transport.getWyBaseUrl();
        const url = buildUrl(baseUrl, "/top/song", {
          type,
        });
        const res = await requestWyChecked(url);
        const tracks: RankingTrackItem[] = [];
        asArray(res.data).forEach((raw, idx) => {
          const song = mapWyRankingSong(raw);
          if (song) {
            tracks.push({ rank: idx + 1, song });
          }
        });
        return tracks;
      },
      (value) => value,
      true,
      Boolean(params.forceRefresh),
    );
  }

  async function getWyRankingArtists(forceRefresh = false): Promise<RankingArtistItem[]> {
    return cache.load(
      "rankingSlow",
      "ranking|wy",
      ["wy_artists"],
      (value) => value.length > 0,
      async () => {
        const baseUrl = await transport.getWyBaseUrl();
        const url = buildUrl(baseUrl, "/toplist/artist", {
          type: 1,
        });
        const res = await requestWyChecked(url);
        return mapWyArtistList(asArray(asRecord(res.list).artists));
      },
      (value) => value,
      true,
      forceRefresh,
    );
  }

  return {
    getRankingHub,
    getRankingDetail,
    getKgRankingVols,
    getKgNewSongs,
    getWyNewSongs,
    getWyRankingArtists,
    getWyNewAlbumsCatalog,
    getWyNewAlbums,
  };
}

const defaultRankingService = createRankingService({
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
  // 公共排行榜不附带账号 Cookie / 凭证，确保公共缓存严格无账号态污染
  requestKg: <T>(url: string) => requestSignedGateway<T>(url),
  requestWy: <T>(url: string) => requestSignedGateway<T>(url),
  requestQq: <T>(url: string) => requestSignedGateway<T>(url),
  now: () => Date.now(),
  cache: publicRequestCache,
});

export const {
  getRankingHub,
  getRankingDetail,
  getKgRankingVols,
  getKgNewSongs,
  getWyNewSongs,
  getWyRankingArtists,
  getWyNewAlbumsCatalog,
  getWyNewAlbums,
} = defaultRankingService;
