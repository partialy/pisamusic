import type { SchemaTable, SchemaColumn } from "./types";

const columns: SchemaColumn[] = [
  { name:"cache_key", type:"VARCHAR(64)", sqliteType:"TEXT", nullable:false },
  { name:"candidate_json", type:"LONGTEXT", sqliteType:"TEXT", nullable:false },
  { name:"expires_at", type:"BIGINT", sqliteType:"INTEGER", nullable:false },
];
export const downloadSourceMatchTable: SchemaTable = {
  name:"download_source_match_cache", columns, primaryKey:["cache_key"], foreignSql:[],
  createSql:`CREATE TABLE download_source_match_cache (\`cache_key\` VARCHAR(64) NOT NULL,\n    \`candidate_json\` LONGTEXT NOT NULL,\n    \`expires_at\` BIGINT NOT NULL,\n    PRIMARY KEY (\`cache_key\`), KEY \`idx_dsm_expiry\` (\`expires_at\`)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`,
};
export const DOWNLOAD_SOURCE_MATCH_SQL = "CREATE TABLE IF NOT EXISTS download_source_match_cache (cache_key TEXT NOT NULL PRIMARY KEY, candidate_json TEXT NOT NULL, expires_at INTEGER NOT NULL); CREATE INDEX IF NOT EXISTS idx_dsm_expiry ON download_source_match_cache(expires_at);";
