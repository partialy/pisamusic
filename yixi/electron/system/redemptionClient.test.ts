import { beforeEach, describe, expect, it, vi } from "vitest";
const mocks = vi.hoisted(() => ({
  session: vi.fn(), refresh: vi.fn(), request: vi.fn(), attempt: vi.fn(),
}));
vi.mock("./systemClient", () => ({
  getAccountSession: mocks.session, refreshAccountSession: mocks.refresh,
  requestSystem: mocks.request,
  unwrapResponse: (response: { code: number; data: unknown }) => {
    if (response.code !== 0) throw new Error("request failed");
    return response.data;
  },
}));
vi.mock("../account/accountIdentity", () => ({ currentAuthAttempt: mocks.attempt }));
import { redeemCode, getRedeemRule, getRedemptionHistory } from "./redemptionClient";
const reward = { rewardType: "extra", rewardAmount: 10 };
describe("redemption client", () => {
  beforeEach(() => {
    vi.resetAllMocks();
    mocks.session.mockReturnValue({ loggedIn: true, user: { id: "a" }, token: "old" });
    mocks.attempt.mockReturnValue(1);
  });
  it("normalizes and retries once with the refreshed account token", async () => {
    mocks.request.mockResolvedValueOnce({ code: 401 }).mockResolvedValueOnce({ code: 0, data: reward });
    mocks.refresh.mockImplementation(async () => {
      mocks.session.mockReturnValue({ loggedIn: true, user: { id: "a" }, token: "new" });
    });
    expect(await redeemCode(" abcd ")).toEqual(reward);
    expect(mocks.request).toHaveBeenNthCalledWith(1, "/api/redemption-codes/redeem", { method: "POST", body: { code: "ABCD" }, token: "old", recordFailure: false });
    expect(mocks.request).toHaveBeenNthCalledWith(2, "/api/redemption-codes/redeem", { method: "POST", body: { code: "ABCD" }, token: "new", recordFailure: false });
    expect(mocks.refresh).toHaveBeenCalledTimes(1);
  });
  it("rejects guests and invalid codes without a request", async () => {
    await expect(redeemCode("a")).rejects.toThrow();
    mocks.session.mockReturnValue({ loggedIn: false });
    await expect(redeemCode("ABCD")).rejects.toThrow();
    expect(mocks.request).not.toHaveBeenCalled();
  });
  it("rejects duplicate submissions and stale account results", async () => {
    let resolve!: (value: unknown) => void;
    mocks.request.mockReturnValue(new Promise(r => { resolve = r; }));
    const first = redeemCode("ABCD");
    await expect(redeemCode("EFGH")).rejects.toThrow();
    mocks.attempt.mockReturnValue(2);
    resolve({ code: 0, data: reward });
    await expect(first).rejects.toThrow();
    expect(mocks.request).toHaveBeenCalledTimes(1);
  });
  it("loads the current account history with normalized pagination and one 401 retry", async () => {
    const page = { list: [], total: 0, offset: 0, limit: 100, hasMore: false };
    mocks.request.mockResolvedValueOnce({ code: 401 }).mockResolvedValueOnce({ code: 0, data: page });
    mocks.refresh.mockImplementation(async () => {
      mocks.session.mockReturnValue({ loggedIn: true, user: { id: "a" }, token: "new" });
    });
    expect(await getRedemptionHistory(-1, 500)).toEqual(page);
    expect(mocks.request).toHaveBeenNthCalledWith(1, "/api/redemption-codes/history?offset=0&limit=100", { method: "GET", token: "old", recordFailure: false });
    expect(mocks.request).toHaveBeenNthCalledWith(2, "/api/redemption-codes/history?offset=0&limit=100", { method: "GET", token: "new", recordFailure: false });
  });
  it("never returns another account's late history response", async () => {
    let resolve!: (value: unknown) => void;
    mocks.request.mockReturnValue(new Promise(r => { resolve = r; }));
    const task = getRedemptionHistory();
    mocks.attempt.mockReturnValue(2);
    resolve({ code: 0, data: { list: [] } });
    await expect(task).rejects.toThrow();
    mocks.session.mockReturnValue({ loggedIn: false });
    await expect(getRedemptionHistory()).rejects.toThrow();
    expect(mocks.request).toHaveBeenCalledTimes(1);
  });
  it("loads only the public html rule without credentials", async () => {
    mocks.request.mockResolvedValueOnce({ code: 0, data: { id: "redeem_rule", type: "html", content: "<p>rule</p>" } })
      .mockResolvedValueOnce({ code: 0, data: { id: "other", type: "html", content: "wrong" } });
    expect(await getRedeemRule()).toBe("<p>rule</p>");
    expect(await getRedeemRule()).toBe("");
    expect(mocks.request).toHaveBeenCalledWith("/api/config/get?id=redeem_rule", { token: null, recordFailure: false });
  });
});
