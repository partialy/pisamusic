import type { ConceptVipAccount } from "../account/store";
import { ConceptVipDirectClient, deviceFromGuid } from "../api/directClient";
import {
  aesEncryptFixed,
  aesEncryptWithTempKey,
  LITE_T1_IV,
  LITE_T1_KEY,
  LITE_T2_IV,
  LITE_T2_KEY,
  LITE_TOKEN_IV,
  LITE_TOKEN_KEY,
  mergeSecuParams,
  randomTempKey,
  rsaEncryptNoPadding,
} from "../api/liteCrypto";
import { object } from "../api/response";
import type { RefreshStateRepository } from "./refreshStore";

export type TokenRefreshOutcome =
  | { status: "refreshed"; account: ConceptVipAccount }
  | { status: "unchanged"; account: ConceptVipAccount }
  | { status: "auth_expired"; reason: string }
  | { status: "transient_error"; reason: string }
  | { status: "conflict"; reason: string };

export type RefreshAccountAccess = {
  read(): ConceptVipAccount[];
  commit(account: ConceptVipAccount, expectedRevision?: string): ConceptVipAccount | undefined;
};

const INVALID_TOKENS = new Set(["null", "undefined"]);
const AUTH_EXPIRED_CODES = new Set([20001, 20017, 20018, 20019]);
const AUTH_EXPIRED_RE = /过期|失效|未登录|重新登录|token/;

function intField(obj: Record<string, unknown>, key: string): number | undefined {
  const v = obj[key];
  if (typeof v === "number" && Number.isFinite(v)) return Math.trunc(v);
  if (typeof v === "string" && /^-?\d+$/.test(v.trim())) return Number(v.trim());
  return undefined;
}

function textField(obj: Record<string, unknown>, key: string): string | undefined {
  const v = obj[key];
  if (typeof v === "string" && v.trim()) return v.trim();
  if (typeof v === "number" && Number.isFinite(v)) return String(v);
  return undefined;
}

function isValidToken(value: string): boolean {
  return !!value && !INVALID_TOKENS.has(value) && !/[;\x00-\x1f\x7f-\uffff]/.test(value);
}

/**
 * 概念版（3116/11440）Token 续票引擎：
 * - 直连官方 HTTPS /v5/login_by_token
 * - 强制保留原 dfid / mid / uuid / KUGOU_API_*
 * - CAS 原子提交，防止并发覆盖
 */
export class ConceptVipTokenRefresher {
  private readonly accounts: RefreshAccountAccess;
  private readonly client: ConceptVipDirectClient;
  private readonly refreshStore: RefreshStateRepository;
  private readonly clock: () => number;
  private readonly sleeper: (ms: number) => Promise<void>;
  private readonly tempKeyProvider: () => string;

  constructor(
    accounts: RefreshAccountAccess,
    client: ConceptVipDirectClient,
    refreshStore: RefreshStateRepository,
    clock = Date.now,
    sleeper: (ms: number) => Promise<void> = (ms) => new Promise((r) => setTimeout(r, ms)),
    tempKeyProvider = () => randomTempKey(16),
  ) {
    this.accounts = accounts;
    this.client = client;
    this.refreshStore = refreshStore;
    this.clock = clock;
    this.sleeper = sleeper;
    this.tempKeyProvider = tempKeyProvider;
  }

