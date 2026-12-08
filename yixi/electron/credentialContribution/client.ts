import { currentAuthAttempt } from "../account/accountIdentity";
import { getAccountSession, requestSystem } from "../system/systemClient";
import type { ContributionCapabilities, ContributionSession, ContributionStart, RewardPage } from "../../src/types/credentialContribution";

const ROOT = "/api/music-credentials";
function safeId(id: string) {
  if (typeof id !== "string" || !/^[a-zA-Z0-9_-]{1,64}$/.test(id)) throw new Error("授权编号无效");
  return encodeURIComponent(id);
}
async function request<T>(path: string, method: "GET" | "POST" | "DELETE" = "GET", body?: unknown): Promise<T> {
  const session = getAccountSession();
  if (!session.loggedIn || !session.token) throw new Error("请先登录 Pisa Music");
  const attempt = currentAuthAttempt();
  const result = await requestSystem<T>(ROOT + path, { method, token: session.token, body, recordFailure: false });
  if (attempt !== currentAuthAttempt() || getAccountSession().user.id !== session.user.id) {
    throw new Error("当前账号已变更，请重新操作");
  }
  if (!result.success || result.data == null) throw new Error(result.msg || "操作失败，请稍后重试");
  return result.data;
}

export const contributionClient = {
  capabilities: () => request<ContributionCapabilities>("/login/capabilities"),
  start(input: ContributionStart) {
    if (!input || !["kg", "wy", "qq"].includes(input.source) || !["qr", "sms"].includes(input.method)
      || input.consentAccepted !== true || typeof input.consentVersion !== "string") throw new Error("请阅读并同意授权说明");
    const body: ContributionStart = { source: input.source, method: input.method, consentVersion: input.consentVersion, consentAccepted: true };
    if (input.updateCredentialId !== undefined) { safeId(input.updateCredentialId); body.updateCredentialId = input.updateCredentialId; }
    return request<ContributionSession>("/login/sessions", "POST", body);
  },
  status: (id: string) => request<ContributionSession>("/login/sessions/" + safeId(id)),
  sendSms(id: string, phone: string) {
    if (typeof phone !== "string" || !/^1\d{10}$/.test(phone.trim())) throw new Error("请输入有效手机号");
    return request<ContributionSession>("/login/sessions/" + safeId(id) + "/sms/send", "POST", { phone: phone.trim() });
  },
  verifySms(id: string, code: string) {
    if (typeof code !== "string" || !/^\d{4,8}$/.test(code.trim())) throw new Error("请输入有效验证码");
    return request<ContributionSession>("/login/sessions/" + safeId(id) + "/sms/verify", "POST", { code: code.trim() });
  },
  cancel: (id: string) => request<ContributionSession | { canceled: boolean }>("/login/sessions/" + safeId(id), "DELETE"),
  rewards(offset: number) {
    const start = Number.isSafeInteger(offset) && offset >= 0 ? offset : 0;
    return request<RewardPage>("/rewards/history?offset=" + start + "&limit=20");
  },
};
