import { createHash, randomUUID } from "node:crypto";
import { recordDeviceDailyActivity } from "../db/analyticsStore";
import { getAppDb } from "../db/appDb";
import { authScopeKey, lockAuthScopes } from "../db/authGuardLockStore";
import type { DbTransaction } from "../db/core/types";
import { rememberDeviceDownloadIdentity } from "../db/deviceDownloadQuotaStore";
import {
  consumeDeviceInstanceChallenge,
  DeviceProofError,
  issueDeviceInstanceChallenge,
  readVerifiedInstance,
  validateDevicePublicKey,
  validateInstallationId,
} from "../db/deviceInstanceStore";
import { recordDeviceReportAudit } from "../db/userDeviceAuditStore";
import {
  buildAndroidAuditSnapshot,
  buildBoundedExtraInfoJson,
  parseExtraRecord,
  snapshotFromExistingAndroidRow,
} from "./deviceReportSnapshot";
import { getDeviceMessageJwtSecret, issueDeviceMessageToken } from "../middleware/deviceMessageToken";

export class DeviceReportValidationError extends Error {}

export type AndroidIdentityMode = "standard" | "keystore_fallback" | "legacy_placeholder";

export type AndroidIdentityExtraMeta = {
  androidIdPlaceholder?: boolean;
  identityMode?: AndroidIdentityMode;
};

const PLACEHOLDER_ANDROID_IDS = new Set([
  "9774d56d682e549c",
  "unknown",
  "null",
  "undefined",
  "default",
  "none",
  "empty",
  "android_id",
  "android",
  "1234567890abcdef",
  "abcdef1234567890",
]);

const CHALLENGE_DEVICE_ID = "pending-keystore-proof";
const PENDING_DEVICE_ROW_ID = "00000000-0000-4000-8000-000000000000";

export function isPlaceholderAndroidId(raw: string): boolean {
  const normalized = raw.trim().toLowerCase();
  if (!normalized) return true;
  if (PLACEHOLDER_ANDROID_IDS.has(normalized)) return true;
  const compact = normalized.replace(/-/g, "");
  if (!compact) return true;
  return /^0+$/.test(compact) || /^f+$/.test(compact);
}

export function androidKeystoreFallbackFingerprint(keyId: string, model: string): string {
  return createHash("sha256")
    .update(`pisa-aid-key-v1\0${keyId.trim()}\0${model.trim()}`, "utf8")
    .digest("hex");
}

export function parseAndroidIdentityExtra(extraJson: string | null | undefined): AndroidIdentityExtraMeta {
  if (!extraJson) return {};
  try {
    const parsed = JSON.parse(extraJson) as Record<string, unknown>;
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return {};
    const mode = parsed.identityMode;
    return {
      androidIdPlaceholder: parsed.androidIdPlaceholder === true,
      identityMode:
        mode === "standard" || mode === "keystore_fallback" || mode === "legacy_placeholder"
          ? mode
          : undefined,
    };
  } catch {
    return {};
  }
}

function mergeExtra(existingStr: string, patch: Record<string, unknown>): string {
  let base: Record<string, unknown> = {};
  try {
    const parsed = JSON.parse(existingStr) as unknown;
    if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
      base = parsed as Record<string, unknown>;
    }
  } catch {
    base = {};
  }
  return JSON.stringify({ ...base, ...patch });
}

