import { randomUUID } from "node:crypto";
import type { SmsAccountCandidate } from "../conceptVip/auth/smsLogin";
import { createLocalKgLogin } from "../credentialContribution/localKgLogin";
import { onAccountIdentityChanged } from "../account/accountIdentity";
import { SessionCookieJar, resolveProxyEndpointSnapshot, type ProxyLoginSource } from "./proxyLoginTransport";
import {
  pollProxyQrLogin,
  sendProxySms,
  startProxyQrLogin,
  verifyProxySms,
  type ProxySourceSession,
} from "./proxySourceLogin";

export type UnifiedLoginSource = "kg" | "kg-lite" | "wy" | "qq";
export type UnifiedLoginMethod = "qr" | "sms";
export type UnifiedLoginPurpose = "third_party" | "firefly_contribution";

export type UnifiedLoginState =
  | "READY"
  | "WAIT_SCAN"
  | "WAIT_CONFIRM"
  | "SMS_SENT"
  | "SELECT_ACCOUNT"
  | "ACTION_REQUIRED"
  | "AUTHORIZED"
  | "EXPIRED"
  | "REJECTED"
  | "FAILED"
  | "CANCELLED";

export type PublicLoginSessionView = {
  sessionId: string;
  purpose: UnifiedLoginPurpose;
  source: UnifiedLoginSource;
  method: UnifiedLoginMethod;
  state: UnifiedLoginState;
  expiresAt: number;
  qrUrl?: string;
  qrImage?: string;
  candidates?: SmsAccountCandidate[];
  reason?: string;
  cooldownUntil?: number;
  accountId?: string;
  nickname?: string;
};

export type UnifiedAuthorizedCredential = {
  source: UnifiedLoginSource;
  accountId: string;
  cookie: string;
  nickname?: string;
  avatar?: string;
};

type InternalSession = {
  sessionId: string;
  purpose: UnifiedLoginPurpose;
  source: UnifiedLoginSource;
  method: UnifiedLoginMethod;
  generation: number;
  expiresAt: number;
  inFlight: boolean;
  abortController: AbortController;
  state: UnifiedLoginState;
  qrUrl?: string;
  qrImage?: string;
  candidates?: SmsAccountCandidate[];
  reason?: string;
  cooldownUntil?: number;
  authorized?: UnifiedAuthorizedCredential;
  kg?: {
    flow: ReturnType<typeof createLocalKgLogin>;
    qrKey?: string;
  };
  proxy?: ProxySourceSession;
};

const QR_TTL_MS = 180_000;
const SMS_TTL_MS = 300_000;

export class UnifiedLoginSessionManager {
  private sessions = new Map<string, InternalSession>();
  private generationCounter = 0;

  constructor() {
    onAccountIdentityChanged((event) => {
      if (event.kind === "identity") {
        this.cancelAll();
      }
    });
  }

  private isLive(s: InternalSession, generation: number): boolean {
    return (
      this.sessions.get(s.sessionId) === s &&
      s.generation === generation &&
      !s.abortController.signal.aborted &&
      Date.now() < s.expiresAt
    );
  }

  private assertLive(s: InternalSession, generation: number): void {
    if (!this.isLive(s, generation)) {
      throw new Error("登录会话已过期或已取消");
    }
  }

  private clearSensitive(s: InternalSession): void {
    s.abortController.abort();
    if (s.kg) {
      s.kg.flow.cancel();
      s.kg.qrKey = undefined;
    }
    if (s.proxy) {
      s.proxy.jar.clear();
      s.proxy.upstreamKey = undefined;
      s.proxy.qrImage = undefined;
      s.proxy.qrUrl = undefined;
      s.proxy.phone = undefined;
      s.proxy.authorized = undefined;
    }
    s.qrImage = undefined;
    s.qrUrl = undefined;
    s.candidates = undefined;
  }

  private toView(s: InternalSession): PublicLoginSessionView {
    const showQr = s.state === "WAIT_SCAN" || s.state === "WAIT_CONFIRM";
    return {
      sessionId: s.sessionId,
      purpose: s.purpose,
      source: s.source,
      method: s.method,
      state: s.state,
      expiresAt: s.expiresAt,
      qrUrl: showQr ? s.qrUrl : undefined,
      qrImage: showQr ? s.qrImage : undefined,
      candidates: s.state === "SELECT_ACCOUNT" ? s.candidates : undefined,
      reason: s.reason,
      cooldownUntil: s.cooldownUntil,
      accountId: s.state === "AUTHORIZED" ? s.authorized?.accountId : undefined,
      nickname: s.state === "AUTHORIZED" ? s.authorized?.nickname : undefined,
    };
  }

