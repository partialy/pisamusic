import { musicLinkLogsTable as t, musicLinkLogIndexes } from "./mysql/musicLinkLogs";
export const MUSIC_LINK_LOGS_SQL = "CREATE TABLE IF NOT EXISTS " + t.name + " (\n" +
  [...t.columns.map(c => c.name + " " + c.sqliteType + (c.nullable ? "" : " NOT NULL")), "PRIMARY KEY (id)"].join(",\n") + "\n);\n" +
  musicLinkLogIndexes.map(i => "CREATE INDEX IF NOT EXISTS " + i.name + " ON " + t.name + "(" + i.columns.join(",") + ");").join("\n");
