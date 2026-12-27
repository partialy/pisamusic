import type { AppSerializedError, RendererErrorReportPayload } from "@/types/clientLogs";

export type ErrorReportContext = Record<string, unknown>;

const REPORT_THROTTLE_WINDOW_MS = 2_000;
const REPORT_THROTTLE_MAX = 4;
const recentReportCounts = new Map<string, { count: number; windowStart: number }>();
let isReporting = false;

function shouldSkipReport(signature: string): boolean {
  const now = Date.now();
  const prev = recentReportCounts.get(signature);
  if (!prev || now - prev.windowStart > REPORT_THROTTLE_WINDOW_MS) {
    if (recentReportCounts.size > 100) {
      for (const [k, v] of recentReportCounts) {
        if (now - v.windowStart > REPORT_THROTTLE_WINDOW_MS) recentReportCounts.delete(k);
      }
    }
    recentReportCounts.set(signature, { count: 1, windowStart: now });
    return false;
  }
  prev.count += 1;
  return prev.count > REPORT_THROTTLE_MAX;
}

function toPlainJsonValue(value: unknown, depth = 0, seen = new WeakSet<object>()): unknown {
  if (value === null || value === undefined) return value ?? null;
  if (typeof value === "boolean" || typeof value === "number") return Number.isFinite(value) || typeof value === "boolean" ? value : String(value);
  if (typeof value === "bigint") return value.toString();
  if (typeof value === "string") return value.length > 4096 ? value.slice(0, 4096) + "...[TRUNCATED]" : value;
  if (typeof value === "function") return `[Function ${value.name || "anonymous"}]`;
  if (typeof value === "symbol") return value.toString();
  if (value instanceof Date) return Number.isNaN(value.getTime()) ? "Invalid Date" : value.toISOString();
  if (value instanceof RegExp) return value.toString();
  if (value instanceof Error) return serializeClientError(value, depth + 1, seen);
  if (typeof value !== "object") return String(value);
  if (seen.has(value)) return "[Circular]";
  if (depth >= 5) return "[MAX_DEPTH]";

  seen.add(value);
  try {
    if (Array.isArray(value)) {
      return value.slice(0, 24).map((item) => toPlainJsonValue(item, depth + 1, seen));
    }
    const out: Record<string, unknown> = {};
    const entries = Object.entries(value as Record<string, unknown>).slice(0, 32);
    for (const [k, v] of entries) {
      if (v === undefined) continue;
      out[k] = toPlainJsonValue(v, depth + 1, seen);
    }
    return out;
  } finally {
    seen.delete(value);
  }
}

export function serializeClientError(
  error: unknown,
  depth = 0,
  seen = new WeakSet<object>(),
): AppSerializedError {
  if (error instanceof Error) {
    seen.add(error);
    const rec = error as Error & Record<string, unknown>;
    const result: AppSerializedError = {
      name: error.name || "Error",
      message: error.message || String(error),
    };
    if (typeof rec.code === "string" || typeof rec.code === "number") result.code = rec.code;
    const status = rec.httpStatus ?? rec.status;
    if (typeof status === "number" && Number.isFinite(status)) result.status = status;
    if (typeof error.stack === "string" && error.stack) result.stack = error.stack;
    if (depth < 3 && rec.cause !== undefined && rec.cause !== null) {
      if (typeof rec.cause !== "object" || !seen.has(rec.cause as object)) {
        result.cause = serializeClientError(rec.cause, depth + 1, seen);
      }
    }
    return result;
  }

  if (error && typeof error === "object") {
    const rec = error as Record<string, unknown>;
    seen.add(rec);
    const name = typeof rec.name === "string" && rec.name.trim() ? rec.name : "Error";
    let message = typeof rec.message === "string" ? rec.message : "";
    if (!message) {
      try {
        message = JSON.stringify(toPlainJsonValue(rec, depth + 1, seen));
      } catch {
        message = String(error);
      }
    }
    const result: AppSerializedError = { name, message };
    if (typeof rec.code === "string" || typeof rec.code === "number") result.code = rec.code;
    const status = rec.httpStatus ?? rec.status;
    if (typeof status === "number" && Number.isFinite(status)) result.status = status;
    if (typeof rec.stack === "string" && rec.stack) result.stack = rec.stack;
    if (depth < 3 && rec.cause !== undefined && rec.cause !== null) {
      if (typeof rec.cause !== "object" || !seen.has(rec.cause as object)) {
        result.cause = serializeClientError(rec.cause, depth + 1, seen);
      }
    }
    return result;
  }

  return {
    name: "Error",
    message: typeof error === "string" ? error : String(error ?? "Unknown error"),
  };
}

