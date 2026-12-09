import {
  artistKey,
  isArtistSource,
  normalizeArtistName,
  sanitizeArtistRefs,
  type ArtistDetail,
  type ArtistRef,
  type ArtistSource,
  type ArtistSummary,
  type ArtistSwitchResult,
} from "../../../src/types/artist";
import type { Song } from "../../../src/types/song";

const ARTIST_SPLIT_RE = /[/、,，]/;

export interface ArtistResolutionDeps {
  isSourceAvailable: (source: ArtistSource) => boolean;
  searchExactSource: (source: ArtistSource, keyword: string) => Promise<ArtistSummary[]>;
  getArtistDetail: (source: ArtistSource, artistId: string) => Promise<ArtistDetail>;
  resolveTrackDetailArtists?: (song: Pick<Song, "source" | "id" | "kgMixSongId">) => Promise<ArtistRef[]>;
}

/**
 * 过滤并按同源热度稳定排序精确同名候选。
 * 无精确同名时返回空数组，绝不返回近似或模糊结果。
 */
export function filterExactHomonyms(
  target: ArtistSource,
  artistName: string,
  candidates: ArtistSummary[],
): ArtistSummary[] {
  const normalizedTarget = normalizeArtistName(artistName);
  if (!normalizedTarget) return [];

  const deduped: Array<{ item: ArtistSummary; index: number }> = [];
  const seen = new Set<string>();
  candidates.forEach((item, index) => {
    if (item.ref.source !== target) return;
    if (normalizeArtistName(item.ref.name) !== normalizedTarget) return;
    const key = artistKey(item.ref.source, item.ref.id);
    if (seen.has(key)) return;
    seen.add(key);
    deduped.push({ item, index });
  });

  deduped.sort((a, b) => {
    const scoreA = a.item.heat ?? a.item.stats.fanCount ?? -1;
    const scoreB = b.item.heat ?? b.item.stats.fanCount ?? -1;
    if (scoreA !== scoreB) return scoreB - scoreA;
    return a.index - b.index;
  });

  return deduped.map((entry) => entry.item);
}

/**
 * 仅在整串精确匹配无结果时，按明确分隔符拆分为独立歌手名列表。
 */
export function splitArtistNamesForFallback(fullName: string): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  for (const part of fullName.split(ARTIST_SPLIT_RE)) {
    const trimmed = part.trim();
    if (!trimmed) continue;
    const normalized = normalizeArtistName(trimmed);
    if (seen.has(normalized)) continue;
    seen.add(normalized);
    result.push(trimmed);
  }
  return result;
}

/**
 * 跨源精确同名解析与候选消歧：
 * - 目标源停用返回 source_disabled，保留原页；
 * - 无精确同名返回 no_exact_match，保留原页并提示；
 * - 命中多个精确同名时默认进入同源热度最高候选，并返回全部候选供切换。
 */
export async function resolveCrossSourceSwitch(
  target: ArtistSource,
  currentName: string,
  deps: ArtistResolutionDeps,
): Promise<ArtistSwitchResult> {
  if (!deps.isSourceAvailable(target)) {
    return { matched: false, candidates: [], reason: "source_disabled" };
  }
  const trimmedName = currentName.trim();
  if (!trimmedName) {
    return { matched: false, candidates: [], reason: "no_exact_match" };
  }
  const raw = await deps.searchExactSource(target, trimmedName);
  const candidates = filterExactHomonyms(target, trimmedName, raw);
  if (!candidates.length) {
    return { matched: false, candidates: [], reason: "no_exact_match" };
  }
  const top = candidates[0].ref;
  const detail = await deps.getArtistDetail(top.source, top.id);
  return {
    matched: true,
    detail,
    candidates,
  };
}

/**
 * 歌曲跳转歌手解析链路：
 * 1) 非 KG/WY/QQ、私人云盘或音源未启用 -> 空；
 * 2) 歌曲已携带合法同源 artists -> 直接返回，不发网络请求；
 * 3) 缺失时尝试同源歌曲详情补齐；
 * 4) 仍缺失时先按完整歌手名同源精确匹配（保护组合名不误拆），无结果再按分隔符分流。
 */
export async function resolveArtistsFromSong(
  song: Pick<Song, "source" | "id" | "singer" | "kgMixSongId" | "artists">,
  deps: ArtistResolutionDeps,
): Promise<ArtistRef[]> {
  if (!isArtistSource(song.source)) return [];
  if (/^pc:(kg|wy):/.test(String(song.id ?? ""))) return [];
  if (!deps.isSourceAvailable(song.source)) return [];

  const source = song.source;
  const direct = sanitizeArtistRefs(source, song.artists);
  if (direct && direct.length > 0) return direct;

  if (deps.resolveTrackDetailArtists) {
    try {
      const fromDetail = sanitizeArtistRefs(source, await deps.resolveTrackDetailArtists(song));
      if (fromDetail && fromDetail.length > 0) return fromDetail;
    } catch {
      // 详情补齐失败后回退同源名称精确解析
    }
  }

  const fullName = typeof song.singer === "string" ? song.singer.trim() : "";
  if (!fullName) return [];

  const wholeCandidates = filterExactHomonyms(
    source,
    fullName,
    await deps.searchExactSource(source, fullName),
  );
  if (wholeCandidates.length > 0) {
    return wholeCandidates.map((item) => item.ref);
  }

  const parts = splitArtistNamesForFallback(fullName);
  if (parts.length <= 1) return [];

  const collected: ArtistRef[] = [];
  const seen = new Set<string>();
  for (const part of parts) {
    try {
      const matches = filterExactHomonyms(source, part, await deps.searchExactSource(source, part));
      if (matches.length > 0) {
        const ref = matches[0].ref;
        const key = artistKey(ref.source, ref.id);
        if (!seen.has(key)) {
          seen.add(key);
          collected.push(ref);
        }
      }
    } catch {
      // 单个分段查询失败不影响其余歌手
    }
  }
  return collected;
}
