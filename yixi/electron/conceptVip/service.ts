import { publicAccounts, readAccounts, removeAccount, updateAccount, commitAccount } from "./account/store";
import { conceptContribution } from "./contribution/client";
import type { RenewalContext } from "./contribution/flow";
import { ConceptVipDirectClient, deviceFromGuid } from "./api/directClient";
import { ConceptVipCheckinApi } from "./api/checkinApi";
import { readVip } from "./api/response";
import { readHistory } from "./api/history";
import { businessDay } from "./schedule/policy";
import { reconcileReceipt } from "./checkin/receipt";
import { FileClaimJournal } from "./checkin/journal";
import { createFileHistoryStore, type ConceptVipDailyRecord } from "./checkin/historyStore";
import { ConceptVipCheckinRunner, type ConceptVipCheckinOutcome } from "./checkin/runner";
import { makeLogEvent, type ConceptVipLogEvent } from "./checkin/logStore";
import { getAppDataPath } from "../core/appPaths";
import { ConceptVipQrLogin } from "./auth/qrLogin";
import { ConceptVipSmsLogin } from "./auth/smsLogin";
import { createRefreshStore, shouldAutoRefresh, type ConceptVipRefreshRecord } from "./auth/refreshStore";
import { ConceptVipTokenRefresher } from "./auth/tokenRefresher";
import { DeviceBinding } from "./auth/deviceBinding";
import { requestDeviceRegistration } from "./auth/deviceRegistration";

const client = new ConceptVipDirectClient();
const checkinApi = new ConceptVipCheckinApi();
const qr = new ConceptVipQrLogin({ read: readAccounts, save: updateAccount, commit: commitAccount }, client);
const sms = new ConceptVipSmsLogin({ read: readAccounts, commit: commitAccount }, client);
const refreshStore = createRefreshStore(getAppDataPath("concept-vip"));
const refresher = new ConceptVipTokenRefresher({ read: readAccounts, commit: commitAccount }, client, refreshStore);
let renewal: { id?: string; uid: string; ticket: string; context: RenewalContext } | undefined;
let startGeneration = 0;
const binding = new DeviceBinding({ read: readAccounts, save: updateAccount }, requestDeviceRegistration);

export type RefreshFlowResult =
  | { status: "refreshed"; syncResult?: string }
  | { status: "unchanged"; syncResult?: string }
  | { status: "skipped"; reason: string; needsConfirm?: boolean }
  | { status: "auth_expired"; reason: string }
  | { status: "failed"; reason: string };

function historyStore() {
  return createFileHistoryStore(getAppDataPath("concept-vip"));
}

function claimJournal() {
  return new FileClaimJournal(getAppDataPath("concept-vip", "claims"));
}

function account(userid: unknown) {
  if (typeof userid !== "string" || !/^[1-9]\d{0,29}$/.test(userid)) throw new Error("账号标识无效");
  const value = readAccounts().find((a) => a.userid === userid);
  if (!value) throw new Error("账号不存在");
  return value;
}