  private cancelByPurpose(purpose: UnifiedLoginPurpose): void {
    for (const [id, s] of this.sessions) {
      if (s.purpose === purpose) {
        s.state = "CANCELLED";
        this.clearSensitive(s);
        this.sessions.delete(id);
      }
    }
  }

  cancelAll(): void {
    for (const [id, s] of this.sessions) {
      s.state = "CANCELLED";
      this.clearSensitive(s);
      this.sessions.delete(id);
    }
  }

  async start(input: {
    purpose: UnifiedLoginPurpose;
    source: UnifiedLoginSource;
    method: UnifiedLoginMethod;
  }): Promise<PublicLoginSessionView> {
    this.cancelByPurpose(input.purpose);
    const generation = ++this.generationCounter;
    const sessionId = randomUUID();
    const ttl = input.method === "qr" ? QR_TTL_MS : SMS_TTL_MS;
    const s: InternalSession = {
      sessionId,
      purpose: input.purpose,
      source: input.source,
      method: input.method,
      generation,
      expiresAt: Date.now() + ttl,
      inFlight: true,
      abortController: new AbortController(),
      state: "READY",
    };

    if (input.source === "kg" || input.source === "kg-lite") {
      s.kg = { flow: createLocalKgLogin(input.source) };
    } else {
      const endpoint = await resolveProxyEndpointSnapshot(input.source as ProxyLoginSource);
      s.proxy = {
        source: input.source as ProxyLoginSource,
        method: input.method,
        endpoint,
        jar: new SessionCookieJar(),
        state: "READY",
        attempts: 0,
        expiresAt: s.expiresAt,
      };
    }

    this.sessions.set(sessionId, s);
    try {
      if (input.method === "qr") {
        if (s.kg) {
          const started = await s.kg.flow.qr.start();
          this.assertLive(s, generation);
          s.kg.qrKey = started.id;
          s.qrUrl = started.qrUrl;
          s.expiresAt = Math.min(s.expiresAt, started.expiresAt);
          s.state = "WAIT_SCAN";
        } else if (s.proxy) {
          await startProxyQrLogin(s.proxy, s.abortController.signal);
          this.assertLive(s, generation);
          s.qrImage = s.proxy.qrImage;
          s.qrUrl = s.proxy.qrUrl;
          s.state = s.proxy.state;
        }
      }
      return this.toView(s);
    } catch (error) {
      this.clearSensitive(s);
      this.sessions.delete(sessionId);
      throw error;
    } finally {
      s.inFlight = false;
    }
  }

  async poll(sessionId: string): Promise<PublicLoginSessionView> {
    const s = this.sessions.get(sessionId);
    if (!s) throw new Error("登录会话不存在或已结束");
    if (Date.now() >= s.expiresAt && s.state !== "AUTHORIZED") {
      s.state = "EXPIRED";
      this.clearSensitive(s);
      return this.toView(s);
    }
    if (s.inFlight || s.state === "AUTHORIZED" || s.state === "EXPIRED" || s.state === "REJECTED" || s.state === "FAILED") {
      return this.toView(s);
    }
    const generation = s.generation;
    s.inFlight = true;
    try {
      if (s.kg) {
        if (!s.kg.qrKey) throw new Error("二维码会话 key 缺失");
        const r = await s.kg.flow.qr.poll(s.kg.qrKey);
        this.assertLive(s, generation);
        if (r.state === "waiting" || r.state === "unknown") {
          s.state = "WAIT_SCAN";
        } else if (r.state === "confirming") {
          s.state = "WAIT_CONFIRM";
        } else if (r.state === "expired" || r.state === "cancelled") {
          s.state = "EXPIRED";
          this.clearSensitive(s);
        } else if (r.state === "completed") {
          const bound = await s.kg.flow.bind(() => this.assertLive(s, generation), s.abortController.signal);
          this.assertLive(s, generation);
          s.authorized = {
            source: s.source,
            accountId: bound.userid,
            cookie: bound.cookie,
            nickname: bound.nickname,
          };
          s.state = "AUTHORIZED";
        } else {
          s.state = "FAILED";
          s.reason = "扫码登录失败";
        }
      } else if (s.proxy) {
        await pollProxyQrLogin(s.proxy, s.abortController.signal);
        this.assertLive(s, generation);
        s.state = s.proxy.state;
        s.reason = s.proxy.reason;
        if (s.proxy.state === "AUTHORIZED" && s.proxy.authorized) {
          s.authorized = {
            source: s.source,
            accountId: s.proxy.authorized.accountId,
            cookie: s.proxy.authorized.cookie,
            nickname: s.proxy.authorized.nickname,
            avatar: s.proxy.authorized.avatar,
          };
        } else if (s.proxy.state === "EXPIRED" || s.proxy.state === "REJECTED" || s.proxy.state === "FAILED") {
          this.clearSensitive(s);
        }
      }
      return this.toView(s);
    } finally {
      s.inFlight = false;
    }
  }