  async refresh(userid: string, signal?: AbortSignal): Promise<TokenRefreshOutcome> {
    const snapshot = this.accounts.read().find((a) => a.userid === userid);
    if (!snapshot) return { status: "conflict", reason: "账号不存在" };
    const guid = snapshot.extraCookieFields?.KUGOU_API_GUID?.trim();
    if (!guid) return { status: "conflict", reason: "设备信息缺失，请重新登录" };
    const mid =
      snapshot.extraCookieFields?.KUGOU_API_MID?.trim() ||
      snapshot.mid?.trim() ||
      deviceFromGuid(guid).mid;
    const device = {
      guid,
      mid,
      dfid: snapshot.dfid,
      dev: snapshot.extraCookieFields?.KUGOU_API_DEV,
    };

    const nowMs = this.clock();
    const tempKey = this.tempKeyProvider();
    const p3 = aesEncryptFixed(
      JSON.stringify({ clienttime: Math.floor(nowMs / 1000), token: snapshot.token }),
      LITE_TOKEN_KEY,
      LITE_TOKEN_IV,
    );
    const encParams = aesEncryptWithTempKey("{}", tempKey);
    const pkHex = rsaEncryptNoPadding(JSON.stringify({ clienttime_ms: nowMs, key: tempKey }));
    const mac = snapshot.extraCookieFields?.KUGOU_API_MAC ?? "";
    const dev = device.dev ?? "";
    const oldT1 = snapshot.extraCookieFields?.t1 ?? "";
    const t1 = aesEncryptFixed(oldT1 ? `${oldT1}|${nowMs}` : `|${nowMs}`, LITE_T1_KEY, LITE_T1_IV);
    const t2 = aesEncryptFixed(
      `${guid}|0f607264fc6318a92b9e13c65db7cd3c|${mac}|${dev}|${nowMs}`,
      LITE_T2_KEY,
      LITE_T2_IV,
    );
    const payload: Record<string, unknown> = {
      dfid: snapshot.dfid || "-",
      p3,
      plat: 1,
      t1,
      t2,
      t3: "MCwwLDAsMCwwLDAsMCwwLDA=",
      pk: pkHex,
      params: encParams,
      userid: snapshot.userid,
      clienttime_ms: nowMs,
    };
    if (dev) payload.dev = dev;

    const jsonBody = JSON.stringify(payload);
    let postResult;
    try {
      postResult = await this.client.post("tokenRefresh", device, jsonBody, {
        credential: { userid: snapshot.userid, token: snapshot.token },
        extraHeaders: { "x-router": "login.user.kugou.com" },
        signal,
      });
    } catch (e) {
      if (signal?.aborted) throw e;
      await this.sleeper(1500);
      try {
        postResult = await this.client.post("tokenRefresh", device, jsonBody, {
          credential: { userid: snapshot.userid, token: snapshot.token },
          extraHeaders: { "x-router": "login.user.kugou.com" },
          signal,
        });
      } catch (e2) {
        if (signal?.aborted) throw e2;
        this.refreshStore.recordTransientError(userid, this.clock());
        return { status: "transient_error", reason: "续票请求网络异常，已保留原凭据" };
      }
    }

    const resp = object(postResult.body) ?? {};
    const status = intField(resp, "status") ?? 0;
    const errCode = intField(resp, "error_code") ?? 0;
    const errMsg = textField(resp, "error_msg") ?? textField(resp, "msg") ?? "";
    if (status !== 1 || errCode !== 0) {
      if (AUTH_EXPIRED_CODES.has(errCode) || (status === 0 && AUTH_EXPIRED_RE.test(errMsg))) {
        this.refreshStore.recordAuthExpired(userid, this.clock());
        return { status: "auth_expired", reason: "登录凭据已失效，请重新登录" };
      }
      this.refreshStore.recordTransientError(userid, this.clock());
      return { status: "transient_error", reason: "续票暂未成功，已保留原凭据" };
    }

    const rawData = object(resp.data);
    if (!rawData) {
      this.refreshStore.recordTransientError(userid, this.clock());
      return { status: "transient_error", reason: "续票响应缺少数据，已保留原凭据" };
    }
    const data = mergeSecuParams(rawData, tempKey);
    const returnedUid = textField(data, "userid") ?? "";
    const newToken = textField(data, "token") ?? "";
    if (returnedUid !== snapshot.userid || !isValidToken(newToken)) {
      this.refreshStore.recordTransientError(userid, this.clock());
      return { status: "transient_error", reason: "续票返回账号或凭据异常，已保留原凭据" };
    }

    const updatedExtras: Record<string, string> = { ...(snapshot.extraCookieFields ?? {}) };
    for (const key of ["t1", "vip_type", "vip_token"]) {
      const v = data[key];
      if (typeof v === "string" || typeof v === "number") {
        const s = String(v);
        if (!INVALID_TOKENS.has(s)) updatedExtras[key] = s;
      }
    }
    const nextNickname = textField(data, "nickname");
    const candidate: ConceptVipAccount = {
      ...snapshot,
      token: newToken,
      nickname: nextNickname && !INVALID_TOKENS.has(nextNickname) ? nextNickname : snapshot.nickname,
      extraCookieFields: updatedExtras,
    };
    const committed = this.accounts.commit(candidate, snapshot.credentialRevision);
    if (!committed) {
      return { status: "conflict", reason: "账号状态已变更，跳过本次续票写入" };
    }

    const unchanged = newToken === snapshot.token;
    this.refreshStore.recordSuccess(userid, unchanged, this.clock());
    return unchanged
      ? { status: "unchanged", account: committed }
      : { status: "refreshed", account: committed };
  }
}
