export const RELEASE_PLATFORMS = ["android", "desktop", "ios", "mac"] as const;
export type ReleasePlatform = (typeof RELEASE_PLATFORMS)[number];

export const RELEASE_PLATFORM_LABELS: Record<ReleasePlatform, string> = {
  android: "Android",
  desktop: "Windows",
  ios: "iOS",
  mac: "Mac",
};

export function isReleasePlatform(value: unknown): value is ReleasePlatform {
  return RELEASE_PLATFORMS.some((platform) => platform === value);
}
