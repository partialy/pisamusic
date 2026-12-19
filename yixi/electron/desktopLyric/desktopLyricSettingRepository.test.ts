import { describe, expect, it } from "vitest";
import {
  createDesktopLyricSettingRepository,
  DESKTOP_LYRIC_SETTING_KEY,
} from "./desktopLyricSettingRepository";

describe("desktopLyricSettingRepository", () => {
  it("migrates legacy electron-store lyricConfig when SQLite has no record", () => {
    const sqlite = new Map<string, { value: unknown; version: number }>();
    const repo = createDesktopLyricSettingRepository({
      getSqliteSetting: (key) => (sqlite.get(key) as any) ?? null,
      setSqliteSetting: (key, value, version) => void sqlite.set(key, { value, version }),
      readLegacyLyricConfig: () => ({ desktop: true, fontSize: 36, highlightColor: "#12a4ff" }),
    });

    const setting = repo.read();
    expect(setting).toMatchObject({
      enabled: true,
      fontSize: 36,
      highlightColor: "#12a4ff",
    });
    expect(sqlite.get(DESKTOP_LYRIC_SETTING_KEY)?.version).toBe(2);

    const patched = repo.patch({ bounds: { x: 0, y: 0, width: 900, height: 140 } });
    expect(patched.bounds.x).toBe(0);
    expect(patched.bounds.y).toBe(0);
    expect(patched.bounds.width).toBe(900);
    expect(patched.bounds.height).toBe(140);
    expect(patched.highlightColor).toBe("#12a4ff");
  });

  it("merges bounds deeply on patch without losing x and y", () => {
    const sqlite = new Map<string, { value: unknown; version: number }>();
    sqlite.set(DESKTOP_LYRIC_SETTING_KEY, {
      value: {
        enabled: true,
        bounds: { x: 120, y: 240, width: 800, height: 120 },
      },
      version: 2,
    });

    const repo = createDesktopLyricSettingRepository({
      getSqliteSetting: (key) => (sqlite.get(key) as any) ?? null,
      setSqliteSetting: (key, value, version) => void sqlite.set(key, { value, version }),
      readLegacyLyricConfig: () => null,
    });

    const patched = repo.patch({ bounds: { width: 950 } as any });
    expect(patched.bounds.x).toBe(120);
    expect(patched.bounds.y).toBe(240);
    expect(patched.bounds.width).toBe(950);
  });
});
