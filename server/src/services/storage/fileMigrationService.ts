import { randomUUID } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import type { DbTransaction } from "../../db/core/types";
import {
  fileMigrationItems, hasActiveFileMigration, listFileMigrationJobs, lockFileRecord, lockMigrationGroup,
  markMigrationGroupFailed, readFileMigrationItem,
  type FileMigrationItem, type FileMigrationJob,
} from "../../db/files/fileMigrationStore";
import { isDesktopUpdateRecord, readFileRecordByIdWithDb, type FileRecordInfo } from "../../db/files/fileRecordStore";
import { buildPaginatedList, normalizePagination } from "../../utils/pagination";
import { deleteStorageObjectAtLocation, isPublicStorageObject, publicStorageUrl, storageTarget } from "./objectStorage";
import { readMigrationStat, sameMigrationStat, verifyMigrationDelivery } from "./storageMigrationTransfer";
import { readStorageProvider, type StorageObject } from "./types";

const MAX_FILES = 40;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export class FileMigrationError extends Error {
  constructor(message: string, public readonly status = 409) { super(message); }
}

export function migrationLocation(item: FileMigrationItem, side: "source" | "target"): StorageObject {
  return {
    provider: item[`${side}_provider`],
    bucket: item[`${side}_bucket`],
    objectKey: item.object_key,
  };
}

function sameLocation(file: StorageObject, object: StorageObject) {
  return file.provider === object.provider && file.bucket === object.bucket && file.objectKey === object.objectKey;
}

function requiresRange(file: FileRecordInfo) {
  return file.assetType === "installer" || file.assetType === "blockmap" ||
    (file.usageType === "cloud-music" && file.assetType === "audio");
}

function mayHaveOldPublicLink(file: FileRecordInfo) {
  return isPublicStorageObject(file) && !["release-package", "desktop-update", "feedback-image"].includes(file.usageType);
}

async function desktopVersionIds(db: DbTransaction, version: string) {
  return (await db.query<{ id: string }>(
    `SELECT id FROM file_records WHERE status='uploaded' AND deleted_at IS NULL AND version=?
       AND platform IN ('win32/x64','desktop') AND asset_type IN ('installer','latest-yml','blockmap')
       ORDER BY id LIMIT ?`, [version, MAX_FILES + 1])).map(row => row.id);
}

async function ensureFileCanSwitch(db: DbTransaction, id: string, active: StorageObject) {
  const file = await readFileRecordByIdWithDb(db, id);
  if (!file || file.status !== "uploaded" || file.deletedAt !== null || !sameLocation(file, active)) {
    throw new FileMigrationError("文件已删除、替换或切换，请刷新");
  }
  if (file.usageType === "playlist-cover" && !await db.queryOne(
    "SELECT id FROM playlist_cover_resources WHERE file_record_id=? AND state='ready'", [file.id])) {
    throw new FileMigrationError("歌单封面处于回收或未就绪状态");
  }
  if (file.usageType === "cloud-music" && await db.queryOne(
    "SELECT a.id FROM cloud_music_assets a JOIN cloud_music_deletions d ON d.uuid=a.track_uuid WHERE a.file_record_id=?", [file.id])) {
    throw new FileMigrationError("网盘歌曲正在删除");
  }
  return file;
}

