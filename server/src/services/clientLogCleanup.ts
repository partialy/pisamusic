import { CLIENT_LOG_CATEGORIES, getClientLoggingPolicy } from "../config/clientLoggingPolicy";
import { executeClientLogCleanup } from "../db/clientLogStore";

/**
 * 按各模块 `serverRetentionDays` 清理服务端过期客户端日志。
 */
export async function runClientLogRetentionCleanup(now = Date.now()): Promise<{ totalDeleted: number }> {
  const policy = getClientLoggingPolicy();
  let totalDeleted = 0;
  for (const category of CLIENT_LOG_CATEGORIES) {
    const retentionDays = policy.modules[category].serverRetentionDays;
    const cutoff = now - retentionDays * 86_400_000;
    const result = await executeClientLogCleanup({ category, olderThanMs: cutoff });
    totalDeleted += result.deletedCount;
  }
  return { totalDeleted };
}
