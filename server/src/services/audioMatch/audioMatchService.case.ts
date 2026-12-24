import assert from "node:assert/strict";
import test from "node:test";
import {
  mapKgMatchResponse,
  mapWyMatchResponse,
  mergeAudioMatchCandidates,
} from "./audioMatchService";
import { generateWyFingerprint } from "./wyFingerprint";

const HTTP_SCHEME = "http:";
const HTTPS_SCHEME = "https:";

test("mapWyMatchResponse parses netease audio match payload", () => {
  const payload = {
    code: 200,
    data: {
      result: [
        {
          startTime: 72020,
          song: {
            id: 108485,
            name: "Always Online",
            duration: 225013,
            artists: [{ name: "林俊杰" }],
            album: {
              name: "JJ陆",
              picUrl: `${HTTP_SCHEME}//cdn.local/cover.jpg`,
            },
          },
        },
      ],
    },
  };
  const tracks = mapWyMatchResponse(payload);
  assert.equal(tracks.length, 1);
  assert.equal(tracks[0].source, "wy");
  assert.equal(tracks[0].id, "108485");
  assert.equal(tracks[0].name, "Always Online");
  assert.equal(tracks[0].artist, "林俊杰");
  assert.equal(tracks[0].album, "JJ陆");
  assert.equal(tracks[0].startTimeMs, 72020);
  assert.equal(tracks[0].coverUrl, `${HTTPS_SCHEME}//cdn.local/cover.jpg`);
});

test("mapKgMatchResponse parses kugou audio match payload and preserves {size} cover", () => {
  const payload = {
    status: 1,
    error_code: 0,
    data: [
      {
        songname: "Always Online",
        singername: "林俊杰",
        authors: [{ author_name: "林俊杰" }],
        album: [{ albumname: "JJ陆" }],
        union_cover: `${HTTP_SCHEME}//cdn.local/stdmusic/{size}/20241118/cover.jpg`,
        hash_128: "16A4E4895905B703AC0F31007A495D4C",
        timelength_128: 225044,
        mixsongid: 32068125,
        dist: "0.216",
      },
    ],
  };
  const tracks = mapKgMatchResponse(payload);
  assert.equal(tracks.length, 1);
  assert.equal(tracks[0].source, "kg");
  assert.equal(tracks[0].id, "16a4e4895905b703ac0f31007a495d4c");
  assert.equal(tracks[0].kgMixSongId, "32068125");
  assert.equal(tracks[0].coverUrl, `${HTTPS_SCHEME}//cdn.local/stdmusic/{size}/20241118/cover.jpg`);
});

test("mergeAudioMatchCandidates prioritizes WY primary then KG and deduplicates", () => {
  const wy = mapWyMatchResponse({
    code: 200,
    data: { result: [{ startTime: 72020, song: { id: 108485, name: "Always Online", artists: [{ name: "林俊杰" }] } }] },
  });
  const kg = mapKgMatchResponse({
    status: 1,
    error_code: 0,
    data: [{ songname: "Always Online", singername: "林俊杰", hash_128: "16A4E4895905B703AC0F31007A495D4C" }],
  });
  const merged = mergeAudioMatchCandidates(wy, kg);
  assert.equal(merged.primary?.source, "wy");
  assert.equal(merged.candidates.length, 2);
  assert.equal(merged.candidates[1].source, "kg");
});

test("generateWyFingerprint produces non-empty base64 fingerprint from 3s 8kHz s16le PCM", async () => {
  const sampleCount = 8000 * 3;
  const pcm = Buffer.alloc(sampleCount * 2);
  for (let i = 0; i < sampleCount; i++) {
    const val = Math.round(Math.sin((2 * Math.PI * 440 * i) / 8000) * 12000);
    pcm.writeInt16LE(val, i * 2);
  }
  const fp = await generateWyFingerprint(pcm);
  assert.ok(fp.length > 50, "fingerprint should be non-empty base64");
});