function getCurrentRoute(): string | undefined {
  if (typeof window === "undefined") return undefined;
  return window.location?.hash || window.location?.pathname || undefined;
}

function sendErrorPayloadToMain(payload: RendererErrorReportPayload): Promise<boolean> {
  if (typeof window === "undefined") return Promise.resolve(false);
  const rawApi = (window as unknown as { electronAPI?: { reportError?: (p: RendererErrorReportPayload) => unknown } })
    .electronAPI;
  if (!rawApi || typeof rawApi.reportError !== "function") return Promise.resolve(false);

  if (isReporting) return Promise.resolve(false);
  const sig = `${payload.event ?? ""}|${payload.ipcMethod ?? ""}|${payload.name ?? ""}|${(payload.message ?? "").slice(0, 120)}`;
  if (shouldSkipReport(sig)) return Promise.resolve(false);

  isReporting = true;
  try {
    const result = rawApi.reportError(payload);
    if (result && typeof (result as Promise<unknown>).then === "function") {
      return (result as Promise<boolean>).catch(() => false);
    }
    return Promise.resolve(true);
  } catch {
    return Promise.resolve(false);
  } finally {
    isReporting = false;
  }
}

export function reportStructuredError(payload: RendererErrorReportPayload): Promise<boolean> {
  const safePayload: RendererErrorReportPayload = {
    process: payload.process ?? "renderer",
    event: payload.event,
    level: payload.level ?? "ERROR",
    name: payload.name ?? "Error",
    message: payload.message ?? "Renderer error",
    stack: payload.stack,
    code: payload.code,
    status: payload.status,
    cause: payload.cause,
    ipcMethod: payload.ipcMethod,
    ipcChannel: payload.ipcChannel,
    uncloneableArgs: payload.uncloneableArgs,
    route: payload.route ?? getCurrentRoute(),
    component: payload.component,
    vueInfo: payload.vueInfo,
    filename: payload.filename,
    lineno: payload.lineno,
    colno: payload.colno,
    context: payload.context ? (toPlainJsonValue(payload.context) as Record<string, unknown>) : undefined,
    time: payload.time ?? new Date().toISOString(),
  };
  return sendErrorPayloadToMain(safePayload);
}

export function reportError(
  error: unknown,
  context?: ErrorReportContext,
  extra?: Partial<RendererErrorReportPayload>,
): Promise<boolean> {
  const serialized = serializeClientError(error);
  const safeContext = context ? (toPlainJsonValue(context) as Record<string, unknown>) : undefined;
  return reportStructuredError({
    process: extra?.process ?? "renderer",
    event: extra?.event,
    level: extra?.level ?? "ERROR",
    name: serialized.name,
    message: serialized.message,
    stack: extra?.stack ?? serialized.stack,
    code: extra?.code ?? serialized.code,
    status: extra?.status ?? serialized.status,
    cause: extra?.cause ?? serialized.cause,
    ipcMethod: extra?.ipcMethod,
    ipcChannel: extra?.ipcChannel,
    uncloneableArgs: extra?.uncloneableArgs,
    route: extra?.route ?? getCurrentRoute(),
    component: extra?.component,
    vueInfo: extra?.vueInfo,
    filename: extra?.filename,
    lineno: extra?.lineno,
    colno: extra?.colno,
    context: safeContext,
  });
}
