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

export const musicCredentialTables: readonly SchemaTable[] = [
  table("music_source_credentials", [
    text("id", 64), text("source", 32), text("name", 128), large("cookie_encrypted"), int("enabled"),
    text("status", 32), int("priority"), int("revision"), int("cooldown_until", true), int("last_used_at", true),
    int("last_checked_at", true), int("last_refresh_at", true), int("request_count"), int("success_count"),
    int("failure_count"), text("last_error", 255, true), int("created_at"), int("updated_at"),
  ], { idx_music_credential_source: ["source", "enabled", "priority"] }),
  table("music_source_credential_logs", [
    text("id", 64), text("credential_id", 64), text("source", 32), text("event", 32), text("result", 32),
    text("summary", 255, true), int("created_at"),
  ], { idx_music_credential_log_time: ["credential_id", "created_at"] }),
];
export const musicCredentialTableNames = musicCredentialTables.map(table => table.name);
