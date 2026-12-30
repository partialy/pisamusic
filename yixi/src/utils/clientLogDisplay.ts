import type {
  AppFileLogEntry,
  AppSerializedError,
  AppUncloneableArgInfo,
  ClientLogCategory,
  ClientLogLevel,
  ClientLogRow,
} from "../types/clientLogs";

const CATEGORY_LABELS: Record<ClientLogCategory, string> = {
  playback: "播放",
  download: "下载",
  search: "搜索",
  network: "网络",
  source_match: "换源",
  crash: "程序异常",
  system: "系统告警",
  webview: "网页",
};

const EVENT_LABELS: Record<string, string> = {
  playback_resolve: "播放取链",
  playback_state: "播放状态变化",
  media_cache_hit: "本地缓存命中",
  media_cache_miss: "本地缓存未命中",
  media_cache_range_hit: "缓存分片命中",
  media_cache_request: "媒体缓存读取",
  media_cache_fill: "媒体后台缓存",
  media_cache_recover: "音频断流恢复",
  download_transfer: "下载传输",
  download_assets: "下载后处理",
  download_task: "下载任务",
  source_match: "跨音源匹配",
  search_songs: "搜索歌曲",
  search_playlists: "搜索歌单",
  search_suggest: "搜索联想",
  music_api_route: "音乐服务调度",
  network_system: "系统网络请求",
  http_request: "网络请求",
  playback_error: "播放错误",
  network_gateway: "音源网络请求",
  comment_replies: "评论回复加载",
  renderer_error: "渲染进程异常",
  main_error: "主进程异常",
  main_uncaught_exception: "主进程未捕获异常",
  main_unhandled_rejection: "主进程 Promise 未处理拒绝",
  main_ipc_error: "主进程 IPC 代码异常",
  main_runtime_error: "主进程运行异常",
  renderer_vue_error: "Vue 渲染异常",
  renderer_window_error: "渲染进程脚本异常",
  renderer_unhandled_rejection: "渲染进程 Promise 未处理拒绝",
  renderer_ipc_clone_error: "IPC 参数克隆失败",
  desktop_lyric_error: "桌面歌词运行异常",
  renderer_process_gone: "渲染进程崩溃退出",
  main_ipc_warn: "IPC 业务告警",
  app_runtime_warn: "程序运行告警",
  main_start: "应用启动",
  custom_source_operation: "自定义音源",
};

