import { getAppDb } from "./appDb";
import type { DbClient, DbTransaction, SqlValue } from "./core/types";
import { buildPaginatedList } from "../utils/pagination";

export type NotificationCategory = "system" | "benefit" | "interaction";
export type NotificationTargetType = "users" | "vip" | "all";

export type NotificationTemplateRow = {
  code: string;
  category: NotificationCategory;
  name: string;
  description: string;
  title_template: string;
  body_doc_json: string;
  tone: string;
  variables_json: string;
  enabled: number;
  updated_by: string;
  updated_at: number;
};

export type NotificationCampaignRow = {
  id: string;
  title: string;
  category: NotificationCategory;
  tone: string;
  body_doc_json: string;
  target_type: NotificationTargetType;
  target_count: number;
  sent_count: number;
  status: string;
  operator: string;
  created_at: number;
};

export type UserNotificationRow = {
  id: string;
  user_id: string;
  category: NotificationCategory;
  template_code: string | null;
  campaign_id: string | null;
  dedupe_key: string | null;
  title: string;
  summary: string;
  body_doc_json: string;
  tone: string;
  read_at: number | null;
  deleted_at: number | null;
  created_at: number;
};

function isDuplicateError(err: unknown): boolean {
  const code = String((err as { code?: unknown })?.code ?? "");
  const msg = err instanceof Error ? err.message : String(err ?? "");
  return (
    code === "ER_DUP_ENTRY" ||
    code === "SQLITE_CONSTRAINT_UNIQUE" ||
    code === "SQLITE_CONSTRAINT" ||
    /UNIQUE constraint failed|Duplicate entry/i.test(msg)
  );
}

export async function listStoredNotificationTemplates(
  db: DbTransaction = getAppDb(),
): Promise<NotificationTemplateRow[]> {
  return db.query<NotificationTemplateRow>(
    "SELECT * FROM notification_templates ORDER BY category ASC, code ASC",
  );
}

export async function readStoredNotificationTemplate(
  code: string,
  db: DbTransaction = getAppDb(),
): Promise<NotificationTemplateRow | null> {
  return db.queryOne<NotificationTemplateRow>(
    "SELECT * FROM notification_templates WHERE code = ?",
    [code],
  );
}

export async function upsertNotificationTemplate(
  row: NotificationTemplateRow,
  db: DbTransaction = getAppDb(),
): Promise<void> {
  const params: SqlValue[] = [
    row.code,
    row.category,
    row.name,
    row.description,
    row.title_template,
    row.body_doc_json,
    row.tone,
    row.variables_json,
    row.enabled,
    row.updated_by,
    row.updated_at,
  ];
  await db.execute(
    db.dialect === "mysql"
      ? `INSERT INTO notification_templates
           (code, category, name, description, title_template, body_doc_json, tone, variables_json, enabled, updated_by, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
         ON DUPLICATE KEY UPDATE
           category = VALUES(category),
           name = VALUES(name),
           description = VALUES(description),
           title_template = VALUES(title_template),
           body_doc_json = VALUES(body_doc_json),
           tone = VALUES(tone),
           variables_json = VALUES(variables_json),
           enabled = VALUES(enabled),
           updated_by = VALUES(updated_by),
           updated_at = VALUES(updated_at)`
      : `INSERT INTO notification_templates
           (code, category, name, description, title_template, body_doc_json, tone, variables_json, enabled, updated_by, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT(code) DO UPDATE SET
           category = excluded.category,
           name = excluded.name,
           description = excluded.description,
           title_template = excluded.title_template,
           body_doc_json = excluded.body_doc_json,
           tone = excluded.tone,
           variables_json = excluded.variables_json,
           enabled = excluded.enabled,
           updated_by = excluded.updated_by,
           updated_at = excluded.updated_at`,
    params,
  );
}

export async function deleteStoredNotificationTemplate(
  code: string,
  db: DbTransaction = getAppDb(),
): Promise<void> {
  await db.execute("DELETE FROM notification_templates WHERE code = ?", [code]);
}

