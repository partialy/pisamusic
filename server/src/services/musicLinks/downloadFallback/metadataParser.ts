import type { ArtistAliasResult, MatchArtist, TrackMatchMetadata } from "./metadataTypes";
import { PlaybackSourceNormalizer, type VersionToken } from "./normalizer";

export type MetadataParseResult<T> =
  | { ok: true; value: T }
  | { ok: false; kind: "identity_mismatch" | "empty_or_invalid"; reason: string };

const HEX32_RE = /^[0-9a-f]{32}$/;
const MAX_ALIAS_LENGTH = 40;
const MAX_ALIASES_PER_ARTIST = 8;
const ALLOWED_ALIAS_FIELDS = new Set([
  "外文名",
  "英文名",
  "韩文名",
  "日文名",
  "艺名",
  "别名",
  "中文名",
]);

export function normalizeHex32(raw: unknown): string | null {
  if (typeof raw !== "string") return null;
  const cleaned = raw.trim().toLowerCase();
  return HEX32_RE.test(cleaned) ? cleaned : null;
}

function asText(value: unknown): string {
  if (typeof value === "string") return value.trim();
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  return "";
}

function asPositiveInt(value: unknown): number | null {
  const n = Number(value);
  return Number.isFinite(n) && n > 0 ? Math.round(n) : null;
}

export class PlaybackSourceMetadataParser {
  private readonly normalizer: PlaybackSourceNormalizer;

  constructor(normalizer: PlaybackSourceNormalizer = new PlaybackSourceNormalizer()) {
    this.normalizer = normalizer;
  }

  parseKrmAudio(
    response: any,
    requestedMixSongId: string,
    expectedHash: string,
  ): MetadataParseResult<TrackMatchMetadata> {
    if (!response || response.status !== 1 || response.error_code !== 0) {
      return {
        ok: false,
        kind: "empty_or_invalid",
        reason: `krm_status_invalid:${response?.status}/${response?.error_code}`,
      };
    }
    const expectedId = requestedMixSongId.trim();
    const normalizedHash = normalizeHex32(expectedHash);
    if (!normalizedHash) {
      return { ok: false, kind: "identity_mismatch", reason: "expected_hash_invalid" };
    }

    const items = Array.isArray(response.data) ? response.data : [];
    if (items.length === 0) {
      return { ok: false, kind: "empty_or_invalid", reason: "krm_empty_data" };
    }

    const matchingItems = items.filter(
      (item: any) =>
        item &&
        item.__status === 1 &&
        asText(item.base?.album_audio_id) === expectedId,
    );
    if (matchingItems.length === 0) {
      return { ok: false, kind: "identity_mismatch", reason: "krm_mixsongid_mismatch" };
    }

    const verifiedMatches: Array<{ item: any; hashes: string[] }> = [];
    for (const item of matchingItems) {
      const info = item.audio_info ?? {};
      const hashes = [info.hash, info.hash_320, info.hash_flac, info.hash_high, info.hash_super]
        .map(normalizeHex32)
        .filter((h): h is string => h !== null);
      if (hashes.length > 0) {
        verifiedMatches.push({ item, hashes: [...new Set(hashes)] });
      }
    }
    if (verifiedMatches.length === 0) {
      return { ok: false, kind: "identity_mismatch", reason: "krm_no_verifiable_hash" };
    }

    const exactMatches = verifiedMatches.filter((entry) => entry.hashes.includes(normalizedHash));
    if (exactMatches.length !== 1) {
      return {
        ok: false,
        kind: "identity_mismatch",
        reason: exactMatches.length === 0 ? "krm_hash_mismatch" : "krm_ambiguous_records",
      };
    }

    const { item, hashes } = exactMatches[0];
    const base = item.base;
    if (!base) {
      return { ok: false, kind: "empty_or_invalid", reason: "krm_missing_base" };
    }
    const extra = item.extra ?? {};
    const rawTitle = asText(base.songname) || asText(extra.ori_audio_name);
    if (!rawTitle) {
      return { ok: false, kind: "empty_or_invalid", reason: "krm_missing_title" };
    }

    const primaryTitle =
      asText(extra.ori_audio_name) ||
      this.normalizer.normalizeTitle(rawTitle).baseTitle ||
      rawTitle;

    const translated = asText(extra.translated_name);
    const titleAliases = translated && translated !== primaryTitle ? [translated] : [];

    const suffix = asText(extra.suffix_audio_name) || null;
    const featuredSet = new Set<string>([
      ...this.normalizer.extractFeaturedArtistsFromSuffix(suffix),
      ...this.normalizer.normalizeTitle(rawTitle).featuredArtists,
    ]);

    const structuredArtists: MatchArtist[] = [];
    for (const author of Array.isArray(item.authors) ? item.authors : []) {
      const b = author?.base;
      const name = asText(b?.author_name);
      if (!name) continue;
      const id = asText(b?.author_id);
      structuredArtists.push({
        name,
        sourceArtistId: id && id !== "0" ? id : null,
        aliases: [],
        aliasEvidence: {},
      });
    }
    const artists = this.buildMatchArtists(structuredArtists, asText(base.author_name));

    const durationMs = asPositiveInt(item.audio_info?.timelength);
    const durationSec = durationMs !== null ? Math.max(1, Math.round(durationMs / 1000)) : null;

    const versionTokens = new Set<VersionToken>([
      ...this.normalizer.detectVersionTokens(rawTitle),
      ...(suffix ? this.normalizer.detectVersionTokens(suffix) : []),
    ]);
    const partTokens = new Set<string>([
      ...this.normalizer.extractPartTokens(rawTitle),
      ...(suffix ? this.normalizer.extractPartTokens(suffix) : []),
    ]);

    return {
      ok: true,
      value: {
        primaryTitle,
        rawTitle,
        titleAliases,
        suffix,
        artists,
        featuredArtists: [...featuredSet],
        versionTokens: [...versionTokens],
        partNumberTokens: [...partTokens],
        album: asText(base.album_name) || asText(item.album_info?.album_name) || null,
        durationMs,
        durationSec,
        kgMixSongId: expectedId,
        verifiedHashes: hashes,
        provenance: "KG_KRM",
        identityVerified: true,
      },
    };
  }

