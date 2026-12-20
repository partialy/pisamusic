import {
  DeviceReportValidationError,
  isPlaceholderAndroidId,
  reportPlaceholderAndroidDevice,
} from "./androidDeviceIdentityPolicy";
import {
  reportVerifiedDesktopDevice,
  resolveDesktopIdentityTarget,
} from "./desktopDeviceIdentityPolicy";
import {
  buildAndroidAuditSnapshot,
  buildBoundedExtraInfoJson,
  buildDesktopAuditSnapshot,
  parseExtraRecord,
  snapshotFromExistingAndroidRow,
  snapshotFromExistingDesktopRow,
  type AuditSnapshot,
} from "./deviceReportSnapshot";
import {proveDeviceInstance,DeviceProofError,lockDeviceFamily} from "../db/deviceInstanceStore";
import {getDeviceMessageJwtSecret} from "../middleware/deviceMessageToken";
import { rememberDeviceDownloadIdentity } from "../db/deviceDownloadQuotaStore";
import { authScopeKey, lockAuthScopes } from "../db/authGuardLockStore";
import { getAppDb } from "../db/appDb";
import { recordDeviceReportAudit } from "../db/userDeviceAuditStore";
import { createHash, randomUUID } from "node:crypto";
import type { Request } from "express";
import { getClientIp } from "../middleware/clientIp";
import { verifyDeviceMessageToken } from "../middleware/deviceMessageToken";
import { upsertUserDeviceRelation } from "../db/userDeviceStore";
import { recordDeviceDailyActivity } from "../db/analyticsStore";
import { getDeviceDb } from "../db/deviceInfoDb";
import { issueDeviceMessageToken } from "../middleware/deviceMessageToken";

const MAX_LEN = 512;

export { DeviceReportValidationError };

export type DeviceReportResult = {
  id: string;
  messageToken: string;
  locked: boolean;
  lockEndTime: number | null;
  lastActiveAt: number;
  firstSeenAt: number;
  identityChallenge?: string;
  instanceId?: string;
};

export type AndroidDeviceReportResult = DeviceReportResult;
export type DesktopDeviceReportResult = DeviceReportResult;

function clip(s: string, max = MAX_LEN): string {
  const t = s.trim();
  return t.length <= max ? t : t.slice(0, max);
}

