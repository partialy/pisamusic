import { createHash } from "node:crypto";
import { businessDay } from "../schedule/policy";
import { deviceFromGuid } from "./directClient";
import {
  LITE_ANDROID_SALT,
  LITE_APPID,
  LITE_CLIENT_VERSION,
  md5Hex,
  rsaEncryptNoPadding,
} from "./liteCrypto";

export { md5Hex, rsaEncryptNoPadding };

/**
 * KLAUTO 官方直连领取协议（概念版 KL 3116/11440 签名族）。
 * 复用概念版登录与续票同款签名盐、RSA 公钥及设备标识，直连酷狗官方接口，不经过 Pisa Server。
 */
export type CheckinCred = {
  userid: string;
  token: string;
  dfid?: string;
  mid?: string;
};

export type CheckinSignType = "android" | "register";

export const CHECKIN_CONFIG = {
  APPID: LITE_APPID,
  CLIENTVER: LITE_CLIENT_VERSION,
  GATEWAY: "https://gateway.kugou.com",
  USERSERVICE: "https://userservice.kugou.com",
  KUGOU_VIP: "https://kugouvip.kugou.com",
  UA_DEFAULT: "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi",
  UA_LISTEN_SONG: "Android13-1070-10566-201-0-ReportPlaySongToServerProtocol-wifi",
  MIX_SONG_ID: 666075191,
  AD_ID: 12307537187,
  RECEIVE_VIP_SOURCE_ID: "90139",
} as const;

const REGISTER_SECRET = "1014";

const ALLOWED_ORIGINS = new Set<string>([
  CHECKIN_CONFIG.GATEWAY,
  CHECKIN_CONFIG.USERSERVICE,
  CHECKIN_CONFIG.KUGOU_VIP,
]);

export function signAndroid(params: Record<string, string>, data = ""): string {
  const canonical = Object.keys(params)
    .sort()
    .map((key) => `${key}=${params[key]}`)
    .join("");
  return md5Hex(LITE_ANDROID_SALT + canonical + data + LITE_ANDROID_SALT);
}

export function signRegister(params: Record<string, string>): string {
  const canonical = Object.values(params).sort().join("");
  return md5Hex(REGISTER_SECRET + canonical + REGISTER_SECRET);
}

export type CheckinRequestSpec = {
  method: "GET" | "POST";
  baseUrl: string;
  path: string;
  extraParams?: Record<string, string>;
  body?: string;
  bodyMediaType?: string;
  signType?: CheckinSignType;
  cred: CheckinCred;
  headers?: Record<string, string>;
  userAgent?: string;
};

export function buildCheckinRequest(spec: CheckinRequestSpec, nowMillis: number) {
  if (!ALLOWED_ORIGINS.has(spec.baseUrl)) throw new Error("不允许的请求域名");
  const dfid = spec.cred.dfid?.trim() ? spec.cred.dfid.trim() : "-";
  const mid = spec.cred.mid?.trim() ? spec.cred.mid.trim() : deviceFromGuid(dfid).mid;
  const uuid = "-";
  const clienttime = String(Math.floor(nowMillis / 1000));

  const params: Record<string, string> = {
    dfid,
    mid,
    uuid,
    appid: CHECKIN_CONFIG.APPID,
    clientver: CHECKIN_CONFIG.CLIENTVER,
    userid: spec.cred.userid?.trim() ? spec.cred.userid.trim() : "0",
    clienttime,
  };
  if (spec.cred.token?.trim()) params.token = spec.cred.token.trim();
  if (spec.extraParams) Object.assign(params, spec.extraParams);

  const signType = spec.signType ?? "android";
  params.signature =
    signType === "register"
      ? signRegister(params)
      : signAndroid(params, spec.body ?? "");

  const url = new URL(spec.path, spec.baseUrl);
  for (const [k, v] of Object.entries(params)) {
    url.searchParams.set(k, v);
  }

  const headers: Record<string, string> = {
    dfid,
    clienttime,
    mid,
    "kg-rc": "1",
    "kg-thash": "5d816a0",
    "kg-rec": "1",
    "kg-rf": "B9EDA08A64250DEFFBCADDEE00F8F25F",
    "cache-control": "no-store",
    accept: "application/json",
    "user-agent": spec.userAgent ?? CHECKIN_CONFIG.UA_DEFAULT,
    ...(spec.headers ?? {}),
  };
  if (spec.method === "POST") {
    headers["content-type"] = spec.bodyMediaType ?? "application/json; charset=utf-8";
  }

  return {
    method: spec.method,
    url,
    headers,
    body: spec.method === "POST" ? (spec.body ?? "") : undefined,
  };
}

