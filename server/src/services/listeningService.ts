import {
  addListeningTotal,
  insertFragmentIfAbsent,
  isPlaySessionCompatible,
  listTrackStats,
  mergeTrackInterval,
  mergeUserInterval,
  readLevelConfig,
  readListeningSummaryState,
  readUserFragmentsInRange,
  readUserIntervalsInRange,
  readUserTrackOverview,
  replaceLevelConfig,
  runListeningTransaction,
  upsertPlaySession,
  upsertTrackStat,
  type ListeningLevelConfig,
  type ListeningLevelRule,
  type ListeningSource,
  type ListeningTrackPage,
  type ListeningTrackStat,
  type StoredListeningFragment,
} from "../db/listeningStore";
import { listRecentBeijingDays } from "../utils/beijingTime";
import { normalizePagination } from "../utils/pagination";
import { normalizeListeningCover } from './listeningCover';

const SOURCES: readonly ListeningSource[] = ["kg", "wy", "kw", "cloud", "local"];
const PLATFORMS = ["android", "desktop"] as const;
const TERMINAL_REASONS = ["natural_end", "manual_next", "stop", "error", "app_exit"] as const;
const MAX_FRAGMENT_DURATION_MS = 16 * 60_000;
const MAX_FUTURE_MS = 5 * 60_000;
const ID_RE = /^[A-Za-z0-9][A-Za-z0-9._:-]*$/;

export type ListeningAuth = {
  userId: string;
  deviceId: string;
};

export type ListeningLevel = ListeningLevelRule;

export type ListeningSummary = {
  totalMs: number;
  totalMinutes: number;
  level: ListeningLevel;
};

export type ListeningTrackQuery = {
  source?: ListeningSource;
  sort?: "listenedMs" | "playCount" | "lastListenedAt";
  offset?: number;
  limit?: number;
};

export type ListeningIngestResult = {
  acceptedEventIds: string[];
  duplicateEventIds: string[];
  rejected: Array<{ eventId: string; reason: string }>;
  summary: ListeningSummary;
  serverTimeMs: number;
};

export class ListeningValidationError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "ListeningValidationError";
  }
}

type NormalizedBatch = {
  platform: "android" | "desktop";
  fragments: unknown[];
};

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function requireSafeInteger(value: unknown, name: string): number {
  if (typeof value !== "number" || !Number.isSafeInteger(value)) throw new ListeningValidationError(`${name} 必须是整数毫秒时间戳`);
  return value;
}

function optionalText(value: unknown, name: string, max: number): string {
  if (value == null) return "";
  if (typeof value !== "string") throw new ListeningValidationError(`${name} 必须是字符串`);
  const normalized = value.trim();
  if (normalized.length > max) throw new ListeningValidationError(`${name} 长度不能超过 ${max}`);
  return normalized;
}

function requiredId(value: unknown, name: string, max: number): string {
  if (typeof value !== "string") throw new ListeningValidationError(`${name} 必须是字符串`);
  const normalized = value.trim();
  if (!normalized || normalized.length > max || !ID_RE.test(normalized)) {
    throw new ListeningValidationError(`${name} 格式不正确`);
  }
  return normalized;
}

function requiredOpaqueText(value: unknown, name: string, max: number): string {
  if (typeof value !== "string") throw new ListeningValidationError(`${name} 必须是字符串`);
  const normalized = value.trim();
  if (!normalized || normalized.length > max) throw new ListeningValidationError(`${name} 格式不正确`);
  return normalized;
}

function normalizeBatch(input: unknown): NormalizedBatch {
  if (!isRecord(input)) throw new ListeningValidationError("请求体必须是对象");
  if (input.schemaVersion !== 1) throw new ListeningValidationError("仅支持 schemaVersion=1");
  if (typeof input.platform !== "string" || !PLATFORMS.includes(input.platform as "android" | "desktop")) {
    throw new ListeningValidationError("platform 必须是 android 或 desktop");
  }
  if (!Array.isArray(input.fragments) || input.fragments.length < 1 || input.fragments.length > 200) {
    throw new ListeningValidationError("fragments 数量必须在 1 到 200 之间");
  }
  return { platform: input.platform as "android" | "desktop", fragments: input.fragments };
}

