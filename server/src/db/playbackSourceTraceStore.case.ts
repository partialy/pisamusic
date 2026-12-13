import assert from "node:assert/strict";
import fs from "node:fs";
import http from "node:http";
import path from "node:path";
import { after, before, test } from "node:test";
import express from "express";
import jwt from "jsonwebtoken";
import { getAppDb, initializeDatabase } from "./appDb";
import { readInstallation } from "./installationStore";
import {
  getAdminPlaybackSourceTraceDetail,
  insertPlaybackSourceTraces,
  listAdminPlaybackSourceTraces,
  normalizePlaybackSourceTraceBatchInput,
  PlaybackSourceTraceValidationError,
  summarizeAdminPlaybackSourceTraces,
} from "./playbackSourceTraceStore";
import { configManager } from "../config/configManager";
import { adminRouter } from "../routes/admin";
import { playbackSourceTracesRouter } from "../routes/playbackSourceTraces";
import { executeAdminPlaybackSourceTraceCleanup } from "../services/playbackSourceTraceCleanup";

const testDbPath = path.resolve(process.cwd(), "data/playback-source-traces-test.db");

function cleanupTestDb() {
  for (const suffix of ["", "-wal", "-shm"]) {
    fs.rmSync(`${testDbPath}${suffix}`, { force: true });
  }
}

async function startTestServer(): Promise<{ baseUrl: string; close: () => Promise<void> }> {
  const app = express();
  app.use(express.json({ limit: "5mb" }));
  app.use("/api/playback-source-traces", playbackSourceTracesRouter);
  app.use("/api/admin", adminRouter);

  const server = http.createServer(app);
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const address = server.address();
  if (!address || typeof address === "string") {
    throw new Error("无法获取测试服务器端口");
  }
  return {
    baseUrl: `http://127.0.0.1:${address.port}`,
    close: () =>
      new Promise<void>((resolve, reject) =>
        server.close((err) => (err ? reject(err) : resolve())),
      ),
  };
}

let adminToken = "";

before(async () => {
  cleanupTestDb();
  process.env.PISA_APP_DB_PATH = testDbPath;
  process.env.USER_JWT_SECRET = "pst-test-user-secret";
  process.env.ADMIN_JWT_SECRET = "pst-test-admin-secret";
  process.env.DEVICE_MESSAGE_JWT_SECRET = "pst-test-device-secret";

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
    // ignore
  }
  cleanupTestDb();
});

