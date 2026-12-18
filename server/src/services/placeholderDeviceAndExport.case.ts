import assert from "node:assert/strict";
import { generateKeyPairSync, randomUUID, sign } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";
import { configManager } from "../config/configManager";
import { initializeDatabase } from "../db/appDb";
import { saveChallenge, consumeChallenge } from "../db/authVerificationChallengeStore";
import { executeDailyCheckinTx } from "../db/checkinStore";
import { createRedemptionCodes, redeemCodeForUserTx } from "../db/redemptionStore";
import { getDownloadQuotaSnapshot } from "../db/songDownloadStore";
import { createUser } from "../db/userStore";
import { insertVerificationCodeRecord } from "../db/verificationCodeStore";
import { verifyDeviceMessageToken } from "../middleware/deviceMessageToken";
import { listUserDeviceAudit } from "../db/userDeviceAuditStore";
import { getBeijingPeriodKeys, shiftBeijingDayKey } from "../utils/beijingTime";
import { exportAdminDeviceArchive } from "./adminDeviceExportService";
import { AuthGuardError } from "./authGuardError";
import { getActiveCheckinConfig } from "./checkinService";
import { associateReportedDevice, reportAndroidDevice } from "./deviceReportService";
import { registerUserWithDevice } from "./registrationGuardService";

function createKeyInstaller(base: Record<string, unknown>) {
  const key = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const installationId = randomUUID();
  const body = {
    ...base,
    installationId,
    identityPublicKey: key.publicKey.export({ format: "der", type: "spki" }).toString("base64"),
  };
  const report = async (ip: string) => {
    const initial = await reportAndroidDevice(body, ip);
    assert.ok(initial.identityChallenge);
    assert.equal(initial.messageToken, "");
    const signature = sign(
      "sha256",
      Buffer.from("pisa-device-proof-v1\n" + initial.identityChallenge),
      key.privateKey,
    ).toString("base64");
    return reportAndroidDevice(
      { ...body, identityChallenge: initial.identityChallenge, identitySignature: signature },
      ip,
    );
  };
  return { key, installationId, body, report };
}

