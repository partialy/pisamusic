import { randomUUID } from "node:crypto";
import { pauseBoundRefreshTask, syncBoundRefreshTask } from "../services/musicCredentials/credentialRefreshSchedule";
import type { DbTransaction } from "./core/types";
import { lockContributionUser, syncContributorCounts } from "./musicContributorStore";
import type { CredentialSource } from "../services/musicCredentials/pool";
import { encryptCredential } from "../services/musicCredentials/secret";

export type CheckStatus = "passed" | "no_vip" | "expired" | "unknown" | "manual" | "error_20028";
export type SubmissionDecision = "approved" | "pending" | "rejected" | "expired" | "no_vip" | "withdrawn";
export type SubmissionRow = {
  id: string; user_id: string; credential_id: string | null; source: CredentialSource; idempotency_key: string;
  fingerprint: string; base_revision: number | null; decision: SubmissionDecision; reason: string | null;
  candidate_encrypted: string | null; created_at: number; updated_at: number;
};
export type ContributionRow = {
  credential_id: string; user_id: string; source: CredentialSource; review_status: "approved" | "pending" | "rejected";
  review_mode: "auto" | "manual" | "legacy"; check_status: CheckStatus; valid_until: number | null;
  next_check_at: number | null; checked_at: number | null; check_failures: number; manual_disabled: number;
  withdrawn_at: number | null; updated_at: number;
};

export const forUpdate = (tx: DbTransaction) => tx.dialect === "mysql" ? " FOR UPDATE" : "";
export const credentialCipherContext = (source: CredentialSource, id: string) => "music-credential:" + source + ":" + id;
export const candidateCipherContext = (id: string) => "contribution:" + id;

export function findSubmission(tx: DbTransaction, userId: string, key: string) {
  return tx.queryOne<SubmissionRow>("SELECT * FROM music_credential_submissions WHERE user_id=? AND idempotency_key=?", [userId, key]);
}

export function readContribution(tx: DbTransaction, id: string) {
  return tx.queryOne<ContributionRow>("SELECT * FROM music_credential_contributions WHERE credential_id=?", [id]);
}

export async function addContributionValidationLog(tx: DbTransaction, input: {
  credentialId: string | null; userId: string; source: CredentialSource; trigger: string; result: string; reason?: string | null; actor?: string; detail?: Record<string, unknown> | null; now: number;
}) {
  const id = randomUUID();
  const { upstreamSteps, ...summary } = input.detail ?? {};
  const detailJson = input.detail ? JSON.stringify({ ...summary, ...(Array.isArray(upstreamSteps) ? { upstreamStepCount: upstreamSteps.length, ...(upstreamSteps.length ? { upstreamEncrypted: encryptCredential(JSON.stringify(upstreamSteps), "contribution-validation:" + id) } : {}) } : {}) }) : null;
  await tx.execute(
    "INSERT INTO music_credential_validation_logs (id,credential_id,user_id,source,trigger_type,result,reason,actor,detail_json,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
    [id, input.credentialId, input.userId, input.source, input.trigger, input.result, input.reason ?? null, input.actor ?? null, detailJson, input.now],
  );
}

export async function resolveContributionTarget(tx: DbTransaction, source: CredentialSource, fingerprints: string[], updateId?: string) {
  const slots = fingerprints.map(() => "?").join(",");
  return tx.query<{ id: string; submitted_by_user_id: string | null; revision: number; account_fingerprint: string | null }>(
    `SELECT DISTINCT m.id,m.submitted_by_user_id,m.revision,m.account_fingerprint FROM music_source_credentials m
      LEFT JOIN music_credential_identities i ON i.credential_id=m.id
      WHERE m.source=? AND (m.account_fingerprint IN (${slots}) OR i.fingerprint IN (${slots}) OR m.id=?)`,
    [source, ...fingerprints, ...fingerprints, updateId ?? ""],
  );
}

export async function insertContributionSubmission(tx: DbTransaction, row: SubmissionRow) {
  await tx.execute(
    "INSERT INTO music_credential_submissions (id,user_id,credential_id,source,idempotency_key,fingerprint,base_revision,decision,reason,candidate_encrypted,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
    [row.id, row.user_id, row.credential_id, row.source, row.idempotency_key, row.fingerprint, row.base_revision,
      row.decision, row.reason, row.candidate_encrypted, row.created_at, row.updated_at]);
}