async function planMigration(raw: unknown, jobId: string) {
  const body = raw as { ids?: unknown; targetProvider?: unknown } | null;
  if (!Array.isArray(body?.ids) || !body.ids.length || body.ids.length > MAX_FILES ||
      !body.ids.every((id: unknown) => typeof id === "string" && id.length > 0 && id.length <= 191)) {
    throw new FileMigrationError(`请选择 1 至 ${MAX_FILES} 个文件`, 400);
  }
  if (body.targetProvider !== "r2" && body.targetProvider !== "qiniu") throw new FileMigrationError("目标供应商无效", 400);
  const targetProvider = readStorageProvider(body.targetProvider);
  const db = getAppDb();
  const ids = new Set<string>(body.ids);
  const versions = new Set<string>();
  for (const id of ids) {
    const file = await readFileRecordByIdWithDb(db, id);
    if (file && isDesktopUpdateRecord(file) && !versions.has(file.version)) {
      versions.add(file.version);
      for (const groupedId of await desktopVersionIds(db, file.version)) ids.add(groupedId);
      if (ids.size > MAX_FILES) throw new FileMigrationError(`展开 PC 版本后超过 ${MAX_FILES} 个文件，请分批处理`);
    }
  }
  const items: FileMigrationItem[] = [];
  for (const id of Array.from(ids).sort()) {
    const current = await readFileRecordByIdWithDb(db, id);
    if (!current) throw new FileMigrationError("文件记录不存在", 404);
    const file = await ensureFileCanSwitch(db, id, current);
    if (file.provider === targetProvider) throw new FileMigrationError("来源和目标仓必须不同，PC 版本资产须位于同一供应商");
    if (await hasActiveFileMigration(db, id)) throw new FileMigrationError("所选文件已有迁移任务");
    const target = { ...storageTarget(targetProvider, isPublicStorageObject(file) ? "public" : "private"), objectKey: file.objectKey };
    const stat = await readMigrationStat(file);
    if (!stat || stat.fileSize !== file.fileSize || stat.fileSize <= 0 || (file.hash && file.hash !== stat.hash)) {
      throw new FileMigrationError(`源对象与文件账本不一致：${file.fileName}`);
    }
    const targetRecord = await db.queryOne("SELECT id FROM file_records WHERE provider=? AND bucket=? AND object_key=?", [
      target.provider, target.bucket, target.objectKey,
    ]);
    if (targetRecord) throw new FileMigrationError(`目标位置已被其他文件记录使用：${file.fileName}`);
    const exists = await readMigrationStat(target);
    if (exists && (exists.fileSize !== stat.fileSize || exists.mimeType !== stat.mimeType)) {
      throw new FileMigrationError(`目标同名对象冲突：${file.fileName}`);
    }
    items.push({
      job_id: jobId, file_id: id, group_id: isDesktopUpdateRecord(file) ? `pc:${file.version}` : id,
      source_provider: file.provider, source_bucket: file.bucket, target_provider: target.provider, target_bucket: target.bucket,
      object_key: file.objectKey, file_name: file.fileName, mime_type: stat.mimeType, file_size: stat.fileSize,
      source_hash: stat.hash, target_hash: "", sha256: "", state: "queued", lease_id: "", lease_until: 0,
      switched_at: 0, delete_after: 0, has_old_link: mayHaveOldPublicLink(file) ? 1 : 0,
      source_deleted_at: 0, source_deleted_by: "", error_message: "",
    });
  }
  return items;
}

function publicItem(item: FileMigrationItem) {
  return {
    fileId: item.file_id, groupId: item.group_id, fileName: item.file_name, fileSize: Number(item.file_size),
    sourceProvider: item.source_provider, sourceBucket: item.source_bucket, targetProvider: item.target_provider,
    targetBucket: item.target_bucket, state: item.state, error: item.error_message,
    hasOldLink: Boolean(Number(item.has_old_link)),
    sourceDeletedAt: Number(item.source_deleted_at), sourceDeletedBy: item.source_deleted_by,
  };
}

async function publicJob(job: FileMigrationJob) {
  return { id: job.id, requestedBy: job.requested_by, createdAt: Number(job.created_at),
    items: (await fileMigrationItems(job.id)).map(publicItem) };
}

export async function previewFileMigration(input: unknown) {
  const items = await planMigration(input, "");
  return { items: items.map(publicItem), totalBytes: items.reduce((size, item) => size + item.file_size, 0) };
}

export async function startFileMigration(input: unknown, username: string) {
  const id = randomUUID();
  const items = await planMigration(input, id);
  const job = { id, requested_by: username, created_at: Date.now() };
  await getAppDb().transaction(async tx => {
    await lockFiles(tx, items);
    for (const item of items) {
      await ensureFileCanSwitch(tx, item.file_id, migrationLocation(item, "source"));
      if (await hasActiveFileMigration(tx, item.file_id)) throw new FileMigrationError("所选文件已有迁移任务");
    }
    await tx.execute("INSERT INTO file_migration_jobs(id,requested_by,created_at) VALUES(?,?,?)", [id, job.requested_by, job.created_at]);
    for (const item of items) {
      const fields = Object.keys(item);
      await tx.execute(`INSERT INTO file_migration_items(${fields.join(",")}) VALUES(${fields.map(() => "?").join(",")})`,
        fields.map(field => item[field as keyof FileMigrationItem]));
    }
  });
  return publicJob(job);
}

