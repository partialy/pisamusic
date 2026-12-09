import type { DatabaseSync } from "node:sqlite";

export type PlaybackSourceTraceRecord = {
  traceId: string;
  occurredAt: number;
  triggerReason: string;
  policyRevision: number;
  policyMode: string;
  enteredFallback: boolean;
  skipReason?: string | null;
  tryOrder: string;
  originSource: string;
  originSongId: string;
  originTitle: string;
  originArtist: string;
  originDurationSec?: number | null;
  originInfoJson: string;
  kwInfoJson?: string | null;
  wyInfoJson?: string | null;
  qqInfoJson?: string | null;
  kgInfoJson?: string | null;
  extraSourcesJson?: string | null;
  finalOutcome: string;
  actualSource?: string | null;
  actualSongId?: string | null;
  actualQualityKey?: string | null;
  isSwitched: boolean;
  fromMatchCache: boolean;
  fromPhysicalCache: boolean;
  failedStage?: string | null;
  errorSummary?: string | null;
  totalDurationMs: number;
  timelineJson: string;
  isUploaded?: boolean;
  uploadedAt?: number | null;
};

export type PlaybackSourceMatchCacheEntry = {
  cacheKey: string;
  originKey: string;
  originMetaFingerprint: string;
  targetSource: string;
  routeFingerprint: string;
  matcherVersion: number;
  paramsFingerprint: string;
  isNegative: boolean;
  candidatePlayRef?: string | null;
  candidateExtra?: Record<string, string> | null;
  candidateTitle?: string | null;
  candidateArtist?: string | null;
  candidateDurationSec?: number | null;
  matchScore?: number | null;
  actualQualityKey?: string | null;
  actualRouteIdentity?: string | null;
  expiresAt: number;
  lastAccessedAt: number;
  updatedAt: number;
};

type TraceRow = {
  trace_id: string;
  occurred_at: number;
  trigger_reason: string;
  policy_revision: number;
  policy_mode: string;
  entered_fallback: number;
  skip_reason: string | null;
  try_order: string;
  origin_source: string;
  origin_song_id: string;
  origin_title: string;
  origin_artist: string;
  origin_duration_sec: number | null;
  origin_info_json: string;
  kw_info_json: string | null;
  wy_info_json: string | null;
  qq_info_json: string | null;
  kg_info_json: string | null;
  extra_sources_json: string | null;
  final_outcome: string;
  actual_source: string | null;
  actual_song_id: string | null;
  actual_quality_key: string | null;
  is_switched: number;
  from_match_cache: number;
  from_physical_cache: number;
  failed_stage: string | null;
  error_summary: string | null;
  total_duration_ms: number;
  timeline_json: string;
  is_uploaded: number;
  uploaded_at: number | null;
};

type MatchCacheRow = {
  cache_key: string;
  origin_key: string;
  origin_meta_fp: string;
  target_source: string;
  route_fp: string;
  matcher_version: number;
  params_fp: string;
  is_negative: number;
  candidate_play_ref: string | null;
  candidate_extra_json: string | null;
  candidate_title: string | null;
  candidate_artist: string | null;
  candidate_duration_sec: number | null;
  match_score: number | null;
  actual_quality_key: string | null;
  actual_route_identity: string | null;
  expires_at: number;
  last_accessed_at: number;
  updated_at: number;
};

export class PlaybackSourceTraceRepository {
  static readonly MAX_TRACE_RECORDS = 500;
  static readonly MAX_MATCH_CACHE_ENTRIES = 2000;
  private readonly db: DatabaseSync;

  constructor(db: DatabaseSync) {
    this.db = db;
  }

