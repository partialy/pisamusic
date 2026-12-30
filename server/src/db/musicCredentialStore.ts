import { randomUUID } from "node:crypto";
import type { DbClient, DbTransaction } from "./core/types";
import { removeAuthorization, noteAuthorizationRefresh } from "./musicCredentialAuthorizationStore";
import {
  matchTransferContributor, readTransferContribution, restoreTransferContribution, transferCredentialName,
  type TransferContribution, type TransferContributor,
} from "./musicCredentialContributionTransferStore";
import { assertKgDeviceIdentity, hasKgDeviceBinding, isKgDeviceSource, persistKgCredentialDevice, readKgDeviceForCookie } from "../services/musicCredentials/kgCredentialDevice";
import { validateCookie } from "../services/musicCredentials/cookie";
import { pauseBoundRefreshTask, refreshAccountExpression, refreshResource, syncBoundRefreshTask } from "../services/musicCredentials/credentialRefreshSchedule";
import { resolveCredentialFingerprint, validateKgLiteCookie } from "../services/musicCredentials/fingerprint";
import { decryptCredential, encryptCredential } from "../services/musicCredentials/secret";
import type { TaskRow } from "../services/scheduledTasks/types";
import type { CredentialDiagnosticResult, CredentialDiagnosticStep } from "../services/musicCredentials/diagnosticTypes";
import { buildSnapshotFromDiagnostic, saveDiagnosticSnapshotInTx } from "../services/musicCredentials/diagnosticSnapshot";
import { isStoredCredentialSource, REFRESHABLE_CREDENTIAL_SOURCES, type CredentialSource, type CredentialStatus,
  type RefreshableCredentialSource } from "../services/musicCredentials/pool";

interface CredentialRow {
  id: string; source: CredentialSource; name: string; cookie_encrypted: string; enabled: number;
  status: CredentialStatus; priority: number; revision: number; cooldown_until: number | null;
  last_used_at: number | null; last_checked_at: number | null; last_refresh_at: number | null;
  request_count: number; success_count: number; failure_count: number; last_error: string | null;
  created_at: number; updated_at: number;
  submitted_by_user_id: string | null; account_fingerprint: string | null;
  diagnostic_data_json: string | null; prev_diagnostic_data_json: string | null; diagnostic_updated_at: number | null;
}
type PublicCredential = Omit<CredentialRow, "cookie_encrypted">;
export type CredentialTransferEntry = {
  source: CredentialSource;
  name: string;
  priority: number;
  cookie: string;
  accountFingerprint: string | null;
  deviceDfid: string | null;
  contribution: TransferContribution | null;
};
export type CredentialTransferStatus = "ready" | "imported" | "duplicate" | "contribution_conflict" | "multiple_matches" | "device_conflict"
  | "contributor_missing" | "contributor_conflict";
type TransferPlan = { status: CredentialTransferStatus; contributor: TransferContributor | null };
type TransferAudit = { actor: string; bundleId: string };
// 旧版本 request_count 含失败；读取以已持久化的成功次数为准，下一次回源自动校正旧列。
const fields = "id,source,name,enabled,status,priority,revision,cooldown_until,last_used_at,last_checked_at,last_refresh_at,success_count AS request_count,success_count,failure_count,last_error,created_at,updated_at,submitted_by_user_id,account_fingerprint,diagnostic_data_json,prev_diagnostic_data_json,diagnostic_updated_at";
import { credentialCipherContext as context, readContribution, forUpdate } from "./musicContributionStore";
import { lockContributionUser, syncContributorCounts } from "./musicContributorStore";
const diagnosticKey = (id: string) => "musicCredentials.diagnostic." + id;
const diagnosticContext = (id: string, revision: number, checkedAt: number) => `music-diagnostic:${id}:${revision}:${checkedAt}`;
type StoredDiagnostic = { revision: number; result: CredentialDiagnosticResult; encryptedSteps?: string };
type Event = "create" | "edit" | "refresh" | "check" | "status" | "export" | "import";
type Result = "success" | "failure";
async function log(tx: DbTransaction, row: { id: string; source: CredentialSource }, event: Event, result: Result, now: number, summary: string | null = null) {
  await tx.execute("INSERT INTO music_source_credential_logs(id,credential_id,source,event,result,summary,created_at) VALUES(?,?,?,?,?,?,?)",
    [randomUUID(), row.id, row.source, event, result, summary, now]);
}

