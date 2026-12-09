import { describe, expect, it } from "vitest";
import { parseCloudMusicPage } from "./cloudMusicPage";
import type { CloudMusicTrackDto } from "../../src/types/cloudMusic";

describe("cloud music v2 page", () => {
  it("preserves server pagination and normalizes tracks", () => {
    const track = { uuid: "track" } as CloudMusicTrackDto;
    expect(parseCloudMusicPage({ list: [track], total: 100, offset: 20, limit: 20, hasMore: false }, item => ({ ...item, title: "title" })))
      .toEqual({ list: [{ uuid: "track", title: "title" }], total: 100, offset: 20, limit: 20, hasMore: false });
  });
  it("rejects legacy and non-progressing pages", () => {
    const base = { total: 1, offset: 0, limit: 20, hasMore: true };
    expect(() => parseCloudMusicPage({ ...base, items: [] }, item => item)).toThrow();
    expect(() => parseCloudMusicPage({ ...base, list: [] }, item => item)).toThrow();
  });
});
