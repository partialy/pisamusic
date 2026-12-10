import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";

export type MusicDownloadPlanRow = { manifest_json: string; issued_json: string; created_at: number };

export async function insertMusicDownloadPlan(key: string, manifest: string): Promise<void> {
  const db = getAppDb();
  const insert = db.dialect === "mysql"
    ? "INSERT INTO music_download_plans (plan_key,manifest_json,issued_json,created_at) VALUES (?,?,?,?) ON DUPLICATE KEY UPDATE plan_key=plan_key"
    : "INSERT INTO music_download_plans (plan_key,manifest_json,issued_json,created_at) VALUES (?,?,?,?) ON CONFLICT(plan_key) DO NOTHING";
  await db.execute(insert, [key, manifest, "{}", Date.now()]);
}

export function readMusicDownloadPlan(key: string, tx?: DbTransaction) {
  const db = tx ?? getAppDb();
  const locked = tx && db.dialect === "mysql" ? " FOR UPDATE" : "";
  return db.queryOne<MusicDownloadPlanRow>(
    "SELECT manifest_json,issued_json,created_at FROM music_download_plans WHERE plan_key=?" + locked, [key],
  );
}

export async function issueMusicDownloadTask(tx: DbTransaction, key: string, issued: Record<string, string | import("../services/musicLinks/downloadFallback/protocol").IssuedDownloadV3>): Promise<void> {
  await tx.execute("UPDATE music_download_plans SET issued_json=? WHERE plan_key=?", [JSON.stringify(issued), key]);
}