export const conceptVipService = {
  list: publicAccounts,

  async startQr(target?: string, ticket?: string) {
    if (target !== undefined) account(target);
    const generation = ++startGeneration;
    let context =
      ticket && target && renewal?.uid === target && renewal.ticket === ticket
        ? renewal.context
        : undefined;
    if (!context && ticket && target) {
      context = await conceptContribution.beginRenewal(target, ticket);
    }
    if (ticket && !context) throw Error("同步授权会话无效");
    if (generation !== startGeneration) throw Error("登录已取消");
    const result = await qr.start(target, context?.capture.localRevision);
    if (generation !== startGeneration) {
      qr.cancel(result.id);
      throw Error("登录已取消");
    }
    renewal = context && target && ticket ? { id: result.id, uid: target, ticket, context } : undefined;
    return result;
  },

  async pollQr(id: string) {
    if (typeof id !== "string" || id.length > 64) throw new Error("登录会话无效");
    const { committedRevision, ...result } = await qr.poll(id);
    const context = renewal?.id === id ? renewal.context : undefined;
    if (result.state === "expired" || result.state === "completed") {
      if (renewal?.id === id) renewal = undefined;
    }
    if (result.state === "completed" && context && committedRevision) {
      const syncResult = await conceptContribution.finishRenewal(context, committedRevision);
      return { ...result, syncResult };
    }
    if (result.state === "completed" && result.userid) {
      refreshStore.clearRelogin(result.userid);
      if (!result.hasDeviceBinding) {
        const bound = await binding.ensure(result.userid);
        return { ...result, hasDeviceBinding: bound === "bound" || bound === "already_bound" };
      }
    }
    return result;
  },

  bindDevice(userid: string) {
    account(userid);
    return binding.ensure(userid);
  },

  cancelQr(id?: string) {
    if (!id) {
      startGeneration++;
      renewal = undefined;
    } else if (renewal?.id === id) {
      renewal = { ...renewal, id: undefined };
    }
    qr.cancel(id);
  },

  async sendSms(mobile: string, target?: string, ticket?: string) {
    if (target !== undefined) account(target);
    let context =
      ticket && target && renewal?.uid === target && renewal.ticket === ticket
        ? renewal.context
        : undefined;
    if (!context && ticket && target) {
      context = await conceptContribution.beginRenewal(target, ticket);
      renewal = { uid: target, ticket, context };
    }
    return sms.send(mobile, target, context?.capture.localRevision);
  },

  async verifySms(code: string, selectedUserid?: string) {
    const result = await sms.verify(code, selectedUserid);
    if (result.state !== "completed") return result;
    const { committedRevision, ...pub } = result;
    refreshStore.clearRelogin(pub.userid);
    const context = renewal?.context;
    renewal = undefined;
    if (context && committedRevision) {
      const syncResult = await conceptContribution.finishRenewal(context, committedRevision);
      return { ...pub, syncResult };
    }
    if (!pub.hasDeviceBinding) {
      const bound = await binding.ensure(pub.userid);
      return { ...pub, hasDeviceBinding: bound === "bound" || bound === "already_bound" };
    }
    return pub;
  },

  cancelSms() {
    renewal = undefined;
    sms.cancel();
  },

  remove(userid: string) {
    const a = account(userid);
    historyStore().deleteByUser(userid);
    refreshStore.remove(userid);
    if (!removeAccount(userid, a.credentialRevision)) throw new Error("账号已变更");
    return publicAccounts();
  },

  refreshStates(): Record<string, ConceptVipRefreshRecord> {
    const map: Record<string, ConceptVipRefreshRecord> = {};
    for (const r of refreshStore.readAll()) {
      map[r.userid] = r;
    }
    return map;
  },

  shouldAutoRefresh(userid: string, nowMillis = Date.now()): boolean {
    return shouldAutoRefresh(refreshStore.read(userid), nowMillis);
  },

  async retryPendingSyncIfAny(userid: string): Promise<void> {
    try {
      await conceptContribution.retryPendingSyncIfAny(userid);
    } catch {}
  },

  async refreshToken(
    userid: string,
    forceLocal = false,
    log: (event: ConceptVipLogEvent) => void = () => {},
    signal?: AbortSignal,
  ): Promise<RefreshFlowResult> {
    const acc = account(userid);
    const label = acc.nickname || acc.userid;
    const preflight = await conceptContribution.beginAutoRenewal(userid);
    let renewalCtx: RenewalContext | undefined;

    if (preflight.status === "ready") {
      renewalCtx = preflight.context;
    } else if (preflight.status === "server_owned") {
      if (!forceLocal) {
        const reason = `账号「${label}」由萤火 Server 维护刷新，已跳过本地续票（可在凭据同步开启本机接管）`;
        log(makeLogEvent("WARN", reason));
        return { status: "skipped", reason, needsConfirm: true };
      }
    } else if (preflight.status === "blocked_pending") {
      if (!forceLocal) {
        const reason = `账号「${label}」存在未确认或已停用的同步任务，已跳过本地续票`;
        log(makeLogEvent("WARN", reason));
        return { status: "skipped", reason, needsConfirm: true };
      }
    } else if (preflight.status === "unverifiable") {
      if (!forceLocal) {
        const reason = `账号「${label}」无法核实萤火同步责任方（${preflight.reason}），保守跳过续票`;
        log(makeLogEvent("WARN", reason));
        return { status: "skipped", reason, needsConfirm: true };
      }
    }

    log(makeLogEvent("STEP", `正在续票：${label} ...`));
    const outcome = await refresher.refresh(userid, signal);
    if (outcome.status === "refreshed") {
      let syncResult: string | undefined;
      if (renewalCtx) {
        syncResult = await conceptContribution.finishRenewal(renewalCtx, outcome.account.credentialRevision);
        log(
          makeLogEvent(
            syncResult === "synced" ? "SUCCESS" : "WARN",
            syncResult === "synced"
              ? "续票成功并已同步至萤火 Server"
              : syncResult === "conflict"
                ? "续票成功，但萤火同步发生版本冲突已停止"
                : "续票成功，萤火同步结果待确认",
          ),
        );
      } else {
        log(makeLogEvent("SUCCESS", "Token 续票成功"));
      }
      return { status: "refreshed", syncResult };
    }
    if (outcome.status === "unchanged") {
      log(makeLogEvent("SUCCESS", "Token 续票检查完成（凭据保持有效）"));
      return { status: "unchanged" };
    }
    if (outcome.status === "auth_expired") {
      log(makeLogEvent("ERROR", `账号「${label}」凭据已失效，请重新登录`));
      return { status: "auth_expired", reason: outcome.reason };
    }
    log(makeLogEvent("WARN", `账号「${label}」续票跳过或未成功：${outcome.reason}`));
    return { status: "failed", reason: outcome.reason };
  },

  syncAutoFlags(selectedUids: string[]) {
    const set = new Set(selectedUids);
    for (const acc of readAccounts()) {
      const target = set.has(acc.userid);
      if (acc.autoCheckinEnabled !== target) {
        try {
          commitAccount({ ...acc, autoCheckinEnabled: target }, acc.credentialRevision);
        } catch {}
      }
    }
  },

  async history(userid: string) {
    const a = account(userid);
    const guid = a.extraCookieFields?.KUGOU_API_GUID;
    const mid = a.extraCookieFields?.KUGOU_API_MID || a.mid;
    if (!guid || !mid || !a.dfid) throw Error("请先完成设备绑定");
    const response = await client.get(
      "history",
      { ...deviceFromGuid(guid), mid, dfid: a.dfid },
      { credential: { userid: a.userid, token: a.token } },
    );
    if (account(userid).credentialRevision !== a.credentialRevision) throw Error("账号已变更，请重新查询");
    return readHistory(response, Date.now());
  },

  async verifyReceipt(userid: string) {
    const before = account(userid);
    const day = businessDay(Date.now());
    const history = await conceptVipService.history(userid);
    if (account(userid).credentialRevision !== before.credentialRevision) throw Error("账号已变更，请重新查询");
    return reconcileReceipt(userid, day, history, claimJournal(), Date.now());
  },

  async vip(userid: string) {
    const a = account(userid);
    const guid = a.extraCookieFields?.KUGOU_API_GUID;
    const mid = a.extraCookieFields?.KUGOU_API_MID || a.mid;
    if (!guid || !mid) throw new Error("设备信息缺失，请重新登录");
    const response = await client.get(
      "unionVip",
      { ...deviceFromGuid(guid), mid, dfid: a.dfid },
      { credential: { userid: a.userid, token: a.token } },
    );
    if (account(userid).credentialRevision !== a.credentialRevision) throw new Error("账号已变更，请重新查询");
    return readVip(response, Date.now());
  },

  async runCheckinForAccount(
    userid: string,
    log: (event: ConceptVipLogEvent) => void,
    signal?: AbortSignal,
  ): Promise<ConceptVipCheckinOutcome> {
    const runner = new ConceptVipCheckinRunner({
      api: checkinApi,
      accounts: { read: readAccounts, commit: commitAccount },
      history: historyStore(),
      claimJournal: claimJournal(),
      v3BindDevice: async (uid) => {
        const res = await binding.ensure(uid);
        return res === "bound" || res === "already_bound";
      },
      tryHealExpiredToken: async (uid, healLog) => {
        const now = Date.now();
        if (!refreshStore.canAutoHealToday(uid, now)) {
          healLog(makeLogEvent("WARN", "今日已尝试过自愈续票，请重新登录", now));
          return undefined;
        }
        refreshStore.markAutoHealAttempted(uid, now);
        const res = await conceptVipService.refreshToken(uid, false, healLog, signal);
        if (res.status === "refreshed" || res.status === "unchanged") {
          return readAccounts().find((a) => a.userid === uid);
        }
        return undefined;
      },
    });
    return runner.runAccount(userid, log, signal);
  },

  async syncMonthRecords(userid: string, targetMonth?: string): Promise<number> {
    account(userid);
    if (targetMonth !== undefined && !/^\d{4}-\d{2}$/.test(targetMonth)) {
      throw new Error("月份格式无效");
    }
    const runner = new ConceptVipCheckinRunner({
      api: checkinApi,
      accounts: { read: readAccounts, commit: commitAccount },
      history: historyStore(),
    });
    return runner.syncServerRecords(userid, targetMonth);
  },

  findDayRecord(userid: string, day: string): ConceptVipDailyRecord | undefined {
    return historyStore().findDay(userid, day);
  },

  queryMonthRecords(userid: string, month: string): ConceptVipDailyRecord[] {
    account(userid);
    return historyStore().queryMonth(userid, month);
  },

  todayRecords(): Record<string, ConceptVipDailyRecord> {
    const today = businessDay(Date.now());
    const store = historyStore();
    const map: Record<string, ConceptVipDailyRecord> = {};
    for (const acc of readAccounts()) {
      const rec = store.findDay(acc.userid, today);
      if (rec) map[acc.userid] = rec;
    }
    return map;
  },
};
