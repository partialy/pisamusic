import { test } from "node:test";
import assert from "node:assert/strict";
import { PlaybackSourceMatcher } from "./matcher";
import { PlaybackSourceQueryPlanner } from "./queryPlanner";
import type { PlaybackMatchCandidate, PlaybackSourceSong } from "./types";

const origin: PlaybackSourceSong = { id:"test", source:"kg", name:"歌曲名称", artist:"歌手甲", durationMs:240000, album:"专辑甲" };
const candidate: PlaybackMatchCandidate = { stableId:"wy_123", source:"wy", playRef:"123", title:"歌曲名称", artist:"歌手甲", durationSec:240, durationMs:240000, album:"专辑甲", routeIdentity:"test", searchIndex:0 };
const matcher = new PlaybackSourceMatcher();

test("同名同歌手同版本匹配，版本和时长冲突拒绝", () => {
  assert.equal(matcher.evaluateCandidate(origin,candidate,.85,5).qualified,true);
  for (const c of [
    { ...candidate, title:"歌曲名称 (DJ版)" },
    { ...candidate, artist:"完全不同的人" },
    { ...candidate, durationMs:260000,durationSec:260 },
  ]) assert.equal(matcher.evaluateCandidate(origin,c,.85,5).qualified,false);
});
test("搜索规划最多两条且包含原始歌手", () => {
  const queries = new PlaybackSourceQueryPlanner().planQueries(origin);
  assert.equal(queries.length,2);
  assert.ok(queries[0]?.includes("歌手甲"));
});
