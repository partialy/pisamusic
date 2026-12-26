import { randomUUID } from "node:crypto";
import { getAppDb } from "./appDb";
import { readInstallation } from "./installationStore";
import {
  CLIENT_LOG_CATEGORIES,
  CLIENT_LOG_LEVELS,
  type ClientLogCategory,
  type ClientLogLevel,
  type ClientLoggingPolicy,
} from "../config/clientLoggingPolicy";

const LEVEL_ORDER: Record<ClientLogLevel, number> = {
  DEBUG: 10,
  INFO: 20,
  WARN: 30,
  ERROR: 40,
  FATAL: 50,
};

export class ClientLogValidationError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "ClientLogValidationError";
  }
}

export type ClientLogIngestItemInput = {
  eventId: string;
  traceId: string | null;
  spanId: string | null;
  parentSpanId: string | null;
  sessionId: string | null;
  occurredAt: number;
  elapsedMs: number;
  category: ClientLogCategory;
  level: ClientLogLevel;
  eventName: string;
  outcome: string | null;
  source: string | null;
  durationMs: number | null;
  errorCode: string | null;
  message: string;
  payloadJson: string;
  schemaVersion: number;
};

export type ClientLogBatchInput = {
  batchId: string;
  platform: "android" | "desktop";
  deviceId: string;
  appVersion: string;
  triggerMode: "manual" | "auto";
  policyRevision: number;
  events: ClientLogIngestItemInput[];
};

const PASSWORD_KEYS = new Set(["password", "passwd", "pwd", "passwordhash"]);
function normalizeKey(k: string): string { return k.replace(/[_\-\s]/g, "").toLowerCase(); }
function sanitizeValue(val: unknown, depth = 0): unknown {
  if (depth > 10) return "[MAX_DEPTH]";
  if (val === null || val === undefined) return null;
  if (Array.isArray(val)) return val.slice(0, 200).map((item) => sanitizeValue(item, depth + 1));
  if (typeof val === "object") {
    const out: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(val as Record<string, unknown>).slice(0, 200)) {
      out[k] = PASSWORD_KEYS.has(normalizeKey(k)) ? "[REDACTED]" : sanitizeValue(v, depth + 1);
    }
    return out;
  }
  if (typeof val === "string") return val.length > 16384 ? val.slice(0, 16384) : val;
  return val;
}
function sanitizePayloadJson(raw: unknown): string {
  if (typeof raw !== "string" || !raw.trim()) return "{}";
  try {
    const parsed = JSON.parse(raw);
    const json = JSON.stringify(sanitizeValue(parsed));
    return json.length > 65536 ? JSON.stringify({ _truncated: true, preview: json.slice(0, 65000) }) : json;
  } catch { return "{}"; }
}

function cleanStr(val: unknown, maxLen: number, fallback = ""): string {
  if (typeof val !== "string") return fallback;
  const trimmed = val.trim();
  return trimmed.length <= maxLen ? trimmed : trimmed.slice(0, maxLen);
}

function optStr(val: unknown, maxLen: number): string | null {
  if (typeof val !== "string") return null;
  const trimmed = val.trim();
  if (!trimmed) return null;
  return trimmed.length <= maxLen ? trimmed : trimmed.slice(0, maxLen);
}

