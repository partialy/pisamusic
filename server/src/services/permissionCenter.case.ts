import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";
import { DatabaseSync } from "node:sqlite";
import type { Request, Response } from "express";
import type { Server } from "socket.io";
import {
  getAccessPolicyDefaults,
  getVipAccessPolicy,
  PERMISSION_DENIED_MESSAGE,
  PERMISSION_MODULE_KEYS,
} from "../config/accessPolicy";
import { configManager } from "../config/configManager";
import { getPlaybackQualityPolicy } from "../config/playbackQualityPolicy";
import { initializeDatabase } from "../db/appDb";
import { readAppConfig } from "../db/configStore";
import { SqliteClient } from "../db/core/sqliteClient";
import type { DbClient } from "../db/core/types";
import { deleteRoom, removeUserSocket } from "../db/listenTogetherStore";
import { upgradeMysqlUserPermissionV58, upgradeSqliteUserPermissionV58 } from "../db/schema/userPermissionV58Migration";
import { MYSQL_TABLES } from "../db/schema/mysql/tables";
import { acquireDownloadQuotaTx, SongDownloadPermissionDeniedError } from "../db/songDownloadStore";
import { resolveUserPermissions } from "../db/userPermissionStore";
import { createUser, readUserById, toPublicUser, writeUserAccountRestriction } from "../db/userStore";
import { requireModulePermission } from "../middleware/requireModulePermission";
import { listenTogetherClientEvents } from "../realtime/listenTogether/listenTogetherEvents";
import { accountSocketRoom, initListenTogetherPublisher } from "../realtime/listenTogether/listenTogetherPublisher";
import { registerListenTogetherSocket } from "../realtime/listenTogether/listenTogetherSocket";
import { userFromPublicUser } from "../realtime/listenTogether/listenTogetherTypes";
import type { AuthedRealtimeSocket } from "../realtime/socketTypes";
import { createListenTogetherRoom, joinListenTogetherRoom } from "./listenTogetherService";
import { readSidebarMenuForUser } from "./sidebarMenuService";
import { queryCurrentSongDownloadQuota } from "./songDownloadService";
import { executeAndroidStartup } from "./startupService";
import {
  applyUserPermissionsToBootstrap,
  getAdminPermissionPolicies,
  getAdminUserPermissionDetail,
  getAdminUserPermissionsPage,
  getPublicUserPermissionsPayload,
  saveAdminBatchPermissionTarget,
  saveAdminPermissionDefaults,
  saveAdminPermissionVip,
  saveAdminUserPermissionBundle,
  UserPermissionValidationError,
} from "./userPermissionService";
import { issueUserAuthToken } from "./userTokenService";

function deepFreeze<T>(value: T): T {
  if (value === null || typeof value !== "object") return value;
  Object.freeze(value);
  for (const prop of Object.values(value as Record<string, unknown>)) {
    deepFreeze(prop);
  }
  return value;
}

let sharedFolder = "";
let sharedDb: Awaited<ReturnType<typeof initializeDatabase>> | null = null;

async function ensureSharedDb() {
  if (!sharedDb) {
    sharedFolder = fs.mkdtempSync(path.join(os.tmpdir(), "pisa-perm-center-"));
    process.env.DB_TYPE = "SQLITE";
    process.env.PISA_APP_DB_PATH = path.join(sharedFolder, "fixture.db");
    sharedDb = await initializeDatabase();
    await sharedDb.execute("UPDATE app_installation SET initialized_at = ? WHERE id = 1", [Date.now()]);
    await configManager.initialize();
  }
  return sharedDb;
}

async function resetSharedState(db: Awaited<ReturnType<typeof initializeDatabase>>) {
  await db.execute("PRAGMA foreign_keys = OFF");
  try {
    const tables = await db.query<{ name: string }>(
      "SELECT name FROM sqlite_master WHERE type = 'table' AND (name LIKE 'song_download_%' OR name IN ('user_permissions', 'users', 'runtime_configs', 'im_settings', 'sidebar_menu_config'))",
    );
    for (const t of tables) {
      await db.execute(`DELETE FROM "${t.name}"`);
    }
  } finally {
    await db.execute("PRAGMA foreign_keys = ON");
  }
  await configManager.initialize();
}

test.after(async () => {
  if (sharedDb) {
    await sharedDb.close();
    sharedDb = null;
  }
  if (sharedFolder) {
    fs.rmSync(sharedFolder, { recursive: true, force: true });
    sharedFolder = "";
  }
});

