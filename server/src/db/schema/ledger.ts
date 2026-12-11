import type { DbTransaction } from "../core/types";
import { DatabaseError } from "../core/types";
import { SCHEMA_VERSION, schemaFingerprint } from "./version";

export const VALIDATION_REVISION = 2;
export interface SchemaLedgerRow {
  version: number;
  fingerprint: string;
  status: string;
  started_at: number;
  completed_at: number | null;
  validation_revision?: number | null;
  verified_at?: number | null;
  verified_fingerprint?: string | null;
}

export function startupValidationMode(env = process.env): "FAST" | "FULL" {
  const mode = (env.DB_STARTUP_VALIDATION ?? "FAST").trim().toUpperCase();
  if (mode !== "FAST" && mode !== "FULL") throw new DatabaseError("DB_CONFIG", "DB_STARTUP_VALIDATION 仅允许 FAST 或 FULL");
  return mode;
}

export function migrationLockTimeoutMs(env = process.env): number {
  const value = Number(env.DB_MIGRATION_LOCK_TIMEOUT_MS ?? "30000");
  if (!Number.isSafeInteger(value) || value < 1000 || value > 120000) throw new DatabaseError("DB_CONFIG", "数据库升级锁超时须在 1000～120000 毫秒之间");
  return value;
}

export async function readLatestLedger(db: DbTransaction): Promise<SchemaLedgerRow | null> {
  try {
    return await db.queryOne<SchemaLedgerRow>("SELECT * FROM schema_migrations ORDER BY version DESC LIMIT 1");
  } catch (error) {
    const e = error as { code?: string; message?: string };
    if (db.dialect === "mysql" && e.code === "ER_NO_SUCH_TABLE") return null;
    if (db.dialect === "sqlite" && e.code === "ERR_SQLITE_ERROR" && /no such table: schema_migrations$/.test(e.message ?? "")) return null;
    throw error;
  }
}

export function assertVersionBounds(row: SchemaLedgerRow | null): void {
  if (!row) return;
  const version = Number(row.version);
  if (!Number.isSafeInteger(version) || version < 1) throw new DatabaseError("DB_SCHEMA_NOT_READY", "版本账本无效");
  if (version > SCHEMA_VERSION) throw new DatabaseError("DB_SCHEMA_TOO_NEW", "数据库版本高于当前代码版本");
  if (!["applied", "applying", "failed"].includes(row.status)) throw new DatabaseError("DB_SCHEMA_NOT_READY", "版本账本状态无效");
}

export async function assertNoUnresolvedMigrations(db: DbTransaction): Promise<void> {
  if (await db.queryOne("SELECT version FROM schema_migrations WHERE status IS NULL OR status <> 'applied' LIMIT 1")) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "存在未完成的数据库升级");
  }
}

export function assertAppliedCurrent(row: SchemaLedgerRow | null): asserts row is SchemaLedgerRow {
  assertVersionBounds(row);
  if (!row || Number(row.version) !== SCHEMA_VERSION || row.status !== "applied") throw new DatabaseError("DB_SCHEMA_NOT_READY", "数据库版本尚未就绪");
  if (row.fingerprint !== schemaFingerprint) throw new DatabaseError("DB_SCHEMA_FINGERPRINT_MISMATCH", "当前版本账本指纹不匹配");
}

export function hasTrustedBaseline(row: SchemaLedgerRow | null, expectedFingerprint: string): boolean {
  return !!row && Number(row.version) === SCHEMA_VERSION && row.status === "applied" &&
    row.fingerprint === schemaFingerprint && Number(row.validation_revision) === VALIDATION_REVISION &&
    Number(row.verified_at) > 0 && row.verified_fingerprint === expectedFingerprint;
}

const metadata = [
  ["validation_revision", "INTEGER"],
  ["verified_at", "BIGINT"],
  ["verified_fingerprint", "VARCHAR(64)"],
] as const;

/** 元数据升级可安全重试；不改变历史版本或伪造已执行流水。 */
export async function ensureValidationColumns(db: DbTransaction): Promise<void> {
  const columns = await db.query<{ name: string }>(db.dialect === "mysql"
    ? "SELECT COLUMN_NAME AS name FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='schema_migrations'"
    : "PRAGMA table_info(schema_migrations)");
  const names = new Set(columns.map(col => col.name));
  for (const [name, type] of metadata) {
    if (!names.has(name)) await db.execute("ALTER TABLE schema_migrations ADD COLUMN " + name + " " + (db.dialect === "sqlite" && name === "verified_fingerprint" ? "TEXT" : type) + " NULL");
  }
}

export async function invalidateBaseline(db: DbTransaction, row: SchemaLedgerRow | null): Promise<void> {
  if (!row || row.validation_revision === undefined) return;
  // 单字段清除即失效，也兼容账本元数据升级在中途失败的情况。
  await db.execute("UPDATE schema_migrations SET validation_revision=NULL WHERE version=?", [row.version]);
}

export async function recordVerifiedBaseline(db: DbTransaction, fingerprint: string): Promise<void> {
  await ensureValidationColumns(db);
  const row = await readLatestLedger(db);
  assertAppliedCurrent(row);
  await assertNoUnresolvedMigrations(db);
  await db.execute("UPDATE schema_migrations SET validation_revision=?,verified_at=?,verified_fingerprint=? WHERE version=? AND status='applied' AND fingerprint=?",
    [VALIDATION_REVISION, Date.now(), fingerprint, SCHEMA_VERSION, schemaFingerprint]);
}

export async function assertReadyMarker(db: DbTransaction): Promise<void> {
  const marker = await db.queryOne<{ transfer_status: string }>("SELECT transfer_status FROM app_installation WHERE id=1");
  if (marker?.transfer_status !== "ready") throw new DatabaseError("DB_TRANSFER_INCOMPLETE", "数据库复制未完成，禁止启动业务");
}
