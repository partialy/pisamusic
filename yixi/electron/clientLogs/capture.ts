import { safeCustomSourceFields } from "../customSource/diagnosticFields";
import { randomUUID } from "node:crypto";
import { AsyncLocalStorage } from "node:async_hooks";
import { boundedResponseBody, type HttpFailureInput } from "./httpFailure";
import type {
  AppLogProcess,
  AppSerializedError,
  AppUncloneableArgInfo,
  ClientLogCategory,
  ClientLogEvent,
  ClientLogLevel,
} from "../../src/types/clientLogs";
import { diagnosticErrorDetails, safeSearchDetails, type SearchHttpDetails } from "./searchDetails";
import { redactSensitiveText, sanitizeContextRecord } from "./sanitizer";

const eventDefs = {
  playback_error: { category: "playback", message: "播放错误" },
  playback_resolve: { category: "playback", message: "播放取链" },
  playback_state: { category: "playback", message: "播放状态变化" },
  media_cache_hit: { category: "playback", message: "完整物理缓存命中" },
  media_cache_miss: { category: "playback", message: "原源完整物理缓存未命中" },
  media_cache_range_hit: { category: "playback", message: "本地缓存分片命中" },
  media_cache_request: { category: "playback", message: "媒体缓存读取" },
  media_cache_fill: { category: "playback", message: "媒体后台缓存" },
  media_cache_recover: { category: "playback", message: "音频断流自愈" },
  download_transfer: { category: "download", message: "下载传输" },
  download_assets: { category: "download", message: "下载后处理" },
  source_match: { category: "source_match", message: "跨音源匹配" },
  search_songs: { category: "search", message: "搜索歌曲" },
  search_playlists: { category: "search", message: "搜索歌单" },
  search_suggest: { category: "search", message: "搜索联想" },
  music_api_route: { category: "search", message: "音乐接口路由" },
  download_task: { category: "download", message: "下载任务" },
  network_system: { category: "network", message: "系统请求" },
  network_gateway: { category: "network", message: "网关请求" },
  comment_replies: { category: "network", message: "歌曲楼中楼加载" },
  renderer_error: { category: "crash", message: "渲染进程异常" },
  main_error: { category: "crash", message: "主进程异常" },
  main_uncaught_exception: { category: "crash", message: "主进程未捕获异常" },
  main_unhandled_rejection: { category: "crash", message: "主进程未处理 Promise 拒绝" },
  main_ipc_error: { category: "crash", message: "主进程 IPC 代码异常" },
  main_runtime_error: { category: "crash", message: "主进程运行异常" },
  renderer_vue_error: { category: "crash", message: "Vue 渲染异常" },
  renderer_window_error: { category: "crash", message: "渲染进程脚本异常" },
  renderer_unhandled_rejection: { category: "crash", message: "渲染进程未处理 Promise 拒绝" },
  renderer_ipc_clone_error: { category: "crash", message: "IPC 参数克隆失败" },
  desktop_lyric_error: { category: "crash", message: "桌面歌词运行异常" },
  renderer_process_gone: { category: "crash", message: "渲染进程崩溃退出" },
  main_ipc_warn: { category: "system", message: "主进程 IPC 业务告警" },
  app_runtime_warn: { category: "system", message: "程序运行告警" },
  main_start: { category: "system", message: "主进程启动" },
  custom_source_operation: { category: "system", message: "自定义音源" },
} as const;

export type DiagnosticEventName = keyof typeof eventDefs;
type EventName = DiagnosticEventName;
type Outcome = "ok" | "failed" | "paused" | "cancelled" | "queued" | "playing" | "stopped" | "unavailable";

export type AppEventDetails = {
  process?: AppLogProcess;
  error?: AppSerializedError;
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
  /** 已由 boundedResponseBody 脱敏并限长（8 KiB）的失败响应正文，仅用于业务结构校验失败等场景。 */
  responseBody?: string;
};

