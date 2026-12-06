import { getAppDb } from "./appDb";
import type { DbClient, SqlValue } from "./core/types";
import type { PaginatedListData } from "../types/response";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";
import {
  parseStoredTraceJson,
  type AdminPlaybackSourceTraceDetail,
  type AdminPlaybackSourceTraceFilter,
  type AdminPlaybackSourceTraceListItem,
  type AdminPlaybackSourceTraceSummary,
  type PlaybackSourceStepBrief,
  type PlaybackSourceTraceBatchInput,
  type PlaybackSourceTraceBatchResult,
  type PlaybackTracePlatform,
} from "./playbackSourceTraceTypes";

export * from "./playbackSourceTraceTypes";

type TraceRow = {
  trace_id: string;
  platform: PlaybackTracePlatform;
  user_id: string | null;
  device_id: string | null;
  app_version: string;
  app_version_code: number;
  os_version: string;
  device_model: string;
  network_type: string;
  occurred_at: number;
  received_at: number;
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
  origin_info_json?: string;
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
  timeline_json?: string;
};

export async function insertPlaybackSourceTraces(
  input: PlaybackSourceTraceBatchInput,
  userId: string | null,
  db: DbClient = getAppDb(),
): Promise<PlaybackSourceTraceBatchResult> {
  const ids = input.traces.map((t) => t.traceId);
  const placeholders = ids.map(() => "?").join(",");
  const existingRows = await db.query<{ trace_id: string }>(
    `SELECT trace_id FROM playback_source_traces WHERE trace_id IN (${placeholders})`,
    ids,
  );
  const existing = new Set(existingRows.map((row) => row.trace_id));
  const fresh = input.traces.filter((t) => !existing.has(t.traceId));
  const receivedAt = Date.now();

  if (fresh.length === 0) {
    return {
      receivedCount: input.traces.length,
      acceptedCount: 0,
      duplicateCount: input.traces.length,
      acceptedTraceIds: [],
    };
  }

  const insertPrefix = db.dialect === "mysql" ? "INSERT IGNORE INTO" : "INSERT OR IGNORE INTO";
  const acceptedIds: string[] = [];

  await db.transaction(async (tx) => {
    for (const item of fresh) {
      const result = await tx.execute(
        `${insertPrefix} playback_source_traces (
          trace_id, platform, user_id, device_id, app_version, app_version_code,
          os_version, device_model, network_type, occurred_at, received_at,
          trigger_reason, policy_revision, policy_mode, entered_fallback, skip_reason,
          try_order, origin_source, origin_song_id, origin_title, origin_artist,
          origin_duration_sec, origin_info_json, kw_info_json, wy_info_json,
          qq_info_json, kg_info_json, extra_sources_json, final_outcome,
          actual_source, actual_song_id, actual_quality_key, is_switched,
          from_match_cache, from_physical_cache, failed_stage, error_summary,
          total_duration_ms, timeline_json
        ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`,
        [
          item.traceId,
          input.environment.platform,
          userId,
          input.environment.deviceId,
          input.environment.appVersion,
          input.environment.appVersionCode,
          input.environment.osVersion,
          input.environment.deviceModel,
          input.environment.networkType,
          item.occurredAt,
          receivedAt,
          item.triggerReason,
          item.policyRevision,
          item.policyMode,
          item.enteredFallback ? 1 : 0,
          item.skipReason,
          item.tryOrder,
          item.originSource,
          item.originSongId,
          item.originTitle,
          item.originArtist,
          item.originDurationSec,
          item.originInfoJson,
          item.kwInfoJson,
          item.wyInfoJson,
          item.qqInfoJson,
          item.kgInfoJson,
          item.extraSourcesJson,
          item.finalOutcome,
          item.actualSource,
          item.actualSongId,
          item.actualQualityKey,
          item.isSwitched ? 1 : 0,
          item.fromMatchCache ? 1 : 0,
          item.fromPhysicalCache ? 1 : 0,
          item.failedStage,
          item.errorSummary,
          item.totalDurationMs,
          item.timelineJson,
        ],
      );
      if (result.affectedRows > 0) acceptedIds.push(item.traceId);
    }
  });

  return {
    receivedCount: input.traces.length,
    acceptedCount: acceptedIds.length,
    duplicateCount: input.traces.length - acceptedIds.length,
    acceptedTraceIds: acceptedIds,
  };
}

