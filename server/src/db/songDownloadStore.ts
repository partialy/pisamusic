import {recordInstanceBatch,recordInstanceAccount} from "./deviceInstanceStore";
import {getDeviceDownloadQuota,deviceRegularRemaining,deviceQuotaAfter,lockDeviceDownload,rememberDeviceDownloadIdentity,type DeviceDownloadQuota} from "./deviceDownloadQuotaStore";
import { randomUUID } from "node:crypto";
import { appendExtraQuotaLog, extraQuotaOperationKey, findExtraQuotaOperation } from "./extraQuotaLedgerStore";
import { configManager } from "../config/configManager";
import { effectiveMusicSources, isMusicSourceId, migrateMusicSources, type MusicSourceId } from "../config/musicSources";
import { getBeijingPeriodKeys, type BeijingPeriodKeys } from "../utils/beijingTime";
import { getAppDb } from "./appDb";
import type { DbClient, DbTransaction } from "./core/types";
import { readMusicServiceConfig, readStoredMusicSources } from "./system/musicSourcesStore";
import { resolveUserPermissions } from "./userPermissionStore";

export class SongDownloadSourceDisabledError extends Error {}
export class SongDownloadPermissionDeniedError extends Error {}

export type SongDownloadSubjectType = "user" | "device";
export type SongDownloadSource = MusicSourceId | "cloud";

export function isSongDownloadSource(source: string): source is SongDownloadSource {
  return source === "cloud" || isMusicSourceId(source);
}
export type SongDownloadPlatform = "android" | "desktop";
export type SongDownloadTierSource = "override" | "vip" | "standard" | "guest";
export type ExtraQuotaSourceType = "register_gift" | "redeem_code" | "admin_adjust" | "download_charge" | "daily_checkin" | "credential_contribution" | "subject_closed" | "correction" | "benefit_grant";

export type QuotaLimits = {
  daily: number | null;
  weekly: number | null;
  monthly: number | null;
  total: number | null;
};

export const DEFAULT_STANDARD_BATCH_LIMIT = 10;
export const DEFAULT_VIP_BATCH_LIMIT = 100;
export const MIN_BATCH_LIMIT = 1;
export const MAX_BATCH_LIMIT = 5000;

export type BatchDownloadPolicyConfig = {
  standardMax: number;
  vipLevelMax: Record<string, number>;
};

export type VipTierConfig = {
  level: number;
  name: string;
  daily: number | null;
  weekly: number | null;
  monthly: number | null;
  total: number | null;
  batchLimit: number;
  updatedAt: number;
};

export type QuotaDimensionSnapshot = {
  limit: number | null;
  used: number;
  remaining: number | null;
};

export type SongDownloadQuotaSnapshot = {
  subjectType: SongDownloadSubjectType;
  subjectKey: string;
  isGuest: boolean;
  overrideEnabled: boolean;
  tierSource: SongDownloadTierSource;
  extraRemaining: number;
  dailyHardLimit?: QuotaDimensionSnapshot;
  dailyHardLimitBypassed?: boolean;
  deviceQuota?: DeviceDownloadQuota;
  deviceQuotaBypassed?: boolean;
  daily: QuotaDimensionSnapshot;
  weekly: QuotaDimensionSnapshot;
  monthly: QuotaDimensionSnapshot;
  total: QuotaDimensionSnapshot;
};

export type SongDownloadAcquireItemInput = {
  source: SongDownloadSource;
  songId: string;
  name: string;
  singer: string;
  album: string;
  cover: string;
  durationMs: number | null;
  qualityKey: string;
};

export type SongDownloadAcquireInput = {
  clientBatchId: string;
  subjectType: SongDownloadSubjectType;
  subjectKey: string;
  userId: string | null;
  deviceKind: SongDownloadPlatform;
  deviceId: string;
  deviceFingerprint?: string;
  deviceInstallationId?: string;
  deviceInstanceId?: string;
  deviceInstanceVersion?: number;
  platform: SongDownloadPlatform;
  clientIp: string;
  items: SongDownloadAcquireItemInput[];
};

export type SongDownloadAcquireResult = {
  allowed: boolean;
  deduplicated: boolean;
  batchId: string | null;
  chargedCount: number;
  regularChargedCount: number;
  extraChargedCount: number;
  requiredCount: number;
  reason?: "DAILY_DOWNLOAD_LIMIT_EXCEEDED";
  quota: SongDownloadQuotaSnapshot;
};

