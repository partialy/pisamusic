import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import path from "node:path";
import test from "node:test";

process.env.DB_TYPE = "SQLITE";
process.env.PISA_APP_DB_PATH = path.resolve(__dirname, "../../data", `redemption-history-test-${randomUUID()}.db`);

test("个人兑换记录按账号隔离、稳定倒序、分页并脱敏", async () => {
  const { initializeDatabase } = await import("./appDb.js");
  const { getMyRedemptionHistory } = await import("../services/redemptionService.js");
  const { maskRedemptionHistoryCode } = await import("./redemptionStore.js");
  const db = await initializeDatabase();
  try {
    for (const [id, code] of [["a", "PISA1234562026"], ["b", "ABCD"], ["c", "OTHER2026"]]) {
      await db.execute("INSERT INTO redemption_codes (id, code, reward_type, reward_amount, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
        [id, code, "extra_downloads", 100, 1000, 1000]);
    }
    for (const [id, codeId, code, userId, rewardType, amount, at] of [
      ["01", "a", "PISA1234562026", "u1", "extra_downloads", 100, 2000],
      ["02", "b", "ABCD", "u1", "vip", 30, 2000],
      ["03", "c", "OTHER2026", "u2", "extra_downloads", 50, 3000],
    ] as const) {
      await db.execute("INSERT INTO redemption_logs (id, code_id, code, user_id, reward_type, reward_amount, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
        [id, codeId, code, userId, rewardType, amount, at]);
    }
    const first = await getMyRedemptionHistory("u1", { offset: 0, limit: 1, userId: "u2" });
    assert.equal(first.total, 2);
    assert.equal(first.hasMore, true);
    assert.deepEqual(first.list, [{ id: "02", code: "A****D", rewardType: "vip", rewardAmount: 30, createdAt: 2000 }]);
    const next = await getMyRedemptionHistory("u1", { offset: 1, limit: 1 });
    assert.equal(next.hasMore, false);
    assert.deepEqual(next.list, [{ id: "01", code: "PIS****026", rewardType: "extra_downloads", rewardAmount: 100, createdAt: 2000 }]);
    const other = await getMyRedemptionHistory("u2", {});
    assert.equal(other.total, 1);
    assert.equal(other.list[0].id, "03");
    assert.equal((await getMyRedemptionHistory("none", {})).total, 0);
    assert.equal((await getMyRedemptionHistory("u1", { offset: -10, limit: 500 })).limit, 100);
    await assert.rejects(() => getMyRedemptionHistory("", {}));
    assert.equal(maskRedemptionHistoryCode("ABCD"), "A****D");
    assert.equal(maskRedemptionHistoryCode("PISA123456782026"), "PISA****2026");
  } finally {
    await db.close();
  }
});
