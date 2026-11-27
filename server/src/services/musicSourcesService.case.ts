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
      assert.deepEqual(upgraded.supported[source], ["search", "play", "quality", "download", "favorite"]);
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
    assert.deepEqual(bootstrap.musicSources?.sources.qianqian.capabilities, ["search", "play", "download", "favorite"]);
    assert.equal(bootstrap.musicSources?.sources.fivesing.serviceBaseUrl, draft.sources.fivesing.serviceBaseUrl);
    assert.deepEqual(bootstrap.musicSources?.sources.bilibili.capabilities, ["search", "play", "quality", "download", "favorite"]);
    assert.deepEqual(bootstrap.musicSources?.sources.apple.capabilities, ["search", "play", "quality", "favorite"]);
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
    assert.deepEqual(bootstrap.musicService.enabledSources, ["soda", "migu"]);
    assert.equal(saved.bootstrap.endpoints.msBaseUrl, draft.serviceBaseUrl);
  } finally {
    await db.close();
    for (const suffix of ["", "-wal", "-shm"]) rmSync(file + suffix, { force: true });
  }
});