export async function activateContribution(tx: DbTransaction, row: SubmissionRow, input: {
  cookie: string; fingerprint: string; name: string; mode: "auto" | "manual"; check: CheckStatus; validUntil: number | null; nextCheckAt: number | null; now: number;
}, id: string) {
  const { now, fingerprint, mode, check, validUntil, nextCheckAt } = input;
  const encrypted = encryptCredential(input.cookie, credentialCipherContext(row.source, id));
  const existing = await readContribution(tx, id);
  const disabled = Number(existing?.manual_disabled ?? 0);
  const identity = await tx.queryOne<{ credential_id: string }>("SELECT credential_id FROM music_credential_identities WHERE credential_id=?", [id]);
  if (!identity) {
    await tx.execute("INSERT INTO music_credential_identities (source,fingerprint,credential_id,user_id) VALUES(?,?,?,?)", [row.source, fingerprint, id, row.user_id]);
  } else {
    await tx.execute("UPDATE music_credential_identities SET fingerprint=? WHERE credential_id=?", [fingerprint, id]);
  }
  if (row.base_revision != null) {
    const changed = await tx.execute(`UPDATE music_source_credentials SET cookie_encrypted=?,account_fingerprint=?,revision=revision+1,
      enabled=?,status='healthy',cooldown_until=NULL,last_error=NULL,updated_at=? WHERE id=? AND submitted_by_user_id=? AND revision=?`,
      [encrypted, fingerprint, disabled ? 0 : 1, now, id, row.user_id, row.base_revision]);
    if (!changed.affectedRows) return false;
  } else {
    await tx.execute(`INSERT INTO music_source_credentials (id,source,name,cookie_encrypted,enabled,status,priority,revision,request_count,
      success_count,failure_count,created_at,updated_at,submitted_by_user_id,account_fingerprint) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`,
      [id, row.source, input.name, encrypted, 1, "healthy", 0, 1, 0, 0, 0, now, now, row.user_id, fingerprint]);
  }
  if (existing) {
    await tx.execute(`UPDATE music_credential_contributions SET review_status='approved',review_mode=?,check_status=?,valid_until=?,
      next_check_at=?,checked_at=?,check_failures=0,withdrawn_at=NULL,updated_at=? WHERE credential_id=?`,
      [mode, check, validUntil, nextCheckAt, now, now, id]);
  } else {
    await tx.execute("INSERT INTO music_credential_contributions (credential_id,user_id,source,review_status,review_mode,check_status,valid_until,next_check_at,checked_at,check_failures,manual_disabled,withdrawn_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
      [id, row.user_id, row.source, "approved", mode, check, validUntil, nextCheckAt, now, 0, 0, null, now]);
  }
  if (check === "passed") await syncBoundRefreshTask(tx, { id, name: input.name, source: row.source, enabled: disabled ? 0 : 1, revision: (row.base_revision ?? 0) + 1 },
    input.cookie, { create: true, newCredential: true });
  await syncContributorCounts(tx, row.user_id, now, true);
  return true;
}

export async function withdrawContribution(tx: DbTransaction, userId: string, id: string, now: number) {
  if (!await lockContributionUser(tx, userId)) return false;
  const credential = await tx.queryOne<{ source: CredentialSource }>(
    "SELECT source FROM music_source_credentials WHERE id=? AND submitted_by_user_id=?" + forUpdate(tx), [id, userId],
  );
  await tx.execute("DELETE FROM music_credential_devices WHERE id IN (SELECT id FROM music_credential_submissions WHERE user_id=? AND decision='pending' AND (id=? OR credential_id=?))",[userId,id,id]);
  await tx.execute("DELETE FROM music_credential_authorizations WHERE id IN (SELECT id FROM music_credential_submissions WHERE user_id=? AND decision='pending' AND (id=? OR credential_id=?))",[userId,id,id]);
  const submission = await tx.execute(`UPDATE music_credential_submissions SET decision='withdrawn',candidate_encrypted=NULL,updated_at=?
    WHERE user_id=? AND decision='pending' AND (id=? OR credential_id=?)`, [now, userId, id, id]);
  if (!credential) return submission.affectedRows > 0;
  const state = await readContribution(tx, id);
  if (!state) {
    await tx.execute("INSERT INTO music_credential_contributions (credential_id,user_id,source,review_status,review_mode,check_status,valid_until,next_check_at,checked_at,check_failures,manual_disabled,withdrawn_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
      [id, userId, credential.source, "rejected", "legacy", "unknown", null, null, null, 0, 0, now, now]);
  } else {
    await tx.execute("UPDATE music_credential_contributions SET valid_until=NULL,next_check_at=NULL,withdrawn_at=?,updated_at=? WHERE credential_id=?", [now, now, id]);
  }
  await tx.execute("DELETE FROM music_credential_devices WHERE id=?", [id]);
  await tx.execute("UPDATE music_credential_authorizations SET auto_sync=0 WHERE id=?",[id]);
  await tx.execute("DELETE FROM music_credential_sync_receipts WHERE credential_id=?",[id]);
  await tx.execute("UPDATE music_source_credentials SET enabled=0,cookie_encrypted='',revision=revision+1,updated_at=? WHERE id=?", [now, id]);
  await pauseBoundRefreshTask(tx, id);
  await syncContributorCounts(tx, userId, now, false);
  return true;
}
