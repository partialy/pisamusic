import type { SchemaTable } from "./types";
export const userBenefitGrantTables: readonly SchemaTable[] = [
  {
    "name": "user_benefit_grant_batches",
    "columns": [
      {
        "name": "id",
        "type": "VARCHAR(64)",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "request_id",
        "type": "VARCHAR(64)",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "request_hash",
        "type": "VARCHAR(64)",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "benefits_json",
        "type": "LONGTEXT",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "remark",
        "type": "VARCHAR(255)",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "operator",
        "type": "VARCHAR(191)",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "status",
        "type": "VARCHAR(24)",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "total_count",
        "type": "INT",
        "nullable": false,
        "sqliteType": "INTEGER"
      },
      {
        "name": "success_count",
        "type": "INT",
        "nullable": false,
        "sqliteType": "INTEGER"
      },
      {
        "name": "failed_count",
        "type": "INT",
        "nullable": false,
        "sqliteType": "INTEGER"
      },
      {
        "name": "retry_count",
        "type": "INT",
        "nullable": false,
        "sqliteType": "INTEGER"
      },
      {
        "name": "lease_owner",
        "type": "VARCHAR(64)",
        "nullable": true,
        "sqliteType": "TEXT"
      },
      {
        "name": "lease_until",
        "type": "BIGINT",
        "nullable": true,
        "sqliteType": "INTEGER"
      },
      {
        "name": "revision",
        "type": "BIGINT",
        "nullable": false,
        "sqliteType": "INTEGER"
      },
      {
        "name": "created_at",
        "type": "BIGINT",
        "nullable": false,
        "sqliteType": "INTEGER"
      },
      {
        "name": "started_at",
        "type": "BIGINT",
        "nullable": true,
        "sqliteType": "INTEGER"
      },
      {
        "name": "completed_at",
        "type": "BIGINT",
        "nullable": true,
        "sqliteType": "INTEGER"
      },
      {
        "name": "updated_at",
        "type": "BIGINT",
        "nullable": false,
        "sqliteType": "INTEGER"
      }
    ],
    "primaryKey": [
      "id"
    ],
    "createSql": "CREATE TABLE `user_benefit_grant_batches` (`id` VARCHAR(64) NOT NULL, `request_id` VARCHAR(64) NOT NULL, `request_hash` VARCHAR(64) NOT NULL, `benefits_json` LONGTEXT NOT NULL, `remark` VARCHAR(255) NOT NULL, `operator` VARCHAR(191) NOT NULL, `status` VARCHAR(24) NOT NULL, `total_count` INT NOT NULL, `success_count` INT NOT NULL, `failed_count` INT NOT NULL, `retry_count` INT NOT NULL, `lease_owner` VARCHAR(64) NULL, `lease_until` BIGINT NULL, `revision` BIGINT NOT NULL, `created_at` BIGINT NOT NULL, `started_at` BIGINT NULL, `completed_at` BIGINT NULL, `updated_at` BIGINT NOT NULL, PRIMARY KEY (`id`), UNIQUE KEY `uq_benefit_request` (`request_id`), KEY `idx_benefit_pending` (`status`,`lease_until`,`created_at`), KEY `idx_benefit_created` (`created_at`,`id`), KEY `idx_benefit_operator` (`operator`,`created_at`)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
    "foreignSql": []
  },
  {
    "name": "user_benefit_grant_records",
    "columns": [
      {
        "name": "id",
        "type": "VARCHAR(64)",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "batch_id",
        "type": "VARCHAR(64)",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "user_id",
        "type": "VARCHAR(191)",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "username_snapshot",
        "type": "VARCHAR(191)",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "nickname_snapshot",
        "type": "VARCHAR(191)",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "status",
        "type": "VARCHAR(24)",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "before_json",
        "type": "LONGTEXT",
        "nullable": true,
        "sqliteType": "TEXT"
      },
      {
        "name": "after_json",
        "type": "LONGTEXT",
        "nullable": true,
        "sqliteType": "TEXT"
      },
      {
        "name": "result_json",
        "type": "LONGTEXT",
        "nullable": true,
        "sqliteType": "TEXT"
      },
      {
        "name": "attempt_count",
        "type": "INT",
        "nullable": false,
        "sqliteType": "INTEGER"
      },
      {
        "name": "error_code",
        "type": "VARCHAR(64)",
        "nullable": true,
        "sqliteType": "TEXT"
      },
      {
        "name": "error_message",
        "type": "VARCHAR(255)",
        "nullable": true,
        "sqliteType": "TEXT"
      },
      {
        "name": "attempt_history_json",
        "type": "LONGTEXT",
        "nullable": false,
        "sqliteType": "TEXT"
      },
      {
        "name": "created_at",
        "type": "BIGINT",
        "nullable": false,
        "sqliteType": "INTEGER"
      },
      {
        "name": "completed_at",
        "type": "BIGINT",
        "nullable": true,
        "sqliteType": "INTEGER"
      },
      {
        "name": "updated_at",
        "type": "BIGINT",
        "nullable": false,
        "sqliteType": "INTEGER"
      }
    ],
    "primaryKey": [
      "id"
    ],
    "createSql": "CREATE TABLE `user_benefit_grant_records` (`id` VARCHAR(64) NOT NULL, `batch_id` VARCHAR(64) NOT NULL, `user_id` VARCHAR(191) NOT NULL, `username_snapshot` VARCHAR(191) NOT NULL, `nickname_snapshot` VARCHAR(191) NOT NULL, `status` VARCHAR(24) NOT NULL, `before_json` LONGTEXT NULL, `after_json` LONGTEXT NULL, `result_json` LONGTEXT NULL, `attempt_count` INT NOT NULL, `error_code` VARCHAR(64) NULL, `error_message` VARCHAR(255) NULL, `attempt_history_json` LONGTEXT NOT NULL, `created_at` BIGINT NOT NULL, `completed_at` BIGINT NULL, `updated_at` BIGINT NOT NULL, PRIMARY KEY (`id`), UNIQUE KEY `uq_benefit_user` (`batch_id`,`user_id`), KEY `idx_benefit_record_status` (`batch_id`,`status`,`id`), KEY `idx_benefit_record_user` (`user_id`,`created_at`,`id`)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
    "foreignSql": []
  }
];
export const USER_BENEFIT_GRANT_SQL = "CREATE TABLE IF NOT EXISTS user_benefit_grant_batches (id TEXT NOT NULL PRIMARY KEY, request_id TEXT NOT NULL, request_hash TEXT NOT NULL, benefits_json TEXT NOT NULL, remark TEXT NOT NULL, operator TEXT NOT NULL, status TEXT NOT NULL, total_count INTEGER NOT NULL, success_count INTEGER NOT NULL, failed_count INTEGER NOT NULL, retry_count INTEGER NOT NULL, lease_owner TEXT, lease_until INTEGER, revision INTEGER NOT NULL, created_at INTEGER NOT NULL, started_at INTEGER, completed_at INTEGER, updated_at INTEGER NOT NULL);\nCREATE UNIQUE INDEX IF NOT EXISTS uq_benefit_request ON user_benefit_grant_batches (request_id);\nCREATE INDEX IF NOT EXISTS idx_benefit_pending ON user_benefit_grant_batches (status,lease_until,created_at);\nCREATE INDEX IF NOT EXISTS idx_benefit_created ON user_benefit_grant_batches (created_at,id);\nCREATE INDEX IF NOT EXISTS idx_benefit_operator ON user_benefit_grant_batches (operator,created_at);\nCREATE TABLE IF NOT EXISTS user_benefit_grant_records (id TEXT NOT NULL PRIMARY KEY, batch_id TEXT NOT NULL, user_id TEXT NOT NULL, username_snapshot TEXT NOT NULL, nickname_snapshot TEXT NOT NULL, status TEXT NOT NULL, before_json TEXT, after_json TEXT, result_json TEXT, attempt_count INTEGER NOT NULL, error_code TEXT, error_message TEXT, attempt_history_json TEXT NOT NULL, created_at INTEGER NOT NULL, completed_at INTEGER, updated_at INTEGER NOT NULL);\nCREATE UNIQUE INDEX IF NOT EXISTS uq_benefit_user ON user_benefit_grant_records (batch_id,user_id);\nCREATE INDEX IF NOT EXISTS idx_benefit_record_status ON user_benefit_grant_records (batch_id,status,id);\nCREATE INDEX IF NOT EXISTS idx_benefit_record_user ON user_benefit_grant_records (user_id,created_at,id);";