async function withTempDb<T>(fn: (db: Awaited<ReturnType<typeof initializeDatabase>>) => Promise<T>): Promise<T> {
  const db = await ensureSharedDb();
  await resetSharedState(db);
  return await fn(db);
}

test("1. 基础默认与 VIP 特权默认值、校验及旧配置键同步", async () => {
  await withTempDb(async () => {
    const initial = await getAdminPermissionPolicies();
    assert.equal(initial.defaults.core.play, true);
    assert.equal(initial.defaults.core.download, true);
    assert.equal(initial.defaults.core.nonVipFreePlaybackQuality, true);
    assert.equal(initial.defaults.modules.kl_auto, false);
    assert.equal(initial.defaults.modules.contact_author, false);
    assert.equal(initial.defaults.modules.cloud_music, true);

    // VIP 特权默认全关
    assert.equal(initial.vip.allowUnrestrictedPlaybackQuality, false);
    assert.equal(initial.vip.allowBypassPlaybackFallback, false);
    assert.equal(initial.vip.allowBypassDownloadFallback, false);
    assert.equal(initial.vip.allowBypassDailyHardLimit, false);
    assert.equal(initial.vip.allowBypassDeviceQuota, false);
    assert.equal(initial.vip.allowOverrideUserPlaybackDownloadDeny, false);

    // 保存基础默认同步旧键（下载默认开关 + 反向最低档播放路由）
    const saved = await saveAdminPermissionDefaults({
      core: { play: true, download: false, nonVipFreePlaybackQuality: false },
      modules: { ...initial.defaults.modules, kl_auto: true },
    });
    assert.equal(saved.defaults.core.download, false);
    assert.equal(saved.defaults.core.nonVipFreePlaybackQuality, false);
    assert.equal(configManager.get<boolean>("userPermission.downloadDefaultEnabled", true), false);
    assert.equal(getPlaybackQualityPolicy().lowestQualityRouteEnabled, true);
    assert.equal(getAccessPolicyDefaults().modules.kl_auto, true);

    // 非法模块 key 校验失败
    await assert.rejects(
      saveAdminPermissionDefaults({
        core: { play: true, download: true, nonVipFreePlaybackQuality: true },
        modules: { unknown_module: true },
      }),
      (err: unknown) => err instanceof UserPermissionValidationError && err.statusCode === 400,
    );

    // VIP 开关保存与校验
    const vipSaved = await saveAdminPermissionVip({
      allowUnrestrictedPlaybackQuality: true,
      allowBypassPlaybackFallback: true,
      allowBypassDownloadFallback: false,
      allowBypassDailyHardLimit: false,
      allowBypassDeviceQuota: false,
      allowOverrideUserPlaybackDownloadDeny: true,
    });
    assert.equal(vipSaved.vip.allowUnrestrictedPlaybackQuality, true);
    assert.equal(getVipAccessPolicy().allowOverrideUserPlaybackDownloadDeny, true);
  });
});

test("存量开关和自动初始化的权限配置兼容，首次保存后以权限中心为准", async () => {
  await withTempDb(async (db) => {
    await db.execute("INSERT INTO im_settings (id, enabled) VALUES (1, 1)");
    await db.execute("INSERT INTO sidebar_menu_config (id, config_json, updated_at) VALUES (1, ?, 0)", [
      JSON.stringify({ builtinItems: [
        { key: "firefly", enabled: false },
        { key: "kl_auto", enabled: true },
        { key: "contact_author", enabled: false },
      ] }),
    ]);
    for (const [key, value] of [
      ["userPermission.downloadDefaultEnabled", false],
      ["songPlayback.lowestQualityRouteEnabled", true],
      ["checkin.config", { enabled: false }],
    ] as const) {
      await db.execute("UPDATE runtime_configs SET value_json = ? WHERE `key` = ?", [JSON.stringify(value), key]);
    }
    for (const removeAutoSeed of [false, true]) {
      if (removeAutoSeed) await db.execute("DELETE FROM runtime_configs WHERE `key` = 'userPermission.defaults'");
      await configManager.initialize();
      const defaults = getAccessPolicyDefaults();
      assert.equal(defaults.revision, 1);
      assert.deepEqual(defaults.core, { play: true, download: false, nonVipFreePlaybackQuality: false });
      assert.equal(defaults.modules.checkin, false);
      assert.equal(defaults.modules.firefly, false);
      assert.equal(defaults.modules.kl_auto, true);
      assert.equal(defaults.modules.contact_author, true);
      const menu = await readSidebarMenuForUser(null, (url) => url, 3);
      assert.equal(menu.builtinItems?.find(({ key }) => key === "contact_author")?.enabled, false);
      assert.equal(menu.builtinItems?.find(({ key }) => key === "kl_auto")?.enabled, true);
    }

    const defaults = getAccessPolicyDefaults();
    await saveAdminPermissionDefaults({
      core: { ...defaults.core, download: true },
      modules: { ...defaults.modules, contact_author: false, kl_auto: false, firefly: true },
    });
    await configManager.initialize();
    const saved = getAccessPolicyDefaults();
    assert.equal(saved.core.download, true);
    assert.equal(saved.modules.contact_author, false);
    assert.equal(saved.modules.kl_auto, false);
    assert.equal(saved.modules.firefly, true);
  });
});

