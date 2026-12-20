import assert from "node:assert/strict";
import { generateKeyPairSync, randomUUID, sign } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";
import { configManager } from "../config/configManager";
import { initializeDatabase } from "../db/appDb";
import { createUser } from "../db/userStore";
import { verifyDeviceMessageToken } from "../middleware/deviceMessageToken";
import { associateReportedDevice, desktopDeviceFingerprint, reportDesktopDevice } from "./deviceReportService";

function createDesktopInstaller() {
  const key = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const installationId = randomUUID();
  const publicKey = key.publicKey.export({ format: "der", type: "spki" }).toString("base64");
  const report = async (body: Record<string, unknown>, ip = "198.51.100.10") => {
    const payload = { ...body, installationId, identityPublicKey: publicKey };
    const initial = await reportDesktopDevice(payload, ip);
    assert.ok(initial.identityChallenge);
    assert.equal(initial.messageToken, "");
    const signature = sign(
      "sha256",
      Buffer.from("pisa-device-proof-v1\n" + initial.identityChallenge),
      key.privateKey,
    ).toString("base64");
    return reportDesktopDevice(
      { ...payload, identityChallenge: initial.identityChallenge, identitySignature: signature },
      ip,
    );
  };
  return { key, installationId, publicKey, report };
}

test("桌面端硬件指纹稳定识别、占位降级、旧实例平滑迁移与封禁继承", async () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), "pisa-desktop-identity-"));
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = path.join(dir, "fixture.db");
  const db = await initializeDatabase();

  try {
    await configManager.initialize();

    const baseDesktop = {
      deviceName: "WIN-OLD-NAME",
      hostname: "WIN-OLD-NAME",
      osName: "Windows_NT",
      osVersion: "10.0.22631",
      platform: "win32",
      arch: "x64",
      appVersion: "3.5.1",
    };

    // 1. 修改 hostname、deviceName、arch 后仍命中同一设备且不报错
    const pc1 = createDesktopInstaller();
    const hwId = "4c4c4544-0050-5810-8053-b5c04f423233";
    const r1 = await pc1.report({
      ...baseDesktop,
      clientId: randomUUID(),
      hardwareId: hwId,
      osMachineId: "11111111-2222-3333-4444-555555555555",
    });
    const r1Renamed = await pc1.report({
      ...baseDesktop,
      deviceName: "MY-NEW-PC",
      hostname: "MY-NEW-PC",
      arch: "arm64",
      clientId: randomUUID(),
      hardwareId: hwId.toUpperCase(),
      osMachineId: "99999999-8888-7777-6666-555555555555",
    });
    assert.equal(r1Renamed.id, r1.id);

    // 2. 卸载重装（新 clientId、新 installationId、新公钥）但相同主板 UUID 仍命中同一设备记录
    const pc1Reinstall = createDesktopInstaller();
    const r1Reinstall = await pc1Reinstall.report({
      ...baseDesktop,
      clientId: randomUUID(),
      hostname: "REINSTALLED-HOST",
      hardwareId: hwId,
    });
    assert.equal(r1Reinstall.id, r1.id);

    // 3. 主板 UUID 命中占位值时降级为 osMachineId，两台不同 osMachineId 的电脑不串号
    const placeholderPcA = createDesktopInstaller();
    const placeholderPcB = createDesktopInstaller();
    const pA = await placeholderPcA.report({
      ...baseDesktop,
      clientId: randomUUID(),
      hardwareId: "03000200-0400-0500-0006-000700080009",
      osMachineId: "aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb",
    });
    const pB = await placeholderPcB.report({
      ...baseDesktop,
      clientId: randomUUID(),
      hardwareId: "FFFFFFFF-FFFF-FFFF-FFFF-FFFFFFFFFFFF",
      osMachineId: "cccccccc-1111-2222-3333-dddddddddddd",
    });
    assert.notEqual(pA.id, pB.id);

    // 4. 双占位或缺失时按各自公钥实例隔离
    const noIdA = createDesktopInstaller();
    const noIdB = createDesktopInstaller();
    const nA = await noIdA.report({
      ...baseDesktop,
      clientId: "shared-clone-client-id",
      hardwareId: "To be filled by O.E.M.",
      osMachineId: "00000000-0000-0000-0000-000000000000",
    });
    const nB = await noIdB.report({
      ...baseDesktop,
      clientId: "shared-clone-client-id",
      hardwareId: "Default string",
    });
    assert.notEqual(nA.id, nB.id);

    // 5. 模拟旧版已入库（含 hostname 旧指纹）且处于封禁状态并已关联账号的实例，覆盖升级后平滑迁移并继承封禁
    const legacyPc = createDesktopInstaller();
    const legacyClientId = randomUUID();
    const legacyFp = desktopDeviceFingerprint(legacyClientId, "OLD-HOSTNAME", "win32", "x64");
    const legacyDeviceId = randomUUID();
    const legacyKeyHash = (await import("node:crypto"))
      .createHash("sha256")
      .update(Buffer.from(legacyPc.publicKey, "base64"))
      .digest("hex");
    const now = Date.now();
    const lockUntil = now + 86_400_000;
    const user = await createUser({
      email: "legacy-desktop@example.test",
      username: "legacy_desktop_user",
      passwordHash: "hash",
    });

    await db.execute(
      `INSERT INTO desktop_device_info(
        id, fingerprint, device_name, hostname, os_name, os_version, platform, arch, app_version,
        locked, lock_end_time, first_seen_at, last_active_at, first_seen_ip, last_seen_ip, extra_info
      ) VALUES(?,?,?,?,?,?,?,?,?,1,?,?,?,?,?,?)`,
      [
        legacyDeviceId,
        legacyFp,
        "OLD-HOSTNAME",
        "OLD-HOSTNAME",
        "Windows_NT",
        "10.0.19045",
        "win32",
        "x64",
        "3.4.0",
        lockUntil,
        now - 10_000,
        now - 1_000,
        "198.51.100.1",
        "198.51.100.1",
        JSON.stringify({ clientId: legacyClientId }),
      ],
    );
    await db.execute(
      `INSERT INTO device_verified_instances(
        id, device_kind, fingerprint, installation_id, legacy_device_id, public_key,
        group_id, reviewed, token_version, first_seen_at, last_seen_at, last_ip
      ) VALUES(?,?,?,?,?,?,'legacy',1,1,?,?,?)`,
      [
        legacyKeyHash,
        "desktop",
        legacyFp,
        legacyPc.installationId,
        legacyDeviceId,
        legacyPc.publicKey,
        now - 10_000,
        now - 1_000,
        "198.51.100.1",
      ],
    );
    await db.execute(
      "INSERT INTO device_instance_accounts(instance_id, user_id, first_seen_at, last_seen_at) VALUES(?,?,?,?)",
      [legacyKeyHash, user.id, now - 10_000, now - 1_000],
    );
    await db.execute(
      `INSERT INTO user_device_relations(
        user_id, device_kind, fingerprint, device_id, first_seen_at, last_seen_at, first_ip, last_ip, last_login_at, registered_here
      ) VALUES(?,?,?,?,?,?,?,?,?,1)`,
      [user.id, "desktop", legacyFp, legacyDeviceId, now - 10_000, now - 1_000, "198.51.100.1", "198.51.100.1", now - 1_000],
    );

    const upgraded = await legacyPc.report({
      ...baseDesktop,
      deviceName: "RENAMED-HOST",
      hostname: "RENAMED-HOST",
      clientId: randomUUID(),
      hardwareId: "88887777-6666-5555-4444-333322221111",
    });
    assert.equal(upgraded.locked, true);
    assert.equal(upgraded.lockEndTime, lockUntil);
    const upgradedIdentity = await verifyDeviceMessageToken(upgraded.messageToken);
    assert.ok(upgradedIdentity);
    assert.notEqual(upgradedIdentity!.fingerprint, legacyFp);
    await associateReportedDevice(upgraded, user.id, "198.51.100.2");

    const migratedRel = await db.queryOne<{ device_id: string }>(
      "SELECT device_id FROM user_device_relations WHERE user_id=? AND device_kind='desktop' AND fingerprint=?",
      [user.id, upgradedIdentity!.fingerprint],
    );
    assert.equal(migratedRel?.device_id, upgraded.id);

    const oldRowStillExists = await db.queryOne("SELECT 1 FROM desktop_device_info WHERE id=?", [legacyDeviceId]);
    assert.ok(oldRowStillExists);

    // 6. 安全底线：同一公钥更换不同 installationId 仍严格拒绝
    await assert.rejects(
      async () => {
        const fakeBody = {
          ...baseDesktop,
          clientId: randomUUID(),
          hardwareId: hwId,
          installationId: randomUUID(),
          identityPublicKey: pc1.publicKey,
        };
        const init = await reportDesktopDevice(fakeBody, "198.51.100.99");
        const sig = sign(
          "sha256",
          Buffer.from("pisa-device-proof-v1\n" + init.identityChallenge),
          pc1.key.privateKey,
        ).toString("base64");
        await reportDesktopDevice(
          { ...fakeBody, identityChallenge: init.identityChallenge, identitySignature: sig },
          "198.51.100.99",
        );
      },
      /设备密钥与原安装实例不匹配，请联系管理员/,
    );
  } finally {
    await db.close();
    rmSync(dir, { recursive: true, force: true });
  }
});
