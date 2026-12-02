import { CLOUD_DELETION_TABLE, STORAGE_UPLOAD_TABLE } from "../storageUploadSchema";
import type { SchemaTable } from "../types";

const columns = [
  { name: "id", type: "VARCHAR(36)", nullable: false, sqliteType: "TEXT" },
  { name: "owner", type: "VARCHAR(191)", nullable: false, sqliteType: "TEXT" },
  { name: "context_key", type: "LONGTEXT", nullable: false, sqliteType: "TEXT" },
  { name: "provider", type: "VARCHAR(32)", nullable: false, sqliteType: "TEXT" },
  { name: "bucket", type: "VARCHAR(128)", nullable: false, sqliteType: "TEXT" },
  { name: "object_key", type: "VARCHAR(512)", nullable: false, sqliteType: "TEXT" },
  { name: "mime_type", type: "VARCHAR(191)", nullable: false, sqliteType: "TEXT" },
  { name: "file_size", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
  { name: "upload_id", type: "LONGTEXT", nullable: true, sqliteType: "TEXT" },
  { name: "part_size", type: "BIGINT", nullable: false, sqliteType: "INTEGER", default: "0" },
  { name: "state", type: "VARCHAR(32)", nullable: false, sqliteType: "TEXT" },
  { name: "expires_at", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
  { name: "ticket_expires_at", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
  { name: "lease_until", type: "BIGINT", nullable: false, sqliteType: "INTEGER", default: "0" },
  { name: "hash", type: "VARCHAR(128)", nullable: true, sqliteType: "TEXT" },
  { name: "object_mime", type: "VARCHAR(191)", nullable: true, sqliteType: "TEXT" },
];

export const cloudDeletionTable: SchemaTable = {
  name: CLOUD_DELETION_TABLE, primaryKey: ["uuid"], foreignSql: [],
  columns: [
    { name: "uuid", type: "VARCHAR(191)", nullable: false, sqliteType: "TEXT" },
    { name: "created_at", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
    { name: "lease_until", type: "BIGINT", nullable: false, sqliteType: "INTEGER", default: "0" },
  ],
  createSql: "CREATE TABLE \x60cloud_music_deletions\x60 (\n  \x60uuid\x60 VARCHAR(191) NOT NULL,\n  \x60created_at\x60 BIGINT NOT NULL,\n" +
    "  \x60lease_until\x60 BIGINT NOT NULL DEFAULT 0,\n  PRIMARY KEY (\x60uuid\x60)\n" +
    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
};

export const storageUploadsTable: SchemaTable = {
  name: STORAGE_UPLOAD_TABLE, columns, primaryKey: ["id"], foreignSql: [],
  createSql: "CREATE TABLE \x60" + STORAGE_UPLOAD_TABLE + "\x60 (\n" +
    columns.map(column => "  \x60" + column.name + "\x60 " + column.type + (column.nullable ? " NULL" : " NOT NULL") +
      ("default" in column ? " DEFAULT " + column.default : "")).join(",\n") +
    ",\n  PRIMARY KEY (\x60id\x60),\n  UNIQUE KEY \x60ux_storage_upload_location\x60 (\x60provider\x60,\x60bucket\x60,\x60object_key\x60),\n" +
    "  KEY \x60idx_storage_upload_expiry\x60 (\x60expires_at\x60,\x60lease_until\x60)\n" +
    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
};