function normalizeFragment(auth: ListeningAuth, platform: "android" | "desktop", raw: unknown, now: number): StoredListeningFragment {
  if (!isRecord(raw)) throw new ListeningValidationError("fragment 必须是对象");
  const eventId = requiredId(raw.eventId, "eventId", 128);
  const playSessionId = requiredId(raw.playSessionId, "playSessionId", 128);
  const sourceValue = typeof raw.source === "string" ? raw.source.trim().toLowerCase() : "";
  if (!SOURCES.includes(sourceValue as ListeningSource)) throw new ListeningValidationError("source 不受支持");
  const source = sourceValue as ListeningSource;
  const songId = requiredOpaqueText(raw.songId, "songId", 256);
  if (source === "local" && (/^(content:|file:)/i.test(songId) || songId.includes("/") || songId.includes("\\"))) {
    throw new ListeningValidationError("本地歌曲 ID 必须是不透明标识");
  }
  const startedAtMs = requireSafeInteger(raw.startedAtMs, "startedAtMs");
  const endedAtMs = requireSafeInteger(raw.endedAtMs, "endedAtMs");
  const activeDurationMs = requireSafeInteger(raw.activeDurationMs, "activeDurationMs");
  if (endedAtMs <= startedAtMs) throw new ListeningValidationError("endedAtMs 必须晚于 startedAtMs");
  if (activeDurationMs <= 0) throw new ListeningValidationError("activeDurationMs 必须大于 0");
  if (endedAtMs - startedAtMs > MAX_FRAGMENT_DURATION_MS) throw new ListeningValidationError("连续播放片段不能超过 16 分钟");
  if (Math.abs((endedAtMs - startedAtMs) - activeDurationMs) > 5_000) {
    throw new ListeningValidationError("activeDurationMs 与时间区间差异不能超过 5 秒");
  }
  if (startedAtMs > now + MAX_FUTURE_MS || endedAtMs > now + MAX_FUTURE_MS) {
    throw new ListeningValidationError("播放时间不能超过服务端当前时间 5 分钟");
  }
  const trackDurationMs = raw.trackDurationMs == null ? null : requireSafeInteger(raw.trackDurationMs, "trackDurationMs");
  if (trackDurationMs !== null && trackDurationMs <= 0) throw new ListeningValidationError("trackDurationMs 必须大于 0");
  const terminalReason = raw.terminalReason == null ? null : optionalText(raw.terminalReason, "terminalReason", 32);
  if (terminalReason !== null && !TERMINAL_REASONS.includes(terminalReason as typeof TERMINAL_REASONS[number])) {
    throw new ListeningValidationError("terminalReason 不受支持");
  }
  const fragment = {
    userId: auth.userId,
    deviceId: auth.deviceId,
    eventId,
    playSessionId,
    platform,
    source,
    songId,
    title: optionalText(raw.title, "title", 512),
    artist: optionalText(raw.artist, "artist", 512),
    album: optionalText(raw.album, "album", 512),
    trackDurationMs,
    startedAtMs,
    endedAtMs,
    activeDurationMs,
    terminalReason,
  } satisfies Omit<StoredListeningFragment, "payloadJson">;
  const coverUrl = normalizeListeningCover(source, raw.coverUrl);
  const payload = coverUrl ? { ...fragment, coverUrl } : fragment;
  return { ...payload, payloadJson: JSON.stringify(payload) };
}

function rejectedEventId(raw: unknown): string {
  return isRecord(raw) && typeof raw.eventId === "string" ? raw.eventId.trim().slice(0, 128) : "";
}

function normalizedEventId(raw: unknown): string | null {
  try {
    return isRecord(raw) ? requiredId(raw.eventId, "eventId", 128) : null;
  } catch {
    return null;
  }
}

