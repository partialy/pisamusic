import type { SchemaColumn, SchemaTable } from "./types";

const col = (
  name: string,
  type: string,
  sqliteType: string,
  nullable = false,
  defaultSql?: string,
): SchemaColumn => ({
  name,
  type,
  sqliteType,
  nullable,
  ...(defaultSql !== undefined ? { default: defaultSql } : {}),
});

const q = (s: string) => String.fromCharCode(96) + s + String.fromCharCode(96);

const formatColumn = (c: SchemaColumn, mysql: boolean): string => {
  const typeSql = mysql ? c.type : c.sqliteType;
  const nullSql = c.nullable ? "NULL" : "NOT NULL";
  const defSql =
    c.default !== undefined
      ? ` DEFAULT ${c.default}`
      : c.nullable
        ? " DEFAULT NULL"
        : "";
  return `${q(c.name)} ${typeSql} ${nullSql}${defSql}`;
};

const templateColumns: readonly SchemaColumn[] = [
  col("code", "VARCHAR(64)", "TEXT"),
  col("category", "VARCHAR(32)", "TEXT"),
  col("name", "VARCHAR(128)", "TEXT"),
  col("description", "VARCHAR(255)", "TEXT", false, "''"),
  col("title_template", "VARCHAR(200)", "TEXT"),
  col("body_doc_json", "LONGTEXT", "TEXT"),
  col("tone", "VARCHAR(24)", "TEXT", false, "'brand'"),
  col("variables_json", "LONGTEXT", "TEXT"),
  col("enabled", "TINYINT(1)", "INTEGER", false, "1"),
  col("updated_by", "VARCHAR(64)", "TEXT", false, "''"),
  col("updated_at", "BIGINT", "INTEGER", false, "0"),
];

const campaignColumns: readonly SchemaColumn[] = [
  col("id", "VARCHAR(64)", "TEXT"),
  col("title", "VARCHAR(200)", "TEXT"),
  col("category", "VARCHAR(32)", "TEXT"),
  col("tone", "VARCHAR(24)", "TEXT", false, "'brand'"),
  col("body_doc_json", "LONGTEXT", "TEXT"),
  col("target_type", "VARCHAR(32)", "TEXT"),
  col("target_count", "INT(11)", "INTEGER", false, "0"),
  col("sent_count", "INT(11)", "INTEGER", false, "0"),
  col("status", "VARCHAR(24)", "TEXT", false, "'completed'"),
  col("operator", "VARCHAR(64)", "TEXT", false, "''"),
  col("created_at", "BIGINT", "INTEGER"),
];

const userNotificationColumns: readonly SchemaColumn[] = [
  col("id", "VARCHAR(64)", "TEXT"),
  col("user_id", "VARCHAR(64)", "TEXT"),
  col("category", "VARCHAR(32)", "TEXT"),
  col("template_code", "VARCHAR(64)", "TEXT", true),
  col("campaign_id", "VARCHAR(64)", "TEXT", true),
  col("dedupe_key", "VARCHAR(64)", "TEXT", true),
  col("title", "VARCHAR(200)", "TEXT"),
  col("summary", "VARCHAR(255)", "TEXT", false, "''"),
  col("body_doc_json", "LONGTEXT", "TEXT"),
  col("tone", "VARCHAR(24)", "TEXT", false, "'brand'"),
  col("read_at", "BIGINT", "INTEGER", true),
  col("deleted_at", "BIGINT", "INTEGER", true),
  col("created_at", "BIGINT", "INTEGER"),
];

export const notificationTemplatesTable: SchemaTable = {
  name: "notification_templates",
  columns: templateColumns,
  primaryKey: ["code"],
  foreignSql: [],
  createSql:
    "CREATE TABLE " +
    q("notification_templates") +
    " (" +
    [
      ...templateColumns.map((c) => formatColumn(c, true)),
      `PRIMARY KEY (${q("code")})`,
      `KEY ${q("idx_notification_templates_category")} (${q("category")})`,
    ].join(", ") +
    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
};

export const notificationCampaignsTable: SchemaTable = {
  name: "notification_campaigns",
  columns: campaignColumns,
  primaryKey: ["id"],
  foreignSql: [],
  createSql:
    "CREATE TABLE " +
    q("notification_campaigns") +
    " (" +
    [
      ...campaignColumns.map((c) => formatColumn(c, true)),
      `PRIMARY KEY (${q("id")})`,
      `KEY ${q("idx_notification_campaigns_created")} (${q("created_at")})`,
    ].join(", ") +
    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
};

export const userNotificationsTable: SchemaTable = {
  name: "user_notifications",
  columns: userNotificationColumns,
  primaryKey: ["id"],
  foreignSql: [],
  createSql:
    "CREATE TABLE " +
    q("user_notifications") +
    " (" +
    [
      ...userNotificationColumns.map((c) => formatColumn(c, true)),
      `PRIMARY KEY (${q("id")})`,
      `UNIQUE KEY ${q("ux_user_notifications_dedupe")} (${q("user_id")}, ${q("dedupe_key")})`,
      `KEY ${q("idx_user_notifications_inbox")} (${q("user_id")}, ${q("deleted_at")}, ${q("created_at")})`,
      `KEY ${q("idx_user_notifications_unread")} (${q("user_id")}, ${q("deleted_at")}, ${q("read_at")})`,
      `KEY ${q("idx_user_notifications_campaign")} (${q("campaign_id")}, ${q("created_at")})`,
    ].join(", ") +
    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
};

export const notificationTables: readonly SchemaTable[] = [
  notificationTemplatesTable,
  notificationCampaignsTable,
  userNotificationsTable,
];

export const NOTIFICATION_SQL = `
CREATE TABLE IF NOT EXISTS notification_templates (${[...templateColumns.map((c) => formatColumn(c, false)), "PRIMARY KEY (code)"].join(", ")});
CREATE INDEX IF NOT EXISTS idx_notification_templates_category ON notification_templates (category);
CREATE TABLE IF NOT EXISTS notification_campaigns (${[...campaignColumns.map((c) => formatColumn(c, false)), "PRIMARY KEY (id)"].join(", ")});
CREATE INDEX IF NOT EXISTS idx_notification_campaigns_created ON notification_campaigns (created_at);
CREATE TABLE IF NOT EXISTS user_notifications (${[...userNotificationColumns.map((c) => formatColumn(c, false)), "PRIMARY KEY (id)"].join(", ")});
CREATE UNIQUE INDEX IF NOT EXISTS ux_user_notifications_dedupe ON user_notifications (user_id, dedupe_key);
CREATE INDEX IF NOT EXISTS idx_user_notifications_inbox ON user_notifications (user_id, deleted_at, created_at);
CREATE INDEX IF NOT EXISTS idx_user_notifications_unread ON user_notifications (user_id, deleted_at, read_at);
CREATE INDEX IF NOT EXISTS idx_user_notifications_campaign ON user_notifications (campaign_id, created_at);
`;