async function insertPendingCredential(tx: DbTransaction, input: {
  id: string; source: CredentialSource; name: string; encrypted: string; enabled: number; priority: number;
  now: number; submittedByUserId?: string | null; fingerprint: string | null;
}) {
  await tx.execute(
    "INSERT INTO music_source_credentials(id,source,name,cookie_encrypted,enabled,status,priority,revision,request_count,success_count,failure_count,created_at,updated_at,submitted_by_user_id,account_fingerprint) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [input.id, input.source, input.name, input.encrypted, input.enabled, "pending", input.priority, 1,
      0, 0, 0, input.now, input.now, input.submittedByUserId ?? null, input.fingerprint],
  );
}

async function planCredentialTransfer(tx: DbTransaction, entries: readonly CredentialTransferEntry[], lock = false) {
  const stagedFingerprints = new Map<string, string | null>();
  const stagedDevices = new Set<string>();
  const suffix = lock ? forUpdate(tx) : "";
  const plans: TransferPlan[] = [];
  const owners = new Map<TransferContribution, Awaited<ReturnType<typeof matchTransferContributor>>>();
  // 先锁投稿用户，再查凭据指纹，与正常投稿及用户撤回的锁顺序一致。
  for (const { contribution } of entries) {
    if (contribution) owners.set(contribution, await matchTransferContributor(tx, contribution, lock));
  }

  for (const entry of entries) {
    const { source, cookie, deviceDfid, contribution } = entry;
    const owner = contribution ? owners.get(contribution) : undefined;
    if (owner && owner.status !== "matched") {
      plans.push({ status: owner.status, contributor: null });
      continue;
    }
    const contributor = owner?.contributor ?? null;
    const userId = contributor?.id ?? null;
    const fingerprints = [...new Set([entry.accountFingerprint, resolveCredentialFingerprint(source, cookie)]
      .filter((value): value is string => Boolean(value)))];
    const scopedFingerprints = fingerprints.map(value => source + ":" + value);
    if (fingerprints.length) {
      const placeholders = fingerprints.map(() => "?").join(",");
      type AccountMatch = Pick<CredentialRow, "id" | "submitted_by_user_id">;
      const direct = await tx.query<AccountMatch>(
        "SELECT id,submitted_by_user_id FROM music_source_credentials WHERE source=? AND account_fingerprint IN (" + placeholders + ")" + suffix,
        [source, ...fingerprints],
      );
      const aliases = await tx.query<AccountMatch>(
        "SELECT c.id,c.submitted_by_user_id FROM music_credential_identities i JOIN music_source_credentials c ON c.id=i.credential_id AND c.source=i.source WHERE i.source=? AND i.fingerprint IN (" + placeholders + ")" + suffix,
        [source, ...fingerprints],
      );
      const matches = new Map([...direct, ...aliases].map(row => [row.id, row.submitted_by_user_id || null]));
      const staged = scopedFingerprints.filter(value => stagedFingerprints.has(value));
      if ([...matches.values()].some(id => id !== userId) || staged.some(value => stagedFingerprints.get(value) !== userId)) {
        plans.push({ status: "contribution_conflict", contributor });
        continue;
      }
      if (matches.size > 1) {
        plans.push({ status: "multiple_matches", contributor });
        continue;
      }
      if (matches.size || staged.length) {
        plans.push({ status: "duplicate", contributor });
        continue;
      }
    }
    if (deviceDfid && isKgDeviceSource(source)) {
      const deviceKey = source + ":" + deviceDfid;
      if (stagedDevices.has(deviceKey) || await hasKgDeviceBinding(tx, source, deviceDfid, lock)) {
        plans.push({ status: "device_conflict", contributor });
        continue;
      }
      stagedDevices.add(deviceKey);
    }
    for (const value of scopedFingerprints) stagedFingerprints.set(value, userId);
    plans.push({ status: "ready", contributor });
  }
  return plans;
}
function validSource(source: string): asserts source is CredentialSource {
  if (!isStoredCredentialSource(source)) throw new Error("不支持的托管音源");
}
function validName(name: string) {
  if (!name.trim() || [...name].length > 128) throw new Error("账号名称无效");
  return name.trim();
}
function validPriority(priority: number) {
  if (!Number.isSafeInteger(priority) || priority < 0 || priority > 100000) throw new Error("优先级无效");
  return priority;
}
export class MusicCredentialStore {
  constructor(private readonly db: DbClient) {}

