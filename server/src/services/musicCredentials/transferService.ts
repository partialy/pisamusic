import { randomBytes, randomUUID } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import type { DbClient } from "../../db/core/types";
import { transferCredentialName, type TransferContribution } from "../../db/musicCredentialContributionTransferStore";
import {
  MusicCredentialStore,
  type CredentialTransferEntry,
} from "../../db/musicCredentialStore";
import { CredentialAdminError } from "./adminService";
import { validateCookie } from "./cookie";
import { resolveCredentialFingerprint, validateContributedCookie } from "./fingerprint";
import { isKgDeviceSource, validDfid, validateKgDeviceCookieIdentity } from "./kgCredentialDevice";
import { isStoredCredentialSource } from "./pool";
import { openCredentialSecret, sealCredentialSecret } from "./secret";

const TRANSFER_FORMAT = "pisa-music-credential-transfer";
const MAX_ENTRIES = 20;
// 给 Admin 请求加密产生的 Base64 外层预留空间，兼容默认 1 MiB 请求限制。
const MAX_FILE_BYTES = 700 * 1024;
const BUNDLE_ID = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
const CREDENTIAL_OR_OWNER_ID = /^[A-Za-z0-9_-]{1,64}$/;

type TransferBundle = {
  format: typeof TRANSFER_FORMAT;
  version: 1 | 2;
  id: string;
  payload: string;
};

function record(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== "object" || Array.isArray(value)) throw new CredentialAdminError("凭据迁移参数无效");
  return value as Record<string, unknown>;
}

function bundleContext(id: string, version: TransferBundle["version"]) {
  return `${TRANSFER_FORMAT}:${version}:${id}`;
}

function auditActor(actor: string) {
  return [...actor.replace(/[\x00-\x1f\x7f]/g, "")].slice(0, 64).join("");
}

function parseTransferContribution(raw: unknown): TransferContribution {
  const { sourceUserId, email, phone, reviewMode, validUntil, authorization } = record(raw);
  if (typeof sourceUserId !== "string" || !CREDENTIAL_OR_OWNER_ID.test(sourceUserId)
    || (email !== null && (typeof email !== "string" || email.length > 254 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)
      || email !== email.toLowerCase() || email.endsWith("@phone.invalid")))
    || (phone !== null && (typeof phone !== "string" || !/^1\d{10}$/.test(phone)))
    || (reviewMode !== "auto" && reviewMode !== "manual" && reviewMode !== "legacy")
    || (validUntil !== null && (typeof validUntil !== "number" || !Number.isSafeInteger(validUntil) || validUntil < 0))) {
    throw new Error("invalid contribution");
  }
  if (authorization === null) return { sourceUserId, email, phone, reviewMode, validUntil, authorization: null };
  const { login_mode, submission_source, dfid_origin, consent_version, authorized_at } = record(authorization);
  if ((login_mode !== "client_login" && login_mode !== "server_login" && login_mode !== "unknown")
    || typeof submission_source !== "string" || !/^[a-zA-Z0-9_-]{1,16}$/.test(submission_source)
    || (dfid_origin !== "client_provided" && dfid_origin !== "server_session" && dfid_origin !== "server_registered"
      && dfid_origin !== "existing" && dfid_origin !== "unknown")
    || (consent_version !== null && (typeof consent_version !== "string" || consent_version.length > 128))
    || typeof authorized_at !== "number" || !Number.isSafeInteger(authorized_at) || authorized_at < 0) {
    throw new Error("invalid contribution authorization");
  }
  return { sourceUserId, email, phone, reviewMode, validUntil,
    authorization: { login_mode, submission_source, dfid_origin, consent_version, authorized_at } };
}

function checkedEntry(raw: unknown, index: number, version: TransferBundle["version"]): CredentialTransferEntry {
  try {
    const { source, name, priority, cookie, accountFingerprint, deviceDfid, contribution: rawContribution } = record(raw);
    if (!isStoredCredentialSource(source)
      || typeof name !== "string" || !name.trim() || [...name].length > 128
      || typeof priority !== "number" || !Number.isSafeInteger(priority) || priority < 0 || priority > 100000
      || typeof cookie !== "string"
      || (accountFingerprint !== null && (typeof accountFingerprint !== "string" || !/^[a-f0-9]{64}$/.test(accountFingerprint)))
      || (deviceDfid !== null && (!isKgDeviceSource(source) || !validDfid(deviceDfid)))) {
      throw new Error("invalid transfer entry");
    }
    validateContributedCookie(source, validateCookie(cookie));
    if (isKgDeviceSource(source)) validateKgDeviceCookieIdentity(source, cookie);
    const derivedFingerprint = resolveCredentialFingerprint(source, cookie);
    const contribution = rawContribution == null ? null : parseTransferContribution(rawContribution);
    const fingerprint = source === "wy" || contribution ? accountFingerprint ?? derivedFingerprint : derivedFingerprint;
    if (contribution && (version !== 2 || !fingerprint)) throw new Error("invalid contribution fingerprint");
    return {
      source, name, priority, cookie,
      accountFingerprint: fingerprint, deviceDfid, contribution,
    };
  } catch {
    throw new CredentialAdminError(`迁移包第 ${index + 1} 条凭据的认证信息或账号字段无效`);
  }
}

function assertBundleSize(bundle: TransferBundle) {
  if (Buffer.byteLength(JSON.stringify(bundle)) > MAX_FILE_BYTES) {
    throw new CredentialAdminError("凭据迁移包不能超过 700 KiB，请拆分后重试", 413);
  }
}

