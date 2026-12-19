import assert from "node:assert/strict";
import fs from "node:fs";
import http from "node:http";
import path from "node:path";
import test, { before, after } from "node:test";
import express from "express";
import { openSqliteClient } from "../db/core/sqliteClient";
import { CREATE_SQL, getAppDb, initializeDatabase } from "../db/appDb";
import { configManager, createConfigManager } from "./configManager";
import { CONFIG_DEFINITIONS, DEFINITION_MAP } from "./configDefinitions";
import { CONFIG_SECRET_MASK_SENTINEL, type ConfigDefinition } from "./configTypes";
import { createAdminRuntimeConfigRouter } from "../routes/adminRuntimeConfig";
import { adminSystemRouter } from "../routes/admin/adminSystemRouter";
import { configRouter } from "../routes/config";
import { AppConfigCache, bindAppConfigCacheSubscription, invalidateAppConfigCache } from "../services/appConfigCache";
import type { AppConfig } from "../db/system/systemConfigStore";
import { getUserJwtTtlSeconds } from "../services/userTokenService";
import { getAdminJwtTtlSeconds } from "../routes/admin";
import { getVerificationCodeTtlMs, getVerificationSendCooldownMs } from "../services/emailCodeService";
import { getAccountAvatarMaxBytes } from "../services/qiniuReleaseFiles";
import {
  getCloudMusicAssetMaxSize,
  getCloudMusicAssetUrlTtlSeconds,
  getCloudMusicAudioMaxBytes,
  getCloudMusicCoverMaxBytes,
} from "../services/cloudMusicAssets";

const testDbPath = path.resolve(process.cwd(), "data/runtime-config-p0-test.db");

function cleanupTestDb() {
  for (const suffix of ["", "-wal", "-shm"]) {
    fs.rmSync(`${testDbPath}${suffix}`, { force: true });
  }
}

before(async () => {
  cleanupTestDb();
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = testDbPath;
  process.env.USER_JWT_SECRET = "p0-test-user-secret";
  process.env.ADMIN_JWT_SECRET = "p0-test-admin-secret";
  process.env.DEVICE_MESSAGE_JWT_SECRET = "p0-test-device-secret";
  const db = await initializeDatabase();
  await db.execute(
    "UPDATE app_installation SET initialized_at = ?, transfer_status = 'ready', transfer_task_id = NULL WHERE id = 1",
    [Date.now()],
  );
  await configManager.initialize();
  invalidateAppConfigCache();
});

after(async () => {
  try {
    await getAppDb().close();
  } catch {
    // ignore if already closed
  }
  cleanupTestDb();
});

test("P0-1: 8 wired keys match original constants when unconfigured and hot-reload on setMany", async () => {
  assert.equal(DEFINITION_MAP.size, CONFIG_DEFINITIONS.length, "运行配置键不可重复");
  const expectedDefaults: Array<[string, number, () => number]> = [
    ["auth.userJwtTtlSeconds", 604800, getUserJwtTtlSeconds],
    ["auth.adminJwtTtlSeconds", 604800, getAdminJwtTtlSeconds],
    ["auth.verificationCodeTtlMs", 300000, getVerificationCodeTtlMs],
    ["auth.verificationSendCooldownMs", 60000, getVerificationSendCooldownMs],
    ["storage.accountAvatarMaxBytes", 5 * 1024 * 1024, getAccountAvatarMaxBytes],
    ["storage.cloudMusicAudioMaxBytes", 500 * 1024 * 1024, getCloudMusicAudioMaxBytes],
    ["storage.cloudMusicCoverMaxBytes", 10 * 1024 * 1024, getCloudMusicCoverMaxBytes],
    ["storage.cloudMusicAssetUrlTtlSeconds", 3600, getCloudMusicAssetUrlTtlSeconds],
  ];

  for (const [key, expected, getter] of expectedDefaults) {
    assert.equal(DEFINITION_MAP.get(key)?.defaultValue, expected, `definition default mismatch for ${key}`);
    assert.equal(getter(), expected, `getter default mismatch for ${key}`);
  }
  assert.equal(getCloudMusicAssetMaxSize("audio"), 500 * 1024 * 1024);
  assert.equal(getCloudMusicAssetMaxSize("cover-uploaded"), 10 * 1024 * 1024);
  assert.equal(getCloudMusicAssetMaxSize("cover-extracted"), 10 * 1024 * 1024);
  assert.equal(getCloudMusicAssetMaxSize("lyrics"), 2 * 1024 * 1024);

  await configManager.setMany([
    { key: "auth.adminJwtTtlSeconds", value: 7200 },
    { key: "storage.cloudMusicAudioMaxBytes", value: 128 * 1024 * 1024 },
  ]);
  assert.equal(getAdminJwtTtlSeconds(), 7200);
  assert.equal(getCloudMusicAudioMaxBytes(), 128 * 1024 * 1024);
  assert.equal(getCloudMusicAssetMaxSize("audio"), 128 * 1024 * 1024);

  // 恢复默认
  await configManager.setMany([
    { key: "auth.adminJwtTtlSeconds", value: 604800 },
    { key: "storage.cloudMusicAudioMaxBytes", value: 500 * 1024 * 1024 },
  ]);
});

