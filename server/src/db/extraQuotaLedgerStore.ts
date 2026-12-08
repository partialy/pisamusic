import { createHash, randomUUID } from "node:crypto";
import type { DbTransaction } from "./core/types";
import type { ExtraQuotaSourceType, SongDownloadSubjectType } from "./songDownloadStore";

type Operation = {
  subjectType: SongDownloadSubjectType; subjectKey: string; sourceType: ExtraQuotaSourceType;
  refId?: string; operationId?: string;
};
export function extraQuotaOperationKey(input: Operation): string {
  // 管理员每次提交和注销使用独立操作号；业务来源复用稳定引用。
  const reference = input.operationId || input.refId || randomUUID();
  return createHash("sha256").update(JSON.stringify([input.subjectType, input.subjectKey, input.sourceType, reference])).digest("hex");
}
export function findExtraQuotaOperation(tx: DbTransaction, key: string) {
  return tx.queryOne<{log_id: string}>("SELECT log_id FROM song_download_extra_log_meta WHERE operation_key=?" +
    (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [key]);
}
export async function appendExtraQuotaLog(tx: DbTransaction, input: Operation & {
  delta: number; balanceBefore: number; balanceAfter: number; nowMs: number;
  actor?: string; batchId?: string; remark?: string; operationKey?: string;
}) {
  if (!input.delta) return;
  if (![input.delta, input.balanceBefore, input.balanceAfter].every(Number.isSafeInteger) ||
      input.balanceBefore + input.delta !== input.balanceAfter || input.balanceAfter < 0 || input.balanceBefore < 0) {
    throw new Error("永久次数流水余额不一致");
  }
  // 调用方持有对应配额行锁；注销后仍保留序号，历史旧流水不伪造顺序。
  const last = await tx.queryOne<{sequence_no: number}>(
    "SELECT sequence_no FROM song_download_extra_log_meta WHERE subject_type=? AND subject_key=? ORDER BY sequence_no DESC LIMIT 1" +
    (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [input.subjectType, input.subjectKey]);
  const id = randomUUID();
  await tx.execute("INSERT INTO song_download_extra_logs (id,subject_type,subject_key,delta,balance_after,source_type,ref_id,remark,created_at) VALUES (?,?,?,?,?,?,?,?,?)",
    [id,input.subjectType,input.subjectKey,input.delta,input.balanceAfter,input.sourceType,input.refId ?? "",input.remark ?? "",input.nowMs]);
  await tx.execute("INSERT INTO song_download_extra_log_meta (log_id,subject_type,subject_key,sequence_no,operation_key,actor,batch_id,balance_before) VALUES (?,?,?,?,?,?,?,?)",
    [id,input.subjectType,input.subjectKey,Number(last?.sequence_no ?? 0)+1,input.operationKey ?? extraQuotaOperationKey(input),input.actor ?? "",input.batchId ?? "",input.balanceBefore]);
}
