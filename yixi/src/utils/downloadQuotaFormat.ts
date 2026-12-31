import type { SongDownloadQuotaSnapshot } from "@/types/download";

export function formatQuotaExceededLines(quota: SongDownloadQuotaSnapshot): string[] {
  const lines: string[] = [];
  if (!quota.dailyHardLimitBypassed && quota.dailyHardLimit?.limit != null) {
    lines.push(`单日下载剩余：${quota.dailyHardLimit.remaining ?? 0} / ${quota.dailyHardLimit.limit} 首（北京时间0点刷新）`);
  }
  if (quota.daily.limit !== null) {
    lines.push(`${quota.daily.remaining ?? 0} / ${quota.daily.limit}（次/天，0点刷新）`);
  }
  if (quota.weekly.limit !== null) {
    lines.push(`${quota.weekly.remaining ?? 0} / ${quota.weekly.limit}（次/周，周一0点刷新）`);
  }
  if (quota.monthly.limit !== null) {
    lines.push(`${quota.monthly.remaining ?? 0} / ${quota.monthly.limit}（次/月，1号0点刷新）`);
  }
  if (quota.total.limit !== null) {
    lines.push(`${quota.total.remaining ?? 0} / ${quota.total.limit}（总数）`);
  }
  if (quota.deviceQuota) {
    if (!quota.deviceQuotaBypassed) {
      for (const [key, label] of [["daily","天"],["weekly","周"],["monthly","月"],["total","总计"]] as const) {
        const d = quota.deviceQuota[key];
        if (d.limit !== null) lines.push(`设备常规剩余：${d.remaining ?? 0} / ${d.limit}（${label}）`);
      }
    }
    const hard=quota.deviceQuota.dailyHardLimit;
    if(!quota.dailyHardLimitBypassed && hard?.limit!=null) lines.push(`设备单日最大下载量剩余：${hard.remaining ?? 0} / ${hard.limit} 首`);
  }
  if ((quota.extraRemaining ?? 0) > 0) {
    lines.push(`额外可用次数：${quota.extraRemaining} 次（常规配额不足时自动抵扣）`);
  }
  return lines;
}
