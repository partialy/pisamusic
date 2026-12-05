import { randomUUID } from "node:crypto";
import { getAppDb } from "../appDb";
import type { DbTransaction } from "../core/types";
import type { StorageObject, StorageProvider } from "../../services/storage/types";

export type FileMigrationState = "queued" | "copying" | "ready" | "failed" | "switched" | "rolled_back" |
  "source_delete_queued" | "source_deleting" | "source_deleted" | "cancelled" | "superseded";

export interface FileMigrationItem {
  job_id: string;
  file_id: string;
  group_id: string;
  source_provider: StorageProvider;
  source_bucket: string;
  target_provider: StorageProvider;
  target_bucket: string;
  object_key: string;
  file_name: string;
  mime_type: string;
  file_size: number;
  source_hash: string;
  target_hash: string;
  sha256: string;
  state: FileMigrationState;
  lease_id: string;
  lease_until: number;
  switched_at: number;
  delete_after: number;
  has_old_link: number;
  source_deleted_at: number;
  source_deleted_by: string;
  error_message: string;
}

export type FileMigrationJob = { id: string; requested_by: string; created_at: number };
const activeMigrationStates = "('queued','copying','ready','source_delete_queued','source_deleting')";
const LEASE_MS = 120_000;

export function fileMigrationItems(jobId: string, db: DbTransaction = getAppDb(), lock = false) {
  const suffix = lock && db.dialect === "mysql" ? " FOR UPDATE" : "";
  return db.query<FileMigrationItem>("SELECT * FROM file_migration_items WHERE job_id=? ORDER BY file_id" + suffix, [jobId]);
}

export function lockMigrationGroup(tx: DbTransaction, jobId: string, groupId: string) {
  const suffix = tx.dialect === "mysql" ? " FOR UPDATE" : "";
  return tx.query<FileMigrationItem>("SELECT * FROM file_migration_items WHERE job_id=? AND group_id=? ORDER BY file_id" + suffix, [jobId, groupId]);
}

export function lockFileRecord(tx: DbTransaction, fileId: string) {
  return tx.execute("UPDATE file_records SET id=id WHERE id=?", [fileId]);
}

export async function hasActiveFileMigration(tx: DbTransaction, fileId: string, exceptJobId = "") {
  return Boolean(await tx.queryOne(
    `SELECT file_id FROM file_migration_items WHERE file_id=? AND job_id<>? AND state IN ${activeMigrationStates} LIMIT 1`, [fileId, exceptJobId]));
}

export function readFileMigrationItem(tx: DbTransaction, jobId: string, fileId: string, lock = false) {
  const suffix = lock && tx.dialect === "mysql" ? " FOR UPDATE" : "";
  return tx.queryOne<FileMigrationItem>("SELECT * FROM file_migration_items WHERE job_id=? AND file_id=?" + suffix, [jobId, fileId]);
}

export async function listFileMigrationJobs(offset: number, limit: number) {
  const db = getAppDb();
  const total = await db.queryOne<{ total: number }>("SELECT COUNT(*) AS total FROM file_migration_jobs");
  const list = await db.query<FileMigrationJob>(
    "SELECT * FROM file_migration_jobs ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?", [limit, offset]);
  return { total: Number(total?.total ?? 0), list };
}

export async function claimFileMigration(work: "copy" | "delete-source" = "copy"): Promise<FileMigrationItem | null> {
  const db = getAppDb();
  const now = Date.now();
  const deleting = work === "delete-source";
  const waitingState = deleting ? "source_delete_queued" : "queued";
  const activeState = deleting ? "source_deleting" : "copying";
  const eligible = "(state=? OR (state=? AND lease_until<=?))";
  const item = await db.queryOne<FileMigrationItem>(
    `SELECT * FROM file_migration_items WHERE ${eligible} ORDER BY lease_until,job_id,file_id LIMIT 1`, [waitingState, activeState, now]);
  if (!item) return null;
  const lease = randomUUID();
  const result = await db.execute(
    `UPDATE file_migration_items SET state=?,lease_id=?,lease_until=? WHERE job_id=? AND file_id=? AND ${eligible}`,
    [activeState, lease, now + LEASE_MS, item.job_id, item.file_id, waitingState, activeState, now]);
  return result.affectedRows ? { ...item, state: activeState, lease_id: lease, lease_until: now + LEASE_MS } : null;
}

export async function renewFileMigration(item: FileMigrationItem) {
  const result = await getAppDb().execute(
    "UPDATE file_migration_items SET lease_until=? WHERE job_id=? AND file_id=? AND state=? AND lease_id=?",
    [Date.now() + LEASE_MS, item.job_id, item.file_id, item.state, item.lease_id]);
  return Boolean(result.affectedRows);
}