  insertTrace(record: PlaybackSourceTraceRecord, maxRecords = PlaybackSourceTraceRepository.MAX_TRACE_RECORDS) {
    this.db.exec("BEGIN IMMEDIATE");
    try {
      this.db
        .prepare(
          `INSERT INTO playback_source_traces (
             trace_id, occurred_at, trigger_reason, policy_revision, policy_mode,
             entered_fallback, skip_reason, try_order, origin_source, origin_song_id,
             origin_title, origin_artist, origin_duration_sec, origin_info_json,
             kw_info_json, wy_info_json, qq_info_json, kg_info_json, extra_sources_json,
             final_outcome, actual_source, actual_song_id, actual_quality_key,
             is_switched, from_match_cache, from_physical_cache, failed_stage,
             error_summary, total_duration_ms, timeline_json, is_uploaded, uploaded_at
           ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
           ON CONFLICT(trace_id) DO UPDATE SET
             occurred_at = excluded.occurred_at,
             trigger_reason = excluded.trigger_reason,
             policy_revision = excluded.policy_revision,
             policy_mode = excluded.policy_mode,
             entered_fallback = excluded.entered_fallback,
             skip_reason = excluded.skip_reason,
             try_order = excluded.try_order,
             origin_source = excluded.origin_source,
             origin_song_id = excluded.origin_song_id,
             origin_title = excluded.origin_title,
             origin_artist = excluded.origin_artist,
             origin_duration_sec = excluded.origin_duration_sec,
             origin_info_json = excluded.origin_info_json,
             kw_info_json = excluded.kw_info_json,
             wy_info_json = excluded.wy_info_json,
             qq_info_json = excluded.qq_info_json,
             kg_info_json = excluded.kg_info_json,
             extra_sources_json = excluded.extra_sources_json,
             final_outcome = excluded.final_outcome,
             actual_source = excluded.actual_source,
             actual_song_id = excluded.actual_song_id,
             actual_quality_key = excluded.actual_quality_key,
             is_switched = excluded.is_switched,
             from_match_cache = excluded.from_match_cache,
             from_physical_cache = excluded.from_physical_cache,
             failed_stage = excluded.failed_stage,
             error_summary = excluded.error_summary,
             total_duration_ms = excluded.total_duration_ms,
             timeline_json = excluded.timeline_json,
             is_uploaded = excluded.is_uploaded,
             uploaded_at = excluded.uploaded_at`
        )
        .run(
          record.traceId,
          Math.trunc(record.occurredAt),
          record.triggerReason,
          Math.trunc(record.policyRevision),
          record.policyMode,
          record.enteredFallback ? 1 : 0,
          record.skipReason ?? null,
          record.tryOrder,
          record.originSource,
          record.originSongId,
          record.originTitle,
          record.originArtist,
          record.originDurationSec ?? null,
          record.originInfoJson,
          record.kwInfoJson ?? null,
          record.wyInfoJson ?? null,
          record.qqInfoJson ?? null,
          record.kgInfoJson ?? null,
          record.extraSourcesJson ?? null,
          record.finalOutcome,
          record.actualSource ?? null,
          record.actualSongId ?? null,
          record.actualQualityKey ?? null,
          record.isSwitched ? 1 : 0,
          record.fromMatchCache ? 1 : 0,
          record.fromPhysicalCache ? 1 : 0,
          record.failedStage ?? null,
          record.errorSummary ?? null,
          Math.max(0, Math.trunc(record.totalDurationMs)),
          record.timelineJson,
          record.isUploaded ? 1 : 0,
          record.uploadedAt ?? null,
        );
      this.trimTraces(maxRecords);
      this.db.exec("COMMIT");
    } catch (error) {
      this.db.exec("ROLLBACK");
      throw error;
    }
  }

  pendingTraceCount(): number {
    const row = this.db
      .prepare("SELECT COUNT(*) AS cnt FROM playback_source_traces WHERE is_uploaded = 0")
      .get() as { cnt: number };
    return Number(row?.cnt) || 0;
  }

  totalTraceCount(): number {
    const row = this.db
      .prepare("SELECT COUNT(*) AS cnt FROM playback_source_traces")
      .get() as { cnt: number };
    return Number(row?.cnt) || 0;
  }

  listLegacyTraceSummaries(){return (this.db.prepare("SELECT * FROM playback_source_traces ORDER BY occurred_at ASC LIMIT 500").all() as TraceRow[]).map(mapTraceRow);}

  listPendingTraces(limit = 100): PlaybackSourceTraceRecord[] {
    const safeLimit = Math.min(500, Math.max(1, Math.floor(Number(limit) || 100)));
    const rows = this.db
      .prepare(
        `SELECT * FROM playback_source_traces
         WHERE is_uploaded = 0
         ORDER BY occurred_at ASC, trace_id ASC
         LIMIT ?`
      )
      .all(safeLimit) as TraceRow[];
    return rows.map(mapTraceRow);
  }

  markTracesUploaded(traceIds: string[], uploadedAt = Date.now()): number {
    const unique = [...new Set(traceIds.filter(Boolean))];
    if (unique.length === 0) return 0;
    let changed = 0;
    this.db.exec("BEGIN IMMEDIATE");
    try {
      for (let i = 0; i < unique.length; i += 100) {
        const chunk = unique.slice(i, i + 100);
        const placeholders = chunk.map(() => "?").join(",");
        const res = this.db
          .prepare(
            `UPDATE playback_source_traces
             SET is_uploaded = 1, uploaded_at = ?
             WHERE trace_id IN (${placeholders}) AND is_uploaded = 0`
          )
          .run(Math.trunc(uploadedAt), ...chunk);
        changed += Number(res.changes) || 0;
      }
      this.db.exec("COMMIT");
    } catch (error) {
      this.db.exec("ROLLBACK");
      throw error;
    }
    return changed;
  }

