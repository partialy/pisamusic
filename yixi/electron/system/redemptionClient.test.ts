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
import { redeemCode, getRedeemRule } from "./redemptionClient";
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
  it("loads only the public html rule without credentials", async () => {
    mocks.request.mockResolvedValueOnce({ code: 0, data: { id: "redeem_rule", type: "html", content: "<p>rule</p>" } })
      .mockResolvedValueOnce({ code: 0, data: { id: "other", type: "html", content: "wrong" } });
    expect(await getRedeemRule()).toBe("<p>rule</p>");
    expect(await getRedeemRule()).toBe("");
    expect(mocks.request).toHaveBeenCalledWith("/api/config/get?id=redeem_rule", { token: null, recordFailure: false });
  });
});
