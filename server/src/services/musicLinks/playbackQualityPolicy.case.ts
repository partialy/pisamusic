import { test } from "node:test";
import assert from "node:assert/strict";
import { allowedPlaybackTiers, isPlaybackVip, normalizePlaybackQuality } from "./playbackQualityPolicy";
import { MUSIC_QUALITY_CATALOG } from "../../config/musicQualityCatalog";
import type { MusicLinkRequest } from "./types";

test("non-member uses first N configured distinct full-song tiers", () => {
  const catalog = MUSIC_QUALITY_CATALOG.migu;
  assert.deepEqual(allowedPlaybackTiers("migu", catalog, 1).map(t => t.value), ["low"]);
  assert.deepEqual(allowedPlaybackTiers("migu", [catalog[0], ...catalog], 4).map(t => t.value), ["low", "standard", "high", "lossless"]);
  assert.equal(allowedPlaybackTiers("soda", MUSIC_QUALITY_CATALOG.soda, 10).some(t => t.value === "preview"), false);
  assert.equal(allowedPlaybackTiers("apple", MUSIC_QUALITY_CATALOG.apple, 1)[0]?.value, "preview");
});

test("normalize WY br to level and fallback to first tier", () => {
  const request: MusicLinkRequest = { source: "wy", variant: "br", id: "123", value: "320000" };
  assert.equal(normalizePlaybackQuality(request, false, 1).quality, "wy-level:standard");
  assert.equal(normalizePlaybackQuality(request, false, 3).quality, "wy-level:exhigh");
  assert.equal(normalizePlaybackQuality(request, false, 3).request.variant, "level");
  assert.equal(normalizePlaybackQuality(request, true, 1).request, request);
  assert.equal(normalizePlaybackQuality({ source: "migu", variant: "quality", id: "a", value: "master" }, false, 4).quality, "migu:low");
});

test("only valid unexpired VIP bypasses playback restriction", () => {
  assert.equal(isPlaybackVip(null, 100), false);
  assert.equal(isPlaybackVip({ vip: true, vipExpiresAt: 100 }, 100), false);
  assert.equal(isPlaybackVip({ vip: true, vipExpiresAt: 101 }, 100), true);
});