function mergeExtraJson(existingStr: string, patch: Record<string, unknown>): string {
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

function installationId(value:unknown):string|undefined {
  return typeof value==="string" && /^[a-zA-Z0-9_-]{1,64}$/.test(value)?value:undefined;
}
function installTime(value:unknown):number|null {
  return typeof value==="number" && Number.isSafeInteger(value) && value>0?value:null;
}
function asRecord(v: unknown): Record<string, unknown> {
  if (v && typeof v === "object" && !Array.isArray(v)) return v as Record<string, unknown>;
  return {};
}

export function resolveClientIp(req: Request): string {
  return getClientIp(req);
}

export async function associateReportedDevice(device: DeviceReportResult, userId: string, ip: string): Promise<void> {
  const identity = await verifyDeviceMessageToken(device.messageToken);
  if (identity) await upsertUserDeviceRelation({userId,identity,ip});
}

export function androidDeviceFingerprint(androidId: string, model: string): string {
  return createHash("sha256")
    .update(`${androidId.trim()}\0${model.trim()}`, "utf8")
    .digest("hex");
}

/** 保留兼容导出；桌面端上报主流程已由 desktopDeviceIdentityPolicy.ts 接管。 */
export function desktopDeviceFingerprint(
  clientId: string,
  hostname: string,
  platform: string,
  arch: string,
): string {
  return createHash("sha256")
    .update(`${clientId.trim()}\0${hostname.trim()}\0${platform.trim()}\0${arch.trim()}`, "utf8")
    .digest("hex");
}

/**
 * Android 设备上报核心逻辑：校验、入库更新、记录日活并签发 30 天设备消息令牌。
 */
export async function reportAndroidDevice(
  rawBody: unknown,
  ip: string,
): Promise<AndroidDeviceReportResult> {
  const body = asRecord(rawBody);
  const androidId = clip(String(body.androidId ?? ""), 256);
  const deviceName = clip(String(body.deviceName ?? ""));
  const brand = clip(String(body.brand ?? ""));
  const model = clip(String(body.model ?? ""));
  const osVersion = clip(String(body.osVersion ?? ""));
  const sdkVersion = Number(body.sdkVersion);
  const appVersion = clip(String(body.appVersion ?? ""));
  const appVersionCode = Number(body.appVersionCode);
  const certModel = body.certModel != null ? clip(String(body.certModel), 128) : "";
  const countryCode = body.countryCode != null ? clip(String(body.countryCode), 32) : "";
  const timezone = body.timezone != null ? clip(String(body.timezone), 128) : "";
  const locale = body.locale != null ? clip(String(body.locale), 64) : "";

  if (!androidId || !deviceName || !brand || !model || !osVersion) {
    throw new DeviceReportValidationError("缺少必填字段");
  }
  if (!Number.isFinite(sdkVersion) || !Number.isFinite(appVersionCode)) {
    throw new DeviceReportValidationError("sdkVersion / appVersionCode 无效");
  }

  const extrasIn = asRecord(body.extras);
  const extraPatch: Record<string, unknown> = { ...extrasIn, androidId: clip(androidId, 128) };
  if (certModel) extraPatch.certModel = certModel;

  const fp = androidDeviceFingerprint(androidId, model);
  const sdkT = Math.trunc(sdkVersion);
  const appVcT = Math.trunc(appVersionCode);
  const cc = countryCode || null;
  const tz = timezone || null;
  const loc = locale || null;

  if (isPlaceholderAndroidId(androidId)) {
    const isolated = await reportPlaceholderAndroidDevice({
      body,
      legacyFp: fp,
      androidId: clip(androidId, 128),
      model,
      deviceName,
      brand,
      osVersion,
      sdkT,
      appVersion,
      appVcT,
      cc,
      tz,
      loc,
      extraPatch,
      ip,
      firstInstallTime: installTime(body.firstInstallTime),
      lastUpdateTime: installTime(body.lastUpdateTime),
    });
    if (isolated) return isolated;
    extraPatch.androidIdPlaceholder = true;
    extraPatch.identityMode = "legacy_placeholder";
  }

  return getAppDb().transaction(async tx=>{
  await lockDeviceFamily(tx,{kind:"android",fingerprint:fp});
  await lockAuthScopes(tx,[authScopeKey("device-report","android:"+fp)]);
  const now = Date.now();
  const db = getDeviceDb();

  const existing = await db.queryOne<Record<string, unknown>>(
    `SELECT * FROM device_info WHERE fingerprint = ?`,
    [fp],
  );
  const fallbackBaseline = existing ? snapshotFromExistingAndroidRow(existing) : undefined;
  const mergedExtra = buildBoundedExtraInfoJson(String(existing?.extra_info ?? "{}"), extraPatch);

  if (existing) {
    await db.execute(
      `UPDATE device_info SET
          device_name = ?,
          brand = ?,
          model = ?,
          os_version = ?,
          sdk_version = ?,
          app_version = ?,
          app_version_code = ?,
          last_active_at = ?,
          last_seen_ip = ?,
          last_country_code = ?,
          last_timezone = ?,
          last_locale = ?,
          extra_info = ?
        WHERE fingerprint = ?`,
      [deviceName, brand, model, osVersion, sdkT, appVersion, appVcT, now, ip, cc, tz, loc, mergedExtra, fp],
    );
  } else {
    const id = randomUUID();
    await db.execute(
      `INSERT INTO device_info (
          id, fingerprint, device_name, brand, model, os_version, sdk_version,
          app_version, app_version_code, locked, lock_end_time,
          first_seen_at, last_active_at, first_seen_ip, last_seen_ip,
          last_country_code, last_timezone, last_locale, extra_info
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, NULL, ?, ?, ?, ?, ?, ?, ?, ?)`,
      [id, fp, deviceName, brand, model, osVersion, sdkT, appVersion, appVcT, now, now, ip, ip, cc, tz, loc, mergedExtra],
    );
  }

  return finalizeDeviceReport({
    tableName: "device_info",
    deviceType: "android",
    fingerprint: fp,
    appVersion,
    occurredAt: now,
    ip, body, tx, installationId: installationId(body.installationId),
    fallbackBaseline,
    buildSnapshot: (verifiedInstanceId) =>
      buildAndroidAuditSnapshot({
        androidId: clip(androidId, 128),
        deviceName,
        brand,
        model,
        osVersion,
        sdkVersion: sdkT,
        appVersion,
        appVersionCode: appVcT,
        firstInstallTime: installTime(body.firstInstallTime),
        lastUpdateTime: installTime(body.lastUpdateTime),
        countryCode: cc,
        timezone: tz,
        locale: loc,
        verifiedInstanceId,
        extra: parseExtraRecord(mergedExtra),
      }),
  });
  });
}

/**
 * PC 桌面端设备上报核心逻辑：校验、入库更新、记录日活并签发 30 天设备消息令牌。
 */
export async function reportDesktopDevice(
  rawBody: unknown,
  ip: string,
): Promise<DesktopDeviceReportResult> {
  const body = asRecord(rawBody);
  const clientId = clip(String(body.clientId ?? ""), 256);
  const deviceName = clip(String(body.deviceName ?? ""));
  const hostname = clip(String(body.hostname ?? ""));
  const osName = clip(String(body.osName ?? ""));
  const osVersion = clip(String(body.osVersion ?? ""));
  const platform = clip(String(body.platform ?? ""), 64);
  const arch = clip(String(body.arch ?? ""), 64);
  const appVersion = clip(String(body.appVersion ?? ""), 128);

  if (!clientId || !deviceName || !hostname || !osName || !osVersion || !platform || !arch || !appVersion) {
    throw new DeviceReportValidationError("缺少必填字段");
  }

  const extraPatch = asRecord(body.extras);
  const verifiedDesktop = await reportVerifiedDesktopDevice({
    body,
    clientId: clip(clientId, 128),
    deviceName,
    hostname,
    osName,
    osVersion,
    platform,
    arch,
    appVersion,
    extraPatch,
    ip,
  });
  if (verifiedDesktop) return verifiedDesktop;

  const fallbackTarget = resolveDesktopIdentityTarget({
    hardwareId: typeof body.hardwareId === "string" ? body.hardwareId : undefined,
    osMachineId: typeof body.osMachineId === "string" ? body.osMachineId : undefined,
    clientId,
    platform,
  });
  const fp = fallbackTarget.fingerprint;
  return getAppDb().transaction(async tx=>{
  await lockDeviceFamily(tx,{kind:"desktop",fingerprint:fp});
  await lockAuthScopes(tx,[authScopeKey("device-report","desktop:"+fp)]);
  const now = Date.now();
  const db = getDeviceDb();

  const existing = await db.queryOne<Record<string, unknown>>(
    `SELECT * FROM desktop_device_info WHERE fingerprint = ?`,
    [fp],
  );
  const fallbackBaseline = existing ? snapshotFromExistingDesktopRow(existing) : undefined;
  const extras = buildBoundedExtraInfoJson(String(existing?.extra_info ?? "{}"), {
    ...extraPatch,
    clientId: clip(clientId, 128),
    identityMode: fallbackTarget.identityMode,
    ...(fallbackTarget.hardwareIdDigest ? { hardwareIdDigest: fallbackTarget.hardwareIdDigest } : {}),
    ...(fallbackTarget.osMachineIdDigest ? { osMachineIdDigest: fallbackTarget.osMachineIdDigest } : {}),
  });

  if (existing) {
    await db.execute(
      `UPDATE desktop_device_info SET
          device_name = ?,
          hostname = ?,
          os_name = ?,
          os_version = ?,
          platform = ?,
          arch = ?,
          app_version = ?,
          last_active_at = ?,
          last_seen_ip = ?,
          extra_info = ?
        WHERE fingerprint = ?`,
      [deviceName, hostname, osName, osVersion, platform, arch, appVersion, now, ip, extras, fp],
    );
  } else {
    const id = randomUUID();
    await db.execute(
      `INSERT INTO desktop_device_info (
          id, fingerprint, device_name, hostname, os_name, os_version, platform,
          arch, app_version, locked, lock_end_time, first_seen_at, last_active_at,
          first_seen_ip, last_seen_ip, extra_info
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, NULL, ?, ?, ?, ?, ?)`,
      [id, fp, deviceName, hostname, osName, osVersion, platform, arch, appVersion, now, now, ip, ip, extras],
    );
  }

  return finalizeDeviceReport({
    tableName: "desktop_device_info",
    deviceType: "desktop",
    fingerprint: fp,
    appVersion,
    occurredAt: now,
    ip, body, tx, installationId: installationId(body.installationId??clientId),
    fallbackBaseline,
    buildSnapshot: (verifiedInstanceId) =>
      buildDesktopAuditSnapshot({
        clientId: clip(clientId, 128),
        deviceName,
        hostname,
        osName,
        osVersion,
        platform,
        arch,
        appVersion,
        verifiedInstanceId,
        extra: parseExtraRecord(extras),
      }),
  });
  });
}

async function finalizeDeviceReport(params: {
  tableName: "device_info" | "desktop_device_info";
  deviceType: "android" | "desktop";
  fingerprint: string;
  appVersion: string;
  occurredAt: number;
  ip:string;
  body:Record<string,unknown>;
  tx:import("../db/core/types").DbTransaction;
  installationId?:string;
  fallbackBaseline?: { snapshot: AuditSnapshot; ip?: string | null; deviceId?: string };
  buildSnapshot: (verifiedInstanceId: string | null) => AuditSnapshot;
}): Promise<DeviceReportResult> {
  const db = getDeviceDb();
  type OutRow = {
    id: string;
    locked: number;
    lock_end_time: number | null;
    last_active_at: number;
    first_seen_at: number;
  };
  const out = (await db.queryOne(
    `SELECT id, locked, lock_end_time, last_active_at, first_seen_at FROM ${params.tableName} WHERE fingerprint = ?`,
    [params.fingerprint],
  )) as OutRow | undefined;

  if (!out) {
    throw new Error("写入后读取失败");
  }

  try {
    await recordDeviceDailyActivity({
      deviceType: params.deviceType,
      deviceId: out.id,
      appVersion: params.appVersion,
      occurredAt: params.occurredAt,
    });
  } catch (err) {
    // eslint-disable-next-line no-console
    console.warn(`[analytics] recordDeviceDailyActivity (${params.deviceType}) failed:`, err);
  }

  const identity={kind:params.deviceType,deviceId:out.id,fingerprint:params.fingerprint,installationId:params.installationId};
  let proof:Awaited<ReturnType<typeof proveDeviceInstance>>;
  try{proof=await proveDeviceInstance(params.tx,identity,params.body,getDeviceMessageJwtSecret(),params.ip);}catch(e){if(e instanceof DeviceProofError)throw new DeviceReportValidationError(e.message);throw e;}
  const verified={...identity,instanceId:proof.instanceId,instanceVersion:proof.instanceVersion};
  await rememberDeviceDownloadIdentity(params.tx,identity);
  if(!proof.identityChallenge) {
    await recordDeviceReportAudit(
      verified,
      params.ip,
      params.buildSnapshot(proof.instanceId ?? null),
      params.fallbackBaseline,
    );
  }
  return {
    id: out.id,
    messageToken: issueDeviceMessageToken(verified),
    ...(proof.identityChallenge?{identityChallenge:proof.identityChallenge}:{}),
    ...(proof.instanceId?{instanceId:proof.instanceId}:{}),
    locked: out.locked !== 0,
    lockEndTime: out.lock_end_time,
    lastActiveAt: out.last_active_at,
    firstSeenAt: out.first_seen_at,
  };
}
