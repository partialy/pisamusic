import assert from "node:assert/strict";
import test from "node:test";
import {
  applyLegacyMusicChanges, effectiveMusicSources, migrateMusicSources, normalizeMusicSources, restoreMusicSourceDefaults,
  projectLegacyMusicConfig, projectMusicEndpoints,
} from "./musicSources";

const gateway = "https://gateway.partialy.cn";
const defaults = () => migrateMusicSources({
  kgBaseUrl: `${gateway}/kg-service/`,
  msBaseUrl: `${gateway}/music-service/`,
}, { enabledSources: ["kw", "soda"] });

test("读取旧配置时移除下线音源并保留现有音源和缓存设置", () => {
  const config = defaults();
  config.sources["kg-lite"] = {
    enabled: true, trial: false, disabledCapabilities: [], serviceBaseUrl: `${gateway}/kg-lite/`,
  };
  Object.assign(config.sources, { yt: { enabled: true, trial: false, disabledCapabilities: [] } });
  config.qualityOverrides = { "yt:standard": { label: "旧档位" } };
  const expectedCache = { ...config.linkCache!.sourceMinutes, "kg-lite": 23 };
  Object.assign(config.linkCache!.sourceMinutes, expectedCache, { yt: 18 });

  restoreMusicSourceDefaults(config);
  assert.equal(Object.hasOwn(config.sources, "yt"), false);
  assert.equal(Object.hasOwn(config.qualityOverrides, "yt:standard"), false);
  assert.deepEqual(config.linkCache?.sourceMinutes, expectedCache);
  assert.equal(effectiveMusicSources(config).sources["kg-lite"].enabled, true);
  assert.equal(effectiveMusicSources(config).sources.soda.enabled, true);
  assert.doesNotThrow(() => normalizeMusicSources(config, config));
});

test("没有酷我试运行标记时仍下发两个搜索入口，统一通过 WN 取链", () => {
  const config = migrateMusicSources({ msBaseUrl: `${gateway}/music-service/` }, { enabledSources: ["soda"] });
  assert.deepEqual(projectLegacyMusicConfig(config).enabledSources, ["kw", "soda"]);
  assert.equal(config.kuwo.legacySearch, true);
  assert.equal(config.kuwo.musicServiceSearch, true);
  assert.equal(config.kuwo.playbackRoute, "music-service");
  assert.equal(effectiveMusicSources(config).sources.migu.enabled, false);
  assert.equal(projectMusicEndpoints(config, { auth: "auth", kgBaseUrl: "stale" }).kgBaseUrl, `${gateway}/kg-service/`);
  config.kuwo = { legacySearch: true, musicServiceSearch: false, playbackRoute: "legacy" };
  assert.deepEqual(effectiveMusicSources(restoreMusicSourceDefaults(config)).kuwo, {
    legacySearch: true, musicServiceSearch: true, playbackRoute: "music-service",
  });
  config.serviceBaseUrl = "";
  assert.equal(effectiveMusicSources(config).kuwo.musicServiceSearch, false);
  assert.deepEqual(effectiveMusicSources(config).sources.kw.capabilities, ["search", "favorite", "playlist", "share"]);
});

test("旧后台部分更新保留 W/WN 独立配置和逐源覆盖", () => {
  const config = defaults();
  config.kuwo.musicServiceSearch = false;
  config.sources.soda.serviceBaseUrl = `${gateway}/soda-fallback/`;
  config.sources.kg.disabledCapabilities = ["download"];
  const next = applyLegacyMusicChanges(config, { kgBaseUrl: `${gateway}/kg-next/` }, { enabledSources: ["soda"] });
  assert.equal(next.kuwo.playbackRoute, "music-service");
  assert.equal(next.sources.soda.serviceBaseUrl, `${gateway}/soda-fallback/`);
  assert.equal(effectiveMusicSources(next).sources.kg.capabilities.includes("download"), false);
});

