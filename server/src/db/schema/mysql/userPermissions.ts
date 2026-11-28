import type { SchemaTable } from "../types";

export const userPermissionTables: readonly SchemaTable[] = [
  {
    name: "user_permissions",
    columns: [
      { name: "user_id", type: "VARCHAR(64)", nullable: false, sqliteType: "TEXT" },
      { name: "download_mode", type: "VARCHAR(16)", nullable: false, sqliteType: "TEXT", default: "'inherit'" },
      { name: "remark", type: "VARCHAR(255)", nullable: false, sqliteType: "TEXT", default: "''" },
      { name: "updated_at", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
    ],
    primaryKey: ["user_id"],
    createSql: `CREATE TABLE \`user_permissions\` (
  \`user_id\` VARCHAR(64) NOT NULL,
  \`download_mode\` VARCHAR(16) NOT NULL DEFAULT 'inherit',
  \`remark\` VARCHAR(255) NOT NULL DEFAULT '',
  \`updated_at\` BIGINT NOT NULL,
  PRIMARY KEY (\`user_id\`),
  KEY \`idx_user_permissions_download_mode\` (\`download_mode\`, \`updated_at\`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`,
    foreignSql: [],
  },
];
