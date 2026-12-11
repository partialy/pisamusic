import assert from "node:assert/strict";
import test from "node:test";
import {
  defaultMusicLinkCache, migrateMusicSources, MUSIC_LINK_CACHE_MAX_MINUTES, normalizeMusicSources, restoreMusicSourceDefaults,
} from "../../config/musicSources";
import { musicLinkTtl, musicLinkUsesPersistentCache, remainingMusicLinkTtl } from "./cachePolicy";
import type { MusicLinkEntry } from "./types";

const hour = 60 * 60_000;
const day = 24 * hour;
const start = 1_800_000_000_000;
const entry: MusicLinkEntry = {status:200,body:{},mediaUrl:"https://music.kugou.com/test.mp3",fetchedAt:start,version:"test"};

test("酷狗支持分钟级配置，四个长时效音源持久化且默认使用 12 小时", () => {
  const policy = defaultMusicLinkCache();
  for (const source of ["kg", "soda", "migu", "fivesing"] as const) {
    assert.equal(musicLinkUsesPersistentCache(source), true);
    assert.equal(musicLinkTtl(source, policy), 12 * hour);
  }
  assert.equal(musicLinkUsesPersistentCache("wy"), false);
  assert.equal(musicLinkUsesPersistentCache("cloud"), false);
  assert.equal(musicLinkTtl("kg", { ...policy, kgRefreshMinutes: 90 }), 90 * 60_000);
  assert.equal(remainingMusicLinkTtl(entry, musicLinkTtl("kg", policy), start + hour), 11 * hour);
  assert.equal(remainingMusicLinkTtl(entry, day, start + day), 0);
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
  assert.equal(musicLinkTtl("soda", { ...policy, sourceMinutes: { soda: 43200 } }), 30 * day);
  const miguTtl = musicLinkTtl("migu", { ...policy, sourceMinutes: { migu: 43200 } });
  assert.equal(miguTtl, 30 * day);
  assert.equal(remainingMusicLinkTtl(entry, miguTtl, start + 8 * day), 22 * day);
  assert.equal(remainingMusicLinkTtl(entry, miguTtl, start + 30 * day), 0);
  assert.equal(remainingMusicLinkTtl({ ...entry, expiresAt: start + 9 * day }, miguTtl, start + 8 * day), day - 5000);
});

test("配置支持 43200 分钟，拒绝超限，并兼容旧酷狗天数", () => {
  const previous = migrateMusicSources({}, { enabledSources: [] });
  const policy = defaultMusicLinkCache();
  const limit = MUSIC_LINK_CACHE_MAX_MINUTES;
  assert.equal(limit, 43200);
  const current = { ...policy, defaultMinutes: limit, kgRefreshMinutes: limit, sourceMinutes: { migu: limit } };
  assert.deepEqual(normalizeMusicSources({ ...previous, linkCache: current }, previous).linkCache, current);
  for (const linkCache of [
    { ...current, defaultMinutes: limit + 1 },
    { ...current, kgRefreshMinutes: limit + 1 },
    { ...current, sourceMinutes: { migu: limit + 1 } },
  ]) {
    assert.throws(() => normalizeMusicSources({ ...previous, linkCache }, previous), /43200/);
  }
  const { kgRefreshMinutes, ...legacyPolicy } = policy;
  const oldConfig = { ...previous, linkCache: { ...legacyPolicy, kgRefreshDays: 2 } };
  assert.equal(normalizeMusicSources(oldConfig, previous).linkCache?.kgRefreshMinutes, 2880);
  const stored = structuredClone(oldConfig) as unknown as typeof previous;
  assert.equal(restoreMusicSourceDefaults(stored).linkCache?.kgRefreshMinutes, 2880);
  assert.equal(normalizeMusicSources({
    ...oldConfig, linkCache: { ...oldConfig.linkCache, kgRefreshDays: 90 },
  }, previous).linkCache?.kgRefreshMinutes, limit);
});

test("kg-lite 仅使用短期缓存且支持独立 sourceMinutes 覆盖，不进入持久化集合", () => {
  const policy = defaultMusicLinkCache();
  assert.equal(musicLinkUsesPersistentCache("kg-lite"), false);
  assert.equal(musicLinkTtl("kg-lite", policy), 10 * 60_000);
  assert.equal(musicLinkTtl("kg-lite", { ...policy, sourceMinutes: { "kg-lite": 25 } }), 25 * 60_000);
});