export async function ingestListeningBatch(auth: ListeningAuth, input: unknown): Promise<ListeningIngestResult> {
  if (!auth.userId || !auth.deviceId) throw new ListeningValidationError("缺少账号或设备身份");
  const batch = normalizeBatch(input);
  const now = Date.now();
  const acceptedEventIds: string[] = [];
  const duplicateEventIds: string[] = [];
  const rejected: Array<{ eventId: string; reason: string }> = [];
  const grouped = new Map<string, unknown[]>();
  for (const raw of batch.fragments) {
    const eventId = normalizedEventId(raw);
    if (!eventId) {
      rejected.push({ eventId: rejectedEventId(raw), reason: "eventId 格式不正确" });
      continue;
    }
    const group = grouped.get(eventId) ?? [];
    group.push(raw);
    grouped.set(eventId, group);
  }
  const candidates: StoredListeningFragment[] = [];
  for (const [eventId, group] of grouped) {
    const normalized: StoredListeningFragment[] = [];
    let errorMessage: string | null = null;
    for (const raw of group) {
      try {
        normalized.push(normalizeFragment(auth, batch.platform, raw, now));
      } catch (error) {
        errorMessage = error instanceof Error ? error.message : "片段无效";
        break;
      }
    }
    if (errorMessage) {
      rejected.push({ eventId, reason: errorMessage });
      continue;
    }
    if (new Set(normalized.map((fragment) => fragment.payloadJson)).size > 1) {
      rejected.push({ eventId, reason: "同一批次 eventId 不能对应不同播放片段" });
      continue;
    }
    candidates.push(normalized[0]);
  }

  (await runListeningTransaction(async () => {
    for (const candidate of candidates) {
      if (!(await isPlaySessionCompatible(candidate))) {
        rejected.push({ eventId: candidate.eventId, reason: "同一播放会话不能关联不同歌曲" });
        continue;
      }
      const result = (await insertFragmentIfAbsent(candidate));
      if (result === "duplicate") {
        duplicateEventIds.push(candidate.eventId);
        continue;
      }
      if (result === "conflict") {
        rejected.push({ eventId: candidate.eventId, reason: "eventId 已用于不同播放片段" });
        continue;
      }
      const userCoverage = (await mergeUserInterval(candidate.userId, candidate.startedAtMs, candidate.endedAtMs));
      const trackCoverage = (await mergeTrackInterval(
        candidate.userId, candidate.source, candidate.songId,
        candidate.startedAtMs, candidate.endedAtMs,
      ));
      (await addListeningTotal(candidate.userId, userCoverage.creditedMs, now));
      const sessionCounts = (await upsertPlaySession(candidate));
      (await upsertTrackStat(candidate, trackCoverage.creditedMs, sessionCounts.playCountIncrement, sessionCounts.completedCountIncrement));
      acceptedEventIds.push(candidate.eventId);
    }
  }));

  return {
    acceptedEventIds,
    duplicateEventIds,
    rejected,
    summary: (await getListeningSummary(auth.userId)),
    serverTimeMs: now,
  };
}

export async function getListeningSummary(userId: string): Promise<ListeningSummary> {
  const { totalMs } = (await readListeningSummaryState(userId));
  const totalMinutes = Math.floor(totalMs / 60_000);
  const config = (await readLevelConfig());
  const level = config.rules.find((rule) => totalMinutes >= rule.minMinutes && (rule.maxMinutes === null || totalMinutes <= rule.maxMinutes));
  if (!level) throw new Error("听歌等级配置未覆盖当前累计分钟");
  return { totalMs, totalMinutes, level };
}

export async function getListeningTracks(userId: string, query: ListeningTrackQuery): Promise<ListeningTrackPage> {
  const source = query.source && SOURCES.includes(query.source) ? query.source : undefined;
  const sort = query.sort === "playCount" || query.sort === "lastListenedAt" ? query.sort : "listenedMs";
  const { offset, limit } = normalizePagination(query.offset, query.limit, { defaultLimit: 20, maxLimit: 100 });
  return (await listTrackStats(userId, { source, sort, offset, limit }));
}

export type ListeningTimeSlotKey = "morning" | "afternoon" | "evening" | "late_night";

export type ListeningInsights = {
  days: 7 | 30;
  summary: ListeningSummary;
  overview: {
    trackCount: number;
    totalPlays: number;
    totalCompleted: number;
    completionRate: number;
    topArtist: string | null;
    topTrack: ListeningTrackStat | null;
    periodTotalMs: number;
    dailyAvgMinutes: number;
  };
  dailyTrend: Array<{
    dayKey: string;
    listenedMs: number;
    minutes: number;
  }>;
  timeSlots: {
    peakHour: number | null;
    peakSlot: ListeningTimeSlotKey | null;
    slots: Array<{
      key: ListeningTimeSlotKey;
      listenedMs: number;
      minutes: number;
      ratio: number;
    }>;
  };
  platforms: {
    androidMs: number;
    desktopMs: number;
    androidRatio: number;
    desktopRatio: number;
  };
  sources: Array<{
    source: ListeningSource;
    listenedMs: number;
    ratio: number;
  }>;
};