  list(source: CredentialSource, filters: { keyword?: string; status?: CredentialStatus; enabled?: number } = {}): Promise<PublicCredential[]> {
    validSource(source);
    const where = ["source=?"];
    const params: Array<string | number> = [source];
    if (filters.status) {
      where.push("status=?");
      params.push(filters.status);
    }
    if (filters.enabled !== undefined) {
      where.push("enabled=?");
      params.push(filters.enabled);
    }
    if (filters.keyword) {
      const pattern = `%${filters.keyword.toLowerCase().replace(/[!%_]/g, "!$&")}%`;
      where.push(`(LOWER(name) LIKE ? ESCAPE '!' OR LOWER(id) LIKE ? ESCAPE '!'
        OR LOWER(submitted_by_user_id) LIKE ? ESCAPE '!'
        OR submitted_by_user_id IN (SELECT id FROM users WHERE LOWER(username) LIKE ? ESCAPE '!' OR LOWER(display_name) LIKE ? ESCAPE '!'))`);
      params.push(pattern, pattern, pattern, pattern, pattern);
    }
    return this.db.query<PublicCredential>(
      "SELECT " + fields + " FROM music_source_credentials WHERE " + where.join(" AND ") + " ORDER BY priority,id", params,
    );
  }

  async read(id: string): Promise<PublicCredential | null> {
    const row = await this.db.queryOne<PublicCredential>("SELECT " + fields + " FROM music_source_credentials WHERE id=?", [id]);
    return row && isStoredCredentialSource(row.source) ? row : null;
  }

  listUnscheduledRefreshAccounts(after: string, limit: number) {
    return this.db.query<{ id: string; source: RefreshableCredentialSource; revision: number; cookie_encrypted: string }>(
      `SELECT c.id,c.source,c.revision,c.cookie_encrypted FROM music_source_credentials c
       WHERE c.id>? AND c.enabled=1 AND c.status<>'invalid'
       AND c.source IN (${REFRESHABLE_CREDENTIAL_SOURCES.map(() => "?").join(",")})
       AND NOT EXISTS (SELECT 1 FROM scheduled_tasks t WHERE t.resource_key=CONCAT(?,c.id))
       ORDER BY c.id LIMIT ?`,
      [after, ...REFRESHABLE_CREDENTIAL_SOURCES, refreshResource(""), limit]);
  }

  /** 仅内部代理和指定凭据维护流程调用，不能直接返回给管理路由。 */
  async readSecret(id: string): Promise<{ row: PublicCredential; cookie: string } | null> {
    const found = await this.db.queryOne<CredentialRow>("SELECT * FROM music_source_credentials WHERE id=?", [id]);
    if (!found || !isStoredCredentialSource(found.source)) return null;
    const { cookie_encrypted, ...row } = found;
    if (!cookie_encrypted) return null;
    return { row: { ...row, request_count: row.success_count }, cookie: decryptCredential(cookie_encrypted, context(row.source, row.id)) };
  }

