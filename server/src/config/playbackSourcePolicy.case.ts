import assert from "node:assert/strict";
import fs from "node:fs";
import http from "node:http";
import path from "node:path";
import { after, before, test } from "node:test";
import express from "express";
import jwt from "jsonwebtoken";
import { getAppDb, initializeDatabase } from "../db/appDb";
import { readInstallation } from "../db/installationStore";
import { adminRouter } from "../routes/admin";
import { configRouter } from "../routes/config";
import { invalidateAppConfigCache } from "../services/appConfigCache";
import { applyUserPermissionsToBootstrap } from "../services/userPermissionService";
import { configManager, createConfigManager } from "./configManager";
import {
  createDefaultPlaybackSourceFallbackPolicy,
  getPlaybackSourceFallbackPolicy,
  parseStoredPlaybackSourceFallbackPolicy,
  publicPlaybackSourceFallback,
  PlaybackSourcePolicyValidationError,
  savePlaybackSourceFallbackPolicy,
  type PlaybackSourceFallbackPolicy,
} from "./playbackSourcePolicy";

const testDbPath = path.resolve(process.cwd(), "data/playback-source-policy-test.db");

function cleanupTestDb() {
  for (const suffix of ["", "-wal", "-shm"]) {
    fs.rmSync(`${testDbPath}${suffix}`, { force: true });
  }
}

async function startTestServer(): Promise<{ baseUrl: string; close: () => Promise<void> }> {
  const app = express();
  app.use(express.json());
  app.use("/api/config", configRouter);
  app.use("/api/admin", adminRouter);

  const server = http.createServer(app);
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const address = server.address();
  if (!address || typeof address === "string") {
    throw new Error("无法获取测试服务器端口");
  }
  return {
    baseUrl: `http://127.0.0.1:${address.port}`,
    close: () => new Promise<void>((resolve, reject) => server.close((err) => (err ? reject(err) : resolve()))),
  };
}

let adminToken = "";

before(async () => {
  cleanupTestDb();
  process.env.PISA_APP_DB_PATH = testDbPath;
  process.env.USER_JWT_SECRET = "psp-test-user-secret";
  process.env.ADMIN_JWT_SECRET = "psp-test-admin-secret";
  process.env.DEVICE_MESSAGE_JWT_SECRET = "psp-test-device-secret";

  const db = await initializeDatabase();
  const now = Date.now();
  await db.execute(
    "UPDATE app_installation SET initialized_at = ?, transfer_status = 'ready', transfer_task_id = NULL WHERE id = 1",
    [now],
  );
  await db.execute(
    "INSERT OR IGNORE INTO admin_users (username, password_hash, updated_at) VALUES (?, ?, ?)",
    ["admin", "test-hash", now],
  );
  await configManager.initialize();
  invalidateAppConfigCache();

  const installation = await readInstallation();
  adminToken = jwt.sign(
    { sub: "admin", installationId: installation?.installation_id },
    process.env.ADMIN_JWT_SECRET,
    { expiresIn: 3600 },
  );
});

after(async () => {
  try {
    await getAppDb().close();
  } catch {
    // ignore if already closed
  }
  cleanupTestDb();
});

test("默认策略为关闭状态且参数合法，权限投影保留字段", () => {
  const def = createDefaultPlaybackSourceFallbackPolicy();
  assert.equal(def.schemaVersion, 1);
  assert.equal(def.revision, 1);
  assert.equal(def.rules.kg.enabled, false);
  assert.equal(def.rules.kg.mode, "prefer");
  assert.deepEqual(def.rules.kg.sources, ["kg-lite", "kw", "wy", "qq"]);
  assert.equal(def.rules.kg.minMatchScore, 0.85);
  assert.equal(def.rules.kg.maxDurationDiffSec, 5);
  assert.equal(def.rules.kg.searchLimit, 10);
  assert.equal(def.rules.kg.matchCacheTtlSec, 604800);
  assert.equal(def.rules.kg.negativeCacheTtlSec, 600);

  const policy = getPlaybackSourceFallbackPolicy();
  assert.deepEqual(policy, def);

  const dummyBootstrap = {
    version: "1.0.0",
    updatedAt: 0,
    endpoints: {},
    musicService: { enabledSources: [] },
    musicSources: {
      sources: {
        kg: { enabled: true, trial: false, capabilities: ["play", "download"] },
      },
      qualities: {},
      kuwo: { legacySearch: true, musicServiceSearch: true, playbackRoute: "music-service" },
    },
    playbackSourceFallback: policy,
  } as unknown as Parameters<typeof applyUserPermissionsToBootstrap>[0];

  const denied = applyUserPermissionsToBootstrap(dummyBootstrap, { downloadEnabled: false });
  assert.deepEqual(denied.playbackSourceFallback, policy);
  const allowed = applyUserPermissionsToBootstrap(dummyBootstrap, { downloadEnabled: true });
  assert.deepEqual(allowed.playbackSourceFallback, policy);
});

