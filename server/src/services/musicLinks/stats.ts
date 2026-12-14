import {
  deleteHourlyMusicLinkStatsBefore, incrementHourlyMusicLinkStats, incrementMusicLinkStats,
  readHourlyMusicLinkStats, readMusicLinkStats,
} from "../../db/musicLinkStatsStore";
import { shiftBeijingDayKey } from "../../utils/beijingTime";
import { LINK_SOURCES, type MusicLinkRequest } from "./types";

const HOUR = 3_600_000;
const DAY = 24 * HOUR;
const FLUSH_INTERVAL_MS = 30_000;
const RETENTION_DAYS = 31;
const RANGE_DAYS = [1, 7, 30] as const;

export type MusicLinkRangeDays = typeof RANGE_DAYS[number];

let lastWriteErrorAt: number | undefined;
let flushTimer: ReturnType<typeof setInterval> | undefined;
let flushing: Promise<void> | undefined;

type HourlyDelta = { hourBucket: number; source: string; requests: number; hits: number };
/** 小时统计先入内存缓冲，按 30 秒批量落库，避免每条取链请求多一次数据库写入。 */
const pendingHourly = new Map<string, HourlyDelta>();

function bufferedHourly(source: string, hit: boolean): void {
  const hourBucket = Math.floor(Date.now() / HOUR) * HOUR;
  const id = `${hourBucket}:${source}`;
  const current = pendingHourly.get(id);
  if (current) {
    current.requests += 1;
    if (hit) current.hits += 1;
    return;
  }
  pendingHourly.set(id, { hourBucket, source, requests: 1, hits: hit ? 1 : 0 });
}

