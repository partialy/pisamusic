import type { SchemaTable } from "../types";

export const musicLinkCacheTable: SchemaTable = {
  name: "music_link_cache",
  columns: [
    { name: "cache_key", type: "VARCHAR(64)", nullable: false, sqliteType: "TEXT" },
    { name: "response_json", type: "LONGTEXT", nullable: false, sqliteType: "TEXT" },
    { name: "fetched_at", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
    { name: "accessed_at", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
  ],
  primaryKey: ["cache_key"],
  createSql: `CREATE TABLE \`music_link_cache\` (
  \`cache_key\` VARCHAR(64) NOT NULL,
  \`response_json\` LONGTEXT NOT NULL,
  \`fetched_at\` BIGINT NOT NULL,
  \`accessed_at\` BIGINT NOT NULL,
  PRIMARY KEY (\`cache_key\`),
  KEY \`idx_music_link_cache_accessed\` (\`accessed_at\`, \`cache_key\`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`,
  foreignSql: [],
};
