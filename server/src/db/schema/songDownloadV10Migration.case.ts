import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { test } from "node:test";
import { CREATE_SQL } from "../appDb";
import { SqliteClient } from "../core/sqliteClient";
import { DatabaseError, type DbClient } from "../core/types";
import { songDownloadTables } from "./mysql/songDownloads";
import { MYSQL_TABLES } from "./mysql/tables";
import { upgradeMysqlQuotaVipV10, upgradeSqliteQuotaVipV10 } from "./songDownloadV10Migration";

interface MockLedger {
  status: string;
  task_id: string;
  fingerprint: string;
  created_objects_json: string;
}

interface MockSchemaOptions {
  initialV10Ledger?: MockLedger | null;
  v6Ledger?: { status: string; created_objects_json: string } | null;
  preExistingTables?: string[];
  preAddedColumns?: Record<string, string[]>;
}

function createMockMysqlSchemaClient(options: MockSchemaOptions = {}) {
  const existingTables = new Set<string>([
    "users",
    "song_download_quota_states",
    "song_download_batches",
    "song_download_records",
    ...(options.preExistingTables ?? []),
  ]);
  const tableColumns = new Map<string, Map<string, string | null>>();
  const foreignKeys = new Map<
    string,
    Array<{ name: string; col: string; refTable: string; refCol: string; deleteRule: string; updateRule: string }>
  >();

  const registerTableCols = (tableName: string, skipColumns: Set<string>) => {
    const def = MYSQL_TABLES.find((t) => t.name === tableName)!;
    const cols = new Map<string, string | null>();
    for (const col of def.columns) {
      if (skipColumns.has(col.name)) continue;
      cols.set(col.name, col.default !== undefined ? col.default.replace(/^'|'$/g, "") : null);
    }
    tableColumns.set(tableName, cols);
    for (const fkSql of def.foreignSql) {
      const fkName = /CONSTRAINT `([^`]+)`/.exec(fkSql)![1]!;
      const match = /FOREIGN KEY \(`([^`]+)`\) REFERENCES `([^`]+)` \(`([^`]+)`\)/.exec(fkSql)!;
      if (tableName === "song_download_records") {
        foreignKeys.set(tableName, [
          { name: fkName, col: match[1]!, refTable: match[2]!, refCol: match[3]!, deleteRule: "NO ACTION", updateRule: "NO ACTION" },
        ]);
      }
    }
  };

  registerTableCols("users", new Set(["vip_level"]));
  registerTableCols("song_download_quota_states", new Set(["extra_balance"]));
  registerTableCols("song_download_batches", new Set(["regular_charged_count", "extra_charged_count"]));
  registerTableCols("song_download_records", new Set());

  for (const [tableName, cols] of Object.entries(options.preAddedColumns ?? {})) {
    const def = MYSQL_TABLES.find((t) => t.name === tableName)!;
    const target = tableColumns.get(tableName) ?? new Map<string, string | null>();
    for (const colName of cols) {
      const colDef = def.columns.find((c) => c.name === colName)!;
      target.set(colName, colDef.default !== undefined ? colDef.default.replace(/^'|'$/g, "") : null);
    }
    tableColumns.set(tableName, target);
  }
  for (const name of options.preExistingTables ?? []) {
    if (!tableColumns.has(name)) registerTableCols(name, new Set());
  }

  let v10Ledger: MockLedger | null = options.initialV10Ledger
    ? { ...options.initialV10Ledger }
    : null;
  const executedSql: string[] = [];
  const seededTiers: number[] = [];

  const db = {
    dialect: "mysql",
    queryOne: async (sql: string, params: unknown[] = []) => {
      if (sql.includes("FROM schema_migrations WHERE version=9")) {
        return { status: "applied" };
      }
      if (sql.includes("FROM schema_migrations WHERE version=6")) {
        return options.v6Ledger ?? null;
      }
      if (sql.includes("FROM schema_migrations WHERE version=10")) {
        return v10Ledger;
      }
      if (sql.includes("FROM INFORMATION_SCHEMA.TABLES")) {
        const tableName = String(params[0]);
        return existingTables.has(tableName) ? { TABLE_NAME: tableName } : null;
      }
      if (sql.includes("FROM INFORMATION_SCHEMA.COLUMNS") && sql.includes("AND COLUMN_NAME=?")) {
        const [tableName, colName] = params.map(String);
        return tableColumns.get(tableName!)?.has(colName!) ? { name: colName } : null;
      }
      throw new Error(`Unexpected queryOne SQL: ${sql}`);
    },
    query: async (sql: string, params: unknown[] = []) => {
      if (sql.includes("FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE")) {
        return foreignKeys.get(String(params[0])) ?? [];
      }
      if (sql.includes("SELECT COLUMN_NAME AS name,COLUMN_DEFAULT AS value FROM INFORMATION_SCHEMA.COLUMNS")) {
        const cols = tableColumns.get(String(params[0])) ?? new Map<string, string | null>();
        return [...cols.entries()].map(([name, value]) => ({ name, value }));
      }
      throw new Error(`Unexpected query SQL: ${sql}`);
    },
    execute: async (sql: string, params: unknown[] = []) => {
      executedSql.push(sql);
      if (sql.startsWith("INSERT INTO schema_migrations")) {
        v10Ledger = {
          fingerprint: String(params[0]),
          status: String(params[1]),
          task_id: String(params[2]),
          created_objects_json: String(params[3]),
        };
        return { affectedRows: 1 };
      }
      if (sql.includes("UPDATE schema_migrations SET created_objects_json=?")) {
        v10Ledger!.created_objects_json = String(params[0]);
        return { affectedRows: 1 };
      }
      if (sql.includes("UPDATE schema_migrations SET status='applying'")) {
        v10Ledger!.status = "applying";
        return { affectedRows: 1 };
      }
      if (sql.includes("UPDATE schema_migrations SET status='applied'")) {
        v10Ledger!.status = "applied";
        return { affectedRows: 1 };
      }
      if (sql.includes("UPDATE schema_migrations SET status='failed'")) {
        v10Ledger!.status = "failed";
        return { affectedRows: 1 };
      }
      const createMatch = /^CREATE TABLE `([^`]+)`/.exec(sql);
      if (createMatch) {
        const tableName = createMatch[1]!;
        existingTables.add(tableName);
        registerTableCols(tableName, new Set());
        return { affectedRows: 0 };
      }
      const alterColMatch = /^ALTER TABLE `([^`]+)` ADD COLUMN `([^`]+)`/.exec(sql);
      if (alterColMatch) {
        const [, tableName, colName] = alterColMatch;
        if (!existingTables.has(tableName!)) {
          throw new Error(`Table 'pmdb.${tableName}' doesn't exist`);
        }
        const def = MYSQL_TABLES.find((t) => t.name === tableName)!;
        const colDef = def.columns.find((c) => c.name === colName)!;
        tableColumns
          .get(tableName!)!
          .set(colName!, colDef.default !== undefined ? colDef.default.replace(/^'|'$/g, "") : null);
        return { affectedRows: 0 };
      }
      const fkMatch = /^ALTER TABLE `([^`]+)` ADD CONSTRAINT `([^`]+)` FOREIGN KEY \(`([^`]+)`\) REFERENCES `([^`]+)` \(`([^`]+)`\)/.exec(
        sql,
      );
      if (fkMatch) {
        const [, tableName, fkName, col, refTable, refCol] = fkMatch;
        const list = foreignKeys.get(tableName!) ?? [];
        list.push({
          name: fkName!,
          col: col!,
          refTable: refTable!,
          refCol: refCol!,
          deleteRule: "NO ACTION",
          updateRule: "NO ACTION",
        });
        foreignKeys.set(tableName!, list);
        return { affectedRows: 0 };
      }
      if (sql.startsWith("INSERT IGNORE INTO song_download_vip_tiers")) {
        seededTiers.push(1);
        return { affectedRows: 1 };
      }
      throw new Error(`Unexpected execute SQL: ${sql}`);
    },
  } as unknown as DbClient;

  return {
    db,
    getLedger: () => v10Ledger,
    executedSql,
    existingTables,
    tableColumns,
    seededTiers,
  };
}

test("MySQL v9 升级 v10 时先创建新表再补充字段，不对缺失新表执行 ALTER TABLE", async () => {
  const ctx = createMockMysqlSchemaClient();
  const validatedTables: string[] = [];
  const validate = async (_client: DbClient, name: string) => {
    validatedTables.push(name);
  };

  await upgradeMysqlQuotaVipV10(ctx.db, "fp-v10", validate);

  assert.equal(ctx.getLedger()?.status, "applied");
  for (const name of ["song_download_vip_tiers", "song_download_extra_logs", "redemption_codes", "redemption_logs"]) {
    assert.equal(ctx.existingTables.has(name), true);
  }
  assert.equal(ctx.tableColumns.get("users")?.has("vip_level"), true);
  assert.equal(ctx.tableColumns.get("song_download_quota_states")?.has("extra_balance"), true);
  assert.equal(ctx.tableColumns.get("song_download_batches")?.has("regular_charged_count"), true);
  assert.equal(ctx.tableColumns.get("song_download_batches")?.has("extra_charged_count"), true);
  assert.equal(ctx.tableColumns.get("redemption_codes")?.has("batch_name"), true);
  assert.equal(
    ctx.executedSql.some((sql) => sql.startsWith("ALTER TABLE `redemption_codes` ADD COLUMN")),
    false,
  );
  assert.deepEqual(ctx.seededTiers, [1]);
  assert.ok(validatedTables.includes("redemption_codes"));
  assert.ok(validatedTables.includes("users"));
});

test("MySQL 从 redemption_codes 报错留下的 failed v10 账本断点续迁成功", async () => {
  const ctx = createMockMysqlSchemaClient({
    initialV10Ledger: {
      status: "failed",
      task_id: "upgrade-v10-quota-vip-redeem",
      fingerprint: "fp-v10",
      created_objects_json: JSON.stringify([
        "users.vip_level",
        "song_download_quota_states.extra_balance",
        "song_download_batches.regular_charged_count",
        "song_download_batches.extra_charged_count",
        "redemption_codes.batch_name",
      ]),
    },
    preAddedColumns: {
      users: ["vip_level"],
      song_download_quota_states: ["extra_balance"],
      song_download_batches: ["regular_charged_count", "extra_charged_count"],
    },
  });

  await upgradeMysqlQuotaVipV10(ctx.db, "fp-v10", async () => undefined);

  assert.equal(ctx.getLedger()?.status, "applied");
  for (const name of ["song_download_vip_tiers", "song_download_extra_logs", "redemption_codes", "redemption_logs"]) {
    assert.equal(ctx.existingTables.has(name), true);
  }
  assert.equal(
    ctx.executedSql.some((sql) => /^ALTER TABLE `[^`]+` ADD COLUMN/.test(sql)),
    false,
  );
});

