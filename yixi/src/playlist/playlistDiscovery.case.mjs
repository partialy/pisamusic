import assert from "node:assert/strict";
import { test } from "vitest";
import { canMusicSource } from "../musicQuality/musicSourceRuntime.ts";
test("category scope and independent recommendations", () => {
 const cfg = { enabled: true, capabilities: [] };
 const bootstrap = {
  endpoints: { msBaseUrl: "https://gateway.partialy.cn/music-service/" },
  musicSources: { sources: Object.fromEntries(["kg","wy","qq","kw","soda"].map(s=>[s,cfg])) },
 };
 for (const source of ["kg","wy","qq"]) {
  assert.ok(canMusicSource(source,"playlistCategories",bootstrap));
  assert.ok(canMusicSource(source,"playlistCategory",bootstrap));
 }
 for (const source of ["kw","soda"]) assert.equal(canMusicSource(source,"playlistCategory",bootstrap),false);
 assert.ok(canMusicSource("kw","playlistRecommended",bootstrap));
 assert.equal(canMusicSource("kg","playlistCategory",bootstrap,true),false);
});