  async sendSms(sessionId: string, phone: string): Promise<PublicLoginSessionView> {
    const s = this.sessions.get(sessionId);
    if (!s) throw new Error("登录会话不存在或已结束");
    this.assertLive(s, s.generation);
    if (s.method !== "sms") throw new Error("当前会话不是短信登录");
    if (s.inFlight) throw new Error("请求正在处理中，请稍候");
    const generation = s.generation;
    s.inFlight = true;
    try {
      if (s.kg) {
        const res = await s.kg.flow.sms.send(phone);
        this.assertLive(s, generation);
        if (res.state === "sent") {
          s.state = "SMS_SENT";
          s.cooldownUntil = res.cooldownUntil;
          s.reason = undefined;
        } else {
          s.state = "ACTION_REQUIRED";
          s.reason = res.message || "当前操作受限，请改用扫码登录";
        }
      } else if (s.proxy) {
        await sendProxySms(s.proxy, phone, s.abortController.signal);
        this.assertLive(s, generation);
        s.state = s.proxy.state;
        s.cooldownUntil = s.proxy.cooldownUntil;
        s.reason = s.proxy.reason;
      }
      return this.toView(s);
    } finally {
      s.inFlight = false;
    }
  }

  async verifySms(sessionId: string, code: string, selectedUserid?: string): Promise<PublicLoginSessionView> {
    const s = this.sessions.get(sessionId);
    if (!s) throw new Error("登录会话不存在或已结束");
    this.assertLive(s, s.generation);
    if (s.method !== "sms") throw new Error("当前会话不是短信登录");
    if (s.inFlight) throw new Error("请求正在处理中，请稍候");
    const generation = s.generation;
    s.inFlight = true;
    try {
      if (s.kg) {
        const res = await s.kg.flow.sms.verify(code, selectedUserid);
        this.assertLive(s, generation);
        if (res.state === "select_account") {
          s.candidates = res.candidates;
          s.state = "SELECT_ACCOUNT";
          s.reason = undefined;
        } else if (res.state === "completed") {
          const bound = await s.kg.flow.bind(() => this.assertLive(s, generation), s.abortController.signal);
          this.assertLive(s, generation);
          s.authorized = {
            source: s.source,
            accountId: bound.userid,
            cookie: bound.cookie,
            nickname: bound.nickname,
          };
          s.candidates = undefined;
          s.state = "AUTHORIZED";
          s.reason = undefined;
        } else {
          s.state = "ACTION_REQUIRED";
          s.reason = res.message || "验证码验证受限，请改用扫码登录";
        }
      } else if (s.proxy) {
        try {
          await verifyProxySms(s.proxy, code, s.abortController.signal);
          this.assertLive(s, generation);
          s.state = s.proxy.state;
          s.reason = s.proxy.reason;
          if (s.proxy.state === "AUTHORIZED" && s.proxy.authorized) {
            s.authorized = {
              source: s.source,
              accountId: s.proxy.authorized.accountId,
              cookie: s.proxy.authorized.cookie,
              nickname: s.proxy.authorized.nickname,
              avatar: s.proxy.authorized.avatar,
            };
          }
        } catch (error) {
          if (s.proxy) {
            s.state = s.proxy.state;
            s.reason = s.proxy.reason;
          }
          throw error;
        }
      }
      return this.toView(s);
    } finally {
      s.inFlight = false;
    }
  }

  consumeAuthorized(sessionId: string): UnifiedAuthorizedCredential {
    const s = this.sessions.get(sessionId);
    if (!s || s.state !== "AUTHORIZED" || !s.authorized) {
      throw new Error("登录尚未授权完成");
    }
    const result = { ...s.authorized };
    this.clearSensitive(s);
    this.sessions.delete(sessionId);
    return result;
  }

  cancel(sessionId: string): { canceled: true } {
    const s = this.sessions.get(sessionId);
    if (s) {
      s.state = "CANCELLED";
      this.clearSensitive(s);
      this.sessions.delete(sessionId);
    }
    return { canceled: true };
  }
}

export const unifiedLoginManager = new UnifiedLoginSessionManager();