export async function insertNotificationCampaign(
  row: NotificationCampaignRow,
  db: DbTransaction = getAppDb(),
): Promise<void> {
  await db.execute(
    `INSERT INTO notification_campaigns
       (id, title, category, tone, body_doc_json, target_type, target_count, sent_count, status, operator, created_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
    [
      row.id,
      row.title,
      row.category,
      row.tone,
      row.body_doc_json,
      row.target_type,
      row.target_count,
      row.sent_count,
      row.status,
      row.operator,
      row.created_at,
    ],
  );
}

export async function updateNotificationCampaignProgress(
  id: string,
  sentCount: number,
  status: string,
  db: DbTransaction = getAppDb(),
): Promise<void> {
  await db.execute(
    "UPDATE notification_campaigns SET sent_count = ?, status = ? WHERE id = ?",
    [sentCount, status, id],
  );
}

export async function listNotificationCampaigns(
  query: { offset: number; limit: number; category?: NotificationCategory },
  db: DbTransaction = getAppDb(),
) {
  const where: string[] = [];
  const args: SqlValue[] = [];
  if (query.category) {
    where.push("category = ?");
    args.push(query.category);
  }
  const filter = where.length ? ` WHERE ${where.join(" AND ")}` : "";
  const total = await db.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total FROM notification_campaigns${filter}`,
    args,
  );
  const rows = await db.query<NotificationCampaignRow>(
    `SELECT * FROM notification_campaigns${filter} ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?`,
    [...args, query.limit, query.offset],
  );
  return buildPaginatedList(rows, Number(total?.total ?? 0), query.offset, query.limit);
}