test("MySQL V58 从已建可空列继续回填，并保留已有权限", async () => {
  const table = MYSQL_TABLES.find(({ name }) => name === "user_permissions")!;
  const fingerprint = "fixture-v58";
  let status = "failed";
  let nullable = "YES";
  const stored: Array<string | null> = [null, '{"kl_auto":"allow"}'];
  const client = {
    async queryOne() {
      return { status, task_id: "upgrade-v58-user-permissions-center", fingerprint, created_objects_json: '["user_permissions"]' };
    },
    async query() {
      return [{ name: "play_mode", nullable: "NO" }, { name: "module_modes_json", nullable }];
    },
    async execute(sql: string) {
      assert.doesNotMatch(sql, /ADD COLUMN/);
      if (sql.includes("status='applying'")) status = "applying";
      if (sql.includes("SET `module_modes_json` = '{}'")) stored[0] ??= "{}";
      if (sql.includes("MODIFY COLUMN")) {
        assert.ok(stored.every((value) => value !== null));
        nullable = "NO";
      }
      if (sql.includes("status='applied'")) status = "applied";
      return { affectedRows: 1 };
    },
  } as unknown as DbClient;
  await upgradeMysqlUserPermissionV58(client, fingerprint, async () => assert.equal(nullable, "NO"), table);
  assert.equal(status, "applied");
  assert.deepEqual(stored, ["{}", '{"kl_auto":"allow"}']);
});

