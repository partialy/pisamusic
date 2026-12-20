import { createHash, randomUUID } from "node:crypto";
import { recordDeviceDailyActivity } from "../db/analyticsStore";
import { getAppDb } from "../db/appDb";
import { authScopeKey, lockAuthScopes } from "../db/authGuardLockStore";
import type { DbTransaction } from "../db/core/types";
import { rememberDeviceDownloadIdentity } from "../db/deviceDownloadQuotaStore";
import {
  consumeDeviceInstanceChallenge,
  DeviceProofError,
  familyRequiresReview,
  issueDeviceInstanceChallenge,
  readVerifiedInstance,
  validateDevicePublicKey,
  validateInstallationId,
} from "../db/deviceInstanceStore";
import { recordDeviceReportAudit } from "../db/userDeviceAuditStore";
import { getDeviceMessageJwtSecret, issueDeviceMessageToken } from "../middleware/deviceMessageToken";
import { DeviceReportValidationError } from "./androidDeviceIdentityPolicy";
import {
  buildBoundedExtraInfoJson,
  buildDesktopAuditSnapshot,
  parseExtraRecord,
  snapshotFromExistingDesktopRow,
} from "./deviceReportSnapshot";

export type DesktopIdentityMode =
  | "hardware_uuid"
  | "os_machine_id"
  | "key_fallback"
  | "client_fallback";

const PLACEHOLDER_MACHINE_IDS = new Set([
  "03000200-0400-0500-0006-000700080009",
  "00000000-0000-0000-0000-000000000000",
  "ffffffff-ffff-ffff-ffff-ffffffffffff",
  "default string",
  "to be filled by o.e.m.",
  "not specified",
  "not applicable",
  "none",
  "unknown",
  "null",
  "undefined",
  "empty",
  "n/a",
  "system serial number",
  "chassis serial number",
  "base board serial number",
  "invalid",
  "123456789",
  "1234567890",
]);

const CHALLENGE_DEVICE_ID = "pending-desktop-proof";
const PENDING_DEVICE_ROW_ID = "00000000-0000-4000-8000-000000000000";

export function isPlaceholderDesktopMachineId(raw: string): boolean {
  const normalized = raw.trim().replace(/^\{+|\}+$/g, "").toLowerCase();
  if (!normalized || normalized.length < 6 || normalized.length > 128) return true;
  if (PLACEHOLDER_MACHINE_IDS.has(normalized)) return true;
  const compact = normalized.replace(/[-_\s]/g, "");
  if (!compact) return true;
  return /^0+$/.test(compact) || /^f+$/.test(compact) || /^(.)\1+$/.test(compact);
}

export function normalizeDesktopMachineId(raw: unknown): string | undefined {
  if (typeof raw !== "string") return undefined;
  const normalized = raw.trim().replace(/^\{+|\}+$/g, "").toLowerCase();
  if (!normalized || isPlaceholderDesktopMachineId(normalized)) return undefined;
  return normalized;
}

export function hashDesktopMachineIdDigest(raw: string): string {
  return createHash("sha256")
    .update(`pisa-desktop-id-digest-v1\0${raw}`, "utf8")
    .digest("hex")
    .slice(0, 16);
}

/**
 * 方案 A：彻底移除 hostname 与 arch 参与指纹计算；
 * 主板 UUID 有效时以主板 UUID 为主，占位或缺失时降级 OS Machine ID，均不可用时回退至公钥实例或 clientId+platform。
 */