test("占位 ANDROID_ID 自动密钥隔离、存量迁移、防刷赠次/签到/兑换及设备档案导出", async () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), "pisa-placeholder-device-"));
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = path.join(dir, "fixture.db");
  const db = await initializeDatabase();

  try {
    await configManager.initialize();
    await configManager.set("songDownload.registerGiftExtraCount", 10);
    await configManager.set("auth.deviceRegistrationMaxAccounts", 2);
    await configManager.set("auth.placeholderDeviceIpMaxAccounts", 2);
    await configManager.set("auth.registerGiftFirstAccountOnly", true);
    await configManager.set("auth.registerGiftIpMaxAccounts", 2);
    await configManager.set("auth.registerGiftPhoneOnly", false);
    await configManager.set("auth.redemptionSameDeviceOnce", true);

    const placeholderBase = {
      androidId: "0000000000000000",
      deviceName: "24129PN74C",
      brand: "Xiaomi",
      model: "24129PN74C",
      osVersion: "17",
      sdkVersion: 37,
      appVersion: "3.3.0",
      appVersionCode: 548,
    };

    // 1. 两台同型号返回全零 ANDROID_ID 的手机自动拆分为独立设备
    const phoneA = createKeyInstaller(placeholderBase);
    const phoneB = createKeyInstaller(placeholderBase);
    const repA = await phoneA.report("101.27.217.160");
    const repB = await phoneB.report("120.195.67.242");
    assert.notEqual(repA.id, repB.id);
    const idA = (await verifyDeviceMessageToken(repA.messageToken))!;
    const idB = (await verifyDeviceMessageToken(repB.messageToken))!;
    assert.ok(idA?.instanceId && idB?.instanceId);
    assert.notEqual(idA.fingerprint, idB.fingerprint);

    const regWith = async (
      identity: typeof idA,
      ip: string,
      opts: { email?: string; phone?: string; username: string },
    ) => {
      const channel = opts.phone ? "phone" : "email";
      const contact = opts.phone ?? opts.email!;
      const expiresAt = Date.now() + 300_000;
      const recordId = await insertVerificationCodeRecord({ channel, target: contact, purpose: "register", code: "", expiresAt });
      await saveChallenge({ channel, contact, purpose: "register", code: "123456", deviceKey: "", recordId, expiresAt });
      const user = await registerUserWithDevice(
        identity,
        ip,
        {
          email: opts.email ?? `${opts.phone}@phone.invalid`,
          phone: opts.phone ?? null,
          username: opts.username,
          passwordHash: "hash",
        },
        () => consumeChallenge(channel, contact, "register", "123456"),
        channel,
      );
      assert.ok(user);
      return user;
    };

    const userA1 = await regWith(idA, "101.27.217.160", { phone: "17500000001", username: "mi15_a1" });
    const userB1 = await regWith(idB, "120.195.67.242", { phone: "18900000001", username: "mi15_b1" });
    assert.equal((await getDownloadQuotaSnapshot("user", userA1.id)).extraRemaining, 10);
    assert.equal((await getDownloadQuotaSnapshot("user", userB1.id)).extraRemaining, 10);

    // 2. 占位设备单实例限 1 个账号，同 IP 换新密钥超过 2 个也拒绝
    await assert.rejects(
      regWith(idA, "101.27.217.160", { email: "a2@example.test", username: "mi15_a2" }),
      (e: unknown) => e instanceof AuthGuardError && e.errorKey === "DEVICE_REGISTER_LIMIT_REACHED",
    );
    const phoneA2 = createKeyInstaller(placeholderBase);
    const idA2 = (await verifyDeviceMessageToken((await phoneA2.report("101.27.217.160")).messageToken))!;
    await regWith(idA2, "101.27.217.160", { phone: "17500000002", username: "mi15_a3" });
    const phoneA3 = createKeyInstaller(placeholderBase);
    const idA3 = (await verifyDeviceMessageToken((await phoneA3.report("101.27.217.160")).messageToken))!;
    await assert.rejects(
      regWith(idA3, "101.27.217.160", { phone: "17500000003", username: "mi15_a4" }),
      (e: unknown) => e instanceof AuthGuardError && e.errorKey === "DEVICE_REGISTER_LIMIT_REACHED",
    );

    // 3. 存量旧共享桶中的已验签实例平滑迁移
    const legacyRep = await reportAndroidDevice(placeholderBase, "223.160.115.214");
    const legacyUser = await createUser({ username: "legacy_mi15", email: "legacy_mi15@example.test", passwordHash: "hash" });
    await associateReportedDevice(legacyRep, legacyUser.id, "223.160.115.214");
    const legacyId = (await verifyDeviceMessageToken(legacyRep.messageToken))!;
    const oldInst = createKeyInstaller(placeholderBase);
    // 模拟历史版本：在 device_verified_instances 里有一条指向旧 legacyFp 的记录
    await db.execute(
      "INSERT INTO device_verified_instances(id,device_kind,fingerprint,installation_id,legacy_device_id,public_key,group_id,reviewed,token_version,first_seen_at,last_seen_at,last_ip) VALUES(?,?,?,?,?,?,?,?,1,?,?,?)",
      [
        "f".repeat(64),
        "android",
        legacyId.fingerprint,
        oldInst.installationId,
        legacyId.deviceId,
        oldInst.body.identityPublicKey,
        "legacy",
        1,
        Date.now(),
        Date.now(),
        "223.160.115.214",
      ],
    );
    // 用真实 keyId 插入再迁移
    const realKeyId = (await (async () => {
      const r = await oldInst.report("223.160.115.214");
      return r.instanceId!;
    })());
    const migratedDevice = await db.queryOne<{ fingerprint: string }>("SELECT fingerprint FROM device_info WHERE id=?", [
      (await verifyDeviceMessageToken((await oldInst.report("223.160.115.214")).messageToken))!.deviceId,
    ]);
    assert.ok(migratedDevice);
    assert.notEqual(migratedDevice.fingerprint, legacyId.fingerprint);
    assert.ok(realKeyId);

    // 模拟已绑定 legacyFp 的实例记录直接迁移场景
    const migInst = createKeyInstaller(placeholderBase);
    const firstMig = await migInst.report("223.160.115.215");
    const migId1 = (await verifyDeviceMessageToken(firstMig.messageToken))!;
    const migUser = await createUser({ username: "mig_user", email: "mig@example.test", passwordHash: "hash" });
    await db.execute(
      "INSERT INTO device_instance_accounts(instance_id,user_id,first_seen_at,last_seen_at) VALUES(?,?,?,?)",
      [migId1.instanceId!, migUser.id, Date.now(), Date.now()],
    );
    await db.execute("UPDATE device_verified_instances SET fingerprint=?, legacy_device_id=? WHERE id=?", [
      legacyId.fingerprint,
      legacyId.deviceId,
      migId1.instanceId!,
    ]);
    await db.execute(
      "INSERT INTO user_device_relations(user_id,device_kind,fingerprint,device_id,first_seen_at,last_seen_at,first_ip,last_ip,last_login_at,registered_here) VALUES(?,?,?,?,?,?,?,?,?,1)",
      [migUser.id, "android", legacyId.fingerprint, legacyId.deviceId, Date.now(), Date.now(), "223.160.115.215", "223.160.115.215", Date.now()],
    );
    const secondMig = await migInst.report("223.160.115.215");
    assert.equal(secondMig.id, firstMig.id);
    const legacyStill = await db.queryOne("SELECT 1 FROM user_device_relations WHERE user_id=? AND fingerprint=?", [
      migUser.id,
      legacyId.fingerprint,
    ]);
    assert.equal(legacyStill, null);
    const isolatedNow = await db.queryOne("SELECT 1 FROM user_device_relations WHERE user_id=? AND fingerprint=?", [
      migUser.id,
      migId1.fingerprint,
    ]);
    assert.ok(isolatedNow);

    // 4. 正常设备新人赠次防刷：仅设备首号赠送 + 同 IP 限额 + 仅手机号赠送开关
    const normalRep = await reportAndroidDevice(
      { ...placeholderBase, androidId: "real-normal-aid-001", model: "NormalPhone" },
      "198.51.100.10",
    );
    const normalId = (await verifyDeviceMessageToken(normalRep.messageToken))!;
    const n1 = await regWith(normalId, "198.51.100.10", { email: "n1@example.test", username: "norm_1" });
    const n2 = await regWith(normalId, "198.51.100.10", { email: "n2@example.test", username: "norm_2" });
    assert.equal((await getDownloadQuotaSnapshot("user", n1.id)).extraRemaining, 10);
    assert.equal((await getDownloadQuotaSnapshot("user", n2.id)).extraRemaining, 0);

    await configManager.set("auth.registerGiftPhoneOnly", true);
    const normalRep2 = await reportAndroidDevice(
      { ...placeholderBase, androidId: "real-normal-aid-002", model: "NormalPhone2" },
      "198.51.100.20",
    );
    const normalId2 = (await verifyDeviceMessageToken(normalRep2.messageToken))!;
    const nEmail = await regWith(normalId2, "198.51.100.20", { email: "ne@example.test", username: "norm_email" });
    assert.equal((await getDownloadQuotaSnapshot("user", nEmail.id)).extraRemaining, 0);

    const normalRep3 = await reportAndroidDevice(
      { ...placeholderBase, androidId: "real-normal-aid-003", model: "NormalPhone3" },
      "198.51.100.20",
    );
    const normalId3 = (await verifyDeviceMessageToken(normalRep3.messageToken))!;
    const nPhone = await regWith(normalId3, "198.51.100.20", { phone: "13800001111", username: "norm_phone" });
    assert.equal((await getDownloadQuotaSnapshot("user", nPhone.id)).extraRemaining, 10);

    // 5. 多人数公共兑换码同设备限兑一次 + 每日签到同指纹限 1 次
    const batch = await createRedemptionCodes({
      mode: "shared",
      customCode: "PUBLIC2026",
      rewardType: "extra_downloads",
      rewardAmount: 5,
      vipLevel: 1,
      maxUses: 10,
      expiresAt: null,
      remark: "公共福利码",
      createdBy: "admin",
    });
    assert.equal(batch.items.length, 1);
    await redeemCodeForUserTx(n1.id, "PUBLIC2026", normalId);
    await assert.rejects(
      redeemCodeForUserTx(n2.id, "PUBLIC2026", normalId),
      /当前设备已有其他账号兑换过该兑换码/,
    );

    const nowMs = Date.now();
    const todayKey = getBeijingPeriodKeys(nowMs).dayKey;
    const yesterdayKey = shiftBeijingDayKey(nowMs, -1);
    const checkinCfg = getActiveCheckinConfig();
    assert.equal(checkinCfg.maxAccountsPerDevicePerDay, 1);
    await executeDailyCheckinTx({
      userId: n1.id,
      todayKey,
      yesterdayKey,
      deviceKind: normalId.kind,
      deviceId: normalId.deviceId,
      deviceFingerprint: normalId.fingerprint,
      clientIp: "198.51.100.10",
      config: checkinCfg,
      nowMs,
    });
    await assert.rejects(
      executeDailyCheckinTx({
        userId: n2.id,
        todayKey,
        yesterdayKey,
        deviceKind: normalId.kind,
        deviceId: normalId.deviceId,
        deviceFingerprint: normalId.fingerprint,
        clientIp: "198.51.100.10",
        config: checkinCfg,
        nowMs,
      }),
      /今日签到账号数已达上限/,
    );

    // 6. 设备档案自选模块导出 (JSON / CSV / Markdown) 与敏感字段脱敏
    const jsonExport = await exportAdminDeviceArchive({
      kind: "android",
      deviceId: normalId.deviceId,
      rawFormat: "json",
      rawSections: "overview,accounts,auditLogs",
    });
    assert.equal(jsonExport.format, "json");
    const parsedJson = JSON.parse(jsonExport.content);
    assert.ok(parsedJson.overview && parsedJson.accounts && parsedJson.auditLogs);
    assert.equal(parsedJson.instances, undefined);
    assert.equal(jsonExport.content.includes("password_hash"), false);
    assert.equal(jsonExport.content.includes("public_key"), false);

    const csvExport = await exportAdminDeviceArchive({
      kind: "android",
      deviceId: repA.id,
      rawFormat: "csv",
      rawSections: "",
    });
    assert.ok(csvExport.content.startsWith("\ufeff"));
    assert.ok(csvExport.content.includes("# 基本信息"));
    assert.ok(csvExport.content.includes("# 安装实例"));

    const mdExport = await exportAdminDeviceArchive({
      kind: "android",
      deviceId: repA.id,
      rawFormat: "markdown",
      rawSections: "overview,instances",
    });
    assert.ok(mdExport.content.includes("# 设备档案导出报告"));
    assert.ok(mdExport.content.includes("## 安装实例"));

    // 7. 明文 androidId 落库 + 同指纹硬件参数变化审计与导出
    const hwBase = {
      ...placeholderBase,
      androidId: "hw-watch-aid-001",
      model: "WatchModel",
      extras: { totalMemoryMB: 15113, totalStorageMB: 512000 },
    };
    const hw1 = await reportAndroidDevice(hwBase, "198.51.100.30");
    const hwRow = await db.queryOne<{ extra_info: string }>("SELECT extra_info FROM device_info WHERE id=?", [hw1.id]);
    assert.equal(JSON.parse(hwRow!.extra_info).androidId, "hw-watch-aid-001");
    assert.equal(JSON.parse(hwRow!.extra_info).totalStorageMB, 512000);

    // 完全相同再次上报：不新增审计日志
    await reportAndroidDevice(hwBase, "198.51.100.30");
    assert.equal((await listUserDeviceAudit({ kind: "android", deviceId: hw1.id }, 0, 20)).total, 1);

    // 同一指纹但内存和存储空间变化：记录 device_report_changed 与 DEVICE_HARDWARE_MISMATCH
    await reportAndroidDevice(
      { ...hwBase, extras: { totalMemoryMB: 11121, totalStorageMB: 256000 } },
      "198.51.100.30",
    );
    const hwLogs = await listUserDeviceAudit({ kind: "android", deviceId: hw1.id }, 0, 20);
    assert.equal(hwLogs.total, 2);
    assert.equal(hwLogs.list[0].eventType, "device_report_changed");
    assert.equal(hwLogs.list[0].errorCode, "DEVICE_HARDWARE_MISMATCH");
    assert.ok(String(hwLogs.list[0].snapshot.changedSummary).includes("15113 → 11121"));
    assert.ok(String(hwLogs.list[0].snapshot.changedSummary).includes("512000 → 256000"));

    const hwExport = await exportAdminDeviceArchive({
      kind: "android",
      deviceId: hw1.id,
      rawFormat: "markdown",
      rawSections: "overview,auditLogs",
    });
    assert.ok(hwExport.content.includes("hw-watch-aid-001"));
    assert.ok(hwExport.content.includes("15113 → 11121"));
  } finally {
    await db.close();
    rmSync(dir, { recursive: true, force: true });
  }
});
