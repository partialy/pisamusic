import { configManager } from "../config/configManager";
import {
  countPlaybackSourceTracesBefore,
  deleteAllPlaybackSourceTraces,
  deletePlaybackSourceTracesBatch,
  PlaybackSourceTraceValidationError,
} from "../db/playbackSourceTraceStore";
import { isMaintenanceMode, trackBusinessRequest } from "../operations/maintenance";

const DAY_MS = 86_400_000;
export const DEFAULT_PLAYBACK_TRACE_RETENTION_DAYS = 30;

let cleaning = false;
let timer: ReturnType<typeof setInterval> | undefined;

export class PlaybackSourceTraceBusyError extends Error {}

export type PlaybackSourceTraceCleanupResult = {
  mode: "before_days" | "all";
  days: number | null;
  cutoff: number | null;
  deleted: number;
  remaining: number;
  hasMore: boolean;
};

export async function cleanupPlaybackSourceTracesByCutoff(
  cutoffMs: number,
  days: number | null = null,
): Promise<PlaybackSourceTraceCleanupResult> {
  if (cleaning || isMaintenanceMode()) {
    throw new PlaybackSourceTraceBusyError("换源日志清理正在执行或处于维护模式");
  }
  cleaning = true;
  const release = trackBusinessRequest();
  let deleted = 0;
  try {
    const deadline = Date.now() + 8_000;
    for (let i = 0; i < 40 && Date.now() < deadline; i += 1) {
      const removed = await deletePlaybackSourceTracesBatch(cutoffMs, 500);
      deleted += removed;
      if (removed === 0) break;
      await new Promise((resolve) => setTimeout(resolve, 10));
    }
    const remaining = await countPlaybackSourceTracesBefore(cutoffMs);
    return {
      mode: "before_days",
      days,
      cutoff: cutoffMs,
      deleted,
      remaining,
      hasMore: remaining > 0,
    };
  } finally {
    cleaning = false;
    release();
  }
}

export async function executeAdminPlaybackSourceTraceCleanup(
  raw: Record<string, unknown>,
): Promise<PlaybackSourceTraceCleanupResult> {
  const mode = typeof raw.mode === "string" ? raw.mode.trim() : "before_days";
  if (mode === "all") {
    if (cleaning || isMaintenanceMode()) {
      throw new PlaybackSourceTraceBusyError("换源日志清理正在执行或处于维护模式");
    }
    cleaning = true;
    const release = trackBusinessRequest();
    try {
      const deleted = await deleteAllPlaybackSourceTraces();
      return {
        mode: "all",
        days: null,
        cutoff: null,
        deleted,
        remaining: 0,
        hasMore: false,
      };
    } finally {
      cleaning = false;
      release();
    }
  }
  if (mode !== "before_days") {
    throw new PlaybackSourceTraceValidationError("清理模式无效，仅支持 before_days 或 all");
  }
  const rawDays = raw.days === undefined || raw.days === "" ? DEFAULT_PLAYBACK_TRACE_RETENTION_DAYS : Number(raw.days);
  if (!Number.isInteger(rawDays) || rawDays < 1 || rawDays > 365) {
    throw new PlaybackSourceTraceValidationError("保留天数必须为 1~365 的整数");
  }
  const cutoffMs = Date.now() - rawDays * DAY_MS;
  return cleanupPlaybackSourceTracesByCutoff(cutoffMs, rawDays);
}

export function startPlaybackSourceTraceCleanup(): void {
  if (timer) return;
  const run = async () => {
    if (cleaning || isMaintenanceMode() || !configManager.isInitialized()) return;
    try {
      await cleanupPlaybackSourceTracesByCutoff(
        Date.now() - DEFAULT_PLAYBACK_TRACE_RETENTION_DAYS * DAY_MS,
        DEFAULT_PLAYBACK_TRACE_RETENTION_DAYS,
      );
    } catch {
      console.warn("[playback-source-trace] 自动清理失败");
    }
  };
  timer = setInterval(() => {
    void run();
  }, 3_600_000);
  timer.unref();
}

export function stopPlaybackSourceTraceCleanup(): void {
  if (timer) clearInterval(timer);
  timer = undefined;
}