test("P0-2: orphan DB rows ignored, hidden/owner keys blocked, sensitive keys masked & write-only", async () => {
  const memDb = openSqliteClient(":memory:");
  for (const sql of CREATE_SQL.split(";")) {
    if (sql.trim()) await memDb.execute(sql);
  }
  const now = Date.now();
  // 写入一条模拟已删除的孤儿旧 key
  await memDb.execute(
    "INSERT INTO runtime_configs (`key`, name, value_json, updated_at) VALUES (?, ?, ?, ?)",
    ["legacy.removedDeadKey", "历史孤儿", JSON.stringify(999), now],
  );
  // 写入一条真实密钥
  await memDb.execute(
    "INSERT INTO runtime_configs (`key`, name, value_json, updated_at) VALUES (?, ?, ?, ?)",
    ["security.sampleSecret", "测试密钥", JSON.stringify("top-secret-value"), now],
  );

  const defs: readonly ConfigDefinition[] = [
    {
      key: "security.normalNum",
      group: "download_security",
      groupLabel: "安全",
      label: "普通配置",
      type: "number",
      defaultValue: 10,
    },
    {
      key: "security.hiddenKey",
      group: "download_security",
      groupLabel: "安全",
      label: "隐藏配置",
      type: "boolean",
      defaultValue: true,
      adminVisible: false,
      owner: "dedicated-page",
    },
    {
      key: "security.sampleSecret",
      group: "download_security",
      groupLabel: "安全",
      label: "测试密钥",
      type: "string",
      defaultValue: "",
      sensitive: true,
    },
  ];

  const mgr = createConfigManager(memDb, defs);
  await mgr.initialize();

  // 孤儿行不进入内存、DTO 和 adminSnapshot
  assert.equal(mgr.get("legacy.removedDeadKey", "fallback"), "fallback");
  const dtos = mgr.getAllDTOs();
  const adminSnap = mgr.getAdminSnapshot();

  assert.equal(dtos.some((d) => d.key === "legacy.removedDeadKey"), false);
  assert.equal(dtos.some((d) => d.key === "security.hiddenKey"), false);
  assert.equal("legacy.removedDeadKey" in adminSnap, false);
  assert.equal("security.hiddenKey" in adminSnap, false);

  // sensitive 字段在 DTO 和 adminSnapshot 中一致脱敏，不泄明文
  const secretDto = dtos.find((d) => d.key === "security.sampleSecret");
  assert.ok(secretDto);
  assert.equal(secretDto.value, CONFIG_SECRET_MASK_SENTINEL);
  assert.equal(secretDto.hasValue, true);
  assert.equal(adminSnap["security.sampleSecret"], CONFIG_SECRET_MASK_SENTINEL);
  assert.equal(mgr.get("security.sampleSecret", ""), "top-secret-value");

  // 通用 PATCH 拦截隐藏/owner key 与未知孤儿 key
  await assert.rejects(
    mgr.setManyFromAdmin([{ key: "security.hiddenKey", value: false }]),
    /不允许通过通用运行时配置接口修改/,
  );
  await assert.rejects(
    mgr.setManyFromAdmin([{ key: "legacy.removedDeadKey", value: 1 }]),
    /未知或不允许修改/,
  );

  // 通用 PATCH 提交掩码占位符不覆盖真实密钥
  await mgr.setManyFromAdmin([
    { key: "security.sampleSecret", value: CONFIG_SECRET_MASK_SENTINEL },
    { key: "security.normalNum", value: 25 },
  ]);
  assert.equal(mgr.get("security.sampleSecret", ""), "top-secret-value");
  assert.equal(mgr.get("security.normalNum", 0), 25);

  // 独立密钥接口拒绝掩码与非敏感项，接受明文新值
  await assert.rejects(
    mgr.setSecretsFromAdmin([{ key: "security.sampleSecret", value: CONFIG_SECRET_MASK_SENTINEL }]),
    /不能提交脱敏掩码/,
  );
  await assert.rejects(
    mgr.setSecretsFromAdmin([{ key: "security.normalNum", value: 30 }]),
    /不是敏感密钥项/,
  );
  const updated = await mgr.setSecretsFromAdmin([{ key: "security.sampleSecret", value: "rotated-secret" }]);
  assert.equal(mgr.get("security.sampleSecret", ""), "rotated-secret");
  assert.equal(updated.snapshot["security.sampleSecret"], CONFIG_SECRET_MASK_SENTINEL);

  await memDb.close();
});

