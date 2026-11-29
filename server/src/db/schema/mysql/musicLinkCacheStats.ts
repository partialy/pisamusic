import type { SchemaTable } from "../types";

export const musicLinkCacheStatsTable: SchemaTable = {
  name: "music_link_cache_stats",
  columns: [
    { name: "cache_key", type: "VARCHAR(64)", nullable: false, sqliteType: "TEXT" },
    { name: "source", type: "VARCHAR(32)", nullable: false, sqliteType: "TEXT" },
    { name: "song_id", type: "VARCHAR(191)", nullable: false, sqliteType: "TEXT" },
    { name: "variant", type: "VARCHAR(16)", nullable: false, sqliteType: "TEXT" },
    { name: "quality", type: "VARCHAR(64)", nullable: false, sqliteType: "TEXT" },
    { name: "requests", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
    { name: "hits", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
  ],
  primaryKey: ["cache_key"],
  foreignSql: [],
  createSql: `CREATE TABLE \`music_link_cache_stats\` (
  \`cache_key\` VARCHAR(64) NOT NULL,
  \`source\` VARCHAR(32) NOT NULL,
  \`song_id\` VARCHAR(191) NOT NULL,
  \`variant\` VARCHAR(16) NOT NULL,
  \`quality\` VARCHAR(64) NOT NULL,
  \`requests\` BIGINT NOT NULL,
  \`hits\` BIGINT NOT NULL,
  PRIMARY KEY (\`cache_key\`),
  KEY \`idx_music_link_cache_stats_hits\` (\`hits\`, \`cache_key\`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`,
};