test("旧默认序列加入 KL，兼容字段仍只下发旧版可识别的候选音源", () => {
  const legacy = createDefaultPlaybackSourceFallbackPolicy();
  legacy.rules.kg.sources = ["kw", "wy", "qq"];
  const upgraded = parseStoredPlaybackSourceFallbackPolicy(legacy);
  const rule = publicPlaybackSourceFallback(upgraded).rules.kg;
  assert.deepEqual(rule.sources, ["kw", "wy", "qq"]);
  assert.deepEqual(rule.sourcesWithKgLite, ["kg-lite", "kw", "wy", "qq"]);
  assert.deepEqual(parseStoredPlaybackSourceFallbackPolicy({ ...legacy, kgLiteOrderConfigured: true }).rules.kg.sources, legacy.rules.kg.sources);
});

test("校验拒绝非法参数且不覆盖已有配置", async () => {
  const validBase = createDefaultPlaybackSourceFallbackPolicy().rules;
  const invalidCases: Array<[string, unknown]> = [
    ["客户端指定 revision", { revision: 99, rules: validBase }],
    ["未知顶层字段", { extra: 1, rules: validBase }],
    ["不支持的原源", { rules: { wy: validBase.kg } }],
    ["未知规则字段", { rules: { kg: { ...validBase.kg, unknownFlag: true } } }],
    ["自引用 kg", { rules: { kg: { ...validBase.kg, enabled: true, sources: ["kw", "kg"] } } }],
    ["重复候选音源", { rules: { kg: { ...validBase.kg, enabled: true, sources: ["kw", "kw"] } } }],
    ["未知候选音源", { rules: { kg: { ...validBase.kg, enabled: true, sources: ["soda"] } } }],
    ["启用时候选列表为空", { rules: { kg: { ...validBase.kg, enabled: true, sources: [] } } }],
    ["最低匹配分数越界", { rules: { kg: { ...validBase.kg, minMatchScore: 0.5 } } }],
    ["最低匹配分数为 NaN", { rules: { kg: { ...validBase.kg, minMatchScore: Number.NaN } } }],
    ["时长差非整数", { rules: { kg: { ...validBase.kg, maxDurationDiffSec: 3.5 } } }],
    ["搜索数量越界", { rules: { kg: { ...validBase.kg, searchLimit: 25 } } }],
    ["正缓存 TTL 越界", { rules: { kg: { ...validBase.kg, matchCacheTtlSec: 30 } } }],
    ["负缓存 TTL 越界", { rules: { kg: { ...validBase.kg, negativeCacheTtlSec: 4000 } } }],
  ];

  const beforePolicy = getPlaybackSourceFallbackPolicy();
  for (const [label, payload] of invalidCases) {
    await assert.rejects(
      () => savePlaybackSourceFallbackPolicy(payload),
      (err) => err instanceof PlaybackSourcePolicyValidationError,
      `未拦截非法输入: ${label}`,
    );
  }
  assert.deepEqual(getPlaybackSourceFallbackPolicy(), beforePolicy);
});