export async function getFileMigrationJob(id: string) {
  const job = await getAppDb().queryOne<FileMigrationJob>("SELECT * FROM file_migration_jobs WHERE id=?", [id]);
  if (!job) throw new FileMigrationError("迁移任务不存在", 404);
  return publicJob(job);
}

export async function listFileMigrations(offsetRaw: unknown, limitRaw: unknown) {
  const { offset, limit } = normalizePagination(offsetRaw, limitRaw, { defaultLimit: 10, maxLimit: 20 });
  const { list, total } = await listFileMigrationJobs(offset, limit);
  return buildPaginatedList(await Promise.all(list.map(publicJob)), total, offset, limit);
}

async function lockFiles(tx: DbTransaction, items: FileMigrationItem[]) {
  for (const item of items) await lockFileRecord(tx, item.file_id);
}

function migrationGroups(items: FileMigrationItem[]) {
  const groups = new Map<string, FileMigrationItem[]>();
  for (const item of items) {
    const group = groups.get(item.group_id);
    if (group) group.push(item);
    else groups.set(item.group_id, [item]);
  }
  return [...groups.values()];
}

async function verifySwitchTargets(items: FileMigrationItem[], switching: boolean) {
  if (!items.every(row => row.state === (switching ? "ready" : "switched"))) {
    throw new FileMigrationError(switching ? "同组文件尚未校验完成" : "同组文件必须全部保有源副本才能回滚");
  }
  const from = switching ? "source" : "target";
  const to = switching ? "target" : "source";
  for (const row of items) {
    const current = await ensureFileCanSwitch(getAppDb(), row.file_id, migrationLocation(row, from));
    const size = Number(row.file_size);
    if (switching && !sameMigrationStat(await readMigrationStat(current), size, row.mime_type, row.source_hash)) {
      throw new FileMigrationError("源对象已变化，需重新迁移");
    }
    const destination = migrationLocation(row, to);
    const hash = switching ? row.target_hash : row.source_hash;
    if (!sameMigrationStat(await readMigrationStat(destination), size, row.mime_type, hash)) {
      throw new FileMigrationError("目标副本已变化或不可访问");
    }
    await checkDelivery(destination, size, requiresRange(current));
  }
}

async function checkDelivery(object: StorageObject, size: number, range: boolean) {
  try {
    await verifyMigrationDelivery(object, size, range);
  } catch {
    throw new FileMigrationError(range ? "目标入口的 Range 请求校验失败" : "目标服务地址读取校验失败");
  }
}

async function setLocation(tx: DbTransaction, file: FileRecordInfo, object: StorageObject, hash: string, mimeType: string) {
  const changed = await tx.execute(
    "UPDATE file_records SET provider=?,bucket=?,hash=?,mime_type=? WHERE id=? AND provider=? AND bucket=? AND object_key=? AND status='uploaded' AND deleted_at IS NULL",
    [object.provider, object.bucket, hash, mimeType, file.id, file.provider, file.bucket, file.objectKey]);
  if (!changed.affectedRows) throw new FileMigrationError("文件状态已变化，请刷新");
  if (file.usageType === "playlist-cover") {
    const resource = await tx.execute("UPDATE playlist_cover_resources SET public_url=? WHERE file_record_id=? AND state='ready'",
      [publicStorageUrl(object), file.id]);
    if (!resource.affectedRows) throw new FileMigrationError("歌单封面状态已变化，请刷新");
  }
  if (file.usageType === "account-avatar" && file.ownerUserId && UUID.test(file.id)) {
    await tx.execute("UPDATE users SET avatar=? WHERE id=? AND avatar_key=?",
      [`/uploads/account-avatars/managed/${file.id}`, file.ownerUserId, file.objectKey]);
  }
}

