import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import { CREATE_SQL, initSchema } from "../db/appDb";
import { APP_SHARE_TRACKING_SQL } from "../db/appShareTrackingSchema";
import { SqliteClient } from "../db/core/sqliteClient";
import { initializeSqliteSchemaMetadata } from "../db/schema/runner";
import { prepareSqliteStartup } from "../db/schema/sqliteStartup";
import { sqliteExpectedFingerprint, verifySqliteCatalog } from "../db/schema/sqliteBaseline";
import { readLatestLedger } from "../db/schema/ledger";
import { SCHEMA_VERSION, schemaFingerprintV48 } from "../db/schema/version";
import {
  deleteAdminNotificationCampaign,
  deleteAdminNotificationRecord,
  getClientNotificationDetail,
  getClientNotificationSummary,
  listAdminNotificationCampaigns,
  listAdminNotificationRecords,
  listAdminNotificationTemplates,
  listClientNotifications,
  markAllClientNotificationsRead,
  resetAdminNotificationTemplate,
  saveAdminNotificationTemplate,
  sendAdminNotificationCampaign,
  sendTemplatedNotification,
  setAdminNotificationTemplateEnabled,
} from "./notificationService";
import { BUILTIN_NOTIFICATION_TEMPLATES } from "./notificationTemplates";
import { setAdminUserMute, removeAdminUserMute } from "./im/imMuteService";

async function createFixture() {
  const raw = new DatabaseSync(":memory:");
  raw.exec("PRAGMA foreign_keys=ON");
  const db = new SqliteClient(raw);
  initSchema(raw);
  await initializeSqliteSchemaMetadata(db);
  await db.execute(
    "INSERT INTO users(id,email,username,display_name,password_hash,avatar,avatar_key,vip_enabled,vip_expires_at,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
    ["u1", "u1@test.local", "u1", "用户一", "hash", "", "default", 1, Date.now() + 86400_000, 1, 1],
  );
  await db.execute(
    "INSERT INTO users(id,email,username,display_name,password_hash,avatar,avatar_key,vip_enabled,vip_expires_at,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
    ["u2", "u2@test.local", "u2", "用户二", "hash", "", "default", 0, null, 1, 1],
  );
  return db;
}

test("SQLite V48 -> V49 创建站内通知三张表并通过完整结构校验", async () => {
  const raw = new DatabaseSync(":memory:");
  const db = new SqliteClient(raw);
  try {
    initSchema(raw);
    await initializeSqliteSchemaMetadata(db);
    await db.execute("DROP TABLE user_notifications");
    await db.execute("DROP TABLE notification_campaigns");
    await db.execute("DROP TABLE notification_templates");
    await db.execute("UPDATE schema_migrations SET version = 48, fingerprint = ?", [schemaFingerprintV48]);
    const fp = sqliteExpectedFingerprint(CREATE_SQL, APP_SHARE_TRACKING_SQL);
    await db.withSchemaLock((tx) =>
      prepareSqliteStartup(tx, fp, async () => {
        throw new Error("unexpected legacy bootstrap");
      }),
    );
    assert.equal((await readLatestLedger(db))?.version, SCHEMA_VERSION);
    assert.equal((await verifySqliteCatalog(db)).passed, true);
  } finally {
    await db.close();
  }
});