test("2. 三层裁决优先级矩阵：封禁 > 单用户三态 > VIP动态特权(仅播/下) > 基础默认", async () => {
  await withTempDb(async (db) => {
    const now = Date.now();
    const vipUser = await createUser({
      email: "vip@example.invalid",
      username: "vip_matrix_user",
      passwordHash: "hash",
    });
    const normalUser = await createUser({
      email: "normal@example.invalid",
      username: "normal_matrix_user",
      passwordHash: "hash",
    });
    await db.execute("UPDATE users SET vip_enabled = 1, vip_expires_at = ?, vip_level = 2 WHERE id = ?", [
      now + 3600_000,
      vipUser.id,
    ]);

    // 关闭全局播放/下载/kl_auto，打开 VIP 豁免用户级播放/下载禁用
    const initial = getAccessPolicyDefaults();
    await saveAdminPermissionDefaults({
      core: { play: false, download: false, nonVipFreePlaybackQuality: false },
      modules: { ...initial.modules, kl_auto: false, listen_together: true },
    });
    await saveAdminPermissionVip({
      allowUnrestrictedPlaybackQuality: true,
      allowBypassPlaybackFallback: true,
      allowBypassDownloadFallback: true,
      allowBypassDailyHardLimit: true,
      allowBypassDeviceQuota: true,
      allowOverrideUserPlaybackDownloadDeny: true,
    });

    // 给 VIP 单用户禁用 play、download 和 listen_together
    await saveAdminUserPermissionBundle(vipUser.id, {
      playMode: "deny",
      downloadMode: "deny",
      moduleModes: { listen_together: "deny" },
      remark: "测试VIP豁免边界",
    });

    // VIP 有效时：播放与下载被 VIP 豁免放行，但 13 项原生页面/功能（listen_together、kl_auto）绝不被 VIP 豁免
    const vipResolved = await resolveUserPermissions(vipUser.id, db, now);
    assert.equal(vipResolved.playEnabled, true);
    assert.equal(vipResolved.downloadEnabled, true);
    assert.equal(vipResolved.modules.listen_together, false);
    assert.equal(vipResolved.modules.kl_auto, false);
    assert.equal(vipResolved.vipPrivileges.unrestrictedPlaybackQuality, true);

    // VIP 过期毫秒级自动失效（不写用户表）
    const vipExpiredResolved = await resolveUserPermissions(vipUser.id, db, now + 3600_001);
    assert.equal(vipExpiredResolved.playEnabled, false);
    assert.equal(vipExpiredResolved.downloadEnabled, false);
    assert.equal(vipExpiredResolved.vipPrivileges.unrestrictedPlaybackQuality, false);

    // 账号封禁最高优先级：即使 VIP 有效且全特权开启，封禁后全部阻断
    await writeUserAccountRestriction(vipUser.id, { accountStatus: "banned", banExpiresAt: now + 60_000 });
    const bannedResolved = await resolveUserPermissions(vipUser.id, db, now);
    assert.equal(bannedResolved.playEnabled, false);
    assert.equal(bannedResolved.downloadEnabled, false);
    assert.equal(bannedResolved.vipPrivileges.unrestrictedPlaybackQuality, false);
    for (const key of PERMISSION_MODULE_KEYS) {
      assert.equal(bannedResolved.modules[key], false);
    }

    // 临时封禁到期后自动恢复
    const unbannedAfterExpiry = await resolveUserPermissions(vipUser.id, db, now + 61_000);
    assert.equal(unbannedAfterExpiry.playEnabled, true);
    assert.equal(unbannedAfterExpiry.modules.cloud_music, true);

    // 普通用户单独放行 kl_auto 与 play，不受全局关闭影响；游客跟随基础默认
    await saveAdminUserPermissionBundle(normalUser.id, {
      playMode: "allow",
      downloadMode: "inherit",
      moduleModes: { kl_auto: "allow" },
    });
    const normalResolved = await resolveUserPermissions(normalUser.id, db, now);
    assert.equal(normalResolved.playEnabled, true);
    assert.equal(normalResolved.downloadEnabled, false);
    assert.equal(normalResolved.modules.kl_auto, true);

    const guestResolved = await resolveUserPermissions(null, db, now);
    assert.equal(guestResolved.playEnabled, false);
    assert.equal(guestResolved.downloadEnabled, false);
    assert.equal(guestResolved.modules.kl_auto, false);
  });
});

test("3. 空行自动清理、批量单目标更新与多维筛选", async () => {
  await withTempDb(async (db) => {
    const u1 = await createUser({ email: "b1@example.invalid", username: "batch_u1", passwordHash: "h" });
    const u2 = await createUser({ email: "b2@example.invalid", username: "batch_u2", passwordHash: "h" });

    await saveAdminUserPermissionBundle(u1.id, {
      playMode: "deny",
      downloadMode: "inherit",
      moduleModes: { kl_auto: "allow", feedback: "deny" },
      remark: "初始备注",
    });

    // 批量仅修改 kl_auto -> inherit，不破坏 u1 的 playMode 与 feedback
    const batchRes = await saveAdminBatchPermissionTarget({
      userIds: [u1.id, u2.id, "non-existent-id"],
      targetKey: "kl_auto",
      mode: "allow",
      remark: "灰度放行",
    });
    assert.equal(batchRes.updatedCount, 2);
    assert.deepEqual(batchRes.skippedIds, ["non-existent-id"]);

    const u1Detail = await getAdminUserPermissionDetail(u1.id);
    assert.equal(u1Detail.playMode, "deny");
    assert.equal(u1Detail.moduleModes.feedback, "deny");
    assert.equal(u1Detail.moduleModes.kl_auto, "allow");
    assert.equal(u1Detail.effectiveModules.kl_auto.source, "allow");

    // 多维筛选：按 targetKey = kl_auto 查到 2 人，按 targetKey = feedback 仅查到 u1
    const pageKl = await getAdminUserPermissionsPage({ scope: "override", targetKey: "kl_auto" });
    assert.equal(pageKl.total, 2);
    const klFirst = await getAdminUserPermissionsPage({ scope: "override", targetKey: "kl_auto", limit: 1 });
    const klNext = await getAdminUserPermissionsPage({ scope: "override", targetKey: "kl_auto", offset: 1, limit: 1 });
    assert.equal(klFirst.total, 2);
    assert.deepEqual([...klFirst.list, ...klNext.list], pageKl.list);
    assert.equal(batchRes.stats.overrideCount, 2);
    assert.equal(batchRes.stats.allowCount, 2);
    assert.equal(batchRes.stats.denyCount, 2);
    const pageFb = await getAdminUserPermissionsPage({ scope: "deny", targetKey: "feedback" });
    assert.equal(pageFb.total, 1);
    assert.equal(pageFb.list[0]?.userId, u1.id);

    // 全部重置为 inherit 时，自动删除 user_permissions 表记录
    await saveAdminUserPermissionBundle(u1.id, {
      playMode: "inherit",
      downloadMode: "inherit",
      moduleModes: {},
      remark: "",
    });
    const row = await db.queryOne("SELECT user_id FROM user_permissions WHERE user_id = ?", [u1.id]);
    assert.equal(row, null);
  });
});

