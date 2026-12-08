import type { SchemaTable } from "./types";

// 历史流水不重排、不伪造操作者；新增流水在同事务追加元数据。
export const extraQuotaLedgerMetaTable: SchemaTable = {
  name: "song_download_extra_log_meta",
  columns: [
    { name: "log_id", type: "VARCHAR(191)", nullable: false, sqliteType: "TEXT" },
    { name: "subject_type", type: "VARCHAR(16)", nullable: false, sqliteType: "TEXT" },
    { name: "subject_key", type: "VARCHAR(191)", nullable: false, sqliteType: "TEXT" },
    { name: "sequence_no", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
    { name: "operation_key", type: "VARCHAR(64)", nullable: false, sqliteType: "TEXT" },
    { name: "actor", type: "VARCHAR(191)", nullable: false, sqliteType: "TEXT" },
    { name: "batch_id", type: "VARCHAR(191)", nullable: false, sqliteType: "TEXT" },
    { name: "balance_before", type: "BIGINT", nullable: false, sqliteType: "INTEGER" },
  ],
  primaryKey: ["log_id"],
  createSql: "CREATE TABLE `song_download_extra_log_meta` (" +
    "`log_id` VARCHAR(191) NOT NULL,`subject_type` VARCHAR(16) NOT NULL,`subject_key` VARCHAR(191) NOT NULL," +
    "`sequence_no` BIGINT NOT NULL,`operation_key` VARCHAR(64) NOT NULL,`actor` VARCHAR(191) NOT NULL,`batch_id` VARCHAR(191) NOT NULL,`balance_before` BIGINT NOT NULL," +
    "PRIMARY KEY (`log_id`), UNIQUE KEY `uq_extra_log_seq` (`subject_type`,`subject_key`,`sequence_no`), UNIQUE KEY `uq_extra_log_op` (`operation_key`)" +
    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
  foreignSql: [],
};
export const EXTRA_QUOTA_LEDGER_SQL = `
CREATE TABLE IF NOT EXISTS song_download_extra_log_meta (
  log_id TEXT PRIMARY KEY NOT NULL, subject_type TEXT NOT NULL, subject_key TEXT NOT NULL,
  sequence_no INTEGER NOT NULL, operation_key TEXT NOT NULL, actor TEXT NOT NULL, batch_id TEXT NOT NULL,
  balance_before INTEGER NOT NULL, UNIQUE(subject_type,subject_key,sequence_no), UNIQUE(operation_key)
);
`;
