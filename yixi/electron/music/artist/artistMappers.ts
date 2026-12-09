import {
  artistKey,
  createArtistRef,
  isValidAlbumId,
  isValidArtistId,
  type ArtistAlbum,
  type ArtistAlbumDetail,
  type ArtistAttribute,
  type ArtistBiographySection,
  type ArtistDetail,
  type ArtistPage,
  type ArtistRef,
  type ArtistSource,
  type ArtistStats,
  type ArtistSummary,
} from "../../../src/types/artist";
import type { Song } from "../../../src/types/song";
import { mapQqSearchTrack } from "../qqSearchAdapter";

type JsonRecord = Record<string, unknown>;

const HIGHLIGHT_TAG_RE = /<\/?em[^>]*>/gi;
const KG_HASH_RE = /^[A-Fa-f0-9]{32}$/;
const POSITIVE_INT_STR_RE = /^[1-9][0-9]{0,19}$/;
const MAX_QQ_WIKI_XML_CHARS = 2_000_000;
const FORBIDDEN_XML_DECL_RE = /<!\s*(?:DOCTYPE|ENTITY)\b/i;

export function asRecord(value: unknown): JsonRecord | null {
  return value && typeof value === "object" && !Array.isArray(value)
    ? (value as JsonRecord)
    : null;
}

export function asRecordArray(value: unknown): JsonRecord[] {
  if (!Array.isArray(value)) return [];
  return value.filter((item): item is JsonRecord => Boolean(asRecord(item)));
}

export function readStr(row: JsonRecord | null | undefined, key: string): string | null {
  if (!row) return null;
  const raw = row[key];
  if (typeof raw === "string") {
    const trimmed = raw.trim();
    return trimmed && trimmed.toLowerCase() !== "null" ? trimmed : null;
  }
  if (typeof raw === "number" && Number.isFinite(raw)) {
    return String(raw);
  }
  return null;
}

export function readCount(row: JsonRecord | null | undefined, key: string): number | null {
  if (!row) return null;
  const raw = row[key];
  if (typeof raw === "number") {
    return Number.isSafeInteger(raw) && raw >= 0 ? raw : null;
  }
  if (typeof raw === "string") {
    const trimmed = raw.trim();
    if (!/^\d+$/.test(trimmed)) return null;
    const parsed = Number(trimmed);
    return Number.isSafeInteger(parsed) && parsed >= 0 ? parsed : null;
  }
  return null;
}

export function readFlag(row: JsonRecord | null | undefined, key: string): boolean | null {
  if (!row) return null;
  const raw = row[key];
  if (typeof raw === "boolean") return raw;
  if (typeof raw === "number") return raw === 1 ? true : raw === 0 ? false : null;
  if (typeof raw === "string") {
    const lower = raw.trim().toLowerCase();
    if (lower === "true" || lower === "1") return true;
    if (lower === "false" || lower === "0") return false;
  }
  return null;
}

export function readStrings(row: JsonRecord | null | undefined, key: string): string[] {
  if (!row || !Array.isArray(row[key])) return [];
  const result: string[] = [];
  for (const item of row[key] as unknown[]) {
    if (typeof item === "string") {
      const trimmed = item.trim();
      if (trimmed) result.push(trimmed);
    }
  }
  return result;
}

export function stripHighlight(raw: string | null | undefined): string | null {
  if (!raw) return null;
  const cleaned = raw.replace(HIGHLIGHT_TAG_RE, "").trim();
  return cleaned || null;
}

export function normalizeCoverUrl(url: string | null | undefined): string | null {
  if (!url) return null;
  const trimmed = url.trim();
  if (!trimmed) return null;
  if (trimmed.startsWith("//")) return `https:${trimmed}`;
  if (trimmed.startsWith("http://")) return `https://${trimmed.slice("http://".length)}`;
  if (trimmed.startsWith("https://")) return trimmed;
  return null;
}

export function qqAvatarUrl(mid: string): string {
  return `https://y.gtimg.cn/music/photo_new/T001R300x300M000${mid}.jpg`;
}

export function qqAlbumCoverUrl(mid: string): string {
  return `https://y.gtimg.cn/music/photo_new/T002R300x300M000${mid}.jpg`;
}

