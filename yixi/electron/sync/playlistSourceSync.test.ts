import { describe, expect, it, vi } from "vitest";
import { publicTrack } from "../database/accountLibraryPolicy";
import { syncPayload } from "./syncPayload";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";

vi.mock("../localLibrary/localTrackAccess", () => ({ LOCAL_SYNC_ID: /^local$/, createLocalTrackResolver: vi.fn() }));

describe("multi-source local playlist sync", () => {
  it("keeps Migu playback identity and strips private extra fields", () => {
    const payload = syncPayload("playlist_track", { ...publicTrack({ source: "migu", id: "123", durationMs: 180000, playable: false,
      musicServiceExtra: { content_id: "ABC123", cookie: "secret" } }), sortOrder: 2 });
    expect(payload).toMatchObject({ source: "migu", id: "123", durationMs: 180000, playable: false, sortOrder: 2,
      musicServiceExtra: { content_id: "ABC123" } });
    expect(payload.musicServiceExtra).not.toHaveProperty("cookie");
  });
  it("preserves opaque JOOX and 5sing identities", () => {
    for (const [source, id] of [["joox", "mIFAXAO_VJZGbr03Y2OZEA=="], ["fivesing", "12345|fc"]]) {
      expect(syncPayload("playlist_track", publicTrack({ source, id }))).toMatchObject({ source, id, urlParam: id });
    }
  });
  it("local playlist permission follows source enablement and ignores non-download capability flags", () => {
    const matrix = { musicSources: { sources: { joox: { enabled: true, trial: true, capabilities: ["play", "playlist"] } } } } as Parameters<typeof canMusicSource>[2];
    expect(canMusicSource("joox", "playlist", matrix)).toBe(true);
    expect(canMusicSource("joox", "playlistTracks", matrix)).toBe(false);
    const minimal = { musicSources: { sources: { joox: { enabled: true, trial: true, capabilities: [] } } } } as Parameters<typeof canMusicSource>[2];
    expect(canMusicSource("joox", "playlist", minimal)).toBe(true);
    const disabled = { musicSources: { sources: { joox: { enabled: false, trial: true, capabilities: ["play", "playlist"] } } } } as Parameters<typeof canMusicSource>[2];
    expect(canMusicSource("joox", "playlist", disabled)).toBe(false);
    expect(canMusicSource("cloud", "playlist", disabled)).toBe(true);
  });
});
