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

const OUTCOME_LABELS: Record<string, string> = {
  ok: "成功",
  success: "成功",
  failed: "失败",
  timeout: "超时",
  paused: "已暂停",
  cancelled: "已取消",
  queued: "排队中",
  playing: "播放中",
  stopped: "已停止",
  unavailable: "暂不可用",
};

const URL_OR_HOST_RE = /(?:https?|file):\/\/[^\s"'<>]+|(?:\b[a-z0-9-]+(?:\.[a-z0-9-]+){1,}(?::\d+)?(?:\/[^\s"'<>]*)?)/gi;
const API_PATH_RE = /(?:\b(?:GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS)\s+)?\/[a-z0-9_.-]+(?:\/[a-z0-9_.:-]+)*/gi;

export function stripTechnicalLocation(raw?: string | null): string {
  if (!raw || typeof raw !== "string") return "";
  return raw
    .replace(URL_OR_HOST_RE, "")
    .replace(API_PATH_RE, "")
    .replace(/\s*->\s*/g, " ")
    .replace(/\s{2,}/g, " ")
    .trim();
}

export function categoryLabel(category: ClientLogCategory): string {
  return CATEGORY_LABELS[category] ?? category;
}

export function outcomeLabel(outcome?: string | null): string {
  if (!outcome) return "";
  const lower = outcome.toLowerCase();
  if (OUTCOME_LABELS[lower]) return OUTCOME_LABELS[lower];
  if (lower.startsWith("http_")) {
    const code = lower.slice(5);
    return code === "ok" ? "成功" : "HTTP " + code;
  }
  return outcome;
}

export function parseLogPayload(payloadJson?: string | null): Record<string, unknown> {
  if (!payloadJson) return {};
  try {
    const parsed = JSON.parse(payloadJson);
    return parsed && typeof parsed === "object" && !Array.isArray(parsed)
      ? (parsed as Record<string, unknown>)
      : {};
  } catch {
    return {};
  }
}

export function friendlyLogTitle(row: ClientLogRow): string {
  const mapped = EVENT_LABELS[row.eventName];
  if (mapped) return mapped;
  const cleaned = stripTechnicalLocation(row.message);
  if (cleaned) return cleaned;
  return (CATEGORY_LABELS[row.category] ?? "系统") + "事件";
}

export function friendlyLogSummary(row: ClientLogRow): string {
  const payload = parseLogPayload(row.payloadJson);
  const parts: string[] = [];
  if (row.eventName === "http_request" && typeof payload.path === "string") {
    parts.push([payload.method, payload.host, payload.path].filter(Boolean).join(" "));
  }
  const outcome = outcomeLabel(row.outcome);
  if (outcome) parts.push(outcome);
  const status = typeof payload.status === "number" ? payload.status : null;
  if (status !== null && !parts.includes("HTTP " + status)) {
    parts.push("HTTP " + status);
  }
  if (row.source) parts.push(row.source.toUpperCase());
  if (row.durationMs !== null) parts.push(row.durationMs + " ms");
  if (!parts.length) {
    const cleaned = stripTechnicalLocation(row.message);
    if (cleaned) parts.push(cleaned);
  }
  return parts.join(" · ") || "已记录";
}

export type FriendlyLogField = { label: string; value: string };

export function friendlyLogFields(row: ClientLogRow): FriendlyLogField[] {
  const payload = parseLogPayload(row.payloadJson);
  const fields: FriendlyLogField[] = [
    { label: "事件", value: friendlyLogTitle(row) },
    { label: "模块", value: categoryLabel(row.category) },
    { label: "等级", value: row.level },
    { label: "发生时间", value: new Date(row.occurredAt).toLocaleString() },
  ];
  const outcome = outcomeLabel(row.outcome);
  if (outcome) fields.push({ label: "结果", value: outcome });
  if (row.source) fields.push({ label: "音源", value: row.source.toUpperCase() });
  if (row.durationMs !== null) fields.push({ label: "耗时", value: row.durationMs + " ms" });
  const status = typeof payload.status === "number" ? payload.status : null;
  if (typeof payload.path === "string") fields.push({ label: "请求", value: [payload.method, payload.host, payload.path].filter(Boolean).join(" ") });
  if (status !== null) {
    fields.push({ label: "状态码", value: "HTTP " + status });
  }
  if (typeof payload.businessCode === "number" && ![0, 200].includes(payload.businessCode)) {
    fields.push({ label: "业务码", value: String(payload.businessCode) });
  }
  const respMsg = stripTechnicalLocation(typeof payload.responseMessage === "string" ? payload.responseMessage : "");
  const errMsg = stripTechnicalLocation(typeof payload.errorMessage === "string" ? payload.errorMessage : "");
  const reason = respMsg || errMsg;
  if (reason) fields.push({ label: "简要说明", value: reason });
  fields.push({ label: "上报状态", value: row.uploaded ? "已上报" : "未上报（本地）" });
  return fields;
}
