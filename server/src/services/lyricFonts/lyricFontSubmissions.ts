import { createHash } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import type { DbTransaction } from "../../db/core/types";
import * as store from "../../db/lyricFontStore";
import { LyricFontServiceError } from "./lyricFontServiceError";

type Result = { id: string };
export type FontSaveCommit = (write: (tx: DbTransaction) => Promise<Result>) => Promise<Result>;

function parseSubmissionId(value: unknown): string {
  if (typeof value !== "string" || !/^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/.test(value)) {
    throw new LyricFontServiceError("字体保存提交 ID 无效");
  }
  return value;
}

export async function readFontSaveStatus(rawId: unknown, owner: string) {
  const row = await store.fontSubmissionRow(parseSubmissionId(rawId));
  return row?.owner === owner && row.font_id
    ? { status: "saved" as const, fontId: row.font_id }
    : { status: "unconfirmed" as const };
}

export async function saveFontSubmission(
  input: Record<string, unknown>, owner: string, target: string, run: (commit: FontSaveCommit) => Promise<Result>,
): Promise<Result> {
  if (input.submissionId === undefined) return run(write => getAppDb().transaction(write));
  const id = parseSubmissionId(input.submissionId);
  const fields = Object.keys(input).filter(key => key !== "submissionId").sort().map(key => [key, input[key]]);
  const fingerprint = createHash("sha256").update(JSON.stringify([target, fields])).digest("hex");

  const validate = (row: store.LyricFontSubmissionRow) => {
    if (row.owner !== owner || row.fingerprint !== fingerprint) {
      throw new LyricFontServiceError("该提交 ID 已绑定其他保存内容", 409);
    }
  };
  const priorResult = async (db?: DbTransaction) => {
    const row = await store.fontSubmissionRow(id, db);
    if (!row) return null;
    validate(row);
    if (!row.font_id) return null;
    return (await store.fontRow(row.font_id, db)) ?? { id: row.font_id };
  };
  const prior = await priorResult();
  if (prior) return prior;

  try {
    return await run(write => getAppDb().transaction(async tx => {
      // 同一提交先锁回执，字体、对象引用和回执一并提交或回滚。
      const row = await store.reserveFontSubmission(tx, id, owner, fingerprint);
      if (!row) throw new Error("无法登记字体保存提交");
      validate(row);
      if (row.font_id) return (await store.fontRow(row.font_id, tx)) ?? { id: row.font_id };
      const result = await write(tx);
      await store.completeFontSubmission(tx, id, result.id);
      return result;
    }));
  } catch (error) {
    // 首次提交可能在重试校验上传会话期间完成。
    const saved = await priorResult();
    if (saved) return saved;
    throw error;
  }
}
