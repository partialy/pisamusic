import { beforeEach, describe, expect, it, vi } from "vitest";
import { onlineSongKey, readLocalSourceKey, readLocalSourceTag } from "./localSourceTag";

const mocks = vi.hoisted(() => ({
  localMode: false,
  isCurrentLib: true,
  localTrack: null as Record<string, unknown> | null,
  completedRecords: [] as Array<{
    source: string;
    songId: string;
    identity?: string;
    size?: number;
    qualityKey: string;
    actualSource?: string;
    actualQualityKey?: string;
    track: Record<string, unknown>;
  }>,
  filesByPath: new Map<string, { canonicalPath: string; identity: string; keys: string[]; size: number; version: string }>(),
  metadataByPath: new Map<string, { format: { codec?: string }; native: Record<string, { id: string; value: unknown }[]> }>(),
  formatByPath: new Map<string, string | null>(),
}));

vi.mock("music-metadata", () => ({
  parseFile: async (filePath: string) => {
    const value = mocks.metadataByPath.get(filePath);
    if (!value) throw new Error("no metadata");
    return value;
  },
}));

vi.mock("../download/audioContainerSniffer", () => ({
  sniffAudioFile: async (filePath: string) => mocks.formatByPath.get(filePath) ?? null,
}));

vi.mock("../system/systemClient", () => ({
  getStartupServiceState: () => ({ localMode: mocks.localMode }),
}));

vi.mock("../account/accountLibraryContext", () => ({
  captureAccountLibrary: () => ({ repo: {} }),
  isCurrentLibrary: () => mocks.isCurrentLib,
}));

vi.mock("./localTrackAccess", () => ({
  resolveLocalTrack: () => mocks.localTrack ?? { source: "local", id: "missing", playable: false },
}));

vi.mock("./localPlaybackFile", () => ({
  localFileKey: (file: { identity: string; keys: string[] }) =>
    file.identity.endsWith(":0") ? file.keys[0] : `inode:${file.identity}`,
  readPlaybackFile: async (filePath: string, expected?: { identity?: string; size?: number }) => {
    const file = mocks.filesByPath.get(filePath);
    if (!file) return undefined;
    if (expected?.identity && expected.identity !== file.identity) return undefined;
    if (expected?.size && expected.size !== file.size) return undefined;
    return file;
  },
  readPlaybackFileVersion: async (file: { canonicalPath: string }) =>
    mocks.filesByPath.get(file.canonicalPath)?.version,
}));

vi.mock("../database", () => ({
  getAppDatabase: () => ({
    listCompletedDownloadTracks: (origin?: { source: string; songId: string }) => {
      if (!origin) return mocks.completedRecords;
      const ignoreCase = origin.source === "kg" || origin.source === "kg-lite";
      return mocks.completedRecords.filter(record => {
        const src = record.source.toLowerCase();
        const srcMatch = src === origin.source || (origin.source === "kg-lite" && src === "kgl");
        if (!srcMatch) return false;
        return ignoreCase
          ? record.songId.toLowerCase() === origin.songId.toLowerCase()
          : record.songId === origin.songId;
      });
    },
  }),
}));

import { resolveLocalSongOrigin } from "./localSongOrigin";

const KG_HASH_UPPER = "0123456789ABCDEF0123456789ABCDEF";
const KG_HASH_LOWER = KG_HASH_UPPER.toLowerCase();
const CLOUD_UUID = "123e4567-e89b-12d3-a456-426614174000";

describe("localSourceTag", () => {
  it("normalizes valid online song keys including kgl and KG hash casing", () => {
    expect(onlineSongKey("kg", KG_HASH_UPPER)).toBe(`kg:${KG_HASH_LOWER}`);
    expect(onlineSongKey("kgl", KG_HASH_UPPER)).toBe(`kg-lite:${KG_HASH_LOWER}`);
    expect(onlineSongKey("wy", "123456")).toBe("wy:123456");
    expect(onlineSongKey("qq", "001ABC23xyz")).toBe("qq:001ABC23xyz");
    expect(onlineSongKey("cloud", CLOUD_UUID)).toBe(`cloud:${CLOUD_UUID}`);
  });

  it("rejects local, private cloud, malformed, and control-char IDs", () => {
    expect(onlineSongKey("local", "/music/a.mp3")).toBeUndefined();
    expect(onlineSongKey("wy", "pc:wy:123")).toBeUndefined();
    expect(onlineSongKey("kg", "not-a-hash")).toBeUndefined();
    expect(onlineSongKey("wy", "0")).toBeUndefined();
    expect(onlineSongKey("wy", "abc")).toBeUndefined();
    expect(onlineSongKey("cloud", "not-a-uuid")).toBeUndefined();
    expect(onlineSongKey("kw", "123\n456")).toBeUndefined();
  });

  it("returns present/absent/invalid three-state pm-info results", () => {
    expect(readLocalSourceTag({})).toEqual({ state: "absent" });
    expect(readLocalSourceTag({
      "ID3v2.3": [{ id: "TXXX:pm-info", value: `kg:${KG_HASH_UPPER}` }],
    })).toEqual({
      state: "present",
      key: `kg:${KG_HASH_LOWER}`,
      source: "kg",
      id: KG_HASH_LOWER,
    });
    expect(readLocalSourceTag({
      vorbis: [{ id: "pm-info", value: `kgl:${KG_HASH_UPPER}` }],
    })).toEqual({
      state: "present",
      key: `kg-lite:${KG_HASH_LOWER}`,
      source: "kg-lite",
      id: KG_HASH_LOWER,
    });
    expect(readLocalSourceTag({
      iTunes: [{ id: "----:cn.partialy.pm:pm-info", value: "wy:98765" }],
    })).toEqual({
      state: "present",
      key: "wy:98765",
      source: "wy",
      id: "98765",
    });

    // 非法标签与多标签冲突均判 invalid
    expect(readLocalSourceTag({ vorbis: [{ id: "pm-info", value: "bad-value" }] })).toEqual({ state: "invalid" });
    expect(readLocalSourceTag({ vorbis: [{ id: "pm-info", value: "kg:short" }] })).toEqual({ state: "invalid" });
    expect(readLocalSourceTag({
      "ID3v2.3": [
        { id: "TXXX:pm-info", value: "wy:111" },
        { id: "TXXX:pm-info", value: "wy:222" },
      ],
    })).toEqual({ state: "invalid" });
    expect(readLocalSourceKey({ vorbis: [{ id: "pm-info", value: "wy:111" }] })).toBe("wy:111");
    expect(readLocalSourceKey({ vorbis: [{ id: "pm-info", value: "bad" }] })).toBeUndefined();
  });
});