test("P0-4/5/6: AppConfigCache single-flight, generation race guard, immutability, TTL & subscribe invalidation", async () => {
  let fakeNow = 1_000_000;
  const cache = new AppConfigCache({ ttlMs: 2000, now: () => fakeNow, freezeInNonProd: true });

  // 1. Single-flight: 10 concurrent reads trigger loader once
  let loadCount = 0;
  let releaseFirst!: () => void;
  const firstGate = new Promise<void>((resolve) => { releaseFirst = resolve; });
  const makeConfig = (reason: string): AppConfig => ({
    availability: { appAvailable: true, unavailableReason: reason },
    bootstrap: {
      version: "1.0.0",
      updatedAt: 0,
      endpoints: { msBaseUrl: "https://example.test" },
      musicService: { enabledSources: [] },
      batchDownload: { standardMax: 10, vipLevelMax: { "1": 100 } },
    },
  } as unknown as AppConfig);

  const concurrentPromises = Array.from({ length: 10 }, () =>
    cache.get(async () => {
      loadCount += 1;
      await firstGate;
      return makeConfig("v1");
    }),
  );
  releaseFirst();
  const results = await Promise.all(concurrentPromises);
  assert.equal(loadCount, 1);
  assert.equal(results[0].availability.unavailableReason, "v1");

  // 2. Snapshot isolation: mutating returned object does not pollute cache
  results[0].availability.unavailableReason = "mutated-by-caller";
  const fromCache = await cache.get(async () => {
    loadCount += 1;
    return makeConfig("should-not-load");
  });
  assert.equal(loadCount, 1);
  assert.equal(fromCache.availability.unavailableReason, "v1");

  // 3. TTL expiry triggers reload
  fakeNow += 2001;
  const afterTtl = await cache.get(async () => {
    loadCount += 1;
    return makeConfig("v2");
  });
  assert.equal(loadCount, 2);
  assert.equal(afterTtl.availability.unavailableReason, "v2");

  // 4. Generation race guard: invalidate during in-flight load prevents stale backfill
  cache.invalidate();
  let releaseStale!: () => void;
  const staleGate = new Promise<void>((resolve) => { releaseStale = resolve; });
  const stalePromise = cache.get(async () => {
    await staleGate;
    return makeConfig("stale-v2");
  });
  // 模拟写事务提交在途失效
  cache.invalidate();
  releaseStale();
  const staleResult = await stalePromise;
  assert.equal(staleResult.availability.unavailableReason, "stale-v2");

  // 后续读取必须重新查库拿到新值，不能读到 stale-v2
  const freshAfterRace = await cache.get(async () => makeConfig("fresh-v3"));
  assert.equal(freshAfterRace.availability.unavailableReason, "fresh-v3");

  // 5. P0-6: configManager.subscribe invalidates cache only for derived songDownload batch keys
  const memDb = openSqliteClient(":memory:");
  for (const sql of CREATE_SQL.split(";")) {
    if (sql.trim()) await memDb.execute(sql);
  }
  const testMgr = createConfigManager(memDb, CONFIG_DEFINITIONS);
  await testMgr.initialize();
  const unsub = bindAppConfigCacheSubscription(testMgr, cache);

  const genBeforeUnrelated = cache.getGeneration();
  await testMgr.set("auth.userJwtTtlSeconds", 3600);
  assert.equal(cache.getGeneration(), genBeforeUnrelated, "unrelated runtime config change should not invalidate AppConfig cache");

  await testMgr.set("songDownload.standardBatchLimit", 25);
  assert.equal(cache.getGeneration(), genBeforeUnrelated + 1, "derived batchDownload key change must invalidate AppConfig cache");

  unsub();
  await memDb.close();
});

