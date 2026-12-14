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
    const bySource = await tx.query<Counts & { source: string }>(
      "SELECT source,SUM(requests) AS requests,SUM(hits) AS hits FROM music_link_cache_stats GROUP BY source",
    );
    const top = await tx.query<TopRow>(
      "SELECT cache_key,source,song_id,variant,quality,requests,hits FROM music_link_cache_stats WHERE hits>0 ORDER BY hits DESC,cache_key DESC LIMIT 10",
    );
    return { bySource, top };
  });
}

/** 按小时聚合的行，写入前在内存缓冲，避免每条取链请求额外增加一次 DB 写。 */
export type HourlyStatsDelta = { hourBucket: number; source: string; requests: number; hits: number };

export async function incrementHourlyMusicLinkStats(rows: HourlyStatsDelta[]): Promise<void> {
  if (rows.length === 0) return;
  const db = getAppDb();
  const placeholders = rows.map(() => "(?,?,?,?)").join(",");
  const insert = `INSERT INTO music_link_cache_stats_hourly (hour_bucket,source,requests,hits) VALUES ${placeholders}`;
  const update = db.dialect === "mysql"
    ? " ON DUPLICATE KEY UPDATE requests=requests+VALUES(requests),hits=hits+VALUES(hits)"
    : " ON CONFLICT(hour_bucket,source) DO UPDATE SET requests=requests+excluded.requests,hits=hits+excluded.hits";
  await db.execute(insert + update, rows.flatMap(row => [row.hourBucket, row.source, row.requests, row.hits]));
}

export type HourlyStatsRow = { hourBucket: number; source: string; requests: number; hits: number };

function decodeHourly(row: { hour_bucket: number | string; source: string; requests: number | string; hits: number | string }): HourlyStatsRow {
  return {
    hourBucket: Number(row.hour_bucket),
    source: row.source,
    requests: Number(row.requests),
    hits: Number(row.hits),
  };
}

export async function readHourlyMusicLinkStats(sinceBucket: number): Promise<HourlyStatsRow[]> {
  const rows = await getAppDb().query<{ hour_bucket: number | string; source: string; requests: number | string; hits: number | string }>(
    "SELECT hour_bucket,source,requests,hits FROM music_link_cache_stats_hourly WHERE hour_bucket>=? ORDER BY hour_bucket,source",
    [sinceBucket],
  );
  return rows.map(decodeHourly);
}

export async function deleteHourlyMusicLinkStatsBefore(bucket: number): Promise<void> {
  await getAppDb().execute("DELETE FROM music_link_cache_stats_hourly WHERE hour_bucket<?", [bucket]);
}

/** 读取指定缓存键的统计明细，用于给内存缓存条目补充音源、歌曲与命中信息。 */
export async function readMusicLinkStatsMeta(keys: string[]): Promise<TopRow[]> {
  if (keys.length === 0) return [];
  const db = getAppDb();
  const result: TopRow[] = [];
  for (let index = 0; index < keys.length; index += 500) {
    const chunk = keys.slice(index, index + 500);
    const rows = await db.query<TopRow>(
      `SELECT cache_key,source,song_id,variant,quality,requests,hits FROM music_link_cache_stats WHERE cache_key IN (${chunk.map(() => "?").join(",")})`,
      chunk,
    );
    result.push(...rows);
  }
  return result;
}