export function normalizeClientLogBatchInput(
  rawBody: unknown,
  headerDeviceId: string | null,
): { input: ClientLogBatchInput; payloadBytes: number } {
  if (!rawBody || typeof rawBody !== "object" || Array.isArray(rawBody)) {
    throw new ClientLogValidationError("请求体必须为 JSON 对象");
  }
  const serialized = JSON.stringify(rawBody);
  const payloadBytes = Buffer.byteLength(serialized, "utf8");
  if (payloadBytes > 512 * 1024) {
    throw new ClientLogValidationError("单批日志体积不能超过 512 KiB");
  }
  const body = rawBody as Record<string, unknown>;
  const rawEvents = body.events;
  if (!Array.isArray(rawEvents) || rawEvents.length === 0) {
    throw new ClientLogValidationError("events 不能为空");
  }
  if (rawEvents.length > 100) {
    throw new ClientLogValidationError("单批最多上报 100 条事件");
  }

  const batchId = cleanStr(body.batchId, 64) || randomUUID();
  const platform = body.platform === "desktop" ? "desktop" : "android";
  const deviceId = cleanStr(body.deviceId, 128) || cleanStr(headerDeviceId, 128) || "unknown";
  const appVersion = cleanStr(body.appVersion, 64) || "unknown";
  const triggerMode = body.triggerMode === "auto" ? "auto" : "manual";
  const policyRevision = typeof body.policyRevision === "number" && Number.isFinite(body.policyRevision)
    ? Math.max(0, Math.floor(body.policyRevision))
    : 0;

  const events: ClientLogIngestItemInput[] = rawEvents.map((item) => {
    if (!item || typeof item !== "object") {
      throw new ClientLogValidationError("事件格式无效");
    }
    const row = item as Record<string, unknown>;
    const eventId = cleanStr(row.eventId, 64);
    const category = cleanStr(row.category, 32) as ClientLogCategory;
    const level = cleanStr(row.level, 16).toUpperCase() as ClientLogLevel;
    const eventName = cleanStr(row.eventName, 128);
    if (!eventId || !eventName) {
      throw new ClientLogValidationError("eventId 和 eventName 不能为空");
    }
    if (!(CLIENT_LOG_CATEGORIES as readonly string[]).includes(category)) {
      throw new ClientLogValidationError(`不支持的日志分类: ${category}`);
    }
    if (!(CLIENT_LOG_LEVELS as readonly string[]).includes(level)) {
      throw new ClientLogValidationError(`不支持的日志等级: ${level}`);
    }
    const payloadJson = sanitizePayloadJson(row.payloadJson);
    const outcome = optStr(row.outcome, 32);
    let normalizedLevel = level;
    if (category === "network" && eventName === "http_request") {
      const payload = JSON.parse(payloadJson || "{}") as {
        status?: unknown;
        businessCode?: unknown;
        business_code?: unknown;
        biz_code?: unknown;
      } | null;
      const status = payload?.status;
      const bizCode = payload?.businessCode ?? payload?.business_code ?? payload?.biz_code;
      const hasHttpError = typeof status === "number" && Number.isInteger(status) && status >= 400;
      const hasBizError =
        (typeof bizCode === "number" && Number.isFinite(bizCode) && bizCode !== 0 && bizCode !== 200) ||
        (typeof bizCode === "string" && bizCode.trim() !== "" && bizCode.trim() !== "0" && bizCode.trim() !== "200");
      const lowerOutcome = outcome?.toLowerCase() ?? "";
      const isTransportOrExplicitError =
        (level === "ERROR" || level === "FATAL") &&
        (status === undefined ||
          status === null ||
          lowerOutcome === "transport_failed" ||
          lowerOutcome === "failed" ||
          lowerOutcome.startsWith("biz_"));
      normalizedLevel = hasHttpError || hasBizError || isTransportOrExplicitError ? "ERROR" : "INFO";
    }
    return {
      eventId,
      traceId: optStr(row.traceId, 64),
      spanId: optStr(row.spanId, 64),
      parentSpanId: optStr(row.parentSpanId, 64),
      sessionId: optStr(row.sessionId, 64),
      occurredAt: typeof row.occurredAt === "number" && Number.isFinite(row.occurredAt) ? Math.floor(row.occurredAt) : Date.now(),
      elapsedMs: typeof row.elapsedMs === "number" && Number.isFinite(row.elapsedMs) ? Math.floor(row.elapsedMs) : 0,
      category,
      level: normalizedLevel,
      eventName,
      outcome,
      source: optStr(row.source, 32),
      durationMs: typeof row.durationMs === "number" && Number.isFinite(row.durationMs) ? Math.floor(row.durationMs) : null,
      errorCode: optStr(row.errorCode, 64),
      message: cleanStr(row.message, 1024),
      payloadJson,
      schemaVersion: typeof row.schemaVersion === "number" && Number.isFinite(row.schemaVersion) ? Math.floor(row.schemaVersion) : 1,
    };
  });

  return {
    input: { batchId, platform, deviceId, appVersion, triggerMode, policyRevision, events },
    payloadBytes,
  };
}

