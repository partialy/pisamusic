import { type DbClient as DatabaseSync } from "./core/types";
import { getAppDb } from "./appDb";
import type { PaginatedListData } from "../types/response";
import { buildPaginatedList } from "../utils/pagination";

const LISTENING_SOURCES = ["kg", "kg-lite", "wy", "kw", "cloud", "local"] as const;
export type ListeningSource = typeof LISTENING_SOURCES[number];

export function isListeningSource(source: string): source is ListeningSource {
  return LISTENING_SOURCES.some(value => value === source);
}

export type StoredListeningFragment = {
  userId: string;
  deviceId: string;
  eventId: string;
  playSessionId: string;
  platform: "android" | "desktop";
  source: ListeningSource;
  songId: string;
  title: string;
  artist: string;
  album: string;
  trackDurationMs: number | null;
  startedAtMs: number;
  endedAtMs: number;
  activeDurationMs: number;
  terminalReason: string | null;
  coverUrl?: string;
  payloadJson: string;
};

export type CoverageMergeResult = {
  startMs: number;
  endMs: number;
  creditedMs: number;
};

export type ListeningLevelRule = {
  level: number;
  minMinutes: number;
  maxMinutes: number | null;
};

export type ListeningLevelConfig = {
  version: number;
  updatedAt: number;
  rules: ListeningLevelRule[];
};

export type ListeningTrackStat = {
  source: ListeningSource;
  songId: string;
  title: string;
  artist: string;
  album: string;
  coverUrl?: string | null;
  durationMs: number | null;
  listenedMs: number;
  playCount: number;
  completedCount: number;
  firstListenedAt: number;
  lastListenedAt: number;
};

export type ListeningTrackPage = PaginatedListData<ListeningTrackStat>;

export class ListeningLevelVersionConflictError extends Error {
  constructor() {
    super("听歌等级配置已被其他管理员更新，请刷新后重试");
    this.name = "ListeningLevelVersionConflictError";
  }
}

type IntervalRow = { start_ms: number; end_ms: number };

function db(): DatabaseSync {
  return getAppDb();
}

export async function runListeningTransaction<T>(fn: () => Promise<T>): Promise<T> {
  const database = db();
  return (await database.transaction(async () => {
    const result = (await fn());

    return result;
  }));
}

export function mergeCoverage(existing: readonly (readonly [number, number])[], incoming: readonly [number, number]): CoverageMergeResult {
  let startMs = incoming[0];
  let endMs = incoming[1];
  const connected: Array<readonly [number, number]> = [];
  for (const [start, end] of [...existing].sort((left, right) => left[0] - right[0])) {
    if (end < startMs || start > endMs) continue;
    startMs = Math.min(startMs, start);
    endMs = Math.max(endMs, end);
    connected.push([start, end]);
  }
  let oldCoverage = 0;
  let coveredStart: number | null = null;
  let coveredEnd = 0;
  for (const [start, end] of connected) {
    if (coveredStart === null) {
      coveredStart = start;
      coveredEnd = end;
    } else if (start <= coveredEnd) {
      coveredEnd = Math.max(coveredEnd, end);
    } else {
      oldCoverage += coveredEnd - coveredStart;
      coveredStart = start;
      coveredEnd = end;
    }
  }
  if (coveredStart !== null) oldCoverage += coveredEnd - coveredStart;
  return { startMs, endMs, creditedMs: endMs - startMs - oldCoverage };
}

export async function insertFragmentIfAbsent(fragment: StoredListeningFragment): Promise<"inserted" | "duplicate" | "conflict"> {
  const database = db();
  const existing = (await database.queryOne(`SELECT payload_json FROM listening_fragments
     WHERE user_id = ? AND device_id = ? AND event_id = ?`, [fragment.userId, fragment.deviceId, fragment.eventId])) as { payload_json: string } | undefined;
  if (existing) {
    if (existing.payload_json === fragment.payloadJson) return "duplicate";
    // 旧 Server 可能已接受新客户端片段，却未记录新增的可选封面；重试不得重复计时。
    try {
      const { coverUrl: oldCover, ...oldFact } = JSON.parse(existing.payload_json);
      const { coverUrl: newCover, ...newFact } = JSON.parse(fragment.payloadJson);
      if ((!oldCover || !newCover) && JSON.stringify(oldFact) === JSON.stringify(newFact)) return "duplicate";
    } catch { /* 保留冲突校验 */ }
    return "conflict";
  }

  (await database.execute(`INSERT INTO listening_fragments (
      user_id, device_id, event_id, play_session_id, platform, source, song_id,
      title, artist, album, track_duration_ms, start_ms, end_ms, active_duration_ms,
      terminal_reason, payload_json, received_at, cover_url
    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`, [fragment.userId, fragment.deviceId, fragment.eventId, fragment.playSessionId, fragment.platform, fragment.source, fragment.songId, fragment.title, fragment.artist, fragment.album, fragment.trackDurationMs, fragment.startedAtMs, fragment.endedAtMs, fragment.activeDurationMs, fragment.terminalReason, fragment.payloadJson, Date.now(), fragment.coverUrl ?? null]));
  return "inserted";
}