export function checkArtistEnvelope(source: ArtistSource, raw: unknown): JsonRecord {
  const root = asRecord(raw);
  if (!root) throw new Error("歌手接口响应格式无效");

  let body = root;
  if ("success" in root) {
    if (readFlag(root, "success") !== true || readCount(root, "code") !== 0) {
      throw new Error(readStr(root, "msg") || "音源接口请求失败");
    }
    const unwrapped = asRecord(root.data);
    if (!unwrapped) throw new Error("音源响应为空");
    body = unwrapped;
  }

  const ok =
    source === "kg"
      ? readCount(body, "status") === 1 && (readCount(body, "error_code") ?? 0) === 0
      : source === "wy"
        ? readCount(body, "code") === 200
        : readCount(body, "code") === 0;

  if (!ok) {
    throw new Error(
      readStr(body, "error_msg") ||
        readStr(body, "errmsg") ||
        readStr(body, "msg") ||
        readStr(body, "message") ||
        "歌手接口请求失败",
    );
  }
  return body;
}

export function mapArtistSummary(source: ArtistSource, raw: unknown): ArtistSummary | null {
  const row = asRecord(raw);
  if (!row) return null;

  let ref: ArtistRef | null = null;
  let stats: ArtistStats = {};

  if (source === "kg") {
    ref = createArtistRef(
      "kg",
      readStr(row, "AuthorId") ?? readStr(row, "author_id"),
      stripHighlight(readStr(row, "AuthorName") ?? readStr(row, "author_name")),
      normalizeCoverUrl(readStr(row, "Avatar") ?? readStr(row, "sizable_avatar")),
    );
    stats = {
      songCount: readCount(row, "AudioCount") ?? readCount(row, "song_count"),
      albumCount: readCount(row, "AlbumCount") ?? readCount(row, "album_count"),
      fanCount: readCount(row, "FansNum") ?? readCount(row, "fansnums"),
    };
  } else if (source === "wy") {
    ref = createArtistRef(
      "wy",
      readStr(row, "id"),
      stripHighlight(readStr(row, "name")),
      normalizeCoverUrl(
        readStr(row, "avatar") ??
          readStr(row, "img1v1Url") ??
          readStr(row, "picUrl") ??
          readStr(row, "cover"),
      ),
    );
    stats = {
      songCount: readCount(row, "musicSize"),
      albumCount: readCount(row, "albumSize"),
      fanCount: readCount(row, "fansSize") ?? readCount(row, "fansCount"),
    };
  } else {
    const mid = readStr(row, "mid");
    if (!mid) return null;
    ref = createArtistRef(
      "qq",
      mid,
      stripHighlight(readStr(row, "name") ?? readStr(row, "title")),
      normalizeCoverUrl(readStr(row, "pic") ?? readStr(row, "singer_pic")) ?? qqAvatarUrl(mid),
    );
    stats = {
      songCount: readCount(row, "song_num"),
      albumCount: readCount(row, "album_num"),
      fanCount: null,
    };
  }

  if (!ref) return null;
  const aliases = Array.from(new Set([...readStrings(row, "alias"), ...readStrings(row, "aliases")]));
  return {
    ref,
    aliases,
    stats,
    heat: readCount(row, "Heat") ?? readCount(row, "heat"),
  };
}

