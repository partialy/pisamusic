import { randomUUID } from "node:crypto";
import type { ConceptVipAccount } from "../account/store";
import { ConceptVipDirectClient, deviceFromGuid, type DirectDevice } from "../api/directClient";
import {
  aesEncryptFixed,
  aesEncryptWithTempKey,
  LITE_T1_IV,
  LITE_T1_KEY,
  LITE_T2_IV,
  LITE_T2_KEY,
  mergeSecuParams,
  randomTempKey,
  rsaEncryptNoPadding,
  signParamsKey,
} from "../api/liteCrypto";
import { object } from "../api/response";

export type SmsAccountCandidate = { userid: string; nickname: string };

export type SmsSendResult =
  | { state: "sent"; maskedMobile: string; cooldownUntil: number }
  | { state: "risk_control"; message: string };

export type SmsVerifyResult =
  | { state: "completed"; userid: string; hasDeviceBinding: boolean; committedRevision?: string }
  | { state: "select_account"; candidates: SmsAccountCandidate[] }
  | { state: "risk_control"; message: string };

export type SmsAccountAccess = {
  read(): ConceptVipAccount[];
  commit(account: ConceptVipAccount, expectedRevision?: string): ConceptVipAccount | undefined;
};

type SmsSession = {
  mobile: string;
  device: DirectDevice;
  target?: ConceptVipAccount;
  expectedRevision?: string;
  cooldownUntil: number;
  candidateUids?: string[];
};

const MOBILE_RE = /^1[3-9]\d{9}$/;
const CODE_RE = /^\d{4,8}$/;
const UID_RE = /^[1-9]\d{0,29}$/;
const DFID_RE = /^[a-zA-Z0-9_-]{8,64}$/;
const RISK_ERROR_CODES = new Set([20028, 20029, 20030]);
const RISK_MSG_RE = /滑块|安全验证|图形|验证码校验|风控/;
const RATE_LIMIT_RE = /频繁|稍后|60\s*秒|上限|次数/;
const COOLDOWN_MS = 60_000;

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

function isRiskControl(body: Record<string, unknown>, ssaCode?: string): boolean {
  if (ssaCode) return true;
  const code = intField(body, "error_code") ?? 0;
  if (RISK_ERROR_CODES.has(code)) return true;
  const msg = textField(body, "error_msg") ?? textField(body, "msg") ?? "";
  return RISK_MSG_RE.test(msg);
}

function parseCandidates(data?: Record<string, unknown>): SmsAccountCandidate[] {
  if (!data) return [];
  const rawList =
    (["userid_list", "list", "accounts", "users"]
      .map((k) => data[k])
      .find((v) => Array.isArray(v)) as unknown[] | undefined) ?? [];
  const seen = new Set<string>();
  const out: SmsAccountCandidate[] = [];
  for (const item of rawList) {
    if (typeof item === "string" || typeof item === "number") {
      const uid = String(item).trim();
      if (UID_RE.test(uid) && !seen.has(uid)) {
        seen.add(uid);
        out.push({ userid: uid, nickname: "" });
      }
      continue;
    }
    const obj = object(item);
    if (!obj) continue;
    const uid = textField(obj, "userid") ?? "";
    if (!UID_RE.test(uid) || seen.has(uid)) continue;
    seen.add(uid);
    const nickname = textField(obj, "nickname") ?? textField(obj, "username") ?? "";
    out.push({ userid: uid, nickname });
  }
  return out;
}

function maskMobile(mobile: string): string {
  return mobile.length === 11 ? `${mobile.slice(0, 3)}****${mobile.slice(7)}` : "***";
}

function formatProtocolMobile(mobile: string): string {
  return `${mobile.slice(0, 2)}*****${mobile.slice(10, 11)}`;
}

/**
 * 概念版（3116/11440）短信验证码登录状态机。
 * 手机号、验证码仅保留于内存会话，完成或取消后立即清零，绝不落盘或写入日志/异常。
 */
export class ConceptVipSmsLogin {
  private readonly accounts: SmsAccountAccess;
  private readonly client: ConceptVipDirectClient;
  private readonly clock: () => number;
  private readonly tempKeyProvider: () => string;
  private busy = false;
  private session?: SmsSession;
  private generation = 0;

  constructor(
    accounts: SmsAccountAccess,
    client = new ConceptVipDirectClient(),
    clock = Date.now,
    tempKeyProvider = () => randomTempKey(16),
  ) {
    this.accounts = accounts;
    this.client = client;
    this.clock = clock;
    this.tempKeyProvider = tempKeyProvider;
  }

