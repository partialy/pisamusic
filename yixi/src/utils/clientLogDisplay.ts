import type { ClientLogCategory, ClientLogRow } from "@/types/clientLogs";

const CATEGORY_LABELS: Record<ClientLogCategory, string> = {
  playback: "播放",
  download: "下载",
  search: "搜索",
  network: "网络",
  source_match: "换源",
  crash: "异常",
  system: "系统",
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
  renderer_error: "界面运行异常",
  main_error: "主程序运行异常",
  main_start: "应用启动",
};

export function categoryLabel(category: ClientLogCategory): string {
  return CATEGORY_LABELS[category] ?? "诊断";
}

function eventLabel(eventName: string): string | undefined {
  return Object.prototype.hasOwnProperty.call(EVENT_LABELS, eventName) ? EVENT_LABELS[eventName] : undefined;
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

/** 用户查询和导出只带摘要，原始诊断由主进程上报。 */
export function toPublicClientLogRow(row: ClientLogRow): ClientLogRow {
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
    message: "",
    payloadJson: "{}",
    schemaVersion: row.schemaVersion,
    uploaded: row.uploaded,
  };
}

export type FriendlyLogField = { label: string; value: string };

function diagnosticFields(row: ClientLogRow): FriendlyLogField[] {
  const fields: FriendlyLogField[] = [];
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