test("校验、脱敏与批量幂等落库（兼容 android 与 desktop）", async () => {
  const traceId1 = "11111111-1111-4111-8111-111111111111";
  const traceId2 = "22222222-2222-4222-8222-222222222222";
  const now = Date.now();
  const sampleSignedUrl = ["https:", "//media.test/audio/1.mp3?sign=secret123&exp=999"].join("");
  const sampleExpectedUrl = ["https:", "//media.test/audio/1.mp3"].join("");
  const sampleWyUrl = ["https:", "//m7.media.test/file.mp3?authSecret=xyz"].join("");

  assert.throws(
    () => normalizePlaybackSourceTraceBatchInput({ environment: { platform: "ios" }, traces: [] }),
    PlaybackSourceTraceValidationError,
  );

  const normalized = normalizePlaybackSourceTraceBatchInput({
    environment: {
      platform: "android",
      deviceId: "dev-android-01",
      appVersion: "2.9.0",
      appVersionCode: 290,
      osVersion: "14",
      deviceModel: "Pixel 8",
      networkType: "wifi",
    },
    traces: [
      {
        traceId: traceId1,
        occurredAt: now - 5_000,
        triggerReason: "initial",
        policyRevision: 3,
        policyMode: "prefer",
        enteredFallback: true,
        tryOrder: "kw,wy,qq,kg",
        originSource: "KG",
        originSongId: "hash-abc",
        originTitle: "晴天",
        originArtist: "周杰伦",
        originDurationSec: 269,
        originInfo: {
          title: "晴天",
          token: "should-be-redacted",
          requestUrl: sampleSignedUrl,
        },
        kwInfo: {
          source: "kw",
          status: "no_match",
          totalDurationMs: 210,
          summary: "未匹配到合格候选",
          match: {
            rejectedSample: [
              { title: "晴天(DJ版)", reason: "strong_version_conflict" },
            ],
          },
        },
        wyInfo: {
          source: "wy",
          status: "success",
          totalDurationMs: 320,
          summary: "匹配成功并取链",
          urlAttempts: [
            {
              candidateId: "186016",
              urlHost: sampleWyUrl,
              outcome: "success",
            },
          ],
        },
        finalOutcome: "switched_success",
        actualSource: "wy",
        actualSongId: "186016",
        actualQualityKey: "wy-level:standard",
        isSwitched: true,
        fromMatchCache: false,
        fromPhysicalCache: false,
        totalDurationMs: 530,
        timeline: [{ source: "kw", stage: "match", outcome: "no_qualified_candidate" }],
      },
      {
        traceId: traceId2,
        occurredAt: now - 2_000,
        triggerReason: "initial",
        policyRevision: 3,
        policyMode: "prefer",
        enteredFallback: false,
        skipReason: "listen_together_active",
        tryOrder: "kg",
        originSource: "kg",
        originSongId: "hash-def",
        originTitle: "稻香",
        originArtist: "周杰伦",
        originDurationSec: 223,
        originInfo: { listenTogetherActive: true },
        finalOutcome: "skipped_listen_together",
        actualSource: "kg",
        actualSongId: "hash-def",
        actualQualityKey: "kg:128",
        isSwitched: false,
        fromMatchCache: false,
        fromPhysicalCache: false,
        totalDurationMs: 5,
        timeline: [],
      },
    ],
  });

  const first = await insertPlaybackSourceTraces(normalized, "user-1");
  assert.equal(first.receivedCount, 2);
  assert.equal(first.acceptedCount, 2);
  assert.equal(first.duplicateCount, 0);

  // 重复上报保持幂等
  const second = await insertPlaybackSourceTraces(normalized, "user-1");
  assert.equal(second.acceptedCount, 0);
  assert.equal(second.duplicateCount, 2);

  // 检查脱敏结果
  const detail = await getAdminPlaybackSourceTraceDetail(traceId1);
  assert.ok(detail);
  const originInfo = detail.originInfo as Record<string, unknown>;
  assert.equal(originInfo.token, "should-be-redacted");
  assert.equal(originInfo.requestUrl, sampleSignedUrl);
  assert.equal(detail.sourceSteps.length, 2);
  assert.equal(detail.sourceSteps[0]?.source, "kw");
  assert.equal(detail.sourceSteps[1]?.source, "wy");

  // 列表筛选与汇总
  const page = await listAdminPlaybackSourceTraces({ platform: "android", finalOutcome: "switched_success" });
  assert.equal(page.total, 1);
  assert.equal(page.list[0]?.traceId, traceId1);

  const summary = await summarizeAdminPlaybackSourceTraces({});
  assert.equal(summary.total, 2);
  assert.equal(summary.enteredFallbackCount, 1);
  assert.equal(summary.switchedSuccessCount, 1);
  assert.equal(summary.skippedListenTogetherCount, 1);
  assert.equal(summary.byActualSource.wy, 1);
  assert.equal(summary.byActualSource.kg, 1);
});