type Details = SearchHttpDetails & {
  levelOverride?: ClientLogLevel;
  messageOverride?: string;
  errorCodeOverride?: string;
  appDetails?: AppEventDetails;
  errorType?: string;
  stackFrames?: string[];
  customAction?: unknown;
  customVersion?: unknown;
  customCode?: unknown;
  source?: unknown;
  count?: unknown;
  switched?: unknown;
  legacyLogId?: unknown;
  httpFailure?: HttpFailureInput;
  serverRequestId?: string;
  responseBody?: string;
  responseBodyTruncated?: boolean;
  cacheKey?: unknown;
  qualityKey?: unknown;
  routeMode?: unknown;
  apiRoute?: unknown;
  routeOperation?: unknown;
  protocolSource?: unknown;
  routeReason?: unknown;
};

type Sink = { scope: () => string; write: (scope: string, event: ClientLogEvent) => void };
let sink: Sink | undefined;

export type DiagnosticTraceContext = Readonly<{ traceId: string; scope: string }>;
const traces = new AsyncLocalStorage<DiagnosticTraceContext>();

export function captureDiagnosticContext() {
  return traces.getStore();
}
export function withCapturedDiagnosticContext<T>(context: DiagnosticTraceContext | undefined, run: () => T): T {
  return context ? traces.run(context, run) : withDiagnosticTrace(run);
}
export function currentDiagnosticTraceId() {
  return traces.getStore()?.traceId;
}
export function withDiagnosticTrace<T>(run: () => T): T {
  if (traces.getStore()) return run();
  let scope = "";
  try {
    scope = sink?.scope() || "";
  } catch {}
  return traces.run({ traceId: randomUUID(), scope }, run);
}

const sessionId = randomUUID();
const started = Date.now();
export function setDiagnosticSink(value: Sink | undefined) {
  sink = value;
}

const SOURCES = new Set([
  "kg", "kg-lite", "wy", "kw", "qq", "local", "cloud", "mg", "soda", "bilibili",
  "apple", "5sing", "qianqian", "jamendo", "joox", "spotify", "kuwo", "netease",
  "kugou", "fivesing", "migu",
]);

const APP_PROGRAM_EVENTS = new Set<EventName>([
  "renderer_error",
  "main_error",
  "main_uncaught_exception",
  "main_unhandled_rejection",
  "main_ipc_error",
  "main_runtime_error",
  "renderer_vue_error",
  "renderer_window_error",
  "renderer_unhandled_rejection",
  "renderer_ipc_clone_error",
  "desktop_lyric_error",
  "renderer_process_gone",
  "main_ipc_warn",
  "app_runtime_warn",
]);

const MAX_APP_PAYLOAD_BYTES = 32 * 1024;

function safeNumber(v: unknown) {
  return typeof v === "number" && Number.isFinite(v) && v >= 0 ? Math.min(2147483647, Math.round(v)) : null;
}

