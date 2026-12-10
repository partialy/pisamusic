export type ArtistSource = "kg" | "wy" | "qq";

export const ARTIST_SOURCES: readonly ArtistSource[] = ["kg", "wy", "qq"];

export type ArtistRole =
  | "sing"
  | "composer"
  | "lyricist"
  | "arranger"
  | "producer"
  | "musician";

export type ArtistSongSort = "hot" | "latest";

export const ARTIST_ROLE_META: Record<ArtistRole, { label: string; qqPath: string }> = {
  sing: { label: "演唱", qqPath: "song" },
  composer: { label: "作曲", qqPath: "composer" },
  lyricist: { label: "作词", qqPath: "lyricist" },
  arranger: { label: "编曲", qqPath: "arranger" },
  producer: { label: "制作", qqPath: "producer" },
  musician: { label: "音乐人", qqPath: "musician" },
};

export const ARTIST_ROLES: readonly ArtistRole[] = [
  "sing",
  "composer",
  "lyricist",
  "arranger",
  "producer",
  "musician",
];

export interface ArtistRef {
  source: ArtistSource;
  id: string;
  name: string;
  avatarUrl?: string;
}

export interface ArtistStats {
  songCount?: number | null;
  albumCount?: number | null;
  fanCount?: number | null;
}

export interface ArtistSummary {
  ref: ArtistRef;
  aliases: string[];
  stats: ArtistStats;
  heat?: number | null;
}

export interface ArtistCapabilities {
  roles: ArtistRole[];
  honours: boolean;
  similar: boolean;
}

export interface ArtistBiographySection {
  title?: string | null;
  text: string;
}

export interface ArtistAttribute {
  label: string;
  value: string;
}

export interface ArtistDetail {
  summary: ArtistSummary;
  coverUrl?: string | null;
  birthday?: string | null;
  region?: string | null;
  intro?: string | null;
  sections: ArtistBiographySection[];
  capabilities: ArtistCapabilities;
}

export interface ArtistBiography {
  summary?: string | null;
  attributes: ArtistAttribute[];
  sections: ArtistBiographySection[];
  honours: string[];
  similarArtists: ArtistSummary[];
}

export interface ArtistAlbum {
  source: ArtistSource;
  id: string;
  title: string;
  coverUrl?: string | null;
  releaseDate?: string | null;
  trackCount?: number | null;
  artists: ArtistRef[];
}

export interface ArtistAlbumDetail {
  album: ArtistAlbum;
  description?: string | null;
}

export interface ArtistPage<T> {
  items: T[];
  total: number | null;
  hasMore: boolean;
  nextKey: string | null;
}

export interface FavoriteArtistItem {
  source: ArtistSource;
  artistId: string;
  name: string;
  avatarUrl: string;
  createdAt: number;
  updatedAt: number;
}

export interface ArtistSwitchResult {
  matched: boolean;
  detail?: ArtistDetail;
  candidates: ArtistSummary[];
  reason?: "no_exact_match" | "source_disabled";
}

export function isArtistSource(source: unknown): source is ArtistSource {
  return source === "kg" || source === "wy" || source === "qq";
}

export function isValidArtistId(source: ArtistSource, id: unknown): boolean {
  if (typeof id !== "string") return false;
  const trimmed = id.trim();
  if (!trimmed) return false;
  if (source === "kg" || source === "wy") {
    return /^[1-9][0-9]{0,19}$/.test(trimmed);
  }
  return /^[A-Za-z0-9]{10,32}$/.test(trimmed) && /[A-Za-z]/.test(trimmed);
}

export function isValidAlbumId(source: ArtistSource, id: unknown): boolean {
  if (!isArtistSource(source) || typeof id !== "string") return false;
  const trimmed = id.trim();
  return Boolean(trimmed && trimmed !== "0" && /^[A-Za-z0-9_-]{1,64}$/.test(trimmed));
}

export function normalizeArtistName(name: string): string {
  return name.normalize("NFKC").trim().replace(/\s+/g, " ").toLowerCase();
}

export function artistKey(source: ArtistSource, id: string): string {
  return `${source}:${id}`;
}

export function createArtistRef(
  source: unknown,
  id: unknown,
  name: unknown,
  avatarUrl?: unknown,
): ArtistRef | null {
  if (!isArtistSource(source)) return null;
  const rawId =
    typeof id === "number" && Number.isSafeInteger(id)
      ? String(id)
      : typeof id === "string"
        ? id.trim()
        : "";
  if (!isValidArtistId(source, rawId)) return null;
  const title = typeof name === "string" ? name.trim() : "";
  if (!title) return null;
  const avatar = typeof avatarUrl === "string" ? avatarUrl.trim() : "";
  return avatar ? { source, id: rawId, name: title, avatarUrl: avatar } : { source, id: rawId, name: title };
}

export function sanitizeArtistRefs(source: unknown, raw: unknown): ArtistRef[] | undefined {
  if (!isArtistSource(source) || !Array.isArray(raw)) return undefined;
  const seen = new Set<string>();
  const result: ArtistRef[] = [];
  for (const item of raw) {
    if (!item || typeof item !== "object" || Array.isArray(item)) continue;
    const entry = item as Record<string, unknown>;
    const itemSource: unknown = entry.source ?? source;
    if (itemSource !== source) continue;
    const ref = createArtistRef(source, entry.id, entry.name, entry.avatarUrl);
    if (!ref) continue;
    const key = artistKey(ref.source, ref.id);
    if (seen.has(key)) continue;
    seen.add(key);
    result.push(ref);
  }
  return result.length > 0 ? result : undefined;
}