const BEIJING_OFFSET_MS = 8 * 3600_000;
const DAY_MS = 86_400_000;
const INSIGHTS_HABIT_WINDOW_DAYS = 90;

function beijingDayStartMs(dayKey: string): number {
  const [y, m, d] = dayKey.split("-").map(Number);
  return Date.UTC(y, m - 1, d) - BEIJING_OFFSET_MS;
}

function classifyBeijingHourSlot(hour: number): ListeningTimeSlotKey {
  if (hour >= 5 && hour < 11) return "morning";
  if (hour >= 11 && hour < 17) return "afternoon";
  if (hour >= 17 && hour < 22) return "evening";
  return "late_night";
}

export async function getListeningInsights(
  userId: string,
  days: 7 | 30 = 7,
  nowMs: number = Date.now(),
): Promise<ListeningInsights> {
  const dayKeys = listRecentBeijingDays(days, nowMs);
  const windowStartMs = beijingDayStartMs(dayKeys[0]!);
  const windowEndMs = beijingDayStartMs(dayKeys[dayKeys.length - 1]!) + DAY_MS;
  const habitSinceMs = nowMs - INSIGHTS_HABIT_WINDOW_DAYS * DAY_MS;

  const [summary, overview, intervals, fragments] = await Promise.all([
    getListeningSummary(userId),
    readUserTrackOverview(userId),
    readUserIntervalsInRange(userId, windowStartMs, windowEndMs),
    readUserFragmentsInRange(userId, habitSinceMs),
  ]);

  // 1. 按北京时间自然日切分去重区间，构建近 7 / 30 天趋势
  const dayBuckets = new Array<number>(dayKeys.length).fill(0);
  for (const interval of intervals) {
    const start = Math.max(interval.startMs, windowStartMs);
    const end = Math.min(interval.endMs, windowEndMs);
    if (end <= start) continue;
    let cursor = start;
    while (cursor < end) {
      const idx = Math.floor((cursor - windowStartMs) / DAY_MS);
      if (idx < 0 || idx >= dayBuckets.length) break;
      const nextBoundary = windowStartMs + (idx + 1) * DAY_MS;
      const sliceEnd = Math.min(end, nextBoundary);
      dayBuckets[idx]! += sliceEnd - cursor;
      cursor = sliceEnd;
    }
  }
  const dailyTrend = dayKeys.map((dayKey, idx) => {
    const listenedMs = dayBuckets[idx] ?? 0;
    return {
      dayKey,
      listenedMs,
      minutes: Math.round(listenedMs / 60_000),
    };
  });
  const periodTotalMs = dailyTrend.reduce((sum, item) => sum + item.listenedMs, 0);
  const dailyAvgMinutes = Math.round(periodTotalMs / (days * 60_000));

  // 2. 时段偏好（4 档 + 峰值小时）与双端占比（Pisa Music手机端 / Pisa Music桌面端）
  const slotMs: Record<ListeningTimeSlotKey, number> = {
    morning: 0,
    afternoon: 0,
    evening: 0,
    late_night: 0,
  };
  const hourMs = new Array<number>(24).fill(0);
  let androidMs = 0;
  let desktopMs = 0;

  for (const frag of fragments) {
    const dur = Math.max(0, frag.activeDurationMs);
    if (dur <= 0) continue;
    if (frag.platform === "desktop") desktopMs += dur;
    else androidMs += dur;
    const midMs = Math.floor((frag.startMs + frag.endMs) / 2);
    const bjHour = new Date(midMs + BEIJING_OFFSET_MS).getUTCHours();
    hourMs[bjHour]! += dur;
    slotMs[classifyBeijingHourSlot(bjHour)] += dur;
  }

  const totalSlotMs = slotMs.morning + slotMs.afternoon + slotMs.evening + slotMs.late_night;
  const slotOrder: ListeningTimeSlotKey[] = ["morning", "afternoon", "evening", "late_night"];
  let peakSlot: ListeningTimeSlotKey | null = null;
  let maxSlotVal = 0;
  const slots = slotOrder.map((key) => {
    const ms = slotMs[key];
    if (ms > maxSlotVal) {
      maxSlotVal = ms;
      peakSlot = key;
    }
    return {
      key,
      listenedMs: ms,
      minutes: Math.round(ms / 60_000),
      ratio: totalSlotMs > 0 ? Number((ms / totalSlotMs).toFixed(4)) : 0,
    };
  });

  let peakHour: number | null = null;
  let maxHourVal = 0;
  for (let h = 0; h < 24; h += 1) {
    if (hourMs[h]! > maxHourVal) {
      maxHourVal = hourMs[h]!;
      peakHour = h;
    }
  }

  const platformTotalMs = androidMs + desktopMs;
  const androidRatio = platformTotalMs > 0 ? Number((androidMs / platformTotalMs).toFixed(4)) : 0;
  const desktopRatio = platformTotalMs > 0 ? Number((1 - androidRatio).toFixed(4)) : 0;

  // 3. 音源分布
  const totalSourceMs = overview.sources.reduce((sum, item) => sum + item.listenedMs, 0);
  const sources = overview.sources.map((item) => ({
    source: item.source,
    listenedMs: item.listenedMs,
    ratio: totalSourceMs > 0 ? Number((item.listenedMs / totalSourceMs).toFixed(4)) : 0,
  }));

  const completionRate = overview.totalPlays > 0
    ? Math.min(100, Math.round((overview.totalCompleted / overview.totalPlays) * 100))
    : 0;

  return {
    days,
    summary,
    overview: {
      trackCount: overview.trackCount,
      totalPlays: overview.totalPlays,
      totalCompleted: overview.totalCompleted,
      completionRate,
      topArtist: overview.topArtist,
      topTrack: overview.topTrack,
      periodTotalMs,
      dailyAvgMinutes,
    },
    dailyTrend,
    timeSlots: {
      peakHour,
      peakSlot,
      slots,
    },
    platforms: {
      androidMs,
      desktopMs,
      androidRatio,
      desktopRatio,
    },
    sources,
  };
}