function buildAppPayload(details: Details): Record<string, unknown> {
  const app = details.appDetails;
  const out: Record<string, unknown> = {};

  if (app?.process) out.process = app.process;

  const errName = app?.error?.name ?? details.errorType;
  if (typeof errName === "string" && errName.trim()) {
    out.errorType = redactSensitiveText(errName.trim(), 128);
  }
  const errMsg = app?.error?.message ?? (typeof details.errorMessage === "string" ? details.errorMessage : undefined);
  if (errMsg) {
    out.errorMessage = redactSensitiveText(errMsg, 2048);
  }
  if (app?.error?.code !== undefined) {
    out.errorCode = typeof app.error.code === "string" ? redactSensitiveText(app.error.code, 128) : app.error.code;
  }
  if (typeof app?.error?.status === "number" && Number.isFinite(app.error.status)) {
    out.status = app.error.status;
  }
  if (app?.error?.stack) {
    out.stack = redactSensitiveText(app.error.stack, 12288);
  }
  const frames = app?.error?.frames?.length
    ? app.error.frames.slice(0, 20)
    : details.stackFrames?.map((f) => redactSensitiveText(f, 240)).slice(0, 20);
  if (frames && frames.length) {
    out.stackFrames = frames;
  }
  if (app?.error?.cause) {
    out.cause = app.error.cause;
  }
  if (app?.error?.errors?.length) {
    out.errors = app.error.errors;
  }
  if (app?.ipcMethod) out.ipcMethod = redactSensitiveText(app.ipcMethod, 128);
  if (app?.ipcChannel) out.ipcChannel = redactSensitiveText(app.ipcChannel, 128);
  if (app?.uncloneableArgs?.length) {
    out.uncloneableArgs = app.uncloneableArgs.slice(0, 12).map((item) => ({
      path: redactSensitiveText(item.path, 256),
      type: redactSensitiveText(item.type, 128),
      reason: redactSensitiveText(item.reason, 256),
    }));
  }
  if (app?.route) out.route = redactSensitiveText(app.route, 256);
  if (app?.component) out.component = redactSensitiveText(app.component, 128);
  if (app?.vueInfo) out.vueInfo = redactSensitiveText(app.vueInfo, 256);
  if (app?.filename) out.filename = redactSensitiveText(app.filename, 512);
  if (typeof app?.lineno === "number" && Number.isFinite(app.lineno)) out.lineno = app.lineno;
  if (typeof app?.colno === "number" && Number.isFinite(app.colno)) out.colno = app.colno;
  if (app?.context) {
    const safeCtx = sanitizeContextRecord(app.context, { maxDepth: 5, maxKeys: 32, maxStringLen: 1024 });
    if (safeCtx) out.context = safeCtx;
  }
  if (typeof app?.responseBody === "string" && app.responseBody) {
    out.response_body = app.responseBody;
  }

  return out;
}

function boundedJsonStringify(obj: Record<string, unknown>, maxBytes = MAX_APP_PAYLOAD_BYTES): string {
  let json = JSON.stringify(obj);
  if (Buffer.byteLength(json, "utf8") <= maxBytes) return json;

  const trimmed: Record<string, unknown> = { ...obj };
  if (trimmed.context) {
    trimmed.context = "[TRUNCATED]";
    json = JSON.stringify(trimmed);
    if (Buffer.byteLength(json, "utf8") <= maxBytes) return json;
  }
  if (typeof trimmed.stack === "string" && trimmed.stack.length > 4096) {
    trimmed.stack = trimmed.stack.slice(0, 4096) + " ...[TRUNCATED]";
    json = JSON.stringify(trimmed);
    if (Buffer.byteLength(json, "utf8") <= maxBytes) return json;
  }
  if (trimmed.cause) {
    delete trimmed.cause;
    json = JSON.stringify(trimmed);
  }
  if (Buffer.byteLength(json, "utf8") > maxBytes) {
    return JSON.stringify({
      process: trimmed.process,
      errorType: trimmed.errorType,
      errorMessage: typeof trimmed.errorMessage === "string" ? trimmed.errorMessage.slice(0, 1024) : undefined,
      ipcMethod: trimmed.ipcMethod,
      ipcChannel: trimmed.ipcChannel,
      _truncated: true,
    });
  }
  return json;
}

function resolveAppErrorCode(name: EventName, details: Details): string | null {
  if (details.errorCodeOverride) {
    const clean = details.errorCodeOverride.trim();
    if (/^[A-Za-z][A-Za-z0-9_]{0,63}$/.test(clean)) return clean;
  }
  if (name === "renderer_ipc_clone_error") return "DataCloneError";
  const rawName = details.appDetails?.error?.name ?? details.errorType;
  if (typeof rawName === "string" && /^[A-Z][A-Za-z0-9_]{0,63}$/.test(rawName.trim())) {
    return rawName.trim();
  }
  const rawCode = details.appDetails?.error?.code;
  if (typeof rawCode === "string" && /^[A-Za-z][A-Za-z0-9_]{0,63}$/.test(rawCode.trim())) {
    return rawCode.trim();
  }
  return name === "main_ipc_warn" || name === "app_runtime_warn" ? "APP_WARN" : "OPERATION_FAILED";
}

