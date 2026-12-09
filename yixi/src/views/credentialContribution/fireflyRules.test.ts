import { describe, expect, it } from "vitest";
import {
  formatRankGapText,
  formatRankLevelLabel,
  formatRankRewardDisplay,
  formatSessionCountdown,
  isValidQrDataUrl,
  resolveVisibleFireflyTabs,
  validateConsentBeforeStart,
} from "./fireflyRules";

describe("firefly consent & rules validation", () => {
  it("allows starting when consentVersion matches even if rulesText changed", () => {
    const result = validateConsentBeforeStart("v2-hash-abc", {
      consentVersion: "v2-hash-abc",
      consentText: "授权说明原文",
      rulesText: "更新后的活动规则正文",
    });
    expect(result).toEqual({ ok: true, consentVersion: "v2-hash-abc" });
  });

  it("revokes consent when latest consentVersion changed", () => {
    const result = validateConsentBeforeStart("v1-old", {
      consentVersion: "v2-new",
      consentText: "新的授权说明",
      rulesText: "活动规则",
    });
    expect(result).toEqual({
      ok: false,
      reason: "version_changed",
      latestVersion: "v2-new",
    });
  });

  it("rejects empty or missing consentVersion", () => {
    expect(validateConsentBeforeStart("", { consentVersion: "v2", consentText: "x" })).toEqual({
      ok: false,
      reason: "missing_version",
      latestVersion: "v2",
    });
    expect(validateConsentBeforeStart("v2", { consentVersion: "  ", consentText: "x" })).toEqual({
      ok: false,
      reason: "missing_version",
      latestVersion: "",
    });
  });
});

describe("firefly leaderboard degradation & masked display", () => {
  it("hides leaderboard tab and defaults to mine when disabled or old server 404", () => {
    expect(
      resolveVisibleFireflyTabs(
        { list: [], limit: 10, updatedAt: 1, enabled: false, revision: 1, rankGap: null },
        false,
      ),
    ).toEqual({ showLeaderboard: false, defaultTab: "mine" });

    expect(resolveVisibleFireflyTabs(null, true)).toEqual({
      showLeaderboard: false,
      defaultTab: "mine",
    });

    expect(
      resolveVisibleFireflyTabs(
        { list: [], limit: 10, updatedAt: 1, enabled: true, revision: 1, rankGap: null },
        false,
      ),
    ).toEqual({ showLeaderboard: true, defaultTab: "leaderboard" });
  });

  it("renders server rewardDisplay and rankGap strictly without inferring masked values", () => {
    expect(
      formatRankRewardDisplay({ rewardDisplay: "****", totalDownloadsEarned: null }),
    ).toBe("****");
    expect(
      formatRankRewardDisplay({ rewardDisplay: "1280", totalDownloadsEarned: 1280 }),
    ).toBe("1,280");
    expect(formatRankGapText(null, 10)).toBeNull();
    expect(formatRankGapText(0, 10)).toBeNull();
    expect(formatRankGapText(-5, 10)).toBeNull();
    expect(formatRankGapText(15, 20)).toBe("距第 20 名还差 15 次");
  });

  it("hides level badge for historical inactive contributors", () => {
    expect(
      formatRankLevelLabel({ isContributor: false, level: 5, levelName: "烈焰" }),
    ).toBe("");
    expect(
      formatRankLevelLabel({ isContributor: true, level: 5, levelName: "烈焰" }),
    ).toBe("烈焰 Lv.5");
  });

  it("formats countdown and validates QR data URL safely", () => {
    expect(formatSessionCountdown(1000 + 65_000, 1000)).toEqual({
      remainingMs: 65_000,
      expired: false,
      text: "01:05",
    });
    expect(formatSessionCountdown(1000, 2000).expired).toBe(true);
    expect(isValidQrDataUrl("data:image/png;base64,iVBORw0KGgo=")).toBe(true);
    expect(isValidQrDataUrl("data:image/svg+xml;base64,PHN2Zz4=")).toBe(false);
    expect(isValidQrDataUrl("https://evil.example/qr.png")).toBe(false);
  });
});
