import type { DbClient, DbTransaction } from "../core/types";
import type { UserNotificationRow } from "../notificationStore";
import { parseStoredPmDoc } from "../../services/pmDocService";
import { parseAction } from "../../shared/pmAction/protocol";
import { upgradeMysqlTables } from "./discoverNativeMigration";
import { NOTIFICATION_ACTION_STATE_SQL, notificationActionStateTables } from "./notificationSchema";

const SAME_CYCLE_TOLERANCE_MS = 5_000;

function extractLegacyAppealCredentialIds(row: UserNotificationRow): string[] {
  const doc = parseStoredPmDoc(row.body_doc_json, "notification");
  if (!doc) return [];
  const ids = new Set<string>();
  for (const block of doc.blocks) {
    const items =
      block.type === "action_bar"
        ? block.actions
        : block.type === "callout" && block.action
          ? [block.action]
          : [];
    for (const item of items) {
      const uris = new Set([item.binding.default, ...Object.values(item.binding.overrides ?? {})]);
      for (const uri of uris) {
        try {
          const action = parseAction(uri);
          if (
            action.operation === "appeal_20028" &&
            action.params.credentialId &&
            (!action.params.notificationId || action.params.notificationId === row.id)
          ) {
            ids.add(action.params.credentialId);
          }
        } catch {
          // 忽略历史非标动作
        }
      }
    }
  }
  return [...ids];
}

/**
 * V50 -> V51 一次性历史状态回填：
 * - 仅在存在同一异常周期内的 `appeal_20028` passed 校验日志时，回填为 `completed`（已启用）；
 * - 仅在同凭据存在更新一轮的 20028 通知时，将旧通知回填为 `expired`（已失效）；
 * - 缺乏明确证据时绝不凭空猜测完成状态。
 */
export async function backfillHistoricalAppealActionStates(db: DbTransaction): Promise<void> {
  const rows = await db.query<UserNotificationRow>(
    "SELECT * FROM user_notifications WHERE deleted_at IS NULL ORDER BY created_at ASC, id ASC",
  );
  if (!rows.length) return;

  const groups = new Map<string, { userId: string; credentialId: string; notifications: UserNotificationRow[] }>();
  for (const row of rows) {
    for (const credentialId of extractLegacyAppealCredentialIds(row)) {
      const groupKey = `${row.user_id}\0${credentialId}`;
      let group = groups.get(groupKey);
      if (!group) {
        group = { userId: row.user_id, credentialId, notifications: [] };
        groups.set(groupKey, group);
      }
      group.notifications.push(row);
    }
  }
  if (!groups.size) return;

  const insertPrefix = db.dialect === "mysql" ? "INSERT IGNORE" : "INSERT OR IGNORE";
  for (const group of groups.values()) {
    const logs = await db
      .query<{ trigger_type: string; result: string; created_at: number }>(
        `SELECT trigger_type, result, created_at
           FROM music_credential_validation_logs
          WHERE credential_id = ? AND user_id = ?
            AND (trigger_type = 'appeal_20028' OR result = 'error_20028')
          ORDER BY created_at ASC`,
        [group.credentialId, group.userId],
      )
      .catch(() => []);

    const actionKey = `appeal_20028:${group.credentialId}`;
    const list = group.notifications;
    for (let i = 0; i < list.length; i++) {
      const notif = list[i]!;
      const createdAt = Number(notif.created_at);
      const nextNotifAt = i + 1 < list.length ? Number(list[i + 1]!.created_at) : Number.POSITIVE_INFINITY;
      const nextDisableLog = logs.find(
        (l) => l.result === "error_20028" && Number(l.created_at) > createdAt + SAME_CYCLE_TOLERANCE_MS,
      );
      const cycleEnd = Math.min(
        nextNotifAt,
        nextDisableLog ? Number(nextDisableLog.created_at) : Number.POSITIVE_INFINITY,
      );
      const passedLog = logs.find(
        (l) =>
          l.trigger_type === "appeal_20028" &&
          l.result === "passed" &&
          Number(l.created_at) >= createdAt &&
          Number(l.created_at) < cycleEnd,
      );
      if (passedLog) {
        const completedAt = Number(passedLog.created_at);
        await db.execute(
          `${insertPrefix} INTO notification_action_states (notification_id, action_key, status, label, completed_at, updated_at) VALUES (?, ?, 'completed', '已启用', ?, ?)`,
          [notif.id, actionKey, completedAt, completedAt],
        );
      } else if (i + 1 < list.length) {
        const supersededAt = Number(list[i + 1]!.created_at);
        await db.execute(
          `${insertPrefix} INTO notification_action_states (notification_id, action_key, status, label, completed_at, updated_at) VALUES (?, ?, 'expired', '已失效', NULL, ?)`,
          [notif.id, actionKey, supersededAt],
        );
      }
    }
  }
}

export async function upgradeSqliteNotificationActionStateV51(db: DbClient): Promise<void> {
  for (const sql of NOTIFICATION_ACTION_STATE_SQL.split(";")) {
    if (sql.trim()) await db.execute(sql);
  }
  await backfillHistoricalAppealActionStates(db);
}

export async function upgradeMysqlNotificationActionStateV51(
  client: DbClient,
  fingerprint: string,
  validateRecoveryTable: (client: DbClient, name: string, ddl: string) => Promise<void>,
): Promise<void> {
  await upgradeMysqlTables(
    client,
    fingerprint,
    validateRecoveryTable,
    51,
    "upgrade-v51-notification-action-state",
    notificationActionStateTables,
  );
  await backfillHistoricalAppealActionStates(client);
}
