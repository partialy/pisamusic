import test from "node:test";
import assert from "node:assert/strict";
import {
  applyFaqBatchResult,
  batchBytes,
  clearFaqBatchSession,
  FAQ_BATCH_MAX_BYTES,
  newFaqBatchDraft,
  readFaqBatchSession,
  splitFaqBatches,
  storeFaqBatchSession,
  textToFaqPmDoc,
} from "./faqBatch";
import type { FaqBatchResult, FaqBatchRow } from "../types/faq";

test("按数量和 UTF-8 实际请求体切批，顺序和 UUID 不变", () => {
  const items = Array.from({ length: 99 }, (_, i) => newFaqBatchDraft({ title: "问题" + i, content: textToFaqPmDoc("正文") }));
  for (const length of [1, 5, 6, 99]) {
    const batches = splitFaqBatches(items.slice(0, length));
    assert.equal(batches.length, Math.ceil(length / 5));
    assert.deepEqual(batches.flat(), items.slice(0, length));
  }
  const big = Array.from({ length: 5 }, () => newFaqBatchDraft({ content: textToFaqPmDoc("中".repeat(60000)) }));
  const split = splitFaqBatches(big);
  assert.ok(split.length > 1);
  assert.ok(split.every((b) => batchBytes(b) <= FAQ_BATCH_MAX_BYTES));
  assert.deepEqual(split.flat(), big);
  assert.throws(() => splitFaqBatches([newFaqBatchDraft({ content: textToFaqPmDoc("中".repeat(200000)) })]), /单条/);
  assert.equal(splitFaqBatches(items.slice(0, 5), 1).length, 5);
});

test("逐项结果映射，已保存、失败、待确认及冲突状态", () => {
  const rows: FaqBatchRow[] = Array.from({ length: 5 }, () => ({ draft: newFaqBatchDraft(), status: "pending", message: "" }));
  const items = rows.map((r) => r.draft);
  const result: FaqBatchResult = {
    total: 5,
    succeeded: 2,
    failed: 3,
    results: [
      { id: items[0]!.id, index: 0, status: "created", updatedAt: 1 },
      { id: items[1]!.id, index: 1, status: "already_saved", updatedAt: 2 },
      { id: items[2]!.id, index: 2, status: "failed", code: 400, message: "正文错误" },
      { id: items[3]!.id, index: 3, status: "failed", code: 500, message: "待核对" },
      { id: items[4]!.id, index: 4, status: "failed", code: 409, message: "冲突" },
    ],
  };
  assert.deepEqual(
    applyFaqBatchResult(rows, items, result).map((r) => r.status),
    ["saved", "saved", "failed", "uncertain", "conflict"],
  );
  assert.throws(() => applyFaqBatchResult(rows, items, { ...result, results: result.results.slice(1) }), /不完整/);
  assert.throws(() => applyFaqBatchResult(rows, items, { ...result, results: [result.results[0]!, ...result.results.slice(0, 4)] }), /不一致/);
  assert.throws(() => applyFaqBatchResult(rows, items, { ...result, succeeded: 3 }), /统计/);
});

test("标签页恢复仅限同一安装实例，保留待确认 UUID 和内容", () => {
  const data = new Map<string, string>();
  const old = Object.getOwnPropertyDescriptor(globalThis, "sessionStorage");
  Object.defineProperty(globalThis, "sessionStorage", {
    configurable: true,
    value: {
      getItem: (key: string) => data.get(key) ?? null,
      setItem: (key: string, value: string) => data.set(key, value),
      removeItem: (key: string) => data.delete(key),
    },
  });
  try {
    data.set("pisa-admin-installation", "test-installation");
    const row: FaqBatchRow = {
      draft: newFaqBatchDraft({ title: "原问题", content: textToFaqPmDoc("原内容") }),
      status: "uncertain",
      message: "待确认",
    };
    assert.equal(storeFaqBatchSession({ mode: "import", rows: [row] }), true);
    assert.deepEqual(readFaqBatchSession()?.rows, [row]);
    data.set("pisa-admin-installation", "another-installation");
    assert.equal(readFaqBatchSession(), null);
    data.set("pisa-admin-installation", "test-installation");
    assert.equal(readFaqBatchSession(), null);
    clearFaqBatchSession();
  } finally {
    if (old) Object.defineProperty(globalThis, "sessionStorage", old);
    else Reflect.deleteProperty(globalThis, "sessionStorage");
  }
});