export function resolveDesktopIdentityTarget(params: {
  hardwareId?: string;
  osMachineId?: string;
  clientId: string;
  platform: string;
  keyId?: string;
}): {
  fingerprint: string;
  identityMode: DesktopIdentityMode;
  hardwareIdDigest?: string;
  osMachineIdDigest?: string;
} {
  const platform = params.platform.trim().toLowerCase();
  const hardwareId = normalizeDesktopMachineId(params.hardwareId);
  const osMachineId = normalizeDesktopMachineId(params.osMachineId);
  const hardwareIdDigest = hardwareId ? hashDesktopMachineIdDigest(hardwareId) : undefined;
  const osMachineIdDigest = osMachineId ? hashDesktopMachineIdDigest(osMachineId) : undefined;

  if (hardwareId) {
    return {
      fingerprint: createHash("sha256")
        .update(`pisa-desktop-hw-v1\0${platform}\0${hardwareId}`, "utf8")
        .digest("hex"),
      identityMode: "hardware_uuid",
      hardwareIdDigest,
      ...(osMachineIdDigest ? { osMachineIdDigest } : {}),
    };
  }
  if (osMachineId) {
    return {
      fingerprint: createHash("sha256")
        .update(`pisa-desktop-os-v1\0${platform}\0${osMachineId}`, "utf8")
        .digest("hex"),
      identityMode: "os_machine_id",
      ...(osMachineIdDigest ? { osMachineIdDigest } : {}),
    };
  }
  if (params.keyId) {
    return {
      fingerprint: createHash("sha256")
        .update(`pisa-desktop-key-v1\0${platform}\0${params.keyId}`, "utf8")
        .digest("hex"),
      identityMode: "key_fallback",
    };
  }
  return {
    fingerprint: createHash("sha256")
      .update(`pisa-desktop-client-v1\0${params.clientId.trim()}\0${platform}`, "utf8")
      .digest("hex"),
    identityMode: "client_fallback",
  };
}

function isActivelyLocked(row: Record<string, unknown> | null | undefined, now: number): boolean {
  if (!row || Number(row.locked ?? 0) === 0) return false;
  return row.lock_end_time == null || Number(row.lock_end_time) > now;
}

function mergeLockState(
  existing: Record<string, unknown> | null | undefined,
  oldDevice: Record<string, unknown> | null | undefined,
  now: number,
): { locked: number; lockEndTime: number | null } {
  const active = [existing, oldDevice].filter((row) => isActivelyLocked(row, now)) as Record<string, unknown>[];
  if (!active.length) {
    return { locked: 0, lockEndTime: null };
  }
  if (active.some((row) => row.lock_end_time == null)) {
    return { locked: 1, lockEndTime: null };
  }
  const maxEnd = Math.max(...active.map((row) => Number(row.lock_end_time)));
  return { locked: 1, lockEndTime: maxEnd };
}

function buildDesktopScopeKeys(fps: string[]): string[] {
  const uniqueFps = [...new Set(fps)].sort();
  const keys: string[] = [];
  for (const fp of uniqueFps) {
    keys.push(
      authScopeKey("device-download", `desktop:${fp}`),
      authScopeKey("device-report", `desktop:${fp}`),
      authScopeKey("device-accounts", `desktop:${fp}`),
      authScopeKey("register", `desktop:${fp}`),
    );
  }
  return keys.sort();
}

