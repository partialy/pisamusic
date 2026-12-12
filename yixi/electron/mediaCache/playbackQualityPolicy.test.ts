import { describe, expect, it } from "vitest";
import {
  getAllowedPlaybackOptions, getVisibleQualityOptions, isQualityKeyAllowed,
  normalizeQualityKeyForAccess,
} from "../../src/musicQuality/musicQualityPolicy";
import type { BootstrapConfigLike } from "../../src/musicQuality/musicSourceRuntime";

const policy = (nonVipQualityCount: number): BootstrapConfigLike => ({ playbackQuality: { nonVipQualityCount } });

describe("playback routing independent of membership quality count", () => {
  it("legacy counts never remove available tiers", () => {
    const catalog = getAllowedPlaybackOptions("migu", "vip", policy(1)).map(option => option.key);
    for (const count of [1, 2, 3, 4, 5]) {
      expect(getAllowedPlaybackOptions("migu", "account", policy(count)).map(option => option.key)).toEqual(catalog);
    }
    expect(normalizeQualityKeyForAccess("migu", "migu:master", "guest", policy(1))).toBe("migu:master");
  });
  it("keeps explicit WY bitrate when routing is off", () => {
    expect(normalizeQualityKeyForAccess("wy", "wy-br:320000", "guest", policy(1))).toBe("wy-br:320000");
    expect(isQualityKeyAllowed("wy", "wy-br:320000", "guest", policy(1))).toBe(true);
  });
  it("unlocks all visible qualities but preserves lowest route and VIP exception", () => {
    const routed: BootstrapConfigLike = { playbackQuality: { nonVipQualityCount: 1, lowestQualityRouteEnabled: true } };
    expect(getVisibleQualityOptions("kg", "account", routed).every(option => option.enabled && !option.badge)).toBe(true);
    expect(normalizeQualityKeyForAccess("kg", "kg:flac", "guest", routed)).toBe("kg:128");
    expect(normalizeQualityKeyForAccess("kg", "kg:flac", "vip", routed)).toBe("kg:flac");
    expect(normalizeQualityKeyForAccess("kg", "kg:flac", "guest", routed, true)).toBe("kg:flac");
  });
  it("does not change preview and cloud rules", () => {
    expect(getAllowedPlaybackOptions("soda", "guest", policy(1)).some(option => option.quality === "preview")).toBe(false);
    expect(getAllowedPlaybackOptions("apple", "guest", policy(1)).map(option => option.key)).toEqual(["apple:preview"]);
    expect(isQualityKeyAllowed("cloud", "cloud:default", "guest", policy(1))).toBe(true);
  });
  it("uses configured tiers, removes duplicates, and respects empty catalogs", () => {
    const low = { key: "migu:low", value: "low", label: "低品质", rank: 0, downloadable: true };
    const high = { key: "migu:high", value: "high", label: "高品质", rank: 2, downloadable: true };
    const config: BootstrapConfigLike = { ...policy(1), musicSources: { qualities: { migu: [high, high, low] } } };
    expect(getAllowedPlaybackOptions("migu", "account", config).map(option => option.key)).toEqual(["migu:high", "migu:low"]);
    expect(getAllowedPlaybackOptions("migu", "account", { ...config, musicSources: { qualities: { migu: [] } } })).toEqual([]);
  });
});

import { indexAvailableQualities } from "../../src/musicQuality/songDownloadQualities";
it("download quality availability ignores VIP rights, excludes absent and unknown, and supports old WY bitrate keys", () => {
  const options = indexAvailableQualities("wy", [
    { quality: "standard", exists: true, size: 1234, needVip: true },
    { quality: "lossless", exists: false },
    { quality: "hires", exists: null },
  ]);
  expect([...options.keys()]).toEqual(["wy-level:standard", "wy-br:128000"]);
});