export async function isPlaySessionCompatible(fragment: Pick<StoredListeningFragment, "userId" | "deviceId" | "playSessionId" | "source" | "songId">): Promise<boolean> {
  const current = (await db().queryOne(`SELECT source, song_id FROM listening_play_sessions
     WHERE user_id = ? AND device_id = ? AND play_session_id = ?`, [fragment.userId, fragment.deviceId, fragment.playSessionId])) as { source: ListeningSource; song_id: string } | undefined;
  return !current || (current.source === fragment.source && current.song_id === fragment.songId);
}

async function mergeInterval(
  selectSql: string,
  deleteSql: string,
  insertSql: string,
  params: readonly (string | number)[],
  startMs: number,
  endMs: number,
): Promise<CoverageMergeResult> {
  const database = db();
  const rows = (await database.query(selectSql, [...params, endMs, startMs])) as IntervalRow[];
  const merged = mergeCoverage(rows.map((row) => [row.start_ms, row.end_ms] as const), [startMs, endMs]);
  if (rows.length > 0) (await database.execute(deleteSql, [...params, endMs, startMs]));
  (await database.execute(insertSql, [...params, merged.startMs, merged.endMs]));
  return merged;
}

export async function mergeUserInterval(userId: string, startMs: number, endMs: number): Promise<CoverageMergeResult> {
  return (await mergeInterval(
    `SELECT start_ms, end_ms FROM user_listening_intervals
     WHERE user_id = ? AND start_ms <= ? AND end_ms >= ?`,
    `DELETE FROM user_listening_intervals
     WHERE user_id = ? AND start_ms <= ? AND end_ms >= ?`,
    "INSERT INTO user_listening_intervals (user_id, start_ms, end_ms) VALUES (?, ?, ?)",
    [userId], startMs, endMs,
  ));
}

export async function mergeTrackInterval(userId: string, source: ListeningSource, songId: string, startMs: number, endMs: number): Promise<CoverageMergeResult> {
  return (await mergeInterval(
    `SELECT start_ms, end_ms FROM user_track_listening_intervals
     WHERE user_id = ? AND source = ? AND song_id = ? AND start_ms <= ? AND end_ms >= ?`,
    `DELETE FROM user_track_listening_intervals
     WHERE user_id = ? AND source = ? AND song_id = ? AND start_ms <= ? AND end_ms >= ?`,
    `INSERT INTO user_track_listening_intervals (user_id, source, song_id, start_ms, end_ms)
     VALUES (?, ?, ?, ?, ?)`,
    [userId, source, songId], startMs, endMs,
  ));
}

export async function addListeningTotal(userId: string, creditedMs: number, updatedAt: number): Promise<void> {
  const database = db();
  (await database.execute(database.dialect === "mysql" ? "INSERT INTO user_listening_stats (user_id, total_ms, updated_at) VALUES (?, ?, ?)\n     ON DUPLICATE KEY UPDATE total_ms = total_ms + VALUES(total_ms), updated_at = VALUES(updated_at)" : `INSERT INTO user_listening_stats (user_id, total_ms, updated_at) VALUES (?, ?, ?)
     ON CONFLICT(user_id) DO UPDATE SET total_ms = total_ms + excluded.total_ms, updated_at = excluded.updated_at`, [userId, creditedMs, updatedAt]));
}

