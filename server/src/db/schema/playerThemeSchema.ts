import type { SchemaColumn, SchemaTable } from "./types";

const str = (name: string, size?: number): SchemaColumn => ({ name, type: size ? "VARCHAR(" + size + ")" : "LONGTEXT", nullable: false, sqliteType: "TEXT" });
const num = (name: string): SchemaColumn => ({ name, type: "BIGINT", nullable: false, sqliteType: "INTEGER" });
const quote = (name: string) => "\"" + name + "\"";
const mysqlQuote = (name: string) => String.fromCharCode(96) + name + String.fromCharCode(96);
const specs = [
  { name: "player_theme_categories", columns: [str("id",48),str("label",100),num("sort_order"),num("enabled"),num("created_at"),num("updated_at")], primaryKey: ["id"] },
  { name: "player_themes", columns: [str("id",48),str("category_id",48),num("sort_order"),num("published_version"),num("enabled"),num("created_at"),num("updated_at")], primaryKey: ["id"] },
  { name: "player_theme_versions", columns: [str("theme_id",48),num("version"),str("manifest_json"),str("package_file_id",64),str("thumbnail_file_id",64),str("sha256",64),num("size_bytes"),num("min_engine_version"),num("min_app_version_code"),num("created_at")], primaryKey: ["theme_id","version"] },
];
export const playerThemeTables: SchemaTable[] = specs.map(s => ({
  ...s, foreignSql: [],
  createSql: "CREATE TABLE " + mysqlQuote(s.name) + " (\n" +
    [...s.columns.map(c => mysqlQuote(c.name) + " " + c.type + " NOT NULL"), "PRIMARY KEY (" + s.primaryKey.map(mysqlQuote).join(", ") + ")"].join(",\n") +
    "\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
}));
export const PLAYER_THEME_SQL = specs.map(s => "CREATE TABLE IF NOT EXISTS " + quote(s.name) + " (\n" +
  [...s.columns.map(c => quote(c.name) + " " + c.sqliteType + " NOT NULL"), "PRIMARY KEY (" + s.primaryKey.map(quote).join(", ") + ")"].join(",\n") + "\n);").join("\n");