function readTransferBundle(body: unknown) {
  const request = record(body);
  const { format, version, id, payload } = record(request.bundle);
  const keyText = typeof request.transferKey === "string" ? request.transferKey.trim() : "";
  if (!/^[A-Za-z0-9_-]{43}$/.test(keyText)) throw new CredentialAdminError("迁移密钥格式无效");
  const key = Buffer.from(keyText, "base64url");
  if (key.length !== 32 || key.toString("base64url") !== keyText) throw new CredentialAdminError("迁移密钥格式无效");
  if (format !== TRANSFER_FORMAT || (version !== 1 && version !== 2)) throw new CredentialAdminError("不支持此凭据迁移包格式或版本");
  if (typeof id !== "string" || !BUNDLE_ID.test(id) || typeof payload !== "string") {
    throw new CredentialAdminError("凭据迁移包格式无效");
  }
  if (payload.length > MAX_FILE_BYTES) throw new CredentialAdminError("凭据迁移包不能超过 700 KiB", 413);
  assertBundleSize({ format, version, id, payload });

  let decoded: unknown;
  try {
    const [versionTag, ...fields] = payload.split(".");
    if (versionTag !== "v1" || fields.length !== 3 || fields.some(field =>
      !field || Buffer.from(field, "base64url").toString("base64url") !== field)) {
      throw new Error("invalid encrypted envelope");
    }
    decoded = JSON.parse(openCredentialSecret(payload, bundleContext(id, version), key));
  } catch {
    throw new CredentialAdminError("无法解密凭据迁移包，请检查迁移密钥和文件完整性");
  }
  const { exportedAt, entries } = record(decoded);
  if (!Array.isArray(entries) || !entries.length || entries.length > MAX_ENTRIES
    || typeof exportedAt !== "number" || !Number.isSafeInteger(exportedAt) || exportedAt < 1) {
    throw new CredentialAdminError("凭据迁移包内容无效");
  }
  return { id, exportedAt, entries: entries.map((entry, index) => checkedEntry(entry, index, version)) };
}

export async function exportAdminCredentials(body: unknown, actor: string, db: DbClient = getAppDb()) {
  const { ids } = record(body);
  if (!Array.isArray(ids) || !ids.length || ids.length > MAX_ENTRIES
    || ids.some(id => typeof id !== "string" || !CREDENTIAL_OR_OWNER_ID.test(id))
    || new Set(ids).size !== ids.length) {
    throw new CredentialAdminError("请选择 1 至 20 条互不重复的凭据");
  }
  const store = new MusicCredentialStore(db);
  const selected = await store.readAdminTransferEntries(ids);
  if (selected.status === "missing") throw new CredentialAdminError("所选凭据已变更或不存在，请刷新列表", 404);
  if (selected.status === "contribution_unavailable") throw new CredentialAdminError("所选投稿已撤回、未经审核或缺少投稿人关联", 409);
  const version = selected.entries.some(entry => entry.contribution) ? 2 : 1;
  const entries = selected.entries.map((entry, index) => checkedEntry(entry, index, version));
  const key = randomBytes(32), id = randomUUID(), exportedAt = Date.now();
  const bundle: TransferBundle = {
    format: TRANSFER_FORMAT, version, id,
    payload: sealCredentialSecret(JSON.stringify({ exportedAt, entries }), bundleContext(id, version), key),
  };
  assertBundleSize(bundle);
  await store.auditCredentialExport(selected.entries, { actor: auditActor(actor), bundleId: id });
  return { bundle, transferKey: key.toString("base64url"), count: entries.length };
}

function publicTransferResult(
  input: ReturnType<typeof readTransferBundle>,
  plans: Awaited<ReturnType<MusicCredentialStore["previewCredentialImport"]>>,
) {
  return {
    exportedAt: input.exportedAt,
    entries: input.entries.map(({ source, name, priority, deviceDfid, contribution }, index) => ({
      source, name: transferCredentialName(name, contribution, plans[index].contributor), priority,
      hasDevice: deviceDfid !== null, status: plans[index].status,
      origin: contribution ? "contributed" as const : "admin" as const, targetContributor: plans[index].contributor,
    })),
  };
}

export async function previewAdminCredentialImport(body: unknown, db: DbClient = getAppDb()) {
  const input = readTransferBundle(body);
  const statuses = await new MusicCredentialStore(db).previewCredentialImport(input.entries);
  return publicTransferResult(input, statuses);
}

export async function importAdminCredentials(body: unknown, actor: string, db: DbClient = getAppDb()) {
  const input = readTransferBundle(body);
  let expectedContributorIds: (string | null)[] | undefined;
  if (input.entries.some(entry => entry.contribution)) {
    const expected = record(body).expectedContributorIds;
    if (!Array.isArray(expected) || expected.length !== input.entries.length || expected.some(id =>
      id !== null && (typeof id !== "string" || !CREDENTIAL_OR_OWNER_ID.test(id)))) {
      throw new CredentialAdminError("请先预览并核对目标站投稿人");
    }
    expectedContributorIds = expected;
  }
  const plans = await new MusicCredentialStore(db).importCredentials(input.entries, {
    actor: auditActor(actor), bundleId: input.id,
  }, expectedContributorIds);
  if (!plans) throw new CredentialAdminError("目标站投稿人已变化，请重新预览", 409);
  return publicTransferResult(input, plans);
}