export async function getListeningLevelConfig(): Promise<ListeningLevelConfig> {
  return (await readLevelConfig());
}

function normalizeLevelRules(input: unknown): { expectedVersion: number; rules: ListeningLevelRule[] } {
  if (!isRecord(input)) throw new ListeningValidationError("请求体必须是对象");
  if (typeof input.expectedVersion !== "number" || !Number.isSafeInteger(input.expectedVersion) || input.expectedVersion < 1) {
    throw new ListeningValidationError("expectedVersion 必须是正整数");
  }
  if (!Array.isArray(input.rules) || input.rules.length < 1 || input.rules.length > 100) {
    throw new ListeningValidationError("rules 数量必须在 1 到 100 之间");
  }
  const inputRules = input.rules;
  const rules: ListeningLevelRule[] = [];
  for (let index = 0; index < inputRules.length; index += 1) {
    const raw = inputRules[index];
    if (!isRecord(raw)) throw new ListeningValidationError("等级规则必须是对象");
    const level = raw.level;
    const minMinutes = raw.minMinutes;
    const maxMinutes = raw.maxMinutes;
    if (typeof level !== "number" || !Number.isSafeInteger(level) || level !== index + 1) throw new ListeningValidationError("等级必须从 1 开始连续编号");
    if (typeof minMinutes !== "number" || !Number.isSafeInteger(minMinutes) || minMinutes < 0) throw new ListeningValidationError("等级起始分钟必须是非负整数");
    if (maxMinutes !== null && (typeof maxMinutes !== "number" || !Number.isSafeInteger(maxMinutes) || maxMinutes < minMinutes)) {
      throw new ListeningValidationError("等级结束分钟必须是不小于起始分钟的整数或 null");
    }
    if (index === 0 && minMinutes !== 0) throw new ListeningValidationError("第一等级必须从 0 分钟开始");
    if (index > 0) {
      const previous = rules[index - 1];
      if (previous.maxMinutes === null || minMinutes !== previous.maxMinutes + 1) {
        throw new ListeningValidationError("等级区间必须连续且不能重叠");
      }
    }
    if (maxMinutes === null && index !== inputRules.length - 1) throw new ListeningValidationError("只有最后一级允许无上限");
    rules.push({ level, minMinutes, maxMinutes });
  }
  if (rules[rules.length - 1].maxMinutes !== null) throw new ListeningValidationError("最后一级必须设置为无上限");
  return { expectedVersion: input.expectedVersion, rules };
}

export async function saveListeningLevelConfig(input: unknown): Promise<ListeningLevelConfig> {
  const normalized = normalizeLevelRules(input);
  return (await replaceLevelConfig(normalized.expectedVersion, normalized.rules));
}
