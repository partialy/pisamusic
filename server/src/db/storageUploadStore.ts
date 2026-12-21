import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";

export type StorageUploadRow = {
  id: string;
  owner: string;
  context_key: string;
  provider: string;
  bucket: string;
  object_key: string;
  mime_type: string;
  file_size: number;
  upload_id: string | null;
  part_size: number;
  state: "initializing" | "open" | "verifying" | "verified" | "registered" | "cancelled" | "cleaning";
  expires_at: number;
  ticket_expires_at: number;
  lease_until: number;
  hash: string | null;
  object_mime: string | null;
};

export function readStorageUpload(id: string) {
  return getAppDb().queryOne<StorageUploadRow>("SELECT * FROM storage_upload_sessions WHERE id=?", [id]);
}

export function readStorageUploadAt(provider: string, bucket: string, key: string) {
  return getAppDb().queryOne<StorageUploadRow>(
    "SELECT * FROM storage_upload_sessions WHERE provider=? AND bucket=? AND object_key=?", [provider, bucket, key]);
}

export async function insertStorageUpload(row: StorageUploadRow) {
  await getAppDb().execute(
    "INSERT INTO storage_upload_sessions (id,owner,context_key,provider,bucket,object_key,mime_type,file_size,part_size,state,expires_at,ticket_expires_at,lease_until) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [row.id, row.owner, row.context_key, row.provider, row.bucket, row.object_key, row.mime_type, row.file_size,
      row.part_size, row.state, row.expires_at, row.ticket_expires_at, row.lease_until]);
}

export async function activateStorageUpload(id: string, uploadId: string | null) {
  return getAppDb().execute("UPDATE storage_upload_sessions SET upload_id=?,state='open',lease_until=0 WHERE id=? AND state='initializing'", [uploadId, id]);
}

export async function extendStorageTicket(id: string, ticketExpiresAt: number) {
  return getAppDb().execute("UPDATE storage_upload_sessions SET ticket_expires_at=CASE WHEN ticket_expires_at>? THEN ticket_expires_at ELSE ? END WHERE id=? AND state='open' AND expires_at>=?",
    [ticketExpiresAt, ticketExpiresAt, id, ticketExpiresAt]);
}

export async function claimStorageVerification(id: string, now: number, lease: number) {
  return getAppDb().execute(
    "UPDATE storage_upload_sessions SET state='verifying',lease_until=? WHERE id=? AND expires_at>? AND (state='open' OR (state='verifying' AND lease_until<?))",
    [lease, id, now, now]);
}

export async function finishStorageVerification(id: string, lease: number, result?: { hash: string; mimeType: string }) {
  return getAppDb().execute("UPDATE storage_upload_sessions SET state=?,hash=?,object_mime=?,lease_until=0 WHERE id=? AND state='verifying' AND lease_until=?",
    [result ? "verified" : "open", result?.hash ?? null, result?.mimeType ?? null, id, lease]);
}

export function registerStorageUpload(tx: DbTransaction, id: string, owner: string, context: string, now: number) {
  return tx.execute("UPDATE storage_upload_sessions SET state='registered' WHERE id=? AND owner=? AND context_key=? AND state='open' AND expires_at>?",
    [id, owner, context, now]);
}

export async function cancelStorageUpload(id: string, now: number) {
  return getAppDb().execute(
    "UPDATE storage_upload_sessions SET state='cancelled',expires_at=?,lease_until=0 WHERE id=? AND state IN ('initializing','open')", [now, id]);
}

export function listExpiredStorageUploads(now: number) {
  return getAppDb().query<StorageUploadRow>("SELECT * FROM storage_upload_sessions WHERE expires_at<=? AND ticket_expires_at<=? AND lease_until<=? ORDER BY expires_at LIMIT 50",
    [now, now, now]);
}

export function claimStorageCleanup(id: string, now: number, lease: number) {
  return getAppDb().execute("UPDATE storage_upload_sessions SET state='cleaning',lease_until=? WHERE id=? AND expires_at<=? AND ticket_expires_at<=? AND lease_until<=?",
    [lease, id, now, now, now]);
}

export function removeStorageUpload(id: string, lease: number) {
  return getAppDb().execute("DELETE FROM storage_upload_sessions WHERE id=? AND state='cleaning' AND lease_until=?", [id, lease]);
}
