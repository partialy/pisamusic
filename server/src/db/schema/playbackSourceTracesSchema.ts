import type { SchemaColumn, SchemaTable } from "./types";

const str = (name: string, size?: number, nullable = false): SchemaColumn => ({
  name,
  type: size ? `VARCHAR(${size})` : "LONGTEXT",
  nullable,
  sqliteType: "TEXT",
});

const num = (name: string, nullable = false): SchemaColumn => ({
  name,
  type: "BIGINT",
  nullable,
  sqliteType: "INTEGER",
});

const q = (name: string) => `\`${name}\``;

const columns: SchemaColumn[] = [
  str("trace_id", 64, false),
  str("platform", 16, false),
  str("user_id", 64, true),
  str("device_id", 191, true),
  str("app_version", 64, false),
  num("app_version_code", false),
  str("os_version", 64, false),
  str("device_model", 128, false),
  str("network_type", 32, false),
  num("occurred_at", false),
  num("received_at", false),
  str("trigger_reason", 32, false),
  num("policy_revision", false),
  str("policy_mode", 16, false),
  num("entered_fallback", false),
  str("skip_reason", 64, true),
  str("try_order", 128, false),
  str("origin_source", 32, false),
  str("origin_song_id", 191, false),
  str("origin_title", 255, false),
  str("origin_artist", 255, false),
  num("origin_duration_sec", true),
  str("origin_info_json", undefined, false),
  str("kw_info_json", undefined, true),
  str("wy_info_json", undefined, true),
  str("qq_info_json", undefined, true),
  str("kg_info_json", undefined, true),
  str("extra_sources_json", undefined, true),
  str("final_outcome", 32, false),
  str("actual_source", 32, true),
  str("actual_song_id", 191, true),
  str("actual_quality_key", 64, true),
  num("is_switched", false),
  num("from_match_cache", false),
  num("from_physical_cache", false),
  str("failed_stage", 32, true),
  str("error_summary", 512, true),
  num("total_duration_ms", false),
  str("timeline_json", undefined, false),
];

export const playbackSourceTraceIndexes = [
  { name: "idx_pst_occurred", columns: ["occurred_at", "trace_id"] },
  { name: "idx_pst_received", columns: ["received_at", "trace_id"] },
  { name: "idx_pst_platform_outcome", columns: ["platform", "final_outcome", "occurred_at"] },
  { name: "idx_pst_origin_actual", columns: ["origin_source", "actual_source", "occurred_at"] },
  { name: "idx_pst_user_occurred", columns: ["user_id", "occurred_at"] },
];

export const playbackSourceTracesTable: SchemaTable = {
  name: "playback_source_traces",
  columns,
  primaryKey: ["trace_id"],
  foreignSql: [],
  createSql:
    `CREATE TABLE ${q("playback_source_traces")} (\n` +
    [
      ...columns.map((c) => `  ${q(c.name)} ${c.type}${c.nullable ? " NULL" : " NOT NULL"}`),
      `  PRIMARY KEY (${q("trace_id")})`,
      ...playbackSourceTraceIndexes.map(
        (i) => `  KEY ${q(i.name)} (${i.columns.map(q).join(", ")})`,
      ),
    ].join(",\n") +
    `\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`,
};

export const PLAYBACK_SOURCE_TRACES_SQL =
  `CREATE TABLE IF NOT EXISTS ${q("playback_source_traces")} (\n` +
  [
    ...columns.map((c) => `${c.name} ${c.sqliteType}${c.nullable ? "" : " NOT NULL"}`),
    "PRIMARY KEY (trace_id)",
  ].join(",\n") +
  "\n);\n" +
  playbackSourceTraceIndexes
    .map((i) => `CREATE INDEX IF NOT EXISTS ${i.name} ON playback_source_traces(${i.columns.join(",")});`)
    .join("\n") +
  "\n";