export type QuotaStateRow = {
  subject_type: SongDownloadSubjectType;
  subject_key: string;
  override_enabled: number;
  daily_limit: number | null;
  weekly_limit: number | null;
  monthly_limit: number | null;
  total_limit: number | null;
  extra_balance: number;
  day_key: string;
  day_used: number;
  week_key: string;
  week_used: number;
  month_key: string;
  month_used: number;
  total_used: number;
  updated_at: number;
};

type VipTierRow = {
  level: number;
  name: string;
  daily_limit: number | null;
  weekly_limit: number | null;
  monthly_limit: number | null;
  total_limit: number | null;
  updated_at: number;
};

export type UserTierContext = {
  vipActive: boolean;
  vipLevel: number;
};

function toNullableLimit(val: number): number | null {
  if (!Number.isFinite(val) || val < 0) return null;
  return Math.trunc(val);
}

export function getGuestQuotaLimits(): QuotaLimits {
  return {
    daily: toNullableLimit(configManager.get("songDownload.guestDailyLimit", 2)),
    weekly: toNullableLimit(configManager.get("songDownload.guestWeeklyLimit", 10)),
    monthly: toNullableLimit(configManager.get("songDownload.guestMonthlyLimit", 30)),
    total: toNullableLimit(configManager.get("songDownload.guestTotalLimit", 30)),
  };
}

export function getStandardQuotaLimits(): QuotaLimits {
  return {
    daily: toNullableLimit(configManager.get("songDownload.standardDailyLimit", 10)),
    weekly: toNullableLimit(configManager.get("songDownload.standardWeeklyLimit", 100)),
    monthly: toNullableLimit(configManager.get("songDownload.standardMonthlyLimit", 1000)),
    total: toNullableLimit(configManager.get("songDownload.standardTotalLimit", -1)),
  };
}

export function getDailyDownloadHardLimit(): number {
  const value = configManager.get("songDownload.dailyHardLimit", 100);
  return Number.isInteger(value) && value >= 1 && value <= 1000000 ? value : 100;
}

/** 普通查询只扫描现有联合索引；扣次事务必须先锁用户行，再创建一致性读快照。 */
async function readDailyHardLimit(db: DbTransaction, userId: string, day: string): Promise<QuotaDimensionSnapshot> {
  const row = await db.queryOne<{ n: number }>(
    "SELECT COUNT(*) AS n FROM song_download_records WHERE subject_type=? AND subject_key=? AND download_day=?",
    ["user", userId, day],
  );
  return buildDimension(getDailyDownloadHardLimit(), Number(row?.n ?? 0));
}

export function getDailyDownloadHardLimitSnapshot(userId: string, nowMs = Date.now()): Promise<QuotaDimensionSnapshot> {
  return readDailyHardLimit(getAppDb(), userId, getBeijingPeriodKeys(nowMs).dayKey);
}

async function withDailyHardLimit(
  db: DbTransaction, snapshot: SongDownloadQuotaSnapshot, day: string,
): Promise<SongDownloadQuotaSnapshot> {
  if (snapshot.subjectType !== "user") return snapshot;
  return { ...snapshot, dailyHardLimit: await readDailyHardLimit(db, snapshot.subjectKey, day) };
}

export function exceedsDailyDownloadLimit(quota: SongDownloadQuotaSnapshot, required: number): boolean {
  return [quota.dailyHardLimit,quota.deviceQuota?.dailyHardLimit].some(d=>d?.remaining!=null&&required>d.remaining);
}

export function getRegisterGiftExtraCount(): number {
  const val = Number(configManager.get("songDownload.registerGiftExtraCount", 10));
  if (!Number.isFinite(val) || val < 0) return 0;
  return Math.trunc(val);
}

function clampBatchLimit(raw: unknown, fallback: number): number {
  const num = Number(raw);
  if (!Number.isFinite(num)) return fallback;
  const intVal = Math.trunc(num);
  if (intVal < MIN_BATCH_LIMIT || intVal > MAX_BATCH_LIMIT) return fallback;
  return intVal;
}

export function getStandardBatchLimit(): number {
  return clampBatchLimit(configManager.get("songDownload.standardBatchLimit", DEFAULT_STANDARD_BATCH_LIMIT), DEFAULT_STANDARD_BATCH_LIMIT);
}