test("模板发信幂等去重、模板自定义与恢复默认、以及禁用跳过", async () => {
  const db = await createFixture();
  try {
    const initial = await listAdminNotificationTemplates(db);
    assert.ok(initial.length >= 6);
    assert.equal(initial.find((t) => t.code === "benefit_granted")?.customized, false);

    // 同一 dedupeKey 仅写入一次
    const first = await sendTemplatedNotification({
      userId: "u1",
      templateCode: "benefit_granted",
      dedupeKey: "benefit:rec-1",
      variables: { benefitSummary: "VIP 30 天", remark: "活动奖励", grantedAt: "2026-12-17 20:00" },
      db,
    });
    const dup = await sendTemplatedNotification({
      userId: "u1",
      templateCode: "benefit_granted",
      dedupeKey: "benefit:rec-1",
      variables: { benefitSummary: "VIP 30 天", remark: "活动奖励", grantedAt: "2026-12-17 20:00" },
      db,
    });
    assert.equal(first.sent, true);
    assert.equal(dup.sent, false);

    // 修改模板并禁用后不发信
    const saved = await saveAdminNotificationTemplate(
      "benefit_granted",
      {
        titleTemplate: "自定义标题：{{benefitSummary}}",
        tone: "violet",
        enabled: false,
        bodyDoc: {
          schemaVersion: 1,
          blocks: [{ type: "paragraph", inlines: [{ type: "text", text: "已到账：{{benefitSummary}}" }] }],
        },
      },
      "admin",
      db,
    );
    assert.equal(saved.customized, true);
    assert.equal(saved.enabled, false);

    const skipped = await sendTemplatedNotification({
      userId: "u1",
      templateCode: "benefit_granted",
      dedupeKey: "benefit:rec-2",
      variables: { benefitSummary: "100 次下载" },
      db,
    });
    assert.equal(skipped.sent, false);

    // 恢复默认后恢复发信
    const reset = await resetAdminNotificationTemplate("benefit_granted", db);
    assert.equal(reset.customized, false);
    assert.equal(reset.enabled, true);

    const afterReset = await sendTemplatedNotification({
      userId: "u1",
      templateCode: "benefit_granted",
      dedupeKey: "benefit:rec-2",
      variables: { benefitSummary: "100 次下载", remark: "补发", grantedAt: "2026-12-17 20:10" },
      db,
    });
    assert.equal(afterReset.sent, true);
  } finally {
    await db.close();
  }
});

test("管理员群发（VIP / 全部）、客户端阅读与一键已读，仅管理员可删除单条通知或群发批次", async () => {
  const db = await createFixture();
  try {
    const vipCampaign = await sendAdminNotificationCampaign(
      {
        title: "VIP 专属升级",
        category: "benefit",
        tone: "amber",
        targetType: "vip",
        bodyDoc: {
          schemaVersion: 1,
          blocks: [
            { type: "paragraph", inlines: [{ type: "text", text: "感谢支持 PisaMusic。" }] },
            {
              type: "kv_card",
              tone: "amber",
              items: [{ label: "专属音质", value: "臻品母带", accent: true }],
            },
          ],
        },
      },
      "admin",
      db,
    );
    assert.equal(vipCampaign.sentCount, 1);

    const allCampaign = await sendAdminNotificationCampaign(
      {
        title: "系统维护提醒",
        category: "system",
        tone: "brand",
        targetType: "all",
        bodyDoc: {
          schemaVersion: 1,
          blocks: [{ type: "paragraph", inlines: [{ type: "text", text: "今晚例行维护。" }] }],
        },
      },
      "admin",
      db,
    );
    assert.equal(allCampaign.sentCount, 2);

    const campaigns = await listAdminNotificationCampaigns({ offset: "0", limit: "10" }, db);
    assert.equal(campaigns.total, 2);

    // u1 应有 2 条未读，u2 应有 1 条未读
    assert.equal((await getClientNotificationSummary("u1", db)).unreadCount, 2);
    assert.equal((await getClientNotificationSummary("u2", db)).unreadCount, 1);

    const u1List = await listClientNotifications("u1", { offset: "0", limit: "10" }, db);
    assert.equal(u1List.total, 2);
    assert.equal(u1List.unreadCount, 2);

    // 读取详情自动标记已读
    const detail = await getClientNotificationDetail("u1", u1List.list[0]!.id, true, db);
    assert.equal(detail.read, true);
    assert.equal(detail.body.schemaVersion, 1);
    assert.equal((await getClientNotificationSummary("u1", db)).unreadCount, 1);

    // 一键已读
    const markAll = await markAllClientNotificationsRead("u1", undefined, db);
    assert.equal(markAll.markedCount, 1);
    assert.equal(markAll.unreadCount, 0);

    // 管理员查看用户通知明细并删除单条通知
    const recordsBefore = await listAdminNotificationRecords({ offset: "0", limit: "10" }, db);
    assert.equal(recordsBefore.total, 3);
    await deleteAdminNotificationRecord(u1List.list[0]!.id, db);
    const afterSingleDel = await listClientNotifications("u1", { offset: "0", limit: "10" }, db);
    assert.equal(afterSingleDel.total, 1);
    await assert.rejects(() => getClientNotificationDetail("u1", u1List.list[0]!.id, false, db), /通知不存在/);

    // 管理员删除群发批次：批次记录与关联用户未读通知同步移除
    const delCampaignRes = await deleteAdminNotificationCampaign(allCampaign.id, db);
    assert.equal(delCampaignRes.id, allCampaign.id);
    assert.ok(delCampaignRes.deletedNotifications >= 1);
    assert.equal((await listAdminNotificationCampaigns({ offset: "0", limit: "10" }, db)).total, 1);
    assert.equal((await getClientNotificationSummary("u2", db)).unreadCount, 0);
    assert.equal((await listClientNotifications("u2", { offset: "0", limit: "10" }, db)).total, 0);
  } finally {
    await db.close();
  }
});

