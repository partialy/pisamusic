import type { SchemaColumn, SchemaTable } from "../types";

const text = (name: string, length: number, nullable = false): SchemaColumn =>
  ({ name, type: "VARCHAR(" + length + ")", nullable, sqliteType: "TEXT" });
const large = (name: string, nullable = false): SchemaColumn =>
  ({ name, type: "LONGTEXT", nullable, sqliteType: "TEXT" });
const int = (name: string, nullable = false): SchemaColumn =>
  ({ name, type: "BIGINT", nullable, sqliteType: "INTEGER" });
const q = (name: string) => "`" + name + "`";
function table(name: string, columns: SchemaColumn[], indexes: Record<string, string[]>): SchemaTable {
  const fields = columns.map(c => "  " + q(c.name) + " " + c.type + (c.nullable ? " NULL" : " NOT NULL"));
  fields.push("  PRIMARY KEY (" + q("id") + ")");
  for (const [key, parts] of Object.entries(indexes)) fields.push("  KEY " + q(key) + " (" + parts.map(q).join(", ") + ")");
  return { name, columns, primaryKey: ["id"], foreignSql: [],
    createSql: "CREATE TABLE " + q(name) + " (\n" + fields.join(",\n") +
      "\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC" };
}

const credentialLogsTable = table("music_source_credential_logs", [
  text("id", 64), text("credential_id", 64), text("source", 32), text("event", 32), text("result", 32),
  text("summary", 255, true), int("created_at"),
], { idx_music_credential_log_time: ["credential_id", "created_at"] });

/** 保留 v18–v23 历史结构用于旧版本指纹校验，避免升级既有 MySQL 库时指纹失配。 */
export const musicCredentialTablesV18: readonly SchemaTable[] = [
  table("music_source_credentials", [
    text("id", 64), text("source", 32), text("name", 128), large("cookie_encrypted"), int("enabled"),
    text("status", 32), int("priority"), int("revision"), int("cooldown_until", true), int("last_used_at", true),
    int("last_checked_at", true), int("last_refresh_at", true), int("request_count"), int("success_count"),
    int("failure_count"), text("last_error", 255, true), int("created_at"), int("updated_at"),
  ], { idx_music_credential_source: ["source", "enabled", "priority"] }),
  credentialLogsTable,
];

export const musicCredentialTables: readonly SchemaTable[] = [
  table("music_source_credentials", [
    text("id", 64), text("source", 32), text("name", 128), large("cookie_encrypted"), int("enabled"),
    text("status", 32), int("priority"), int("revision"), int("cooldown_until", true), int("last_used_at", true),
    int("last_checked_at", true), int("last_refresh_at", true), int("request_count"), int("success_count"),
    int("failure_count"), text("last_error", 255, true), int("created_at"), int("updated_at"),
    text("submitted_by_user_id", 64, true), text("account_fingerprint", 64, true),
  ], {
    idx_music_credential_source: ["source", "enabled", "priority"],
    idx_music_credential_fingerprint: ["source", "account_fingerprint"],
  }),
  credentialLogsTable,
];
export const musicCredentialTableNames = musicCredentialTables.map(table => table.name);
