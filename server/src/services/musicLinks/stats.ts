import { incrementMusicLinkStats, readMusicLinkStats } from "../../db/musicLinkStatsStore";
import type { MusicLinkRequest } from "./types";

let lastWriteErrorAt: number | undefined;

export async function recordMusicLinkStats(key: string, request: MusicLinkRequest, hit: boolean): Promise<void> {
  try {
    await incrementMusicLinkStats(key, request, hit);
  } catch {
    const now = Date.now();
    if (lastWriteErrorAt === undefined || now - lastWriteErrorAt >= 60_000) {
      lastWriteErrorAt = now;
      console.warn("[music-link] 缓存统计写入失败");
    }
  }
}

function summarize(requests: number, hits: number) {
  return { requests, hits, misses: requests - hits, hitRate: requests > 0 ? hits / requests : null };
}

export async function getMusicLinkStats() {
  const { totals, top } = await readMusicLinkStats();
  return {
    ...summarize(Number(totals?.requests ?? 0), Number(totals?.hits ?? 0)),
    top: top.map(row => ({
      key: row.cache_key,
      source: row.source,
      songId: row.song_id,
      variant: row.variant,
      quality: row.quality,
      ...summarize(Number(row.requests), Number(row.hits)),
    })),
  };
}