test("P0-4/5 integration: readAppConfig caches & invalidates on saveAppConfigSections, replacePlaintextPaths, and songDownload.standardBatchLimit", async () => {
  const { readAppConfig, saveAppConfigSections, replacePlaintextPaths } = await import("../db/configStore.js");
  invalidateAppConfigCache();

  const initial = await readAppConfig();
  assert.equal(initial.bootstrap.batchDownload?.standardMax, 10);

  // 写入 AppConfig 字段后应立即失效并读到新值
  await saveAppConfigSections({
    availability: { appAvailable: true, unavailableReason: "updated-reason-p0" },
  });
  const afterSave = await readAppConfig();
  assert.equal(afterSave.availability.unavailableReason, "updated-reason-p0");

  // 写入明文白名单后应立即失效并读到新值
  await replacePlaintextPaths(["/api/health", "/api/p0-test-path"]);
  const afterPlaintext = await readAppConfig();
  assert.deepEqual(afterPlaintext.encryption?.plaintextPaths, ["/api/health", "/api/p0-test-path"]);

  // 修改派生运行配置 songDownload.standardBatchLimit 经 subscribe 自动失效
  await configManager.set("songDownload.standardBatchLimit", 42);
  const afterDerived = await readAppConfig();
  assert.equal(afterDerived.bootstrap.batchDownload?.standardMax, 42);

  // 还原
  await configManager.set("songDownload.standardBatchLimit", 10);
});

function requestJson(
  port: number,
  method: string,
  reqPath: string,
  body?: unknown,
): Promise<{ status: number; json: any }> {
  return new Promise((resolve, reject) => {
    const payload = body === undefined ? undefined : JSON.stringify(body);
    const req = http.request(
      {
        hostname: "localhost",
        port,
        path: reqPath,
        method,
        headers: payload
          ? { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(payload) }
          : undefined,
      },
      (res) => {
        const chunks: Buffer[] = [];
        res.on("data", (c) => chunks.push(Buffer.isBuffer(c) ? c : Buffer.from(c)));
        res.on("end", () => {
          const text = Buffer.concat(chunks).toString("utf8");
          resolve({ status: res.statusCode ?? 0, json: text ? JSON.parse(text) : null });
        });
      },
    );
    req.on("error", reject);
    if (payload) req.write(payload);
    req.end();
  });
}