  private trimTraces(maxRecords: number) {
    const total = this.totalTraceCount();
    let overflow = total - maxRecords;
    if (overflow <= 0) return;

    const uploadedOldest = this.db
      .prepare(
        `SELECT trace_id FROM playback_source_traces
         WHERE is_uploaded = 1
         ORDER BY occurred_at ASC, trace_id ASC
         LIMIT ?`
      )
      .all(overflow) as { trace_id: string }[];
    if (uploadedOldest.length > 0) {
      this.deleteTracesByIds(uploadedOldest.map((r) => r.trace_id));
      overflow -= uploadedOldest.length;
    }

    if (overflow > 0) {
      const oldestAny = this.db
        .prepare(
          `SELECT trace_id FROM playback_source_traces
           ORDER BY occurred_at ASC, trace_id ASC
           LIMIT ?`
        )
        .all(overflow) as { trace_id: string }[];
      if (oldestAny.length > 0) {
        this.deleteTracesByIds(oldestAny.map((r) => r.trace_id));
      }
    }
  }

  private deleteTracesByIds(ids: string[]) {
    for (let i = 0; i < ids.length; i += 100) {
      const chunk = ids.slice(i, i + 100);
      const placeholders = chunk.map(() => "?").join(",");
      this.db
        .prepare(`DELETE FROM playback_source_traces WHERE trace_id IN (${placeholders})`)
        .run(...chunk);
    }
  }

  // ==================== Match Cache ====================

  getMatchCache(cacheKey: string, nowMillis: number): PlaybackSourceMatchCacheEntry | null {
    const row = this.db
      .prepare("SELECT * FROM playback_source_match_cache WHERE cache_key = ? LIMIT 1")
      .get(cacheKey) as MatchCacheRow | undefined;
    if (!row) return null;
    if (row.expires_at <= nowMillis) {
      this.deleteMatchCache(cacheKey);
      return null;
    }
    this.db
      .prepare("UPDATE playback_source_match_cache SET last_accessed_at = ? WHERE cache_key = ?")
      .run(Math.trunc(nowMillis), cacheKey);
    return { ...mapMatchCacheRow(row), lastAccessedAt: nowMillis };
  }

  findPositiveMatchCacheByOrigin(originKey: string, nowMillis: number): PlaybackSourceMatchCacheEntry[] {
    const rows = this.db
      .prepare(
        `SELECT * FROM playback_source_match_cache
         WHERE origin_key = ? AND is_negative = 0 AND expires_at > ?
         ORDER BY updated_at DESC`
      )
      .all(originKey, Math.trunc(nowMillis)) as MatchCacheRow[];
    return rows.map(mapMatchCacheRow);
  }

  putMatchCache(
    entry: PlaybackSourceMatchCacheEntry,
    maxEntries = PlaybackSourceTraceRepository.MAX_MATCH_CACHE_ENTRIES,
  ) {
    this.db.exec("BEGIN IMMEDIATE");
    try {
      this.db
        .prepare(
          `INSERT INTO playback_source_match_cache (
             cache_key, origin_key, origin_meta_fp, target_source, route_fp,
             matcher_version, params_fp, is_negative, candidate_play_ref,
             candidate_extra_json, candidate_title, candidate_artist,
             candidate_duration_sec, match_score, actual_quality_key,
             actual_route_identity, expires_at, last_accessed_at, updated_at
           ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
           ON CONFLICT(cache_key) DO UPDATE SET
             origin_key = excluded.origin_key,
             origin_meta_fp = excluded.origin_meta_fp,
             target_source = excluded.target_source,
             route_fp = excluded.route_fp,
             matcher_version = excluded.matcher_version,
             params_fp = excluded.params_fp,
             is_negative = excluded.is_negative,
             candidate_play_ref = excluded.candidate_play_ref,
             candidate_extra_json = excluded.candidate_extra_json,
             candidate_title = excluded.candidate_title,
             candidate_artist = excluded.candidate_artist,
             candidate_duration_sec = excluded.candidate_duration_sec,
             match_score = excluded.match_score,
             actual_quality_key = excluded.actual_quality_key,
             actual_route_identity = excluded.actual_route_identity,
             expires_at = excluded.expires_at,
             last_accessed_at = excluded.last_accessed_at,
             updated_at = excluded.updated_at`
        )
        .run(
          entry.cacheKey,
          entry.originKey,
          entry.originMetaFingerprint,
          entry.targetSource,
          entry.routeFingerprint,
          Math.trunc(entry.matcherVersion),
          entry.paramsFingerprint,
          entry.isNegative ? 1 : 0,
          entry.candidatePlayRef ?? null,
          entry.candidateExtra ? JSON.stringify(entry.candidateExtra) : null,
          entry.candidateTitle ?? null,
          entry.candidateArtist ?? null,
          entry.candidateDurationSec ?? null,
          entry.matchScore ?? null,
          entry.actualQualityKey ?? null,
          entry.actualRouteIdentity ?? null,
          Math.trunc(entry.expiresAt),
          Math.trunc(entry.lastAccessedAt),
          Math.trunc(entry.updatedAt),
        );

      const countRow = this.db
        .prepare("SELECT COUNT(*) AS cnt FROM playback_source_match_cache")
        .get() as { cnt: number };
      const overflow = (Number(countRow?.cnt) || 0) - maxEntries;
      if (overflow > 0) {
        const eldest = this.db
          .prepare(
            `SELECT cache_key FROM playback_source_match_cache
             ORDER BY last_accessed_at ASC, cache_key ASC
             LIMIT ?`
          )
          .all(overflow) as { cache_key: string }[];
        if (eldest.length > 0) {
          const placeholders = eldest.map(() => "?").join(",");
          this.db
            .prepare(`DELETE FROM playback_source_match_cache WHERE cache_key IN (${placeholders})`)
            .run(...eldest.map((r) => r.cache_key));
        }
      }
      this.db.exec("COMMIT");
    } catch (error) {
      this.db.exec("ROLLBACK");
      throw error;
    }
  }

