import { randomUUID } from "node:crypto";
import type { DbClient, DbTransaction } from "../db/core/types";
import { readUserNotification, type UserNotificationRow } from "../db/notificationStore";
import { parseStoredPmDoc } from "./pmDocService";
import { parseAction, type Action } from "../shared/pmAction/protocol";

export type NotificationActionStatus = "enabled" | "completed" | "expired";

export type NotificationActionState = {
  actionKey: string;
  status: NotificationActionStatus;
  label: string;
  executable: boolean;
  completedAt: number | null;
};

export type PersistedNotificationActionRow = {
  notification_id: string;
  action_key: string;
  status: string;
  label: string | null;
  completed_at: number | null;
  updated_at: number;
};

export type ExtractedNotificationAction = {
  uri: string;
  actionKey: string;
  action: Action;
  label: string;
};

type StatefulActionRule = {
  completedLabel: string;
  expiredLabel: string;
  buildKey: (action: Action) => string | null;
  matchesNotification: (action: Action, notificationId: string) => boolean;
};

const STATEFUL_ACTION_RULES: Partial<Record<Action["operation"], StatefulActionRule>> = {
  appeal_20028: {
    completedLabel: "已启用",
    expiredLabel: "已失效",
    buildKey: (action) =>
      action.operation === "appeal_20028" && action.params.credentialId
        ? buildAppeal20028ActionKey(action.params.credentialId)
        : null,
    matchesNotification: (action, notificationId) =>
      action.operation === "appeal_20028" &&
      (!action.params.notificationId || action.params.notificationId === notificationId),
  },
};

export function buildAppeal20028ActionKey(credentialId: string): string {
  return `appeal_20028:${credentialId.trim()}`;
}

export function buildNotificationActionKey(action: Action): string | null {
  return STATEFUL_ACTION_RULES[action.operation]?.buildKey(action) ?? null;
}

function defaultStateLabel(actionKey: string, status: "completed" | "expired"): string {
  const op = actionKey.split(":")[0] as Action["operation"];
  const rule = STATEFUL_ACTION_RULES[op];
  if (status === "expired") return rule?.expiredLabel ?? "已失效";
  return rule?.completedLabel ?? "已完成";
}

function collectDocActionItems(row: UserNotificationRow): Array<{ label: string; uris: string[] }> {
  const doc = parseStoredPmDoc(row.body_doc_json, "notification");
  if (!doc) return [];
  const results: Array<{ label: string; uris: string[] }> = [];
  const pushBinding = (label: string, binding: { default: string; overrides?: Record<string, string> }) => {
    const uris = [...new Set([binding.default, ...Object.values(binding.overrides ?? {})].filter(Boolean))];
    if (uris.length) results.push({ label, uris });
  };
  for (const block of doc.blocks) {
    if (block.type === "action_bar") {
      for (const item of block.actions) pushBinding(item.label, item.binding);
    } else if (block.type === "callout" && block.action) {
      pushBinding(block.action.label, block.action.binding);
    } else if (block.type === "paragraph") {
      for (const inline of block.inlines) {
        if (inline.type === "link" && inline.target.kind === "action") {
          pushBinding(inline.text, inline.target.binding);
        }
      }
    } else if (block.type === "list") {
      for (const line of block.items) {
        for (const inline of line) {
          if (inline.type === "link" && inline.target.kind === "action") {
            pushBinding(inline.text, inline.target.binding);
          }
        }
      }
    }
  }
  return results;
}

export function extractNotificationStatefulActions(row: UserNotificationRow): ExtractedNotificationAction[] {
  const extracted: ExtractedNotificationAction[] = [];
  const seenUris = new Set<string>();
  for (const item of collectDocActionItems(row)) {
    for (const uri of item.uris) {
      if (seenUris.has(uri)) continue;
      try {
        const action = parseAction(uri);
        const rule = STATEFUL_ACTION_RULES[action.operation];
        if (!rule || !rule.matchesNotification(action, row.id)) continue;
        const actionKey = rule.buildKey(action);
        if (!actionKey) continue;
        seenUris.add(uri);
        extracted.push({ uri, actionKey, action, label: item.label });
      } catch {
        // 忽略无效或历史非标动作
      }
    }
  }
  return extracted;
}

export async function readPersistedActionState(
  db: DbTransaction,
  notificationId: string,
  actionKey: string,
): Promise<PersistedNotificationActionRow | null> {
  return db.queryOne<PersistedNotificationActionRow>(
    "SELECT notification_id, action_key, status, label, completed_at, updated_at FROM notification_action_states WHERE notification_id = ? AND action_key = ?",
    [notificationId, actionKey],
  );
}

