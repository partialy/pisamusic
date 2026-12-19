import type { SchemaColumn, SchemaTable } from "../types";
const str = (name: string, size?: number, nullable = true): SchemaColumn => ({ name, type: size ? "VARCHAR(" + size + ")" : "LONGTEXT", nullable, sqliteType: "TEXT" });
const num = (name: string, nullable = true): SchemaColumn => ({ name, type: "BIGINT", nullable, sqliteType: "INTEGER" });
const q = (name: string) => String.fromCharCode(96) + name + String.fromCharCode(96);
const columnsV49: SchemaColumn[] = [
  str("id",36,false), num("created_at",false), num("completed_at"), num("duration_ms"),
  str("user_id",32), str("device_id",36), str("device_kind",16), str("client_ip",128),
  str("source",32), str("song_id",255), str("purpose",16,false), str("requested_quality",64),
  str("effective_quality",64), str("cache_status",32), num("cache_hit"), str("cache_key",64), str("operation_id",36),
  str("status",16,false), num("http_status"), str("error_stage",32), str("error_code",64),
  str("error_message"), str("media_url"), str("trace_json"), str("response_json"),
];
export const musicLinkLogsV50ExtraCols: readonly SchemaColumn[] = [
  str("credential_id", 512),
];
const columns: SchemaColumn[] = [...columnsV49, ...musicLinkLogsV50ExtraCols];
export const musicLinkLogIndexes = [
  { name: "idx_mll_time", columns: ["created_at","id"] },
  ...["user_id","device_id","source","status","purpose"].map(name => ({ name: "idx_mll_" + name, columns: [name,"created_at","id"] })),
  { name: "idx_mll_song", columns: ["song_id","created_at","id"] },
];
function buildTable(cols: SchemaColumn[]): SchemaTable {
  return {
    name: "music_link_logs", columns: cols, primaryKey: ["id"], foreignSql: [],
    createSql: "CREATE TABLE " + q("music_link_logs") + " (\n" + [
      ...cols.map(c => "  " + q(c.name) + " " + c.type + (c.nullable ? " NULL" : " NOT NULL")),
      "  PRIMARY KEY (" + q("id") + ")",
      ...musicLinkLogIndexes.map(i => "  KEY " + q(i.name) + " (" + i.columns.map(q).join(", ") + ")"),
    ].join(",\n") + "\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
  };
}
export const musicLinkLogsTableV49: SchemaTable = buildTable(columnsV49);
export const musicLinkLogsTable: SchemaTable = buildTable(columns);