async function migrateLegacyInstanceAccountsInTx(
  tx: DbTransaction,
  params: { instanceId: string; legacyFp: string; isolatedFp: string; newDeviceId: string },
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
      "SELECT first_seen_at, last_seen_at, first_ip, last_ip, last_login_at, registered_here FROM user_device_relations WHERE user_id = ? AND device_kind = 'android' AND fingerprint = ?",
      [userId, params.legacyFp],
    );
    if (oldRel) {
      const histSuffix = tx.dialect === "mysql"
        ? " ON DUPLICATE KEY UPDATE first_seen_at=LEAST(first_seen_at,VALUES(first_seen_at))"
        : " ON CONFLICT(device_kind,fingerprint,user_id) DO UPDATE SET first_seen_at=MIN(first_seen_at,excluded.first_seen_at)";
      await tx.execute(
        `INSERT INTO device_account_history(device_kind,fingerprint,user_id,first_seen_at) VALUES(?,?,?,?)${histSuffix}`,
        ["android", params.isolatedFp, userId, Number(oldRel.first_seen_at)],
      );
      const relSuffix = tx.dialect === "mysql"
        ? " ON DUPLICATE KEY UPDATE device_id=VALUES(device_id),last_seen_at=GREATEST(last_seen_at,VALUES(last_seen_at)),last_ip=VALUES(last_ip),last_login_at=COALESCE(VALUES(last_login_at),last_login_at),registered_here=GREATEST(registered_here,VALUES(registered_here))"
        : " ON CONFLICT(user_id,device_kind,fingerprint) DO UPDATE SET device_id=excluded.device_id,last_seen_at=MAX(last_seen_at,excluded.last_seen_at),last_ip=excluded.last_ip,last_login_at=COALESCE(excluded.last_login_at,last_login_at),registered_here=MAX(registered_here,excluded.registered_here)";
      await tx.execute(
        `INSERT INTO user_device_relations(user_id,device_kind,fingerprint,device_id,first_seen_at,last_seen_at,first_ip,last_ip,last_login_at,registered_here) VALUES(?,?,?,?,?,?,?,?,?,?)${relSuffix}`,
        [
          userId,
          "android",
          params.isolatedFp,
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
        "DELETE FROM user_device_relations WHERE user_id = ? AND device_kind = 'android' AND fingerprint = ?",
        [userId, params.legacyFp],
      );
    }
    await tx.execute(
      "UPDATE device_registration_history SET fingerprint = ?, device_id = ? WHERE user_id = ? AND device_kind = 'android' AND fingerprint = ?",
      [params.isolatedFp, params.newDeviceId, userId, params.legacyFp],
    );
  }
}