const APP_DIAGNOSTIC_EVENTS = new Set([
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

export type AppLogPayloadView = {
  process?: string;
  errorType?: string;
  errorMessage?: string;
  errorCode?: string | number;
  status?: number;
  stack?: string;
  stackFrames?: string[];
  cause?: AppSerializedError;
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
};

export function categoryLabel(category: ClientLogCategory): string {
  return CATEGORY_LABELS[category] ?? "诊断";
}

function eventLabel(eventName: string): string | undefined {
  return Object.prototype.hasOwnProperty.call(EVENT_LABELS, eventName) ? EVENT_LABELS[eventName] : undefined;
}

export function isAppDiagnosticRow(row: Pick<ClientLogRow, "category" | "eventName">): boolean {
  return row.category === "crash" || (row.category === "system" && APP_DIAGNOSTIC_EVENTS.has(row.eventName));
}

function logErrorCode(row: ClientLogRow): string | null {
  const code = row.errorCode?.trim();
  if (code && /^(?:HTTP_[45]\d{2}|BUSINESS_-?\d{1,10}|(?!HTTP_)[A-Z][A-Z0-9_]{0,63}|[A-Z][A-Za-z0-9]{0,58}Error)$/.test(code)) {
    return code;
  }
  const legacyOutcome = /^http_([45]\d{2})$/i.exec(row.outcome ?? "");
  if (legacyOutcome) return "HTTP_" + legacyOutcome[1];
  try {
    const status = JSON.parse(row.payloadJson)?.status;
    if (typeof status === "number" && Number.isInteger(status) && status >= 400 && status < 600) {
      return "HTTP_" + status;
    }
  } catch { /* 旧记录可能没有有效的附加字段。 */ }
  return null;
}

function pickPublicAppPayload(rawPayloadJson: string): string {
  try {
    const parsed = JSON.parse(rawPayloadJson) as Record<string, unknown> | null;
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return "{}";
    const allowedKeys = [
      "process",
      "errorType",
      "errorMessage",
      "errorCode",
      "status",
      "stack",
      "stackFrames",
      "cause",
      "errors",
      "ipcMethod",
      "ipcChannel",
      "uncloneableArgs",
      "route",
      "component",
      "vueInfo",
      "filename",
      "lineno",
      "colno",
      "context",
    ] as const;
    const out: Record<string, unknown> = {};
    for (const key of allowedKeys) {
      if (parsed[key] !== undefined && parsed[key] !== null) {
        out[key] = parsed[key];
      }
    }
    return JSON.stringify(out);
  } catch {
    return "{}";
  }
}

/**
 * 方案 A 本地可见性规则：
 * - 程序日志/程序报错（crash 与 system 下的程序告警）：本地完整保留脱敏后的错误消息、IPC 方法与调用堆栈，方便直接排查；
 * - 业务/网络日志：本地继续只暴露脱敏摘要（错误码与耗时），不暴露上游真实域名与 URL；详细请求体上报后供管理员查看。
 */
export function toPublicClientLogRow(row: ClientLogRow): ClientLogRow {
  const isAppRow = isAppDiagnosticRow(row);
  return {
    eventId: row.eventId,
    traceId: row.traceId,
    spanId: null,
    parentSpanId: null,
    sessionId: null,
    occurredAt: row.occurredAt,
    elapsedMs: 0,
    category: row.category,
    level: row.level,
    eventName: eventLabel(row.eventName) ? row.eventName : "diagnostic_event",
    outcome: null,
    source: null,
    durationMs: row.durationMs !== null && Number.isFinite(row.durationMs) && row.durationMs >= 0 ? row.durationMs : null,
    errorCode: logErrorCode(row),
    message: isAppRow ? (row.message || "").slice(0, 512) : "",
    payloadJson: isAppRow ? pickPublicAppPayload(row.payloadJson) : "{}",
    schemaVersion: row.schemaVersion,
    uploaded: row.uploaded,
  };
}

export function parseAppLogPayload(row?: ClientLogRow | null): AppLogPayloadView | null {
  if (!row || !isAppDiagnosticRow(row)) return null;
  try {
    const parsed = JSON.parse(row.payloadJson || "{}");
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return null;
    return parsed as AppLogPayloadView;
  } catch {
    return null;
  }
}

export type ParsedAppFileLogLine = {
  id: string;
  raw: string;
  ts: string;
  level: ClientLogLevel;
  process: string;
  category: string;
  event: string;
  message: string;
  stack: string;
  ipcMethod?: string;
  ipcChannel?: string;
  route?: string;
  component?: string;
  uncloneableArgs?: AppUncloneableArgInfo[];
  context?: Record<string, unknown> | null;
  cause?: AppSerializedError;
  parsed: boolean;
};

/** 解析单行 NDJSON 程序日志（同时兼容历史 Winston JSON 日志行）。 */
export function parseAppFileLogLine(line: string, index: number): ParsedAppFileLogLine {
  try {
    const data = JSON.parse(line) as Partial<AppFileLogEntry> & Record<string, unknown>;
    const rawLevel = String(data.level || "INFO").toUpperCase();
    const level: ClientLogLevel =
      rawLevel === "FATAL" || rawLevel === "ERROR" || rawLevel === "WARN" || rawLevel === "INFO"
        ? (rawLevel as ClientLogLevel)
        : "INFO";
    const errObj =
      data.error && typeof data.error === "object" && !Array.isArray(data.error)
        ? (data.error as AppSerializedError)
        : null;
    const stack =
      (typeof errObj?.stack === "string" && errObj.stack) ||
      (typeof data.stack === "string" && data.stack) ||
      "";
    const message =
      (typeof data.message === "string" && data.message) ||
      (typeof errObj?.message === "string" && errObj.message) ||
      line;
    const ts =
      (typeof data.ts === "string" && data.ts) ||
      (typeof data.timestamp === "string" && data.timestamp) ||
      (typeof data.time === "string" && data.time) ||
      "";
    const proc =
      (typeof data.process === "string" && data.process) ||
      (message.startsWith("renderer error") ? "renderer" : "main");
    const event = (typeof data.event === "string" && data.event) || "app_log";
    const category = (typeof data.category === "string" && data.category) || (level === "ERROR" || level === "FATAL" ? "crash" : "system");

    return {
      id: `${index}-${ts}`,
      raw: line,
      ts,
      level,
      process: proc,
      category,
      event,
      message,
      stack,
      ipcMethod: typeof data.ipcMethod === "string" ? data.ipcMethod : undefined,
      ipcChannel: typeof data.ipcChannel === "string" ? data.ipcChannel : undefined,
      route: typeof data.route === "string" ? data.route : undefined,
      component: typeof data.component === "string" ? data.component : undefined,
      uncloneableArgs: Array.isArray(data.uncloneableArgs) ? (data.uncloneableArgs as AppUncloneableArgInfo[]) : undefined,
      context: data.context && typeof data.context === "object" && !Array.isArray(data.context)
        ? (data.context as Record<string, unknown>)
        : null,
      cause: errObj?.cause,
      parsed: true,
    };
  } catch {
    return {
      id: `${index}-raw`,
      raw: line,
      ts: "",
      level: "INFO",
      process: "main",
      category: "system",
      event: "raw",
      message: line,
      stack: "",
      parsed: false,
    };
  }
}

export type FriendlyLogField = { label: string; value: string };

function diagnosticFields(row: ClientLogRow): FriendlyLogField[] {
  const fields: FriendlyLogField[] = [];
  if (isAppDiagnosticRow(row)) {
    const payload = parseAppLogPayload(row);
    if (payload?.process) fields.push({ label: "进程", value: payload.process });
    if (payload?.ipcMethod) fields.push({ label: "IPC 方法", value: payload.ipcMethod });
    if (payload?.ipcChannel) fields.push({ label: "IPC 通道", value: payload.ipcChannel });
    if (payload?.component) fields.push({ label: "组件", value: payload.component });
    if (payload?.route) fields.push({ label: "路由", value: payload.route });
    if (payload?.filename) {
      const loc =
        payload.lineno != null
          ? `${payload.filename}:${payload.lineno}${payload.colno != null ? `:${payload.colno}` : ""}`
          : payload.filename;
      fields.push({ label: "位置", value: loc });
    }
    const errMsg = payload?.errorMessage || row.message;
    if (errMsg) fields.push({ label: "错误信息", value: errMsg });
  }
  const code = logErrorCode(row);
  if (code) fields.push({ label: "错误码", value: code.replace(/^HTTP_/, "HTTP ") });
  if (row.durationMs !== null && Number.isFinite(row.durationMs) && row.durationMs >= 0) {
    fields.push({ label: "耗时", value: row.durationMs + " ms" });
  }
  return fields;
}

export function friendlyLogTitle(row: ClientLogRow): string {
  return eventLabel(row.eventName) ?? categoryLabel(row.category) + "事件";
}

export function friendlyLogSummary(row: ClientLogRow): string {
  if (isAppDiagnosticRow(row)) {
    const payload = parseAppLogPayload(row);
    const parts: string[] = [];
    if (payload?.ipcMethod) parts.push(`IPC ${payload.ipcMethod}`);
    else if (payload?.ipcChannel) parts.push(`IPC ${payload.ipcChannel}`);
    else if (payload?.process) parts.push(payload.process);
    const msg = payload?.errorMessage || row.message;
    if (msg) parts.push(msg.length > 90 ? msg.slice(0, 90) + "…" : msg);
    if (parts.length) return parts.join(" · ");
  }
  return diagnosticFields(row).map(({ value }) => value).join(" · ") || "已记录";
}

export function friendlyLogFields(row: ClientLogRow): FriendlyLogField[] {
  return [
    { label: "事件", value: friendlyLogTitle(row) },
    { label: "分类", value: categoryLabel(row.category) },
    { label: "等级", value: row.level },
    { label: "时间", value: new Date(row.occurredAt).toLocaleString() },
    ...diagnosticFields(row),
    { label: "上报状态", value: row.uploaded ? "已上报" : "未上报（本地）" },
  ];
}
