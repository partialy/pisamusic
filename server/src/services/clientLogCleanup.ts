import { configManager } from "../config/configManager";
import { CLIENT_LOG_CATEGORIES, getClientLoggingPolicy } from "../config/clientLoggingPolicy";
import { executeClientLogCleanup } from "../db/clientLogStore";
import { isMaintenanceMode, trackBusinessRequest } from "../operations/maintenance";

let cleaning = false;
let timer: ReturnType<typeof setInterval> | undefined;

/**
 * 按各模块 `serverRetentionDays` 清理服务端过期客户端日志。
 */
export async function runClientLogRetentionCleanup(now = Date.now()): Promise<{ totalDeleted: number }> {
  if (cleaning || isMaintenanceMode()) {
    return { totalDeleted: 0 };
  }
  cleaning = true;
  const release = trackBusinessRequest();
  try {
    const policy = getClientLoggingPolicy();
    let totalDeleted = 0;
    for (const category of CLIENT_LOG_CATEGORIES) {
      const retentionDays = policy.modules[category].serverRetentionDays;
      const cutoff = now - retentionDays * 86_400_000;
      const result = await executeClientLogCleanup({ category, olderThanMs: cutoff });
      totalDeleted += result.deletedCount;
    }
    return { totalDeleted };
  } finally {
    cleaning = false;
    release();
  }
}

export function startClientLogCleanup(): void {
  if (timer) return;
  const run = async () => {
    if (cleaning || isMaintenanceMode() || !configManager.isInitialized()) return;
    try {
      await runClientLogRetentionCleanup();
    } catch {
      console.warn("[client-logs] 自动保留期清理失败");
    }
  };
  timer = setInterval(() => {
    void run();
  }, 6 * 3_600_000);
  timer.unref();
}

export function stopClientLogCleanup(): void {
  if (timer) clearInterval(timer);
  timer = undefined;
}
