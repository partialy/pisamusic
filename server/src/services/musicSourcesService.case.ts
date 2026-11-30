import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { rmSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import { initializeDatabase } from "../db/appDb";
import { writeMusicSources } from "../db/system/musicSourcesStore";
import { readAppConfig, saveAppConfigSections } from "../db/system/systemConfigStore";
import { getAdminMusicSources, updateAdminMusicSources } from "./musicSourcesService";

test("独立地址和生效能力通过启动配置下发，旧后台写入仍校验网关且保留逐源覆盖", async () => {
  const file = path.resolve("data", `music-sources-service-${randomUUID()}.db`);
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = file;
  const db = await initializeDatabase();
  try {
    const before = await getAdminMusicSources();
    const draft = structuredClone(before.config);
    draft.serviceBaseUrl = "https://gateway.partialy.cn/music-service/";
    draft.sources.migu.enabled = true;
    draft.sources.migu.serviceBaseUrl = "https://gateway.partialy.cn/edge/music-service/";
    draft.sources.kg.disabledCapabilities = ["download"];
    const oldConfig = structuredClone(draft);
    Reflect.deleteProperty(oldConfig.sources, "qianqian");
    Reflect.deleteProperty(oldConfig.sources, "fivesing");
    Reflect.deleteProperty(oldConfig.sources, "bilibili");
    Reflect.deleteProperty(oldConfig.sources, "apple");
    Reflect.deleteProperty(oldConfig.sources, "spotify");
    await writeMusicSources(db, oldConfig);

    const upgraded = await getAdminMusicSources();
    for (const source of ["qianqian", "fivesing"] as const) {
      assert.deepEqual(upgraded.config.sources[source], { enabled: false, trial: true, disabledCapabilities: [] });
      assert.deepEqual(upgraded.supported[source], source === "fivesing" ? ["search", "play", "quality", "download", "lyrics", "favorite", "playlist"] : ["search", "play", "quality", "download", "favorite", "playlist", "playlistTracks", "playlistParse", "playlistCategories", "playlistCategory"]);
      assert.deepEqual(upgraded.effective.sources[source].capabilities, []);
    }
    assert.equal(upgraded.config.sources.bilibili.enabled, false);
    assert.equal(upgraded.config.sources.apple.enabled, false);
    assert.deepEqual(upgraded.supported.spotify, []);
    draft.sources.soda.trialLabel = " 123 ";
    draft.sources.bilibili.enabled = true;
    draft.sources.apple.enabled = true;
    draft.sources.qianqian.enabled = true;
    draft.sources.qianqian.disabledCapabilities = ["quality"];
    draft.sources.fivesing.enabled = true;
    draft.sources.fivesing.serviceBaseUrl = "https://gateway.partialy.cn/edge/fivesing/";
    await updateAdminMusicSources(draft, upgraded.revision);
    await assert.rejects(updateAdminMusicSources(draft, upgraded.revision), /已更新/);
    await assert.rejects(saveAppConfigSections({ bootstrap: { endpoints: {
      msBaseUrl: "https://untrusted.example/music-service/",
    } } }), /已信任/);
    const saved = await saveAppConfigSections({ bootstrap: { musicService: { enabledSources: ["migu", "soda"] } } });
    const { bootstrap } = await readAppConfig();
    assert.equal(bootstrap.musicSources?.sources.migu.serviceBaseUrl, draft.sources.migu.serviceBaseUrl);
    assert.equal(bootstrap.musicSources?.sources.kg.capabilities.includes("download"), false);
    assert.deepEqual(bootstrap.musicSources?.sources.qianqian.capabilities, ["search", "play", "download", "favorite", "playlist", "playlistTracks", "playlistParse", "playlistCategories", "playlistCategory"]);
    assert.equal(bootstrap.musicSources?.sources.fivesing.serviceBaseUrl, draft.sources.fivesing.serviceBaseUrl);
    assert.deepEqual(bootstrap.musicSources?.sources.bilibili.capabilities, ["search", "play", "quality", "download", "favorite", "playlist", "playlistSearch", "playlistTracks", "playlistParse"]);
    assert.deepEqual(bootstrap.musicSources?.sources.apple.capabilities, ["search", "play", "quality", "favorite", "playlist", "playlistSearch", "playlistTracks", "playlistParse", "playlistCategories", "playlistCategory"]);
    assert.deepEqual(bootstrap.musicSources?.sources.spotify.capabilities, []);
    assert.equal(bootstrap.musicSources?.sources.soda.trialLabel, "123");
    assert.equal(bootstrap.musicSources?.sources.migu.trialLabel, undefined);
    assert.deepEqual(bootstrap.musicSources?.qualities.kg[0], {
      key: "kg:128", value: "128", label: "标准", rank: 0, downloadable: true,
    });
    assert.equal(bootstrap.musicSources?.qualities.apple[0]?.downloadable, false);
    const current = await getAdminMusicSources();
    const updated = structuredClone(current.config);
    delete updated.sources.soda.trialLabel;
    const oldClient = await updateAdminMusicSources(updated, current.revision);
    assert.equal(oldClient.config.sources.soda.trialLabel, "123");
    updated.sources.soda.trialLabel = "";
    const cleared = await updateAdminMusicSources(updated, oldClient.revision);
    assert.equal(cleared.config.sources.soda.trialLabel, undefined);
    assert.equal(cleared.qualityDefaults.kg[0]?.valueEditable, true);
    assert.equal(cleared.qualityDefaults.apple[0]?.valueEditable, false);
    assert.equal(cleared.qualityDefaults.apple.length, 1);
    assert.equal(Reflect.has(cleared.qualityDefaults, "wy"), false);
    assert.equal(cleared.qualityDefaults["wy-br"].length, 10);
    assert.equal(cleared.qualityDefaults["wy-level"].length, 10);
    assert.deepEqual(cleared.qualityDefaults["wy-br"][3], {
      key: "wy-br#4", label: "", value: "", valueEditable: true,
    });
    assert.deepEqual(cleared.qualityDefaults["wy-level"][9], {
      key: "wy-level#10", label: "", value: "", valueEditable: true,
    });
    assert.deepEqual(cleared.qualityDefaults.qq[1], {
      key: "qq#2", label: "", value: "", valueEditable: true,
    });

    const edited = structuredClone(cleared.config);
    edited.sources.qq.enabled = true;
    edited.qualityOverrides = {
      "qq#4": { label: "无损", value: "lossless" },
      "qq#2": { label: "高音质", value: "high" },
      "wy-br#4": { label: "独立码率", value: "256000" },
      "wy-level#10": { label: "杜比臻品", value: "jydolby" },
      "kg:128": { label: "高档优先", value: "320" },
      "kg:320": { label: "标准", value: "128" },
      "wy-br:128000": { label: "中档", value: "192000" },
    };
    const catalog = await updateAdminMusicSources(edited, cleared.revision);
    const published = (await readAppConfig()).bootstrap.musicSources;
    const qualities = published?.qualities;
    assert.deepEqual(catalog.qualityDefaults.qq[3], {
      key: "qq#4", label: "", value: "", valueEditable: true,
    });
    assert.ok(published?.sources.qq.capabilities.includes("quality"));
    assert.deepEqual(qualities?.qq.map(tier => [tier.key, tier.label, tier.downloadable]), [
      ["qq:standard", "标准", true], ["qq:high", "高音质", true], ["qq:lossless", "无损", true],
    ]);
    assert.equal(qualities?.wy.length, 14);
    assert.equal(qualities?.wy[3]?.key, "wy-br:256000");
    assert.equal(qualities?.wy[13]?.key, "wy-level:jydolby");
    assert.deepEqual(qualities?.kg.slice(0, 2), [
      { key: "kg:320", value: "320", label: "高档优先", rank: 1, downloadable: true },
      { key: "kg:128", value: "128", label: "标准", rank: 0, downloadable: true },
    ]);
    assert.equal(qualities?.wy[0]?.key, "wy-br:192000");
    assert.equal(qualities?.wy[0]?.rank, 2);
    assert.deepEqual(qualities?.apple, bootstrap.musicSources?.qualities.apple);
    const legacyEdit = structuredClone(catalog.config);
    delete legacyEdit.qualityOverrides;
    const preserved = await updateAdminMusicSources(legacyEdit, catalog.revision);
    assert.deepEqual(preserved.config.qualityOverrides, edited.qualityOverrides);
    await assert.rejects(updateAdminMusicSources({
      ...legacyEdit, qualityOverrides: { "kg:128": { value: "320" } },
    }, preserved.revision), /音质取值重复/);
    await assert.rejects(updateAdminMusicSources({
      ...legacyEdit, qualityOverrides: { "apple:preview": { value: "standard" } },
    }, preserved.revision), /音质取值无效/);
    await assert.rejects(updateAdminMusicSources({
      ...legacyEdit, qualityOverrides: { "wy-br:128000": { value: "lossless" } },
    }, preserved.revision), /音质取值无效/);
    await assert.rejects(updateAdminMusicSources({
      ...legacyEdit, qualityOverrides: { "wy-br#4": { label: "错填字母", value: "lossless" } },
    }, preserved.revision), /音质取值无效/);
    await assert.rejects(updateAdminMusicSources({
      ...legacyEdit, qualityOverrides: { "wy-level#10": { label: "错填数字", value: "256000" } },
    }, preserved.revision), /音质取值无效/);
    await assert.rejects(updateAdminMusicSources({
      ...legacyEdit, qualityOverrides: { "qq#2": { label: "未填取值" } },
    }, preserved.revision), /音质取值无效/);
    await assert.rejects(updateAdminMusicSources({
      ...legacyEdit, qualityOverrides: { "qq#2": { value: "standard", label: "重复" } },
    }, preserved.revision), /音质取值重复/);
    const reset = await updateAdminMusicSources({
      ...legacyEdit, qualityOverrides: { "qq#2": { label: "", value: "" } },
    }, preserved.revision);
    assert.deepEqual(reset.effective.qualities.kg, bootstrap.musicSources?.qualities.kg);
    assert.equal(reset.effective.qualities.qq.length, 1);
    assert.equal(reset.effective.sources.qq.capabilities.includes("quality"), false);

    assert.deepEqual(bootstrap.musicService.enabledSources, ["soda", "migu"]);
    assert.equal(saved.bootstrap.endpoints.msBaseUrl, draft.serviceBaseUrl);
  } finally {
    await db.close();
    for (const suffix of ["", "-wal", "-shm"]) rmSync(file + suffix, { force: true });
  }
});