  parseSearchExactHash(items: any[], expectedHash: string): MetadataParseResult<TrackMatchMetadata> {
    const normalizedHash = normalizeHex32(expectedHash);
    if (!normalizedHash) {
      return { ok: false, kind: "identity_mismatch", reason: "expected_hash_invalid" };
    }
    if (!Array.isArray(items) || items.length === 0) {
      return { ok: false, kind: "empty_or_invalid", reason: "search_empty_lists" };
    }

    const matched: Array<{ item: any; hashes: string[] }> = [];
    for (const item of items) {
      const hashes = [
        item?.FileHash,
        item?.HQFileHash,
        item?.SQFileHash,
        item?.ResFileHash,
        item?.SuperFileHash,
      ]
        .map(normalizeHex32)
        .filter((h): h is string => h !== null);
      if (hashes.includes(normalizedHash)) {
        matched.push({ item, hashes: [...new Set(hashes)] });
      }
    }
    if (matched.length === 0) {
      return { ok: false, kind: "identity_mismatch", reason: "search_exact_hash_not_found" };
    }
    if (matched.length > 1) {
      const versions = new Set(
        matched.map(({ item }) => {
          const core = this.normalizer.normalizeText(asText(item.OriSongName) || asText(item.SongName));
          return `${core}|${asPositiveInt(item.Duration) ?? 0}`;
        }),
      );
      if (versions.size > 1) {
        return { ok: false, kind: "identity_mismatch", reason: "search_exact_hash_ambiguous" };
      }
    }

    const { item, hashes } = matched[0];
    const songName = asText(item.SongName);
    const suffixText = asText(item.Suffix) || asText(item.songname_suffix) || asText(item.OriOtherName);
    const rawTitle = songName ? `${songName}${asText(item.songname_suffix)}` : "";
    if (!rawTitle) {
      return { ok: false, kind: "empty_or_invalid", reason: "search_missing_title" };
    }
    const primaryTitle = asText(item.OriSongName) || songName || rawTitle;

    const featuredSet = new Set<string>([
      ...this.normalizer.extractFeaturedArtistsFromSuffix(asText(item.OriOtherName)),
      ...this.normalizer.extractFeaturedArtistsFromSuffix(asText(item.Suffix)),
      ...this.normalizer.normalizeTitle(rawTitle).featuredArtists,
    ]);

    const structuredArtists: MatchArtist[] = [];
    for (const singer of Array.isArray(item.Singers) ? item.Singers : []) {
      const name = asText(singer?.name);
      if (!name) continue;
      const id = asText(singer?.id);
      structuredArtists.push({
        name,
        sourceArtistId: id && id !== "0" ? id : null,
        aliases: [],
        aliasEvidence: {},
      });
    }
    const artists = this.buildMatchArtists(structuredArtists, asText(item.SingerName));

    const durationSec = asPositiveInt(item.Duration);
    const durationMs = durationSec !== null ? durationSec * 1000 : null;

    const versionTokens = new Set<VersionToken>([
      ...this.normalizer.detectVersionTokens(rawTitle),
      ...(suffixText ? this.normalizer.detectVersionTokens(suffixText) : []),
    ]);
    const partTokens = new Set<string>([
      ...this.normalizer.extractPartTokens(rawTitle),
      ...(suffixText ? this.normalizer.extractPartTokens(suffixText) : []),
    ]);

    return {
      ok: true,
      value: {
        primaryTitle,
        rawTitle,
        titleAliases: [],
        suffix: suffixText || null,
        artists,
        featuredArtists: [...featuredSet],
        versionTokens: [...versionTokens],
        partNumberTokens: [...partTokens],
        album: asText(item.AlbumName) || null,
        durationMs,
        durationSec,
        kgMixSongId: asText(item.MixSongID) || null,
        verifiedHashes: hashes,
        provenance: "KG_SEARCH_EXACT_HASH",
        identityVerified: true,
      },
    };
  }