export function mapArtistDetail(
  source: ArtistSource,
  expectedId: string,
  body: JsonRecord,
): ArtistDetail {
  if (!isValidArtistId(source, expectedId)) {
    throw new Error("歌手标识无效");
  }

  if (source === "kg") {
    const data = asRecord(body.data);
    const summary = mapArtistSummary("kg", data);
    if (!data || !summary || summary.ref.id !== expectedId) {
      throw new Error("歌手信息不完整");
    }
    const sections: ArtistBiographySection[] = [];
    for (const row of asRecordArray(data.long_intro)) {
      const content = readStr(row, "content");
      if (content) {
        sections.push({ title: readStr(row, "title"), text: content });
      }
    }
    return {
      summary,
      coverUrl: summary.ref.avatarUrl ?? null,
      birthday: readStr(data, "birthday"),
      region: null,
      intro: readStr(data, "intro"),
      sections,
      capabilities: { roles: ["sing"], honours: true, similar: false },
    };
  }

  if (source === "wy") {
    const artist = asRecord(asRecord(body.data)?.artist);
    const summary = mapArtistSummary("wy", artist);
    if (!artist || !summary || summary.ref.id !== expectedId) {
      throw new Error("歌手信息不完整");
    }
    return {
      summary,
      coverUrl: normalizeCoverUrl(readStr(artist, "cover")) ?? summary.ref.avatarUrl ?? null,
      birthday: null,
      region: null,
      intro: readStr(artist, "briefDesc"),
      sections: [],
      capabilities: { roles: ["sing"], honours: false, similar: true },
    };
  }

  const data = asRecord(body.data);
  const singer = asRecord(data?.singer);
  const baseInfo = asRecord(data?.base_info);
  const summary = mapArtistSummary("qq", singer);
  if (!data || !singer || !summary || summary.ref.id !== expectedId) {
    throw new Error("歌手信息不完整");
  }
  const avatar = normalizeCoverUrl(readStr(baseInfo, "avatar")) ?? summary.ref.avatarUrl;
  return {
    summary: {
      ...summary,
      ref: {
        ...summary.ref,
        ...(avatar ? { avatarUrl: avatar } : {}),
      },
    },
    coverUrl: normalizeCoverUrl(readStr(baseInfo, "background_image")) ?? avatar ?? null,
    birthday: null,
    region: null,
    intro: null,
    sections: [],
    capabilities: { roles: ["sing"], honours: true, similar: true },
  };
}

export function mapArtistSong(source: ArtistSource, raw: unknown): Song | null {
  const row = asRecord(raw);
  if (!row) return null;

  if (source === "kg") return mapKgArtistSong(row);
  if (source === "wy") return mapWyArtistSong(row);
  const target = asRecord(row.song_info) ?? asRecord(row.song) ?? row;
  const mapped = mapQqSearchTrack(target);
  if (!mapped) return null;
  return {
    id: mapped.id,
    urlParam: mapped.urlParam,
    name: mapped.name,
    singer: mapped.singer,
    album: mapped.album,
    cover: mapped.cover,
    duration: mapped.durationMs,
    durationMs: mapped.durationMs,
    source: "qq",
    playable: true,
    ...(mapped.musicServiceExtra ? { musicServiceExtra: mapped.musicServiceExtra } : {}),
    ...(mapped.artists?.length ? { artists: mapped.artists } : {}),
  };
}

function mapKgArtistSong(row: JsonRecord): Song | null {
  const info = asRecord(row.audio_info) ?? row;
  const base = asRecord(row.base) ?? row;
  const album = asRecord(row.album_info);

  const hash =
    readStr(info, "hash") ??
    readStr(info, "hash_128") ??
    readStr(row, "hash") ??
    readStr(row, "FileHash");
  if (!hash || !KG_HASH_RE.test(hash)) return null;

  const urlParam =
    readStr(info, "hash_flac") ??
    readStr(info, "hash_320") ??
    readStr(info, "hash_128") ??
    hash;

  const authorRefs: ArtistRef[] = [];
  const seen = new Set<string>();
  for (const authorEntry of asRecordArray(row.authors)) {
    const author = asRecord(authorEntry.base) ?? authorEntry;
    const ref = createArtistRef(
      "kg",
      readStr(author, "author_id"),
      readStr(author, "author_name"),
      normalizeCoverUrl(readStr(author, "avatar")),
    );
    if (!ref) continue;
    const key = artistKey(ref.source, ref.id);
    if (seen.has(key)) continue;
    seen.add(key);
    authorRefs.push(ref);
  }
  if (!authorRefs.length) {
    const fallbackRef = createArtistRef(
      "kg",
      readStr(base, "author_id") ?? readStr(row, "author_id"),
      readStr(base, "author_name") ?? readStr(row, "author_name"),
    );
    if (fallbackRef) authorRefs.push(fallbackRef);
  }

  const singer =
    readStr(base, "author_name") ??
    readStr(row, "author_name") ??
    authorRefs.map((ref) => ref.name).join(" / ");
  const rawName =
    readStr(base, "audio_name") ??
    readStr(base, "songname") ??
    readStr(base, "song_name") ??
    readStr(row, "audio_name") ??
    readStr(row, "songname") ??
    readStr(base, "filename");
  if (!rawName) return null;

  const prefix = singer ? `${singer} - ` : "";
  const name = prefix && rawName.startsWith(prefix) ? rawName.slice(prefix.length).trim() || rawName : rawName;

  const durationRaw =
    readCount(info, "timelength") ??
    readCount(info, "duration") ??
    readCount(info, "duration_128") ??
    readCount(row, "timelength") ??
    0;
  const durationMs = durationRaw > 6000 ? durationRaw : durationRaw * 1000;

  const cover =
    normalizeCoverUrl(
      readStr(album, "cover") ??
        readStr(row, "sizable_cover") ??
        readStr(row, "cover"),
    ) ?? "";
  const rawMixId = readStr(base, "album_audio_id") ?? readStr(row, "album_audio_id");
  const kgMixSongId = rawMixId && POSITIVE_INT_STR_RE.test(rawMixId) ? rawMixId : undefined;

  return {
    id: hash,
    urlParam,
    name,
    singer,
    album: readStr(album, "album_name") ?? readStr(row, "album_name") ?? "",
    cover,
    duration: durationMs,
    durationMs,
    url: "",
    source: "kg",
    playable: true,
    ...(kgMixSongId ? { kgMixSongId } : {}),
    ...(authorRefs.length ? { artists: authorRefs } : {}),
  };
}

