import { authGuardTables, authGuardIndexes } from "./mysql/authGuard";
export const AUTH_GUARD_SQL = authGuardTables.map(t => "CREATE TABLE IF NOT EXISTS " + t.name + " (\n" +
  [...t.columns.map(c => c.name + " " + c.sqliteType + (c.nullable ? "" : " NOT NULL")), "PRIMARY KEY (" + t.primaryKey.join(",") + ")"].join(",\n") + "\n);\n" +
  authGuardIndexes[t.name].map(i => "CREATE " + (i.unique ? "UNIQUE " : "") + "INDEX IF NOT EXISTS " + i.name + " ON " + t.name + "(" + i.columns.join(",") + ");").join("\n")).join("\n");