test("独立配置拒绝非下载能力与无效协议地址，允许任意合法 HTTPS 地址", () => {
  const config = defaults();
  const invalid = structuredClone(config);
  invalid.sources.soda.disabledCapabilities = ["share"];
  assert.throws(() => normalizeMusicSources(invalid, config, []));
  invalid.sources.apple.disabledCapabilities = ["download"];
  assert.throws(() => normalizeMusicSources(invalid, config, []));
  invalid.sources.apple.disabledCapabilities = [];
  invalid.sources.soda.disabledCapabilities = ["download"];
  assert.deepEqual(effectiveMusicSources(normalizeMusicSources(invalid, config, [])).sources.soda.capabilities.includes("download"), false);
  invalid.sources.soda.disabledCapabilities = [];
  invalid.sources.soda.serviceBaseUrl = "http://insecure.example/music/";
  assert.throws(() => normalizeMusicSources(invalid, config, []));
  invalid.sources.soda.serviceBaseUrl = "https://custom-gateway.example/another-prefix/";
  assert.equal(effectiveMusicSources(normalizeMusicSources(invalid, config, [])).sources.soda.serviceBaseUrl,
    "https://custom-gateway.example/another-prefix/");
});

test("cloud 仅支持控制下载开关，历史非下载禁用配置自动清理", () => {
  const cfg = defaults();
  Reflect.deleteProperty(cfg.sources, "cloud");
  restoreMusicSourceDefaults(cfg);
  assert.deepEqual(effectiveMusicSources(cfg).sources.cloud.capabilities, ["play", "download"]);
  const draft = structuredClone(cfg);
  draft.sources.cloud.disabledCapabilities = ["play"];
  assert.throws(() => normalizeMusicSources(draft, cfg, []));
  draft.sources.cloud.disabledCapabilities = ["download"];
  draft.sources.cloud.enabled = false;
  draft.sources.cloud.trial = true;
  const saved = normalizeMusicSources(draft, cfg, []);
  assert.equal(saved.sources.cloud.enabled, true);
  assert.equal(saved.sources.cloud.trial, false);
  assert.deepEqual(effectiveMusicSources(saved).sources.cloud.capabilities, ["play"]);
  draft.sources.cloud.disabledCapabilities = ["lyrics"];
  assert.throws(() => normalizeMusicSources(draft, cfg, []));
});

test("仅三大平台保留歌单分类，支持在线歌单详情的10个音源开放分享且历史非下载开关自动清理", () => {
  const cfg = defaults();
  cfg.sources.qq.enabled = true;
  cfg.sources.kw.disabledCapabilities = ["playlistCategories", "playlistCategory", "download"];
  cfg.sources.kg.disabledCapabilities = ["playlistCategory", "share"];
  cfg.sources.cloud.disabledCapabilities = ["play"];
  restoreMusicSourceDefaults(cfg);
  assert.deepEqual(cfg.sources.kw.disabledCapabilities, ["download"]);
  assert.deepEqual(cfg.sources.kg.disabledCapabilities, []);
  assert.deepEqual(cfg.sources.cloud.disabledCapabilities, []);
  for (const id of ["kg", "wy", "kw", "qq", "soda", "migu", "qianqian", "bilibili", "apple", "jamendo"] as const) {
    cfg.sources[id].enabled = true;
  }
  cfg.sources.fivesing.enabled = true;
  cfg.sources.joox.enabled = true;
  const sources = effectiveMusicSources(cfg).sources;
  for (const [id, source] of Object.entries(sources)) {
    assert.equal(source.capabilities.includes("playlistCategories"), ["kg", "wy", "qq"].includes(id));
    assert.equal(source.capabilities.includes("playlistCategory"), ["kg", "wy", "qq"].includes(id));
    assert.equal(
      source.capabilities.includes("share"),
      ["kg", "wy", "kw", "qq", "soda", "migu", "qianqian", "bilibili", "apple", "jamendo"].includes(id),
    );
  }
  assert.ok(sources.kw.capabilities.includes("playlistRecommended"));
  assert.ok(effectiveMusicSources(cfg).sources.kg.capabilities.includes("playlist"));
});

test("验证过的歌单解析与曲目能力独立开放", () => {
  const cfg = defaults();
  cfg.sources.fivesing.enabled = true; cfg.sources.jamendo.enabled = true;
  const sources = effectiveMusicSources(cfg).sources;
  assert.ok(sources.fivesing.capabilities.includes("playlistParse"));
  assert.ok(!sources.fivesing.capabilities.includes("playlistTracks"));
  assert.ok(!sources.fivesing.capabilities.includes("playlistSearch"));
  assert.ok(sources.jamendo.capabilities.includes("playlistParse"));
  assert.ok(sources.jamendo.capabilities.includes("playlistTracks"));
  assert.ok(!sources.jamendo.capabilities.includes("playlistSearch"));
});

