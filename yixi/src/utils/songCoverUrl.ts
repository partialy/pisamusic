
type SongCoverInput = {
  source?: string;
  cover?: string;
  coverSize?: unknown;
  picUrl?: string;
  coverUrl?: string;
  coverImgUrl?: string;
  imgurl?: string;
  img1v1Url?: string;
  album?: unknown;
  al?: unknown;
};

export const COVER_SIZES = [1024, 720, 480, 240] as const;
export function normalizeCoverSize(size = 240) {
  return size <= 240 ? 240 : size <= 480 ? 480 : size <= 720 ? 720 : 1024;
}
// 仅识别已知 CDN 尺寸段，写入时保留模板，不迁移历史库。
export function normalizeCoverOriginal(source: string | undefined, url = ""): string {
  if ((source !== "kg" && source !== "kg-lite") || !url || url.includes("{size}")) return url;
  try {
    const parsed = new URL(url);
    if (!/(^|\.)(kugou\.com|kgimg\.com)$/i.test(parsed.hostname)) return url;
    return url.replace(/(\/(?:stdmusic(?:\/album)?|soft\/collection|custom|music))\/\d+(?=\/)/, "$1/{size}");
  } catch { return url; }
}

export function getKgImageUrl(url?: string, size = 240, fallback = "") {
  if (!url) return fallback;
  return normalizeCoverOriginal("kg", url).split("{size}").join(String(normalizeCoverSize(size)));
}

export function getWyCoverSizeUrl(url?: string, size: number | null = null, fallback = "") {
  if (!url) return fallback;
  try {
    const parsed = new URL(url);
    if (!/(^|\.)(music\.126\.net|music\.163\.com|126\.net)$/i.test(parsed.hostname)) return url;
    parsed.protocol = "https:";
    if (size) {
      const pixels = normalizeCoverSize(size);
      parsed.searchParams.delete("thumbnail");
      parsed.searchParams.set("param", `${pixels}y${pixels}`);
    }
    return parsed.toString();
  } catch { return url; }
}
export function getWyCoverUrl(item: SongCoverInput, fallback = "") {
  const album = asRecord(item.album);
  const al = asRecord(item.al);
  const legacy = asRecord(item.coverSize);
  const cover = item.cover || item.picUrl || item.coverUrl || item.coverImgUrl || item.imgurl || item.img1v1Url ||
    toStringValue(album?.picUrl) || toStringValue(al?.picUrl) || toStringValue(asRecord(al?.xInfo)?.picUrl) ||
    toStringValue(legacy?.xl) || toStringValue(legacy?.l) || toStringValue(legacy?.m) || toStringValue(legacy?.s);
  return {
    cover: cover || fallback,
    coverSize: {
      s: getWyCoverSizeUrl(cover, 240, fallback),
      m: getWyCoverSizeUrl(cover, 480, fallback),
      l: getWyCoverSizeUrl(cover, 720, fallback),
      xl: getWyCoverSizeUrl(cover, 1024, fallback),
    },
  };
}
export function getSongCoverUrl(song: SongCoverInput, size = 240, fallback = "") {
  if (song.source === "local") return fallback;
  const legacy = asRecord(song.coverSize);
  const rawCover = song.cover || toStringValue(legacy?.xl) || toStringValue(legacy?.l) || toStringValue(legacy?.m) || toStringValue(legacy?.s);
  const cover = rawCover.startsWith("//") ? `https:${rawCover}` : rawCover;
  if (song.source === "kg" || song.source === "kg-lite") return getKgImageUrl(cover, size, fallback);
  if (song.source === "wy") return getWyCoverSizeUrl(getWyCoverUrl({ ...song, cover }).cover, size, fallback);
  if (song.source === "kw") return getKwCoverSizeUrl(cover, size, fallback);
  if (song.source === "qq") return getQqCoverSizeUrl(cover, size, fallback);
  return cover || fallback;
}

export function getKwCoverSizeUrl(url?: string, size = 240, fallback = "") {
  if (!url) return fallback;
  const normalized = url.startsWith("//") ? `https:${url}` : url;
  const pixels = normalizeCoverSize(size);
  return normalized.replace(/(\/(?:wmvpic|star\/albumcover)\/)\d+(\/)/i, `$1${pixels}$2`);
}