  private buildDevice(target?: ConceptVipAccount): DirectDevice {
    const fields = target?.extraCookieFields ?? {};
    const guid = fields.KUGOU_API_GUID || randomUUID();
    const base = deviceFromGuid(guid);
    return {
      guid: base.guid,
      mid: fields.KUGOU_API_MID || target?.mid || base.mid,
      dfid: target?.dfid,
      dev: fields.KUGOU_API_DEV,
    };
  }

  async send(rawMobile: string, targetUserid?: string, expectedRevision?: string): Promise<SmsSendResult> {
    const mobile = rawMobile.trim();
    if (!MOBILE_RE.test(mobile)) throw new Error("请输入正确的 11 位手机号");
    if (this.busy) throw new Error("短信请求处理中，请稍候");
    const now = this.clock();
    if (this.session && this.session.cooldownUntil > now) {
      const left = Math.max(1, Math.ceil((this.session.cooldownUntil - now) / 1000));
      throw new Error(`请等待 ${left} 秒后再重新获取验证码`);
    }
    const target = targetUserid
      ? this.accounts.read().find((a) => a.userid === targetUserid)
      : undefined;
    if (targetUserid && !target) throw new Error("账号不存在");
    if (expectedRevision !== undefined && target?.credentialRevision !== expectedRevision) {
      throw new Error("本地账号已变更");
    }
    const device =
      this.session && this.session.target?.userid === targetUserid
        ? this.session.device
        : this.buildDevice(target);
    const existingCooldown = this.session?.cooldownUntil ?? 0;
    const generation=this.generation;

    this.busy = true;
    try {
      const jsonBody = JSON.stringify({ businessid: 5, mobile, plat: 3 });
      const res = await this.client.post("smsSend", device, jsonBody, {
        extraHeaders: { "x-router": "login.user.kugou.com" },
      });
      const body = object(res.body) ?? {};
      if (isRiskControl(body, res.ssaCode)) {
        return { state: "risk_control", message: "当前环境触发官方安全风控，请切换扫码登录" };
      }
      const status = intField(body, "status") ?? 0;
      const errCode = intField(body, "error_code") ?? 0;
      if (status !== 1 || errCode !== 0) {
        const msg = textField(body, "error_msg") ?? textField(body, "msg");
        if (msg && RATE_LIMIT_RE.test(msg)) {
          throw new Error("验证码发送过于频繁，请稍后再试");
        }
        throw new Error("验证码发送失败，请稍后重试");
      }
      if(generation!==this.generation)throw Error("登录已取消");
      const cooldownUntil = Math.max(existingCooldown, this.clock() + COOLDOWN_MS);
      if (this.session) this.session.mobile = "";
      this.session = { mobile, device, target, expectedRevision, cooldownUntil };
      return { state: "sent", maskedMobile: maskMobile(mobile), cooldownUntil };
    } finally {
      this.busy = false;
    }
  }