export async function finishFileMigration(item: FileMigrationItem, result: { hash: string; sha256: string } | { error: string }) {
  if (!("error" in result)) {
    await getAppDb().execute(
      "UPDATE file_migration_items SET state='ready',target_hash=?,sha256=?,error_message='',lease_id='',lease_until=0 WHERE job_id=? AND file_id=? AND state='copying' AND lease_id=?",
      [result.hash, result.sha256, item.job_id, item.file_id, item.lease_id]);
    return;
  }
  await getAppDb().transaction(async tx => {
    const group = await lockMigrationGroup(tx, item.job_id, item.group_id);
    if (!group.some(row => row.file_id === item.file_id && row.state === "copying" && row.lease_id === item.lease_id)) return;
    await markMigrationGroupFailed(tx, item, result.error);
  });
}

export function markMigrationGroupFailed(tx: DbTransaction, item: Pick<FileMigrationItem, "job_id" | "group_id">, reason: string) {
  return tx.execute(
    "UPDATE file_migration_items SET state='failed',error_message=?,lease_id='',lease_until=0 WHERE job_id=? AND group_id=? AND state IN ('queued','copying','ready')",
    [reason.slice(0, 250), item.job_id, item.group_id]);
}

export function findReadyMigration() {
  return getAppDb().queryOne<FileMigrationItem>(
    `SELECT item.* FROM file_migration_items item WHERE item.state='ready' AND NOT EXISTS (
       SELECT 1 FROM file_migration_items sibling
       WHERE sibling.job_id=item.job_id AND sibling.group_id=item.group_id AND sibling.state<>'ready'
     ) ORDER BY item.job_id,item.file_id LIMIT 1`);
}

export async function settleFailedMigrationGroup() {
  const db = getAppDb();
  const item = await db.queryOne<FileMigrationItem>(
    `SELECT item.* FROM file_migration_items item WHERE item.state IN ('queued','ready') AND EXISTS (
       SELECT 1 FROM file_migration_items sibling
       WHERE sibling.job_id=item.job_id AND sibling.group_id=item.group_id AND sibling.state='failed'
     ) LIMIT 1`);
  if (!item) return;
  await db.transaction(async tx => {
    const group = await lockMigrationGroup(tx, item.job_id, item.group_id);
    const failed = group.find(row => row.state === "failed");
    if (failed) await markMigrationGroupFailed(tx, item, failed.error_message || "同组文件迁移失败，请重新发起迁移");
  });
}

export async function releaseFileMigration(item: FileMigrationItem, error?: string) {
  const deleting = item.state === "source_deleting";
  const next = deleting ? error ? "switched" : "source_delete_queued" : "queued";
  await getAppDb().execute(
    "UPDATE file_migration_items SET state=?,error_message=?,lease_id='',lease_until=0 WHERE job_id=? AND file_id=? AND state=? AND lease_id=?",
    [next, error?.slice(0, 250) ?? "", item.job_id, item.file_id, item.state, item.lease_id]);
}

export async function protectStorageDelete(tx: DbTransaction, object: StorageObject) {
  const suffix = tx.dialect === "mysql" ? " FOR UPDATE" : "";
  const coordinates = [object.provider, object.bucket, object.objectKey];
  const current = await tx.queryOne<{ id: string }>(
    "SELECT id FROM file_records WHERE provider=? AND bucket=? AND object_key=?" + suffix, coordinates);
  if (current && await hasActiveFileMigration(tx, current.id)) throw new Error("文件正在迁移，请先完成或取消迁移");
  if (current) return;
  const copy = await tx.queryOne(
    `SELECT file_id FROM file_migration_items WHERE object_key=? AND
       ((source_provider=? AND source_bucket=? AND state IN ('switched','source_delete_queued','source_deleting','source_deleted','superseded')) OR
        (target_provider=? AND target_bucket=? AND state IN ('queued','copying','ready','rolled_back'))) LIMIT 1`,
    [object.objectKey, object.provider, object.bucket, object.provider, object.bucket]);
  if (copy) throw new Error("对象属于迁移副本，请通过迁移任务处理");
}

export async function isRetainedMigrationSource(object: StorageObject) {
  return Boolean(await getAppDb().queryOne(
    "SELECT file_id FROM file_migration_items WHERE source_provider=? AND source_bucket=? AND object_key=? AND state IN ('switched','source_delete_queued','source_deleting','source_deleted','superseded') LIMIT 1",
    [object.provider, object.bucket, object.objectKey]));
}
