import { ADMIN_LOGIN_AUDIT_RETENTION_MS } from "../db/adminLoginAuditStore";
import { getAppDb } from "../db/appDb";

/** 复用每日维护任务；注册历史不参与回收。 */
export async function cleanupAuthGuardHistory(now=Date.now()): Promise<void> {
  const cutoff=now-86_400_000;
  const db=getAppDb();
  await db.execute("DELETE FROM verification_rate_limit_events WHERE created_at<?",[cutoff]);
  await db.execute("DELETE FROM device_proof_consumed WHERE expires_at<?",[now]);
  await db.execute("DELETE FROM auth_verification_challenges WHERE expires_at<?",[cutoff]);
  await db.execute("DELETE FROM auth_guard_locks WHERE updated_at<?",[cutoff]);
  await db.execute("DELETE FROM user_device_audit_logs WHERE created_at<?",[now-90*86_400_000]);
  await db.execute("DELETE FROM admin_login_audit_logs WHERE created_at<?",[now-ADMIN_LOGIN_AUDIT_RETENTION_MS]);
}