  private async readDiagnosticRecord(id: string, db: DbTransaction = this.db): Promise<{ source: CredentialSource; current: StoredDiagnostic | null } | null> {
    const row = await db.queryOne<{ source: CredentialSource; revision: number; value_json: string | null }>(
      "SELECT c.source,c.revision,r.value_json FROM music_source_credentials c LEFT JOIN runtime_configs r ON r.`key`=? WHERE c.id=?",
      [diagnosticKey(id), id],
    );
    if (!row || !isStoredCredentialSource(row.source)) return null;
    const saved = row.value_json ? JSON.parse(row.value_json) as StoredDiagnostic : null;
    return { source: row.source, current: saved?.revision === row.revision ? saved : null };
  }

  async readDiagnostic(id: string): Promise<{ source: CredentialSource; lastResult: CredentialDiagnosticResult | null } | null> {
    const row = await this.readDiagnosticRecord(id);
    return row && { source: row.source, lastResult: row.current?.result ?? null };
  }

  async readDiagnosticResponse(id: string, checkedAt: number): Promise<{ steps: CredentialDiagnosticStep[] | null } | null> {
    const row = await this.readDiagnosticRecord(id);
    if (!row) return null;
    const { current } = row;
    if (!current || current.result.checkedAt !== checkedAt) return { steps: null };
    if (!current.encryptedSteps) return { steps: [] };
    const raw = decryptCredential(current.encryptedSteps, diagnosticContext(id, current.revision, checkedAt));
    return { steps: JSON.parse(raw) as CredentialDiagnosticStep[] };
  }

  async saveDiagnostic(id: string, expectedRevision: number, result: CredentialDiagnosticResult, steps: readonly CredentialDiagnosticStep[] = []): Promise<boolean> {
    const record: StoredDiagnostic = { revision: expectedRevision, result };
    if (steps.length) {
      record.encryptedSteps = encryptCredential(JSON.stringify(steps), diagnosticContext(id, expectedRevision, result.checkedAt));
    }
    return this.db.transaction(async tx => {
      const lock = tx.dialect === "mysql" ? " FOR UPDATE" : "";
      const row = await tx.queryOne<{ revision: number; source: CredentialSource }>("SELECT revision,source FROM music_source_credentials WHERE id=?" + lock, [id]);
      if (!row || row.revision !== expectedRevision) return false;
      const upsert = tx.dialect === "mysql"
        ? " ON DUPLICATE KEY UPDATE value_json=VALUES(value_json),updated_at=VALUES(updated_at)"
        : " ON CONFLICT(`key`) DO UPDATE SET value_json=excluded.value_json,updated_at=excluded.updated_at";
      await tx.execute("INSERT INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?)" + upsert,
        [diagnosticKey(id), "音源凭据最近检测", JSON.stringify(record), result.checkedAt]);
      if (isStoredCredentialSource(row.source)) {
        const snapshot = buildSnapshotFromDiagnostic(row.source, "admin_diagnostic", result);
        await saveDiagnosticSnapshotInTx(tx, id, snapshot);
      }
      return true;
    });
  }

