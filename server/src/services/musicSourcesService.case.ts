import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { rmSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import { initializeDatabase } from "../db/appDb";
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
    await updateAdminMusicSources(draft, before.revision);
    await assert.rejects(updateAdminMusicSources(draft, before.revision), /已更新/);
    await assert.rejects(saveAppConfigSections({ bootstrap: { endpoints: {
      msBaseUrl: "https://untrusted.example/music-service/",
    } } }), /已信任/);
    const saved = await saveAppConfigSections({ bootstrap: { musicService: { enabledSources: ["migu", "soda"] } } });
    const { bootstrap } = await readAppConfig();
    assert.equal(bootstrap.musicSources?.sources.migu.serviceBaseUrl, draft.sources.migu.serviceBaseUrl);
    assert.equal(bootstrap.musicSources?.sources.kg.capabilities.includes("download"), false);
    assert.deepEqual(bootstrap.musicService.enabledSources, ["soda", "migu"]);
    assert.equal(saved.bootstrap.endpoints.msBaseUrl, draft.serviceBaseUrl);
  } finally {
    await db.close();
    for (const suffix of ["", "-wal", "-shm"]) rmSync(file + suffix, { force: true });
  }
});
