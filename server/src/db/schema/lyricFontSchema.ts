import type { SchemaColumn, SchemaTable } from "./types";

const str = (name: string, size: number): SchemaColumn => ({
  name,
  type: "VARCHAR(" + size + ")",
  nullable: false,
  sqliteType: "TEXT",
});
const num = (name: string): SchemaColumn => ({
  name,
  type: "BIGINT",
  nullable: false,
  sqliteType: "INTEGER",
});
const quote = (name: string) => "\"" + name + "\"";
const mysqlQuote = (name: string) => String.fromCharCode(96) + name + String.fromCharCode(96);

const specs = [
  {
    name: "lyric_fonts",
    columns: [
      str("id", 64),
      str("name", 100),
      str("author", 100),
      str("license", 100),
      str("description", 300),
      str("preview_text", 200),
      str("regular_file_id", 64),
      str("regular_sha256", 64),
      num("regular_size_bytes"),
      str("regular_format", 16),
      str("bold_file_id", 64),
      str("bold_sha256", 64),
      num("bold_size_bytes"),
      str("bold_format", 16),
      num("enabled"),
      num("sort_order"),
      num("created_at"),
      num("updated_at"),
    ],
    primaryKey: ["id"],
  },
];

export const lyricFontTables: SchemaTable[] = specs.map((s) => ({
  ...s,
  foreignSql: [],
  createSql:
    "CREATE TABLE " +
    mysqlQuote(s.name) +
    " (\n" +
    [
      ...s.columns.map((c) => mysqlQuote(c.name) + " " + c.type + " NOT NULL"),
      "PRIMARY KEY (" + s.primaryKey.map(mysqlQuote).join(", ") + ")",
    ].join(",\n") +
    "\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
}));

export const LYRIC_FONT_SQL = specs
  .map(
    (s) =>
      "CREATE TABLE IF NOT EXISTS " +
      quote(s.name) +
      " (\n" +
      [
        ...s.columns.map((c) => quote(c.name) + " " + c.sqliteType + " NOT NULL"),
        "PRIMARY KEY (" + s.primaryKey.map(quote).join(", ") + ")",
      ].join(",\n") +
      "\n);"
  )
  .join("\n");