test("16 套内置事件模板均可安全插值发送，且事件开关可一键启停业务钩子", async () => {
  const db = await createFixture();
  try {
    assert.equal(BUILTIN_NOTIFICATION_TEMPLATES.length, 16);
    for (const tpl of BUILTIN_NOTIFICATION_TEMPLATES) {
      const vars: Record<string, string> = {};
      for (const v of tpl.variables) vars[v.key] = v.example;
      const res = await sendTemplatedNotification({
        userId: "u1",
        templateCode: tpl.code,
        dedupeKey: `all-tpl:${tpl.code}`,
        variables: vars,
        db,
      });
      assert.equal(res.sent, true, `模板 ${tpl.code} 应能正常发送`);
    }
    assert.equal((await getClientNotificationSummary("u1", db)).unreadCount, 16);

    // 通过快速开关关闭 im_muted，禁言操作不再产生新通知
    const disabled = await setAdminNotificationTemplateEnabled("im_muted", false, "admin", db);
    assert.equal(disabled.enabled, false);
    await setAdminUserMute("u2", { reason: "测试静默禁言" }, "admin", db);
    assert.equal((await getClientNotificationSummary("u2", db)).unreadCount, 0);

    // 重新开启 im_muted 并解除禁言（im_unmuted 默认开启）
    await setAdminNotificationTemplateEnabled("im_muted", true, "admin", db);
    await setAdminUserMute("u2", { reason: "测试恢复通知禁言" }, "admin", db);
    await removeAdminUserMute("u2", db);
    const u2List = await listClientNotifications("u2", { offset: "0", limit: "10" }, db);
    assert.equal(u2List.total, 2);
    assert.ok(u2List.list.some((n) => n.title.includes("发言已被限制")));
    assert.ok(u2List.list.some((n) => n.title.includes("发言限制已解除")));
  } finally {
    await db.close();
  }
});

test("20028 template uses standard action and preserves custom layout", async () => {
  const db = await createFixture();
  try {
    const code = "firefly_credential_20028";
    const initial = (await listAdminNotificationTemplates(db)).find(t => t.code === code)!;
    const bar = initial.bodyDoc.blocks.find(b => b.type === "action_bar");
    assert.ok(bar && bar.type === "action_bar");
    assert.match(bar.actions[0].binding.default, /appeal_20028/);
    bar.actions[0].label = "Retry";
    const saved = await saveAdminNotificationTemplate(code, { titleTemplate: initial.titleTemplate, bodyDoc: initial.bodyDoc }, "admin", db);
    assert.deepEqual(saved.bodyDoc, initial.bodyDoc);
    const sent = await sendTemplatedNotification({ userId: "u1", templateCode: code, variables: { source: "KG", credentialId: "cred-1" }, db });
    assert.equal(sent.sent, true);
    const row = await db.queryOne<{body_doc_json: string}>("SELECT body_doc_json FROM user_notifications WHERE id=?", [sent.notificationId!]);
    const body = JSON.parse(row!.body_doc_json);
    assert.equal(body.blocks.find((b: {type: string}) => b.type === "action_bar").actions[0].binding.default, "pm://action/appeal_20028?credentialId=cred-1&notificationId=" + sent.notificationId);
  } finally { await db.close(); }
});