  async create(input: {
    source: CredentialSource;
    name: string;
    cookie: string;
    priority?: number;
    enabled?: boolean;
    submittedByUserId?: string | null;
    accountFingerprint?: string | null;
    rejectDuplicate?: boolean;
  }): Promise<string> {
    validSource(input.source);
    const id = randomUUID(), now = Date.now(), name = validName(input.name);
    const priority = validPriority(input.priority ?? 0);
    const enabled = input.enabled === false ? 0 : 1;
    const lite = input.source === "kg-lite";
    const cookie = lite ? validateKgLiteCookie(input.cookie) : validateCookie(input.cookie);
    const encrypted = encryptCredential(cookie, context(input.source, id));
    const fingerprint = (lite ? undefined : input.accountFingerprint) ?? resolveCredentialFingerprint(input.source, cookie);
    await this.db.transaction(async tx => {
      if ((lite || input.rejectDuplicate) && fingerprint) {
        // 概念版的创建包含登录和手填两条入口，同账号查重在 MySQL 使用同一把事务锁。
        if (lite && tx.dialect === "mysql") await tx.queryOne("SELECT id FROM app_settings WHERE id=1 FOR UPDATE", []);
        const existing = await tx.queryOne<{id:string}>("SELECT id FROM music_source_credentials WHERE source=? AND account_fingerprint=? LIMIT 1" + (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [input.source,fingerprint]);
        if (existing) throw new Error("LOGIN_DUPLICATE");
      }
      await insertPendingCredential(tx, { ...input, id, name, encrypted, enabled, priority, now, fingerprint });
      await log(tx, { id, source: input.source }, "create", "success", now);
    });
    return id;
  }

  async readAdminTransferEntries(ids: readonly string[]) {
    return this.db.transaction(async tx => {
      const rows = await tx.query<Pick<CredentialRow, "id" | "source" | "name" | "priority" | "cookie_encrypted" | "account_fingerprint" | "submitted_by_user_id">>(
        "SELECT id,source,name,priority,cookie_encrypted,account_fingerprint,submitted_by_user_id FROM music_source_credentials WHERE id IN (" +
        ids.map(() => "?").join(",") + ") ORDER BY id" + forUpdate(tx), ids,
      );
      if (rows.length !== ids.length || rows.some(row => !isStoredCredentialSource(row.source))) {
        return { status: "missing" as const };
      }

      const entries: Array<CredentialTransferEntry & { id: string }> = [];
      for (const row of rows) {
        const { id, source } = row;
        const contribution = row.submitted_by_user_id ? await readTransferContribution(tx, id, row.submitted_by_user_id, source) : null;
        if (row.submitted_by_user_id && !contribution) return { status: "contribution_unavailable" as const };
        if (!row.cookie_encrypted) return { status: "missing" as const };
        const cookie = decryptCredential(row.cookie_encrypted, context(source, id));
        const deviceDfid = isKgDeviceSource(source) ? await readKgDeviceForCookie(tx, id, source, cookie) ?? null : null;
        let accountFingerprint = resolveCredentialFingerprint(source, cookie);
        if (contribution && row.account_fingerprint) {
          accountFingerprint = row.account_fingerprint;
        } else if (source === "wy") {
          const diagnostic = (await this.readDiagnosticRecord(id, tx))?.current?.result;
          const accountId = diagnostic?.status === "valid" ? diagnostic.profile?.accountId : undefined;
          accountFingerprint = accountId
            ? resolveCredentialFingerprint(source, cookie, accountId)
            : row.account_fingerprint ?? accountFingerprint;
        }
        entries.push({ id, source, name: row.name, priority: Number(row.priority), cookie, accountFingerprint, deviceDfid, contribution });
      }
      return { status: "ready" as const, entries };
    });
  }

  async auditCredentialExport(rows: ReadonlyArray<Pick<CredentialRow, "id" | "source">>, audit: TransferAudit) {
    const now = Date.now(), summary = JSON.stringify(audit);
    await this.db.transaction(async tx => {
      for (const row of rows) await log(tx, row, "export", "success", now, summary);
    });
  }

  previewCredentialImport(entries: readonly CredentialTransferEntry[]) {
    return planCredentialTransfer(this.db, entries);
  }

  async importCredentials(entries: readonly CredentialTransferEntry[], audit: TransferAudit, expectedContributorIds?: readonly (string | null)[]) {
    return this.db.transaction(async tx => {
      // MySQL 的事务锁与 KL 手动新增共用，导入时重新查重，覆盖预览与确认之间的并发写入。
      if (tx.dialect === "mysql") await tx.queryOne("SELECT id FROM app_settings WHERE id=1 FOR UPDATE");
      const plans = await planCredentialTransfer(tx, entries, true);
      if (expectedContributorIds && plans.some((plan, index) =>
        (plan.contributor?.id ?? null) !== expectedContributorIds[index])) return null;
      const now = Date.now(), summary = JSON.stringify(audit);
      for (const [index, entry] of entries.entries()) {
        const plan = plans[index];
        if (plan.status !== "ready") continue;
        const { source, cookie, deviceDfid, contribution, accountFingerprint } = entry;
        const id = randomUUID();
        await insertPendingCredential(tx, {
          id, source, name: transferCredentialName(entry.name, contribution, plan.contributor),
          encrypted: encryptCredential(cookie, context(source, id)),
          enabled: 0, priority: entry.priority, now, fingerprint: accountFingerprint,
          submittedByUserId: plan.contributor?.id,
        });
        if (deviceDfid && isKgDeviceSource(source)) await persistKgCredentialDevice(tx, id, source, cookie, deviceDfid);
        if (contribution) {
          if (!plan.contributor || !accountFingerprint) throw new Error("INVALID_TRANSFER_CONTRIBUTION");
          await restoreTransferContribution(tx, { id, source, userId: plan.contributor.id, fingerprint: accountFingerprint, contribution, now });
        }
        await log(tx, { id, source }, "import", "success", now, summary);
        plan.status = "imported";
      }
      return plans;
    });
  }

  /** 用户投稿原子查重并写入（默认不启用）。 */
  async createContributed(input: {
    source: CredentialSource;
    name: string;
    cookie: string;
    submittedByUserId: string;
    accountFingerprint: string;
  }): Promise<{ created: true; id: string } | { created: false; duplicate: true }> {
    validSource(input.source);
    const id = randomUUID(), now = Date.now(), name = validName(input.name);
    const encrypted = encryptCredential(validateCookie(input.cookie), context(input.source, id));
    return this.db.transaction(async tx => {
      const existing = await tx.queryOne<{ id: string }>(
        "SELECT id FROM music_source_credentials WHERE source=? AND account_fingerprint=? LIMIT 1",
        [input.source, input.accountFingerprint],
      );
      if (existing) return { created: false, duplicate: true };
      await tx.execute(
        "INSERT INTO music_source_credentials(id,source,name,cookie_encrypted,enabled,status,priority,revision,request_count,success_count,failure_count,created_at,updated_at,submitted_by_user_id,account_fingerprint) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        [id, input.source, name, encrypted, 0, "pending", 0, 1, 0, 0, 0, now, now, input.submittedByUserId, input.accountFingerprint],
      );
      await log(tx, { id, source: input.source }, "create", "success", now);
      return { created: true, id };
    });
  }

  /** 删除账号及关联日志和定时刷新任务。 */
  async deleteAccount(id: string): Promise<boolean> {
    const existing = await this.read(id);
    if (!existing) return false;
    return this.db.transaction(async tx => {
      const userId = existing.submitted_by_user_id;
      if (userId) await lockContributionUser(tx, userId);
      const current = await tx.queryOne<{ id: string }>("SELECT id FROM music_source_credentials WHERE id=?" + forUpdate(tx), [id]);
      if (!current) return false;
      const now = Date.now();
      if (userId) {
        // Admin deletion releases the identity; user withdrawal keeps it reserved.
        await tx.execute("DELETE FROM music_credential_authorizations WHERE id IN (SELECT id FROM music_credential_submissions WHERE credential_id=? AND decision='pending')",[id]);
        await tx.execute("DELETE FROM music_credential_devices WHERE id IN (SELECT id FROM music_credential_submissions WHERE credential_id=? AND decision='pending')",[id]);
        await tx.execute("UPDATE music_credential_submissions SET decision='withdrawn',candidate_encrypted=NULL,updated_at=? WHERE credential_id=? AND decision='pending'", [now, id]);
        await tx.execute("DELETE FROM music_credential_identities WHERE credential_id=?", [id]);
        await tx.execute("DELETE FROM music_credential_contributions WHERE credential_id=?", [id]);
      }
      const tasks = await tx.query<{ id: string }>("SELECT id FROM scheduled_tasks WHERE type='COOKIE_REFRESH' AND (resource_key=? OR "
        + refreshAccountExpression(tx.dialect, "config_json") + "=?)", ["credential:" + id, id]);
      for (const task of tasks) {
        await tx.execute("DELETE FROM scheduled_task_runs WHERE task_id=?", [task.id]);
        await tx.execute("DELETE FROM scheduled_tasks WHERE id=?", [task.id]);
      }
      await tx.execute("DELETE FROM music_credential_devices WHERE id=?", [id]);
      await removeAuthorization(tx,id);
      await tx.execute("DELETE FROM music_source_credential_logs WHERE credential_id=?", [id]);
      const result = await tx.execute("DELETE FROM music_source_credentials WHERE id=?", [id]);
      if (result.affectedRows === 1) {
        await tx.execute("DELETE FROM runtime_configs WHERE `key`=?", [diagnosticKey(id)]);
        if (userId) await syncContributorCounts(tx, userId, now, false);
      }
      return result.affectedRows === 1;
    });
  }

  /** 人工保存及后台刷新使用同一个 CAS，陈旧请求永远不能覆盖新凭据。 */
  async replaceCookie(id: string, expectedRevision: number, cookie: string, refreshed = false, fence?: TaskRow): Promise<boolean> {
    const row = await this.read(id);
    if (!row || row.revision !== expectedRevision) return false;
    const checked = row.source === "kg-lite" ? validateKgLiteCookie(cookie) : validateCookie(cookie);
    if (row.source === "kg-lite" && resolveCredentialFingerprint(row.source, checked) !== row.account_fingerprint) {
      throw new Error("LOGIN_ACCOUNT_MISMATCH");
    }
    const encrypted = encryptCredential(checked, context(row.source, id)), now = Date.now();
    return this.db.transaction(async tx => {
      if (fence && !await tx.queryOne("SELECT id FROM scheduled_tasks WHERE id=? AND revision=? AND lease_owner=? AND lease_until>? AND status='running'" + (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [fence.id, fence.revision, fence.lease_owner, Date.now()])) return false;
      await assertKgDeviceIdentity(tx,id,row.source,checked);
      const result = await tx.execute(
        "UPDATE music_source_credentials SET cookie_encrypted=?,status=?,revision=revision+1,cooldown_until=NULL,last_error=NULL,updated_at=?,last_refresh_at=CASE WHEN ?=1 THEN ? ELSE last_refresh_at END WHERE id=? AND revision=?",
        [encrypted, refreshed ? "healthy" : "pending", now, refreshed ? 1 : 0, now, id, expectedRevision]);
      if (result.affectedRows !== 1) return false;
      if (row.submitted_by_user_id) {
        await tx.execute("UPDATE music_credential_contributions SET check_failures=0,updated_at=? WHERE credential_id=? AND withdrawn_at IS NULL", [now, id]);
      }
      if (!refreshed) await syncBoundRefreshTask(tx, row, cookie, { newCredential: true });
      await log(tx, row, refreshed ? "refresh" : "edit", "success", now);
      return true;
    });
  }

  private refreshGuard(row: PublicCredential) {
    return async (tx: DbTransaction) => Boolean(await tx.queryOne("SELECT id FROM music_source_credentials WHERE id=? AND revision=? AND enabled=1" + forUpdate(tx), [row.id, row.revision]));
  }

  prepareRefreshWrite(row: PublicCredential, cookie: string) {
    const encrypted = encryptCredential(validateCookie(cookie), context(row.source, row.id));
    return {
      guard: this.refreshGuard(row),
      commit: async (tx: DbTransaction) => {
        const now = Date.now();
        await tx.execute("UPDATE music_source_credentials SET cookie_encrypted=?,status='healthy',revision=revision+1,cooldown_until=NULL,last_error=NULL,updated_at=?,last_refresh_at=? WHERE id=? AND revision=?",
          [encrypted, now, now, row.id, row.revision]);
        if (row.submitted_by_user_id) {
          await tx.execute("UPDATE music_credential_contributions SET check_failures=0,updated_at=? WHERE credential_id=? AND withdrawn_at IS NULL", [now, row.id]);
        }
        await noteAuthorizationRefresh(tx,row.id,true,now,"server_refresh");
        await log(tx, row, "refresh", "success", now);
      },
    };
  }

  prepareRefreshFailure(row: PublicCredential) {
    return {
      guard: this.refreshGuard(row),
      commit: async (tx: DbTransaction) => {
        const now = Date.now();
        await tx.execute("UPDATE music_source_credentials SET last_error=?,updated_at=? WHERE id=? AND revision=?", ["refresh_failed", now, row.id, row.revision]);
        await noteAuthorizationRefresh(tx,row.id,false,now,"server_refresh");
        await log(tx, row, "refresh", "failure", now);
      },
    };
  }

  async recordAttempt(id: string, expectedRevision: number, outcome: "success" | "failure" | "invalid" | "cooldown"): Promise<void> {
    const now = Date.now();
    const status = outcome === "success" ? "healthy" : outcome === "invalid" ? "invalid" : outcome === "cooldown" ? "cooldown" : null;
    await this.db.execute(
      "UPDATE music_source_credentials SET request_count=success_count+?,success_count=success_count+?,failure_count=failure_count+?,last_used_at=?,status=COALESCE(?,status),cooldown_until=CASE WHEN ? IS NULL THEN cooldown_until ELSE ? END,last_error=?,updated_at=? WHERE id=? AND revision=?",
      [outcome === "success" ? 1 : 0, outcome === "success" ? 1 : 0, outcome === "success" ? 0 : 1, now, status, status, outcome === "cooldown" ? now + 60000 : null, outcome === "success" ? null : outcome, now, id, expectedRevision]);
  }

  async updateAccount(id: string, expectedRevision: number, input: { name: string; enabled: boolean; priority: number }): Promise<boolean> {
    const row = await this.read(id);
    if (!row || row.revision !== expectedRevision) return false;
    const now = Date.now();
    return this.db.transaction(async tx => {
      if (row.submitted_by_user_id) {
        await lockContributionUser(tx, row.submitted_by_user_id);
        const state = await readContribution(tx, id);
        if (input.enabled && (!state || state.withdrawn_at != null || state.manual_disabled || state.review_status !== "approved" || row.status === "invalid")) return false;
      }
      const result = await tx.execute("UPDATE music_source_credentials SET name=?,enabled=?,priority=?,revision=revision+1,updated_at=? WHERE id=? AND revision=?",
        [validName(input.name), input.enabled ? 1 : 0, validPriority(input.priority), now, id, expectedRevision]);
      if (result.affectedRows !== 1) return false;
      if (row.submitted_by_user_id) {
        if (!input.enabled) await tx.execute("UPDATE music_credential_contributions SET manual_disabled=1,valid_until=NULL,next_check_at=NULL,updated_at=? WHERE credential_id=?", [now, id]);
        await syncContributorCounts(tx, row.submitted_by_user_id, now, false);
      }
      if (!input.enabled) await pauseBoundRefreshTask(tx, id);
      else if (!row.enabled) {
        const current = await tx.queryOne<{ cookie_encrypted: string }>("SELECT cookie_encrypted FROM music_source_credentials WHERE id=?", [id]);
        if (current?.cookie_encrypted) await syncBoundRefreshTask(tx, { ...row, enabled: 1 }, decryptCredential(current.cookie_encrypted, context(row.source, id)));
      }
      await log(tx, row, "edit", "success", now);
      return true;
    });
  }
}