async function updateGroupLocation(tx: DbTransaction, group: FileMigrationItem[], expected: FileMigrationItem[], switching: boolean) {
  const state = switching ? "ready" : "switched";
  if (group.length !== expected.length || !group.every((row, index) => row.file_id === expected[index]?.file_id &&
    row.state === state && row.source_hash === expected[index].source_hash && row.target_hash === expected[index].target_hash)) {
    throw new FileMigrationError("同组迁移状态已变化，请刷新");
  }
  const from = switching ? "source" : "target";
  const to = switching ? "target" : "source";
  const { job_id: jobId, group_id: groupId } = group[0];
  for (const row of group) {
    const active = await ensureFileCanSwitch(tx, row.file_id, migrationLocation(row, from));
    if (isDesktopUpdateRecord(active)) {
      const ids = await desktopVersionIds(tx, active.version);
      if (ids.length !== group.length || group.some(item => !ids.includes(item.file_id))) {
        throw new FileMigrationError("PC 发布资产有变化，请重新创建迁移");
      }
    }
    if (!switching && await hasActiveFileMigration(tx, row.file_id)) throw new FileMigrationError("文件有其他迁移正在进行");
    await setLocation(tx, active, migrationLocation(row, to), switching ? row.target_hash : row.source_hash, row.mime_type);
    if (switching) await tx.execute(
      "UPDATE file_migration_items SET state='superseded' WHERE file_id=? AND job_id<>? AND state='switched'", [row.file_id, jobId]);
  }
  await tx.execute("UPDATE file_migration_items SET state=?,switched_at=?,delete_after=0,error_message='' WHERE job_id=? AND group_id=?", [
    switching ? "switched" : "rolled_back", switching ? Date.now() : 0, jobId, groupId,
  ]);
}

export async function autoSwitchMigrationGroup(item: FileMigrationItem) {
  const group = (await fileMigrationItems(item.job_id)).filter(row => row.group_id === item.group_id);
  if (!group.length || !group.every(row => row.state === "ready")) return;
  try {
    await verifySwitchTargets(group, true);
    await getAppDb().transaction(async tx => {
      await lockFiles(tx, group);
      const current = await lockMigrationGroup(tx, item.job_id, item.group_id);
      if (current.every(row => row.state === "switched")) return;
      await updateGroupLocation(tx, current, group, true);
    });
  } catch (error) {
    const reason = error instanceof FileMigrationError ? error.message : "自动切换失败，请检查存储后重新迁移";
    await getAppDb().transaction(async tx => {
      const current = await lockMigrationGroup(tx, item.job_id, item.group_id);
      if (current.length && current.every(row => row.state === "ready")) await markMigrationGroupFailed(tx, item, reason);
    });
  }
}

function rollbackGroups(items: FileMigrationItem[]) {
  if (!items.every(row => ["switched", "failed", "cancelled", "rolled_back"].includes(row.state))) {
    throw new FileMigrationError("批次仍在执行、原仓已删或文件已被后续迁移，无法整批回滚");
  }
  const groups = migrationGroups(items).filter(group => group.some(row => row.state === "switched"));
  if (!groups.length || groups.some(group => group.some(row => row.state !== "switched"))) {
    throw new FileMigrationError("批次没有可回滚的完整迁移组");
  }
  return groups;
}

