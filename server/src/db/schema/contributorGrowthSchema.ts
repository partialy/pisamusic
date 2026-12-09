import type { SchemaColumn, SchemaTable } from "./types";

const id = (name: string, nullable = false): SchemaColumn => ({ name, type: "VARCHAR(64)", sqliteType: "TEXT", nullable });
const text = (name: string, length: number, nullable = false): SchemaColumn => ({ name, type: `VARCHAR(${length})`, sqliteType: "TEXT", nullable });
const int = (name: string, nullable = false): SchemaColumn => ({ name, type: "BIGINT", sqliteType: "INTEGER", nullable });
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
  define("music_contributor_growth_audit", [id("id"),text("actor",191),{name:"before_json",type:"LONGTEXT",sqliteType:"TEXT",nullable:false},{name:"after_json",type:"LONGTEXT",sqliteType:"TEXT",nullable:false},int("created_at")], ["id"], {idx_mcga_created:["created_at","id"]}),
  define("music_contributor_growth", [id("user_id"),int("total_request_count"),int("growth_value_units"),int("last_settled_at",true),int("created_at"),int("updated_at")], ["user_id"]),
  define("music_credential_growth_daily_stats", [id("credential_id"),text("day_key",10),id("user_id"),text("source",32),int("request_count"),int("ratio_bps"),int("settled_count"),int("settled_growth_units"),int("settled_at",true),int("created_at"),int("updated_at")], ["credential_id","day_key"], {idx_mcgd_user:["user_id","day_key"],idx_mcgd_day:["day_key","credential_id"]}),
  define("music_contributor_growth_policies", [text("day_key",10),int("ratio_bps"),int("created_at"),int("updated_at")], ["day_key"]),
];
export const contributorGrowthTables=definitions.map(({table})=>table);
export const CONTRIBUTOR_GROWTH_SQL=definitions.map(({sqlite})=>sqlite).join("\n")+"\n";