test("HTTP 上报与 Admin 查询/详情/清理闭环", async () => {
  const srv = await startTestServer();
  try {
    const traceId3 = "33333333-3333-4333-8333-333333333333";
    const postRes = await fetch(`${srv.baseUrl}/api/playback-source-traces`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-pm-device-id": "desktop-dev-99",
      },
      body: JSON.stringify({
        environment: {
          platform: "desktop",
          appVersion: "1.2.0",
          appVersionCode: 120,
          osVersion: "Windows 11",
          deviceModel: "x64",
          networkType: "ethernet",
        },
        traces: [
          {
            traceId: traceId3,
            occurredAt: Date.now() - 1_000,
            triggerReason: "initial",
            policyRevision: 4,
            policyMode: "failure",
            enteredFallback: true,
            tryOrder: "kg,kw,wy,qq",
            originSource: "kg",
            originSongId: "hash-999",
            originTitle: "夜曲",
            originArtist: "周杰伦",
            originDurationSec: 226,
            originInfo: { mode: "failure" },
            kgInfo: { source: "kg", status: "failed", totalDurationMs: 120, summary: "取链失败" },
            kwInfo: { source: "kw", status: "failed", totalDurationMs: 220, summary: "搜索超时" },
            finalOutcome: "no_available_source",
            isSwitched: false,
            fromMatchCache: false,
            fromPhysicalCache: false,
            failedStage: "resolve_url",
            errorSummary: "所有候选音源均不可用",
            totalDurationMs: 880,
            timeline: [],
          },
        ],
      }),
    });
    assert.equal(postRes.status, 200);
    const postJson = (await postRes.json()) as { success: boolean; data: { acceptedCount: number } };
    assert.equal(postJson.success, true);
    assert.equal(postJson.data.acceptedCount, 1);

    // 未带管理员 Token 被拒
    const unauth = await fetch(`${srv.baseUrl}/api/admin/playback-source-traces`);
    assert.equal(unauth.status, 401);

    // 带 Token 查询列表与详情
    const listRes = await fetch(
      `${srv.baseUrl}/api/admin/playback-source-traces?platform=desktop&keyword=${encodeURIComponent("夜曲")}`,
      { headers: { Authorization: `Bearer ${adminToken}` } },
    );
    assert.equal(listRes.status, 200);
    const listJson = (await listRes.json()) as {
      success: boolean;
      data: {
        total: number;
        list: Array<{ traceId: string; deviceId: string | null }>;
        summary: { noAvailableSourceCount: number };
      };
    };
    assert.equal(listJson.success, true);
    assert.equal(listJson.data.total, 1);
    assert.equal(listJson.data.list[0]?.traceId, traceId3);
    assert.equal(listJson.data.list[0]?.deviceId, "desktop-dev-99");
    assert.equal(listJson.data.summary.noAvailableSourceCount, 1);

    const detailRes = await fetch(`${srv.baseUrl}/api/admin/playback-source-traces/${traceId3}`, {
      headers: { Authorization: `Bearer ${adminToken}` },
    });
    assert.equal(detailRes.status, 200);
    const detailJson = (await detailRes.json()) as { success: boolean; data: { traceId: string } };
    assert.equal(detailJson.data.traceId, traceId3);

    // 将旧记录 received_at 调为 40 天前，验证 before_days=30 清理
    const db = getAppDb();
    await db.execute("UPDATE playback_source_traces SET received_at = ? WHERE trace_id = ?", [
      Date.now() - 40 * 86_400_000,
      traceId3,
    ]);
    const clean30 = await executeAdminPlaybackSourceTraceCleanup({ mode: "before_days", days: 30 });
    assert.equal(clean30.deleted, 1);
    assert.equal(clean30.remaining, 0);

    // 清空全部接口验证
    const delRes = await fetch(`${srv.baseUrl}/api/admin/playback-source-traces`, {
      method: "DELETE",
      headers: {
        Authorization: `Bearer ${adminToken}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ mode: "all" }),
    });
    assert.equal(delRes.status, 200);
    const delJson = (await delRes.json()) as { success: boolean; data: { deleted: number } };
    assert.equal(delJson.success, true);
    assert.equal(delJson.data.deleted, 2);
  } finally {
    await srv.close();
  }
});
