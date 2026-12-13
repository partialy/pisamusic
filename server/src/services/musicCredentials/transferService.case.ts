import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { DatabaseSync } from "node:sqlite";
import { test } from "node:test";
import { SqliteClient } from "../../db/core/sqliteClient";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { readCredentialAuthorization, saveAuthorization } from "../../db/musicCredentialAuthorizationStore";
import { readContribution, withdrawContribution } from "../../db/musicContributionStore";
import { CONTRIBUTION_SQL } from "../../db/schema/contributionSchema";
import { CREDENTIAL_AUTHORIZATION_SQL } from "../../db/schema/credentialAuthorizationSchema";
import { MUSIC_CREDENTIAL_SQL } from "../../db/schema/musicCredentialSchema";
import { SCHEDULED_TASK_SQL } from "../../db/schema/scheduledTaskSchema";
import { CredentialAdminError } from "./adminService";
import { resolveCredentialFingerprint } from "./fingerprint";
import { isKgDeviceSource, persistKgCredentialDevice, readKgDeviceForCookie } from "./kgCredentialDevice";
import type { CredentialSource } from "./pool";
import { exportAdminCredentials, importAdminCredentials, previewAdminCredentialImport } from "./transferService";

function openDatabase() {
  const sqlite = new DatabaseSync(":memory:");
  sqlite.exec(MUSIC_CREDENTIAL_SQL + CONTRIBUTION_SQL + SCHEDULED_TASK_SQL + CREDENTIAL_AUTHORIZATION_SQL);
  sqlite.exec("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,name TEXT,value_json TEXT,updated_at INTEGER)");
  sqlite.exec("CREATE TABLE users (id TEXT PRIMARY KEY, username TEXT NOT NULL, email TEXT NOT NULL UNIQUE, phone TEXT UNIQUE)");
  return new SqliteClient(sqlite);
}

