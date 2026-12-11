
import type { SchemaColumn, SchemaTable } from "../types";

type Column = SchemaColumn & { defaultSql?: string };
type Index = { name: string; columns: string[]; unique?: boolean };

const text = (name: string, length?: number, nullable = false, defaultSql?: string): Column =>
  ({ name, type: length ? "VARCHAR(" + length + ")" : "LONGTEXT", sqliteType: "TEXT", nullable, defaultSql });
const time = (name: string, nullable = false, defaultSql?: string): Column =>
  ({ name, type: "BIGINT", sqliteType: "INTEGER", nullable, defaultSql });
const q = (value: string) => "\x60" + value + "\x60";

export const faqV2Columns = [
  text("answer_summary"), text("content_json"), text("asker_user_id", 64, true),
  text("asker_name", 100, false, "''"), text("source_question_id", 64, true),
  text("scope", 24, false, "'all'"), text("status", 24, false, "'published'"),
  text("permission", 24, false, "'commentable'"), time("asked_at", true), time("answered_at", false, "0"),
];

export const faqPublicIndex: Index = {
  name: "idx_faq_items_status_sort", columns: ["status", "sort_order", "answered_at", "id"],
};

export function mysqlColumn(column: Column, staged = false): string {
  const nullable = column.nullable || (staged && column.type === "LONGTEXT");
  return q(column.name) + " " + column.type + (nullable ? " NULL" : " NOT NULL") +
    (column.defaultSql === undefined ? "" : " DEFAULT " + column.defaultSql);
}

export function sqliteColumn(column: Column, alter = false): string {
  const defaultSql = alter && column.type === "LONGTEXT" ? "''" : column.defaultSql;
  return q(column.name) + " " + column.sqliteType + (column.nullable ? "" : " NOT NULL") +
    (defaultSql === undefined ? "" : " DEFAULT " + defaultSql);
}

export function mysqlIndex(index: Index): string {
  return (index.unique ? "UNIQUE KEY " : "KEY ") + q(index.name) + " (" + index.columns.map(q).join(", ") + ")";
}

export function sqliteIndex(table: string, index: Index): string {
  return "CREATE " + (index.unique ? "UNIQUE " : "") + "INDEX IF NOT EXISTS " + q(index.name) +
    " ON " + q(table) + "(" + index.columns.map(q).join(", ") + ")";
}

export function withFaqV2Columns(table: SchemaTable, staged = false): SchemaTable {
  if (table.name !== "faq_items") return table;
  return {
    ...table,
    columns: [...table.columns, ...faqV2Columns.map(column => staged && column.type === "LONGTEXT"
      ? { ...column, nullable: true } : column)],
    createSql: table.createSql
      .replace(/,\n  PRIMARY KEY/, ",\n  " + faqV2Columns.map(col => mysqlColumn(col, staged)).join(",\n  ") + ",\n  PRIMARY KEY")
      .replace(/\n\) ENGINE/, ",\n  " + mysqlIndex(faqPublicIndex) + "\n) ENGINE"),
  };
}

const definitions = [
  {
    name: "qa_user_questions",
    columns: [
      text("id", 64), text("user_id", 64), text("request_id", 64), text("title", 200),
      text("description"), text("status", 24), text("private_reply"), text("replied_by", 64, true),
      text("public_faq_id", 64, true), time("asked_at"), time("answered_at", true), time("created_at"), time("updated_at"),
    ],
    indexes: [
      { name: "ux_qa_user_questions_req", columns: ["user_id", "request_id"], unique: true },
      { name: "idx_qa_user_questions_user_time", columns: ["user_id", "asked_at", "id"] },
      { name: "idx_qa_user_questions_status", columns: ["status", "asked_at", "id"] },
    ],
  },
  {
    name: "qa_comments",
    columns: [
      text("id", 64), text("faq_id", 64), text("root_comment_id", 64, true), text("reply_to_comment_id", 64, true),
      text("reply_to_user_id", 64, true), text("reply_to_nickname", 100, false, "''"),
      text("user_id", 64), text("author_nickname", 100), time("is_official", false, "0"),
      text("content"), text("status", 16, false, "'visible'"), text("request_id", 64), time("created_at"), time("updated_at"),
    ],
    indexes: [
      { name: "ux_qa_comments_req", columns: ["user_id", "request_id"], unique: true },
      { name: "idx_qa_comments_faq_root", columns: ["faq_id", "root_comment_id", "created_at", "id"] },
      { name: "idx_qa_comments_root", columns: ["root_comment_id", "created_at", "id"] },
    ],
  },
];

export const qaTables: SchemaTable[] = definitions.map(({ name, columns, indexes }) => ({
  name, columns, primaryKey: ["id"], foreignSql: [],
  createSql: "CREATE TABLE " + q(name) + " (\n  " +
    [...columns.map(col => mysqlColumn(col)), "PRIMARY KEY (" + q("id") + ")", ...indexes.map(mysqlIndex)].join(",\n  ") +
    "\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
}));

export const qaSqliteStatements = definitions.flatMap(({ name, columns, indexes }) => [
  "CREATE TABLE IF NOT EXISTS " + q(name) + " (" + [...columns.map(col => sqliteColumn(col)), "PRIMARY KEY (id)"].join(", ") + ")",
  ...indexes.map(index => sqliteIndex(name, index)),
]);
