import { randomInt } from "node:crypto";
import type { ConceptVipAccount } from "../account/store";
import { abortableSleep, type CheckinCred, type ConceptVipCheckinGateway, type JsonRecord } from "../api/checkinApi";
import { deviceFromGuid } from "../api/directClient";
import { object, parseVipTime, readVip } from "../api/response";
import { businessDay } from "../schedule/policy";
import type { ClaimJournal } from "./coordinator";
import type { ConceptVipHistoryRepository } from "./historyStore";
import { makeLogEvent, type ConceptVipLogEvent } from "./logStore";

export type ConceptVipActiveEntry = {
  productType: string;
  endTime: string;
  endAtMillis: number;
  remainDays: number;
};

export type ConceptVipCheckinOutcome = {
  userid: string;
  nickname: string;
  success: boolean;
  listenStatus: string;
  adClaimCount: number;
  adClaimTotal: number;
  dayVipStatus: string;
  upgradeStatus: string;
  vipEndTime: string;
  vipType: string;
  vipRemainDays: number;
  vipList: ConceptVipActiveEntry[];
  error: string;
};

export type RunnerAccountAccess = {
  read(): ConceptVipAccount[];
  commit(account: ConceptVipAccount, expectedRevision?: string): ConceptVipAccount | undefined;
};

const VALID_DFID_RE = /^[a-zA-Z0-9_-]{8,64}$/;
const UPGRADE_NO_NEED_RE = /已(经)?领取|无需|不能升级/;
const FULL_DATE_RE = /(\d{4})-(\d{1,2})-(\d{1,2})/;
const SHORT_DATE_RE = /^(\d{1,2})-(\d{1,2})$/;

function toInt(value: unknown): number {
  if (typeof value === "number" && Number.isFinite(value)) return Math.trunc(value);
  if (typeof value === "string" && /^-?\d+$/.test(value.trim())) return Number(value.trim());
  return 0;
}

function statusInt(body: JsonRecord): number {
  return toInt(body.status);
}

function errorCodeInt(body: JsonRecord): number {
  return toInt(body.error_code);
}

function strMsg(body: JsonRecord): string {
  for (const key of ["msg", "error_msg"]) {
    const v = body[key];
    if (typeof v === "string" && v.trim()) return v.trim();
  }
  const data = body.data;
  if (typeof data === "string" && data.trim()) return data.trim();
  const dataObj = object(data);
  if (dataObj && typeof dataObj.msg === "string" && dataObj.msg.trim()) return dataObj.msg.trim();
  return "";
}

function bizErr(body: JsonRecord): string {
  const parts: string[] = [];
  const msg = strMsg(body);
  if (msg) parts.push(`msg=${msg}`);
  const code = body.error_code ?? body.status ?? "未知";
  parts.push(`error_code=${String(code)}`);
  return parts.join(", ");
}

function buildCred(account: ConceptVipAccount): CheckinCred {
  const extraMid = account.extraCookieFields?.KUGOU_API_MID?.trim();
  const guid = account.extraCookieFields?.KUGOU_API_GUID?.trim();
  const mid = extraMid || account.mid?.trim() || (guid ? deviceFromGuid(guid).mid : "");
  return {
    userid: account.userid,
    token: account.token,
    dfid: account.dfid ?? "",
    mid,
  };
}

function isMyInfoValid(detail: JsonRecord): boolean {
  return statusInt(detail) === 1 && errorCodeInt(detail) === 0 && Boolean(object(detail.data));
}

function extractNickname(detail: JsonRecord): string | undefined {
  const data = object(detail.data);
  if (!data) return undefined;
  for (const key of ["nickname", "username"]) {
    const val = data[key];
    if (typeof val === "string" && val.trim()) return val.trim();
  }
  return undefined;
}

function displayName(account: ConceptVipAccount): string {
  if (account.nickname.trim()) return account.nickname.trim();
  if (account.userid.length > 4) {
    return `用户 ${account.userid.slice(0, 3)}***${account.userid.slice(-2)}`;
  }
  return `用户 ${account.userid}`;
}

