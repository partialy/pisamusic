import { describe, expect, it } from "vitest";
import {
  getAllowedPlaybackOptions, getVisibleQualityOptions, isQualityKeyAllowed,
  normalizeQualityKeyForAccess,
} from "../../src/musicQuality/musicQualityPolicy";
import type { BootstrapConfigLike } from "../../src/musicQuality/musicSourceRuntime";

const policy = (nonVipQualityCount: number): BootstrapConfigLike => ({ playbackQuality: { nonVipQualityCount } });

describe("playback quality restrictions", () => {
  it("uses ordered first N tiers, including low quality", () => {
    for (const count of [1, 2, 3, 4]) {
      expect(getAllowedPlaybackOptions("migu", "account", policy(count)).map(option => option.key))
        .toEqual(["migu:low", "migu:standard", "migu:high", "migu:lossless"].slice(0, count));
    }
    expect(normalizeQualityKeyForAccess("migu", "migu:master", "guest", policy(4))).toBe("migu:low");
    expect(getAllowedPlaybackOptions("migu", "guest", policy(0))[0]?.key).toBe("migu:low");
  });
  it("canonicalizes non-member WY bitrate before applying the level limit", () => {
    expect(normalizeQualityKeyForAccess("wy", "wy-br:320000", "guest", policy(3))).toBe("wy-level:exhigh");
    expect(normalizeQualityKeyForAccess("wy", "wy-br:320000", "guest", policy(2))).toBe("wy-level:standard");
    expect(isQualityKeyAllowed("wy", "wy-br:320000", "guest", policy(4))).toBe(false);
    expect(normalizeQualityKeyForAccess("wy", "wy-br:320000", "vip", policy(1))).toBe("wy-br:320000");
  });
  it("labels restricted playback only and leaves download choices intact", () => {
    const restricted = getVisibleQualityOptions("kg", "account", policy(1)).find(option => option.key === "kg:flac");
    expect(restricted).toMatchObject({ enabled: false, badge: "仅下载", loginRequired: false, unlockRequired: false });
    expect(getVisibleQualityOptions("kg", "account", policy(1), true).every(option => option.enabled && !option.badge)).toBe(true);
    expect(normalizeQualityKeyForAccess("kg", "kg:flac", "guest", policy(1), true)).toBe("kg:flac");
    expect(isQualityKeyAllowed("kg", "kg:flac", "vip", policy(1))).toBe(true);
  });
  it("does not count SODA preview or restrict Apple preview and cloud", () => {
    expect(getAllowedPlaybackOptions("soda", "guest", policy(4)).map(option => option.key))
      .toEqual(["soda:standard", "soda:higher", "soda:high", "soda:spatial"]);
    expect(getAllowedPlaybackOptions("apple", "guest", policy(1)).map(option => option.key)).toEqual(["apple:preview"]);
    expect(isQualityKeyAllowed("cloud", "cloud:default", "guest", policy(1))).toBe(true);
  });
  it("uses the configured order, removes duplicates, and does not fall back to removed tiers", () => {
    const low = { key: "migu:low", value: "low", label: "低品质", rank: 0, downloadable: true };
    const high = { key: "migu:high", value: "high", label: "高品质", rank: 2, downloadable: true };
    const config: BootstrapConfigLike = { ...policy(1), musicSources: { qualities: { migu: [high, high, low] } } };
    expect(getAllowedPlaybackOptions("migu", "account", config).map(option => option.key)).toEqual(["migu:high"]);
    expect(getAllowedPlaybackOptions("migu", "account", { ...config, ...policy(2) }).map(option => option.key)).toEqual(["migu:high", "migu:low"]);
    expect(getAllowedPlaybackOptions("migu", "account", { ...config, musicSources: { qualities: { migu: [] } } })).toEqual([]);
  });
});
