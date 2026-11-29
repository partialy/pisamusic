import type { SchemaTable } from "../types";

/** 取链缓存按小时聚合统计，用于后台命中率与取链趋势图，保留 31 天。 */
export const musicLinkCacheStatsHourlyTable: SchemaTable = {
  name: "music_link_cache_stats_hourly",
  columns: [
    { name: "hour_bucket", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
    { name: "source", type: "VARCHAR(32)", nullable: false, sqliteType: "TEXT" },
    { name: "requests", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
    { name: "hits", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
  ],
  primaryKey: ["hour_bucket", "source"],
  createSql: `CREATE TABLE \`music_link_cache_stats_hourly\` (
  \`hour_bucket\` BIGINT NOT NULL,
  \`source\` VARCHAR(32) NOT NULL,
  \`requests\` BIGINT NOT NULL,
  \`hits\` BIGINT NOT NULL,
  PRIMARY KEY (\`hour_bucket\`, \`source\`),
  KEY \`idx_music_link_cache_stats_hourly_bucket\` (\`hour_bucket\`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`,
  foreignSql: [],
};