test("一起听关闭时撤销房间内普通账号并继续允许单独放行账号", async () => {
  await withTempDb(async () => {
    const host = toPublicUser(await createUser({ email: "host@example.invalid", username: "listen_host", passwordHash: "h" }));
    const allowed = toPublicUser(await createUser({ email: "allowed@example.invalid", username: "listen_allowed", passwordHash: "h" }));
    await saveAdminUserPermissionBundle(allowed.id, { moduleModes: { listen_together: "allow" } });

    const disconnected: string[] = [];
    const io = {
      in: (key: string) => ({ disconnectSockets: () => disconnected.push(key) }),
    } as unknown as Server;
    initListenTogetherPublisher(io);

    function packetFixture(userId: string) {
      let middleware!: (packet: unknown[], next: () => void) => Promise<void>;
      const socket = {
        id: userId,
        connected: true,
        data: { user: { userId } },
        use: (hook: typeof middleware) => { middleware = hook; },
        on: () => {},
      } as unknown as AuthedRealtimeSocket;
      registerListenTogetherSocket(io, socket);
      return async (event: string) => {
        let result: unknown;
        await middleware([event, {}, (ack: unknown) => { result = ack; }], () => { result = "accepted"; });
        return result;
      };
    }
    const hostPacket = packetFixture(host.id);
    const allowedPacket = packetFixture(allowed.id);
    const room = await createListenTogetherRoom(host, { roomName: "权限回归" });
    try {
      await joinListenTogetherRoom(userFromPublicUser(allowed), room.roomId);
      assert.equal(await hostPacket(listenTogetherClientEvents.play), "accepted");
      const defaults = getAccessPolicyDefaults();
      await saveAdminPermissionDefaults({ core: defaults.core, modules: { ...defaults.modules, listen_together: false } });
      assert.deepEqual(disconnected, [accountSocketRoom(host.id)]);
      assert.deepEqual(await hostPacket(listenTogetherClientEvents.queue), {
        success: false, code: 403, msg: PERMISSION_DENIED_MESSAGE, errorMsg: "NO_PERMISSION", data: null,
      });
      assert.equal(await allowedPacket(listenTogetherClientEvents.play), "accepted");
      assert.equal(await hostPacket(listenTogetherClientEvents.leave), "accepted");
    } finally {
      deleteRoom(room.roomId);
      removeUserSocket(host.id, host.id);
      removeUserSocket(allowed.id, allowed.id);
      initListenTogetherPublisher(null);
    }
  });
});

