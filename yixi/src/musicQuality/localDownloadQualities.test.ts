import { describe, expect, it } from "vitest";
import { applyLocalDownloadedQualities, downloadedBadge, qualityIdentity } from "./localDownloadQualities";
import type { QualityAccessOption } from "./musicQualityPolicy";

function makeOption(key: string, label = key): QualityAccessOption {
  return {
    key,
    source: "wy",
    value: key,
    label,
    rank: 1,
    downloadable: true,
    enabled: true,
    loginRequired: true,
  };
}

describe("localDownloadQualities", () => {
  it("normalizes WY wy-br and wy-level keys to the same identity", () => {
    expect(qualityIdentity("wy-br:128000")).toBe("wy-level:standard");
    expect(qualityIdentity("wy-br:192000")).toBe("wy-level:higher");
    expect(qualityIdentity("wy-br:320000")).toBe("wy-level:exhigh");
    expect(qualityIdentity("wy-br:999000")).toBe("wy-level:lossless");
    expect(qualityIdentity("kg:flac")).toBe("kg:flac");
  });

  it("marks downloaded copies and cross-source completed requests separately while keeping other qualities enabled", () => {
    const origin = {
      downloadedQualityKeys: ["wy-br:999000"],
      completedRequestKeys: ["wy-level:lossless", "wy-level:exhigh"],
    };
    const result = applyLocalDownloadedQualities([
      makeOption("wy-level:standard", "标准"),
      makeOption("wy-level:exhigh", "极高"),
      makeOption("wy-level:lossless", "无损"),
    ], origin);

    expect(result[0]).toMatchObject({ key: "wy-level:standard", enabled: true });
    expect(result[0].badge).toBeUndefined();
    expect(result[1]).toMatchObject({ key: "wy-level:exhigh", enabled: false, loginRequired: false, badge: "已下载其他版本" });
    expect(result[2]).toMatchObject({ key: "wy-level:lossless", enabled: false, loginRequired: false, badge: "已下载" });
    expect(downloadedBadge("wy-br:320000", origin)).toBe("已下载其他版本");
  });

  it("leaves no enabled options when all available qualities are already downloaded", () => {
    const result = applyLocalDownloadedQualities([
      makeOption("kg:128", "标准"),
      makeOption("kg:320", "高品"),
    ], {
      downloadedQualityKeys: ["kg:128", "kg:320"],
      completedRequestKeys: ["kg:128", "kg:320"],
    });

    expect(result.every(opt => !opt.enabled && opt.badge === "已下载")).toBe(true);
  });
});
