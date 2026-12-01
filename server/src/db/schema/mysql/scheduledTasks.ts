import type { SchemaColumn, SchemaTable } from "../types";
const str = (name: string, length = 64, nullable = false): SchemaColumn =>
  ({ name, type: "VARCHAR(" + length + ")", nullable, sqliteType: "TEXT" });
const large = (name: string, nullable = false): SchemaColumn => ({ name, type: "LONGTEXT", nullable, sqliteType: "TEXT" });
const int = (name: string, nullable = false): SchemaColumn => ({ name, type: "BIGINT", nullable, sqliteType: "INTEGER" });
const q = (name: string) => "`" + name + "`";
type Index = { name: string; fields: string[]; unique?: boolean };
function table(name: string, columns: SchemaColumn[], indexes: Index[]): SchemaTable {
  const fields = columns.map(c => "  " + q(c.name) + " " + c.type + (c.nullable ? " NULL" : " NOT NULL"));
  fields.push("  PRIMARY KEY (" + q("id") + ")");
  for (const key of indexes) fields.push("  " + (key.unique ? "UNIQUE " : "") + "KEY " + q(key.name) + " (" + key.fields.map(q).join(", ") + ")");
  return { name, columns, primaryKey: ["id"], foreignSql: [], createSql: "CREATE TABLE " + q(name) +
    " (\n" + fields.join(",\n") + "\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC" };
}
export const scheduledTaskIndexes: Record<string, Index[]> = {
  scheduled_tasks: [{ name: "idx_scheduled_due", fields: ["enabled", "next_run_at"] }, { name: "ux_scheduled_resource", fields: ["resource_key"], unique: true }],
  scheduled_task_runs: [{ name: "idx_scheduled_runs_task", fields: ["task_id", "started_at"] }],
  link_probe_sessions: [{ name: "ux_link_probe_task", fields: ["task_id"], unique: true }],
};
export const scheduledTaskTables = [
  table("scheduled_tasks", [
    str("id"), str("type", 32), str("name", 128), large("config_json"), str("resource_key", 128, true),
    str("schedule_type", 16), int("interval_ms", true), int("min_interval_ms", true), int("max_interval_ms", true),
    int("enabled"), str("status", 32), int("next_run_at", true), int("last_run_at", true),
    str("lease_owner", 64, true), int("lease_until", true), int("revision"), int("created_at"), int("updated_at"),
  ], scheduledTaskIndexes.scheduled_tasks!),
  table("scheduled_task_runs", [
    str("id"), str("task_id"), int("started_at"), int("finished_at", true), str("outcome", 32), large("detail_json", true),
  ], scheduledTaskIndexes.scheduled_task_runs!),
  table("link_probe_sessions", [
    str("id"), str("task_id"), str("source", 32), str("credential_id", 64, true), large("url_encrypted"),
    str("song_id", 191, true), str("quality", 64, true), int("fetched_at", true), int("first_checked_at", true),
    int("last_success_at", true), int("first_failed_at", true), int("last_probe_at", true), int("completed_at", true),
    int("success_count"), int("failure_count"), int("consecutive_failures"), str("end_reason", 64, true), large("gaps_json"),
  ], scheduledTaskIndexes.link_probe_sessions!),
];
export const scheduledTaskTableNames = scheduledTaskTables.map(table => table.name);
