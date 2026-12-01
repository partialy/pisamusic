import { configManager } from "./configManager";

export type PlaybackQualityPolicy = { nonVipQualityCount: number };

export function validNonVipQualityCount(value: unknown): value is number {
  return typeof value === "number" && Number.isInteger(value) && value >= 1 && value <= 4;
}

export function getPlaybackQualityPolicy(): PlaybackQualityPolicy {
  const value = configManager.get("songPlayback.nonVipQualityCount", 1);
  return { nonVipQualityCount: validNonVipQualityCount(value) ? value : 1 };
}