export function getVipBatchLimitsMap(): Record<string, number> {
  const raw = configManager.get<Record<string, unknown>>("songDownload.vipBatchLimits", { "1": DEFAULT_VIP_BATCH_LIMIT });
  const result: Record<string, number> = { "1": DEFAULT_VIP_BATCH_LIMIT };
  if (raw && typeof raw === "object" && !Array.isArray(raw)) {
    for (const [key, value] of Object.entries(raw)) {
      const level = Number(key);
      const limit = Number(value);
      if (
        Number.isInteger(level) &&
        level >= 1 &&
        level <= 1000 &&
        Number.isInteger(limit) &&
        limit >= MIN_BATCH_LIMIT &&
        limit <= MAX_BATCH_LIMIT
      ) {
        result[String(level)] = limit;
      }
    }
  }
  return result;
}

export function getBatchDownloadPolicyConfig(): BatchDownloadPolicyConfig {
  return {
    standardMax: getStandardBatchLimit(),
    vipLevelMax: getVipBatchLimitsMap(),
  };
}

/** 兼容旧调用名称，当前映射到游客兜底限制。 */
export function getDefaultQuotaLimits(): QuotaLimits {
  return getGuestQuotaLimits();
}

function mapVipTierRow(row: VipTierRow, vipBatchLimits: Record<string, number>): VipTierConfig {
  const level = Number(row.level);
  const fallbackLimit = vipBatchLimits["1"] ?? DEFAULT_VIP_BATCH_LIMIT;
  return {
    level,
    name: row.name || `VIP ${level}档`,
    daily: row.daily_limit === null ? null : Math.max(0, Number(row.daily_limit)),
    weekly: row.weekly_limit === null ? null : Math.max(0, Number(row.weekly_limit)),
    monthly: row.monthly_limit === null ? null : Math.max(0, Number(row.monthly_limit)),
    total: row.total_limit === null ? null : Math.max(0, Number(row.total_limit)),
    batchLimit: vipBatchLimits[String(level)] ?? fallbackLimit,
    updatedAt: Number(row.updated_at) || 0,
  };
}

export async function listVipTiers(db: DbClient | DbTransaction = getAppDb()): Promise<VipTierConfig[]> {
  const vipBatchLimits = getVipBatchLimitsMap();
  const rows = await db.query<VipTierRow>("SELECT * FROM song_download_vip_tiers ORDER BY level ASC");
  if (!rows.length) {
    return [{
      level: 1,
      name: "VIP 1档",
      daily: null,
      weekly: null,
      monthly: null,
      total: null,
      batchLimit: vipBatchLimits["1"] ?? DEFAULT_VIP_BATCH_LIMIT,
      updatedAt: 0,
    }];
  }
  return rows.map((row) => mapVipTierRow(row, vipBatchLimits));
}

export async function saveVipTiers(tiers: Array<{
  level: number;
  name: string;
  daily: number | null;
  weekly: number | null;
  monthly: number | null;
  total: number | null;
}>): Promise<VipTierConfig[]> {
  const db = getAppDb();
  const now = Date.now();
  await db.transaction(async (tx) => {
    const keepLevels = new Set(tiers.map((t) => t.level));
    const existing = await tx.query<{ level: number }>("SELECT level FROM song_download_vip_tiers");
    for (const row of existing) {
      const lv = Number(row.level);
      if (!keepLevels.has(lv)) {
        await tx.execute("DELETE FROM song_download_vip_tiers WHERE level = ?", [lv]);
      }
    }
    for (const tier of tiers) {
      const sql =
        tx.dialect === "mysql"
          ? `INSERT INTO song_download_vip_tiers(level, name, daily_limit, weekly_limit, monthly_limit, total_limit, updated_at)
             VALUES (?, ?, ?, ?, ?, ?, ?)
             ON DUPLICATE KEY UPDATE name=VALUES(name), daily_limit=VALUES(daily_limit), weekly_limit=VALUES(weekly_limit), monthly_limit=VALUES(monthly_limit), total_limit=VALUES(total_limit), updated_at=VALUES(updated_at)`
          : `INSERT INTO song_download_vip_tiers(level, name, daily_limit, weekly_limit, monthly_limit, total_limit, updated_at)
             VALUES (?, ?, ?, ?, ?, ?, ?)
             ON CONFLICT(level) DO UPDATE SET name=excluded.name, daily_limit=excluded.daily_limit, weekly_limit=excluded.weekly_limit, monthly_limit=excluded.monthly_limit, total_limit=excluded.total_limit, updated_at=excluded.updated_at`;
      await tx.execute(sql, [
        tier.level,
        tier.name,
        tier.daily,
        tier.weekly,
        tier.monthly,
        tier.total,
        now,
      ]);
    }
  });
  return listVipTiers(db);
}

