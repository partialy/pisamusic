import assert from "node:assert/strict";
import test from "node:test";
import {
  applyLegacyMusicChanges, effectiveMusicSources, migrateMusicSources, normalizeMusicSources,
  projectLegacyMusicConfig, projectMusicEndpoints,
} from "./musicSources";

const gateway = "https://gateway.partialy.cn";
const defaults = () => migrateMusicSources({
  kgBaseUrl: `${gateway}/kg-service/`,
  msBaseUrl: `${gateway}/music-service/`,
}, { enabledSources: ["kw", "soda"] });

test("旧配置迁移保留酷我两个搜索入口和已启用的汽水", () => {
  const config = defaults();
  assert.deepEqual(projectLegacyMusicConfig(config).enabledSources, ["kw", "soda"]);
  assert.equal(config.kuwo.legacySearch, true);
  assert.equal(config.kuwo.musicServiceSearch, true);
  assert.equal(effectiveMusicSources(config).sources.migu.enabled, false);
  assert.equal(projectMusicEndpoints(config, { auth: "auth", kgBaseUrl: "stale" }).kgBaseUrl, `${gateway}/kg-service/`);
});

test("旧后台部分更新保留 W/WN 独立配置和逐源覆盖", () => {
  const config = defaults();
  config.kuwo.musicServiceSearch = false;
  config.sources.soda.serviceBaseUrl = `${gateway}/soda-fallback/`;
  config.sources.kg.disabledCapabilities = ["download"];
  const next = applyLegacyMusicChanges(config, { kgBaseUrl: `${gateway}/kg-next/` }, { enabledSources: ["soda"] });
  assert.equal(next.kuwo.playbackRoute, "prefer-music-service");
  assert.equal(next.sources.soda.serviceBaseUrl, `${gateway}/soda-fallback/`);
  assert.equal(effectiveMusicSources(next).sources.kg.capabilities.includes("download"), false);
});

test("独立配置拒绝未知能力及新签名目标，并检查继承地址", () => {
  const config = defaults();
  const invalid = structuredClone(config);
  invalid.sources.soda.disabledCapabilities = ["download"];
  assert.throws(() => normalizeMusicSources(invalid, config, []));
  invalid.sources.soda.disabledCapabilities = [];
  invalid.sources.soda.serviceBaseUrl = "https://untrusted.example/music/";
  assert.throws(() => normalizeMusicSources(invalid, config, []));
  invalid.sources.soda.serviceBaseUrl = `${gateway}/another-prefix/`;
  assert.equal(effectiveMusicSources(normalizeMusicSources(invalid, config, [])).sources.soda.serviceBaseUrl,
    `${gateway}/another-prefix/`);
});
