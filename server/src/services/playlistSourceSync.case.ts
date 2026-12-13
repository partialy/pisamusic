import assert from "node:assert/strict";
import test from "node:test";
import type { SyncChangeInput } from "../db/syncStore";
import { mergeSyncPayload, validateSyncPayload } from "./syncPayloadPolicy";
import { MUSIC_SOURCE_CAPABILITIES } from "../config/musicSources";

test("all admitted new song sources support local playlist independently of online playlist", () => {
  for (const source of ["kg-lite", "qq", "soda", "migu", "qianqian", "fivesing", "bilibili", "apple", "jamendo", "joox"] as const)
    assert.ok(MUSIC_SOURCE_CAPABILITIES[source].includes("playlist"), source);
  assert.ok(!MUSIC_SOURCE_CAPABILITIES["kg-lite"].includes("playlistTracks"));
  assert.ok(!MUSIC_SOURCE_CAPABILITIES.joox.includes("playlistTracks"));
  assert.ok(MUSIC_SOURCE_CAPABILITIES.jamendo.includes("playlistTracks"));
  assert.deepEqual(MUSIC_SOURCE_CAPABILITIES.cloud, ["play", "download"]);
  assert.deepEqual(MUSIC_SOURCE_CAPABILITIES.spotify, []);
});

const track: SyncChangeInput = {
  opId: "test-op", itemType: "playlist_track", itemKey: "playlist-1|migu:123",
  action: "upsert", payload: { id: "123", source: "migu", sortOrder: 2, musicServiceExtra: { content_id: "ABC123", copyright_id: "C1" } },
};
test("QQ and Migu playlist track identity fields are validated and retained on update", () => {
  assert.doesNotThrow(() => validateSyncPayload(track));
  const merged = mergeSyncPayload({ ...track, payload: { id: "123", source: "migu", name: "renamed" } }, track.payload);
  assert.deepEqual(merged.musicServiceExtra, { content_id: "ABC123", copyright_id: "C1" });
  assert.equal(merged.sortOrder, 2);
  assert.deepEqual(mergeSyncPayload({ ...track, action: "delete" }, track.payload), {});

  const qqExtra = { songmid: "001yS0N33yPm1B", media_mid: "002MX8Ea4e5RDS", song_type: "0", song_id: "4835784", album_mid: "002qcJuX3lO3EZ" };
  const qqTrack: SyncChangeInput = {
    opId: "test-qq-op", itemType: "playlist_track", itemKey: "playlist-1|qq:001yS0N33yPm1B",
    action: "upsert", payload: {
      id: "001yS0N33yPm1B", source: "qq", sortOrder: 1,
      musicServiceExtra: qqExtra,
    },
  };
  assert.doesNotThrow(() => validateSyncPayload(qqTrack));
  const mergedQq = mergeSyncPayload({ ...qqTrack, payload: { id: "001yS0N33yPm1B", source: "qq", name: "海阔天空" } }, qqTrack.payload);
  assert.deepEqual(mergedQq.musicServiceExtra, qqExtra);
});
test("playlist track extras reject wrong identity, unsupported sources and private fields", () => {
  assert.throws(() => validateSyncPayload({ ...track, itemKey: "playlist-1|migu:456" }));
  assert.throws(() => validateSyncPayload({ ...track, payload: { id: "001yS0N33yPm1B", source: "qq", musicServiceExtra: { content_id: "ABC" } } }));
  assert.throws(() => validateSyncPayload({ ...track, itemKey: "playlist-1|qq:001yS0N33yPm1B", payload: { id: "001yS0N33yPm1B", source: "qq", musicServiceExtra: { vkey: "secret" } } }));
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

test("KL favorite songs and playlist tracks keep album fields under the KL identity", () => {
  const id = "a".repeat(32);
  const extra = { album_id: "12", album_audio_id: "34" };
  const payload = { source: "kg-lite", id, durationMs: 184251, musicServiceExtra: extra };
  for (const itemType of ["favorite_song", "playlist_track"] as const) {
    const change: SyncChangeInput = { ...track, itemType, itemKey: (itemType === "playlist_track" ? "list|" : "") + "kg-lite:" + id,
      payload };
    assert.deepEqual(mergeSyncPayload(change).musicServiceExtra, extra);
    assert.deepEqual(mergeSyncPayload({ ...change, payload: { source: "kg-lite", id } }, change.payload).musicServiceExtra, extra);
    assert.throws(() => validateSyncPayload({ ...change, itemKey: change.itemKey.replace("kg-lite", "kg") }));
    assert.throws(() => validateSyncPayload({ ...change, payload: { ...payload, musicServiceExtra: { ...extra, token: "private" } } }));
  }
});