describe("resolveLocalSongOrigin", () => {
  const localPath = "/music/song.flac";
  const altPath = "/music/song-320.mp3";
  const missingPath = "/music/deleted.mp3";

  beforeEach(() => {
    mocks.localMode = false;
    mocks.isCurrentLib = true;
    mocks.filesByPath.clear();
    mocks.metadataByPath.clear();
    mocks.formatByPath.clear();
    mocks.completedRecords = [];

    mocks.localTrack = {
      source: "local",
      id: localPath,
      filePath: localPath,
      name: "本地歌名",
      singer: "本地歌手",
      album: "本地专辑",
      durationMs: 180000,
      playable: true,
    };
    mocks.filesByPath.set(localPath, {
      canonicalPath: localPath,
      identity: "1:100",
      keys: [localPath],
      size: 1000,
      version: "v1",
    });
    mocks.filesByPath.set(altPath, {
      canonicalPath: altPath,
      identity: "1:101",
      keys: [altPath],
      size: 500,
      version: "v2",
    });
    mocks.formatByPath.set(localPath, "flac");
  });

  it("resolves valid pm-info with case-insensitive KG copies, fallback request tracking, and missing copy filtering", async () => {
    mocks.metadataByPath.set(localPath, {
      format: { codec: "FLAC" },
      native: { vorbis: [{ id: "pm-info", value: `kg:${KG_HASH_UPPER}` }] },
    });
    mocks.completedRecords = [
      {
        source: "kg",
        songId: KG_HASH_UPPER,
        identity: "1:100",
        size: 1000,
        qualityKey: "kg:flac",
        track: {
          filePath: localPath,
          name: "在线歌名",
          singer: "在线歌手",
          album: "在线专辑",
          cover: "https://example.com/cover.jpg",
          kgMixSongId: "556677",
        },
      },
      {
        source: "kg",
        songId: KG_HASH_LOWER,
        identity: "1:101",
        size: 500,
        qualityKey: "kg:320",
        actualSource: "wy",
        actualQualityKey: "wy-level:exhigh",
        track: { filePath: altPath },
      },
      {
        source: "kg",
        songId: KG_HASH_LOWER,
        identity: "1:999",
        size: 400,
        qualityKey: "kg:128",
        track: { filePath: missingPath },
      },
    ];

    const result = await resolveLocalSongOrigin(localPath);
    expect(result).not.toBeNull();
    expect(result?.song.source).toBe("kg");
    expect(result?.song.id).toBe(KG_HASH_UPPER);
    expect(result?.song.kgMixSongId).toBe("556677");
    expect(result?.song.cover).toBe("https://example.com/cover.jpg");
    expect(result?.localFormat).toBe("FLAC");
    expect(result?.downloadedQualityKeys).toEqual(["kg:flac"]);
    expect(result?.completedRequestKeys).toEqual(["kg:flac", "kg:320"]);
  });

  it("falls back to unique completed download record when pm-info is absent", async () => {
    mocks.metadataByPath.set(localPath, { format: { codec: "FLAC" }, native: {} });
    mocks.completedRecords = [
      {
        source: "wy",
        songId: "424242",
        identity: "1:100",
        size: 1000,
        qualityKey: "wy-level:lossless",
        track: { filePath: localPath, name: "WY 歌曲", singer: "歌手" },
      },
    ];

    const result = await resolveLocalSongOrigin(localPath);
    expect(result?.song.source).toBe("wy");
    expect(result?.song.id).toBe("424242");
    expect(result?.downloadedQualityKeys).toEqual(["wy-level:lossless"]);
  });

  it("returns null when pm-info is absent and no completed download matches", async () => {
    mocks.metadataByPath.set(localPath, { format: { codec: "FLAC" }, native: {} });
    expect(await resolveLocalSongOrigin(localPath)).toBeNull();
  });

  it("does NOT fall back to completed download records when pm-info is invalid", async () => {
    mocks.metadataByPath.set(localPath, {
      format: { codec: "FLAC" },
      native: { vorbis: [{ id: "pm-info", value: "kg:corrupted-id" }] },
    });
    mocks.completedRecords = [
      {
        source: "kg",
        songId: KG_HASH_LOWER,
        identity: "1:100",
        size: 1000,
        qualityKey: "kg:flac",
        track: { filePath: localPath, name: "在线歌名", singer: "歌手" },
      },
    ];

    expect(await resolveLocalSongOrigin(localPath)).toBeNull();
  });

  it("returns null in localMode even when pm-info is valid", async () => {
    mocks.localMode = true;
    mocks.metadataByPath.set(localPath, {
      format: { codec: "FLAC" },
      native: { vorbis: [{ id: "pm-info", value: "wy:424242" }] },
    });

    expect(await resolveLocalSongOrigin(localPath)).toBeNull();
  });
});
