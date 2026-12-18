/** 默认验证内存 SQLite。配置独立测试连接时同时验证随机 MySQL 测试库。 */
const assert = require("node:assert/strict");
const { randomBytes } = require("node:crypto");
const { openSqliteClient } = require("../dist/db/core/sqliteClient");
const { MysqlClient } = require("../dist/db/core/mysqlClient");
const { MYSQL_TABLES } = require("../dist/db/schema/runner");
const service = require("../dist/services/syncService");
const store = require("../dist/db/syncStore");

async function seedSchema(db) {
  if (db.dialect === "sqlite") {
    const { CREATE_SQL } = require("../dist/db/appDb");
    for (const sql of CREATE_SQL.split(";")) if (sql.trim()) await db.execute(sql);
  } else {
    for (const name of ["users", "user_sync_items", "user_sync_change_log", "user_sync_applied_ops"]) {
      const table = MYSQL_TABLES.find(t => t.name === name);
      await db.execute(table.createSql);
    }
  }
  await db.execute("INSERT INTO users(id,email,username,password_hash,created_at,updated_at) VALUES(?,?,?,?,?,?)", ["sync-test", "sync@example.invalid", "sync-test", "unused", 1, 1]);
}
async function verify(db) {
  await seedSchema(db);
  const auth = { userId: "sync-test", deviceId: "device-a" };
  let id = 0;
  const change = (key, payload = { a: 1, z: { b: 2, a: 1 } }, stamp = 1000) => ({ opId: `op-${++id}`, itemType: "favorite_song", itemKey: key, action: "upsert", payload, clientUpdatedAt: String(stamp) });
  const a = change("a"), b = change("b"), b2 = change("b", { name: "latest" }, 2000);
  let result = await service.applySyncChanges(auth, [a, a, b, b2], db);
  assert.equal(result.version, 2);
  assert.equal(result.accepted, 2);
  assert.equal(result.skipped, 2);
  assert.equal(typeof result.serverTime, "number");
  assert.equal(result.appliedItems.length, 2);
  assert.ok(result.rejectedItems.some(r => r.opId === a.opId && r.reason === "duplicate_op"));
  const noop = change("a", { z: { a: 1, b: 2 }, a: 1 }, 3000);
  const noopRes = await service.applySyncChanges(auth, [noop], db);
  assert.equal(noopRes.accepted, 0);
  assert.equal(noopRes.appliedItems.find(i => i.opId === noop.opId)?.noop, true);
  assert.equal((await service.applySyncChanges(auth, [change("a", { bad: true }, 2000)], db)).accepted, 0, "no-op 推进冲突时钟");
  const fastForward = { ...change("a", { name: "causal-win" }, 500), baseVersion: 1 };
  const ffRes = await service.applySyncChanges({ ...auth, deviceId: "device-b" }, [fastForward], db);
  assert.equal(ffRes.accepted, 1, "baseVersion >= server_version 因果快进不受旧时钟阻塞");
  const conflictLose = { ...change("a", { name: "stale-lose" }, 400), baseVersion: 1 };
  const clRes = await service.applySyncChanges({ ...auth, deviceId: "device-c" }, [conflictLose], db);
  assert.equal(clRes.accepted, 0);
  assert.equal(clRes.conflicts, 1);
  assert.ok(clRes.rejectedItems.some(r => r.opId === conflictLose.opId && r.reason === "lww_lost"));
  await assert.rejects(service.applySyncChanges(auth, [{ ...change("a"), baseVersion: -1 }], db), service.SyncValidationError);
  const fresh = change("b", { name: "fresh" }, 4000);
  result = await service.applySyncChanges(auth, [fresh, b2], db);
  assert.equal(result.accepted, 1, "已应用 ID 不能抹掉新操作");
  assert.equal((await service.applySyncChanges(auth, [a, a], db)).accepted, 0);
  await service.applySyncChanges(auth, [change("c")], db);
  const first = await service.listSyncChanges(auth, { since: 0, protocol: 2, limit: 1 }, db);
  assert.equal(first.mode, "snapshot"); assert.equal(first.hasMore, true);
  const next = await service.listSyncChanges(auth, { since: 0, protocol: 2, limit: 1, cursor: first.cursor, snapshotVersion: first.snapshotVersion }, db);
  assert.notEqual(next.items[0].itemKey, first.items[0].itemKey);
  await service.applySyncChanges(auth, [change("d")], db);
  await assert.rejects(service.listSyncChanges(auth, { since: 0, protocol: 2, cursor: first.cursor, snapshotVersion: first.snapshotVersion }, db), service.SyncSnapshotExpiredError);
  await service.applySyncChanges(auth, [{ ...change("d", {}, 5000), action: "delete" }], db);
  const legacy = await service.listSyncChanges(auth, { since: 0 }, db);
  assert.equal(legacy.changes.at(-1).version, legacy.version);
  assert.equal(legacy.changes.at(-1).action, "delete");
  assert.equal((await service.listSyncChanges(auth, { since: legacy.version }, db)).changes.length, 0);
  const concurrently = await Promise.all(Array.from({ length: 10 }, (_, n) => service.applySyncChanges({ ...auth, deviceId: `device-${n}` }, [change(`concurrent-${n}`)], db)));
  assert.equal(new Set(concurrently.map(r => r.version)).size, 10, "并发版本唯一");
  const bulk = Array.from({ length: 500 }, (_, n) => change(`bulk-${n}`));
  assert.equal((await service.applySyncChanges(auth, bulk, db)).accepted, 500, "批量上限不会超出数据库表达式/绑定参数限制");
  let statements = 0;
  const transaction = db.transaction.bind(db);
  const counting = Object.create(db);
  counting.transaction = fn => transaction(tx => fn({ ...tx, execute: async (...args) => { statements++; return tx.execute(...args); } }));
  const noopBulk = bulk.map(c => ({ ...c, opId: `noop-${c.opId}`, clientUpdatedAt: "5000" }));
  assert.equal((await service.applySyncChanges(auth, noopBulk, counting)).accepted, 0);
  assert(statements <= 12, "500条no-op冲突时钟/幂等记录也按批写入");
  const beforeFailure = (await db.queryOne("SELECT sync_version FROM users WHERE id=?", [auth.userId])).sync_version;
  const failing = Object.create(db);
  failing.transaction = fn => transaction(tx => fn({ ...tx, execute: async (sql, params) => { if (sql.startsWith("INSERT INTO user_sync_change_log")) throw new Error("injected rollback"); return tx.execute(sql, params); } }));
  await assert.rejects(service.applySyncChanges(auth, [change("must-rollback")], failing), /injected rollback/);
  assert.equal((await db.queryOne("SELECT sync_version FROM users WHERE id=?", [auth.userId])).sync_version, beforeFailure);
  assert.equal(await db.queryOne("SELECT item_key FROM user_sync_items WHERE item_key='must-rollback'"), null);
  const logs = await db.query("SELECT version FROM user_sync_change_log ORDER BY version");
  assert.deepEqual(logs.map(r => Number(r.version)), Array.from({ length: logs.length }, (_, n) => n + 1));
  await db.execute("UPDATE user_sync_change_log SET server_updated_at=1");
  await db.execute("UPDATE user_sync_applied_ops SET applied_at=1");
  await db.transaction(tx => store.cleanupUserSync(tx, auth.userId, 2, 3, 2));
  const user = await db.queryOne("SELECT sync_log_floor,sync_version FROM users WHERE id=?", [auth.userId]);
  const floor = Number(user.sync_log_floor);
  assert.equal((await db.queryOne("SELECT COUNT(*) AS n FROM user_sync_change_log")).n, 3);
  assert.equal((await service.listSyncChanges(auth, { since: floor, protocol: 2 }, db)).mode, "delta");
  assert.equal((await service.listSyncChanges(auth, { since: floor - 1, protocol: 2 }, db)).mode, "snapshot");
  assert.equal((await db.queryOne("SELECT COUNT(*) AS n FROM user_sync_applied_ops")).n, 0);
  assert.equal((await db.queryOne("SELECT deleted FROM user_sync_items WHERE item_key='d'")).deleted, 1, "墓碑保留");
  const emptyAuth = { ...auth, userId: "empty" };
  await db.execute("INSERT INTO users(id,email,username,password_hash,created_at,updated_at) VALUES(?,?,?,?,?,?)", ["empty", "empty@example.invalid", "empty", "unused", 1, 1]);
  const empty = await service.listSyncChanges(emptyAuth, { since: 0, protocol: 2 }, db);
  assert.equal(empty.hasMore, false); assert.deepEqual(empty.items, []);
  assert.equal(typeof empty.serverTime, "number");
  assert.equal(empty.logFloor, 0);
  await assert.rejects(service.applySyncChanges(auth, [change("bad", {}, "invalid")], db), service.SyncValidationError);
  console.log(`PASS ${db.dialect}: 去重/同key合并/canonical no-op/LWW时钟/并发版本/快照409/旧端墓碑/清理floor边界/空快照`);
}
async function main() {
  const migration = openSqliteClient(":memory:");
  try {
    await migration.execute("CREATE TABLE users(id TEXT PRIMARY KEY,sync_version INTEGER NOT NULL DEFAULT 0)");
    await migration.execute("INSERT INTO users(id,sync_version) VALUES('legacy',77)");
    await require("../dist/db/schema/syncMigration").upgradeSqliteSync(migration);
    await require("../dist/db/schema/syncMigration").upgradeSqliteSync(migration);
    const legacy = await migration.queryOne("SELECT sync_version,sync_log_floor FROM users WHERE id='legacy'");
    assert.equal(legacy.sync_version,77); assert.equal(legacy.sync_log_floor,0);
    assert.equal(MYSQL_TABLES.find(t=>t.name==='users').columns.find(c=>c.name==='sync_log_floor').default,'0');
    console.log("PASS SQLite v3→v4迁移幂等/已有版本保留/跨库复制floor默认值");
  } finally {await migration.close();}
  const sqlite = openSqliteClient(":memory:");
  try { await verify(sqlite); } finally { await sqlite.close(); }
  if (process.argv.includes("--sqlite-only")) return;
  if (!process.env.PISA_MYSQL_TEST_URL) { console.log("SKIP MySQL: 未配置 PISA_MYSQL_TEST_URL"); return; }
  const url = new URL(process.env.PISA_MYSQL_TEST_URL);
  const mysql = require("mysql2/promise");
  const name = `pm_sync_verify_${randomBytes(8).toString("hex")}`;
  const connection = await mysql.createConnection({ host: url.hostname, port: Number(url.port || 3306), user: decodeURIComponent(url.username), password: decodeURIComponent(url.password), connectTimeout: 10000 });
  let db, created = false;
  try {
    await connection.query(`CREATE DATABASE \`${name}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_bin`);
    created = true;
    db = new MysqlClient({ type: "MYSQL", host: url.hostname, port: Number(url.port || 3306), user: decodeURIComponent(url.username), password: decodeURIComponent(url.password), database: name, connectionLimit: 12, connectTimeout: 10000 });
    await verify(db);
  } finally {
    await db?.close();
    if (created) await connection.query(`DROP DATABASE \`${name}\``);
    await connection.end();
  }
}
main().catch(error => { console.error("FAIL 同步聚焦验证", error.code || error.name, error instanceof assert.AssertionError ? error.message : "详情已省略以保护连接信息"); process.exitCode = 1; });