test("4. Bootstrap 单次投影绝不修改冻结共享配置，且正确投影播放/下载/音质路由/换源", async () => {
  await withTempDb(async () => {
    const defaults = getAccessPolicyDefaults();
    await saveAdminPermissionDefaults({
      core: { play: true, download: true, nonVipFreePlaybackQuality: false },
      modules: defaults.modules,
    });

    const cfg = await readAppConfig();
    const frozenBootstrap = deepFreeze({
      ...cfg.bootstrap,
      playbackSourceFallback: {
        schemaVersion: 1 as const,
        revision: 2,
        rules: {
          kg: {
            enabled: true,
            mode: "prefer" as const,
            sources: ["kw", "wy", "qq"] as ("kg-lite" | "kw" | "wy" | "qq")[],
            minMatchScore: 0.85,
            maxDurationDiffSec: 5,
            searchLimit: 10,
            matchCacheTtlSec: 604800,
            negativeCacheTtlSec: 600,
          },
        },
      },
    });

    // 场景 A：禁播 + 禁下载 -> 剥离全部音源 play & download，原冻结对象不受影响
    const deniedProjected = applyUserPermissionsToBootstrap(frozenBootstrap, {
      playEnabled: false,
      downloadEnabled: false,
      vipPrivileges: {
        unrestrictedPlaybackQuality: false,
        bypassPlaybackFallback: false,
        bypassDownloadFallback: false,
        bypassDailyHardLimit: false,
        bypassDeviceQuota: false,
      },
    });
    assert.equal(
      Object.values(deniedProjected.musicSources?.sources ?? {}).some(
        (s) => s.capabilities.includes("play") || s.capabilities.includes("download"),
      ),
      false,
    );
    assert.equal(deniedProjected.playbackQuality?.lowestQualityRouteEnabled, true);
    assert.equal(deniedProjected.playbackSourceFallback?.rules.kg.enabled, true);

    // 场景 B：VIP 开启自由音质 + 跳过播放换源 -> 投影为不路由最低档 + 关闭换源
    const vipProjected = applyUserPermissionsToBootstrap(frozenBootstrap, {
      playEnabled: true,
      downloadEnabled: true,
      vipPrivileges: {
        unrestrictedPlaybackQuality: true,
        bypassPlaybackFallback: true,
        bypassDownloadFallback: false,
        bypassDailyHardLimit: false,
        bypassDeviceQuota: false,
      },
    });
    assert.equal(vipProjected.playbackQuality?.lowestQualityRouteEnabled, false);
    assert.equal(vipProjected.playbackSourceFallback?.rules.kg.enabled, false);
    // 确认原冻结对象完好
    assert.equal(frozenBootstrap.playbackSourceFallback.rules.kg.enabled, true);
  });
});