test("MySQL 若存在未记账且非 v6 合法创建的冲突表仍拒绝认领", async () => {
  const ctx = createMockMysqlSchemaClient({
    preExistingTables: ["redemption_codes"],
  });

  await assert.rejects(
    upgradeMysqlQuotaVipV10(ctx.db, "fp-v10", async () => undefined),
    (err: unknown) => err instanceof DatabaseError && err.code === "DB_SCHEMA_CONFLICT",
  );
  assert.equal(ctx.getLedger()?.status, "failed");
});

test("MySQL 可合法认领由已应用 v6 升级提前建出的配额与兑换码表", async () => {
  const newTableNames = songDownloadTables
    .filter((t) =>
      ["song_download_vip_tiers", "song_download_extra_logs", "redemption_codes", "redemption_logs"].includes(t.name),
    )
    .map((t) => t.name);
  const ctx = createMockMysqlSchemaClient({
    preExistingTables: newTableNames,
    v6Ledger: {
      status: "applied",
      created_objects_json: JSON.stringify(songDownloadTables.map((t) => t.name)),
    },
  });

  await upgradeMysqlQuotaVipV10(ctx.db, "fp-v10", async () => undefined);
  assert.equal(ctx.getLedger()?.status, "applied");
});

test("SQLite v10 字段升级在缺失新表或旧表缺列时均幂等通过", async () => {
  const raw = new DatabaseSync(":memory:");
  try {
    const legacySql = CREATE_SQL.replace(/    vip_level\s+INTEGER\s+NOT NULL\s+DEFAULT\s+1,\n/g, "")
      .replace(/    extra_balance\s+INTEGER\s+NOT NULL\s+DEFAULT\s+0,\n/g, "")
      .replace(/    regular_charged_count\s+INTEGER\s+NOT NULL\s+DEFAULT\s+0,\n/g, "")
      .replace(/    extra_charged_count\s+INTEGER\s+NOT NULL\s+DEFAULT\s+0,\n/g, "")
      .replace(/CREATE TABLE IF NOT EXISTS redemption_codes[\s\S]+?CREATE INDEX IF NOT EXISTS idx_redemption_created[^;]+;/g, "");
    raw.exec(legacySql);

    const client = new SqliteClient(raw);
    await upgradeSqliteQuotaVipV10(client);
    await upgradeSqliteQuotaVipV10(client);

    const userCols = raw.prepare("PRAGMA table_info(users)").all() as Array<{ name: string }>;
    assert.equal(userCols.some((c) => c.name === "vip_level"), true);
    const quotaCols = raw.prepare("PRAGMA table_info(song_download_quota_states)").all() as Array<{ name: string }>;
    assert.equal(quotaCols.some((c) => c.name === "extra_balance"), true);
  } finally {
    raw.close();
  }
});