  parseArtistAliases(
    response: any,
    requestedAuthorId: string,
    expectedAuthorName?: string | null,
  ): MetadataParseResult<ArtistAliasResult> {
    if (!response || response.status !== 1 || response.error_code !== 0) {
      return {
        ok: false,
        kind: "empty_or_invalid",
        reason: `artist_status_invalid:${response?.status}/${response?.error_code}`,
      };
    }
    const data = response.data;
    if (!data) {
      return { ok: false, kind: "empty_or_invalid", reason: "artist_missing_data" };
    }
    const actualId = asText(data.author_id);
    if (!actualId) {
      return { ok: false, kind: "identity_mismatch", reason: "artist_missing_id" };
    }
    if (actualId !== requestedAuthorId.trim()) {
      return { ok: false, kind: "identity_mismatch", reason: "artist_id_mismatch" };
    }
    const actualName = asText(data.author_name);
    if (!actualName) {
      return { ok: false, kind: "identity_mismatch", reason: "artist_missing_name" };
    }
    if (expectedAuthorName && expectedAuthorName.trim()) {
      const exp = this.normalizer.compactKey(this.normalizer.normalizeText(expectedAuthorName));
      const act = this.normalizer.compactKey(this.normalizer.normalizeText(actualName));
      if (exp !== act) {
        return { ok: false, kind: "identity_mismatch", reason: "artist_name_mismatch" };
      }
    }

    const sections = Array.isArray(data.long_intro) ? data.long_intro : [];
    const basicSection = sections.find((s: any) => asText(s?.title) === "基本资料")?.content;
    const aliases: string[] = [];
    const seen = new Set<string>();
    const evidence: Record<string, string> = {};

    if (typeof basicSection === "string" && basicSection.trim()) {
      const actualNorm = this.normalizer.normalizeText(actualName);
      for (const rawLine of basicSection.split(/\r?\n/)) {
        if (aliases.length >= MAX_ALIASES_PER_ARTIST) break;
        const line = rawLine.trim();
        if (!line) continue;
        const sepIdx = line.search(/[：:]/);
        if (sepIdx <= 0) continue;
        const key = line.slice(0, sepIdx).trim();
        const rawValue = line.slice(sepIdx + 1).trim();
        if (!ALLOWED_ALIAS_FIELDS.has(key)) continue;
        for (const candidate of rawValue.split(/[/、,，;；]/).map((s) => s.trim()).filter(Boolean)) {
          if (aliases.length >= MAX_ALIASES_PER_ARTIST) break;
          if (!isValidAliasToken(candidate)) continue;
          const norm = this.normalizer.normalizeText(candidate);
          if (!norm || norm === actualNorm || seen.has(norm)) continue;
          seen.add(norm);
          aliases.push(candidate);
          evidence[norm] = `${key}：${candidate}`;
        }
      }
    }

    return {
      ok: true,
      value: {
        authorId: actualId,
        authorName: actualName,
        aliases,
        evidence,
      },
    };
  }

  private buildMatchArtists(structured: MatchArtist[], fallbackArtistString: string): MatchArtist[] {
    if (structured.length > 0) {
      const seen = new Set<string>();
      const deduped: MatchArtist[] = [];
      for (const artist of structured) {
        const key = this.normalizer.compactKey(this.normalizer.normalizeText(artist.name));
        if (key && !seen.has(key)) {
          seen.add(key);
          deduped.push(artist);
        }
      }
      if (deduped.length > 0) return deduped;
    }
    if (!fallbackArtistString) return [];
    return [...this.normalizer.normalizeArtists(fallbackArtistString)].map((name) => ({
      name,
      aliases: [],
      aliasEvidence: {},
    }));
  }
}

function isValidAliasToken(value: string): boolean {
  if (!value.trim() || value.length > MAX_ALIAS_LENGTH) return false;
  if (/https?:\/\//i.test(value)) return false;
  for (const ch of value) {
    const code = ch.codePointAt(0) ?? 0;
    if (code < 0x20 || (code >= 0x7f && code <= 0x9f)) return false;
  }
  return true;
}