function extractSourceStep(source: string, rawJson: string | null): PlaybackSourceStepBrief | null {
  if (!rawJson) return null;
  const parsed = parseStoredTraceJson(rawJson);
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return null;
  const obj = parsed as Record<string, unknown>;
  const status = typeof obj.status === "string" && obj.status ? obj.status : "attempted";
  const durationMs =
    typeof obj.totalDurationMs === "number" && Number.isFinite(obj.totalDurationMs)
      ? Math.trunc(obj.totalDurationMs)
      : null;
  const summary =
    typeof obj.summary === "string" && obj.summary
      ? obj.summary
      : typeof obj.reason === "string" && obj.reason
        ? obj.reason
        : null;
  return { source, status, durationMs, summary };
}

function buildSourceSteps(row: TraceRow): PlaybackSourceStepBrief[] {
  const bySource: Record<string, string | null> = {
    kw: row.kw_info_json,
    wy: row.wy_info_json,
    qq: row.qq_info_json,
    kg: row.kg_info_json,
  };
  const order = row.try_order.split(",").map((s) => s.trim().toLowerCase()).filter(Boolean);
  const visited = new Set<string>();
  const steps: PlaybackSourceStepBrief[] = [];

  for (const src of order) {
    visited.add(src);
    const step = extractSourceStep(src, bySource[src] ?? null);
    if (step) steps.push(step);
  }
  for (const [src, raw] of Object.entries(bySource)) {
    if (visited.has(src)) continue;
    const step = extractSourceStep(src, raw);
    if (step) steps.push(step);
  }
  if (row.extra_sources_json) {
    const extra = parseStoredTraceJson(row.extra_sources_json);
    if (extra && typeof extra === "object" && !Array.isArray(extra)) {
      for (const [src, val] of Object.entries(extra as Record<string, unknown>)) {
        if (visited.has(src)) continue;
        const step = extractSourceStep(src, JSON.stringify(val));
        if (step) steps.push(step);
      }
    }
  }
  return steps;
}

function mapListItem(row: TraceRow, userName: string | null): AdminPlaybackSourceTraceListItem {
  return {
    traceId: row.trace_id,
    platform: row.platform,
    userId: row.user_id,
    userName,
    deviceId: row.device_id,
    appVersion: row.app_version,
    appVersionCode: Number(row.app_version_code),
    osVersion: row.os_version,
    deviceModel: row.device_model,
    networkType: row.network_type,
    occurredAt: Number(row.occurred_at),
    receivedAt: Number(row.received_at),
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
    sourceSteps: buildSourceSteps(row),
  };
}

function buildWhereClause(filter: AdminPlaybackSourceTraceFilter): { where: string; args: SqlValue[] } {
  const parts: string[] = [];
  const args: SqlValue[] = [];
  if (filter.platform) {
    parts.push("platform = ?");
    args.push(filter.platform);
  }
  if (filter.finalOutcome) {
    parts.push("final_outcome = ?");
    args.push(filter.finalOutcome);
  }
  if (filter.originSource) {
    parts.push("origin_source = ?");
    args.push(filter.originSource.toLowerCase());
  }
  if (filter.actualSource) {
    parts.push("actual_source = ?");
    args.push(filter.actualSource.toLowerCase());
  }
  if (typeof filter.enteredFallback === "boolean") {
    parts.push("entered_fallback = ?");
    args.push(filter.enteredFallback ? 1 : 0);
  }
  if (typeof filter.policyRevision === "number" && Number.isInteger(filter.policyRevision)) {
    parts.push("policy_revision = ?");
    args.push(filter.policyRevision);
  }
  if (filter.userId) {
    parts.push("user_id = ?");
    args.push(filter.userId);
  }
  if (typeof filter.from === "number" && Number.isFinite(filter.from)) {
    parts.push("occurred_at >= ?");
    args.push(Math.trunc(filter.from));
  }
  if (typeof filter.to === "number" && Number.isFinite(filter.to)) {
    parts.push("occurred_at < ?");
    args.push(Math.trunc(filter.to));
  }
  const keyword = filter.keyword?.trim();
  if (keyword) {
    const like = `%${keyword}%`;
    parts.push(
      "(origin_title LIKE ? OR origin_artist LIKE ? OR origin_song_id LIKE ? OR COALESCE(actual_song_id, '') LIKE ? OR trace_id LIKE ? OR COALESCE(user_id, '') LIKE ? OR COALESCE(device_id, '') LIKE ?)",
    );
    args.push(like, like, like, like, like, like, like);
  }
  return { where: parts.length ? ` WHERE ${parts.join(" AND ")}` : "", args };
}

