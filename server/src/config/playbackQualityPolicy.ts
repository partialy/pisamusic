import { configManager } from "./configManager";

export const DEFAULT_WY_REAL_IP = "116.25.146.177";
export const MAX_NON_VIP_QUALITY_COUNT = 5;

export type PlaybackQualityPolicy = {
  nonVipQualityCount: number;
  lowestQualityRouteEnabled: boolean;
  wyRealIp: string;
};

const IPV4_SEGMENT = "(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)";
const IPV4_REGEX = new RegExp(`^${IPV4_SEGMENT}(?:\\.${IPV4_SEGMENT}){3}$`);

export function validNonVipQualityCount(value: unknown): value is number {
  return typeof value === "number" && Number.isInteger(value) && value >= 1 && value <= MAX_NON_VIP_QUALITY_COUNT;
}

export function validWyRealIp(value: unknown): value is string {
  if (typeof value !== "string") return false;
  const trimmed = value.trim();
  return trimmed === "" || IPV4_REGEX.test(trimmed);
}

export function getPlaybackQualityPolicy(): PlaybackQualityPolicy {
  const count = configManager.get("songPlayback.nonVipQualityCount", 1);
  const routeEnabled = configManager.get("songPlayback.lowestQualityRouteEnabled", false);
  const rawRealIp = configManager.get("songPlayback.wyRealIp", DEFAULT_WY_REAL_IP);
  return {
    nonVipQualityCount: validNonVipQualityCount(count) ? count : 1,
    lowestQualityRouteEnabled: typeof routeEnabled === "boolean" ? routeEnabled : false,
    wyRealIp: validWyRealIp(rawRealIp) ? rawRealIp.trim() : DEFAULT_WY_REAL_IP,
  };
}