export function getQqCoverSizeUrl(url?: string, size = 240, fallback = "") {
  if (!url) return fallback;
  const normalized = url.startsWith("//") ? `https:${url}` : url;
  const pixels = size <= 150 ? 150 : size <= 300 ? 300 : size <= 500 ? 500 : 800;
  return normalized.replace(
    /(\/music\/photo_new\/T002R)\d+x\d+(M000[A-Za-z0-9]+\.(?:jpg|png|webp))/i,
    `$1${pixels}x${pixels}$2`,
  );
}

export function getSongCoverCandidates(song: SongCoverInput, size = 1024): string[] {
  const sizes = song.source === "qq"
    ? ([800, 500, 300] as const).filter(value => value <= Math.max(size, 300))
    : COVER_SIZES.filter(value => value <= normalizeCoverSize(size));
  const candidates = sizes.map(value => getSongCoverUrl(song, value));
  const original = song.source === "wy" ? getWyCoverUrl(song).cover : song.cover;
  const normalizedOriginal = original?.startsWith("//") ? `https:${original}` : original;
  if (normalizedOriginal && !normalizedOriginal.includes("{size}")) candidates.push(normalizedOriginal);
  return [...new Set(candidates.filter(Boolean))];
}

const DYNAMIC_COVER_IMAGE_EXT_RE = /\.(?:jpe?g|png|webp|gif|bmp|avif|svg|ico|heic|heif)$/i;
const DYNAMIC_COVER_VIDEO_EXT_RE = /\.(?:mp4|m4v|webm|mov|ogv|ogg|m3u8|mkv)$/i;
const DYNAMIC_COVER_IMAGE_QUERY_RE = /(?:^|\/)(?:jpe?g|png|webp|gif|bmp|avif|svg|ico|heic|heif)$|^image\//i;
const DYNAMIC_COVER_VIDEO_QUERY_RE = /(?:^|\/)(?:mp4|m4v|webm|mov|ogv|ogg|m3u8|mkv)$|^video\//i;
const DYNAMIC_COVER_FORMAT_PARAMS = ["format", "mime", "type", "ext"] as const;

export function isDynamicCoverVideoUrl(url?: unknown): boolean {
  if (typeof url !== "string") return false;
  const trimmed = url.trim();
  if (!trimmed) return false;
  if (/^data:video\//i.test(trimmed)) return true;
  if (/^data:image\//i.test(trimmed)) return false;

  const candidate = trimmed.startsWith("//") ? `https:${trimmed}` : trimmed;
  let pathname = candidate.split(/[?#]/, 1)[0] || "";
  let searchParams: URLSearchParams | null = null;
  try {
    const parsed = new URL(candidate);
    if (parsed.protocol !== "http:" && parsed.protocol !== "https:" && parsed.protocol !== "file:") {
      return false;
    }
    pathname = parsed.pathname;
    searchParams = parsed.searchParams;
  } catch {
    if (/^[a-z][a-z0-9+.-]*:/i.test(trimmed)) return false;
  }

  if (DYNAMIC_COVER_IMAGE_EXT_RE.test(pathname)) return false;
  if (DYNAMIC_COVER_VIDEO_EXT_RE.test(pathname)) return true;

  if (searchParams) {
    for (const key of DYNAMIC_COVER_FORMAT_PARAMS) {
      const value = searchParams.get(key)?.trim();
      if (!value) continue;
      if (DYNAMIC_COVER_IMAGE_QUERY_RE.test(value)) return false;
      if (DYNAMIC_COVER_VIDEO_QUERY_RE.test(value)) return true;
    }
  }

  return false;
}

export function sanitizeDynamicCoverUrl(url?: unknown): string | undefined {
  if (!isDynamicCoverVideoUrl(url)) return undefined;
  return (url as string).trim();
}

function asRecord(value: unknown): Record<string, unknown> | undefined {
  if (value && typeof value === "object" && !Array.isArray(value)) {
    return value as Record<string, unknown>;
  }
  return undefined;
}

function toStringValue(value: unknown) {
  if (typeof value === "string") return value.trim();
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  return "";
}