function parseActiveEntries(body: JsonRecord, nowMillis: number): ConceptVipActiveEntry[] {
  const data = object(body.data);
  if (readVip(body, nowMillis).state !== "known") throw Error("会员状态暂无法确认");
  const arr = Array.isArray(data?.busi_vip) ? data.busi_vip : [];
  const entries: ConceptVipActiveEntry[] = [];
  for (const item of arr) {
    const obj = object(item);
    if (!obj || (obj.busi_type != null && obj.busi_type !== "concept")) continue;
    const isVip = obj.is_vip === 1 || obj.is_vip === "1" || obj.is_vip === true;
    const productType = typeof obj.product_type === "string" ? obj.product_type.trim() : "";
    const rawEnd = typeof obj.vip_end_time === "string" ? obj.vip_end_time.trim() : "";
    if (!isVip || !productType || !rawEnd) continue;
    const endAtMillis = parseVipTime(obj.vip_end_time);
    if (endAtMillis === null || endAtMillis <= nowMillis) continue;
    const remainDays = Math.max(1, Math.ceil((endAtMillis - nowMillis) / 86_400_000));
    entries.push({ productType, endTime: rawEnd, endAtMillis, remainDays });
  }
  return entries.sort((a, b) => Number(b.productType === "svip") - Number(a.productType === "svip"));
}

function isAbortError(err: unknown, signal?: AbortSignal): boolean {
  if (signal?.aborted) return true;
  return err instanceof Error && (err.name === "AbortError" || err.message === "Aborted");
}

function validCalendarDate(year: number, month: number, day: number): string | undefined {
  if (year < 2020 || month < 1 || month > 12 || day < 1 || day > 31) return undefined;
  const iso = `${String(year).padStart(4, "0")}-${String(month).padStart(2, "0")}-${String(day).padStart(2, "0")}`;
  const ms = Date.parse(`${iso}T00:00:00Z`);
  if (!Number.isFinite(ms)) return undefined;
  return new Date(ms).toISOString().slice(0, 10) === iso ? iso : undefined;
}

function extractRecordDate(obj: JsonRecord, today: string): string | undefined {
  const todayYear = Number(today.slice(0, 4));
  for (const [key, value] of Object.entries(obj)) {
    const lower = key.toLowerCase();
    if (lower.includes("birth") || lower.includes("expire") || lower.includes("end_time")) continue;
    if (!lower.includes("date") && !lower.includes("day") && !lower.includes("time")) continue;
    if (typeof value !== "string") continue;
    const full = FULL_DATE_RE.exec(value);
    if (full) {
      const parsed = validCalendarDate(Number(full[1]), Number(full[2]), Number(full[3]));
      if (parsed) return parsed;
    }
    const short = SHORT_DATE_RE.exec(value.trim());
    if (short) {
      const parsed = validCalendarDate(todayYear, Number(short[1]), Number(short[2]));
      if (parsed && parsed <= today) return parsed;
    }
  }
  return undefined;
}

function isExplicitNotReceived(obj: JsonRecord): boolean {
  for (const [key, value] of Object.entries(obj)) {
    const lower = key.toLowerCase();
    if (lower === "is_receive" || lower === "received" || lower === "is_get") {
      if (value === 0 || value === false || value === "0" || value === "false" || value === "" || value == null) {
        return true;
      }
    }
  }
  return false;
}

function collectRecordDates(element: unknown, today: string, depth = 0): string[] {
  if (depth > 6 || element == null) return [];
  if (Array.isArray(element)) {
    return element.flatMap((item) => collectRecordDates(item, today, depth + 1));
  }
  const obj = object(element);
  if (!obj) return [];
  const date = extractRecordDate(obj, today);
  if (date) {
    return isExplicitNotReceived(obj) ? [] : [date];
  }
  return Object.values(obj).flatMap((v) => collectRecordDates(v, today, depth + 1));
}