function mapWyArtistSong(row: JsonRecord): Song | null {
  const id = readStr(row, "id");
  const name = readStr(row, "name");
  if (!id || !POSITIVE_INT_STR_RE.test(id) || !name) return null;

  const arList = asRecordArray(row.ar).length ? asRecordArray(row.ar) : asRecordArray(row.artists);
  const artists: ArtistRef[] = [];
  const seen = new Set<string>();
  const singerNames: string[] = [];
  for (const ar of arList) {
    const arName = readStr(ar, "name");
    if (arName) singerNames.push(arName);
    const ref = createArtistRef("wy", readStr(ar, "id"), arName);
    if (ref && !seen.has(artistKey(ref.source, ref.id))) {
      seen.add(artistKey(ref.source, ref.id));
      artists.push(ref);
    }
  }

  const al = asRecord(row.al) ?? asRecord(row.album);
  const cover = normalizeCoverUrl(readStr(al, "picUrl")) ?? "";
  const rawDuration = readCount(row, "dt") ?? readCount(row, "duration") ?? 0;
  const durationMs = rawDuration > 6000 ? rawDuration : rawDuration * 1000;
  const fee = readCount(row, "fee");

  return {
    id,
    urlParam: id,
    name,
    singer: singerNames.join("、"),
    album: readStr(al, "name") ?? "",
    cover,
    duration: durationMs,
    durationMs,
    url: "",
    source: "wy",
    playable: true,
    vip: fee === 1 || fee === 4 || fee === 8,
    ...(artists.length ? { artists } : {}),
  };
}

