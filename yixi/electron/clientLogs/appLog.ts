import type {
  AppFileLogEntry,
  AppLogProcess,
  AppSerializedError,
  AppUncloneableArgInfo,
  ClientLogLevel,
  RendererErrorReportPayload,
} from "../../src/types/clientLogs";
import { writeAppLogFileEntry } from "./appLogFile";
import { currentDiagnosticTraceId, recordDiagnostic, type DiagnosticEventName } from "./capture";
import {
  extractStackFrames,
  redactSensitiveText,
  sanitizeContextRecord,
  serializeError,
} from "./sanitizer";

export type AppLogInput = {
  level: ClientLogLevel;
  process: AppLogProcess;
  event: DiagnosticEventName | "app_runtime_info";
  message: string;
  error?: unknown;
  serializedError?: AppSerializedError;
  ipcMethod?: string;
  ipcChannel?: string;
  uncloneableArgs?: AppUncloneableArgInfo[];
  route?: string;
  component?: string;
  vueInfo?: string;
  filename?: string;
  lineno?: number;
  colno?: number;
  context?: Record<string, unknown>;
  timestamp?: string;
  skipDatabase?: boolean;
};

const STORM_WINDOW_MS = 2_000;
const STORM_MAX_PER_WINDOW = 5;
const recentSignatures = new Map<string, { count: number; windowStart: number }>();

function shouldSuppressStorm(signature: string): boolean {
  const now = Date.now();
  const prev = recentSignatures.get(signature);
  if (!prev || now - prev.windowStart > STORM_WINDOW_MS) {
    if (recentSignatures.size > 200) {
      for (const [k, v] of recentSignatures) {
        if (now - v.windowStart > STORM_WINDOW_MS) recentSignatures.delete(k);
      }
    }
    recentSignatures.set(signature, { count: 1, windowStart: now });
    return false;
  }
  prev.count += 1;
  return prev.count > STORM_MAX_PER_WINDOW;
}

export function resetAppLogThrottleForTest(): void {
  recentSignatures.clear();
}

function resolveCategory(event: AppLogInput["event"], level: ClientLogLevel): "crash" | "system" {
  if (event === "main_ipc_warn" || event === "app_runtime_warn" || event === "app_runtime_info" || event === "main_start") {
    return "system";
  }
  if (level === "INFO" || level === "WARN") return "system";
  return "crash";
}

function resolveDiagnosticEventName(event: AppLogInput["event"], level: ClientLogLevel): DiagnosticEventName | null {
  if (event === "app_runtime_info" || level === "INFO") return null;
  return event;
}

/** 读取音源业务校验失败时挂在 Error 上的脱敏响应正文（非枚举属性，不随 IPC 传播）。 */
function errorResponseBody(error: unknown): string | undefined {
  if (!error || typeof error !== "object") return undefined;
  const value = (error as { responseBody?: unknown }).responseBody;
  return typeof value === "string" && value ? value : undefined;
}

/**
 * 统一程序日志入口（由主进程完全接管）：
 * 1. 所有程序日志均以单行 NDJSON 写入本地 .log 文件（不含业务网络请求日志）；
 * 2. WARN / ERROR / FATAL 同步写入 SQLite 诊断日志中心，参与分类展示与服务端上报。
 */