export type JsonRecord = Record<string, unknown>;

export interface ConceptVipCheckinGateway {
  registerDev(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord>;
  getMyInfo(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord>;
  reportListenSong(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord>;
  adPlayReport(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord>;
  getUnionVip(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord>;
  receiveVipListenSong(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord>;
  upgradeVipReward(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord>;
  getMonthVipRecord(cred: CheckinCred, month?: string, signal?: AbortSignal): Promise<JsonRecord>;
}

async function readBoundedJson(response: Response): Promise<JsonRecord> {
  if (!response.body) return {};
  const reader = response.body.getReader();
  const chunks: Uint8Array[] = [];
  let bytes = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      bytes += value.byteLength;
      if (bytes > 512 * 1024) throw new Error("上游响应过大");
      chunks.push(value);
    }
    const text = Buffer.concat(chunks).toString("utf8").trim();
    if (!text) return {};
    const parsed: unknown = JSON.parse(text);
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      throw new Error("官方接口响应格式异常");
    }
    return parsed as JsonRecord;
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

export function abortableSleep(ms: number, signal?: AbortSignal): Promise<void> {
  if (ms <= 0) return Promise.resolve();
  signal?.throwIfAborted();
  return new Promise((resolve, reject) => {
    const onAbort = () => {
      clearTimeout(timer);
      reject(signal?.reason ?? new DOMException("Aborted", "AbortError"));
    };
    const timer = setTimeout(() => {
      signal?.removeEventListener("abort", onAbort);
      resolve();
    }, ms);
    signal?.addEventListener("abort", onAbort, { once: true });
  });
}

export class ConceptVipCheckinApi implements ConceptVipCheckinGateway {
  private readonly fetcher: typeof fetch;
  private readonly clock: () => number;
  private readonly sleeper: (ms: number, signal?: AbortSignal) => Promise<void>;

  constructor(
    fetcher: typeof fetch = fetch,
    clock: () => number = Date.now,
    sleeper: (ms: number, signal?: AbortSignal) => Promise<void> = abortableSleep,
  ) {
    this.fetcher = fetcher;
    this.clock = clock;
    this.sleeper = sleeper;
  }

  private async execute(spec: CheckinRequestSpec, signal?: AbortSignal): Promise<JsonRecord> {
    let lastError: unknown;
    for (let attempt = 0; attempt < 3; attempt++) {
      signal?.throwIfAborted();
      try {
        return await this.executeOnce(spec, signal);
      } catch (err) {
        if (signal?.aborted) throw err;
        lastError = err;
        if (attempt < 2) {
          await this.sleeper(1000 * (1 << attempt), signal);
        }
      }
    }
    if (lastError instanceof Error && /^HTTP \d+$/.test(lastError.message)) {
      throw lastError;
    }
    throw new Error("官方接口请求失败");
  }

  private async executeOnce(spec: CheckinRequestSpec, signal?: AbortSignal): Promise<JsonRecord> {
    const req = buildCheckinRequest(spec, this.clock());
    const timeout = AbortSignal.timeout(20_000);
    const combined = signal ? AbortSignal.any([timeout, signal]) : timeout;
    const response = await this.fetcher(req.url, {
      method: req.method,
      headers: req.headers,
      body: req.body,
      redirect: "error",
      cache: "no-store",
      signal: combined,
    });
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    return await readBoundedJson(response);
  }

  registerDev(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord> {
    const dataMap = JSON.stringify({ mid: "", uuid: "", appid: "1014", userid: "0" });
    return this.execute(
      {
        method: "POST",
        baseUrl: CHECKIN_CONFIG.USERSERVICE,
        path: "/risk/v1/r_register_dev",
        extraParams: {
          mid: "",
          uuid: "",
          appid: "1014",
          userid: "0",
          "p.token": "",
          platid: "4",
        },
        body: Buffer.from(dataMap, "utf8").toString("base64"),
        signType: "register",
        cred,
      },
      signal,
    );
  }

  getMyInfo(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord> {
    const nowSec = Math.floor(this.clock() / 1000);
    const pPlain = JSON.stringify({ token: cred.token, clienttime: nowSec });
    const uidNum = /^\d+$/.test(cred.userid) ? Number(cred.userid) : 0;
    const body = JSON.stringify({
      visit_time: nowSec,
      usertype: 1,
      p: rsaEncryptNoPadding(pPlain).toUpperCase(),
      userid: Number.isSafeInteger(uidNum) ? uidNum : 0,
    });
    return this.execute(
      {
        method: "POST",
        baseUrl: CHECKIN_CONFIG.GATEWAY,
        path: "/v3/get_my_info",
        extraParams: { plat: "1" },
        body,
        signType: "android",
        cred,
        headers: { "x-router": "usercenter.kugou.com" },
      },
      signal,
    );
  }

  reportListenSong(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord> {
    return this.execute(
      {
        method: "POST",
        baseUrl: CHECKIN_CONFIG.GATEWAY,
        path: "/youth/v2/report/listen_song",
        extraParams: { clientver: "10566" },
        body: JSON.stringify({ mixsongid: CHECKIN_CONFIG.MIX_SONG_ID }),
        signType: "android",
        cred,
        userAgent: CHECKIN_CONFIG.UA_LISTEN_SONG,
      },
      signal,
    );
  }

  adPlayReport(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord> {
    const now = this.clock();
    return this.execute(
      {
        method: "POST",
        baseUrl: CHECKIN_CONFIG.GATEWAY,
        path: "/youth/v1/ad/play_report",
        body: JSON.stringify({
          ad_id: CHECKIN_CONFIG.AD_ID,
          play_end: now,
          play_start: now - 30_000,
        }),
        signType: "android",
        cred,
      },
      signal,
    );
  }

  getUnionVip(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord> {
    return this.execute(
      {
        method: "GET",
        baseUrl: CHECKIN_CONFIG.KUGOU_VIP,
        path: "/v1/get_union_vip",
        extraParams: { busi_type: "concept" },
        signType: "android",
        cred,
      },
      signal,
    );
  }

  receiveVipListenSong(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord> {
    return this.execute(
      {
        method: "POST",
        baseUrl: CHECKIN_CONFIG.GATEWAY,
        path: "/youth/v1/recharge/receive_vip_listen_song",
        extraParams: {
          source_id: CHECKIN_CONFIG.RECEIVE_VIP_SOURCE_ID,
          receive_day: businessDay(this.clock()),
        },
        bodyMediaType: "application/x-www-form-urlencoded",
        signType: "android",
        cred,
      },
      signal,
    );
  }

  upgradeVipReward(cred: CheckinCred, signal?: AbortSignal): Promise<JsonRecord> {
    return this.execute(
      {
        method: "POST",
        baseUrl: CHECKIN_CONFIG.GATEWAY,
        path: "/youth/v1/listen_song/upgrade_vip_reward",
        extraParams: { kugouid: cred.userid, ad_type: "1" },
        signType: "android",
        cred,
      },
      signal,
    );
  }

  getMonthVipRecord(cred: CheckinCred, month?: string, signal?: AbortSignal): Promise<JsonRecord> {
    return this.execute(
      {
        method: "GET",
        baseUrl: CHECKIN_CONFIG.GATEWAY,
        path: "/youth/v1/activity/get_month_vip_record",
        extraParams: month ? { latest_limit: "100", month } : { latest_limit: "100" },
        signType: "android",
        cred,
      },
      signal,
    );
  }
}