export async function upsertTrackStat(
  fragment: StoredListeningFragment,
  creditedMs: number,
  playCountIncrement: number,
  completedCountIncrement: number,
): Promise<void> {
  const now = Date.now();
  const database = db();
  (await database.execute(database.dialect === "mysql" ? "INSERT INTO user_track_stats (\n      user_id, source, song_id, title, artist, album, duration_ms, listened_ms,\n      play_count, completed_count, first_listened_at, last_listened_at, updated_at\n    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)\n    ON DUPLICATE KEY UPDATE\n      title = CASE WHEN VALUES(title) <> '' THEN VALUES(title) ELSE title END,\n      artist = CASE WHEN VALUES(artist) <> '' THEN VALUES(artist) ELSE artist END,\n      album = CASE WHEN VALUES(album) <> '' THEN VALUES(album) ELSE album END,\n      duration_ms = COALESCE(VALUES(duration_ms), duration_ms),\n      listened_ms = listened_ms + VALUES(listened_ms),\n      play_count = play_count + VALUES(play_count),\n      completed_count = completed_count + VALUES(completed_count),\n      first_listened_at = LEAST(first_listened_at, VALUES(first_listened_at)),\n      last_listened_at = GREATEST(last_listened_at, VALUES(last_listened_at)),\n      updated_at = VALUES(updated_at)" : `INSERT INTO user_track_stats (
      user_id, source, song_id, title, artist, album, duration_ms, listened_ms,
      play_count, completed_count, first_listened_at, last_listened_at, updated_at
    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    ON CONFLICT(user_id, source, song_id) DO UPDATE SET
      title = CASE WHEN excluded.title <> '' THEN excluded.title ELSE title END,
      artist = CASE WHEN excluded.artist <> '' THEN excluded.artist ELSE artist END,
      album = CASE WHEN excluded.album <> '' THEN excluded.album ELSE album END,
      duration_ms = COALESCE(excluded.duration_ms, duration_ms),
      listened_ms = listened_ms + excluded.listened_ms,
      play_count = play_count + excluded.play_count,
      completed_count = completed_count + excluded.completed_count,
      first_listened_at = MIN(first_listened_at, excluded.first_listened_at),
      last_listened_at = MAX(last_listened_at, excluded.last_listened_at),
      updated_at = excluded.updated_at`, [fragment.userId, fragment.source, fragment.songId, fragment.title, fragment.artist, fragment.album, fragment.trackDurationMs, creditedMs, playCountIncrement, completedCountIncrement, fragment.startedAtMs, fragment.endedAtMs, now]));
  if (fragment.coverUrl) await database.execute("UPDATE user_track_stats SET cover_url=?, cover_updated_at=? WHERE user_id=? AND source=? AND song_id=? AND (cover_updated_at IS NULL OR cover_updated_at<=?)", [fragment.coverUrl,fragment.endedAtMs,fragment.userId,fragment.source,fragment.songId,fragment.endedAtMs]);
}

type SessionRow = {
  source: ListeningSource;
  song_id: string;
  track_duration_ms: number | null;
  accumulated_ms: number;
  qualified_counted: number;
  completed_counted: number;
  natural_end_seen: number;
};

export async function upsertPlaySession(fragment: StoredListeningFragment): Promise<{ playCountIncrement: number; completedCountIncrement: number }> {
  const database = db();
  const current = (await database.queryOne(`SELECT source, song_id, track_duration_ms, accumulated_ms, qualified_counted, completed_counted, natural_end_seen
     FROM listening_play_sessions WHERE user_id = ? AND device_id = ? AND play_session_id = ?`, [fragment.userId, fragment.deviceId, fragment.playSessionId])) as SessionRow | undefined;

  const terminalNaturalEnd = fragment.terminalReason === "natural_end";
  if (!current) {
    const accumulatedMs = fragment.activeDurationMs;
    const thresholdMs = qualifiedThreshold(fragment.trackDurationMs);
    const qualified = accumulatedMs >= thresholdMs;
    const completed = qualified && terminalNaturalEnd;
    (await database.execute(`INSERT INTO listening_play_sessions (
        user_id, device_id, play_session_id, source, song_id, track_duration_ms,
        accumulated_ms, qualified_counted, completed_counted, natural_end_seen
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`, [fragment.userId, fragment.deviceId, fragment.playSessionId, fragment.source, fragment.songId, fragment.trackDurationMs, accumulatedMs, qualified ? 1 : 0, completed ? 1 : 0, terminalNaturalEnd ? 1 : 0]));
    return { playCountIncrement: qualified ? 1 : 0, completedCountIncrement: completed ? 1 : 0 };
  }
  if (current.source !== fragment.source || current.song_id !== fragment.songId) {
    throw new Error("同一播放会话不能关联不同歌曲");
  }
  const durationMs = fragment.trackDurationMs ?? current.track_duration_ms;
  const accumulatedMs = current.accumulated_ms + fragment.activeDurationMs;
  const naturalEndSeen = current.natural_end_seen !== 0 || terminalNaturalEnd;
  const qualified = current.qualified_counted !== 0 || accumulatedMs >= qualifiedThreshold(durationMs);
  const completed = current.completed_counted !== 0 || (qualified && naturalEndSeen);
  (await database.execute(`UPDATE listening_play_sessions
     SET track_duration_ms = ?, accumulated_ms = ?, qualified_counted = ?, completed_counted = ?, natural_end_seen = ?
     WHERE user_id = ? AND device_id = ? AND play_session_id = ?`, [durationMs, accumulatedMs, qualified ? 1 : 0, completed ? 1 : 0, naturalEndSeen ? 1 : 0, fragment.userId, fragment.deviceId, fragment.playSessionId]));
  return {
    playCountIncrement: !current.qualified_counted && qualified ? 1 : 0,
    completedCountIncrement: !current.completed_counted && completed ? 1 : 0,
  };
}