export function createDiagnosticEvent(
  name: EventName,
  outcome: Outcome,
  details: Details = {},
  durationMs: number | null = null,
  traceId: string = randomUUID(),
): ClientLogEvent {
  const def = eventDefs[name];
  const isAppProgramEvent = APP_PROGRAM_EVENTS.has(name);
  const httpStatus = safeNumber(details.status);
  const extra = safeSearchDetails(details);
  const hasFailedBusinessCode =
    outcome === "failed" && extra.businessCode !== undefined && ![0, 200].includes(extra.businessCode);

  const computedLevel: ClientLogLevel =
    details.levelOverride ??
    (def.category === "network"
      ? (httpStatus !== null && httpStatus >= 400) || hasFailedBusinessCode
        ? "ERROR"
        : "INFO"
      : name === "main_ipc_warn" || name === "app_runtime_warn"
        ? "WARN"
        : outcome === "failed"
          ? "ERROR"
          : outcome === "unavailable"
            ? "WARN"
            : "INFO");

  const source =
    typeof details.source === "string" && SOURCES.has(details.source.toLowerCase())
      ? details.source.toLowerCase()
      : null;

  if (name === "custom_source_operation") {
    const safe = safeCustomSourceFields(outcome, details);
    return {
      eventId: randomUUID(),
      traceId,
      spanId: randomUUID(),
      parentSpanId: null,
      sessionId,
      occurredAt: Date.now(),
      elapsedMs: Date.now() - started,
      category: "system",
      level: computedLevel,
      eventName: name,
      outcome,
      source,
      durationMs: safeNumber(durationMs),
      ...safe,
      message: def.message,
      schemaVersion: 1,
    };
  }

  if (isAppProgramEvent) {
    const appPayload = buildAppPayload(details);
    const message = details.messageOverride
      ? redactSensitiveText(details.messageOverride, 512)
      : appPayload.errorMessage
        ? redactSensitiveText(`${def.message}: ${String(appPayload.errorMessage)}`, 512)
        : def.message;
    return {
      eventId: randomUUID(),
      traceId,
      spanId: randomUUID(),
      parentSpanId: null,
      sessionId,
      occurredAt: Date.now(),
      elapsedMs: Date.now() - started,
      category: def.category as ClientLogCategory,
      level: computedLevel,
      eventName: name,
      outcome,
      source,
      durationMs: safeNumber(durationMs),
      errorCode: resolveAppErrorCode(name, details),
      message,
      payloadJson: boundedJsonStringify(appPayload),
      schemaVersion: 1,
    };
  }

  const status = safeNumber(details.status);
  const count = safeNumber(details.count);
  const routeFields =
    name === "music_api_route"
      ? {
          routeMode: details.routeMode === "direct" || details.routeMode === "proxy" ? details.routeMode : undefined,
          apiRoute:
            typeof details.apiRoute === "string" &&
            ["direct", "proxy", "direct-with-search-fallback", "legacy", "server"].includes(details.apiRoute)
              ? details.apiRoute
              : undefined,
          routeOperation:
            typeof details.routeOperation === "string" &&
            [
              "songSearch", "suggest", "hotSearch", "comments", "lyrics", "qualityInfo",
              "metadata", "metadataAux", "playlist", "playlistSearch", "playlistCategories",
              "playlistDetail", "playlistTracks", "playlistList", "hotRank", "artist", "album", "home",
            ].includes(details.routeOperation)
              ? details.routeOperation
              : undefined,
          protocolSource:
            typeof details.protocolSource === "string" && SOURCES.has(details.protocolSource)
              ? details.protocolSource
              : undefined,
          routeReason: details.routeReason === "search-fallback" ? details.routeReason : undefined,
        }
      : {};

  const request = details.httpFailure;
  let networkFields: Record<string, string> = {};
  if (def.category === "network" && request) {
    try {
      const url = new URL(request.url);
      networkFields = { method: request.method, host: url.host, path: redactSensitiveText(url.pathname, 256) };
      if (typeof details.serverRequestId === "string" && /^[A-Za-z0-9_.:-]{6,64}$/.test(details.serverRequestId.trim())) {
        networkFields.server_request_id = details.serverRequestId.trim();
      }
      if (outcome === "failed" && details.responseBody) {
        networkFields.response_body = boundedResponseBody(details.responseBody, details.responseBodyTruncated === true);
      }
    } catch {
      /* 地址解析失败仍保留耗时和状态。 */
    }
  }

  const cacheFields = name.startsWith("media_cache_")
    ? {
        cacheKey:
          typeof details.cacheKey === "string" && /^[a-f0-9]{64}$/.test(details.cacheKey)
            ? details.cacheKey.slice(0, 16)
            : undefined,
        qualityKey:
          typeof details.qualityKey === "string" && /^[a-z0-9:_-]{1,48}$/i.test(details.qualityKey)
            ? details.qualityKey
            : undefined,
      }
    : {};

  const errorCode =
    outcome === "failed"
      ? status !== null && status >= 400
        ? "HTTP_" + status
        : extra.businessCode !== undefined && ![0, 200].includes(extra.businessCode)
          ? "BUSINESS_" + extra.businessCode
          : extra.errorMessage
            ? "OPERATION_FAILED"
            : null
      : null;

  return {
    eventId: randomUUID(),
    traceId,
    spanId: randomUUID(),
    parentSpanId: null,
    sessionId,
    occurredAt: Date.now(),
    elapsedMs: Date.now() - started,
    category: def.category as ClientLogCategory,
    level: computedLevel,
    eventName: def.category === "network" ? "http_request" : name,
    outcome,
    source,
    durationMs: safeNumber(durationMs),
    errorCode,
    message: def.message,
    payloadJson: JSON.stringify({
      ...(status !== null ? { status } : {}),
      ...(count !== null ? { count } : {}),
      ...(typeof details.switched === "boolean" ? { switched: details.switched } : {}),
      ...(typeof details.legacyLogId === "string" && /^[0-9a-f-]{36}$/i.test(details.legacyLogId)
        ? { legacyLogId: details.legacyLogId }
        : {}),
      ...extra,
      ...routeFields,
      ...cacheFields,
      ...networkFields,
    }),
    schemaVersion: 1,
  };
}

