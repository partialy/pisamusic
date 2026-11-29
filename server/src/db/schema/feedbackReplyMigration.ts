import { DatabaseError, type DbClient } from "../core/types";
import { MYSQL_TABLES } from "./mysql/tables";

const VERSION = 16;
const TASK_ID = "upgrade-v16-feedback-reply";

type FeedbackReplyColumn = {
  name: string;
  mysqlType: string;
  nullable: boolean;
  default: string | null;
  mysqlSql: string;
};

const FEEDBACK_REPLY_COLUMNS: FeedbackReplyColumn[] = [
  {
    name: "reply_content",
    mysqlType: "longtext",
    nullable: true,
    default: null,
    mysqlSql: "ALTER TABLE `feedback` ADD COLUMN `reply_content` LONGTEXT NULL",
  },
  {
    name: "reply_images",
    mysqlType: "longtext",
    nullable: true,
    default: null,
    mysqlSql: "ALTER TABLE `feedback` ADD COLUMN `reply_images` LONGTEXT NULL",
  },
  {
    name: "replied_at",
    mysqlType: "varchar(191)",
    nullable: true,
    default: null,
    mysqlSql: "ALTER TABLE `feedback` ADD COLUMN `replied_at` VARCHAR(191) NULL",
  },
  {
    name: "reply_read",
    mysqlType: "int",
    nullable: false,
    default: "0",
    mysqlSql: "ALTER TABLE `feedback` ADD COLUMN `reply_read` INT NOT NULL DEFAULT 0",
  },
  {
    name: "remark",
    mysqlType: "longtext",
    nullable: true,
    default: null,
    mysqlSql: "ALTER TABLE `feedback` ADD COLUMN `remark` LONGTEXT NULL",
  },
];

const FEEDBACK_REPLY_INDEXES = [
  {
    name: "idx_feedback_status_read",
    mysqlSql: "ALTER TABLE `feedback` ADD KEY `idx_feedback_status_read` (`status`, `reply_read`, `created_at`)",
  },
] as const;

/** MySQL 5.7 会返回 int(11) 这类带显示宽度的整型，比较前统一去掉 */
function normalizeColumnType(type: string): string {
  return type
    .toLowerCase()
    .replace(/\b(bigint|int|integer|tinyint|smallint|mediumint)\(\d+\)/g, "$1")
    .replace(/\binteger\b/g, "int")
    .trim();
}

/**
 * MySQL v15 -> v16：为 feedback 补充一次性回复与提交备注字段，并新增未读查询索引。
 * 只加列加索引，不改历史状态值与数据。
 */
export async function upgradeMysqlFeedbackReply(
  client: DbClient,
  fingerprint: string,
  validateTable: (client: DbClient, name: string, ddl: string) => Promise<void>,
): Promise<void> {
  const previous = await client.queryOne<{ status: string }>(
    "SELECT status FROM schema_migrations WHERE version=15",
  );
  if (previous?.status !== "applied") {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "反馈回复升级要求已完成 v15 Schema");
  }
  const ledger = await client.queryOne<{
    status: string;
    task_id: string;
    fingerprint: string;
    created_objects_json: string;
  }>("SELECT status,task_id,fingerprint,created_objects_json FROM schema_migrations WHERE version=?", [VERSION]);
  if (
    ledger &&
    (ledger.task_id !== TASK_ID ||
      ledger.fingerprint !== fingerprint ||
      !["failed", "applying"].includes(ledger.status))
  ) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", `v${VERSION} 账本不属于可续迁的反馈回复任务`);
  }
  const steps: string[] = ledger ? JSON.parse(ledger.created_objects_json) : [];
  const allowed = [
    ...FEEDBACK_REPLY_COLUMNS.map((column) => `feedback.${column.name}`),
    ...FEEDBACK_REPLY_INDEXES.map((index) => `feedback.${index.name}`),
  ];
  if (!Array.isArray(steps) || steps.some((step) => !allowed.includes(step))) {
    throw new DatabaseError("DB_SCHEMA_CONFLICT", `v${VERSION} 账本对象无效`);
  }
  if (!ledger) {
    await client.execute(
      "INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)",
      [VERSION, fingerprint, "applying", TASK_ID, "[]", Date.now()],
    );
  } else {
    await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [VERSION]);
  }
  const record = async (step: string) => {
    if (steps.includes(step)) return;
    steps.push(step);
    await client.execute("UPDATE schema_migrations SET created_objects_json=? WHERE version=?", [
      JSON.stringify(steps),
      VERSION,
    ]);
  };

  try {
    for (const column of FEEDBACK_REPLY_COLUMNS) {
      await record(`feedback.${column.name}`);
      const existing = await client.queryOne<{ type: string; nullable: string; defaultValue: string | null }>(
        `SELECT COLUMN_TYPE AS type, IS_NULLABLE AS nullable, COLUMN_DEFAULT AS defaultValue
         FROM INFORMATION_SCHEMA.COLUMNS
         WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='feedback' AND COLUMN_NAME=?`,
        [column.name],
      );
      if (!existing) {
        await client.execute(column.mysqlSql);
        continue;
      }
      const defaultMatches = column.default === null
        ? existing.defaultValue === null
        : String(existing.defaultValue) === column.default;
      if (
        normalizeColumnType(existing.type) !== column.mysqlType ||
        (existing.nullable === "YES") !== column.nullable ||
        !defaultMatches
      ) {
        throw new DatabaseError("DB_SCHEMA_CONFLICT", `feedback.${column.name} 与 v${VERSION} 定义冲突`);
      }
    }
    for (const index of FEEDBACK_REPLY_INDEXES) {
      await record(`feedback.${index.name}`);
      const existing = await client.queryOne(
        "SELECT INDEX_NAME FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='feedback' AND INDEX_NAME=?",
        [index.name],
      );
      if (!existing) await client.execute(index.mysqlSql);
    }
    await validateTable(client, "feedback", MYSQL_TABLES.find((table) => table.name === "feedback")!.createSql);
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?", [
      Date.now(),
      VERSION,
    ]);
  } catch (error) {
    await client
      .execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [VERSION])
      .catch(() => undefined);
    throw error;
  }
}
