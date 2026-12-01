import assert from "node:assert/strict";
import test from "node:test";
import { defaultMusicLinkCache } from "../../config/musicSources";
import { musicLinkTtl, remainingMusicLinkTtl } from "./cachePolicy";
import type { MusicLinkEntry } from "./types";

const hour = 60 * 60_000;
const day = 24 * hour;
const start = 1_800_000_000_000;
const entry: MusicLinkEntry = {status:200,body:{},mediaUrl:"https://music.kugou.com/test.mp3",fetchedAt:start,version:"test"};

test("酷狗刷新周期不受持久化开关影响", () => {
  for (const kgPersistence of [true,false]) {
    const policy = {...defaultMusicLinkCache(),kgPersistence,kgRefreshDays:1};
    assert.equal(musicLinkTtl("kg",policy),day);
    assert.equal(musicLinkTtl("kg",{...policy,kgRefreshDays:7}),7*day);
    assert.equal(remainingMusicLinkTtl(entry,musicLinkTtl("kg",policy),start+hour),23*hour);
    assert.equal(remainingMusicLinkTtl(entry,day,start+day),0);
  }
});

test("上游有效期优先且回填不会重置截止时间", () => {
  const upstream = {...entry,expiresAt:start+2*hour};
  assert.equal(remainingMusicLinkTtl(upstream,day,start),2*hour-5000);
  assert.equal(remainingMusicLinkTtl(upstream,day,start+hour),hour-5000);
  assert.equal(remainingMusicLinkTtl({...entry,expiresAt:start+2*day},day,start),day);
});

test("其他音源沿用分钟级配置", () => {
  const policy = defaultMusicLinkCache();
  assert.equal(musicLinkTtl("wy",policy),15*60_000);
  assert.equal(musicLinkTtl("qq",policy),10*60_000);
  assert.equal(musicLinkTtl("cloud",{...policy,sourceMinutes:{cloud:30}}),30*60_000);
});