function buildDimension(limit: number | null, used: number): QuotaDimensionSnapshot {
  const safeUsed = Math.max(0, Number(used) || 0);
  if (limit === null) return { limit: null, used: safeUsed, remaining: null };
  return { limit, used: safeUsed, remaining: Math.max(0, limit - safeUsed) };
}

export function resolveEffectiveLimits(params: {
  subjectType: SongDownloadSubjectType;
  row: QuotaStateRow | undefined;
  userContext?: UserTierContext | null;
  vipTiersByLevel: Map<number, VipTierConfig>;
}): { limits: QuotaLimits; tierSource: SongDownloadTierSource; overrideEnabled: boolean } {
  const { subjectType, row, userContext, vipTiersByLevel } = params;
  const overrideEnabled = Boolean(row && Number(row.override_enabled) === 1);
  if (overrideEnabled && row) {
    return {
      overrideEnabled: true,
      tierSource: "override",
      limits: {
        daily: row.daily_limit === null ? null : Math.max(0, Number(row.daily_limit)),
        weekly: row.weekly_limit === null ? null : Math.max(0, Number(row.weekly_limit)),
        monthly: row.monthly_limit === null ? null : Math.max(0, Number(row.monthly_limit)),
        total: row.total_limit === null ? null : Math.max(0, Number(row.total_limit)),
      },
    };
  }

  if (subjectType === "user") {
    if (userContext?.vipActive) {
      const tier =
        vipTiersByLevel.get(userContext.vipLevel) ??
        vipTiersByLevel.get(1) ?? { daily: null, weekly: null, monthly: null, total: null };
      return {
        overrideEnabled: false,
        tierSource: "vip",
        limits: {
          daily: tier.daily,
          weekly: tier.weekly,
          monthly: tier.monthly,
          total: tier.total,
        },
      };
    }
    return {
      overrideEnabled: false,
      tierSource: "standard",
      limits: getStandardQuotaLimits(),
    };
  }

  return {
    overrideEnabled: false,
    tierSource: "guest",
    limits: getGuestQuotaLimits(),
  };
}

export function computeQuotaSnapshot(
  subjectType: SongDownloadSubjectType,
  subjectKey: string,
  row: QuotaStateRow | undefined,
  periods: BeijingPeriodKeys,
  userContext?: UserTierContext | null,
  vipTiersByLevel: Map<number, VipTierConfig> = new Map(),
): SongDownloadQuotaSnapshot {
  const resolved = resolveEffectiveLimits({
    subjectType,
    row,
    userContext,
    vipTiersByLevel,
  });

  const dayUsed = row && row.day_key === periods.dayKey ? Number(row.day_used) || 0 : 0;
  const weekUsed = row && row.week_key === periods.weekKey ? Number(row.week_used) || 0 : 0;
  const monthUsed = row && row.month_key === periods.monthKey ? Number(row.month_used) || 0 : 0;
  const totalUsed = row ? Number(row.total_used) || 0 : 0;
  const extraRemaining = row ? Math.max(0, Number(row.extra_balance) || 0) : 0;

  return {
    subjectType,
    subjectKey,
    isGuest: subjectType === "device",
    overrideEnabled: resolved.overrideEnabled,
    tierSource: resolved.tierSource,
    extraRemaining,
    daily: buildDimension(resolved.limits.daily, dayUsed),
    weekly: buildDimension(resolved.limits.weekly, weekUsed),
    monthly: buildDimension(resolved.limits.monthly, monthUsed),
    total: buildDimension(resolved.limits.total, totalUsed),
  };
}

function computeRegularRemaining(snapshot: SongDownloadQuotaSnapshot): number | null {
  const finite = [snapshot.daily, snapshot.weekly, snapshot.monthly, snapshot.total]
    .map((dim) => dim.remaining)
    .filter((rem): rem is number => rem !== null);
  if (finite.length === 0) return null;
  return Math.max(0, Math.min(...finite));
}