export function recordAppLog(input: AppLogInput): AppFileLogEntry | null {
  const serialized =
    input.serializedError ??
    (input.error !== undefined && input.error !== null ? serializeError(input.error) : undefined);

  const safeMessage = redactSensitiveText(
    input.message || serialized?.message || String(input.event),
    1024,
  );
  const safeContext = sanitizeContextRecord(input.context);
  const responseBody = errorResponseBody(input.error);
  const topFrame = serialized?.frames?.[0] ?? "";
  const stormKey = `${input.process}|${input.event}|${input.ipcChannel ?? input.ipcMethod ?? ""}|${safeMessage.slice(0, 120)}|${topFrame.slice(0, 120)}`;
  if (input.level !== "INFO" && shouldSuppressStorm(stormKey)) {
    return null;
  }

  const category = resolveCategory(input.event, input.level);
  const traceId = currentDiagnosticTraceId() ?? null;
  const ts =
    typeof input.timestamp === "string" && !Number.isNaN(Date.parse(input.timestamp))
      ? new Date(input.timestamp).toISOString()
      : new Date().toISOString();

  const fileEntry: AppFileLogEntry = {
    ts,
    level: input.level,
    process: input.process,
    category,
    event: input.event,
    message: safeMessage,
    ...(traceId ? { traceId } : {}),
    ...(serialized ? { error: serialized } : {}),
    ...(input.ipcMethod ? { ipcMethod: redactSensitiveText(input.ipcMethod, 128) } : {}),
    ...(input.ipcChannel ? { ipcChannel: redactSensitiveText(input.ipcChannel, 128) } : {}),
    ...(input.uncloneableArgs?.length ? { uncloneableArgs: input.uncloneableArgs.slice(0, 12) } : {}),
    ...(input.route ? { route: redactSensitiveText(input.route, 256) } : {}),
    ...(input.component ? { component: redactSensitiveText(input.component, 128) } : {}),
    ...(input.filename ? { filename: redactSensitiveText(input.filename, 512) } : {}),
    ...(typeof input.lineno === "number" && Number.isFinite(input.lineno) ? { lineno: input.lineno } : {}),
    ...(typeof input.colno === "number" && Number.isFinite(input.colno) ? { colno: input.colno } : {}),
    ...(safeContext ? { context: safeContext } : {}),
    ...(responseBody ? { responseBody } : {}),
  };

  writeAppLogFileEntry(fileEntry);

  const diagEventName = resolveDiagnosticEventName(input.event, input.level);
  if (!input.skipDatabase && diagEventName) {
    recordDiagnostic(diagEventName, input.level === "WARN" ? "unavailable" : "failed", {
      levelOverride: input.level,
      messageOverride: safeMessage,
      errorMessage: serialized?.message ?? safeMessage,
      errorType: serialized?.name,
      appDetails: {
        process: input.process,
        error: serialized,
        ipcMethod: fileEntry.ipcMethod,
        ipcChannel: fileEntry.ipcChannel,
        uncloneableArgs: fileEntry.uncloneableArgs,
        route: fileEntry.route,
        component: fileEntry.component,
        vueInfo: input.vueInfo ? redactSensitiveText(input.vueInfo, 256) : undefined,
        filename: fileEntry.filename,
        lineno: fileEntry.lineno,
        colno: fileEntry.colno,
        context: safeContext,
        responseBody,
      },
    });
  }

  return fileEntry;
}

export function logMainInfo(message: string, context?: Record<string, unknown>) {
  return recordAppLog({
    level: "INFO",
    process: "main",
    event: "app_runtime_info",
    message,
    context,
    skipDatabase: true,
  });
}

export function logMainWarn(
  message: string,
  errorOrContext?: unknown,
  extraContext?: Record<string, unknown>,
  event: DiagnosticEventName = "app_runtime_warn",
) {
  const { error, context } = splitErrorAndContext(errorOrContext, extraContext);
  return recordAppLog({
    level: "WARN",
    process: "main",
    event,
    message,
    error,
    context,
  });
}

export function logMainError(
  message: string,
  errorOrContext?: unknown,
  extraContext?: Record<string, unknown>,
  options: { event?: DiagnosticEventName; level?: "ERROR" | "FATAL"; ipcChannel?: string } = {},
) {
  const { error, context } = splitErrorAndContext(errorOrContext, extraContext);
  return recordAppLog({
    level: options.level ?? "ERROR",
    process: "main",
    event: options.event ?? "main_runtime_error",
    message,
    error,
    ipcChannel: options.ipcChannel,
    context,
  });
}

function splitErrorAndContext(
  errorOrContext?: unknown,
  extraContext?: Record<string, unknown>,
): { error?: unknown; context?: Record<string, unknown> } {
  if (errorOrContext === undefined || errorOrContext === null) {
    return { context: extraContext };
  }
  if (errorOrContext instanceof Error) {
    return { error: errorOrContext, context: extraContext };
  }
  if (typeof errorOrContext === "object" && !Array.isArray(errorOrContext)) {
    const rec = errorOrContext as Record<string, unknown>;
    const nestedError = rec.error ?? rec.err ?? rec.reason;
    if (nestedError instanceof Error) {
      const rest: Record<string, unknown> = { ...rec };
      delete rest.error;
      delete rest.err;
      delete rest.reason;
      return {
        error: nestedError,
        context: Object.keys(rest).length || extraContext ? { ...rest, ...extraContext } : undefined,
      };
    }
    if (typeof rec.stack === "string" || typeof rec.name === "string") {
      const rest: Record<string, unknown> = { ...rec };
      delete rest.stack;
      delete rest.message;
      delete rest.name;
      return {
        error: {
          name: typeof rec.name === "string" ? rec.name : "Error",
          message: typeof rec.message === "string" ? rec.message : "",
          stack: typeof rec.stack === "string" ? rec.stack : undefined,
        },
        context: Object.keys(rest).length || extraContext ? { ...rest, ...extraContext } : undefined,
      };
    }
    return { context: extraContext ? { ...rec, ...extraContext } : rec };
  }
  return { error: errorOrContext, context: extraContext };
}