test("P0 HTTP E2E: runtime-config routes, PUT /secrets, and /bootstrap single-flight cache + invalidation", async () => {
  const db = getAppDb();
  // 写入一条模拟历史孤儿行，重新初始化验证不泄漏
  await db.execute(
    "INSERT OR REPLACE INTO runtime_configs (`key`, name, value_json, updated_at) VALUES (?, ?, ?, ?)",
    ["http.jsonBodyLimit", "历史孤儿", JSON.stringify("9mb"), Date.now()],
  );
  await configManager.initialize();
  invalidateAppConfigCache();

  const secretDefs: readonly ConfigDefinition[] = [
    {
      key: "security.testSecret",
      group: "download_security",
      groupLabel: "安全",
      label: "测试密钥",
      type: "string",
      defaultValue: "",
      sensitive: true,
    },
    {
      key: "security.testPlain",
      group: "download_security",
      groupLabel: "安全",
      label: "测试普通",
      type: "number",
      defaultValue: 5,
    },
  ];
  const secretMgr = createConfigManager(db, secretDefs);
  await secretMgr.initialize();
  await secretMgr.set("security.testSecret", "initial-secret-abc");

  const app = express();
  app.use(express.json());
  app.use("/api/admin/runtime-config", createAdminRuntimeConfigRouter(configManager));
  app.use("/api/admin/runtime-config-secret-test", createAdminRuntimeConfigRouter(secretMgr));
  app.use("/api/admin", adminSystemRouter);
  app.use("/api/config", configRouter);

  const server = await new Promise<http.Server>((resolve) => {
    const s = app.listen(0, "localhost", () => resolve(s));
  });
  const addr = server.address();
  assert.ok(addr && typeof addr === "object");
  const port = addr.port;

  try {
    // 1. 通用配置仅列出未隐藏且无专属模块的已注册项。
    const getRes = await requestJson(port, "GET", "/api/admin/runtime-config");
    assert.equal(getRes.status, 200);
    assert.equal(getRes.json.success, true);
    const visibleKeys = CONFIG_DEFINITIONS
      .filter((definition) => definition.adminVisible !== false && !definition.owner)
      .map((definition) => definition.key)
      .sort();
    assert.deepEqual(getRes.json.data.items.map((item: { key: string }) => item.key).sort(), visibleKeys);
    assert.deepEqual(Object.keys(getRes.json.data.snapshot).sort(), visibleKeys);
    assert.equal("http.jsonBodyLimit" in getRes.json.data.snapshot, false);
    assert.equal("checkin.config" in getRes.json.data.snapshot, false);
    assert.equal("songDownload.standardBatchLimit" in getRes.json.data.snapshot, false);

    // 2. PATCH 拦截隐藏项、专属 owner 与孤儿 key
    const patchHidden = await requestJson(port, "PATCH", "/api/admin/runtime-config", {
      changes: [{ key: "checkin.config", value: {} }],
    });
    assert.equal(patchHidden.status, 400);

    const patchOrphan = await requestJson(port, "PATCH", "/api/admin/runtime-config", {
      changes: [{ key: "http.jsonBodyLimit", value: "2mb" }],
    });
    assert.equal(patchOrphan.status, 400);

    // 3. PATCH 正常修改并热生效
    const patchOk = await requestJson(port, "PATCH", "/api/admin/runtime-config", {
      changes: [{ key: "auth.adminJwtTtlSeconds", value: 14400 }],
    });
    assert.equal(patchOk.status, 200);
    assert.equal(patchOk.json.data.snapshot["auth.adminJwtTtlSeconds"], 14400);
    assert.equal(getAdminJwtTtlSeconds(), 14400);

    // 4. 敏感密钥脱敏、掩码忽略与 PUT /secrets 独立写入
    const secGet = await requestJson(port, "GET", "/api/admin/runtime-config-secret-test");
    assert.equal(secGet.status, 200);
    assert.equal(secGet.json.data.snapshot["security.testSecret"], CONFIG_SECRET_MASK_SENTINEL);
    const secDto = secGet.json.data.items.find((i: any) => i.key === "security.testSecret");
    assert.equal(secDto.sensitive, true);
    assert.equal(secDto.hasValue, true);

    const secPatchMask = await requestJson(port, "PATCH", "/api/admin/runtime-config-secret-test", {
      changes: [
        { key: "security.testSecret", value: CONFIG_SECRET_MASK_SENTINEL },
        { key: "security.testPlain", value: 9 },
      ],
    });
    assert.equal(secPatchMask.status, 200);
    assert.equal(secretMgr.get("security.testSecret", ""), "initial-secret-abc");
    assert.equal(secretMgr.get("security.testPlain", 0), 9);

    const secPutMask = await requestJson(port, "PUT", "/api/admin/runtime-config-secret-test/secrets", {
      changes: [{ key: "security.testSecret", value: CONFIG_SECRET_MASK_SENTINEL }],
    });
    assert.equal(secPutMask.status, 400);

    const secPutReal = await requestJson(port, "PUT", "/api/admin/runtime-config-secret-test/secrets", {
      changes: [{ key: "security.testSecret", value: "rotated-xyz-999" }],
    });
    assert.equal(secPutReal.status, 200);
    assert.equal(secPutReal.json.data.snapshot["security.testSecret"], CONFIG_SECRET_MASK_SENTINEL);
    assert.equal(secretMgr.get("security.testSecret", ""), "rotated-xyz-999");

    // 5. /api/config/bootstrap 并发 10 次只查 1 轮 DB，修改后立即失效
    invalidateAppConfigCache();
    const origTx = db.transaction.bind(db);
    let txCount = 0;
    db.transaction = ((fn: any) => {
      txCount += 1;
      return origTx(fn);
    }) as typeof db.transaction;

    const batch10 = await Promise.all(
      Array.from({ length: 10 }, () => requestJson(port, "GET", "/api/config/bootstrap")),
    );
    assert.equal(batch10.every((r) => r.status === 200 && r.json.success && r.json.data.batchDownload.standardMax === 10), true);
    assert.equal(txCount, 1, `10 concurrent /bootstrap calls should trigger 1 DB read tx, got ${txCount}`);
    db.transaction = origTx;

    const saveBlock = await requestJson(port, "POST", "/api/admin/app-config-sections", {
      availability: { appAvailable: false, unavailableReason: "E2E停服演练" },
    });
    assert.equal(saveBlock.status, 200);
    const blockedBoot = await requestJson(port, "GET", "/api/config/bootstrap");
    assert.equal(blockedBoot.json.code, -233);
    assert.equal(blockedBoot.json.msg, "E2E停服演练");

    await requestJson(port, "POST", "/api/admin/app-config-sections", {
      availability: { appAvailable: true, unavailableReason: "恢复" },
    });

    await configManager.set("songDownload.standardBatchLimit", 77);
    const updatedBoot = await requestJson(port, "GET", "/api/config/bootstrap");
    assert.equal(updatedBoot.json.success, true);
    assert.equal(updatedBoot.json.data.batchDownload.standardMax, 77);

    // 恢复默认
    await configManager.setMany([
      { key: "auth.adminJwtTtlSeconds", value: 604800 },
      { key: "songDownload.standardBatchLimit", value: 10 },
    ]);
  } finally {
    await new Promise<void>((resolve) => server.close(() => resolve()));
  }
});
