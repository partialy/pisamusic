import { getAccountSession, refreshAccountSession, requestSystem, unwrapResponse } from "./systemClient";
import { currentAuthAttempt } from "../account/accountIdentity";
import { normalizeRedemptionCode, validRedemptionCode, type RedemptionResult, type RedemptionHistoryPage } from "../../src/types/redemption";

let submitting = false;

export async function redeemCode(raw: unknown): Promise<RedemptionResult> {
  if (submitting) throw new Error("正在兑换，请勿重复提交");
  submitting = true;
  try { return await redeemOnce(raw); }
  finally { submitting = false; }
}

async function redeemOnce(raw: unknown): Promise<RedemptionResult> {
  const code = normalizeRedemptionCode(raw);
  if (!validRedemptionCode(code)) throw new Error("兑换码格式不正确");
  const owner = getAccountSession();
  if (!owner.loggedIn) throw new Error("请先登录账号");
  const attempt = currentAuthAttempt();
  const current = () => {
    const session = getAccountSession();
    if (!session.loggedIn || session.user.id !== owner.user.id || currentAuthAttempt() !== attempt)
      throw new Error("账号状态已变更，请重新确认");
    return session;
  };
  const send = () => requestSystem<RedemptionResult>("/api/redemption-codes/redeem", {
    method: "POST", body: { code }, token: current().token, recordFailure: false,
  });
  let response = await send();
  current();
  if (response.code === 401) {
    await refreshAccountSession({ forceNetwork: true });
    current();
    response = await send();
    current();
  }
  return unwrapResponse(response);
}

export async function getRedemptionHistory(rawOffset: unknown = 0, rawLimit: unknown = 20): Promise<RedemptionHistoryPage> {
  const owner = getAccountSession();
  if (!owner.loggedIn) throw new Error("请先登录账号");
  const attempt = currentAuthAttempt();
  const current = () => {
    const session = getAccountSession();
    if (!session.loggedIn || session.user.id !== owner.user.id || currentAuthAttempt() !== attempt)
      throw new Error("账号状态已变更，请重新确认");
    return session;
  };
  const offset = typeof rawOffset === "number" && Number.isSafeInteger(rawOffset) ? Math.max(0, rawOffset) : 0;
  const limit = typeof rawLimit === "number" && Number.isSafeInteger(rawLimit) ? Math.max(1, Math.min(100, rawLimit)) : 20;
  const send = () => requestSystem<RedemptionHistoryPage>(`/api/redemption-codes/history?offset=${offset}&limit=${limit}`, {
    method: "GET", token: current().token, recordFailure: false,
  });
  let response = await send();
  current();
  if (response.code === 401) {
    await refreshAccountSession({ forceNetwork: true });
    current();
    response = await send();
    current();
  }
  return unwrapResponse(response);
}

export async function getRedeemRule(): Promise<string> {
  const item = unwrapResponse(await requestSystem<{ id: string; type: string; content: unknown }>(
    "/api/config/get?id=redeem_rule", { token: null, recordFailure: false },
  ));
  return item.id === "redeem_rule" && item.type === "html" && typeof item.content === "string" ? item.content : "";
}