/** 捕获身份与操作起始时间，结束时不读取新登录账号。 */
export function beginDiagnostic(name: EventName, details: Details = {}) {
  const category = eventDefs[name].category;
  const isSystemWarnEvent = name === "main_ipc_warn" || name === "app_runtime_warn";
  const enabledEvent =
    name === "network_system" ||
    name === "network_gateway" ||
    name === "playback_resolve" ||
    name === "playback_error" ||
    name === "download_task" ||
    category === "crash" ||
    isSystemWarnEvent;
  if (!enabledEvent) return (_outcome: Outcome, _extra: Details = {}) => {};
  const target = sink;
  let scope = "";
  try {
    scope = target?.scope() || "";
  } catch {}
  const context = traces.getStore();
  if (context) scope = context.scope;
  const time = Date.now();
  const traceId = context?.traceId ?? randomUUID();
  let finished = false;
  return (outcome: Outcome, extra: Details = {}) => {
    if (finished) return;
    finished = true;
    if (category !== "network" && !isSystemWarnEvent && outcome !== "failed") return;
    try {
      if (scope && target === sink) {
        target?.write(scope, createDiagnosticEvent(name, outcome, { ...details, ...extra }, Date.now() - time, traceId));
      }
    } catch {
      /* 诊断不影响业务 */
    }
  };
}

export function recordDiagnostic(name: EventName, outcome: Outcome, details: Details = {}) {
  beginDiagnostic(name, details)(outcome);
}

export async function withDiagnostic<T>(name: EventName, details: Details, run: () => Promise<T> | T): Promise<T> {
  return withDiagnosticTrace(async () => {
    const finish = beginDiagnostic(name, details);
    try {
      const result = await run();
      finish("ok");
      return result;
    } catch (error) {
      finish("failed", diagnosticErrorDetails(error));
      throw error;
    }
  });
}