async function loadUserTierContext(
  db: DbClient | DbTransaction,
  subjectType: SongDownloadSubjectType,
  subjectKey: string,
  nowMs: number,
): Promise<UserTierContext | null> {
  if (subjectType !== "user") return null;
  const u = await db.queryOne<{ vip_enabled: number; vip_expires_at: number | null; vip_level: number }>(
    "SELECT vip_enabled, vip_expires_at, vip_level FROM users WHERE id = ?",
    [subjectKey],
  );
  if (!u) return { vipActive: false, vipLevel: 1 };
  const active = Number(u.vip_enabled) === 1 && u.vip_expires_at !== null && Number(u.vip_expires_at) > nowMs;
  return {
    vipActive: active,
    vipLevel: Math.max(1, Number(u.vip_level) || 1),
  };
}

export async function getDownloadQuotaSnapshot(
  subjectType: SongDownloadSubjectType,
  subjectKey: string,
  nowMs: number = Date.now(),
): Promise<SongDownloadQuotaSnapshot> {
  const db = getAppDb();
  const [row, userContext, tiers] = await Promise.all([
    db.queryOne<QuotaStateRow>(
      "SELECT * FROM song_download_quota_states WHERE subject_type = ? AND subject_key = ?",
      [subjectType, subjectKey],
    ),
    loadUserTierContext(db, subjectType, subjectKey, nowMs),
    listVipTiers(db),
  ]);
  const tiersMap = new Map(tiers.map((t) => [t.level, t]));
  const periods = getBeijingPeriodKeys(nowMs);
  return withDailyHardLimit(db, computeQuotaSnapshot(subjectType, subjectKey, row ?? undefined, periods, userContext, tiersMap), periods.dayKey);
}

