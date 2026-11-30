import { randomUUID } from "node:crypto";
import type { DbClient, DbTransaction } from "./core/types";
import { validateCookie } from "../services/musicCredentials/cookie";
import { decryptCredential, encryptCredential } from "../services/musicCredentials/secret";
import type { TaskRow } from "../services/scheduledTasks/types";
import type { CredentialSource, CredentialStatus } from "../services/musicCredentials/pool";

interface CredentialRow {
  id: string; source: CredentialSource; name: string; cookie_encrypted: string; enabled: number;
  status: CredentialStatus; priority: number; revision: number; cooldown_until: number | null;
  last_used_at: number | null; last_checked_at: number | null; last_refresh_at: number | null;
  request_count: number; success_count: number; failure_count: number; last_error: string | null;
  created_at: number; updated_at: number;
}
type PublicCredential = Omit<CredentialRow, "cookie_encrypted">;
const fields = "id,source,name,enabled,status,priority,revision,cooldown_until,last_used_at,last_checked_at,last_refresh_at,request_count,success_count,failure_count,last_error,created_at,updated_at";
const context = (source: CredentialSource, id: string) => "music-credential:" + source + ":" + id;
type Event = "create" | "edit" | "refresh" | "check" | "status";
type Result = "success" | "failure";
async function log(tx: DbTransaction, row: { id: string; source: CredentialSource }, event: Event, result: Result, now: number) {
  await tx.execute("INSERT INTO music_source_credential_logs(id,credential_id,source,event,result,summary,created_at) VALUES(?,?,?,?,?,?,?)",
    [randomUUID(), row.id, row.source, event, result, null, now]);
}
function validSource(source: string): asserts source is CredentialSource {
  if (source !== "kg" && source !== "wy" && source !== "qq") throw new Error("不支持的托管音源");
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

  list(source: CredentialSource): Promise<PublicCredential[]> {
    validSource(source);
    return this.db.query<PublicCredential>("SELECT " + fields + " FROM music_source_credentials WHERE source=? ORDER BY priority,id", [source]);
  }

  async read(id: string): Promise<PublicCredential | null> {
    return this.db.queryOne<PublicCredential>("SELECT " + fields + " FROM music_source_credentials WHERE id=?", [id]);
  }

  /** 仅内部代理和指定凭据维护流程调用，不能直接返回给管理路由。 */
  async readSecret(id: string): Promise<{ row: PublicCredential; cookie: string } | null> {
    const found = await this.db.queryOne<CredentialRow>("SELECT * FROM music_source_credentials WHERE id=?", [id]);
    if (!found) return null;
    const { cookie_encrypted, ...row } = found;
    return { row, cookie: decryptCredential(cookie_encrypted, context(row.source, row.id)) };
  }

  async create(input: { source: CredentialSource; name: string; cookie: string; priority?: number }): Promise<string> {
    validSource(input.source);
    const id = randomUUID(), now = Date.now(), name = validName(input.name);
    const priority = validPriority(input.priority ?? 0);
    const encrypted = encryptCredential(validateCookie(input.cookie), context(input.source, id));
    await this.db.transaction(async tx => {
      await tx.execute("INSERT INTO music_source_credentials(id,source,name,cookie_encrypted,enabled,status,priority,revision,request_count,success_count,failure_count,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
        [id, input.source, name, encrypted, 1, "pending", priority, 1, 0, 0, 0, now, now]);
      await log(tx, { id, source: input.source }, "create", "success", now);
    });
    return id;
  }

  /** 人工保存及后台刷新使用同一个 CAS，陈旧请求永远不能覆盖新凭据。 */
  async replaceCookie(id: string, expectedRevision: number, cookie: string, refreshed = false, fence?: TaskRow): Promise<boolean> {
    const row = await this.read(id);
    if (!row || row.revision !== expectedRevision) return false;
    const encrypted = encryptCredential(validateCookie(cookie), context(row.source, id)), now = Date.now();
    return this.db.transaction(async tx => {
      if (fence && !await tx.queryOne("SELECT id FROM scheduled_tasks WHERE id=? AND revision=? AND lease_owner=? AND lease_until>? AND status='running'" + (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [fence.id, fence.revision, fence.lease_owner, Date.now()])) return false;
      const result = await tx.execute(
        "UPDATE music_source_credentials SET cookie_encrypted=?,status=?,revision=revision+1,cooldown_until=NULL,last_error=NULL,updated_at=?,last_refresh_at=CASE WHEN ?=1 THEN ? ELSE last_refresh_at END WHERE id=? AND revision=?",
        [encrypted, refreshed ? "healthy" : "pending", now, refreshed ? 1 : 0, now, id, expectedRevision]);
      if (result.affectedRows !== 1) return false;
      await log(tx, row, refreshed ? "refresh" : "edit", "success", now);
      return true;
    });
  }

  async recordRefreshFailure(id: string, expectedRevision: number): Promise<void> {
    const row = await this.read(id);
    if (!row || row.revision !== expectedRevision) return;
    const now = Date.now();
    await this.db.transaction(async tx => {
      const result = await tx.execute("UPDATE music_source_credentials SET last_error=?,updated_at=? WHERE id=? AND revision=?", ["refresh_failed", now, id, expectedRevision]);
      if (result.affectedRows === 1) await log(tx, row, "refresh", "failure", now);
    });
  }

  async recordAttempt(id: string, expectedRevision: number, outcome: "success" | "failure" | "invalid" | "cooldown"): Promise<void> {
    const now = Date.now();
    const status = outcome === "success" ? "healthy" : outcome === "invalid" ? "invalid" : outcome === "cooldown" ? "cooldown" : null;
    await this.db.execute(
      "UPDATE music_source_credentials SET request_count=request_count+1,success_count=success_count+?,failure_count=failure_count+?,last_used_at=?,status=COALESCE(?,status),cooldown_until=CASE WHEN ? IS NULL THEN cooldown_until ELSE ? END,last_error=?,updated_at=? WHERE id=? AND revision=?",
      [outcome === "success" ? 1 : 0, outcome === "success" ? 0 : 1, now, status, status, outcome === "cooldown" ? now + 60000 : null, outcome === "success" ? null : outcome, now, id, expectedRevision]);
  }

  async updateAccount(id: string, expectedRevision: number, input: { name: string; enabled: boolean; priority: number }): Promise<boolean> {
    const row = await this.read(id);
    if (!row || row.revision !== expectedRevision) return false;
    const now = Date.now();
    return this.db.transaction(async tx => {
      const result = await tx.execute("UPDATE music_source_credentials SET name=?,enabled=?,priority=?,revision=revision+1,updated_at=? WHERE id=? AND revision=?",
        [validName(input.name), input.enabled ? 1 : 0, validPriority(input.priority), now, id, expectedRevision]);
      if (result.affectedRows !== 1) return false;
      await log(tx, row, "edit", "success", now);
      return true;
    });
  }
}