export async function resolveNotificationActionStates(
  row: UserNotificationRow,
  db: DbTransaction,
): Promise<{
  actionStates?: Record<string, NotificationActionState>;
  actionStatus?: "enabled" | "completed";
  actionLabel?: string;
}> {
  const actions = extractNotificationStatefulActions(row);
  if (!actions.length) return {};

  const persistedRows = await db.query<PersistedNotificationActionRow>(
    "SELECT notification_id, action_key, status, label, completed_at, updated_at FROM notification_action_states WHERE notification_id = ?",
    [row.id],
  );
  const persistedMap = new Map(persistedRows.map((item) => [item.action_key, item]));

  const actionStates: Record<string, NotificationActionState> = {};
  for (const item of actions) {
    const persisted = persistedMap.get(item.actionKey);
    if (persisted && persisted.status === "completed") {
      actionStates[item.uri] = {
        actionKey: item.actionKey,
        status: "completed",
        label: persisted.label?.trim() || defaultStateLabel(item.actionKey, "completed"),
        executable: false,
        completedAt: persisted.completed_at == null ? null : Number(persisted.completed_at),
      };
    } else if (persisted && persisted.status === "expired") {
      actionStates[item.uri] = {
        actionKey: item.actionKey,
        status: "expired",
        label: persisted.label?.trim() || defaultStateLabel(item.actionKey, "expired"),
        executable: false,
        completedAt: null,
      };
    } else {
      actionStates[item.uri] = {
        actionKey: item.actionKey,
        status: "enabled",
        label: item.label,
        executable: true,
        completedAt: null,
      };
    }
  }

  const first = Object.values(actionStates)[0];
  return {
    actionStates,
    actionStatus: first ? (first.executable ? "enabled" : "completed") : undefined,
    actionLabel: first?.label,
  };
}

export async function readBoundNotificationAction(
  db: DbTransaction,
  userId: string,
  notificationId: string,
  actionKey: string,
): Promise<{ row: UserNotificationRow; action: ExtractedNotificationAction } | null> {
  const cleanId = notificationId.trim();
  if (!cleanId) return null;
  const row = await readUserNotification(userId, cleanId, db);
  if (!row) return null;
  const matched = extractNotificationStatefulActions(row).find((item) => item.actionKey === actionKey);
  return matched ? { row, action: matched } : null;
}

export async function persistNotificationActionState(
  db: DbTransaction,
  params: {
    notificationId: string;
    actionKey: string;
    status: "completed" | "expired";
    label?: string | null;
    completedAt?: number | null;
    updatedAt: number;
  },
): Promise<boolean> {
  const prefix = db.dialect === "mysql" ? "INSERT IGNORE" : "INSERT OR IGNORE";
  const label = params.label?.trim() || defaultStateLabel(params.actionKey, params.status);
  const completedAt = params.status === "completed" ? (params.completedAt ?? params.updatedAt) : null;
  const res = await db.execute(
    `${prefix} INTO notification_action_states (notification_id, action_key, status, label, completed_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)`,
    [params.notificationId, params.actionKey, params.status, label, completedAt, params.updatedAt],
  );
  return (res.affectedRows ?? 0) > 0;
}

/**
 * 将同一用户同一 actionKey 在指定时间及之前尚未进入终态的旧通知标记为已失效。
 * 已经 completed 的历史记录受 INSERT IGNORE 保护不会被覆盖。
 */
export async function expirePendingNotificationActions(
  db: DbTransaction,
  params: {
    userId: string;
    actionKey: string;
    beforeOrAt: number;
    updatedAt?: number;
    label?: string;
    excludeNotificationId?: string;
  },
): Promise<number> {
  const rows = await db.query<UserNotificationRow>(
    `SELECT n.*
       FROM user_notifications n
       LEFT JOIN notification_action_states s
         ON s.notification_id = n.id AND s.action_key = ?
      WHERE n.user_id = ?
        AND n.deleted_at IS NULL
        AND n.created_at <= ?
        AND s.notification_id IS NULL
      ORDER BY n.created_at ASC, n.id ASC`,
    [params.actionKey, params.userId, params.beforeOrAt],
  );
  let expiredCount = 0;
  const now = params.updatedAt ?? params.beforeOrAt;
  for (const row of rows) {
    if (params.excludeNotificationId && row.id === params.excludeNotificationId) continue;
    if (!extractNotificationStatefulActions(row).some((a) => a.actionKey === params.actionKey)) continue;
    if (
      await persistNotificationActionState(db, {
        notificationId: row.id,
        actionKey: params.actionKey,
        status: "expired",
        label: params.label ?? defaultStateLabel(params.actionKey, "expired"),
        completedAt: null,
        updatedAt: now,
      })
    ) {
      expiredCount += 1;
    }
  }
  return expiredCount;
}

