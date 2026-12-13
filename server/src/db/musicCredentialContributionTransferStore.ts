import type { DbTransaction } from "./core/types";
import {
  readCredentialAuthorization, saveAuthorization, type AuthorizationRow,
} from "./musicCredentialAuthorizationStore";
import { forUpdate, readContribution, type ContributionRow } from "./musicContributionStore";
import { syncContributorCounts } from "./musicContributorStore";
import { isRefreshableCredentialSource, type CredentialSource } from "../services/musicCredentials/pool";

export type TransferContribution = {
  sourceUserId: string;
  email: string | null;
  phone: string | null;
  reviewMode: ContributionRow["review_mode"];
  validUntil: number | null;
  authorization: Pick<AuthorizationRow, "login_mode" | "submission_source" | "dfid_origin" | "consent_version" | "authorized_at"> | null;
};

export type TransferContributor = { id: string; username: string };
type OwnerContacts = { email: string | null; phone: string | null };

function normalizedContacts(owner: OwnerContacts): OwnerContacts {
  const email = owner.email?.trim().toLowerCase() || null;
  return { email: email?.endsWith("@phone.invalid") ? null : email, phone: owner.phone?.trim() || null };
}

export function transferCredentialName(name: string, contribution: TransferContribution | null, contributor: TransferContributor | null): string {
  if (!contribution) return name;
  const { email, phone } = contribution;
  const label = name.trim().toLowerCase();
  const usesContact = label === email || (phone !== null && (label === phone || label === `${phone}@phone.invalid`));
  return usesContact ? contributor?.username || "用户投稿" : name;
}

export async function readTransferContribution(tx: DbTransaction, id: string, userId: string, source: CredentialSource): Promise<TransferContribution | null> {
  const state = await readContribution(tx, id);
  if (!state || state.user_id !== userId || state.source !== source || state.review_status !== "approved" || state.withdrawn_at != null) return null;
  const owner = await tx.queryOne<OwnerContacts>("SELECT email,phone FROM users WHERE id=?", [userId]);
  if (!owner) return null;
  const authorization = await readCredentialAuthorization(tx, id);
  if (authorization && (authorization.user_id !== userId || authorization.source !== source)) return null;
  return {
    sourceUserId: userId,
    ...normalizedContacts(owner),
    reviewMode: state.review_mode,
    validUntil: state.valid_until == null ? null : Number(state.valid_until),
    authorization: authorization && {
      login_mode: authorization.login_mode,
      submission_source: authorization.submission_source,
      dfid_origin: authorization.dfid_origin,
      consent_version: authorization.consent_version,
      authorized_at: Number(authorization.authorized_at),
    },
  };
}

export async function matchTransferContributor(tx: DbTransaction, contribution: TransferContribution, lock: boolean) {
  const { sourceUserId, email, phone } = contribution;
  const owners = await tx.query<TransferContributor & OwnerContacts>(
    "SELECT id,username,email,phone FROM users WHERE id=? OR email=? OR phone=? ORDER BY id" + (lock ? forUpdate(tx) : ""),
    [sourceUserId, email, phone],
  );
  if (!owners.length) return { status: "contributor_missing" as const };
  if (owners.length !== 1) return { status: "contributor_conflict" as const };
  const owner = owners[0];
  const contacts = normalizedContacts(owner);
  if ((email || phone) && !(email && email === contacts.email) && !(phone && phone === contacts.phone)) {
    return { status: "contributor_conflict" as const };
  }
  return { status: "matched" as const, contributor: { id: owner.id, username: owner.username } };
}

export async function restoreTransferContribution(tx: DbTransaction, entry: {
  id: string; userId: string; source: CredentialSource; fingerprint: string; contribution: TransferContribution; now: number;
}) {
  const { id, userId, source, fingerprint, contribution, now } = entry;
  const recheckRequired = isRefreshableCredentialSource(source);
  await tx.execute("INSERT INTO music_credential_identities (source,fingerprint,credential_id,user_id) VALUES(?,?,?,?)",
    [source, fingerprint, id, userId]);
  await tx.execute(
    "INSERT INTO music_credential_contributions (credential_id,user_id,source,review_status,review_mode,check_status,valid_until,next_check_at,checked_at,check_failures,manual_disabled,withdrawn_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [id, userId, source, "approved", contribution.reviewMode, recheckRequired ? "unknown" : "manual",
      recheckRequired ? null : contribution.validUntil, null, null, 0, recheckRequired ? 1 : 0, null, now],
  );
  const auth = contribution.authorization;
  if (auth) {
    await saveAuthorization(tx, id, {
      userId, source, mode: auth.login_mode, submissionSource: auth.submission_source, dfidOrigin: auth.dfid_origin,
      consentVersion: auth.consent_version, autoSync: false, passed: false, now: auth.authorized_at, updateSource: "admin_import",
    });
  }
  await syncContributorCounts(tx, userId, now, false);
}