test("5. VIP 突破单日下载硬上限与设备周期配额，且下载次数照常计入设备共享累计", async () => {
  await withTempDb(async (db) => {
    const now = Date.now();
    const vipUser = await createUser({ email: "quota-vip@example.invalid", username: "quota_vip", passwordHash: "h" });
    const normUser = await createUser({ email: "quota-norm@example.invalid", username: "quota_norm", passwordHash: "h" });
    await db.execute("UPDATE users SET vip_enabled = 1, vip_expires_at = ?, vip_level = 1 WHERE id = ?", [
      now + 86400_000,
      vipUser.id,
    ]);

    // 设置极严单日硬上限=1，设备日配额=1
    await configManager.setMany([
      { key: "songDownload.dailyHardLimit", value: 1 },
      { key: "songDownload.deviceQuotaLimits", value: { daily: 1, weekly: null, monthly: null, total: null } },
    ]);

    const sharedDevice = {
      kind: "android" as const,
      deviceId: "shared-dev-1",
      fingerprint: "shared-fp-1",
    };
    const item = {
      source: "kg" as const,
      songId: "b".repeat(32),
      name: "测试歌",
      singer: "歌手",
      album: "",
      cover: "",
      durationMs: 180000,
      qualityKey: "kg:128",
    };

    // VIP 特权未开启时：第 1 首成功，第 2 首被单日硬上限拦截
    const first = await acquireDownloadQuotaTx({
      clientBatchId: "vip-quota-b1",
      subjectType: "user",
      subjectKey: vipUser.id,
      userId: vipUser.id,
      deviceKind: sharedDevice.kind,
      deviceId: sharedDevice.deviceId,
      deviceFingerprint: sharedDevice.fingerprint,
      platform: "android",
      clientIp: "127.0.0.1",
      items: [item],
    }, now);
    assert.equal(first.allowed, true);

    const blockedBefore = await acquireDownloadQuotaTx({
      clientBatchId: "vip-quota-b2-blocked",
      subjectType: "user",
      subjectKey: vipUser.id,
      userId: vipUser.id,
      deviceKind: sharedDevice.kind,
      deviceId: sharedDevice.deviceId,
      deviceFingerprint: sharedDevice.fingerprint,
      platform: "android",
      clientIp: "127.0.0.1",
      items: [item],
    }, now);
    assert.equal(blockedBefore.allowed, false);
    assert.equal(blockedBefore.reason, "DAILY_DOWNLOAD_LIMIT_EXCEEDED");

    // 开启 VIP 突破单日硬上限 + 突破设备周期配额
    await saveAdminPermissionVip({
      allowUnrestrictedPlaybackQuality: false,
      allowBypassPlaybackFallback: false,
      allowBypassDownloadFallback: false,
      allowBypassDailyHardLimit: true,
      allowBypassDeviceQuota: true,
      allowOverrideUserPlaybackDownloadDeny: false,
    });

    const vipPub = toPublicUser((await readUserById(vipUser.id))!);
    const vipQuotaView = await queryCurrentSongDownloadQuota({ deviceIdentity: sharedDevice, user: vipPub });
    assert.equal(vipQuotaView.dailyHardLimitBypassed, true);
    assert.equal(vipQuotaView.deviceQuotaBypassed, true);

    // VIP 可继续下载第 2、3 首
    for (const batchId of ["vip-quota-b2-ok", "vip-quota-b3-ok"]) {
      const res = await acquireDownloadQuotaTx({
        clientBatchId: batchId,
        subjectType: "user",
        subjectKey: vipUser.id,
        userId: vipUser.id,
        deviceKind: sharedDevice.kind,
        deviceId: sharedDevice.deviceId,
        deviceFingerprint: sharedDevice.fingerprint,
        platform: "android",
        clientIp: "127.0.0.1",
        items: [item],
      }, now);
      assert.equal(res.allowed, true);
    }

    // 切回同设备普通账号：设备累计已真实记录 3 次，普通账号被设备硬上限拦截
    const normPub = toPublicUser((await readUserById(normUser.id))!);
    const normQuotaView = await queryCurrentSongDownloadQuota({ deviceIdentity: sharedDevice, user: normPub });
    assert.equal(normQuotaView.dailyHardLimitBypassed, undefined);
    assert.equal(normQuotaView.deviceQuota?.daily.used, 3);
    assert.equal(normQuotaView.deviceQuota?.dailyHardLimit.used, 3);

    const normBlocked = await acquireDownloadQuotaTx({
      clientBatchId: "norm-quota-b1",
      subjectType: "user",
      subjectKey: normUser.id,
      userId: normUser.id,
      deviceKind: sharedDevice.kind,
      deviceId: sharedDevice.deviceId,
      deviceFingerprint: sharedDevice.fingerprint,
      platform: "android",
      clientIp: "127.0.0.1",
      items: [item],
    }, now);
    assert.equal(normBlocked.allowed, false);
    assert.equal(normBlocked.reason, "DAILY_DOWNLOAD_LIMIT_EXCEEDED");
  });
});

test("6. 启动聚合按用户权限裁剪侧栏内置项与公共权限接口载荷", async () => {
  await withTempDb(async () => {
    const userA = await createUser({ email: "s1@example.invalid", username: "startup_u1", passwordHash: "h" });
    const userB = await createUser({ email: "s2@example.invalid", username: "startup_u2", passwordHash: "h" });
    const tokenA = (await issueUserAuthToken(userA)).token;
    const tokenB = (await issueUserAuthToken(userB)).token;

    // 默认 kl_auto = false，仅对 userA 放行 kl_auto = allow
    await saveAdminUserPermissionBundle(userA.id, {
      playMode: "inherit",
      downloadMode: "inherit",
      moduleModes: { kl_auto: "allow", firefly: "deny" },
    });

    const device = {
      androidId: `aid-${randomUUID()}`,
      deviceName: "Phone",
      brand: "Test",
      model: "M1",
      osVersion: "14",
      sdkVersion: 34,
      appVersion: "3.5.0",
      appVersionCode: 30500,
    };

    const startupA = await executeAndroidStartup({
      rawBody: { device, sidebarMenuSchemaVersion: 3 },
      clientIp: "127.0.0.1",
      bearerToken: tokenA,
      absolutizeUrl: (u) => u,
    });
    const startupB = await executeAndroidStartup({
      rawBody: { device, sidebarMenuSchemaVersion: 3 },
      clientIp: "127.0.0.1",
      bearerToken: tokenB,
      absolutizeUrl: (u) => u,
    });

    const findBuiltin = (res: typeof startupA, key: string) =>
      res.sidebarMenu.builtinItems?.find((i) => i.key === key)?.enabled;

    assert.equal(findBuiltin(startupA, "kl_auto"), true);
    assert.equal(findBuiltin(startupA, "firefly"), false);
    assert.equal(findBuiltin(startupB, "kl_auto"), false);
    assert.equal(findBuiltin(startupB, "firefly"), true);

    const payloadA = await getPublicUserPermissionsPayload(userA.id);
    assert.equal(payloadA.modules.kl_auto, true);
    assert.equal(payloadA.modules.firefly, false);
    assert.equal(payloadA.playEnabled, true);
  });
});

