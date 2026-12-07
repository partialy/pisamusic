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

const eventColumns: SchemaColumn[] = [
  str("id", 64, false),
  str("installation_scope", 96, false),
  str("event_id", 64, false),
  str("batch_id", 64, false),
  str("user_id", 64, false),
  str("platform", 16, false),
  str("device_id", 128, false),
  str("app_version", 64, false),
  str("trace_id", 64, true),
  str("span_id", 64, true),
  str("parent_span_id", 64, true),
  str("session_id", 64, true),
  num("occurred_at", false),
  num("received_at", false),
  num("elapsed_ms", false),
  str("category", 32, false),
  str("level", 16, false),
  str("event_name", 128, false),
  str("outcome", 32, true),
  str("source", 32, true),
  num("duration_ms", true),
  str("error_code", 64, true),
  str("message", 1024, false),
  str("payload_json", undefined, false),
  num("schema_version", false),
];

const eventIndexes = [
  { name: "idx_cle_scope_event", columns: ["installation_scope", "event_id"], unique: true },
  { name: "idx_cle_cat_time", columns: ["category", "occurred_at"], unique: false },
  { name: "idx_cle_plat_dev_time", columns: ["platform", "device_id", "occurred_at"], unique: false },
  { name: "idx_cle_trace", columns: ["trace_id", "occurred_at"], unique: false },
  { name: "idx_cle_lvl_time", columns: ["level", "occurred_at"], unique: false },
  { name: "idx_cle_user_time", columns: ["user_id", "occurred_at"], unique: false },
];

export const clientLogEventsTable: SchemaTable = {
  name: "client_log_events",
  columns: eventColumns,
  primaryKey: ["id"],
  foreignSql: [],
  createSql:
    `CREATE TABLE ${q("client_log_events")} (\n` +
    [
      ...eventColumns.map((c) => `  ${q(c.name)} ${c.type}${c.nullable ? " NULL" : " NOT NULL"}`),
      `  PRIMARY KEY (${q("id")})`,
      ...eventIndexes.map(
        (i) => `  ${i.unique ? "UNIQUE KEY" : "KEY"} ${q(i.name)} (${i.columns.map(q).join(", ")})`,
      ),
    ].join(",\n") +
    `\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`,
};

const batchColumns: SchemaColumn[] = [
  str("batch_id", 64, false),
  str("user_id", 64, false),
  str("installation_scope", 96, false),
  str("platform", 16, false),
  str("device_id", 128, false),
  str("app_version", 64, false),
  str("trigger_mode", 16, false),
  num("policy_revision", false),
  num("received_count", false),
  num("accepted_count", false),
  num("duplicate_count", false),
  num("rejected_count", false),
  num("payload_bytes", false),
  str("status", 32, false),
  str("error_summary", 512, true),
  num("created_at", false),
];

const batchIndexes = [
  { name: "idx_club_created", columns: ["created_at"] },
  { name: "idx_club_device", columns: ["device_id", "created_at"] },
];

export const clientLogUploadBatchesTable: SchemaTable = {
  name: "client_log_upload_batches",
  columns: batchColumns,
  primaryKey: ["batch_id"],
  foreignSql: [],
  createSql:
    `CREATE TABLE ${q("client_log_upload_batches")} (\n` +
    [
      ...batchColumns.map((c) => `  ${q(c.name)} ${c.type}${c.nullable ? " NULL" : " NOT NULL"}`),
      `  PRIMARY KEY (${q("batch_id")})`,
      ...batchIndexes.map((i) => `  KEY ${q(i.name)} (${i.columns.map(q).join(", ")})`),
    ].join(",\n") +
    `\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`,
};

const auditColumns: SchemaColumn[] = [
  str("id", 64, false),
  str("admin_username", 64, false),
  str("action", 64, false),
  str("summary", 512, false),
  str("detail_json", undefined, false),
  num("created_at", false),
];

const auditIndexes = [{ name: "idx_clal_created", columns: ["created_at"] }];

export const clientLogAuditLogsTable: SchemaTable = {
  name: "client_log_audit_logs",
  columns: auditColumns,
  primaryKey: ["id"],
  foreignSql: [],
  createSql:
    `CREATE TABLE ${q("client_log_audit_logs")} (\n` +
    [
      ...auditColumns.map((c) => `  ${q(c.name)} ${c.type}${c.nullable ? " NULL" : " NOT NULL"}`),
      `  PRIMARY KEY (${q("id")})`,
      ...auditIndexes.map((i) => `  KEY ${q(i.name)} (${i.columns.map(q).join(", ")})`),
    ].join(",\n") +
    `\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`,
};

export const clientLogTables: SchemaTable[] = [
  clientLogEventsTable,
  clientLogUploadBatchesTable,
  clientLogAuditLogsTable,
];

export const clientLogTableNames = clientLogTables.map((t) => t.name);

function sqliteTableSql(tableName: string, cols: SchemaColumn[], pk: string): string {
  return (
    `CREATE TABLE IF NOT EXISTS ${q(tableName)} (\n` +
    [...cols.map((c) => `${c.name} ${c.sqliteType}${c.nullable ? "" : " NOT NULL"}`), `PRIMARY KEY (${pk})`].join(",\n") +
    "\n);\n"
  );
}

export const CLIENT_LOGS_SQL =
  sqliteTableSql("client_log_events", eventColumns, "id") +
  eventIndexes
    .map((i) =>
      i.unique
        ? `CREATE UNIQUE INDEX IF NOT EXISTS ${i.name} ON client_log_events(${i.columns.join(",")});`
        : `CREATE INDEX IF NOT EXISTS ${i.name} ON client_log_events(${i.columns.join(",")});`,
    )
    .join("\n") +
  "\n" +
  sqliteTableSql("client_log_upload_batches", batchColumns, "batch_id") +
  batchIndexes.map((i) => `CREATE INDEX IF NOT EXISTS ${i.name} ON client_log_upload_batches(${i.columns.join(",")});`).join("\n") +
  "\n" +
  sqliteTableSql("client_log_audit_logs", auditColumns, "id") +
  auditIndexes.map((i) => `CREATE INDEX IF NOT EXISTS ${i.name} ON client_log_audit_logs(${i.columns.join(",")});`).join("\n") +
  "\n";
