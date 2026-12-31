import { describe, expect, it } from "vitest";
import { canMusicSource, PERMISSION_DENIED_MESSAGE, type BootstrapConfigLike } from "./musicSourceRuntime";
import { formatQuotaExceededLines } from "../utils/downloadQuotaFormat";
import type { SongDownloadQuotaSnapshot } from "../types/download";

function sampleBootstrap(overrides: Partial<BootstrapConfigLike> = {}): BootstrapConfigLike {
  return {
    musicSources: {
      sources: {
        kg: { enabled: true, trial: false, capabilities: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share"] },
        cloud: { enabled: true, trial: false, capabilities: ["play", "download", "lyrics", "favorite", "playlist"] },
      },
    },
    userPermissions: {
      playEnabled: true,
      downloadEnabled: true,
      modules: { cloud_music: true, kl_auto: false },
    },
    ...overrides,
  };
}

describe("Yixi 权限模型与配额突破展示", () => {
  it("playEnabled=false 时阻断在线音源播放，不影响本地歌曲播放", () => {
    const denied = sampleBootstrap({
      userPermissions: { playEnabled: false, downloadEnabled: true },
    });
    expect(canMusicSource("kg", "play", denied)).toBe(false);
    expect(canMusicSource("cloud", "play", denied)).toBe(false);
    expect(canMusicSource("local", "play", denied)).toBe(true);
    expect(canMusicSource("kg", "download", denied)).toBe(true);
  });

  it("downloadEnabled=false 时阻断在线与云盘下载，且统一提示文案正确", () => {
    const denied = sampleBootstrap({
      userPermissions: { playEnabled: true, downloadEnabled: false },
    });
    expect(canMusicSource("kg", "download", denied)).toBe(false);
    expect(canMusicSource("cloud", "download", denied)).toBe(false);
    expect(canMusicSource("kg", "play", denied)).toBe(true);
    expect(PERMISSION_DENIED_MESSAGE).toBe("该功能暂未开放");
  });

  it("VIP 突破单日硬上限与设备周期配额时隐藏对应上限提示行", () => {
    const baseQuota: SongDownloadQuotaSnapshot = {
      subjectType: "user",
      subjectKey: "u1",
      overrideEnabled: false,
      extraRemaining: 0,
      dailyHardLimit: { limit: 100, used: 100, remaining: 0 },
      deviceQuota: {
        daily: { limit: 10, used: 10, remaining: 0 },
        weekly: { limit: null, used: 10, remaining: null },
        monthly: { limit: null, used: 10, remaining: null },
        total: { limit: null, used: 10, remaining: null },
        dailyHardLimit: { limit: 100, used: 100, remaining: 0 },
      },
      daily: { limit: 10, used: 5, remaining: 5 },
      weekly: { limit: null, used: 5, remaining: null },
      monthly: { limit: null, used: 5, remaining: null },
      total: { limit: null, used: 5, remaining: null },
    };

    const normalLines = formatQuotaExceededLines(baseQuota);
    expect(normalLines.some((l) => l.includes("单日下载剩余"))).toBe(true);
    expect(normalLines.some((l) => l.includes("设备常规剩余"))).toBe(true);
    expect(normalLines.some((l) => l.includes("设备单日最大下载量剩余"))).toBe(true);

    const bypassedLines = formatQuotaExceededLines({
      ...baseQuota,
      dailyHardLimitBypassed: true,
      deviceQuotaBypassed: true,
    });
    expect(bypassedLines.some((l) => l.includes("单日下载剩余"))).toBe(false);
    expect(bypassedLines.some((l) => l.includes("设备常规剩余"))).toBe(false);
    expect(bypassedLines.some((l) => l.includes("设备单日最大下载量剩余"))).toBe(false);
    expect(bypassedLines.some((l) => l.includes("5 / 10（次/天"))).toBe(true);
  });
});