async function migrateDesktopInstanceRelationsInTx(
  tx: DbTransaction,
  params: {
    instanceId: string;
    oldFp: string;
    oldDeviceId: string;
    newFp: string;
    newDeviceId: string;
  },
) {
  const accountRows = await tx.query<{ user_id: string }>(
    "SELECT user_id FROM device_instance_accounts WHERE instance_id = ?",
    [params.instanceId],
  );
  for (const { user_id: userId } of accountRows) {
    const oldRel = await tx.queryOne<{
      first_seen_at: number;
      last_seen_at: number;
      first_ip: string;
      last_ip: string;
      last_login_at: number | null;
      registered_here: number;
    }>(
      "SELECT first_seen_at, last_seen_at, first_ip, last_ip, last_login_at, registered_here FROM user_device_relations WHERE user_id = ? AND device_kind = 'desktop' AND fingerprint = ?",
      [userId, params.oldFp],
    );
    if (oldRel) {
      const histSuffix =
        tx.dialect === "mysql"
          ? " ON DUPLICATE KEY UPDATE first_seen_at=LEAST(first_seen_at,VALUES(first_seen_at))"
          : " ON CONFLICT(device_kind,fingerprint,user_id) DO UPDATE SET first_seen_at=MIN(first_seen_at,excluded.first_seen_at)";
      await tx.execute(
        `INSERT INTO device_account_history(device_kind,fingerprint,user_id,first_seen_at) VALUES(?,?,?,?)${histSuffix}`,
        ["desktop", params.newFp, userId, Number(oldRel.first_seen_at)],
      );
      const relSuffix =
        tx.dialect === "mysql"
          ? " ON DUPLICATE KEY UPDATE device_id=VALUES(device_id),last_seen_at=GREATEST(last_seen_at,VALUES(last_seen_at)),last_ip=VALUES(last_ip),last_login_at=COALESCE(VALUES(last_login_at),last_login_at),registered_here=GREATEST(registered_here,VALUES(registered_here))"
          : " ON CONFLICT(user_id,device_kind,fingerprint) DO UPDATE SET device_id=excluded.device_id,last_seen_at=MAX(last_seen_at,excluded.last_seen_at),last_ip=excluded.last_ip,last_login_at=COALESCE(excluded.last_login_at,last_login_at),registered_here=MAX(registered_here,excluded.registered_here)";
      await tx.execute(
        `INSERT INTO user_device_relations(user_id,device_kind,fingerprint,device_id,first_seen_at,last_seen_at,first_ip,last_ip,last_login_at,registered_here) VALUES(?,?,?,?,?,?,?,?,?,?)${relSuffix}`,
        [
          userId,
          "desktop",
          params.newFp,
          params.newDeviceId,
          Number(oldRel.first_seen_at),
          Number(oldRel.last_seen_at),
          oldRel.first_ip,
          oldRel.last_ip,
          oldRel.last_login_at,
          Number(oldRel.registered_here),
        ],
      );
      await tx.execute(
        "DELETE FROM user_device_relations WHERE user_id = ? AND device_kind = 'desktop' AND fingerprint = ?",
        [userId, params.oldFp],
      );
    }
    await tx.execute(
      "UPDATE device_registration_history SET fingerprint = ?, device_id = ? WHERE user_id = ? AND device_kind = 'desktop' AND fingerprint = ?",
      [params.newFp, params.newDeviceId, userId, params.oldFp],
    );
  }

  // 若旧指纹下已无其他验签实例，延续旧下载批次身份到新指纹。
  const remaining = await tx.queryOne<{ n: number }>(
    "SELECT COUNT(*) AS n FROM device_verified_instances WHERE device_kind = 'desktop' AND fingerprint = ?",
    [params.oldFp],
  );
  if (Number(remaining?.n ?? 0) === 0 && params.oldDeviceId) {
    await tx.execute(
      "UPDATE device_download_identities SET fingerprint = ? WHERE device_kind = 'desktop' AND device_id = ? AND fingerprint = ?",
      [params.newFp, params.oldDeviceId, params.oldFp],
    );
  }
}