export async function listAdminPlaybackSourceTraces(
  filter: AdminPlaybackSourceTraceFilter,
  db: DbClient = getAppDb(),
): Promise<PaginatedListData<AdminPlaybackSourceTraceListItem>> {
  const { offset, limit } = normalizePagination(filter.offset, filter.limit);
  const { where, args } = buildWhereClause(filter);
  const totalRow = await db.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total FROM playback_source_traces${where}`,
    args,
  );
  const rows = await db.query<TraceRow>(
    `SELECT trace_id, platform, user_id, device_id, app_version, app_version_code,
            os_version, device_model, network_type, occurred_at, received_at,
            trigger_reason, policy_revision, policy_mode, entered_fallback, skip_reason,
            try_order, origin_source, origin_song_id, origin_title, origin_artist,
            origin_duration_sec, kw_info_json, wy_info_json, qq_info_json, kg_info_json,
            extra_sources_json, final_outcome, actual_source, actual_song_id,
            actual_quality_key, is_switched, from_match_cache, from_physical_cache,
            failed_stage, error_summary, total_duration_ms
     FROM playback_source_traces${where}
     ORDER BY occurred_at DESC, trace_id DESC
     LIMIT ? OFFSET ?`,
    [...args, limit, offset],
  );
  const userIds = [...new Set(rows.map((r) => r.user_id).filter((id): id is string => Boolean(id)))];
  const users = userIds.length
    ? await db.query<{ id: string; username: string }>(
        `SELECT id, username FROM users WHERE id IN (${userIds.map(() => "?").join(",")})`,
        userIds,
      )
    : [];
  const nameMap = new Map(users.map((u) => [u.id, u.username]));
  return buildPaginatedList(
    rows.map((row) => mapListItem(row, row.user_id ? nameMap.get(row.user_id) ?? null : null)),
    totalRow?.total ?? 0,
    offset,
    limit,
  );
}

export async function summarizeAdminPlaybackSourceTraces(
  filter: AdminPlaybackSourceTraceFilter,
  db: DbClient = getAppDb(),
): Promise<AdminPlaybackSourceTraceSummary> {
  const { where, args } = buildWhereClause(filter);
  const agg = await db.queryOne<{
    total: number;
    entered_count: number | null;
    switched_count: number | null;
    origin_ok_count: number | null;
    phys_cache_count: number | null;
    listen_skip_count: number | null;
    no_source_count: number | null;
    err_count: number | null;
    avg_duration: number | null;
  }>(
    `SELECT COUNT(*) AS total,
            SUM(CASE WHEN entered_fallback = 1 THEN 1 ELSE 0 END) AS entered_count,
            SUM(CASE WHEN final_outcome = 'switched_success' THEN 1 ELSE 0 END) AS switched_count,
            SUM(CASE WHEN final_outcome = 'origin_success' THEN 1 ELSE 0 END) AS origin_ok_count,
            SUM(CASE WHEN final_outcome = 'physical_cache_hit' THEN 1 ELSE 0 END) AS phys_cache_count,
            SUM(CASE WHEN final_outcome = 'skipped_listen_together' THEN 1 ELSE 0 END) AS listen_skip_count,
            SUM(CASE WHEN final_outcome = 'no_available_source' THEN 1 ELSE 0 END) AS no_source_count,
            SUM(CASE WHEN final_outcome IN ('terminal_error', 'timeout', 'cancelled') THEN 1 ELSE 0 END) AS err_count,
            AVG(total_duration_ms) AS avg_duration
     FROM playback_source_traces${where}`,
    args,
  );
  const sourceRows = await db.query<{ actual_source: string; total: number }>(
    `SELECT actual_source, COUNT(*) AS total
     FROM playback_source_traces${where ? `${where} AND actual_source IS NOT NULL` : " WHERE actual_source IS NOT NULL"}
     GROUP BY actual_source`,
    args,
  );
  const byActualSource: Record<string, number> = {};
  for (const row of sourceRows) {
    if (row.actual_source) byActualSource[row.actual_source] = Number(row.total);
  }
  return {
    total: Number(agg?.total ?? 0),
    enteredFallbackCount: Number(agg?.entered_count ?? 0),
    switchedSuccessCount: Number(agg?.switched_count ?? 0),
    originSuccessCount: Number(agg?.origin_ok_count ?? 0),
    physicalCacheHitCount: Number(agg?.phys_cache_count ?? 0),
    skippedListenTogetherCount: Number(agg?.listen_skip_count ?? 0),
    noAvailableSourceCount: Number(agg?.no_source_count ?? 0),
    errorOrTimeoutCount: Number(agg?.err_count ?? 0),
    avgDurationMs: Math.round(Number(agg?.avg_duration ?? 0)),
    byActualSource,
  };
}

export async function getAdminPlaybackSourceTraceDetail(
  traceId: string,
  db: DbClient = getAppDb(),
): Promise<AdminPlaybackSourceTraceDetail | null> {
  const row = await db.queryOne<TraceRow>(
    "SELECT * FROM playback_source_traces WHERE trace_id = ?",
    [traceId],
  );
  if (!row) return null;
  const user = row.user_id
    ? await db.queryOne<{ username: string }>("SELECT username FROM users WHERE id = ?", [row.user_id])
    : null;
  return {
    ...mapListItem(row, user?.username ?? null),
    originInfo: parseStoredTraceJson(row.origin_info_json ?? null),
    kwInfo: parseStoredTraceJson(row.kw_info_json),
    wyInfo: parseStoredTraceJson(row.wy_info_json),
    qqInfo: parseStoredTraceJson(row.qq_info_json),
    kgInfo: parseStoredTraceJson(row.kg_info_json),
    extraSources: parseStoredTraceJson(row.extra_sources_json),
    timeline: parseStoredTraceJson(row.timeline_json ?? null),
  };
}

export async function countPlaybackSourceTracesBefore(
  cutoffMs: number,
  db: DbClient = getAppDb(),
): Promise<number> {
  const row = await db.queryOne<{ total: number }>(
    "SELECT COUNT(*) AS total FROM playback_source_traces WHERE received_at < ?",
    [cutoffMs],
  );
  return Number(row?.total ?? 0);
}

export async function deletePlaybackSourceTracesBatch(
  cutoffMs: number,
  limit = 500,
  db: DbClient = getAppDb(),
): Promise<number> {
  const rows = await db.query<{ trace_id: string }>(
    "SELECT trace_id FROM playback_source_traces WHERE received_at < ? ORDER BY received_at ASC, trace_id ASC LIMIT ?",
    [cutoffMs, limit],
  );
  if (!rows.length) return 0;
  const ids = rows.map((r) => r.trace_id);
  const res = await db.execute(
    `DELETE FROM playback_source_traces WHERE trace_id IN (${ids.map(() => "?").join(",")})`,
    ids,
  );
  return res.affectedRows;
}

export async function deleteAllPlaybackSourceTraces(
  db: DbClient = getAppDb(),
): Promise<number> {
  const res = await db.execute("DELETE FROM playback_source_traces");
  return res.affectedRows;
}