  deleteMatchCache(cacheKey: string) {
    this.db.prepare("DELETE FROM playback_source_match_cache WHERE cache_key = ?").run(cacheKey);
  }

  clearMatchCache() {
    this.db.exec("DELETE FROM playback_source_match_cache");
  }
}

function mapTraceRow(row: TraceRow): PlaybackSourceTraceRecord {
  return {
    traceId: row.trace_id,
    occurredAt: Number(row.occurred_at),
    triggerReason: row.trigger_reason,
    policyRevision: Number(row.policy_revision),
    policyMode: row.policy_mode,
    enteredFallback: Number(row.entered_fallback) === 1,
    skipReason: row.skip_reason,
    tryOrder: row.try_order,
    originSource: row.origin_source,
    originSongId: row.origin_song_id,
    originTitle: row.origin_title,
    originArtist: row.origin_artist,
    originDurationSec: row.origin_duration_sec === null ? null : Number(row.origin_duration_sec),
    originInfoJson: row.origin_info_json,
    kwInfoJson: row.kw_info_json,
    wyInfoJson: row.wy_info_json,
    qqInfoJson: row.qq_info_json,
    kgInfoJson: row.kg_info_json,
    extraSourcesJson: row.extra_sources_json,
    finalOutcome: row.final_outcome,
    actualSource: row.actual_source,
    actualSongId: row.actual_song_id,
    actualQualityKey: row.actual_quality_key,
    isSwitched: Number(row.is_switched) === 1,
    fromMatchCache: Number(row.from_match_cache) === 1,
    fromPhysicalCache: Number(row.from_physical_cache) === 1,
    failedStage: row.failed_stage,
    errorSummary: row.error_summary,
    totalDurationMs: Number(row.total_duration_ms),
    timelineJson: row.timeline_json,
    isUploaded: Number(row.is_uploaded) === 1,
    uploadedAt: row.uploaded_at === null ? null : Number(row.uploaded_at),
  };
}

function mapMatchCacheRow(row: MatchCacheRow): PlaybackSourceMatchCacheEntry {
  let candidateExtra: Record<string, string> | null = null;
  if (row.candidate_extra_json) {
    try {
      const parsed = JSON.parse(row.candidate_extra_json);
      if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
        candidateExtra = parsed as Record<string, string>;
      }
    } catch {
      candidateExtra = null;
    }
  }
  return {
    cacheKey: row.cache_key,
    originKey: row.origin_key,
    originMetaFingerprint: row.origin_meta_fp,
    targetSource: row.target_source,
    routeFingerprint: row.route_fp,
    matcherVersion: Number(row.matcher_version),
    paramsFingerprint: row.params_fp,
    isNegative: Number(row.is_negative) === 1,
    candidatePlayRef: row.candidate_play_ref,
    candidateExtra,
    candidateTitle: row.candidate_title,
    candidateArtist: row.candidate_artist,
    candidateDurationSec: row.candidate_duration_sec === null ? null : Number(row.candidate_duration_sec),
    matchScore: row.match_score === null ? null : Number(row.match_score),
    actualQualityKey: row.actual_quality_key,
    actualRouteIdentity: row.actual_route_identity,
    expiresAt: Number(row.expires_at),
    lastAccessedAt: Number(row.last_accessed_at),
    updatedAt: Number(row.updated_at),
  };
}
