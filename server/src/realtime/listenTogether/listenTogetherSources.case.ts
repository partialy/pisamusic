import assert from "node:assert/strict";
import test from "node:test";
import { normalizeSong, SONG_SOURCES } from "./listenTogetherValidator";

const sources = ["kg", "kg-lite", "wy", "kw", "cloud", "qq", "soda", "migu", "qianqian", "fivesing", "bilibili", "apple", "jamendo", "joox"];
const song = { id: "opaque-id", name: "Song", singer: "Artist", duration: 180000 };

test("all implemented online sources retain their original identity", () => {
  assert.deepEqual([...SONG_SOURCES].sort(), [...sources].sort());
  for (const source of sources) {
    const id = source === "kg-lite" ? "a".repeat(32) : song.id;
    const value = normalizeSong({ ...song, source, id });
    assert.equal(value.source, source);
    assert.equal(value.id, id);
    assert.equal(value.duration, song.duration);
  }
});

test("KL room tracks retain the FileHash and only the public album fields", () => {
  const id = "a".repeat(32);
  const value = normalizeSong({ ...song, source: "kg-lite", id, urlParam: "https://private.test/audio",
    musicServiceExtra: { album_id: "12", album_audio_id: "34", cookie: "secret" } });
  assert.equal(value.urlParam, id);
  assert.equal(value.url, "");
  assert.deepEqual(value.musicServiceExtra, { album_id: "12", album_audio_id: "34" });
  assert.throws(() => normalizeSong({ ...song, source: "kg-lite" }));
});

test("unknown and local sources are rejected", () => {
  for (const source of ["local", "spotify", "unknown", ""])
    assert.throws(() => normalizeSong({ ...song, source }));
});

test("Migu playback fields survive while private or malformed extras are stripped", () => {
  const value = normalizeSong({ ...song, source: "migu", url: "https://private.test/audio", urlParam: "https://private.test/audio",
    filePath: "C:/private/audio", musicServiceExtra: { content_id: "ABC_123", copyright_id: "C1",
      resource_type: "https://private.test/token", cookie: "secret", token: "secret" } });
  assert.deepEqual(value.musicServiceExtra, { content_id: "ABC_123", copyright_id: "C1" });
  assert.equal(value.url, "");
  assert.equal(value.urlParam, song.id);
  assert.equal(value.filePath, undefined);
  assert.equal(normalizeSong({ ...song, source: "qq", musicServiceExtra: { content_id: "ABC" } }).musicServiceExtra, undefined);
});

test("opaque 5sing and JOOX identifiers remain intact", () => {
  for (const [source, id] of [["fivesing", "12345|fc"], ["joox", "tU+ym_BuqBT1jrB4VAWEhw=="]])
    assert.equal(normalizeSong({ ...song, source, id }).id, id);
});
