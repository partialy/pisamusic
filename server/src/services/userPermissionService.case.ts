import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { rmSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import { configManager } from "../config/configManager";
import { deleteAdminUser } from "../db/adminUserStore";
import { initializeDatabase } from "../db/appDb";
import { acquireDownloadQuotaTx, SongDownloadPermissionDeniedError } from "../db/songDownloadStore";
import { createUser } from "../db/userStore";
import { readUserDownloadMode } from "../db/userPermissionStore";
import { executeAndroidStartup } from "./startupService";
import {
  getAdminUserPermissionsGlobal,
  getAdminUserPermissionsPage,
  getPublicUserPermissionsPayload,
  saveAdminBatchUserPermissions,
  saveAdminUserPermission,
  saveAdminUserPermissionsGlobal,
} from "./userPermissionService";
import { issueUserAuthToken } from "./userTokenService";

test("用户下载权限支持全局开关、单账号覆盖、双端启动裁剪、全音源/网盘拦截及删号清理", async () => {
  const file = path.resolve("data", `user-permissions-service-${randomUUID()}.db`);
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = file;
  const db = await initializeDatabase();
  try {
    await db.execute("UPDATE app_installation SET initialized_at = ? WHERE id = 1", [Date.now()]);
    await configManager.initialize();

    const userA = await createUser({
      email: `perm-a-${randomUUID().slice(0, 8)}@example.com`,
      username: "perm_user_a",
      passwordHash: "hash-a",
    });
    const userB = await createUser({
      email: `perm-b-${randomUUID().slice(0, 8)}@example.com`,
      username: "perm_user_b",
      passwordHash: "hash-b",
    });
    const tokenA = (await issueUserAuthToken(userA)).token;
    const tokenB = (await issueUserAuthToken(userB)).token;

    const devicePayload = {
      androidId: `aid-${randomUUID()}`,
      deviceName: "TestPhone",
      brand: "Test",
      model: "Model1",
      osVersion: "14",
      sdkVersion: 34,
      appVersion: "2.8.10",
      appVersionCode: 20810,
    };

    // 1. 默认全局开启
    const initialGlobal = await getAdminUserPermissionsGlobal();
    assert.equal(initialGlobal.downloadDefaultEnabled, true);
    assert.equal(initialGlobal.stats.totalUsers, 2);

    const startupGuestOpen = await executeAndroidStartup({
      rawBody: { device: devicePayload },
      clientIp: "127.0.0.1",
      bearerToken: "",
      absolutizeUrl: (u) => u,
    });
    assert.equal(startupGuestOpen.userPermissions.downloadEnabled, true);
    assert.equal(startupGuestOpen.bootstrap.userPermissions?.downloadEnabled, true);
    assert.equal(startupGuestOpen.bootstrap.musicSources?.sources.kg.capabilities.includes("download"), true);

    // 2. 全局一键关闭 -> 游客和未覆盖账号均禁止下载，且 startup 裁剪全部音源 download 能力
    await saveAdminUserPermissionsGlobal({ downloadDefaultEnabled: false });
    const startupGuestClosed = await executeAndroidStartup({
      rawBody: { device: devicePayload },
      clientIp: "127.0.0.1",
      bearerToken: "",
      absolutizeUrl: (u) => u,
    });
    assert.equal(startupGuestClosed.userPermissions.downloadEnabled, false);
    assert.equal(
      Object.values(startupGuestClosed.bootstrap.musicSources?.sources ?? {}).some((s) => s.capabilities.includes("download")),
      false,
    );

    const startupBClosed = await executeAndroidStartup({
      rawBody: { device: devicePayload },
      clientIp: "127.0.0.1",
      bearerToken: tokenB,
      absolutizeUrl: (u) => u,
    });
    assert.equal(startupBClosed.userPermissions.downloadEnabled, false);

    // 3. 单账号 A 设为 allow -> 覆盖全局关闭，且不污染共享配置
    await saveAdminUserPermission(userA.id, { downloadMode: "allow", remark: "白名单测试" });
    const startupAAllowed = await executeAndroidStartup({
      rawBody: { device: devicePayload },
      clientIp: "127.0.0.1",
      bearerToken: tokenA,
      absolutizeUrl: (u) => u,
    });
    assert.equal(startupAAllowed.userPermissions.downloadEnabled, true);
    assert.equal(startupAAllowed.bootstrap.musicSources?.sources.kg.capabilities.includes("download"), true);

    const payloadGuest = await getPublicUserPermissionsPayload(null);
    assert.equal(payloadGuest.downloadEnabled, false);
    assert.equal(payloadGuest.musicSources?.sources.kg.capabilities.includes("download"), false);

    // 4. 全局一键开启 -> 保留已有单独配置；同时把 B 设为 deny 验证单独禁止优先
    await saveAdminUserPermission(userB.id, { downloadMode: "deny", remark: "限制下载" });
    const reopenedGlobal = await saveAdminUserPermissionsGlobal({ downloadDefaultEnabled: true });
    assert.equal(reopenedGlobal.downloadDefaultEnabled, true);
    assert.equal(reopenedGlobal.stats.allowCount, 1);
    assert.equal(reopenedGlobal.stats.denyCount, 1);

    const startupBDenied = await executeAndroidStartup({
      rawBody: { device: devicePayload },
      clientIp: "127.0.0.1",
      bearerToken: tokenB,
      absolutizeUrl: (u) => u,
    });
    assert.equal(startupBDenied.userPermissions.downloadEnabled, false);
    assert.equal(startupBDenied.bootstrap.musicSources?.sources.kg.capabilities.includes("download"), false);

    // 5. /acquire 事务内针对 kg 和 cloud 均做最终权限拦截
    await assert.rejects(
      acquireDownloadQuotaTx({
        clientBatchId: `batch-deny-kg-${randomUUID().slice(0, 8)}`,
        subjectType: "user",
        subjectKey: userB.id,
        userId: userB.id,
        deviceKind: "android",
        deviceId: startupBDenied.device.id,
        platform: "android",
        clientIp: "127.0.0.1",
        items: [
          {
            source: "kg",
            songId: "kg-1",
            name: "测试曲目",
            singer: "歌手",
            album: "",
            cover: "",
            durationMs: 180000,
            qualityKey: "kg:128",
          },
        ],
      }),
      (err: unknown) => err instanceof SongDownloadPermissionDeniedError,
    );

    await assert.rejects(
      acquireDownloadQuotaTx({
        clientBatchId: `batch-deny-cloud-${randomUUID().slice(0, 8)}`,
        subjectType: "user",
        subjectKey: userB.id,
        userId: userB.id,
        deviceKind: "android",
        deviceId: startupBDenied.device.id,
        platform: "android",
        clientIp: "127.0.0.1",
        items: [
          {
            source: "cloud",
            songId: "cloud-1",
            name: "网盘曲目",
            singer: "歌手",
            album: "",
            cover: "",
            durationMs: 180000,
            qualityKey: "cloud:default",
          },
        ],
      }),
      (err: unknown) => err instanceof SongDownloadPermissionDeniedError,
    );

    const allowedAcquire = await acquireDownloadQuotaTx({
      clientBatchId: `batch-allow-cloud-${randomUUID().slice(0, 8)}`,
      subjectType: "user",
      subjectKey: userA.id,
      userId: userA.id,
      deviceKind: "android",
      deviceId: startupAAllowed.device.id,
      platform: "android",
      clientIp: "127.0.0.1",
      items: [
        {
          source: "cloud",
          songId: "cloud-2",
          name: "网盘曲目2",
          singer: "歌手",
          album: "",
          cover: "",
          durationMs: 180000,
          qualityKey: "cloud:default",
        },
      ],
    });
    assert.equal(allowedAcquire.allowed, true);

    // 6. 分页查询、批量恢复跟随全局及删号清理
    const deniedPage = await getAdminUserPermissionsPage({ mode: "deny", effective: "disabled" });
    assert.equal(deniedPage.total, 1);
    assert.equal(deniedPage.list[0]?.userId, userB.id);

    const batchRes = await saveAdminBatchUserPermissions({
      userIds: [userA.id],
      downloadMode: "inherit",
    });
    assert.equal(batchRes.updatedCount, 1);
    assert.equal(await readUserDownloadMode(userA.id), "inherit");

    await deleteAdminUser(userB.id);
    assert.equal(await readUserDownloadMode(userB.id), "inherit");
  } finally {
    await db.close();
    for (const suffix of ["", "-wal", "-shm"]) rmSync(file + suffix, { force: true });
  }
});