const VALID_RENDERER_EVENTS = new Set<DiagnosticEventName>([
  "renderer_error",
  "renderer_vue_error",
  "renderer_window_error",
  "renderer_unhandled_rejection",
  "renderer_ipc_clone_error",
  "desktop_lyric_error",
]);

function resolveRendererEvent(payload: RendererErrorReportPayload, proc: AppLogProcess): DiagnosticEventName {
  if (payload.event && VALID_RENDERER_EVENTS.has(payload.event as DiagnosticEventName)) {
    return payload.event as DiagnosticEventName;
  }
  if (proc === "desktop-lyric") return "desktop_lyric_error";
  if (
    payload.name === "DataCloneError" ||
    /could not be cloned/i.test(payload.message ?? "") ||
    payload.ipcMethod
  ) {
    return "renderer_ipc_clone_error";
  }
  const scope = typeof payload.context?.scope === "string" ? payload.context.scope : "";
  if (scope === "vue") return "renderer_vue_error";
  if (scope === "unhandledrejection") return "renderer_unhandled_rejection";
  if (scope === "window") return "renderer_window_error";
  return "renderer_error";
}

export function logRendererErrorPayload(payload: RendererErrorReportPayload | null | undefined) {
  if (!payload || typeof payload !== "object") return null;

  const diagnosticCategory = payload.context?.diagnosticCategory;
  if (diagnosticCategory === "playback") {
    recordDiagnostic("playback_error", "failed", {
      errorMessage: payload.message,
      source: payload.context?.source,
    });
    return null;
  }

  const proc: AppLogProcess =
    payload.process === "desktop-lyric" || payload.process === "startup" || payload.process === "main"
      ? payload.process
      : "renderer";

  const event = resolveRendererEvent(payload, proc);
  const stack = typeof payload.stack === "string" && payload.stack.trim() ? redactSensitiveText(payload.stack, 12288) : undefined;
  const serialized: AppSerializedError = {
    name: redactSensitiveText(payload.name || "Error", 128),
    message: redactSensitiveText(payload.message || "Renderer error", 2048),
    ...(payload.code !== undefined ? { code: payload.code } : {}),
    ...(typeof payload.status === "number" && Number.isFinite(payload.status) ? { status: payload.status } : {}),
    ...(stack ? { stack, frames: extractStackFrames(stack) } : {}),
    ...(payload.cause ? { cause: serializeError(payload.cause) } : {}),
  };

  const prefix =
    event === "renderer_ipc_clone_error" && payload.ipcMethod
      ? `[IPC ${payload.ipcMethod}] `
      : payload.component
        ? `[${payload.component}] `
        : "";
  const summary = `${prefix}${serialized.name}: ${serialized.message}`;
  const level: ClientLogLevel = payload.level === "WARN" || payload.level === "FATAL" ? payload.level : "ERROR";

  return recordAppLog({
    level,
    process: proc,
    event,
    message: summary,
    serializedError: serialized,
    ipcMethod: payload.ipcMethod,
    ipcChannel: payload.ipcChannel,
    uncloneableArgs: payload.uncloneableArgs,
    route: payload.route ?? (typeof payload.context?.route === "string" ? payload.context.route : undefined),
    component: payload.component ?? (typeof payload.context?.component === "string" ? payload.context.component : undefined),
    vueInfo: payload.vueInfo ?? (typeof payload.context?.info === "string" ? payload.context.info : undefined),
    filename: payload.filename,
    lineno: payload.lineno,
    colno: payload.colno,
    context: payload.context,
    timestamp: payload.time,
  });
}
