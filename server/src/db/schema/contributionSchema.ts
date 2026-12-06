import type { SchemaColumn, SchemaTable } from "./types";

const id = (name: string, nullable = false): SchemaColumn => ({ name, type: "VARCHAR(64)", sqliteType: "TEXT", nullable });
const text = (name: string, length: number, nullable = false): SchemaColumn => ({ name, type: `VARCHAR(${length})`, sqliteType: "TEXT", nullable });
const int = (name: string, nullable = false): SchemaColumn => ({ name, type: "BIGINT", sqliteType: "INTEGER", nullable });
const secret: SchemaColumn = { name: "candidate_encrypted", type: "LONGTEXT", sqliteType: "TEXT", nullable: true };
const q = (name: string) => `\`${name}\``;
type Indexes = Record<string, string[]>;

function define(name: string, columns: SchemaColumn[], primaryKey: string[], indexes: Indexes = {}) {
  const fields = (mysql: boolean) => [
    ...columns.map(column => `${q(column.name)} ${mysql ? column.type : column.sqliteType}${column.nullable ? "" : " NOT NULL"}`),
    `PRIMARY KEY (${primaryKey.map(q).join(", ")})`,
    ...Object.entries(indexes).filter(([key]) => key.startsWith("ux_")).map(([key, parts]) =>
      mysql ? `UNIQUE KEY ${q(key)} (${parts.map(q).join(", ")})` : `CONSTRAINT ${q(key)} UNIQUE (${parts.map(q).join(", ")})`),
  ];
  const regular = Object.entries(indexes).filter(([key]) => !key.startsWith("ux_"));
  const table: SchemaTable = {
    name, columns, primaryKey, foreignSql: [],
    createSql: `CREATE TABLE ${q(name)} (\n  ${[...fields(true), ...regular.map(([key, parts]) => `KEY ${q(key)} (${parts.map(q).join(", ")})`)].join(",\n  ")}\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`,
  };
  const sqlite = `CREATE TABLE IF NOT EXISTS ${q(name)} (${fields(false).join(", ")});\n${regular.map(([key, parts]) =>
    `CREATE INDEX IF NOT EXISTS ${q(key)} ON ${q(name)} (${parts.map(q).join(", ")});`).join("\n")}`;
  return { table, sqlite };
}

const definitions = [
  define("music_contributors", [id("user_id"), int("became_at"), int("account_count"), int("active_account_count"),
    int("total_downloads_earned"), int("updated_at")], ["user_id"]),
  define("music_credential_contributions", [id("credential_id"), id("user_id"), text("source", 32), text("review_status", 24),
    text("review_mode", 16), text("check_status", 24), int("valid_until", true), int("next_check_at", true), int("checked_at", true),
    int("check_failures"), int("manual_disabled"), int("withdrawn_at", true), int("updated_at")], ["credential_id"],
  { idx_mcc_user: ["user_id", "review_status", "valid_until"], idx_mcc_due: ["next_check_at", "credential_id"] }),
  define("music_credential_identities", [text("source", 32), id("fingerprint"), id("credential_id"), id("user_id")],
    ["source", "fingerprint"], { ux_mci_credential: ["credential_id"] }),
  define("music_credential_submissions", [id("id"), id("user_id"), id("credential_id", true), text("source", 32),
    id("idempotency_key"), id("fingerprint"), int("base_revision", true), text("decision", 24), text("reason", 255, true), secret,
    int("created_at"), int("updated_at")], ["id"], { ux_mcs_idempotency: ["user_id", "idempotency_key"],
    idx_mcs_review: ["decision", "created_at"], idx_mcs_credential: ["credential_id", "decision"] }),
  define("music_credential_validation_logs", [id("id"), id("credential_id", true), id("user_id"), text("source", 32),
    text("trigger_type", 24), text("result", 24), text("reason", 255, true), text("actor", 128, true),
    { name: "detail_json", type: "LONGTEXT", sqliteType: "TEXT", nullable: true }, int("created_at")], ["id"],
  { idx_mcvl_lookup: ["credential_id", "created_at"], idx_mcvl_time: ["created_at"] }),
  define("music_credential_usage_events", [id("id"), id("credential_id"), id("user_id"), int("occurred_at")], ["id"],
  { idx_mcue_time: ["occurred_at"] }),
  define("music_credential_daily_stats", [id("credential_id"), text("day_key", 10), id("user_id"), text("source", 32),
    int("rewardable_count"), int("updated_at")], ["credential_id", "day_key"], { idx_mcds_day: ["day_key", "credential_id"], idx_mcds_user: ["user_id", "day_key"] }),
  define("music_credential_reward_logs", [id("credential_id"), text("day_key", 10), id("user_id"), text("source", 32),
    int("eligible_count"), int("ratio_bps"), int("amount"), text("status", 16), text("error_code", 64, true), int("created_at"),
    int("updated_at")], ["credential_id", "day_key"], { idx_mcr_user: ["user_id", "day_key"], idx_mcr_day: ["day_key", "status"] }),
  define("music_credential_reward_policies", [text("day_key", 10), int("ratio_bps"), int("daily_cap", true)], ["day_key"]),
];

export const contributionTables = definitions.map(({ table }) => table);
export const contributionTableNames = contributionTables.map(table => table.name);
export const CONTRIBUTION_SQL = definitions.map(({ sqlite }) => sqlite).join("\n");
