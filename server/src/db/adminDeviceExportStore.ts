import { getAppDb } from "./appDb";
import { countDeviceAccounts } from "./userDeviceStore";
import { familyRequiresReview } from "./deviceInstanceStore";
import { registrationPolicy } from "../services/registrationGuardService";

export const DEVICE_EXPORT_SECTIONS = [
  "overview",
  "accounts",
  "instances",
  "legacyBatches",
  "auditLogs",
] as const;

export type DeviceExportSection = (typeof DEVICE_EXPORT_SECTIONS)[number];

const MAX_EXPORT_ROWS = 5000;

export type ExportDeviceBase =
  | {
      kind: "android";
      id: string;
      fingerprint: string;
      deviceName: string;
      brand: string;
      model: string;
      osVersion: string;
      sdkVersion: number;
      appVersion: string;
      appVersionCode: number;
      locked: boolean;
      lockEndTime: number | null;
      firstSeenAt: number;
      lastActiveAt: number;
      firstSeenIp: string | null;
      lastSeenIp: string | null;
      lastCountryCode: string | null;
      lastTimezone: string | null;
      lastLocale: string | null;
      extraInfo: Record<string, unknown>;
    }
  | {
      kind: "desktop";
      id: string;
      fingerprint: string;
      deviceName: string;
      hostname: string;
      osName: string;
      osVersion: string;
      platform: string;
      arch: string;
      appVersion: string;
      locked: boolean;
      lockEndTime: number | null;
      firstSeenAt: number;
      lastActiveAt: number;
      firstSeenIp: string | null;
      lastSeenIp: string | null;
      extraInfo: Record<string, unknown>;
    };

function parseExtra(raw: string): Record<string, unknown> {
  try {
    const parsed = JSON.parse(raw) as unknown;
    return parsed && typeof parsed === "object" && !Array.isArray(parsed)
      ? (parsed as Record<string, unknown>)
      : {};
  } catch {
    return {};
  }
}

async function readDeviceBase(kind: "android" | "desktop", deviceId: string): Promise<ExportDeviceBase | null> {
  const db = getAppDb();
  if (kind === "android") {
    const row = await db.queryOne<Record<string, unknown>>("SELECT * FROM device_info WHERE id = ?", [deviceId]);
    if (!row) return null;
    return {
      kind: "android",
      id: String(row.id),
      fingerprint: String(row.fingerprint),
      deviceName: String(row.device_name ?? ""),
      brand: String(row.brand ?? ""),
      model: String(row.model ?? ""),
      osVersion: String(row.os_version ?? ""),
      sdkVersion: Number(row.sdk_version ?? 0),
      appVersion: String(row.app_version ?? ""),
      appVersionCode: Number(row.app_version_code ?? 0),
      locked: Number(row.locked ?? 0) !== 0,
      lockEndTime: row.lock_end_time == null ? null : Number(row.lock_end_time),
      firstSeenAt: Number(row.first_seen_at ?? 0),
      lastActiveAt: Number(row.last_active_at ?? 0),
      firstSeenIp: row.first_seen_ip == null ? null : String(row.first_seen_ip),
      lastSeenIp: row.last_seen_ip == null ? null : String(row.last_seen_ip),
      lastCountryCode: row.last_country_code == null ? null : String(row.last_country_code),
      lastTimezone: row.last_timezone == null ? null : String(row.last_timezone),
      lastLocale: row.last_locale == null ? null : String(row.last_locale),
      extraInfo: parseExtra(String(row.extra_info ?? "{}")),
    };
  }
  const row = await db.queryOne<Record<string, unknown>>("SELECT * FROM desktop_device_info WHERE id = ?", [deviceId]);
  if (!row) return null;
  return {
    kind: "desktop",
    id: String(row.id),
    fingerprint: String(row.fingerprint),
    deviceName: String(row.device_name ?? ""),
    hostname: String(row.hostname ?? ""),
    osName: String(row.os_name ?? ""),
    osVersion: String(row.os_version ?? ""),
    platform: String(row.platform ?? ""),
    arch: String(row.arch ?? ""),
    appVersion: String(row.app_version ?? ""),
    locked: Number(row.locked ?? 0) !== 0,
    lockEndTime: row.lock_end_time == null ? null : Number(row.lock_end_time),
    firstSeenAt: Number(row.first_seen_at ?? 0),
    lastActiveAt: Number(row.last_active_at ?? 0),
    firstSeenIp: row.first_seen_ip == null ? null : String(row.first_seen_ip),
    lastSeenIp: row.last_seen_ip == null ? null : String(row.last_seen_ip),
    extraInfo: parseExtra(String(row.extra_info ?? "{}")),
  };
}

