import { createHash } from "node:crypto";
import type { DbTransaction } from "./core/types";

export function authScopeKey(scope: string, value: string): string {
  return createHash("sha256").update(scope + "\0" + value).digest("hex");
}

/** 固定顺序获取持久化锁；MySQL 写入锁行直到事务结束，SQLite 复用写事务。 */
export async function lockAuthScopes(tx: DbTransaction, keys: string[], now = Date.now()): Promise<void> {
  for (const key of [...new Set(keys)].sort()) {
    const sql = tx.dialect === "mysql"
      ? "INSERT INTO auth_guard_locks(scope_key,updated_at) VALUES (?,?) ON DUPLICATE KEY UPDATE updated_at=VALUES(updated_at)"
      : "INSERT INTO auth_guard_locks(scope_key,updated_at) VALUES (?,?) ON CONFLICT(scope_key) DO UPDATE SET updated_at=excluded.updated_at";
    await tx.execute(sql,[key,now]);
  }
}
