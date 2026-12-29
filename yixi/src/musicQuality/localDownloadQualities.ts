import type { LocalSongOrigin } from "../types/localSongOrigin";
import type { QualityAccessOption } from "./musicQualityPolicy";

export function qualityIdentity(key: string): string {
  switch (key) {
    case "wy-br:128000": return "wy-level:standard";
    case "wy-br:192000": return "wy-level:higher";
    case "wy-br:320000": return "wy-level:exhigh";
    case "wy-br:999000": return "wy-level:lossless";
    default: return key;
  }
}

export function downloadedBadge(
  key: string,
  origin: Pick<LocalSongOrigin, "downloadedQualityKeys" | "completedRequestKeys">,
): QualityAccessOption["badge"] {
  const identity = qualityIdentity(key);
  if (origin.downloadedQualityKeys.some(item => qualityIdentity(item) === identity)) return "已下载";
  if (origin.completedRequestKeys.some(item => qualityIdentity(item) === identity)) return "已下载其他版本";
  return undefined;
}

/** 根据本机已完成副本标注并禁用已下载音质，其余可用音质仍可单独下载。 */
export function applyLocalDownloadedQualities(
  options: QualityAccessOption[],
  origin: Pick<LocalSongOrigin, "downloadedQualityKeys" | "completedRequestKeys">,
): QualityAccessOption[] {
  return options.map(option => {
    const badge = downloadedBadge(option.key, origin);
    return badge ? { ...option, badge, enabled: false, loginRequired: false } : option;
  });
}