/** 用户注销与永久次数写入遵循相同的用户行 -> 配额行锁顺序。 */
export async function lockQuotaUser(tx: DbTransaction, subjectType: SongDownloadSubjectType, subjectKey: string): Promise<void> {
  if (subjectType !== "user") return;
  const user = await tx.queryOne("SELECT id FROM users WHERE id=?" + (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [subjectKey]);
  if (!user) throw new SongDownloadPermissionDeniedError("账号不存在或已注销");
}

export async function deleteSubjectQuotaState(
  tx: DbTransaction,
  subjectType: SongDownloadSubjectType,
  subjectKey: string,
  actor = "",
): Promise<void> {
  await lockQuotaUser(tx, subjectType, subjectKey);
  const row = await tx.queryOne<QuotaStateRow>(
    "SELECT * FROM song_download_quota_states WHERE subject_type=? AND subject_key=?" + (tx.dialect === "mysql" ? " FOR UPDATE" : ""),
    [subjectType, subjectKey],
  );
  if (row && Number(row.extra_balance) > 0) {
    await adjustExtraQuotaInTx(tx, { subjectType, subjectKey, delta: -Number(row.extra_balance), sourceType: "subject_closed",
      actor, remark: "主体注销，剩余永久次数清零" });
  }
  await tx.execute("DELETE FROM song_download_quota_states WHERE subject_type=? AND subject_key=?", [subjectType, subjectKey]);
}

export async function adjustExtraQuotaInTx(
  tx: DbTransaction,
  params: {
    subjectType: SongDownloadSubjectType;
    subjectKey: string;
    delta: number;
    sourceType: ExtraQuotaSourceType;
    refId?: string;
    remark?: string;
    nowMs?: number;
    actor?: string;
    batchId?: string;
    operationId?: string;
  },
): Promise<number> {
  await lockQuotaUser(tx, params.subjectType, params.subjectKey);
  const nowMs = params.nowMs ?? Date.now();
  const periods = getBeijingPeriodKeys(nowMs);
  if (!Number.isSafeInteger(params.delta)) throw new Error("永久次数变动必须是安全整数");
  const delta = params.delta;

  if (tx.dialect === "mysql") {
    await tx.execute(
      `INSERT IGNORE INTO song_download_quota_states (
        subject_type, subject_key, override_enabled,
        daily_limit, weekly_limit, monthly_limit, total_limit, extra_balance,
        day_key, day_used, week_key, week_used, month_key, month_used, total_used, updated_at
      ) VALUES (?, ?, 0, NULL, NULL, NULL, NULL, 0, ?, 0, ?, 0, ?, 0, 0, ?)`,
      [params.subjectType, params.subjectKey, periods.dayKey, periods.weekKey, periods.monthKey, nowMs],
    );
  }

  const row = await tx.queryOne<QuotaStateRow>(
    `SELECT * FROM song_download_quota_states WHERE subject_type = ? AND subject_key = ?${
      tx.dialect === "mysql" ? " FOR UPDATE" : ""
    }`,
    [params.subjectType, params.subjectKey],
  );
  const currentExtra = row ? Math.max(0, Number(row.extra_balance) || 0) : 0;
  const operationKey = extraQuotaOperationKey(params);
  if (await findExtraQuotaOperation(tx, operationKey)) return currentExtra;
  const nextExtra = Math.max(0, currentExtra + delta);
  if (!Number.isSafeInteger(nextExtra)) throw new Error("永久次数余额超出有效范围");
  const actualDelta = nextExtra - currentExtra;

  if (row) {
    await tx.execute(
      "UPDATE song_download_quota_states SET extra_balance = ?, updated_at = ? WHERE subject_type = ? AND subject_key = ?",
      [nextExtra, nowMs, params.subjectType, params.subjectKey],
    );
  } else {
    await tx.execute(
      `INSERT INTO song_download_quota_states (
        subject_type, subject_key, override_enabled,
        daily_limit, weekly_limit, monthly_limit, total_limit, extra_balance,
        day_key, day_used, week_key, week_used, month_key, month_used, total_used, updated_at
      ) VALUES (?, ?, 0, NULL, NULL, NULL, NULL, ?, ?, 0, ?, 0, ?, 0, 0, ?)`,
      [params.subjectType, params.subjectKey, nextExtra, periods.dayKey, periods.weekKey, periods.monthKey, nowMs],
    );
  }

  if (actualDelta !== 0) {
    await appendExtraQuotaLog(tx, { ...params, operationKey, delta: actualDelta, balanceBefore: currentExtra, balanceAfter: nextExtra, nowMs });
  }

  return nextExtra;
}

export async function acquireDownloadQuotaTx(
  input: SongDownloadAcquireInput,
  nowMs: number = Date.now(),
): Promise<SongDownloadAcquireResult> {
  return getAppDb().transaction(tx => acquireDownloadQuotaInTx(tx, input, nowMs));
}

/** MySQL 调用方须在事务首个一致性读之前锁定用户（本函数自身也会获取该锁）。 */
export async function acquireDownloadQuotaInTx(
  tx: DbTransaction, input: SongDownloadAcquireInput, nowMs = Date.now(),
): Promise<SongDownloadAcquireResult> {
    const device=input.deviceFingerprint?{kind:input.deviceKind,deviceId:input.deviceId,fingerprint:input.deviceFingerprint,installationId:input.deviceInstallationId,instanceId:input.deviceInstanceId,instanceVersion:input.deviceInstanceVersion}:undefined;
    if(device) await lockDeviceDownload(tx,device);
    await lockQuotaUser(tx, input.subjectType, input.subjectKey);
    if(device) await rememberDeviceDownloadIdentity(tx,device);
    const periods = getBeijingPeriodKeys(nowMs);
    const requiredCount = input.items.length;
    const tiers = await listVipTiers(tx);
    const tiersMap = new Map(tiers.map((t) => [t.level, t]));
    const userContext = await loadUserTierContext(tx, input.subjectType, input.subjectKey, nowMs);

    // 1. 幂等批次检查
    const existingBatch = await tx.queryOne<{
      id: string;
      item_count: number;
      regular_charged_count: number;
      extra_charged_count: number;
    }>(
      "SELECT id, item_count, regular_charged_count, extra_charged_count FROM song_download_batches WHERE subject_type = ? AND subject_key = ? AND client_batch_id = ?",
      [input.subjectType, input.subjectKey, input.clientBatchId],
    );
    if (existingBatch) {
      const currentRow = await tx.queryOne<QuotaStateRow>(
        "SELECT * FROM song_download_quota_states WHERE subject_type = ? AND subject_key = ?",
        [input.subjectType, input.subjectKey],
      );
      const quota=await withDailyHardLimit(tx, computeQuotaSnapshot(input.subjectType, input.subjectKey, currentRow ?? undefined, periods, userContext, tiersMap), periods.dayKey);
      if(device) quota.deviceQuota=await getDeviceDownloadQuota(device,quota,tx,nowMs);
      return {
        allowed: true,
        deduplicated: true,
        batchId: existingBatch.id,
        chargedCount: Number(existingBatch.item_count) || requiredCount,
        regularChargedCount: Number(existingBatch.regular_charged_count) || 0,
        extraChargedCount: Number(existingBatch.extra_charged_count) || 0,
        requiredCount,
        quota,
      };
    }

    const permissions = await resolveUserPermissions(input.userId, tx, nowMs);
    if (!permissions.downloadEnabled) {
      throw new SongDownloadPermissionDeniedError("当前账号暂无下载权限");
    }
    const enforceDailyHardLimit = !permissions.vipPrivileges.bypassDailyHardLimit;
    const enforceDeviceQuota = !permissions.vipPrivileges.bypassDeviceQuota;

    let sources = await readStoredMusicSources(tx);
    if (!sources && input.items.some(({ source }) => !["kg", "wy", "kw", "cloud"].includes(source))) {
      const endpoint = await tx.queryOne<{ value: string }>(
        "SELECT value FROM bootstrap_endpoints WHERE `key` = ?", ["msBaseUrl"],
      );
      const msBaseUrl = endpoint?.value ?? "";
      sources = migrateMusicSources({ msBaseUrl }, await readMusicServiceConfig(tx, msBaseUrl));
    }
    if (sources) {
      const effective = effectiveMusicSources(sources).sources;
      const blocked = input.items.find(({ source }) => !effective[source].capabilities.includes("download"));
      if (blocked) throw new SongDownloadSourceDisabledError(`音源 ${blocked.source} 暂不支持下载`);
    }

    // 2. 加锁读取配额行（MySQL 提前 INSERT IGNORE 确保排他锁）
    if (tx.dialect === "mysql") {
      await tx.execute(
        `INSERT IGNORE INTO song_download_quota_states (
          subject_type, subject_key, override_enabled,
          daily_limit, weekly_limit, monthly_limit, total_limit, extra_balance,
          day_key, day_used, week_key, week_used, month_key, month_used, total_used, updated_at
        ) VALUES (?, ?, 0, NULL, NULL, NULL, NULL, 0, ?, 0, ?, 0, ?, 0, 0, ?)`,
        [input.subjectType, input.subjectKey, periods.dayKey, periods.weekKey, periods.monthKey, nowMs],
      );
    }

    const row = await tx.queryOne<QuotaStateRow>(
      `SELECT * FROM song_download_quota_states WHERE subject_type = ? AND subject_key = ?${
        tx.dialect === "mysql" ? " FOR UPDATE" : ""
      }`,
      [input.subjectType, input.subjectKey],
    );

    const beforeSnapshot = await withDailyHardLimit(tx, computeQuotaSnapshot(
      input.subjectType,
      input.subjectKey,
      row ?? undefined,
      periods,
      userContext,
      tiersMap,
    ), periods.dayKey);

    if(device) beforeSnapshot.deviceQuota=await getDeviceDownloadQuota(device,beforeSnapshot,tx,nowMs);
    if (enforceDailyHardLimit && exceedsDailyDownloadLimit(beforeSnapshot, requiredCount)) {
      return {
        allowed: false, deduplicated: false, batchId: null, chargedCount: 0,
        regularChargedCount: 0, extraChargedCount: 0, requiredCount,
        reason: "DAILY_DOWNLOAD_LIMIT_EXCEEDED", quota: beforeSnapshot,
      };
    }

    // 3. 混合拼额度：常规优先，常规不够用额外补足；额外不计入天/周/月/总
    const regularAvailable = Math.min(computeRegularRemaining(beforeSnapshot)??Infinity, enforceDeviceQuota ? deviceRegularRemaining(beforeSnapshot.deviceQuota) : Infinity);
    const regularCharged = Math.min(requiredCount,regularAvailable);
    const extraCharged = requiredCount - regularCharged;

    if (extraCharged > beforeSnapshot.extraRemaining) {
      return {
        allowed: false,
        deduplicated: false,
        batchId: null,
        chargedCount: 0,
        regularChargedCount: 0,
        extraChargedCount: 0,
        requiredCount,
        quota: beforeSnapshot,
      };
    }

    const nextDayUsed = beforeSnapshot.daily.used + regularCharged;
    const nextWeekUsed = beforeSnapshot.weekly.used + regularCharged;
    const nextMonthUsed = beforeSnapshot.monthly.used + regularCharged;
    const nextTotalUsed = beforeSnapshot.total.used + regularCharged;
    const nextExtraBalance = beforeSnapshot.extraRemaining - extraCharged;

    if (row) {
      await tx.execute(
        `UPDATE song_download_quota_states SET
          day_key = ?, day_used = ?,
          week_key = ?, week_used = ?,
          month_key = ?, month_used = ?,
          total_used = ?, extra_balance = ?, updated_at = ?
        WHERE subject_type = ? AND subject_key = ?`,
        [
          periods.dayKey,
          nextDayUsed,
          periods.weekKey,
          nextWeekUsed,
          periods.monthKey,
          nextMonthUsed,
          nextTotalUsed,
          nextExtraBalance,
          nowMs,
          input.subjectType,
          input.subjectKey,
        ],
      );
    } else {
      await tx.execute(
        `INSERT INTO song_download_quota_states (
          subject_type, subject_key, override_enabled,
          daily_limit, weekly_limit, monthly_limit, total_limit, extra_balance,
          day_key, day_used, week_key, week_used, month_key, month_used, total_used, updated_at
        ) VALUES (?, ?, 0, NULL, NULL, NULL, NULL, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        [
          input.subjectType,
          input.subjectKey,
          nextExtraBalance,
          periods.dayKey,
          nextDayUsed,
          periods.weekKey,
          nextWeekUsed,
          periods.monthKey,
          nextMonthUsed,
          nextTotalUsed,
          nowMs,
        ],
      );
    }

    // 4. 写入批次与明细（一首一条）
    const batchId = randomUUID();
    {
      await tx.execute(
        `INSERT INTO song_download_batches (
          id, client_batch_id, subject_type, subject_key, user_id,
          device_kind, device_id, platform, item_count, regular_charged_count, extra_charged_count, client_ip, created_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        [
          batchId,
          input.clientBatchId,
          input.subjectType,
          input.subjectKey,
          input.userId,
          input.deviceKind,
          input.deviceId,
          input.platform,
          requiredCount,
          regularCharged,
          extraCharged,
          input.clientIp,
          nowMs,
        ],
      );
    }

    if(device){
      await recordInstanceBatch(tx,device,batchId);
      if(input.userId)await recordInstanceAccount(tx,device,input.userId);
    }
    if (extraCharged > 0) {
      await appendExtraQuotaLog(tx, {
        subjectType: input.subjectType, subjectKey: input.subjectKey, delta: -extraCharged,
        balanceBefore: beforeSnapshot.extraRemaining, balanceAfter: nextExtraBalance,
        sourceType: "download_charge", refId: batchId, batchId, nowMs,
      });
    }

    for (const item of input.items) {
      await tx.execute(
        `INSERT INTO song_download_records (
          id, batch_id, subject_type, subject_key, user_id,
          device_kind, device_id, platform, source, song_id,
          song_name, singer, album, cover_url, duration_ms,
          quality_key, download_day, download_week, download_month, created_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        [
          randomUUID(),
          batchId,
          input.subjectType,
          input.subjectKey,
          input.userId,
          input.deviceKind,
          input.deviceId,
          input.platform,
          item.source,
          item.songId,
          item.name,
          item.singer,
          item.album,
          item.cover,
          item.durationMs,
          item.qualityKey,
          periods.dayKey,
          periods.weekKey,
          periods.monthKey,
          nowMs,
        ],
      );
    }

    const afterSnapshot: SongDownloadQuotaSnapshot = {
      ...beforeSnapshot,
      extraRemaining: nextExtraBalance,
      ...(beforeSnapshot.deviceQuota?{deviceQuota:deviceQuotaAfter(beforeSnapshot.deviceQuota,regularCharged,requiredCount)}:{}),
      ...(beforeSnapshot.dailyHardLimit ? {
        dailyHardLimit: buildDimension(beforeSnapshot.dailyHardLimit.limit, beforeSnapshot.dailyHardLimit.used + requiredCount),
      } : {}),
      daily: buildDimension(beforeSnapshot.daily.limit, nextDayUsed),
      weekly: buildDimension(beforeSnapshot.weekly.limit, nextWeekUsed),
      monthly: buildDimension(beforeSnapshot.monthly.limit, nextMonthUsed),
      total: buildDimension(beforeSnapshot.total.limit, nextTotalUsed),
    };

    return {
      allowed: true,
      deduplicated: false,
      batchId,
      chargedCount: requiredCount,
      regularChargedCount: regularCharged,
      extraChargedCount: extraCharged,
      requiredCount,
      quota: afterSnapshot,
    };
}