test("7. requireModulePermission 中间件统一返回 403「该功能暂未开放」并支持豁免", async () => {
  await withTempDb(async () => {
    const user = await createUser({ email: "mw@example.invalid", username: "mw_user", passwordHash: "h" });
    await saveAdminUserPermissionBundle(user.id, {
      playMode: "inherit",
      downloadMode: "inherit",
      moduleModes: { cloud_music: "deny", contact_author: "deny" },
    });

    const runMiddleware = (
      mw: ReturnType<typeof requireModulePermission>,
      userId: string,
    ): Promise<{ nextCalled: boolean; status: number; body: unknown }> =>
      new Promise((resolve, reject) => {
        let status = 200;
        let body: unknown = null;
        const req = { userAuth: { userId } } as unknown as Request;
        const res = {
          status(code: number) {
            status = code;
            return this;
          },
          json(payload: unknown) {
            body = payload;
            resolve({ nextCalled: false, status, body });
            return this;
          },
        } as unknown as Response;
        void mw(req, res, (err?: unknown) => {
          if (err) reject(err);
          else resolve({ nextCalled: true, status, body });
        });
      });

    const denied = await runMiddleware(requireModulePermission("cloud_music"), user.id);
    assert.equal(denied.nextCalled, false);
    assert.equal(denied.status, 403);
    assert.equal((denied.body as { msg?: string }).msg, PERMISSION_DENIED_MESSAGE);
    assert.equal((denied.body as { data?: { errorCode?: string; permissionKey?: string } }).data?.errorCode, "PERMISSION_DENIED");
    assert.equal((denied.body as { data?: { permissionKey?: string } }).data?.permissionKey, "cloud_music");

    // 作者豁免
    const exempted = await runMiddleware(
      requireModulePermission("contact_author", { exemptUser: (uid) => uid === user.id }),
      user.id,
    );
    assert.equal(exempted.nextCalled, true);

    // 恢复权限后放行
    await saveAdminUserPermissionBundle(user.id, {
      playMode: "inherit",
      downloadMode: "inherit",
      moduleModes: {},
    });
    const allowed = await runMiddleware(requireModulePermission("cloud_music"), user.id);
    assert.equal(allowed.nextCalled, true);
  });
});

test("8. SQLite V57 -> V58 增量迁移幂等扩列且保留存量数据", async () => {
  const raw = new DatabaseSync(":memory:");
  const db = new SqliteClient(raw);
  try {
    // 模拟 V57 旧版 user_permissions 表（仅 4 列）
    raw.exec(`
      CREATE TABLE user_permissions (
        user_id       TEXT    PRIMARY KEY,
        download_mode TEXT    NOT NULL DEFAULT 'inherit',
        remark        TEXT    NOT NULL DEFAULT '',
        updated_at    INTEGER NOT NULL
      );
      INSERT INTO user_permissions(user_id, download_mode, remark, updated_at)
      VALUES ('legacy-u1', 'deny', '存量禁下载', 1700000000000);
    `);

    await upgradeSqliteUserPermissionV58(db);
    // 二次执行验证幂等
    await upgradeSqliteUserPermissionV58(db);

    const cols = raw.prepare("PRAGMA table_info(user_permissions)").all() as Array<{ name: string }>;
    assert.deepEqual(
      cols.map((c) => c.name),
      ["user_id", "download_mode", "remark", "updated_at", "play_mode", "module_modes_json"],
    );

    const row = await db.queryOne<{
      user_id: string;
      download_mode: string;
      play_mode: string;
      module_modes_json: string;
      remark: string;
    }>("SELECT * FROM user_permissions WHERE user_id = ?", ["legacy-u1"]);
    assert.deepEqual(row ? { ...row } : null, {
      user_id: "legacy-u1",
      download_mode: "deny",
      play_mode: "inherit",
      module_modes_json: "{}",
      remark: "存量禁下载",
      updated_at: 1700000000000,
    });
  } finally {
    raw.close();
  }
});