function qualifiedThreshold(trackDurationMs: number | null): number {
  return trackDurationMs && trackDurationMs > 0
    ? Math.min(30_000, Math.max(1, Math.floor(trackDurationMs * 0.5)))
    : 30_000;
}

export async function readListeningSummaryState(userId: string): Promise<{ totalMs: number }> {
  const row = (await db().queryOne("SELECT total_ms FROM user_listening_stats WHERE user_id = ?", [userId])) as { total_ms: number } | undefined;
  return { totalMs: row?.total_ms ?? 0 };
}

export type ListeningIntervalRow = { startMs: number; endMs: number };

export type ListeningFragmentInsightRow = {
  platform: "android" | "desktop";
  startMs: number;
  endMs: number;
  activeDurationMs: number;
};

export type ListeningTrackOverviewRow = {
  trackCount: number;
  totalPlays: number;
  totalCompleted: number;
  topArtist: string | null;
  topTrack: ListeningTrackStat | null;
  sources: Array<{ source: ListeningSource; listenedMs: number }>;
};

export async function readUserIntervalsInRange(
  userId: string,
  windowStartMs: number,
  windowEndMs: number,
): Promise<ListeningIntervalRow[]> {
  const rows = (await db().query(
    `SELECT start_ms, end_ms FROM user_listening_intervals
     WHERE user_id = ? AND end_ms > ? AND start_ms < ?
     ORDER BY start_ms ASC`,
    [userId, windowStartMs, windowEndMs],
  )) as Array<{ start_ms: number; end_ms: number }>;
  return rows.map((row) => ({
    startMs: Number(row.start_ms),
    endMs: Number(row.end_ms),
  }));
}

export async function readUserFragmentsInRange(
  userId: string,
  sinceMs: number,
): Promise<ListeningFragmentInsightRow[]> {
  const rows = (await db().query(
    `SELECT platform, start_ms, end_ms, active_duration_ms FROM listening_fragments
     WHERE user_id = ? AND end_ms >= ?`,
    [userId, sinceMs],
  )) as Array<{ platform: string; start_ms: number; end_ms: number; active_duration_ms: number }>;
  return rows.map((row) => ({
    platform: row.platform === "desktop" ? "desktop" : "android",
    startMs: Number(row.start_ms),
    endMs: Number(row.end_ms),
    activeDurationMs: Number(row.active_duration_ms),
  }));
}

export async function readUserTrackOverview(userId: string): Promise<ListeningTrackOverviewRow> {
  const database = db();
  const [aggRow, sourceRows, artistRow, topTrackRow] = await Promise.all([
    database.queryOne(
      `SELECT COUNT(*) AS track_count,
              COALESCE(SUM(play_count), 0) AS total_plays,
              COALESCE(SUM(completed_count), 0) AS total_completed
       FROM user_track_stats
       WHERE user_id = ?`,
      [userId],
    ) as Promise<{ track_count: number; total_plays: number; total_completed: number } | undefined>,
    database.query(
      `SELECT source, COALESCE(SUM(listened_ms), 0) AS listened_ms
       FROM user_track_stats
       WHERE user_id = ?
       GROUP BY source
       ORDER BY listened_ms DESC`,
      [userId],
    ) as Promise<Array<{ source: ListeningSource; listened_ms: number }>>,
    database.queryOne(
      `SELECT artist, COALESCE(SUM(listened_ms), 0) AS listened_ms
       FROM user_track_stats
       WHERE user_id = ? AND artist <> ''
       GROUP BY artist
       ORDER BY listened_ms DESC
       LIMIT 1`,
      [userId],
    ) as Promise<{ artist: string; listened_ms: number } | undefined>,
    database.queryOne(
      `SELECT * FROM user_track_stats
       WHERE user_id = ?
       ORDER BY listened_ms DESC, last_listened_at DESC
       LIMIT 1`,
      [userId],
    ) as Promise<{
      source: ListeningSource; song_id: string; title: string; artist: string; album: string; cover_url: string | null;
      duration_ms: number | null; listened_ms: number; play_count: number; completed_count: number;
      first_listened_at: number; last_listened_at: number;
    } | undefined>,
  ]);

  return {
    trackCount: Number(aggRow?.track_count ?? 0),
    totalPlays: Number(aggRow?.total_plays ?? 0),
    totalCompleted: Number(aggRow?.total_completed ?? 0),
    topArtist: artistRow?.artist?.trim() ? artistRow.artist.trim() : null,
    topTrack: topTrackRow
      ? {
          source: topTrackRow.source,
          songId: topTrackRow.song_id,
          title: topTrackRow.title,
          artist: topTrackRow.artist,
          album: topTrackRow.album,
          coverUrl: topTrackRow.cover_url ?? null,
          durationMs: topTrackRow.duration_ms == null ? null : Number(topTrackRow.duration_ms),
          listenedMs: Number(topTrackRow.listened_ms),
          playCount: Number(topTrackRow.play_count),
          completedCount: Number(topTrackRow.completed_count),
          firstListenedAt: Number(topTrackRow.first_listened_at),
          lastListenedAt: Number(topTrackRow.last_listened_at),
        }
      : null,
    sources: sourceRows
      .filter((r) => Number(r.listened_ms) > 0)
      .map((r) => ({ source: r.source, listenedMs: Number(r.listened_ms) })),
  };
}