export async function recordMusicLinkStats(key: string, request: MusicLinkRequest, hit: boolean): Promise<void> {
  bufferedHourly(request.source, hit);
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

/** 批量落库；失败时把增量合并回缓冲，等待下一轮重试。 */
export async function flushMusicLinkStats(): Promise<void> {
  if (flushing) return flushing;
  if (pendingHourly.size === 0) return;
  const rows = [...pendingHourly.values()];
  pendingHourly.clear();
  flushing = incrementHourlyMusicLinkStats(rows)
    .catch(() => {
      for (const row of rows) {
        const id = `${row.hourBucket}:${row.source}`;
        const current = pendingHourly.get(id);
        if (current) {
          current.requests += row.requests;
          current.hits += row.hits;
        } else {
          pendingHourly.set(id, { ...row });
        }
      }
      const now = Date.now();
      if (lastWriteErrorAt === undefined || now - lastWriteErrorAt >= 60_000) {
        lastWriteErrorAt = now;
        console.warn("[music-link] 取链缓存小时统计写入失败");
      }
    })
    .finally(() => { flushing = undefined; });
  return flushing;
}

export function startMusicLinkStatsFlusher(): void {
  if (flushTimer) return;
  flushTimer = setInterval(() => { void flushMusicLinkStats(); }, FLUSH_INTERVAL_MS);
  flushTimer.unref();
  const retention = setInterval(() => {
    void deleteHourlyMusicLinkStatsBefore(Math.floor(Date.now() / HOUR) * HOUR - RETENTION_DAYS * DAY)
      .catch(() => console.warn("[music-link] 取链缓存小时统计清理失败"));
  }, 6 * HOUR);
  retention.unref();
}

export function stopMusicLinkStatsFlusher(): void {
  if (flushTimer) clearInterval(flushTimer);
  flushTimer = undefined;
}

function summarize(requests: number, hits: number) {
  return { requests, hits, misses: requests - hits, hitRate: requests > 0 ? hits / requests : null };
}

export function parseMusicLinkRangeDays(raw: unknown): MusicLinkRangeDays {
  const value = Number(raw);
  return (RANGE_DAYS as readonly number[]).includes(value) ? value as MusicLinkRangeDays : 7;
}

/** 24 小时按小时、7 天按 6 小时、30 天按天聚合，保证图表点数可控且口径一致。 */
function granularityOf(days: MusicLinkRangeDays): number {
  if (days <= 1) return HOUR;
  if (days <= 7) return 6 * HOUR;
  return DAY;
}

export type MusicLinkCacheTotals = ReturnType<typeof summarize>;

export async function getMusicLinkOverview(daysRaw: unknown) {
  const days = parseMusicLinkRangeDays(daysRaw);
  await flushMusicLinkStats();
  const now = Date.now();
  const bucketMs = granularityOf(days);
  const sinceBucket = Math.floor((now - days * DAY) / bucketMs) * bucketMs;
  const today = shiftBeijingDayKey(now, 0);
  const yesterday = shiftBeijingDayKey(now, -1);
  const todayStart = Date.parse(`${today}T00:00:00+08:00`);
  const yesterdayStart = todayStart - DAY;
  const [hourly, { bySource: cumulativeSources, top }] = await Promise.all([
    readHourlyMusicLinkStats(Math.min(sinceBucket, yesterdayStart)),
    readMusicLinkStats(),
  ]);
  const buckets = new Map<number, { requests: number; hits: number }>();
  const bySource = new Map<string, { requests: number; hits: number }>();
  const requestCounts = new Map<string, { source: string; today: number; yesterday: number; total: number }>();
  for (const source of LINK_SOURCES) requestCounts.set(source, { source, today: 0, yesterday: 0, total: 0 });
  const countsFor = (source: string) => {
    const counts = requestCounts.get(source) ?? { source, today: 0, yesterday: 0, total: 0 };
    requestCounts.set(source, counts);
    return counts;
  };
  let totalHits = 0;
  for (const row of cumulativeSources) {
    countsFor(row.source).total = Number(row.requests);
    totalHits += Number(row.hits);
  }
  for (const row of hourly) {
    if (row.hourBucket >= yesterdayStart && row.hourBucket <= now) {
      const counts = countsFor(row.source);
      if (row.hourBucket >= todayStart) counts.today += row.requests;
      else counts.yesterday += row.requests;
    }
    if (row.hourBucket < sinceBucket) continue;
    const bucket = Math.floor(row.hourBucket / bucketMs) * bucketMs;
    const series = buckets.get(bucket) ?? { requests: 0, hits: 0 };
    series.requests += row.requests;
    series.hits += row.hits;
    buckets.set(bucket, series);
    const source = bySource.get(row.source) ?? { requests: 0, hits: 0 };
    source.requests += row.requests;
    source.hits += row.hits;
    bySource.set(row.source, source);
  }
  const series = [...buckets.entries()]
    .sort((left, right) => left[0] - right[0])
    .map(([bucket, counts]) => ({ bucket, ...summarize(counts.requests, counts.hits) }));
  const rangeRequests = series.reduce((total, point) => total + point.requests, 0);
  const rangeHits = series.reduce((total, point) => total + point.hits, 0);
  const cumulativeRequests = [...requestCounts.values()].reduce((sum, row) => sum + row.total, 0);
  return {
    days,
    bucketMs,
    series,
    totals: summarize(rangeRequests, rangeHits),
    bySource: [...bySource.entries()]
      .map(([source, counts]) => ({ source, ...summarize(counts.requests, counts.hits) }))
      .sort((left, right) => right.requests - left.requests),
    cumulative: summarize(cumulativeRequests, totalHits),
    requestCounts: { today, yesterday, total: cumulativeRequests, bySource: [...requestCounts.values()] },
    top: top.map(row => ({
      key: row.cache_key,
      source: row.source,
      songId: row.song_id,
      variant: row.variant,
      quality: row.quality,
      ...summarize(Number(row.requests), Number(row.hits)),
    })),
    generatedAt: Date.now(),
  };
}

export type MusicLinkCacheOverview = Awaited<ReturnType<typeof getMusicLinkOverview>>;