export type ConceptVipRunnerDeps = {
  api: ConceptVipCheckinGateway;
  accounts: RunnerAccountAccess;
  history: ConceptVipHistoryRepository;
  claimJournal?: ClaimJournal;
  v3BindDevice?: (userid: string) => Promise<boolean>;
  tryHealExpiredToken?: (userid: string, log: (event: ConceptVipLogEvent) => void) => Promise<ConceptVipAccount | undefined>;
  clock?: () => number;
  sleeper?: (ms: number, signal?: AbortSignal) => Promise<void>;
  randomDelaySec?: () => number;
};

/**
 * 桌面端概念会员完整领取执行器（与 PM / KGAutoCheckin-Android 同款逻辑）：
 * dfid 补齐 → get_my_info 验活 → 听歌上报 → 最多 8 次广告上报（25~34s 随机延迟）
 * → 查 VIP 决策（svip 跳过；tvip 直升；否则领一天 VIP + 升级 SVIP）→ 刷新权益并落库。
 */
export class ConceptVipCheckinRunner {
  private readonly api: ConceptVipCheckinGateway;
  private readonly accounts: RunnerAccountAccess;
  private readonly history: ConceptVipHistoryRepository;
  private readonly claimJournal?: ClaimJournal;
  private readonly v3BindDevice?: (userid: string) => Promise<boolean>;
  private readonly tryHealExpiredToken?: (userid: string, log: (event: ConceptVipLogEvent) => void) => Promise<ConceptVipAccount | undefined>;
  private readonly clock: () => number;
  private readonly sleeper: (ms: number, signal?: AbortSignal) => Promise<void>;
  private readonly randomDelaySec: () => number;

  constructor(deps: ConceptVipRunnerDeps) {
    this.api = deps.api;
    this.accounts = deps.accounts;
    this.history = deps.history;
    this.claimJournal = deps.claimJournal;
    this.v3BindDevice = deps.v3BindDevice;
    this.tryHealExpiredToken = deps.tryHealExpiredToken;
    this.clock = deps.clock ?? Date.now;
    this.sleeper = deps.sleeper ?? abortableSleep;
    this.randomDelaySec = deps.randomDelaySec ?? (() => 25 + randomInt(10));
  }

  async runAccount(
    userid: string,
    log: (event: ConceptVipLogEvent) => void,
    signal?: AbortSignal,
  ): Promise<ConceptVipCheckinOutcome> {
    const account = this.accounts.read().find((a) => a.userid === userid);
    if (!account) {
      log(makeLogEvent("ERROR", `账号 ${userid} 不存在，跳过`, this.clock()));
      return {
        userid,
        nickname: `用户 ${userid}`,
        success: false,
        listenStatus: "账号不存在",
        adClaimCount: 0,
        adClaimTotal: 0,
        dayVipStatus: "-",
        upgradeStatus: "-",
        vipEndTime: "",
        vipType: "",
        vipRemainDays: -1,
        vipList: [],
        error: "账号不存在",
      };
    }

    try {
      return await this.doCheckin(account, log, signal);
    } catch (err) {
      if (isAbortError(err, signal)) {
        log(makeLogEvent("WARN", "领取已取消", this.clock()));
        throw err;
      }
      const message = err instanceof Error && err.message.trim() ? err.message.trim() : "未知异常";
      log(makeLogEvent("ERROR", `账号处理异常：${message}`, this.clock()));
      const now = this.clock();
      try {
        this.history.upsert({
          userid: account.userid,
          day: businessDay(now),
          success: false,
          summary: `执行异常：${message}`,
          updatedAt: now,
        });
      } catch {}
      return {
        userid: account.userid,
        nickname: displayName(account),
        success: false,
        listenStatus: "异常",
        adClaimCount: 0,
        adClaimTotal: 0,
        dayVipStatus: "-",
        upgradeStatus: "-",
        vipEndTime: "",
        vipType: "",
        vipRemainDays: -1,
        vipList: [],
        error: message,
      };
    }
  }

