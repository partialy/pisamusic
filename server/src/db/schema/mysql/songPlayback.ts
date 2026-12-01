import type { SchemaColumn, SchemaTable } from "../types";
const str = (name: string, size: number): SchemaColumn => ({ name, type: "VARCHAR(" + size + ")", nullable: false, sqliteType: "TEXT" });
const num = (name: string): SchemaColumn => ({ name, type: "BIGINT", nullable: false, sqliteType: "INTEGER" });
const q = (name: string) => String.fromCharCode(96) + name + String.fromCharCode(96);
function table(name: string, columns: SchemaColumn[], primaryKey: string[], index?: string[]): SchemaTable {
  const fields = columns.map(c => "  " + q(c.name) + " " + c.type + " NOT NULL");
  fields.push("  PRIMARY KEY (" + primaryKey.map(q).join(", ") + ")");
  if (index) fields.push("  KEY " + q("idx_playback_reservation_device") + " (" + index.map(q).join(", ") + ")");
  return { name, columns, primaryKey, foreignSql: [], createSql: "CREATE TABLE " + q(name) + " (\n" + fields.join(",\n") + "\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC" };
}
export const songPlaybackTables = [
  table("song_playback_usage", [str("device_kind", 16), str("device_id", 191), num("used_count"), num("created_at"), num("updated_at")], ["device_kind", "device_id"]),
  table("song_playback_reservations", [str("request_id", 64), str("device_kind", 16), str("device_id", 191), num("expires_at"), num("created_at")], ["request_id"], ["device_kind", "device_id", "expires_at"]),
];
export const songPlaybackTableNames = songPlaybackTables.map(table => table.name);
