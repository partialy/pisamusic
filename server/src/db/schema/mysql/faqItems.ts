import type { SchemaColumn, SchemaTable } from "../types";
const text = (name: string, size?: number): SchemaColumn => ({ name, type: size ? "VARCHAR(" + size + ")" : "LONGTEXT", nullable: false, sqliteType: "TEXT" });
const num = (name: string): SchemaColumn => ({ name, type: "BIGINT", nullable: false, sqliteType: "INTEGER" });
const q = (name: string) => String.fromCharCode(96) + name + String.fromCharCode(96);
const columns = [text("id",64),text("title",200),text("type",16),text("answer_html"),text("blocks_json"),text("plain_text"),num("visible"),num("sort_order"),num("created_at"),num("updated_at")];
export const faqIndexes = [
  { name: "idx_faq_items_visible_sort", columns: ["visible","sort_order","updated_at","id"] },
  { name: "idx_faq_items_type", columns: ["type"] },
];
export const faqTables: SchemaTable[] = [{
  name: "faq_items", columns, primaryKey: ["id"], foreignSql: [],
  createSql: "CREATE TABLE " + q("faq_items") + " (\n" + [
    ...columns.map(c => "  " + q(c.name) + " " + c.type + " NOT NULL"),
    "  PRIMARY KEY (" + q("id") + ")",
    ...faqIndexes.map(i => "  KEY " + q(i.name) + " (" + i.columns.map(q).join(", ") + ")"),
  ].join(",\n") + "\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
}];
export const faqTableNames = faqTables.map(t => t.name);
