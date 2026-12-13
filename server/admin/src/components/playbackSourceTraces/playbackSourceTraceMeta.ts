export const SOURCE_NAMES: Record<string, string> = {
  kg: "酷狗",
  "kg-lite": "酷狗概念版",
  kw: "酷我",
  wy: "网易云",
  qq: "QQ 音乐",
  soda: "汽水音乐",
  migu: "咪咕音乐",
  qianqian: "千千音乐",
  fivesing: "5sing",
  bilibili: "哔哩哔哩",
  apple: "Apple Music",
};

export const PLATFORM_LABELS: Record<string, string> = {
  android: "Pisa Music手机端",
  desktop: "Pisa Music桌面端",
};

export const POLICY_MODE_LABELS: Record<string, string> = {
  prefer: "优先替代源",
  failure: "失败后换源",
  disabled: "已关闭",
};

export const TRIGGER_REASON_LABELS: Record<string, string> = {
  initial: "首次起播",
  cdn_recovery: "播中续换",
  resumption: "续播恢复",
  restore: "队列恢复",
  manual_revert_original: "手动回源",
};

export const SKIP_REASON_LABELS: Record<string, string> = {
  listen_together_active: "一起听禁用换源",
  physical_cache_hit: "物理缓存命中",
  origin_success: "原源直接成功",
  network_disallowed: "仅允许离线缓存",
  policy_disabled: "策略未开启",
  local_mode: "本地模式",
};

export const OUTCOME_LABELS: Record<string, string> = {
  switched_success: "换源成功",
  origin_success: "原源成功",
  physical_cache_hit: "物理缓存命中",
  skipped_listen_together: "一起听跳过",
  no_available_source: "无可用源",
  terminal_error: "终端异常",
  cancelled: "已取消",
  timeout: "超时",
};

export const OUTCOME_COLORS: Record<string, string> = {
  switched_success: "success",
  origin_success: "processing",
  physical_cache_hit: "cyan",
  skipped_listen_together: "default",
  no_available_source: "error",
  terminal_error: "error",
  cancelled: "default",
  timeout: "warning",
};

export const STEP_STATUS_LABELS: Record<string, string> = {
  success: "命中",
  cache_hit_success: "缓存命中",
  quality_downgraded_accepted: "降档命中",
  no_match: "无匹配",
  negative_cache: "负缓存跳过",
  skipped_disabled: "源已禁用",
  skipped_unavailable: "不可用跳过",
  no_allowed_quality: "无可用音质",
  failed: "失败",
  timeout: "超时",
  error: "异常",
  attempted: "已尝试",
  not_triggered: "未触发",
};

export const STEP_STATUS_COLORS: Record<string, string> = {
  success: "success",
  cache_hit_success: "cyan",
  quality_downgraded_accepted: "success",
  no_match: "warning",
  negative_cache: "default",
  skipped_disabled: "default",
  skipped_unavailable: "default",
  no_allowed_quality: "warning",
  failed: "error",
  timeout: "warning",
  error: "error",
  attempted: "processing",
  not_triggered: "default",
};

export const STAGE_LABELS: Record<string, string> = {
  capability: "能力校验",
  match_cache: "匹配缓存",
  metadata: "元数据校正",
  artist_alias: "歌手别名补充",
  search: "搜索候选",
  match: "匹配打分",
  quality_select: "音质选择",
  resolve_url: "音频取链",
  total_budget: "总预算超时",
};

export const METADATA_SOURCE_LABELS: Record<string, string> = {
  KG_KRM: "KG KRM 详情",
  KG_SEARCH_EXACT_HASH: "KG 精确 Hash 搜索",
  KG_HASH_AUDIO: "KG Hash 音频信息",
  LOCAL: "本地基础信息",
};

export const METADATA_CACHE_STATUS_LABELS: Record<string, string> = {
  NOT_NEEDED: "无需校正",
  CACHE_HIT: "缓存命中",
  MISS_FETCHED: "实时拉取",
  FAILURE_CACHED: "失败节流命中",
  TIMEOUT: "拉取超时",
  ERROR: "拉取异常",
  IDENTITY_MISMATCH: "身份校验不匹配",
};

export const REJECT_REASON_LABELS: Record<string, string> = {
  empty_title: "歌名为空",
  strong_version_conflict: "版本冲突（DJ/Remix/伴奏/翻唱）",
  version_conflict: "版本冲突（DJ/Remix/伴奏/翻唱/Live/序号）",
  live_without_duration: "Live 版本缺少时长",
  duration_diff_exceeded: "时长偏差超限",
  short_title_mismatch: "短歌名未完全一致",
  empty_artist: "歌手为空",
  unknown_duration_strict_mismatch: "时长未知且未精确匹配",
  title_sim_below_min: "歌名相似度低于门槛",
  artist_sim_below_min: "歌手相似度低于门槛",
  artist_identity_conflict: "合作歌手身份冲突",
  unverified_title_variant: "未验证标题变体",
  metadata_identity_mismatch: "元数据身份校验不匹配",
  score_below_min: "综合分低于阈值",
  excluded_candidate: "已排除的失败候选",
};

export function labelOf(map: Record<string, string>, key: string | null | undefined, fallback = "—"): string {
  if (!key) return fallback;
  return map[key] ?? key;
}

export function sourceLabel(source: string | null | undefined): string {
  if (!source) return "—";
  const lower = source.toLowerCase();
  return SOURCE_NAMES[lower] ? `${SOURCE_NAMES[lower]} (${lower.toUpperCase()})` : source.toUpperCase();
}

export function formatTraceTime(value?: number | null): string {
  if (value == null || !Number.isFinite(value)) return "—";
  return new Intl.DateTimeFormat("zh-CN", {
    timeZone: "Asia/Shanghai",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hour12: false,
  }).format(new Date(value));
}

export function formatDurationSec(sec?: number | null): string {
  if (sec == null || !Number.isFinite(sec) || sec <= 0) return "—";
  const m = Math.floor(sec / 60);
  const s = Math.floor(sec % 60);
  return `${m}:${String(s).padStart(2, "0")}`;
}