export function mapArtistAlbum(source: ArtistSource, raw: unknown): ArtistAlbum | null {
  const row = asRecord(raw);
  if (!row) return null;

  const id =
    source === "kg"
      ? readStr(row, "album_id")
      : source === "wy"
        ? readStr(row, "id")
        : readStr(row, "mid") ?? readStr(row, "albumMid") ?? readStr(row, "id");
  if (!id || !isValidAlbumId(source, id)) return null;

  const title = stripHighlight(
    readStr(row, "album_name") ??
      readStr(row, "name") ??
      readStr(row, "title") ??
      readStr(row, "albumName"),
  );
  if (!title) return null;

  const coverUrl =
    source === "kg"
      ? normalizeCoverUrl(readStr(row, "sizable_cover") ?? readStr(row, "cover"))
      : source === "wy"
        ? normalizeCoverUrl(readStr(row, "picUrl"))
        : normalizeCoverUrl(readStr(row, "pic") ?? readStr(row, "cover")) ?? qqAlbumCoverUrl(id);

  let releaseDate =
    readStr(row, "publish_date") ??
    readStr(row, "time_public") ??
    readStr(row, "publishDate");
  if (!releaseDate) {
    const publishTime = readCount(row, "publishTime");
    if (publishTime && publishTime > 0) {
      releaseDate = formatShanghaiDate(publishTime);
    }
  }

  const trackCount =
    readCount(row, "total_num") ??
    readCount(row, "song_count") ??
    readCount(row, "audio_count") ??
    readCount(row, "size");

  const artistRows = [...asRecordArray(row.authors), ...asRecordArray(row.artists), ...asRecordArray(row.singers)];
  if (!artistRows.length && asRecord(row.artist)) {
    artistRows.push(asRecord(row.artist)!);
  }
  const artists: ArtistRef[] = [];
  const seen = new Set<string>();
  for (const ar of artistRows) {
    const summary = mapArtistSummary(source, ar);
    if (summary && !seen.has(artistKey(summary.ref.source, summary.ref.id))) {
      seen.add(artistKey(summary.ref.source, summary.ref.id));
      artists.push(summary.ref);
    }
  }

  return {
    source,
    id,
    title,
    coverUrl,
    releaseDate,
    trackCount,
    artists,
  };
}

export function mapArtistAlbumDetail(
  source: ArtistSource,
  albumId: string,
  body: JsonRecord,
  fallback?: ArtistAlbum | null,
): ArtistAlbumDetail {
  let data: JsonRecord | null = null;
  let extraSingers: JsonRecord[] = [];

  if (source === "kg") {
    data = asRecordArray(body.data)[0] ?? asRecord(body.data);
  } else if (source === "wy") {
    data = asRecord(body.album);
  } else {
    const outer = asRecord(body.data);
    data = asRecord(outer?.album) ?? asRecord(outer?.basic_info) ?? asRecord(outer?.album_info) ?? outer;
    extraSingers = asRecordArray(outer?.singers);
  }

  if (!data) throw new Error("专辑详情响应为空");

  const enriched =
    extraSingers.length && !Array.isArray(data.singers)
      ? { ...data, singers: extraSingers }
      : data;
  const mapped = mapArtistAlbum(source, enriched);
  const album =
    mapped && mapped.id === albumId
      ? mapped
      : fallback && fallback.source === source && fallback.id === albumId
        ? fallback
        : null;
  if (!album) throw new Error("专辑详情不匹配");

  const description =
    readStr(data, "intro") ??
    readStr(data, "description") ??
    readStr(data, "desc") ??
    readStr(data, "briefDesc");
  return { album, description };
}

/**
 * 安全解析 QQ 百科 XML：严格拒绝 DTD / ENTITY 声明，限制输入长度，
 * 仅提取 <desc> 内的 CDATA 或纯文本，不执行任何外部实体或脚本。
 */