export async function changeFileMigrationBatch(jobId: string, action: unknown, username: string, fileIds?: unknown) {
  if (action !== "rollback" && action !== "delete-source") throw new FileMigrationError("迁移动作无效", 400);
  let selectedIds: Set<string> | undefined;
  if (fileIds !== undefined) {
    if (action !== "delete-source" || !Array.isArray(fileIds) || !fileIds.length || fileIds.length > MAX_FILES ||
        !fileIds.every(id => typeof id === "string" && id.length > 0 && id.length <= 191)) {
      throw new FileMigrationError("删原仓文件列表无效", 400);
    }
    selectedIds = new Set<string>(fileIds);
  }
  const snapshot = await fileMigrationItems(jobId);
  if (!snapshot.length) throw new FileMigrationError("迁移任务不存在", 404);
  if (selectedIds && [...selectedIds].some(id => !snapshot.some(item => item.file_id === id))) {
    throw new FileMigrationError("所选文件不在此迁移批次中", 404);
  }
  const removableIds = new Set(snapshot
    .filter(item => item.state === "switched" && (!selectedIds || selectedIds.has(item.file_id)))
    .map(item => item.file_id));
  const groups = action === "rollback" ? rollbackGroups(snapshot) : [];
  for (const group of groups) await verifySwitchTargets(group, false);
  await getAppDb().transaction(async tx => {
    await lockFiles(tx, snapshot);
    const current = await fileMigrationItems(jobId, tx, true);
    if (action === "rollback") {
      const activeGroups = rollbackGroups(current);
      for (const group of activeGroups) {
        const expected = groups.find(rows => rows[0].group_id === group[0].group_id);
        if (!expected) throw new FileMigrationError("迁移状态已变化，请刷新");
        await updateGroupLocation(tx, group, expected, false);
      }
      return;
    }
    const removable = current.filter(item => item.state === "switched" && removableIds.has(item.file_id));
    if (!removable.length) throw new FileMigrationError("没有可删原仓的已切换文件，请刷新任务");
    for (const item of removable) {
      const file = await ensureFileCanSwitch(tx, item.file_id, migrationLocation(item, "target"));
      if (file.hash !== item.target_hash || !item.sha256 || await hasActiveFileMigration(tx, item.file_id)) {
        throw new FileMigrationError("迁移状态已变化，原仓副本已保留");
      }
      await tx.execute(
        "UPDATE file_migration_items SET state='source_delete_queued',source_deleted_by=?,error_message='' WHERE job_id=? AND file_id=? AND state='switched'",
        [username, jobId, item.file_id]);
    }
  });
  return getFileMigrationJob(jobId);
}

async function verifySourceRemoval(item: FileMigrationItem) {
  const target = migrationLocation(item, "target");
  const file = await ensureFileCanSwitch(getAppDb(), item.file_id, target);
  if (file.hash !== item.target_hash || !sameMigrationStat(
    await readMigrationStat(target), Number(item.file_size), item.mime_type, item.target_hash)) {
    throw new FileMigrationError("目标对象变化或校验失败，原仓副本已保留");
  }
  await checkDelivery(target, Number(item.file_size), requiresRange(file));
}

export async function removeMigrationSource(item: FileMigrationItem, signal: AbortSignal) {
  await verifySourceRemoval(item);
  await getAppDb().transaction(async tx => {
    await lockFileRecord(tx, item.file_id);
    const current = await readFileMigrationItem(tx, item.job_id, item.file_id, true);
    if (current?.state !== "source_deleting" || current.lease_id !== item.lease_id) return;
    if (await hasActiveFileMigration(tx, item.file_id, item.job_id)) throw new FileMigrationError("文件有其他迁移正在进行");
    const file = await ensureFileCanSwitch(tx, item.file_id, migrationLocation(item, "target"));
    if (file.hash !== item.target_hash) throw new FileMigrationError("目标文件已变化，原仓副本已保留");
    const source = migrationLocation(item, "source");
    const used = await tx.queryOne("SELECT id FROM file_records WHERE provider=? AND bucket=? AND object_key=?" +
      (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [source.provider, source.bucket, source.objectKey]);
    if (used) throw new FileMigrationError("原仓位置已有文件记录，不能删除");
    const stat = await readMigrationStat(source);
    if (stat && !sameMigrationStat(stat, Number(item.file_size), item.mime_type, item.source_hash)) {
      throw new FileMigrationError("原仓对象内容已变化，不能删除");
    }
    signal.throwIfAborted();
    if (stat) await deleteStorageObjectAtLocation(source);
    await tx.execute(
      "UPDATE file_migration_items SET state='source_deleted',source_deleted_at=?,lease_id='',lease_until=0 WHERE job_id=? AND file_id=?",
      [Date.now(), item.job_id, item.file_id]);
  });
}