export async function readDeviceExportDataset(
  kind: "android" | "desktop",
  deviceId: string,
  sections: ReadonlySet<DeviceExportSection>,
) {
  const device = await readDeviceBase(kind, deviceId);
  if (!device) return null;
  const db = getAppDb();
  const fp = device.fingerprint;

  const accountsPromise = sections.has("accounts")
    ? (async () => {
        const [totalRow, regCountRow, historicalAccountCount, relations, regHistory] = await Promise.all([
          db.queryOne<{ total: number }>(
            "SELECT COUNT(*) AS total FROM user_device_relations r JOIN users u ON u.id=r.user_id WHERE r.device_kind=? AND r.fingerprint=?",
            [kind, fp],
          ),
          db.queryOne<{ total: number }>(
            "SELECT COUNT(*) AS total FROM device_registration_history WHERE device_kind=? AND fingerprint=?",
            [kind, fp],
          ),
          countDeviceAccounts({ kind, fingerprint: fp }, db),
          db.query<{
            userId: string; username: string; email: string; phone: string | null;
            registeredHere: number; firstSeenAt: number; lastSeenAt: number;
            lastLoginAt: number | null; firstIp: string; lastIp: string;
          }>(
            `SELECT u.id AS userId, u.username, u.email, u.phone, r.registered_here AS registeredHere,
               r.first_seen_at AS firstSeenAt, r.last_seen_at AS lastSeenAt, r.last_login_at AS lastLoginAt,
               r.first_ip AS firstIp, r.last_ip AS lastIp
             FROM user_device_relations r JOIN users u ON u.id=r.user_id
             WHERE r.device_kind=? AND r.fingerprint=? ORDER BY r.last_seen_at DESC, u.id LIMIT ?`,
            [kind, fp, MAX_EXPORT_ROWS],
          ),
          db.query<{ id: string; userId: string; deviceId: string; clientIp: string; createdAt: number }>(
            `SELECT id, user_id AS userId, device_id AS deviceId, client_ip AS clientIp, created_at AS createdAt
             FROM device_registration_history WHERE device_kind=? AND fingerprint=?
             ORDER BY created_at DESC LIMIT ?`,
            [kind, fp, MAX_EXPORT_ROWS],
          ),
        ]);
        const total = Number(totalRow?.total ?? 0);
        return {
          total,
          truncated: total > relations.length,
          registrationCount: Number(regCountRow?.total ?? 0),
          historicalAccountCount,
          policy: registrationPolicy(),
          list: relations.map((r) => ({ ...r, registeredHere: Number(r.registeredHere) !== 0 })),
          registrationHistory: regHistory,
        };
      })()
    : Promise.resolve(undefined);

  const instancesPromise = sections.has("instances")
    ? (async () => {
        const [totalRow, rows, opTotalRow, ops, requiresReview] = await Promise.all([
          db.queryOne<{ n: number }>("SELECT COUNT(*) AS n FROM device_verified_instances WHERE device_kind=? AND fingerprint=?", [kind, fp]),
          db.query<{
            id: string; installationId: string; legacyDeviceId: string; groupId: string;
            reviewed: number; tokenVersion: number; firstSeenAt: number; lastSeenAt: number; lastIp: string;
          }>(
            `SELECT id, installation_id AS installationId, legacy_device_id AS legacyDeviceId, group_id AS groupId,
               reviewed, token_version AS tokenVersion, first_seen_at AS firstSeenAt, last_seen_at AS lastSeenAt, last_ip AS lastIp
             FROM device_verified_instances WHERE device_kind=? AND fingerprint=? ORDER BY first_seen_at, id LIMIT ?`,
            [kind, fp, MAX_EXPORT_ROWS],
          ),
          db.queryOne<{ n: number }>("SELECT COUNT(*) AS n FROM device_group_operations WHERE device_kind=? AND fingerprint=?", [kind, fp]),
          db.query<{
            id: string; instanceId: string; fromGroup: string; toGroup: string;
            actor: string; reason: string; createdAt: number;
          }>(
            `SELECT id, instance_id AS instanceId, from_group AS fromGroup, to_group AS toGroup,
               actor, reason, created_at AS createdAt
             FROM device_group_operations WHERE device_kind=? AND fingerprint=? ORDER BY created_at DESC, id DESC LIMIT ?`,
            [kind, fp, MAX_EXPORT_ROWS],
          ),
          familyRequiresReview({ kind, fingerprint: fp }, db),
        ]);
        const list = await Promise.all(
          rows.map(async (row) => {
            const users = await db.query<{ userId: string }>(
              "SELECT user_id AS userId FROM device_instance_accounts WHERE instance_id=? ORDER BY last_seen_at DESC LIMIT 50",
              [row.id],
            );
            return { ...row, reviewed: Number(row.reviewed) !== 0, userIds: users.map((u) => u.userId) };
          }),
        );
        const total = Number(totalRow?.n ?? 0);
        return { requiresReview, total, truncated: total > list.length, list, operationsTotal: Number(opTotalRow?.n ?? 0), operations: ops };
      })()
    : Promise.resolve(undefined);

  const legacyBatchesPromise = sections.has("legacyBatches")
    ? (async () => {
        const familyWhere =
          "b.device_kind=? AND b.device_id IN (SELECT device_id FROM device_download_identities WHERE device_kind=? AND fingerprint=? UNION SELECT device_id FROM user_device_relations WHERE device_kind=? AND fingerprint=? UNION SELECT device_id FROM device_registration_history WHERE device_kind=? AND fingerprint=? UNION SELECT ?)";
        const args = [kind, kind, fp, kind, fp, kind, fp, deviceId];
        const joins = " FROM song_download_batches b LEFT JOIN device_instance_batches ib ON ib.batch_id=b.id LEFT JOIN device_legacy_batch_assignments la ON la.batch_id=b.id ";
        const [totalRow, list, opTotalRow, ops] = await Promise.all([
          db.queryOne<{ n: number }>(`SELECT COUNT(*) AS n${joins} WHERE ib.batch_id IS NULL AND ${familyWhere}`, args),
          db.query<{
            id: string; userId: string | null; createdAt: number; clientIp: string;
            itemCount: number; regularCount: number; extraCount: number; instanceId: string | null;
          }>(
            `SELECT b.id, b.user_id AS userId, b.created_at AS createdAt, b.client_ip AS clientIp,
               b.item_count AS itemCount, b.regular_charged_count AS regularCount,
               b.extra_charged_count AS extraCount, la.instance_id AS instanceId
             ${joins} WHERE ib.batch_id IS NULL AND ${familyWhere} ORDER BY b.created_at DESC, b.id DESC LIMIT ?`,
            [...args, MAX_EXPORT_ROWS],
          ),
          db.queryOne<{ n: number }>("SELECT COUNT(*) AS n FROM device_legacy_batch_operations WHERE device_kind=? AND fingerprint=?", [kind, fp]),
          db.query<{
            id: string; batchId: string; fromInstance: string | null; toInstance: string | null;
            actor: string; reason: string; createdAt: number;
          }>(
            `SELECT id, batch_id AS batchId, from_instance AS fromInstance, to_instance AS toInstance,
               actor, reason, created_at AS createdAt
             FROM device_legacy_batch_operations WHERE device_kind=? AND fingerprint=? ORDER BY created_at DESC, id DESC LIMIT ?`,
            [kind, fp, MAX_EXPORT_ROWS],
          ),
        ]);
        const total = Number(totalRow?.n ?? 0);
        return { total, truncated: total > list.length, list, operationsTotal: Number(opTotalRow?.n ?? 0), operations: ops };
      })()
    : Promise.resolve(undefined);

  const auditLogsPromise = sections.has("auditLogs")
    ? (async () => {
        const where = "device_kind=? AND (device_id=? OR fingerprint=?)";
        const [totalRow, rows] = await Promise.all([
          db.queryOne<{ total: number }>(`SELECT COUNT(*) AS total FROM user_device_audit_logs WHERE ${where}`, [kind, deviceId, fp]),
          db.query<{
            id: string; userId: string | null; deviceKind: string; deviceId: string; installationId: string | null;
            eventType: string; authMethod: string | null; clientIp: string; errorCode: string | null;
            snapshotJson: string; createdAt: number;
          }>(
            `SELECT id, user_id AS userId, device_kind AS deviceKind, device_id AS deviceId,
               installation_id AS installationId, event_type AS eventType, auth_method AS authMethod,
               client_ip AS clientIp, error_code AS errorCode, snapshot_json AS snapshotJson, created_at AS createdAt
             FROM user_device_audit_logs WHERE ${where} ORDER BY created_at DESC, id DESC LIMIT ?`,
            [kind, deviceId, fp, MAX_EXPORT_ROWS],
          ),
        ]);
        const total = Number(totalRow?.total ?? 0);
        const list = rows.map(({ snapshotJson, ...rest }) => ({ ...rest, snapshot: parseExtra(snapshotJson) }));
        return { total, truncated: total > list.length, list };
      })()
    : Promise.resolve(undefined);

  const [accounts, instances, legacyBatches, auditLogs] = await Promise.all([
    accountsPromise,
    instancesPromise,
    legacyBatchesPromise,
    auditLogsPromise,
  ]);

  return { device, accounts, instances, legacyBatches, auditLogs };
}