  async verify(rawCode: string, selectedUserid?: string): Promise<SmsVerifyResult> {
    const code = rawCode.trim();
    if (!CODE_RE.test(code)) throw new Error("请输入有效的短信验证码");
    if (selectedUserid !== undefined && !UID_RE.test(selectedUserid)) {
      throw new Error("所选账号标识无效");
    }
    if (this.busy) throw new Error("登录请求处理中，请稍候");
    const active = this.session;
    if (!active || !MOBILE_RE.test(active.mobile)) throw new Error("请先获取短信验证码");
    if(selectedUserid && !active.target && !active.candidateUids?.includes(selectedUserid))throw Error("请选择本次登录返回的账号");
    if (active.target && selectedUserid && selectedUserid !== active.target.userid) {
      throw new Error("所选账号与当前重登目标不一致");
    }

    this.busy = true;
    try {
      const nowMs = this.clock();
      const tempKey = this.tempKeyProvider();
      const encParams = aesEncryptWithTempKey(JSON.stringify({ mobile: active.mobile, code }), tempKey);
      const profile=this.client.profile;
      const pkHex = rsaEncryptNoPadding(JSON.stringify({ clienttime_ms: nowMs, key: tempKey }),profile.source).toUpperCase();
      const mac = active.target?.extraCookieFields?.KUGOU_API_MAC ?? "";
      const dev = active.device.dev ?? "";
      const t1 = aesEncryptFixed(`|${nowMs}`, LITE_T1_KEY, LITE_T1_IV);
      const t2 = aesEncryptFixed(
        `${active.device.guid}|0f607264fc6318a92b9e13c65db7cd3c|${mac}|${dev}|${nowMs}`,
        LITE_T2_KEY,
        LITE_T2_IV,
      );
      const payload: Record<string, unknown> = {
        plat: 1,
        support_multi: 1,
        ...(profile.isLite?{t1,t2,dfid:active.device.dfid||"-",gitversion:"5f0b7c4"}:{t1:0,t2:0,t3:"MCwwLDAsMCwwLDAsMCwwLDA="}),
        clienttime_ms: nowMs,
        mobile: formatProtocolMobile(active.mobile),
        key: signParamsKey(nowMs,profile),
        pk: pkHex,
        params: encParams,
      };
      if (profile.isLite && dev) payload.dev = dev;
      const targetUid = selectedUserid ?? active.target?.userid;
      if (targetUid) payload.userid = targetUid;

      const res = await this.client.post("smsLogin", active.device, JSON.stringify(payload), {
        extraHeaders: {
          "support-calm": "1",
          "user-agent": "Android16-1070-11440-130-0-LOGIN-wifi",
        },
      });
      const body = object(res.body) ?? {};
      if (isRiskControl(body, res.ssaCode)) {
        return { state: "risk_control", message: "当前环境触发官方安全风控，请切换扫码登录" };
      }
      const errCode = intField(body, "error_code") ?? 0;
      const rawData = object(body.data);
      if (errCode === 34175) {
        const candidates = parseCandidates(rawData);
        if (candidates.length > 0 && !active.target) {
          if(this.session!==active)throw Error("登录已取消");
          active.candidateUids=candidates.map(a=>a.userid);
          return { state: "select_account", candidates };
        }
        throw new Error("该手机号绑定了多个酷狗账号，请使用扫码登录");
      }
      const status = intField(body, "status") ?? 0;
      if (status !== 1 || errCode !== 0 || !rawData) {
        throw new Error("短信验证码错误或已失效，请重新验证");
      }
      const data = mergeSecuParams(rawData, tempKey);
      const uid = textField(data, "userid") ?? "";
      const token = textField(data, "token") ?? "";
      if (
        !UID_RE.test(uid) ||
        !token ||
        token === "null" ||
        token === "undefined" ||
        /[;\x00-\x1f\x7f-\uffff]/.test(token)
      ) {
        throw new Error("登录响应缺少有效凭据");
      }
      const rawDfid = textField(data, "dfid");
      const dfid = rawDfid && DFID_RE.test(rawDfid) ? rawDfid : undefined;
      const nickname = textField(data, "nickname") ?? "";
      const extras: Record<string, string> = {};
      for (const key of ["vip_type", "vip_token", "t1"]) {
        const v = data[key];
        if (typeof v === "string" || typeof v === "number") extras[key] = String(v);
      }
      extras.KUGOU_API_GUID = active.device.guid;
      extras.KUGOU_API_MID = active.device.mid;

      if(selectedUserid && selectedUserid!==uid)throw Error("登录账号与所选账号不一致");
      const current = this.accounts.read().find((a) => a.userid === uid);
      const target = active.target;
      if (target && (target.userid !== uid || current?.credentialRevision !== target.credentialRevision)) {
        throw new Error("登录账号与目标账号不一致或状态已变更");
      }
      if (!target && current) {
        throw new Error("账号已存在，请从对应账号重新登录");
      }

      const candidate: ConceptVipAccount = {
        userid: uid,
        token,
        dfid: dfid ?? target?.dfid,
        mid: active.device.mid,
        uuid: target?.uuid,
        nickname: nickname || target?.nickname || "",
        extraCookieFields: extras,
        autoCheckinEnabled: target?.autoCheckinEnabled ?? false,
        credentialRevision: randomUUID(),
      };
      if(this.session !== active) throw new Error("登录已取消");
      const committed = this.accounts.commit(candidate, target?.credentialRevision);
      if (!committed || this.session !== active) throw new Error("账号已变更，请重新登录");
      active.mobile = "";
      this.session = undefined;
      return {
        state: "completed",
        userid: committed.userid,
        hasDeviceBinding: Boolean(committed.dfid),
        committedRevision: committed.credentialRevision,
      };
    } finally {
      this.busy = false;
    }
  }

  cancel(): void {
    this.generation++;
    if (this.session) {
      this.session.mobile = "";
      this.session = undefined;
    }
  }
}