async function useDatabases(run: (source: SqliteClient, target: SqliteClient) => Promise<void>) {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  const source = openDatabase();
  const target = openDatabase();
  try {
    process.env.MUSIC_CREDENTIALS_KEY = "a1".repeat(32);
    await run(source, target);
  } finally {
    await Promise.all([source.close(), target.close()]);
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
}

test("七种音源可跨不同密钥迁移，原始 Cookie 和 KG/KL 真实设备绑定完整保留", async () => {
  await useDatabases(async (from, to) => {
    const sourceStore = new MusicCredentialStore(from);
    const targetStore = new MusicCredentialStore(to);
    const entries: Array<{ source: CredentialSource; cookie: string; dfid?: string }> = [
      { source: "kg", cookie: "token=kg-synthetic==; userid=10; dfid=undefined; mid=local-mid; uuid=local-uuid; vip_token=full-vip; unknown=", dfid: "kg-fixture-dfid" },
      { source: "kg-lite", cookie: "KUGOU_API_PLATFORM=lite; userid=10; token=kl-synthetic; KUGOU_API_GUID=guid-fixture; unknown=two=three", dfid: "kl-fixture-dfid" },
      { source: "wy", cookie: "MUSIC_U=wy-synthetic==; __csrf=csrf-fixture; os=android; appver=9.6.22" },
      { source: "qq", cookie: "musicid=20; musickey=fixture-key; refresh_key=fixture-refresh-key; refresh_token=fixture-refresh-token==; unionid=union-fixture; custom=" },
      { source: "migu", cookie: "migu_music_uid=30; migu_music_sid=opaque-session" },
      { source: "fivesing", cookie: "5sing_uid=40; 5sing_auth=fixture-auth" },
      { source: "qianqian", cookie: "passport_uid=50; access_token=fixture-token" },
    ];
    const ids = await Promise.all(entries.map(async entry => {
      const id = await sourceStore.create({ ...entry, name: "测试 " + entry.source, priority: 21 });
      const { source, cookie, dfid } = entry;
      if (dfid && isKgDeviceSource(source)) {
        await from.transaction(tx => persistKgCredentialDevice(tx, id, source, cookie, dfid));
      }
      return id;
    }));
    const data = await exportAdminCredentials({ ids }, "源站管理员", from);
    assert.equal(data.count, 7);
    assert.deepEqual(Object.keys(data.bundle).sort(), ["format", "id", "payload", "version"]);
    assert.equal(JSON.stringify(data.bundle).includes(data.transferKey), false);
    assert.doesNotMatch(JSON.stringify(data.bundle), /MUSIC_U|refresh_key|fixture-dfid|测试/);

    process.env.MUSIC_CREDENTIALS_KEY = "b2".repeat(32);
    await assert.rejects(previewAdminCredentialImport({ ...data, transferKey: "A".repeat(43) }, to), /无法解密/);
    await assert.rejects(previewAdminCredentialImport({ ...data, bundle: { ...data.bundle, id: randomUUID() } }, to), /无法解密/);
    const preview = await previewAdminCredentialImport(data, to);
    assert.equal(preview.entries.length, entries.length);
    assert.ok(preview.entries.every(entry => entry.status === "ready"));
    assert.equal(preview.entries.filter(entry => entry.hasDevice).length, 2);
    assert.doesNotMatch(JSON.stringify(preview), /refresh_key|fixture-dfid|accountFingerprint|cookie|transferKey/);
    assert.equal((await targetStore.list("qq")).length, 0);

    const imports = await Promise.all([importAdminCredentials(data, "目标站管理员", to), importAdminCredentials(data, "并行导入", to)]);
    const outcomes = imports.flatMap(result => result.entries);
    assert.equal(outcomes.filter(entry => entry.status === "imported").length, entries.length);
    assert.equal(outcomes.filter(entry => entry.status === "duplicate").length, entries.length);
    for (const entry of entries) {
      const rows = await targetStore.list(entry.source);
      assert.equal(rows.length, 1);
      assert.equal(rows[0].enabled, 0);
      assert.equal(rows[0].status, "pending");
      assert.equal(rows[0].priority, 21);
      assert.ok(!ids.includes(rows[0].id));
      const secret = await targetStore.readSecret(rows[0].id);
      assert.equal(secret?.cookie, entry.cookie);
      if (entry.dfid && isKgDeviceSource(entry.source)) {
        assert.equal(await readKgDeviceForCookie(to, rows[0].id, entry.source, entry.cookie), entry.dfid);
      }
    }
    const exportAudit = await from.query<{ summary: string }>("SELECT summary FROM music_source_credential_logs WHERE event='export'");
    const importAudit = await to.query<{ summary: string }>("SELECT summary FROM music_source_credential_logs WHERE event='import'");
    assert.equal(exportAudit.length, entries.length);
    assert.equal(importAudit.length, entries.length);
    assert.deepEqual(JSON.parse(exportAudit[0].summary), { actor: "源站管理员", bundleId: data.bundle.id });
    assert.deepEqual(JSON.parse(importAudit[0].summary), { actor: "目标站管理员", bundleId: data.bundle.id });
    assert.equal((await to.query("SELECT id FROM scheduled_tasks")).length, 0);

    const [targetRow] = await targetStore.list("qq");
    process.env.MUSIC_CREDENTIALS_KEY = "a1".repeat(32);
    await assert.rejects(targetStore.readSecret(targetRow.id));
  });
});

test("拦截未审核投稿，导入跳过已有账号、投稿冲突及不同账号的设备冲突", async () => {
  await useDatabases(async (from, to) => {
    const original = new MusicCredentialStore(from);
    const destination = new MusicCredentialStore(to);
    const wyId = await original.create({ source: "wy", name: "旧 Cookie", cookie: "MUSIC_U=old-fixture" });
    await original.saveDiagnostic(wyId, 1, {
      mode: "profile", status: "valid", message: "检测通过", checkedAt: Date.now(),
      profile: { accountId: "100", nickname: null, avatarUrl: null, isVip: null },
    }, []);
    const qqCookie = "uin=200; qqmusic_key=old-qq-fixture";
    const qqId = await original.create({ source: "qq", name: "QQ 管理员", cookie: qqCookie });
    const kgCookie = "userid=301; token=kg-old-fixture";
    const kgId = await original.create({ source: "kg", name: "KG 设备冲突", cookie: kgCookie });
    await from.transaction(tx => persistKgCredentialDevice(tx, kgId, "kg", kgCookie, "shared-dfid-fixture"));
    const submittedId = await original.create({ source: "qq", name: "投稿", cookie: "uin=201; musickey=contributed-fixture", submittedByUserId: "local-user" });
    await assert.rejects(exportAdminCredentials({ ids: [wyId, submittedId] }, "管理员", from),
      (error: unknown) => error instanceof CredentialAdminError && error.status === 409);
    const data = await exportAdminCredentials({ ids: [wyId, qqId, kgId] }, "管理员", from);

    process.env.MUSIC_CREDENTIALS_KEY = "c3".repeat(32);
    const wyCookie = "MUSIC_U=rotated-fixture";
    await destination.create({ source: "wy", name: "当前有效凭据", cookie: wyCookie,
      accountFingerprint: resolveCredentialFingerprint("wy", wyCookie, "100") });
    await destination.create({ source: "qq", name: "目标站投稿", cookie: qqCookie, submittedByUserId: "target-user" });
    const otherKgCookie = "userid=302; token=other-fixture";
    const otherKg = await destination.create({ source: "kg", name: "目标站绑定", cookie: otherKgCookie });
    await to.transaction(tx => persistKgCredentialDevice(tx, otherKg, "kg", otherKgCookie, "shared-dfid-fixture"));
    const preview = await previewAdminCredentialImport(data, to);
    assert.deepEqual(Object.fromEntries(preview.entries.map(entry => [entry.source, entry.status])), {
      wy: "duplicate", qq: "contribution_conflict", kg: "device_conflict",
    });
    assert.deepEqual(await importAdminCredentials(data, "目标站管理员", to), preview);
    assert.equal((await destination.list("wy")).length, 1);
    assert.equal((await destination.list("qq")).length, 1);
    assert.equal((await destination.list("kg")).length, 1);
  });
});

test("已审核的客户端投稿跨部署保留同一投稿人、原授权、整段 Cookie 与设备绑定", async () => {
  await useDatabases(async (from, to) => {
    const original = new MusicCredentialStore(from);
    const destination = new MusicCredentialStore(to);
    const ownerEmail = "fixture-owner@example.test";
    const ownerPhone = "13800000123";
    await from.execute("INSERT INTO users(id,username,email,phone) VALUES(?,?,?,?)", ["old-owner", "源站投稿人", ownerEmail, ownerPhone]);
    const cookie = "userid=306; token=client-cookie-full==; vip_token=membership-fixture; guid=original-guid; KUGOU_API_PLATFORM=lite; extra=";
    const dfid = "authorized-client-device";
    const id = await original.create({ source: "kg-lite", name: ownerEmail, cookie, submittedByUserId: "old-owner" });
    const fingerprint = resolveCredentialFingerprint("kg-lite", cookie)!;
    const authorizedAt = Date.now() - 100_000;
    await from.transaction(async tx => {
      await tx.execute("INSERT INTO music_credential_identities (source,fingerprint,credential_id,user_id) VALUES(?,?,?,?)",
        ["kg-lite", fingerprint, id, "old-owner"]);
      await tx.execute(
        "INSERT INTO music_credential_contributions(credential_id,user_id,source,review_status,review_mode,check_status,valid_until,next_check_at,checked_at,check_failures,manual_disabled,withdrawn_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
        [id, "old-owner", "kg-lite", "approved", "auto", "passed", authorizedAt + 200_000, null, authorizedAt, 0, 0, null, authorizedAt],
      );
      await persistKgCredentialDevice(tx, id, "kg-lite", cookie, dfid);
      await saveAuthorization(tx, id, { userId: "old-owner", source: "kg-lite", mode: "client_login",
        submissionSource: "pm", dfidOrigin: "client_provided", consentVersion: "consent-fixture",
        autoSync: false, passed: true, now: authorizedAt });
    });
    const data = await exportAdminCredentials({ ids: [id] }, "源站管理员", from);
    assert.equal(data.bundle.version, 2);
    assert.doesNotMatch(JSON.stringify(data.bundle), /fixture-owner|13800000123|authorized-client-device|client-cookie-full/);
    process.env.MUSIC_CREDENTIALS_KEY = "c3".repeat(32);
    const missing = await previewAdminCredentialImport(data, to);
    assert.equal(missing.entries[0].origin, "contributed");
    assert.equal(missing.entries[0].status, "contributor_missing");
    assert.equal(missing.entries[0].targetContributor, null);
    assert.equal(missing.entries[0].name, "用户投稿");
    await assert.rejects(importAdminCredentials(data, "目标站管理员", to), /先预览/);

    await to.execute("INSERT INTO users(id,username,email,phone) VALUES(?,?,?,?)", ["new-owner", "目标站投稿人", ownerEmail, null]);
    await to.execute("INSERT INTO users(id,username,email,phone) VALUES(?,?,?,?)", ["other-user", "其他账号", "other@example.test", ownerPhone]);
    const conflict = await previewAdminCredentialImport(data, to);
    assert.equal(conflict.entries[0].status, "contributor_conflict");
    assert.equal(conflict.entries[0].targetContributor, null);
    await to.execute("UPDATE users SET phone=NULL WHERE id=?", ["other-user"]);
    await assert.rejects(importAdminCredentials({ ...data, expectedContributorIds: [null] }, "目标站管理员", to), /已变化/);

    const preview = await previewAdminCredentialImport(data, to);
    assert.equal(preview.entries[0].status, "ready");
    assert.deepEqual(preview.entries[0].targetContributor, { id: "new-owner", username: "目标站投稿人" });
    assert.doesNotMatch(JSON.stringify(preview), /fixture-owner|13800000123|client-cookie-full|consent-fixture/);
    const input = { ...data, expectedContributorIds: preview.entries.map(entry => entry.targetContributor?.id ?? null) };
    assert.equal((await importAdminCredentials(input, "目标站管理员", to)).entries[0].status, "imported");
    const [row] = await destination.list("kg-lite");
    assert.notEqual(row.id, id);
    assert.equal(row.name, "目标站投稿人");
    assert.equal(row.submitted_by_user_id, "new-owner");
    assert.equal(row.enabled, 0);
    assert.equal((await destination.readSecret(row.id))?.cookie, cookie);
    assert.equal(await readKgDeviceForCookie(to, row.id, "kg-lite", cookie), dfid);
    const contribution = await readContribution(to, row.id);
    assert.equal(contribution?.user_id, "new-owner");
    assert.equal(contribution?.review_mode, "auto");
    assert.equal(contribution?.check_status, "unknown");
    assert.equal(contribution?.manual_disabled, 1);
    assert.equal((await to.queryOne<{ user_id: string }>("SELECT user_id FROM music_credential_identities WHERE credential_id=?", [row.id]))?.user_id, "new-owner");
    const auth = await readCredentialAuthorization(to, row.id);
    assert.equal(auth?.user_id, "new-owner");
    assert.equal(auth?.login_mode, "client_login");
    assert.equal(auth?.consent_version, "consent-fixture");
    assert.equal(auth?.authorized_at, authorizedAt);
    assert.equal(auth?.first_valid_at, null);
    assert.equal(auth?.last_update_source, "admin_import");
    assert.equal((await to.query("SELECT id FROM scheduled_tasks")).length, 0);
    assert.equal((await importAdminCredentials(input, "目标站管理员", to)).entries[0].status, "duplicate");
    assert.equal(await to.transaction(tx => withdrawContribution(tx, "new-owner", row.id, Date.now())), true);
    assert.equal((await importAdminCredentials(input, "目标站管理员", to)).entries[0].status, "duplicate");
    assert.equal(await destination.readSecret(row.id), null);
    process.env.MUSIC_CREDENTIALS_KEY = "a1".repeat(32);
    assert.equal(await from.transaction(tx => withdrawContribution(tx, "old-owner", id, Date.now())), true);
    await assert.rejects(exportAdminCredentials({ ids: [id] }, "源站管理员", from),
      (error: unknown) => error instanceof CredentialAdminError && error.status === 409);
  });
});

test("导入落库和设备绑定随写入错误一起回滚", async () => {
  await useDatabases(async (from, to) => {
    const store = new MusicCredentialStore(from);
    const cookie = "token=rollback-fixture; userid=99";
    const id = await store.create({ source: "kg", name: "回滚用例", cookie });
    await from.transaction(tx => persistKgCredentialDevice(tx, id, "kg", cookie, "rollback-dfid-fixture"));
    const data = await exportAdminCredentials({ ids: [id] }, "管理员", from);
    await to.execute("CREATE TRIGGER reject_import_audit BEFORE INSERT ON music_source_credential_logs WHEN NEW.event='import' BEGIN SELECT RAISE(ABORT, 'audit failure'); END");
    await assert.rejects(importAdminCredentials(data, "管理员", to), /audit failure/);
    assert.equal((await to.query("SELECT id FROM music_source_credentials")).length, 0);
    assert.equal((await to.query("SELECT id FROM music_credential_devices")).length, 0);
  });
});