/** 幂等写入单条用户通知；若命中 (user_id, dedupe_key) 唯一约束则返回 false */
export async function insertUserNotification(
  row: UserNotificationRow,
  db: DbTransaction = getAppDb(),
): Promise<boolean> {
  try {
    await db.execute(
      `INSERT INTO user_notifications
         (id, user_id, category, template_code, campaign_id, dedupe_key, title, summary, body_doc_json, tone, read_at, deleted_at, created_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
      [
        row.id,
        row.user_id,
        row.category,
        row.template_code,
        row.campaign_id,
        row.dedupe_key,
        row.title,
        row.summary,
        row.body_doc_json,
        row.tone,
        row.read_at,
        row.deleted_at,
        row.created_at,
      ],
    );
    return true;
  } catch (err) {
    if (row.dedupe_key && isDuplicateError(err)) {
      return false;
    }
    throw err;
  }
}

export async function getUserNotificationUnreadSummary(
  userId: string,
  db: DbTransaction = getAppDb(),
): Promise<{ unreadCount: number; latestAt: number | null }> {
  const row = await db.queryOne<{ unread_count: number; latest_at: number | null }>(
    `SELECT COUNT(*) AS unread_count, MAX(created_at) AS latest_at
       FROM user_notifications
      WHERE user_id = ? AND deleted_at IS NULL AND read_at IS NULL`,
    [userId],
  );
  return {
    unreadCount: Number(row?.unread_count ?? 0),
    latestAt: row?.latest_at !== null && row?.latest_at !== undefined ? Number(row.latest_at) : null,
  };
}

export async function listUserNotifications(
  userId: string,
  query: {
    offset: number;
    limit: number;
    category?: NotificationCategory;
    unreadOnly?: boolean;
  },
  db: DbTransaction = getAppDb(),
) {
  const where = ["user_id = ?", "deleted_at IS NULL"];
  const args: SqlValue[] = [userId];
  if (query.category) {
    where.push("category = ?");
    args.push(query.category);
  }
  if (query.unreadOnly) {
    where.push("read_at IS NULL");
  }
  const filter = ` WHERE ${where.join(" AND ")}`;
  const total = await db.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total FROM user_notifications${filter}`,
    args,
  );
  const rows = await db.query<UserNotificationRow>(
    `SELECT * FROM user_notifications${filter} ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?`,
    [...args, query.limit, query.offset],
  );
  return buildPaginatedList(rows, Number(total?.total ?? 0), query.offset, query.limit);
}

export async function readUserNotification(
  userId: string,
  id: string,
  db: DbTransaction = getAppDb(),
): Promise<UserNotificationRow | null> {
  return db.queryOne<UserNotificationRow>(
    "SELECT * FROM user_notifications WHERE id = ? AND user_id = ? AND deleted_at IS NULL",
    [id, userId],
  );
}

export async function markUserNotificationRead(
  userId: string,
  id: string,
  now = Date.now(),
  db: DbTransaction = getAppDb(),
): Promise<boolean> {
  const res = await db.execute(
    "UPDATE user_notifications SET read_at = COALESCE(read_at, ?) WHERE id = ? AND user_id = ? AND deleted_at IS NULL",
    [now, id, userId],
  );
  return (res.affectedRows ?? 0) > 0;
}

export async function markAllUserNotificationsRead(
  userId: string,
  category?: NotificationCategory,
  now = Date.now(),
  db: DbTransaction = getAppDb(),
): Promise<number> {
  const where = ["user_id = ?", "deleted_at IS NULL", "read_at IS NULL"];
  const args: SqlValue[] = [now, userId];
  if (category) {
    where.push("category = ?");
    args.push(category);
  }
  const res = await db.execute(
    `UPDATE user_notifications SET read_at = ? WHERE ${where.join(" AND ")}`,
    args,
  );
  return res.affectedRows ?? 0;
}

export async function adminSoftDeleteUserNotification(
  id: string,
  now = Date.now(),
  db: DbTransaction = getAppDb(),
): Promise<boolean> {
  const res = await db.execute(
    "UPDATE user_notifications SET deleted_at = ? WHERE id = ? AND deleted_at IS NULL",
    [now, id],
  );
  if ((res.affectedRows ?? 0) > 0) {
    await db.execute("DELETE FROM notification_action_states WHERE notification_id = ?", [id]);
    return true;
  }
  return false;
}

export async function adminDeleteNotificationCampaign(
  id: string,
  now = Date.now(),
  db: DbClient = getAppDb(),
): Promise<{ existed: boolean; deletedNotifications: number }> {
  return db.transaction(async (tx) => {
    const existing = await tx.queryOne<{ id: string }>(
      "SELECT id FROM notification_campaigns WHERE id = ?",
      [id],
    );
    if (!existing) {
      return { existed: false, deletedNotifications: 0 };
    }
    const notifRes = await tx.execute(
      "UPDATE user_notifications SET deleted_at = ? WHERE campaign_id = ? AND deleted_at IS NULL",
      [now, id],
    );
    await tx.execute(
      "DELETE FROM notification_action_states WHERE notification_id IN (SELECT id FROM user_notifications WHERE campaign_id = ?)",
      [id],
    );
    await tx.execute("DELETE FROM notification_campaigns WHERE id = ?", [id]);
    return {
      existed: true,
      deletedNotifications: notifRes.affectedRows ?? 0,
    };
  });
}

export type AdminUserNotificationRow = UserNotificationRow & {
  user_username: string | null;
  user_display_name: string | null;
  user_email: string | null;
};

export async function listAdminUserNotifications(
  query: {
    offset: number;
    limit: number;
    category?: NotificationCategory;
    keyword?: string;
    userId?: string;
    campaignId?: string;
    readStatus?: "read" | "unread";
  },
  db: DbTransaction = getAppDb(),
) {
  const where: string[] = ["n.deleted_at IS NULL"];
  const args: SqlValue[] = [];
  if (query.category) {
    where.push("n.category = ?");
    args.push(query.category);
  }
  if (query.userId) {
    where.push("n.user_id = ?");
    args.push(query.userId);
  }
  if (query.campaignId) {
    where.push("n.campaign_id = ?");
    args.push(query.campaignId);
  }
  if (query.readStatus === "read") {
    where.push("n.read_at IS NOT NULL");
  } else if (query.readStatus === "unread") {
    where.push("n.read_at IS NULL");
  }
  if (query.keyword) {
    const like = `%${query.keyword}%`;
    where.push(
      "(n.title LIKE ? OR n.summary LIKE ? OR n.user_id LIKE ? OR u.username LIKE ? OR u.display_name LIKE ? OR u.email LIKE ?)",
    );
    args.push(like, like, like, like, like, like);
  }
  const filter = ` WHERE ${where.join(" AND ")}`;
  const total = await db.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total
       FROM user_notifications n
       LEFT JOIN users u ON u.id = n.user_id${filter}`,
    args,
  );
  const rows = await db.query<AdminUserNotificationRow>(
    `SELECT n.*,
            u.username AS user_username,
            u.display_name AS user_display_name,
            u.email AS user_email
       FROM user_notifications n
       LEFT JOIN users u ON u.id = n.user_id${filter}
      ORDER BY n.created_at DESC, n.id DESC
      LIMIT ? OFFSET ?`,
    [...args, query.limit, query.offset],
  );
  return buildPaginatedList(rows, Number(total?.total ?? 0), query.offset, query.limit);
}

export async function listTargetUserIds(
  targetType: NotificationTargetType,
  explicitUserIds: string[] = [],
  now = Date.now(),
  db: DbClient = getAppDb(),
): Promise<string[]> {
  if (targetType === "users") {
    const clean = [...new Set(explicitUserIds.map((x) => x.trim()).filter(Boolean))];
    if (!clean.length) return [];
    const placeholders = clean.map(() => "?").join(",");
    const rows = await db.query<{ id: string }>(
      `SELECT id FROM users WHERE id IN (${placeholders})`,
      clean,
    );
    return rows.map((r) => r.id);
  }
  if (targetType === "vip") {
    const rows = await db.query<{ id: string }>(
      "SELECT id FROM users WHERE vip_enabled = 1 AND vip_expires_at IS NOT NULL AND vip_expires_at > ?",
      [now],
    );
    return rows.map((r) => r.id);
  }
  const rows = await db.query<{ id: string }>("SELECT id FROM users");
  return rows.map((r) => r.id);
}