/**
 * 在业务事务中持久化动作完成状态：
 * - 若显式指定 notificationId：将该通知标记为 completed，并将同用户同 actionKey 更早未终态通知标记为 expired；
 * - 若未指定 notificationId（旧客户端兼容）：将同用户同 actionKey 最新一条未终态通知标记为 completed，其余更早未终态标记为 expired。
 */
export async function completeNotificationActionInTx(
  tx: DbTransaction,
  params: {
    userId: string;
    actionKey: string;
    notificationId?: string;
    label?: string;
    completedAt: number;
  },
): Promise<NotificationActionState> {
  const completedLabel = params.label?.trim() || defaultStateLabel(params.actionKey, "completed");
  const cleanId = params.notificationId?.trim();
  if (cleanId) {
    const bound = await readBoundNotificationAction(tx, params.userId, cleanId, params.actionKey);
    if (bound) {
      await persistNotificationActionState(tx, {
        notificationId: bound.row.id,
        actionKey: params.actionKey,
        status: "completed",
        label: completedLabel,
        completedAt: params.completedAt,
        updatedAt: params.completedAt,
      });
      await expirePendingNotificationActions(tx, {
        userId: params.userId,
        actionKey: params.actionKey,
        beforeOrAt: Number(bound.row.created_at),
        updatedAt: params.completedAt,
        excludeNotificationId: bound.row.id,
      });
    }
  } else {
    const rows = await tx.query<UserNotificationRow>(
      `SELECT n.*
         FROM user_notifications n
         LEFT JOIN notification_action_states s
           ON s.notification_id = n.id AND s.action_key = ?
        WHERE n.user_id = ?
          AND n.deleted_at IS NULL
          AND n.created_at <= ?
          AND s.notification_id IS NULL
        ORDER BY n.created_at DESC, n.id DESC`,
      [params.actionKey, params.userId, params.completedAt],
    );
    const matching = rows.filter((row) =>
      extractNotificationStatefulActions(row).some((a) => a.actionKey === params.actionKey),
    );
    if (matching.length > 0) {
      const latest = matching[0]!;
      await persistNotificationActionState(tx, {
        notificationId: latest.id,
        actionKey: params.actionKey,
        status: "completed",
        label: completedLabel,
        completedAt: params.completedAt,
        updatedAt: params.completedAt,
      });
      for (const older of matching.slice(1)) {
        await persistNotificationActionState(tx, {
          notificationId: older.id,
          actionKey: params.actionKey,
          status: "expired",
          label: defaultStateLabel(params.actionKey, "expired"),
          completedAt: null,
          updatedAt: params.completedAt,
        });
      }
    }
  }
  return {
    actionKey: params.actionKey,
    status: "completed",
    label: completedLabel,
    executable: false,
    completedAt: params.completedAt,
  };
}

/**
 * 跨进程、跨实例原子执行锁：
 * 依赖 action_execution_locks 主键唯一约束 + 过期租约清理，支持 SQLite 与 MySQL 5.7。
 */
export async function acquireActionExecutionLock(
  db: DbClient,
  lockKey: string,
  ttlMs = 60_000,
  now = Date.now(),
): Promise<string | null> {
  const ownerToken = randomUUID();
  const expiresAt = now + Math.max(1_000, ttlMs);
  const prefix = db.dialect === "mysql" ? "INSERT IGNORE" : "INSERT OR IGNORE";
  return db.transaction(async (tx) => {
    await tx.execute("DELETE FROM action_execution_locks WHERE lock_key = ? AND expires_at <= ?", [lockKey, now]);
    const inserted = await tx.execute(
      `${prefix} INTO action_execution_locks (lock_key, owner_token, expires_at, created_at) VALUES (?, ?, ?, ?)`,
      [lockKey, ownerToken, expiresAt, now],
    );
    return (inserted.affectedRows ?? 0) > 0 ? ownerToken : null;
  });
}

export async function releaseActionExecutionLock(
  db: DbClient,
  lockKey: string,
  ownerToken: string,
): Promise<void> {
  await db.execute("DELETE FROM action_execution_locks WHERE lock_key = ? AND owner_token = ?", [
    lockKey,
    ownerToken,
  ]);
}

export async function cleanupExpiredActionExecutionLocks(
  db: DbTransaction,
  now = Date.now(),
): Promise<number> {
  const res = await db.execute("DELETE FROM action_execution_locks WHERE expires_at <= ?", [now]);
  return res.affectedRows ?? 0;
}