export async function listTrackStats(
  userId: string,
  query: { source?: ListeningSource; sort: "listenedMs" | "playCount" | "lastListenedAt"; offset: number; limit: number },
): Promise<ListeningTrackPage> {
  const database = db();
  const where = query.source ? "WHERE user_id = ? AND source = ?" : "WHERE user_id = ?";
  const params: (string | number)[] = query.source ? [userId, query.source] : [userId];
  const count = (await database.queryOne(`SELECT COUNT(*) AS total FROM user_track_stats ${where}`, [...params])) as { total: number };
  const orderBy = query.sort === "playCount"
    ? "play_count DESC, last_listened_at DESC"
    : query.sort === "lastListenedAt"
      ? "last_listened_at DESC"
      : "listened_ms DESC, last_listened_at DESC";
  const rows = (await database.query(`SELECT * FROM user_track_stats ${where} ORDER BY ${orderBy} LIMIT ? OFFSET ?`, [...params, query.limit, query.offset])) as Array<{
    source: ListeningSource; song_id: string; title: string; artist: string; album: string; cover_url: string | null;
    duration_ms: number | null; listened_ms: number; play_count: number; completed_count: number;
    first_listened_at: number; last_listened_at: number;
  }>;
  const list = rows.map((row) => ({
    source: row.source, songId: row.song_id, title: row.title, artist: row.artist, album: row.album, coverUrl: row.cover_url ?? null,
    durationMs: row.duration_ms, listenedMs: row.listened_ms, playCount: row.play_count,
    completedCount: row.completed_count, firstListenedAt: row.first_listened_at, lastListenedAt: row.last_listened_at,
  }));
  return buildPaginatedList(list, count.total, query.offset, query.limit);
}

export async function readLevelConfig(): Promise<ListeningLevelConfig> {
  const database = db();
  const config = (await database.queryOne("SELECT version, updated_at FROM listening_level_config WHERE id = 1", [])) as { version: number; updated_at: number };
  const rules = (await database.query("SELECT level, min_minutes, max_minutes FROM listening_level_rules ORDER BY level ASC", [])) as Array<{ level: number; min_minutes: number; max_minutes: number | null }>;
  return {
    version: config.version,
    updatedAt: config.updated_at,
    rules: rules.map((row) => ({ level: row.level, minMinutes: row.min_minutes, maxMinutes: row.max_minutes })),
  };
}

export async function replaceLevelConfig(expectedVersion: number, rules: readonly ListeningLevelRule[]): Promise<ListeningLevelConfig> {
  return (await runListeningTransaction(async () => {
    const database = db();
    const current = (await database.queryOne("SELECT version FROM listening_level_config WHERE id = 1", [])) as { version: number };
    if (current.version !== expectedVersion) throw new ListeningLevelVersionConflictError();
    const now = Date.now();
    (await database.execute("DELETE FROM listening_level_rules", []));

    for (const rule of rules) (await database.execute("INSERT INTO listening_level_rules (level, min_minutes, max_minutes, created_at, updated_at) VALUES (?, ?, ?, ?, ?)", [rule.level, rule.minMinutes, rule.maxMinutes, now, now]));
    (await database.execute("UPDATE listening_level_config SET version = version + 1, updated_at = ? WHERE id = 1", [now]));
    return (await readLevelConfig());
  }));
}
