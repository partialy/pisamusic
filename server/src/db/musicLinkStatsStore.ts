import { getAppDb } from "./appDb";
import type { MusicLinkRequest } from "../services/musicLinks/types";

export async function incrementMusicLinkStats(key: string, request: MusicLinkRequest, hit: boolean): Promise<void> {
  const db = getAppDb();
  const insert = "INSERT INTO music_link_cache_stats (cache_key,source,song_id,variant,quality,requests,hits) VALUES (?,?,?,?,?,1,?)";
  const update = db.dialect === "mysql"
    ? " ON DUPLICATE KEY UPDATE requests=requests+1,hits=hits+VALUES(hits)"
    : " ON CONFLICT(cache_key) DO UPDATE SET requests=requests+1,hits=hits+excluded.hits";
  await db.execute(insert + update, [key, request.source, request.id, request.variant, request.value, Number(hit)]);
}

type Counts = { requests: number | string; hits: number | string };
type TopRow = Counts & {
  cache_key: string;
  source: MusicLinkRequest["source"];
  song_id: string;
  variant: MusicLinkRequest["variant"];
  quality: string;
};

export function readMusicLinkStats() {
  return getAppDb().transaction(async tx => {
    const totals = await tx.queryOne<Counts>(
      "SELECT COALESCE(SUM(requests),0) AS requests, COALESCE(SUM(hits),0) AS hits FROM music_link_cache_stats",
    );
    const top = await tx.query<TopRow>(
      "SELECT cache_key,source,song_id,variant,quality,requests,hits FROM music_link_cache_stats WHERE hits>0 ORDER BY hits DESC,cache_key DESC LIMIT 10",
    );
    return { totals, top };
  });
}