export async function reportVerifiedDesktopDevice(params: {
  body: Record<string, unknown>;
  clientId: string;
  deviceName: string;
  hostname: string;
  osName: string;
  osVersion: string;
  platform: string;
  arch: string;
  appVersion: string;
  extraPatch: Record<string, unknown>;
  ip: string;
}): Promise<{
  id: string;
  messageToken: string;
  locked: boolean;
  lockEndTime: number | null;
  lastActiveAt: number;
  firstSeenAt: number;
  identityChallenge?: string;
  instanceId?: string;
} | null> {
  const { body } = params;
  if (body.identityPublicKey === undefined || body.identityPublicKey === null) {
    return null;
  }

  let installationId: string;
  let key: ReturnType<typeof validateDevicePublicKey>;
  try {
    installationId = validateInstallationId(body.installationId);
    key = validateDevicePublicKey(body.identityPublicKey);
  } catch (err) {
    if (err instanceof DeviceProofError) throw new DeviceReportValidationError(err.message);
    throw err;
  }

  const target = resolveDesktopIdentityTarget({
    hardwareId: typeof body.hardwareId === "string" ? body.hardwareId : undefined,
    osMachineId: typeof body.osMachineId === "string" ? body.osMachineId : undefined,
    clientId: params.clientId,
    platform: params.platform,
    keyId: key.id,
  });
  const targetFp = target.fingerprint;
  const secret = getDeviceMessageJwtSecret();

  if (!body.identityChallenge && !body.identitySignature) {
    const existing = await getAppDb().queryOne<{
      id: string;
      locked: number;
      lock_end_time: number | null;
      last_active_at: number;
      first_seen_at: number;
    }>("SELECT id, locked, lock_end_time, last_active_at, first_seen_at FROM desktop_device_info WHERE fingerprint = ?", [
      targetFp,
    ]);
    const now = Date.now();
    const identityChallenge = issueDeviceInstanceChallenge(
      {
        kind: "desktop",
        fingerprint: targetFp,
        deviceId: CHALLENGE_DEVICE_ID,
        installationId,
        keyId: key.id,
      },
      secret,
    );
    return {
      id: existing?.id ?? PENDING_DEVICE_ROW_ID,
      messageToken: "",
      identityChallenge,
      locked: existing ? Number(existing.locked) !== 0 : false,
      lockEndTime: existing?.lock_end_time ?? null,
      lastActiveAt: existing ? Number(existing.last_active_at) : now,
      firstSeenAt: existing ? Number(existing.first_seen_at) : now,
    };
  }

  const preCheck = await readVerifiedInstance(key.id);
  const lockFps =
    preCheck && preCheck.fingerprint !== targetFp ? [targetFp, preCheck.fingerprint] : [targetFp];

  return getAppDb().transaction(async (tx) => {
    await lockAuthScopes(tx, buildDesktopScopeKeys(lockFps));

    try {
      await consumeDeviceInstanceChallenge(
        tx,
        {
          kind: "desktop",
          fingerprint: targetFp,
          deviceId: CHALLENGE_DEVICE_ID,
          installationId,
          key,
        },
        body,
        secret,
      );
    } catch (err) {
      if (err instanceof DeviceProofError) throw new DeviceReportValidationError(err.message);
      throw err;
    }

    const previous = await readVerifiedInstance(key.id, tx);
    if (previous && (previous.device_kind !== "desktop" || previous.installation_id !== installationId)) {
      throw new DeviceReportValidationError("设备密钥与原安装实例不匹配，请联系管理员");
    }

    if (previous && previous.fingerprint !== targetFp && !lockFps.includes(previous.fingerprint)) {
      await lockAuthScopes(tx, buildDesktopScopeKeys([previous.fingerprint]));
    }

    const now = Date.now();
    const oldDevice =
      previous && previous.fingerprint !== targetFp
        ? await tx.queryOne<Record<string, unknown>>(
            "SELECT * FROM desktop_device_info WHERE fingerprint = ?",
            [previous.fingerprint],
          )
        : null;
    const existing = await tx.queryOne<Record<string, unknown>>(
      "SELECT * FROM desktop_device_info WHERE fingerprint = ?",
      [targetFp],
    );

    const fallbackBaseline = existing
      ? snapshotFromExistingDesktopRow(existing)
      : oldDevice
        ? snapshotFromExistingDesktopRow(oldDevice)
        : undefined;

    const mergedLock = mergeLockState(existing, oldDevice, now);
    const mergedExtra = buildBoundedExtraInfoJson(
      String(existing?.extra_info ?? oldDevice?.extra_info ?? "{}"),
      {
        ...params.extraPatch,
        clientId: params.clientId,
        identityMode: target.identityMode,
        ...(target.hardwareIdDigest ? { hardwareIdDigest: target.hardwareIdDigest } : {}),
        ...(target.osMachineIdDigest ? { osMachineIdDigest: target.osMachineIdDigest } : {}),
      },
    );

    if (existing) {
      await tx.execute(
        `UPDATE desktop_device_info SET
          device_name = ?, hostname = ?, os_name = ?, os_version = ?,
          platform = ?, arch = ?, app_version = ?,
          locked = ?, lock_end_time = ?,
          last_active_at = ?, last_seen_ip = ?, extra_info = ?
        WHERE fingerprint = ?`,
        [
          params.deviceName,
          params.hostname,
          params.osName,
          params.osVersion,
          params.platform,
          params.arch,
          params.appVersion,
          mergedLock.locked,
          mergedLock.lockEndTime,
          now,
          params.ip,
          mergedExtra,
          targetFp,
        ],
      );
    } else {
      const firstSeenAt = oldDevice ? Number(oldDevice.first_seen_at ?? now) : now;
      const firstSeenIp =
        oldDevice && typeof oldDevice.first_seen_ip === "string" && oldDevice.first_seen_ip
          ? oldDevice.first_seen_ip
          : params.ip;
      await tx.execute(
        `INSERT INTO desktop_device_info (
          id, fingerprint, device_name, hostname, os_name, os_version, platform,
          arch, app_version, locked, lock_end_time, first_seen_at, last_active_at,
          first_seen_ip, last_seen_ip, extra_info
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        [
          randomUUID(),
          targetFp,
          params.deviceName,
          params.hostname,
          params.osName,
          params.osVersion,
          params.platform,
          params.arch,
          params.appVersion,
          mergedLock.locked,
          mergedLock.lockEndTime,
          firstSeenAt,
          now,
          firstSeenIp,
          params.ip,
          mergedExtra,
        ],
      );
    }

    const out = await tx.queryOne<{
      id: string;
      locked: number;
      lock_end_time: number | null;
      last_active_at: number;
      first_seen_at: number;
    }>(
      "SELECT id, locked, lock_end_time, last_active_at, first_seen_at FROM desktop_device_info WHERE fingerprint = ?",
      [targetFp],
    );
    if (!out) throw new Error("写入后读取失败");

    let instanceVersion: number;
    if (!previous) {
      instanceVersion = 1;
      await tx.execute(
        "INSERT INTO device_verified_instances(id,device_kind,fingerprint,installation_id,legacy_device_id,public_key,group_id,reviewed,token_version,first_seen_at,last_seen_at,last_ip) VALUES(?,?,?,?,?,?,?,0,1,?,?,?)",
        [
          key.id,
          "desktop",
          targetFp,
          installationId,
          out.id,
          key.encoded,
          "legacy",
          now,
          now,
          params.ip.slice(0, 64),
        ],
      );
    } else if (previous.fingerprint === targetFp) {
      instanceVersion = Number(previous.token_version);
      await tx.execute(
        "UPDATE device_verified_instances SET legacy_device_id=?,last_seen_at=?,last_ip=? WHERE id=?",
        [out.id, now, params.ip.slice(0, 64), key.id],
      );
    } else {
      const targetNeedsReview = await familyRequiresReview(
        { kind: "desktop", fingerprint: targetFp },
        tx,
      );
      const nextReviewed = targetNeedsReview ? 0 : 1;
      instanceVersion = Number(previous.token_version) + 1;
      await tx.execute(
        "UPDATE device_verified_instances SET fingerprint=?,legacy_device_id=?,group_id='legacy',reviewed=?,token_version=token_version+1,last_seen_at=?,last_ip=? WHERE id=?",
        [targetFp, out.id, nextReviewed, now, params.ip.slice(0, 64), key.id],
      );
      await migrateDesktopInstanceRelationsInTx(tx, {
        instanceId: key.id,
        oldFp: previous.fingerprint,
        oldDeviceId: oldDevice ? String(oldDevice.id) : previous.legacy_device_id,
        newFp: targetFp,
        newDeviceId: out.id,
      });
    }

    const verified = {
      kind: "desktop" as const,
      deviceId: out.id,
      fingerprint: targetFp,
      installationId,
      instanceId: key.id,
      instanceVersion,
    };
    await rememberDeviceDownloadIdentity(tx, verified);

    try {
      await recordDeviceDailyActivity({
        deviceType: "desktop",
        deviceId: out.id,
        appVersion: params.appVersion,
        occurredAt: now,
      });
    } catch (err) {
      // eslint-disable-next-line no-console
      console.warn("[analytics] recordDeviceDailyActivity (desktop verified) failed:", err);
    }

    await recordDeviceReportAudit(
      verified,
      params.ip,
      buildDesktopAuditSnapshot({
        clientId: params.clientId,
        deviceName: params.deviceName,
        hostname: params.hostname,
        osName: params.osName,
        osVersion: params.osVersion,
        platform: params.platform,
        arch: params.arch,
        appVersion: params.appVersion,
        verifiedInstanceId: key.id,
        extra: parseExtraRecord(mergedExtra),
      }),
      fallbackBaseline,
    );

    return {
      id: out.id,
      messageToken: issueDeviceMessageToken(verified),
      instanceId: key.id,
      locked: Number(out.locked) !== 0,
      lockEndTime: out.lock_end_time,
      lastActiveAt: Number(out.last_active_at),
      firstSeenAt: Number(out.first_seen_at),
    };
  });
}