  private async doCheckin(
    initialAccount: ConceptVipAccount,
    log: (event: ConceptVipLogEvent) => void,
    signal?: AbortSignal,
  ): Promise<ConceptVipCheckinOutcome> {
    let account = initialAccount;
    let hasError = false;
    log(makeLogEvent("ACCOUNT", `账号 ${displayName(account)} 开始执行 KLAUTO 领取...`, this.clock()));

    // 0. 设备指纹 dfid（已有绑定保留；缺失时先试 V3，失败兜底官方 V1）
    if (!account.dfid) {
      log(makeLogEvent("STEP", "正在获取设备指纹 dfid ...", this.clock()));
      let bound = false;
      if (this.v3BindDevice) {
        try {
          bound = await this.v3BindDevice(account.userid);
          if (bound) {
            const refreshed = this.accounts.read().find((a) => a.userid === account.userid);
            if (refreshed) account = refreshed;
          }
        } catch (err) {
          if (isAbortError(err, signal)) throw err;
        }
      }
      if (!bound && !account.dfid) {
        try {
          const res = await this.api.registerDev({ ...buildCred(account), dfid: "" }, signal);
          const dataObj = object(res.data);
          const dfid = typeof dataObj?.dfid === "string" ? dataObj.dfid.trim() : "";
          if (statusInt(res) === 1 && VALID_DFID_RE.test(dfid) && !["undefined", "null"].includes(dfid)) {
            const committed = this.accounts.commit({ ...account, dfid }, account.credentialRevision);
            account = committed ?? { ...account, dfid };
            bound = true;
          }
        } catch (err) {
          if (isAbortError(err, signal)) throw err;
        }
      }
      if (bound) {
        log(makeLogEvent("SUCCESS", "dfid 获取成功", this.clock()));
      } else {
        log(makeLogEvent("WARN", "dfid 获取失败（领取 VIP 类接口可能异常）", this.clock()));
      }
    }

    let cred: CheckinCred = buildCred(account);

    // 1. 校验登录态（失效时允许当日最多 1 次自愈续票）
    log(makeLogEvent("STEP", "校验登录状态 ...", this.clock()));
    let detail = await this.api.getMyInfo(cred, signal);
    let valid = isMyInfoValid(detail);
    if (!valid && this.tryHealExpiredToken) {
      log(makeLogEvent("WARN", `登录态疑似失效（${bizErr(detail)}），尝试自愈续票...`, this.clock()));
      let healed: ConceptVipAccount | undefined;
      try {
        healed = await this.tryHealExpiredToken(account.userid, log);
      } catch (err) {
        if (isAbortError(err, signal)) throw err;
      }
      if (healed) {
        account = healed;
        cred = buildCred(account);
        detail = await this.api.getMyInfo(cred, signal);
        valid = isMyInfoValid(detail);
      }
    }
    if (!valid) {
      log(makeLogEvent("ERROR", `token 过期或账号不存在（${bizErr(detail)}），请重新登录`, this.clock()));
      return this.finishOutcome(account, false, "账号无效", 0, 0, "-", "-", [], "token 过期或账号不存在", log);
    }
    const nickname = extractNickname(detail);
    if (nickname && nickname !== account.nickname) {
      try {
        const committed = this.accounts.commit({ ...account, nickname }, account.credentialRevision);
        if (committed) account = committed;
      } catch {}
    }
    log(makeLogEvent("SUCCESS", `登录有效：${nickname ?? displayName(account)}`, this.clock()));

    // 2. 听歌上报领取
    log(makeLogEvent("STEP", "开始听歌领取 VIP ...", this.clock()));
    let listenStatus: string;
    const listen = await this.api.reportListenSong(cred, signal);
    if (statusInt(listen) === 1) {
      log(makeLogEvent("SUCCESS", "听歌领取成功", this.clock()));
      listenStatus = "成功";
    } else if (errorCodeInt(listen) === 130012) {
      log(makeLogEvent("SUCCESS", "听歌领取：今日已领取", this.clock()));
      listenStatus = "今日已领取";
    } else {
      log(makeLogEvent("ERROR", `听歌领取失败（${bizErr(listen)}）`, this.clock()));
      listenStatus = "失败";
      hasError = true;
    }

    // 3. 广告上报领取（最多 8 次，成功后随机延迟 25~34 秒）
    log(makeLogEvent("STEP", "开始广告领取 VIP ...", this.clock()));
    let adCount = 0;
    let adTotal = 0;
    for (let i = 1; i <= 8; i++) {
      adTotal = i;
      const ad = await this.api.adPlayReport(cred, signal);
      if (statusInt(ad) === 1) {
        adCount++;
        log(makeLogEvent("SUCCESS", `第 ${i} 次领取成功`, this.clock()));
        if (i !== 8) {
          const waitSec = Math.max(0, this.randomDelaySec());
          log(makeLogEvent("INFO", `等待 ${waitSec} 秒后继续 ...`, this.clock()));
          if (waitSec > 0) await this.sleeper(waitSec * 1000, signal);
        }
      } else if (errorCodeInt(ad) === 30002) {
        log(makeLogEvent("SUCCESS", "广告领取：今日次数已用光", this.clock()));
        break;
      } else {
        log(makeLogEvent("ERROR", `第 ${i} 次领取失败（${bizErr(ad)}）`, this.clock()));
        hasError = true;
        break;
      }
    }

    // 4. 查询 VIP 状态并决策
    log(makeLogEvent("STEP", "查询 VIP 状态 ...", this.clock()));
    const preVipBody = await this.api.getUnionVip(cred, signal);
    const preEntries = parseActiveEntries(preVipBody, this.clock());
    const activeSvip = preEntries.find((e) => e.productType === "svip");
    const activeTvip = preEntries.find((e) => e.productType === "tvip");

    let dayVipStatus = "-";
    let upgradeStatus = "-";
    if (activeSvip) {
      log(makeLogEvent("SUCCESS", `超级 VIP 有效期内（至 ${activeSvip.endTime}），无需领取与升级`, this.clock()));
      dayVipStatus = "超级VIP有效";
      upgradeStatus = "超级VIP有效";
    } else {
      let gotToday = false;
      if (activeTvip) {
        log(makeLogEvent("WARN", "畅听 VIP(tvip) 有效，跳过领取直接升级", this.clock()));
        dayVipStatus = "畅听VIP有效";
        gotToday = true;
      } else {
        log(makeLogEvent("STEP", "领取一天概念 VIP ...", this.clock()));
        const receive = await this.api.receiveVipListenSong(cred, signal);
        if (statusInt(receive) === 1) {
          log(makeLogEvent("SUCCESS", "一天概念 VIP 领取成功", this.clock()));
          dayVipStatus = "成功";
          gotToday = true;
        } else if (errorCodeInt(receive) === 131001) {
          log(makeLogEvent("SUCCESS", "一天概念 VIP：今日已领取", this.clock()));
          dayVipStatus = "今日已领取";
          gotToday = true;
        } else {
          log(makeLogEvent("ERROR", `一天概念 VIP 领取失败（${bizErr(receive)}）`, this.clock()));
          dayVipStatus = "失败";
          hasError = true;
        }
      }

      if (gotToday) {
        log(makeLogEvent("STEP", "升级超级 VIP ...", this.clock()));
        const upgrade = await this.api.upgradeVipReward(cred, signal);
        const msg = strMsg(upgrade);
        if (statusInt(upgrade) === 1) {
          log(makeLogEvent("SUCCESS", "升级超级 VIP 成功", this.clock()));
          upgradeStatus = "成功";
        } else if (errorCodeInt(upgrade) === 297000 || errorCodeInt(upgrade) === 297002 || UPGRADE_NO_NEED_RE.test(msg)) {
          log(makeLogEvent("SUCCESS", `升级超级 VIP：${msg || "无需升级"}`, this.clock()));
          upgradeStatus = "无需升级";
        } else {
          log(makeLogEvent("ERROR", `升级超级 VIP 失败（${bizErr(upgrade)}）`, this.clock()));
          upgradeStatus = "失败";
          hasError = true;
        }
      } else {
        upgradeStatus = "跳过";
      }
    }

    // 5. 刷新最新 VIP 权益与到期时间
    let finalEntries: ConceptVipActiveEntry[] = [];
    try {
      finalEntries = parseActiveEntries(await this.api.getUnionVip(cred, signal), this.clock());
    } catch (err) {
      if (isAbortError(err, signal)) throw err;
      log(makeLogEvent("WARN", "最新会员状态暂无法确认", this.clock()));
      hasError = true;
    }
    const mainVip = finalEntries[0];
    const today = businessDay(this.clock());
    if (mainVip) {
      log(
        makeLogEvent(
          "DATETIME",
          `今天是：${today}\nVIP 到期时间：${mainVip.endTime}（还剩 ${mainVip.remainDays} 天）`,
          this.clock(),
        ),
      );
    } else {
      log(makeLogEvent("ERROR", "VIP 到期时间获取失败", this.clock()));
      hasError = true;
    }

    return this.finishOutcome(
      account,
      !hasError,
      listenStatus,
      adCount,
      adTotal,
      dayVipStatus,
      upgradeStatus,
      finalEntries,
      "",
      log,
    );
  }

