import assert from "node:assert/strict";
import test from "node:test";
import type { SyncChangeInput } from "../db/syncStore";
import { mergeSyncPayload, validateSyncPayload } from "./syncPayloadPolicy";
import { MUSIC_SOURCE_CAPABILITIES } from "../config/musicSources";

test("all admitted new song sources support local playlist independently of online playlist", () => {
  for (const source of ["qq", "soda", "migu", "qianqian", "fivesing", "bilibili", "apple", "jamendo", "joox"] as const)
    assert.ok(MUSIC_SOURCE_CAPABILITIES[source].includes("playlist"), source);
  assert.ok(!MUSIC_SOURCE_CAPABILITIES.joox.includes("playlistTracks"));
  assert.ok(!MUSIC_SOURCE_CAPABILITIES.jamendo.includes("playlistTracks"));
  assert.deepEqual(MUSIC_SOURCE_CAPABILITIES.cloud, ["play", "download"]);
  assert.deepEqual(MUSIC_SOURCE_CAPABILITIES.spotify, []);
});

const track: SyncChangeInput = {
  opId: "test-op", itemType: "playlist_track", itemKey: "playlist-1|migu:123",
  action: "upsert", payload: { id: "123", source: "migu", sortOrder: 2, musicServiceExtra: { content_id: "ABC123", copyright_id: "C1" } },
};
test("Migu playlist track identity fields are validated and retained on update", () => {
  assert.doesNotThrow(() => validateSyncPayload(track));
  const merged = mergeSyncPayload({ ...track, payload: { id: "123", source: "migu", name: "renamed" } }, track.payload);
  assert.deepEqual(merged.musicServiceExtra, { content_id: "ABC123", copyright_id: "C1" });
  assert.equal(merged.sortOrder, 2);
  assert.deepEqual(mergeSyncPayload({ ...track, action: "delete" }, track.payload), {});
});
test("playlist track extras reject wrong identity, non-Migu sources and private fields", () => {
  assert.throws(() => validateSyncPayload({ ...track, itemKey: "playlist-1|migu:456" }));
  assert.throws(() => validateSyncPayload({ ...track, payload: { id: "123", source: "qq", musicServiceExtra: { content_id: "ABC" } } }));
  assert.throws(() => validateSyncPayload({ ...track, payload: { id: "123", source: "migu", musicServiceExtra: { cookie: "secret" } } }));
  assert.throws(() => validateSyncPayload({ ...track, payload: { id: "123", source: "migu", musicServiceExtra: { content_id: "https://example.com/token" } } }));
});
test("opaque JOOX and 5sing identifiers remain unchanged", () => {
  for (const [source, id] of [["joox", "mIFAXAO_VJZGbr03Y2OZEA=="], ["fivesing", "12345|fc"]]) {
    const payload = { source, id, urlParam: id, playable: false, durationMs: 180000 };
    const change: SyncChangeInput = { ...track, itemKey: "playlist-1|" + source + ":" + id, payload };
    assert.deepEqual(mergeSyncPayload(change), payload);
  }
});
