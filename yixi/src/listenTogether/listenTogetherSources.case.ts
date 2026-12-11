import assert from "node:assert/strict";
import test from "node:test";
import { ALL_SONG_SOURCES, canMusicSource, canShareOnlineSong } from "../musicQuality/musicSourceRuntime";
import { canShareSong, fromListenTogetherSong, toListenTogetherSong } from "./listenTogetherSong";
import type { Song } from "../types/song";

const song: Song = { id: "opaque-id", source: "migu", urlParam: "opaque-id", name: "Song", singer: "Artist",
  album: "", cover: "", duration: 180000 };

test("all implemented online sources can round trip a room song", () => {
  for (const source of ALL_SONG_SOURCES.filter(source => source !== "local" && source !== "kg-lite")) {
    const input: Song = { ...song, source };
    assert.equal(canShareSong(input), true);
    const output = fromListenTogetherSong(toListenTogetherSong(input));
    assert.equal(output.source, source);
    assert.equal(output.id, input.id);
    assert.equal(output.duration, input.duration);
  }
});

test("local, kg-lite V1, disabled songs and unsupported Spotify remain rejected", () => {
  assert.equal(canShareSong({ ...song, source: "local" }), false);
  assert.equal(canShareSong({ ...song, source: "kg-lite" }), false);
  assert.equal(canShareSong({ ...song, playable: false }), false);
  assert.throws(() => toListenTogetherSong({ ...song, source: "local" }));
  assert.throws(() => toListenTogetherSong({ ...song, source: "kg-lite" }));
  assert.throws(() => fromListenTogetherSong({ ...toListenTogetherSong(song), source: "kg-lite" } as never));
  assert.throws(() => fromListenTogetherSong({ ...toListenTogetherSong(song), source: "spotify" } as never));
});

test("song sharing and playlist sharing follow local built-in capabilities plus source enablement", () => {
  const bootstrap = { musicSources: { sources: {
    migu: { enabled: true, trial: true, capabilities: ["play"] },
    joox: { enabled: true, trial: true, capabilities: ["play", "share"] },
    qq: { enabled: false, trial: false, capabilities: ["play", "share"] },
  } } };
  assert.equal(canShareOnlineSong("migu", "id", bootstrap), true);
  assert.equal(canMusicSource("migu", "share", bootstrap), true);
  assert.equal(canMusicSource("joox", "share", bootstrap), false);
  assert.equal(canMusicSource("qq", "share", bootstrap), false);
  assert.equal(canShareOnlineSong("qq", "id", bootstrap), false);
  assert.equal(canShareOnlineSong("migu", "id", bootstrap, true), false);
  assert.equal(canShareOnlineSong("spotify", "id", bootstrap), false);
});

test("Migu extras survive both directions; URLs and local paths are not forwarded", () => {
  const remote = toListenTogetherSong({ ...song, url: "https://private.test/audio", urlParam: "https://private.test/audio", filePath: "C:/private",
    musicServiceExtra: { content_id: "ABC_123", cookie: "secret", resource_type: "https://bad.test" } });
  assert.deepEqual(remote.musicServiceExtra, { content_id: "ABC_123" });
  assert.equal(remote.url, "");
  assert.equal(remote.urlParam, song.id);
  assert.equal(remote.filePath, undefined);
  assert.deepEqual(fromListenTogetherSong(remote).musicServiceExtra, { content_id: "ABC_123" });
  assert.equal(toListenTogetherSong({ ...song, source: "qq", musicServiceExtra: { content_id: "ABC" } }).musicServiceExtra, undefined);
});