test("QQ 个人账号登录随音源启用固定开放", () => {
  const cfg = defaults(); cfg.sources.qq.enabled = true;
  const before = effectiveMusicSources(cfg).sources;
  assert.ok(before.qq.capabilities.includes("accountLogin"));
  for (const [id, item] of Object.entries(before)) if (id !== "qq") assert.ok(!item.capabilities.includes("accountLogin"));
  cfg.sources.qq.disabledCapabilities = ["accountLogin"];
  assert.throws(() => normalizeMusicSources(cfg, defaults(), []));
});

test("kg-lite 使用独立地址，默认关闭，下载可单独停用", () => {
  const cfg = defaults();
  Reflect.deleteProperty(cfg.sources, "kg-lite");
  restoreMusicSourceDefaults(cfg);
  assert.deepEqual(cfg.sources["kg-lite"], { enabled: false, trial: true, disabledCapabilities: [] });
  assert.equal(effectiveMusicSources(cfg).sources["kg-lite"].enabled, false);
  assert.equal(effectiveMusicSources(cfg).sources["kg-lite"].serviceBaseUrl, undefined);
  assert.deepEqual(effectiveMusicSources(cfg).sources["kg-lite"].capabilities, []);
  assert.equal(projectLegacyMusicConfig(cfg).enabledSources.includes("kg-lite" as never), false);

  // 未填独立地址不允许启用（即使公共 serviceBaseUrl 存在）
  const enableWithoutUrl = structuredClone(cfg);
  enableWithoutUrl.sources["kg-lite"].enabled = true;
  assert.throws(() => normalizeMusicSources(enableWithoutUrl, cfg, []), /独立服务地址/);
  assert.equal(effectiveMusicSources(enableWithoutUrl).sources["kg-lite"].enabled, false);

  // 填写独立 HTTPS 地址后启用，旧版投影仍保持原状。
  const withUrl = structuredClone(cfg);
  withUrl.sources["kg-lite"].enabled = true;
  withUrl.sources["kg-lite"].serviceBaseUrl = `${gateway}/kg-lite-service/`;
  const saved = normalizeMusicSources(withUrl, cfg, []);
  const effective = effectiveMusicSources(saved);
  assert.equal(effective.sources["kg-lite"].enabled, true);
  assert.equal(effective.sources["kg-lite"].serviceBaseUrl, `${gateway}/kg-lite-service/`);
  assert.deepEqual(effective.sources["kg-lite"].capabilities, ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share"]);
  assert.equal(effective.qualities["kg-lite"].every(tier => tier.downloadable), true);
  saved.sources["kg-lite"].disabledCapabilities = ["download"];
  assert.deepEqual(effectiveMusicSources(saved).sources["kg-lite"].capabilities, ["search", "play", "quality", "lyrics", "favorite", "playlist", "share"]);
  assert.equal(projectLegacyMusicConfig(saved).enabledSources.includes("kg-lite" as never), false);
});

test("客户端音乐路由默认直连，旧配置保存不丢失代理模式，版本只随模式变化", () => {
  const previous = defaults();
  assert.equal(effectiveMusicSources(previous).apiRouteMode, "direct");
  const old = structuredClone(previous);
  delete old.apiRouteMode;
  delete old.apiRouteRevision;
  assert.equal(restoreMusicSourceDefaults(old).apiRouteMode, "direct");
  const proxy = normalizeMusicSources({ ...previous, apiRouteMode: "proxy", apiRouteRevision: 999 }, previous);
  assert.equal(proxy.apiRouteMode, "proxy");
  assert.equal(proxy.apiRouteRevision, 1);
  assert.equal(effectiveMusicSources(proxy).apiRouteMode, "proxy");
  const legacyEditor = structuredClone(proxy);
  delete legacyEditor.apiRouteMode;
  delete legacyEditor.apiRouteRevision;
  const saved = normalizeMusicSources(legacyEditor, proxy);
  assert.equal(saved.apiRouteMode, "proxy");
  assert.equal(saved.apiRouteRevision, 1);
  const direct = normalizeMusicSources({ ...proxy, apiRouteMode: "direct" }, proxy);
  assert.equal(direct.apiRouteRevision, 2);
  assert.deepEqual(direct.sources, proxy.sources);
  assert.throws(() => normalizeMusicSources({ ...previous, apiRouteMode: "invalid" }, previous));
});
