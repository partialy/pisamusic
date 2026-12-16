import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import { initSchema } from "../../db/appDb";
import { SqliteClient } from "../../db/core/sqliteClient";
import { initializeSqliteSchemaMetadata } from "../../db/schema/runner";
import {
  bumpOfficialProfileRevisionIfAuthor,
  getAdminImConfig,
  getUserImConfig,
  updateAdminImConfig,
} from "./imConfigService";
import {
  AuthorConversationPolicy,
  assertSupportedConversationType,
  resolveImRole,
} from "./imAccessService";
import {
  isProtectedImAvatar,
  readChannelProfileSnapshots,
} from "./imProfileService";
import { buildStartupImSummary } from "./imUnreadService";
import { ImError } from "./imTypes";

async function createTestDb() {
  const raw = new DatabaseSync(":memory:");
  raw.exec("PRAGMA foreign_keys = ON;");
  const db = new SqliteClient(raw);
  initSchema(raw);
  await initializeSqliteSchemaMetadata(db);
  return db;
}

async function seedUser(
  db: SqliteClient,
  id: string,
  username: string,
  displayName: string,
  status: "active" | "banned" = "active",
) {
  const now = Date.now();
  await db.execute(
    `INSERT INTO users
     (id, email, phone, username, display_name, password_hash, avatar, avatar_key,
      vip_enabled, vip_expires_at, vip_level, sync_version, created_at, updated_at,
      account_status, ban_expires_at)
     VALUES (?, ?, NULL, ?, ?, 'hash', '', 'default', 0, NULL, 1, 1, ?, ?, ?, NULL)`,
    [id, `${username}@local.invalid`, username, displayName, now, now, status],
  );
}

async function seedOfficialAvatarFile(db: SqliteClient, fileId: string) {
  const now = Date.now();
  await db.execute(
    `INSERT INTO file_records
     (id, usage_type, owner_type, owner_user_id, owner_snapshot_json, platform, version, asset_type,
      provider, bucket, object_key, hash, file_name, mime_type, file_size, download_url, status, referenced_by, created_at)
     VALUES (?, 'account-avatar', 'system', NULL, '{}', '', '', 'im-official-avatar',
      'qiniu', 'bucket', ?, 'h', 'official.png', 'image/png', 1024, '', 'uploaded', '[]', ?)`,
    [fileId, `pisamusic/im-official-avatars/${fileId}.png`, now],
  );
}

test("IM 配置默认关闭且无作者，开启前强制选择有效未封禁作者账号", async () => {
  const db = await createTestDb();
  try {
    await seedUser(db, "u_author_1", "author1", "忆昔");
    await seedUser(db, "u_banned", "banned1", "封禁号", "banned");

    const initial = await getAdminImConfig(db);
    assert.equal(initial.enabled, false);
    assert.equal(initial.authorUserId, null);
    assert.equal(initial.authorEpoch, 0);
    assert.equal(initial.autoReleaseEnabled, true);
    assert.equal(initial.releaseDelaySeconds, 120);

    await assert.rejects(
      () => updateAdminImConfig({ expectedRevision: 1, enabled: true }, "admin_1", db),
      (err: unknown) => err instanceof ImError && err.code === "IM_AUTHOR_UNAVAILABLE",
    );

    await assert.rejects(
      () => updateAdminImConfig({ expectedRevision: 1, enabled: true, authorUserId: "u_banned" }, "admin_1", db),
      (err: unknown) => err instanceof ImError && err.code === "IM_AUTHOR_UNAVAILABLE",
    );

    const res = await updateAdminImConfig(
      {
        expectedRevision: 1,
        enabled: true,
        authorUserId: "u_author_1",
        officialNicknameOverride: "Pisa Music 作者",
        releaseDelaySeconds: 180,
      },
      "admin_1",
      db,
    );
    assert.equal(res.config.enabled, true);
    assert.equal(res.config.authorUserId, "u_author_1");
    assert.equal(res.config.authorEpoch, 1);
    assert.equal(res.config.configRevision, 2);
    assert.equal(res.config.effectiveOfficialProfile?.displayName, "Pisa Music 作者");

    await assert.rejects(
      () => updateAdminImConfig({ expectedRevision: 1, releaseDelaySeconds: 60 }, "admin_1", db),
      (err: unknown) => err instanceof ImError && err.code === "IM_CONFIG_CONFLICT" && err.httpStatus === 409,
    );
  } finally {
    await db.close();
  }
});