export async function ingestClientLogBatch(
  input: ClientLogBatchInput,
  payloadBytes: number,
  userId: string,
  policy?: ClientLoggingPolicy,
): Promise<{
  batchId: string;
  receivedCount: number;
  acceptedIds: string[];
  duplicateIds: string[];
  rejectedIds: string[];
}> {
  const db = getAppDb();
  const installation = await readInstallation();
  const installationScope = installation?.installation_id ?? "default";
  const now = Date.now();
  const acceptedIds: string[] = [];
  const duplicateIds: string[] = [];
  const rejectedIds: string[] = [];

  for (const evt of input.events) {
    if (policy) {
      const modPolicy = policy.modules[evt.category];
      if (!modPolicy || !modPolicy.enabled || LEVEL_ORDER[evt.level] < LEVEL_ORDER[modPolicy.captureMinLevel]) {
        rejectedIds.push(evt.eventId);
        continue;
      }
      if (input.triggerMode === "auto") {
        if (!modPolicy.autoUploadEnabled || LEVEL_ORDER[evt.level] < LEVEL_ORDER[modPolicy.autoUploadMinLevel]) {
          rejectedIds.push(evt.eventId);
          continue;
        }
      } else if (!modPolicy.manualUploadEnabled) {
        rejectedIds.push(evt.eventId);
        continue;
      }
    }

    const existing = await db.queryOne<{ id: string }>(
      "SELECT id FROM client_log_events WHERE installation_scope = ? AND event_id = ? LIMIT 1",
      [installationScope, evt.eventId],
    );
    if (existing) {
      duplicateIds.push(evt.eventId);
      continue;
    }
    const rowId = randomUUID();
    await db.execute(
      `INSERT INTO client_log_events (
        id, installation_scope, event_id, batch_id, user_id, platform, device_id, app_version,
        trace_id, span_id, parent_span_id, session_id, occurred_at, received_at, elapsed_ms,
        category, level, event_name, outcome, source, duration_ms, error_code, message, payload_json, schema_version
      ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`,
      [
        rowId, installationScope, evt.eventId, input.batchId, userId, input.platform, input.deviceId, input.appVersion,
        evt.traceId, evt.spanId, evt.parentSpanId, evt.sessionId, evt.occurredAt, now, evt.elapsedMs,
        evt.category, evt.level, evt.eventName, evt.outcome, evt.source, evt.durationMs, evt.errorCode,
        evt.message, evt.payloadJson, evt.schemaVersion,
      ],
    );
    acceptedIds.push(evt.eventId);
  }

  const batchStatus =
    rejectedIds.length > 0 && acceptedIds.length === 0 && duplicateIds.length === 0
      ? "rejected"
      : rejectedIds.length > 0
        ? "partial"
        : "accepted";

  await db.execute(
    `INSERT INTO client_log_upload_batches (
      batch_id, user_id, installation_scope, platform, device_id, app_version, trigger_mode, policy_revision,
      received_count, accepted_count, duplicate_count, rejected_count, payload_bytes, status, error_summary, created_at
    ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
    ON DUPLICATE KEY UPDATE received_count = received_count`,
    [
      input.batchId, userId, installationScope, input.platform, input.deviceId, input.appVersion,
      input.triggerMode, input.policyRevision, input.events.length, acceptedIds.length,
      duplicateIds.length, rejectedIds.length, payloadBytes, batchStatus, null, now,
    ],
  ).catch(async () => {
    // SQLite 不支持 ON DUPLICATE KEY UPDATE，使用 INSERT OR IGNORE
    await db.execute(
      `INSERT OR IGNORE INTO client_log_upload_batches (
        batch_id, user_id, installation_scope, platform, device_id, app_version, trigger_mode, policy_revision,
        received_count, accepted_count, duplicate_count, rejected_count, payload_bytes, status, error_summary, created_at
      ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`,
      [
        input.batchId, userId, installationScope, input.platform, input.deviceId, input.appVersion,
        input.triggerMode, input.policyRevision, input.events.length, acceptedIds.length,
        duplicateIds.length, rejectedIds.length, payloadBytes, batchStatus, null, now,
      ],
    );
  });

  return {
    batchId: input.batchId,
    receivedCount: input.events.length,
    acceptedIds,
    duplicateIds,
    rejectedIds,
  };
}