  private finishOutcome(
    account: ConceptVipAccount,
    success: boolean,
    listenStatus: string,
    adCount: number,
    adTotal: number,
    dayVipStatus: string,
    upgradeStatus: string,
    vipList: ConceptVipActiveEntry[],
    error: string,
    log: (event: ConceptVipLogEvent) => void,
  ): ConceptVipCheckinOutcome {
    const now = this.clock();
    const today = businessDay(now);
    const summary = `听歌 ${listenStatus}；广告 ${adCount}/${adTotal}；VIP ${dayVipStatus}；升级 ${upgradeStatus}`;
    try {
      this.history.upsert({ userid: account.userid, day: today, success, summary, updatedAt: now });
    } catch {}
    if (success && this.claimJournal) {
      try {
        const existing = this.claimJournal.read(account.userid, today);
        if (!existing) {
          this.claimJournal.reserve({ userid: account.userid, day: today, reservedAt: now, state: "confirmed" });
        } else if (existing.state === "pending") {
          this.claimJournal.confirm(account.userid, today);
        }
      } catch {}
    }
    const main = vipList[0];
    log(makeLogEvent(success ? "SUCCESS" : "ERROR", success ? "领取完成" : "领取未完全成功", now));
    return {
      userid: account.userid,
      nickname: displayName(account),
      success,
      listenStatus,
      adClaimCount: adCount,
      adClaimTotal: adTotal,
      dayVipStatus,
      upgradeStatus,
      vipEndTime: main?.endTime ?? "",
      vipType: main?.productType ?? "",
      vipRemainDays: main?.remainDays ?? -1,
      vipList,
      error,
    };
  }

  async syncServerRecords(userid: string, targetMonth?: string, signal?: AbortSignal): Promise<number> {
    const account = this.accounts.read().find((a) => a.userid === userid);
    if (!account) return 0;
    const now = this.clock();
    const today = businessDay(now);
    try {
      this.history.deleteFuture(today);
    } catch {}

    const cred: CheckinCred = buildCred(account);
    let body: JsonRecord;
    try {
      body = await this.api.getMonthVipRecord(cred, targetMonth, signal);
    } catch (err) {
      if (isAbortError(err, signal)) throw err;
      return 0;
    }
    if (statusInt(body) !== 1) return 0;

    const dates = [...new Set(collectRecordDates(body, today))].filter(
      (date) => date <= today && (!targetMonth || date.startsWith(`${targetMonth}-`)),
    );

    let added = 0;
    for (const day of dates) {
      const inserted = this.history.insertIfMissing({
        userid: account.userid,
        day,
        success: true,
        summary: "服务器同步",
        updatedAt: now,
      });
      if (inserted) added++;
    }
    return added;
  }
}