test("保存递增 revision、幂等不递增、重启恢复与 Bootstrap/Startup/Admin 路由联动", async () => {
  const server = await startTestServer();
  try {
    // 1. 未鉴权访问 Admin 接口返回 401
    const unauthRes = await fetch(`${server.baseUrl}/api/admin/song-playback/source-fallback-policy`);
    assert.equal(unauthRes.status, 401);

    // 2. 有效 Admin 鉴权读取默认关闭策略
    const getRes = await fetch(`${server.baseUrl}/api/admin/song-playback/source-fallback-policy`, {
      headers: { Authorization: `Bearer ${adminToken}` },
    });
    assert.equal(getRes.status, 200);
    const getJson = (await getRes.json()) as { success: boolean; data: PlaybackSourceFallbackPolicy };
    assert.equal(getJson.success, true);
    assert.equal(getJson.data.rules.kg.enabled, false);
    assert.equal(getJson.data.revision, 1);

    // 3. Admin 提交非法数据返回 400 中文
    const badRes = await fetch(`${server.baseUrl}/api/admin/song-playback/source-fallback-policy`, {
      method: "PUT",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${adminToken}`,
      },
      body: JSON.stringify({
        revision: 10,
        rules: getJson.data.rules,
      }),
    });
    assert.equal(badRes.status, 400);

    // 4. Admin 保存开启策略，revision 递增为 2，且立即失效 AppConfigCache
    const nextRules = {
      kg: {
        enabled: true,
        mode: "failure" as const,
        sources: ["wy", "kw"] as const,
        minMatchScore: 0.9,
        maxDurationDiffSec: 3,
        searchLimit: 8,
        matchCacheTtlSec: 86400,
        negativeCacheTtlSec: 300,
      },
    };
    const putRes = await fetch(`${server.baseUrl}/api/admin/song-playback/source-fallback-policy`, {
      method: "PUT",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${adminToken}`,
      },
      body: JSON.stringify({ rules: nextRules }),
    });
    assert.equal(putRes.status, 200);
    const putJson = (await putRes.json()) as { success: boolean; data: PlaybackSourceFallbackPolicy };
    assert.equal(putJson.success, true);
    assert.equal(putJson.data.revision, 2);
    assert.equal(putJson.data.rules.kg.enabled, true);
    assert.equal(putJson.data.rules.kg.mode, "failure");
    assert.deepEqual(putJson.data.rules.kg.sources, ["wy", "kw"]);

    // 5. 相同内容再次保存不递增 revision
    const sameRes = await fetch(`${server.baseUrl}/api/admin/song-playback/source-fallback-policy`, {
      method: "PUT",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${adminToken}`,
      },
      body: JSON.stringify({ rules: nextRules }),
    });
    const sameJson = (await sameRes.json()) as { data: PlaybackSourceFallbackPolicy };
    assert.equal(sameJson.data.revision, 2);

    // 6. GET /api/config/bootstrap 与 POST /api/config/startup 均即时返回最新策略
    const bootstrapRes = await fetch(`${server.baseUrl}/api/config/bootstrap`);
    assert.equal(bootstrapRes.status, 200);
    const bootstrapJson = (await bootstrapRes.json()) as {
      success: boolean;
      data: { playbackSourceFallback?: PlaybackSourceFallbackPolicy };
    };
    assert.equal(bootstrapJson.success, true);
    assert.deepEqual(bootstrapJson.data.playbackSourceFallback, putJson.data);

    const startupRes = await fetch(`${server.baseUrl}/api/config/startup`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        device: {
          androidId: "test-android-device-001",
          deviceName: "Pixel 8",
          brand: "Google",
          model: "Pixel 8",
          osVersion: "14",
          sdkVersion: 34,
          appVersion: "3.0.3",
          appVersionCode: 544,
        },
      }),
    });
    assert.equal(startupRes.status, 200);
    const startupJson = (await startupRes.json()) as {
      success: boolean;
      data: { bootstrap: { playbackSourceFallback?: PlaybackSourceFallbackPolicy } };
    };
    assert.equal(startupJson.success, true);
    assert.deepEqual(startupJson.data.bootstrap.playbackSourceFallback, putJson.data);

    // 7. 关闭时保留已配置排序与参数
    const disableRes = await fetch(`${server.baseUrl}/api/admin/song-playback/source-fallback-policy`, {
      method: "PUT",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${adminToken}`,
      },
      body: JSON.stringify({
        rules: {
          kg: {
            ...nextRules.kg,
            enabled: false,
          },
        },
      }),
    });
    const disableJson = (await disableRes.json()) as { data: PlaybackSourceFallbackPolicy };
    assert.equal(disableJson.data.revision, 3);
    assert.equal(disableJson.data.rules.kg.enabled, false);
    assert.deepEqual(disableJson.data.rules.kg.sources, ["wy", "kw"]);

    // 8. 模拟重启：新建 configManager 从同一 SQLite 库重新 initialize()，恢复一致
    const reloadedManager = createConfigManager(getAppDb());
    await reloadedManager.initialize();
    const restored = getPlaybackSourceFallbackPolicy(reloadedManager);
    assert.deepEqual(restored, disableJson.data);
  } finally {
    await server.close();
  }
});