export async function queryClientLogEvents(params: {
  category?: string;
  level?: string;
  platform?: string;
  deviceId?: string;
  appVersion?: string;
  traceId?: string;
  startTime?: number;
  endTime?: number;
  keyword?: string;
  offset: number;
  limit: number;
}) {
  const db = getAppDb();
  const clauses: string[] = [];
  const args: Array<string | number> = [];
  if (params.category) { clauses.push("category = ?"); args.push(params.category); }
  if (params.level) { clauses.push("level = ?"); args.push(params.level.toUpperCase()); }
  if (params.platform) { clauses.push("platform = ?"); args.push(params.platform); }
  if (params.deviceId) { clauses.push("device_id = ?"); args.push(params.deviceId); }
  if (params.appVersion) { clauses.push("app_version = ?"); args.push(params.appVersion); }
  if (params.traceId) { clauses.push("trace_id = ?"); args.push(params.traceId); }
  if (params.startTime !== undefined) { clauses.push("occurred_at >= ?"); args.push(params.startTime); }
  if (params.endTime !== undefined) { clauses.push("occurred_at <= ?"); args.push(params.endTime); }
  if (params.keyword) {
    clauses.push("(event_name LIKE ? OR message LIKE ?)");
    args.push(`%${params.keyword}%`, `%${params.keyword}%`);
  }
  const where = clauses.length ? `WHERE ${clauses.join(" AND ")}` : "";
  const countRow = await db.queryOne<{ total: number }>(`SELECT COUNT(*) AS total FROM client_log_events ${where}`, args);
  const total = Number(countRow?.total ?? 0);
  const rows = await db.query<Record<string, unknown>>(
    `SELECT * FROM client_log_events ${where} ORDER BY occurred_at DESC, id DESC LIMIT ? OFFSET ?`,
    [...args, params.limit, params.offset],
  );
  return {
    list: rows,
    total,
    offset: params.offset,
    limit: params.limit,
    hasMore: params.offset + rows.length < total,
  };
}

export async function queryClientLogTrace(traceId: string) {
  const db = getAppDb();
  return db.query<Record<string, unknown>>(
    "SELECT * FROM client_log_events WHERE trace_id = ? ORDER BY occurred_at ASC, elapsed_ms ASC LIMIT 200",
    [traceId],
  );
}

export async function queryClientLogBatches(params: {
  platform?: string;
  deviceId?: string;
  triggerMode?: string;
  offset: number;
  limit: number;
}) {
  const db = getAppDb();
  const clauses: string[] = [];
  const args: Array<string | number> = [];
  if (params.platform) { clauses.push("platform = ?"); args.push(params.platform); }
  if (params.deviceId) { clauses.push("device_id = ?"); args.push(params.deviceId); }
  if (params.triggerMode) { clauses.push("trigger_mode = ?"); args.push(params.triggerMode); }
  const where = clauses.length ? `WHERE ${clauses.join(" AND ")}` : "";
  const countRow = await db.queryOne<{ total: number }>(`SELECT COUNT(*) AS total FROM client_log_upload_batches ${where}`, args);
  const total = Number(countRow?.total ?? 0);
  const list = await db.query<Record<string, unknown>>(
    `SELECT * FROM client_log_upload_batches ${where} ORDER BY created_at DESC, batch_id DESC LIMIT ? OFFSET ?`,
    [...args, params.limit, params.offset],
  );
  return { list, total, offset: params.offset, limit: params.limit, hasMore: params.offset + list.length < total };
}

export async function getClientLogOverview(rangeDays: number) {
  const db = getAppDb();
  const now = Date.now();
  const since = now - rangeDays * 86_400_000;
  const summaryRow = await db.queryOne<{ totalEvents: number; deviceCount: number; errorCount: number }>(
    `SELECT COUNT(*) AS totalEvents,
            COUNT(DISTINCT device_id) AS deviceCount,
            SUM(CASE WHEN level IN ('ERROR','FATAL') THEN 1 ELSE 0 END) AS errorCount
     FROM client_log_events WHERE occurred_at >= ?`,
    [since],
  );
  const byCategory = await db.query<{ category: string; count: number }>(
    "SELECT category, COUNT(*) AS count FROM client_log_events WHERE occurred_at >= ? GROUP BY category ORDER BY count DESC",
    [since],
  );
  const byLevel = await db.query<{ level: string; count: number }>(
    "SELECT level, COUNT(*) AS count FROM client_log_events WHERE occurred_at >= ? GROUP BY level",
    [since],
  );
  const recentBatches = await db.query<Record<string, unknown>>(
    "SELECT * FROM client_log_upload_batches ORDER BY created_at DESC LIMIT 10",
  );
  return {
    rangeDays,
    totalEvents: Number(summaryRow?.totalEvents ?? 0),
    deviceCount: Number(summaryRow?.deviceCount ?? 0),
    errorCount: Number(summaryRow?.errorCount ?? 0),
    byCategory: byCategory.map((r) => ({ category: r.category, count: Number(r.count) })),
    byLevel: byLevel.map((r) => ({ level: r.level, count: Number(r.count) })),
    recentBatches,
  };
}

