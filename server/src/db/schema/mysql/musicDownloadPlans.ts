import type { SchemaTable } from "../types";

export const musicDownloadPlansTable: SchemaTable = {
  name: "music_download_plans",
  columns: [
    { name: "plan_key", type: "VARCHAR(64)", nullable: false, sqliteType: "TEXT" },
    { name: "manifest_json", type: "LONGTEXT", nullable: false, sqliteType: "TEXT" },
    { name: "issued_json", type: "LONGTEXT", nullable: false, sqliteType: "TEXT" },
    { name: "created_at", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
  ],
  primaryKey: ["plan_key"],
  createSql: `CREATE TABLE \`music_download_plans\` (
  \`plan_key\` VARCHAR(64) NOT NULL,
  \`manifest_json\` LONGTEXT NOT NULL,
  \`issued_json\` LONGTEXT NOT NULL,
  \`created_at\` BIGINT NOT NULL,
  PRIMARY KEY (\`plan_key\`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`,
  foreignSql: [],
};