export function parseQqWikiXmlSafe(xml: unknown): string | null {
  if (typeof xml !== "string") return null;
  if (!xml.trim() || xml.length > MAX_QQ_WIKI_XML_CHARS) return null;
  if (FORBIDDEN_XML_DECL_RE.test(xml)) {
    throw new Error("QQ 百科 XML 包含被禁止的 DTD/ENTITY 声明");
  }
  const cdataMatch = /<desc>\s*<!\[CDATA\[([\s\S]*?)\]\]>\s*<\/desc>/i.exec(xml);
  if (cdataMatch?.[1]) {
    const text = cdataMatch[1].trim();
    return text || null;
  }
  const plainMatch = /<desc>([\s\S]*?)<\/desc>/i.exec(xml);
  if (plainMatch?.[1]) {
    const cleaned = plainMatch[1]
      .replace(/<[^>]+>/g, "")
      .replace(/&lt;/g, "<")
      .replace(/&gt;/g, ">")
      .replace(/&quot;/g, "\"")
      .replace(/&#39;|&apos;/g, "'")
      .replace(/&amp;/g, "&")
      .trim();
    return cleaned || null;
  }
  return null;
}

export function extractQqDescBiography(
  body: JsonRecord,
  expectedMid: string,
): { summary: string | null; attributes: ArtistAttribute[] } {
  const data = asRecord(body.data);
  if (!data) throw new Error("歌手简介为空");
  const row = asRecordArray(data.singer_list).find(
    (entry) => readStr(asRecord(entry.basic_info), "mid") === expectedMid,
  );
  if (!row) throw new Error("歌手简介不匹配");

  const info = asRecord(row.ex_info);
  const attributes: ArtistAttribute[] = [];
  const foreignName = readStr(info, "foreign_name");
  if (foreignName) attributes.push({ label: "外文名", value: foreignName });
  const birthday = readStr(info, "birthday");
  if (birthday) attributes.push({ label: "生日", value: birthday });
  const area = readStr(info, "area");
  if (area) attributes.push({ label: "地区", value: area });

  let wikiSummary: string | null = null;
  try {
    wikiSummary = parseQqWikiXmlSafe(row.wiki);
  } catch {
    wikiSummary = null;
  }
  return {
    summary: wikiSummary ?? readStr(info, "desc"),
    attributes,
  };
}

export function extractKgHonours(body: JsonRecord): string[] {
  const rows = asRecordArray(asRecord(body.data)?.info_list);
  const seen = new Set<string>();
  const result: string[] = [];
  for (const row of rows) {
    const title = readStr(row, "media_name");
    if (title && !seen.has(title)) {
      seen.add(title);
      result.push(title);
    }
  }
  return result;
}

export function extractQqWikiHonours(body: JsonRecord): string[] {
  const tabs = asRecordArray(asRecord(body.data)?.introduction_tab);
  const seen = new Set<string>();
  const result: string[] = [];
  for (const tab of tabs) {
    for (const achievement of asRecordArray(tab.ArtistAchievementList)) {
      for (const award of asRecordArray(achievement.Awards)) {
        const title = readStr(award, "Title");
        if (title && !seen.has(title)) {
          seen.add(title);
          result.push(title);
        }
      }
    }
  }
  return result;
}

export function mapListChecked<T>(
  raw: JsonRecord[],
  mapper: (row: JsonRecord) => T | null,
): T[] {
  const items: T[] = [];
  for (const row of raw) {
    const mapped = mapper(row);
    if (mapped !== null) items.push(mapped);
  }
  if (raw.length > 0 && items.length === 0) {
    throw new Error("接口数据格式无效");
  }
  return items;
}

export function dedupeBy<T>(items: T[], keyOf: (item: T) => string): T[] {
  const seen = new Set<string>();
  const result: T[] = [];
  for (const item of items) {
    const key = keyOf(item);
    if (seen.has(key)) continue;
    seen.add(key);
    result.push(item);
  }
  return result;
}

export function buildArtistPage<T>(
  source: ArtistSource,
  cursor: number,
  pageSize: number,
  rawCount: number,
  total: number | null,
  items: T[],
  explicitMore: boolean | null,
): ArtistPage<T> {
  const consumed = source === "wy" ? cursor + rawCount : (cursor - 1) * pageSize + rawCount;
  const next = source === "wy" ? cursor + rawCount : cursor + 1;
  const inferredMore =
    explicitMore !== null
      ? explicitMore
      : total !== null
        ? consumed < total
        : rawCount >= pageSize;
  const hasMore = rawCount > 0 && inferredMore;
  return {
    items,
    total,
    hasMore,
    nextKey: hasMore ? String(next) : null,
  };
}

export function parseCursor(source: ArtistSource, nextKey?: string | null): number {
  const min = source === "wy" ? 0 : 1;
  if (!nextKey || !/^\d+$/.test(nextKey.trim())) return min;
  const parsed = Number(nextKey.trim());
  return Number.isSafeInteger(parsed) && parsed >= min ? parsed : min;
}

function formatShanghaiDate(ms: number): string {
  const shanghaiMs = ms + 8 * 3600 * 1000;
  const d = new Date(shanghaiMs);
  const yyyy = d.getUTCFullYear();
  const mm = String(d.getUTCMonth() + 1).padStart(2, "0");
  const dd = String(d.getUTCDate()).padStart(2, "0");
  return `${yyyy}-${mm}-${dd}`;
}
