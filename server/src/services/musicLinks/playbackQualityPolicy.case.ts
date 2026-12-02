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
  assert.equal(normalizePlaybackQuality(request, true, 1).request.value, "320000");
  assert.equal(normalizePlaybackQuality(request, true, 1).request.realIp, "116.25.146.177");
  assert.equal(normalizePlaybackQuality({ source: "migu", variant: "quality", id: "a", value: "master" }, false, 4).quality, "migu:low");
});

test("lowestQualityRouteEnabled routes all non-VIP non-cloud sources to lowest tier", () => {
  const policy = { nonVipQualityCount: 5, lowestQualityRouteEnabled: true, wyRealIp: "1.2.3.4" };
  const wyMaster: MusicLinkRequest = { source: "wy", variant: "level", id: "123", value: "jymaster" };
  const wyRes = normalizePlaybackQuality(wyMaster, false, policy);
  assert.equal(wyRes.quality, "wy-level:standard");
  assert.equal(wyRes.routedToLowest, true);
  assert.equal(wyRes.request.realIp, "1.2.3.4");

  const miguMaster: MusicLinkRequest = { source: "migu", variant: "quality", id: "a", value: "master" };
  const miguRes = normalizePlaybackQuality(miguMaster, false, policy);
  assert.equal(miguRes.quality, "migu:low");
  assert.equal(miguRes.routedToLowest, true);

  // VIP bypasses lowest route but still gets unified wyRealIp
  const vipRes = normalizePlaybackQuality(wyMaster, true, policy);
  assert.equal(vipRes.quality, "wy-level:jymaster");
  assert.equal(vipRes.routedToLowest, false);
  assert.equal(vipRes.request.realIp, "1.2.3.4");

  // Cloud is unaffected
  const cloudRes = normalizePlaybackQuality({ source: "cloud", variant: "quality", id: "u1", value: "" }, false, policy);
  assert.equal(cloudRes.quality, "cloud:default");
  assert.equal(cloudRes.routedToLowest, false);
});

test("nonVipQualityCount 5 unlocks non-VIP playback when lowest route is disabled", () => {
  const policy = { nonVipQualityCount: 5, lowestQualityRouteEnabled: false, wyRealIp: "" };
  const wyMaster: MusicLinkRequest = { source: "wy", variant: "level", id: "123", value: "jymaster", realIp: "116.25.146.177" };
  const res = normalizePlaybackQuality(wyMaster, false, policy);
  assert.equal(res.quality, "wy-level:jymaster");
  assert.equal(res.routedToLowest, false);
  assert.equal(res.request.realIp, undefined);

  // VIP omitting quality falls back to lowest tier (fixes kw empty quality error)
  const vipEmpty = normalizePlaybackQuality({ source: "kw", variant: "quality", id: "99", value: "" }, true, policy);
  assert.equal(vipEmpty.quality, "kw:standard");
  assert.equal(vipEmpty.request.value, "standard");
});

test("only valid unexpired VIP bypasses playback restriction", () => {
  assert.equal(isPlaybackVip(null, 100), false);
  assert.equal(isPlaybackVip({ vip: true, vipExpiresAt: 100 }, 100), false);
  assert.equal(isPlaybackVip({ vip: true, vipExpiresAt: 101 }, 100), true);
});