test("官方资料独立覆盖、清空恢复继承与换绑作者 A->B->A 递增 epoch 及归档快照保护", async () => {
  const db = await createTestDb();
  try {
    await seedUser(db, "u_a", "author_a", "作者甲");
    await seedUser(db, "u_b", "author_b", "作者乙");
    await seedUser(db, "u_normal", "user_1", "普通用户");
    const av1 = randomUUID();
    await seedOfficialAvatarFile(db, av1);

    const r1 = await updateAdminImConfig(
      {
        expectedRevision: 1,
        enabled: true,
        authorUserId: "u_a",
        officialNicknameOverride: "",
        officialAvatarFileId: av1,
      },
      "admin_1",
      db,
    );
    assert.equal(r1.config.authorEpoch, 1);
    assert.equal(r1.config.effectiveOfficialProfile?.displayName, "作者甲");
    assert.equal(r1.config.effectiveOfficialProfile?.avatarUrl, `/uploads/account-avatars/managed/${av1}`);
    assert.equal(await isProtectedImAvatar(av1, db), true);

    await db.execute("UPDATE users SET display_name = ? WHERE id = ?", ["作者甲新昵称", "u_a"]);
    const bump = await bumpOfficialProfileRevisionIfAuthor("u_a", db);
    assert.equal(bump.bumped, true);
    const uCfg = await getUserImConfig("u_normal", db);
    assert.equal(uCfg.author?.displayName, "作者甲新昵称");
    assert.equal(uCfg.authorEpoch, 1);

    await assert.rejects(
      () => updateAdminImConfig({ expectedRevision: r1.config.configRevision, authorUserId: "u_b" }, "admin_1", db),
      (err: unknown) => err instanceof ImError && err.code === "IM_INVALID_PARAM",
    );

    const r2 = await updateAdminImConfig(
      {
        expectedRevision: r1.config.configRevision,
        authorUserId: "u_b",
        confirmRebind: true,
      },
      "admin_1",
      db,
    );
    assert.equal(r2.config.authorEpoch, 2);
    assert.equal(r2.config.officialAvatarFileId, null);
    assert.equal(r2.config.effectiveOfficialProfile?.displayName, "作者乙");
    assert.equal(await isProtectedImAvatar(av1, db), true);
    const snaps = await readChannelProfileSnapshots([1, 2], db);
    assert.equal(snaps.get(1)?.displayName, "作者甲新昵称");
    assert.equal(snaps.get(1)?.avatarFileId, av1);
    assert.ok((snaps.get(1)?.archivedAt ?? 0) > 0);
    assert.equal(snaps.get(2)?.displayName, "作者乙");

    const r3 = await updateAdminImConfig(
      {
        expectedRevision: r2.config.configRevision,
        authorUserId: "u_a",
        confirmRebind: true,
      },
      "admin_1",
      db,
    );
    assert.equal(r3.config.authorEpoch, 3);
  } finally {
    await db.close();
  }
});

