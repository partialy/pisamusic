import type { SchemaColumn, SchemaTable } from "./types";

const text = (name: string, length: number): SchemaColumn => ({
  name,
  type: "VARCHAR(" + length + ")",
  sqliteType: "TEXT",
  nullable: false,
});
const integer = (name: string): SchemaColumn => ({
  name,
  type: "BIGINT",
  sqliteType: "INTEGER",
  nullable: false,
});

const columns: readonly SchemaColumn[] = [
  text("activity_day", 191),
  text("user_id", 191),
  integer("first_seen_at"),
  integer("last_seen_at"),
];

const q = (s: string) => String.fromCharCode(96) + s + String.fromCharCode(96);
const fields = (mysql: boolean) =>
  columns.map((c) => q(c.name) + " " + (mysql ? c.type : c.sqliteType) + " NOT NULL");

export const userDailyActivityTable: SchemaTable = {
  name: "user_daily_activity",
  columns,
  primaryKey: ["activity_day", "user_id"],
  foreignSql: [],
  createSql:
    "CREATE TABLE " +
    q("user_daily_activity") +
    " (" +
    [
      ...fields(true),
      "PRIMARY KEY (" + q("activity_day") + ", " + q("user_id") + ")",
      "KEY " + q("idx_user_daily_last_seen") + " (" + q("last_seen_at") + ")",
      "KEY " + q("idx_user_daily_user") + " (" + q("user_id") + ", " + q("activity_day") + ")",
    ].join(", ") +
    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
};

export const USER_DAILY_ACTIVITY_SQL =
  "\nCREATE TABLE IF NOT EXISTS user_daily_activity (" +
  [...fields(false), "PRIMARY KEY (activity_day, user_id)"].join(", ") +
  ");\n" +
  "CREATE INDEX IF NOT EXISTS idx_user_daily_last_seen ON user_daily_activity (last_seen_at);\n" +
  "CREATE INDEX IF NOT EXISTS idx_user_daily_user ON user_daily_activity (user_id, activity_day);\n";