export async function reportPlaceholderAndroidDevice(params: {
  body: Record<string, unknown>;
  legacyFp: string;
  androidId: string;
  model: string;
  deviceName: string;
  brand: string;
  osVersion: string;
  sdkT: number;
  appVersion: string;
  appVcT: number;
  cc: string | null;
  tz: string | null;
  loc: string | null;
  extraPatch: Record<string, unknown>;
  ip: string;
  firstInstallTime: number | null;
  lastUpdateTime: number | null;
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

  const isolatedFp = androidKeystoreFallbackFingerprint(key.id, params.model);
  const secret = getDeviceMessageJwtSecret();

  if (!body.identityChallenge && !body.identitySignature) {
    const existing = await getAppDb().queryOne<{
      id: string;
      locked: number;
      lock_end_time: number | null;
      last_active_at: number;
      first_seen_at: number;
    }>("SELECT id, locked, lock_end_time, last_active_at, first_seen_at FROM device_info WHERE fingerprint = ?", [isolatedFp]);
    const now = Date.now();
    const identityChallenge = issueDeviceInstanceChallenge(
      { kind: "android", fingerprint: isolatedFp, deviceId: CHALLENGE_DEVICE_ID, installationId, keyId: key.id },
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

  return getAppDb().transaction(async (tx) => {
    await lockAuthScopes(tx, [
      authScopeKey("device-download", "android:" + isolatedFp),
      authScopeKey("device-download", "android:" + params.legacyFp),
      authScopeKey("device-report", "android:" + isolatedFp),
      authScopeKey("device-report", "android:" + params.legacyFp),
      authScopeKey("device-accounts", "android:" + isolatedFp),
      authScopeKey("device-accounts", "android:" + params.legacyFp),
      authScopeKey("register", "android:" + isolatedFp),
      authScopeKey("register", "android:" + params.legacyFp),
    ]);

    try {
      await consumeDeviceInstanceChallenge(
        tx,
        { kind: "android", fingerprint: isolatedFp, deviceId: CHALLENGE_DEVICE_ID, installationId, key },
        body,
        secret,
      );
    } catch (err) {
      if (err instanceof DeviceProofError) throw new DeviceReportValidationError(err.message);
      throw err;
    }

    const previous = await readVerifiedInstance(key.id, tx);
    if (
      previous &&
      (previous.device_kind !== "android" ||
        previous.installation_id !== installationId ||
        (previous.fingerprint !== isolatedFp && previous.fingerprint !== params.legacyFp))
    ) {
      throw new DeviceReportValidationError("设备密钥与原安装实例不匹配，请联系管理员");
    }

    const now = Date.now();
    const existing = await tx.queryOne<Record<string, unknown>>(
      "SELECT * FROM device_info WHERE fingerprint = ?",
      [isolatedFp],
    );
    const fallbackBaseline = existing ? snapshotFromExistingAndroidRow(existing) : undefined;
    const mergedExtra = buildBoundedExtraInfoJson(String(existing?.extra_info ?? "{}"), {
      ...params.extraPatch,
      androidId: params.androidId,
      androidIdPlaceholder: true,
      identityMode: "keystore_fallback",
    });

    if (existing) {
      await tx.execute(
        `UPDATE device_info SET
          device_name = ?, brand = ?, model = ?, os_version = ?, sdk_version = ?,
          app_version = ?, app_version_code = ?, last_active_at = ?, last_seen_ip = ?,
          last_country_code = ?, last_timezone = ?, last_locale = ?, extra_info = ?
        WHERE fingerprint = ?`,
        [
          params.deviceName, params.brand, params.model, params.osVersion, params.sdkT,
          params.appVersion, params.appVcT, now, params.ip,
          params.cc, params.tz, params.loc, mergedExtra, isolatedFp,
        ],
      );
    } else {
      await tx.execute(
        `INSERT INTO device_info (
          id, fingerprint, device_name, brand, model, os_version, sdk_version,
          app_version, app_version_code, locked, lock_end_time,
          first_seen_at, last_active_at, first_seen_ip, last_seen_ip,
          last_country_code, last_timezone, last_locale, extra_info
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, NULL, ?, ?, ?, ?, ?, ?, ?, ?)`,
        [
          randomUUID(), isolatedFp, params.deviceName, params.brand, params.model, params.osVersion, params.sdkT,
          params.appVersion, params.appVcT, now, now, params.ip, params.ip,
          params.cc, params.tz, params.loc, mergedExtra,
        ],
      );
    }

    const out = await tx.queryOne<{
      id: string;
      locked: number;
      lock_end_time: number | null;
      last_active_at: number;
      first_seen_at: number;
    }>("SELECT id, locked, lock_end_time, last_active_at, first_seen_at FROM device_info WHERE fingerprint = ?", [isolatedFp]);
    if (!out) throw new Error("写入后读取失败");

    let instanceVersion: number;
    if (!previous) {
      instanceVersion = 1;
      await tx.execute(
        "INSERT INTO device_verified_instances(id,device_kind,fingerprint,installation_id,legacy_device_id,public_key,group_id,reviewed,token_version,first_seen_at,last_seen_at,last_ip) VALUES(?,?,?,?,?,?,?,0,1,?,?,?)",
        [key.id, "android", isolatedFp, installationId, out.id, key.encoded, "legacy", now, now, params.ip.slice(0, 64)],
      );
    } else if (previous.fingerprint === isolatedFp) {
      instanceVersion = Number(previous.token_version);
      await tx.execute(
        "UPDATE device_verified_instances SET legacy_device_id=?,last_seen_at=?,last_ip=? WHERE id=?",
        [out.id, now, params.ip.slice(0, 64), key.id],
      );
    } else {
      instanceVersion = Number(previous.token_version) + 1;
      await tx.execute(
        "UPDATE device_verified_instances SET fingerprint=?,legacy_device_id=?,group_id='legacy',reviewed=1,token_version=token_version+1,last_seen_at=?,last_ip=? WHERE id=?",
        [isolatedFp, out.id, now, params.ip.slice(0, 64), key.id],
      );
      await migrateLegacyInstanceAccountsInTx(tx, {
        instanceId: key.id,
        legacyFp: params.legacyFp,
        isolatedFp,
        newDeviceId: out.id,
      });
    }

    const verified = {
      kind: "android" as const,
      deviceId: out.id,
      fingerprint: isolatedFp,
      installationId,
      instanceId: key.id,
      instanceVersion,
    };
    await rememberDeviceDownloadIdentity(tx, verified);

    try {
      await recordDeviceDailyActivity({
        deviceType: "android",
        deviceId: out.id,
        appVersion: params.appVersion,
        occurredAt: now,
      });
    } catch (err) {
      console.warn("[analytics] recordDeviceDailyActivity (android placeholder) failed:", err);
    }

    await recordDeviceReportAudit(
      verified,
      params.ip,
      buildAndroidAuditSnapshot({
        androidId: params.androidId,
        deviceName: params.deviceName,
        brand: params.brand,
        model: params.model,
        osVersion: params.osVersion,
        sdkVersion: params.sdkT,
        appVersion: params.appVersion,
        appVersionCode: params.appVcT,
        firstInstallTime: params.firstInstallTime,
        lastUpdateTime: params.lastUpdateTime,
        countryCode: params.cc,
        timezone: params.tz,
        locale: params.loc,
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