test("访问策略拒绝 direct_friend 等未开放类型及作者自聊", async () => {
  assert.equal(assertSupportedConversationType("author"), "author");
  assert.throws(
    () => assertSupportedConversationType("direct_friend"),
    (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
  );
  assert.throws(
    () => assertSupportedConversationType("system"),
    (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
  );

  const settings = {
    enabled: true,
    authorUserId: "u_a",
    configRevision: 2,
    authorEpoch: 1,
    profileRevision: 1,
    officialNicknameOverride: null,
    officialAvatarFileId: null,
    autoReleaseEnabled: true,
    releaseDelaySeconds: 120,
    maxTextLength: 2000,
    sendPerMinute: 20,
    authorPersistentWsEnabled: false,
    systemNotificationEnabled: true,
    systemNotificationStyle: "heads_up" as const,
    systemNotificationBadgeEnabled: true,
    systemNotificationHideContent: false,
    imageMaxSizeBytes: 10 * 1024 * 1024,
    fileMaxSizeBytes: 1024 * 1024 * 1024,
    attachmentFilterMode: "blacklist" as const,
    attachmentFilterTypes: [] as string[],
    updatedBy: "admin",
    updatedAt: 1,
  };
  assert.equal(resolveImRole("u_a", settings), "author");
  assert.equal(resolveImRole("u_b", settings), "user");
  assert.equal(resolveImRole(null, settings), "guest");
  assert.throws(
    () => AuthorConversationPolicy.assertCanCreate("u_a", settings),
    (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
  );
});

test("长连接与系统通知配置：仅绑定作者命中 persistentWsEnabled，通知字段统一生效并校验枚举", async () => {
  const db = await createTestDb();
  try {
    await seedUser(db, "u_a", "author_a", "作者甲");
    await seedUser(db, "u_u", "user_u", "普通用户");
    const initCfg = await getAdminImConfig(db);
    assert.equal(initCfg.authorPersistentWsEnabled, false);
    assert.equal(initCfg.systemNotificationEnabled, true);
    assert.equal(initCfg.systemNotificationStyle, "heads_up");
    assert.equal(initCfg.systemNotificationBadgeEnabled, true);
    assert.equal(initCfg.systemNotificationHideContent, false);

    // 非法样式拦截
    await assert.rejects(
      updateAdminImConfig(
        { expectedRevision: initCfg.configRevision, systemNotificationStyle: "invalid_style" },
        "admin_1",
        db,
      ),
      (err: unknown) => err instanceof ImError && err.code === "IM_INVALID_PARAM",
    );

    const saved = await updateAdminImConfig(
      {
        expectedRevision: initCfg.configRevision,
        enabled: true,
        authorUserId: "u_a",
        authorPersistentWsEnabled: true,
        systemNotificationEnabled: true,
        systemNotificationStyle: "status_bar",
        systemNotificationBadgeEnabled: false,
        systemNotificationHideContent: true,
      },
      "admin_1",
      db,
    );
    assert.equal(saved.config.authorPersistentWsEnabled, true);
    assert.equal(saved.config.systemNotificationStyle, "status_bar");
    assert.equal(saved.config.systemNotificationBadgeEnabled, false);
    assert.equal(saved.config.systemNotificationHideContent, true);
    assert.equal(saved.changes.policyChanged, true);

    const authorUserCfg = await getUserImConfig("u_a", db);
    const normalUserCfg = await getUserImConfig("u_u", db);
    assert.equal(authorUserCfg.persistentWsEnabled, true);
    assert.equal(normalUserCfg.persistentWsEnabled, false);
    assert.equal(authorUserCfg.systemNotificationStyle, "status_bar");
    assert.equal(normalUserCfg.systemNotificationStyle, "status_bar");
    assert.equal(normalUserCfg.systemNotificationBadgeEnabled, false);
    assert.equal(normalUserCfg.systemNotificationHideContent, true);

    const authorStartup = await buildStartupImSummary("u_a", (u) => u, db);
    const userStartup = await buildStartupImSummary("u_u", (u) => u, db);
    assert.equal(authorStartup.persistentWsEnabled, true);
    assert.equal(userStartup.persistentWsEnabled, false);
    assert.equal(authorStartup.systemNotificationEnabled, true);
    assert.equal(userStartup.systemNotificationStyle, "status_bar");
    assert.equal(userStartup.systemNotificationBadgeEnabled, false);
    assert.equal(userStartup.systemNotificationHideContent, true);
  } finally {
    await db.close();
  }
});