export async function previewClientLogCleanup(filter: { category?: string; olderThanMs: number }) {
  const db = getAppDb();
  const clauses = ["occurred_at < ?"];
  const args: Array<string | number> = [filter.olderThanMs];
  if (filter.category) { clauses.push("category = ?"); args.push(filter.category); }
  const row = await db.queryOne<{ count: number }>(
    `SELECT COUNT(*) AS count FROM client_log_events WHERE ${clauses.join(" AND ")}`,
    args,
  );
  return { count: Number(row?.count ?? 0) };
}

export async function executeClientLogCleanup(filter: { category?: string; olderThanMs: number }) {
  const db = getAppDb();
  const clauses = ["occurred_at < ?"];
  const args: Array<string | number> = [filter.olderThanMs];
  if (filter.category) { clauses.push("category = ?"); args.push(filter.category); }
  const preview = await previewClientLogCleanup(filter);
  await db.execute(`DELETE FROM client_log_events WHERE ${clauses.join(" AND ")}`, args);
  return { deletedCount: preview.count };
}

export async function deleteClientLogEventsByIds(ids: string[]) {
  const uniqueIds = Array.from(new Set(ids.map((v) => String(v).trim()).filter(Boolean)));
  if (!uniqueIds.length) return { deletedCount: 0 };
  const db = getAppDb();
  let deletedCount = 0;
  for (let i = 0; i < uniqueIds.length; i += 100) {
    const chunk = uniqueIds.slice(i, i + 100);
    const placeholders = chunk.map(() => "?").join(",");
    const res = await db.execute(`DELETE FROM client_log_events WHERE id IN (${placeholders})`, chunk);
    deletedCount += Number(res.affectedRows ?? 0);
  }
  return { deletedCount };
}

export async function clearClientLogEvents(filter: { category?: string } = {}) {
  const db = getAppDb();
  if (filter.category) {
    const res = await db.execute("DELETE FROM client_log_events WHERE category = ?", [filter.category]);
    return { deletedCount: Number(res.affectedRows ?? 0) };
  }
  const res = await db.execute("DELETE FROM client_log_events");
  return { deletedCount: Number(res.affectedRows ?? 0) };
}

export async function deleteClientLogBatchesByIds(batchIds: string[]) {
  const uniqueIds = Array.from(new Set(batchIds.map((v) => String(v).trim()).filter(Boolean)));
  if (!uniqueIds.length) return { deletedCount: 0 };
  const db = getAppDb();
  let deletedCount = 0;
  for (let i = 0; i < uniqueIds.length; i += 100) {
    const chunk = uniqueIds.slice(i, i + 100);
    const placeholders = chunk.map(() => "?").join(",");
    const res = await db.execute(`DELETE FROM client_log_upload_batches WHERE batch_id IN (${placeholders})`, chunk);
    deletedCount += Number(res.affectedRows ?? 0);
  }
  return { deletedCount };
}

export async function clearClientLogBatches() {
  const db = getAppDb();
  const res = await db.execute("DELETE FROM client_log_upload_batches");
  return { deletedCount: Number(res.affectedRows ?? 0) };
}

export async function appendClientLogAudit(
  adminUsername: string,
  action: string,
  summary: string,
  detail: Record<string, unknown> = {},
) {
  const db = getAppDb();
  await db.execute(
    "INSERT INTO client_log_audit_logs (id, admin_username, action, summary, detail_json, created_at) VALUES (?,?,?,?,?,?)",
    [randomUUID(), adminUsername, action, summary.slice(0, 512), JSON.stringify(detail), Date.now()],
  );
}

export async function queryClientLogAudits(offset: number, limit: number) {
  const db = getAppDb();
  const row = await db.queryOne<{ total: number }>("SELECT COUNT(*) AS total FROM client_log_audit_logs");
  const total = Number(row?.total ?? 0);
  const list = await db.query<Record<string, unknown>>(
    "SELECT * FROM client_log_audit_logs ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
    [limit, offset],
  );
  return { list, total, offset, limit, hasMore: offset + list.length < total };
}
