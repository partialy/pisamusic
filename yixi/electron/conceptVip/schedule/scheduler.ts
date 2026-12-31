import { app, BrowserWindow, net, Notification, powerMonitor } from "electron";
import { getAppDataPath } from "../../core/appPaths";
import {
  registerKlAutoRevokedHandler,
  verifyKlAutoLivePermission,
} from "../../system/systemClient";
import { FileLogArchive, makeLogEvent, type ConceptVipLogEvent } from "../checkin/logStore";
import type { ConceptVipCheckinOutcome } from "../checkin/runner";
import { conceptVipService, type RefreshFlowResult } from "../service";
import {
  computeNextPick,
  createAutoConfigStore,
  defaultAutoSettings,
  type ConceptVipAutoSettings,
} from "./autoConfig";
import { businessDay } from "./policy";

export type ConceptVipRunState = {
  running: boolean;
  source: "idle" | "manual" | "startup" | "alarm";
  startedAt: number;
  lastDurationMs: number;
};

export type ConceptVipCheckinCompletedPayload = {
  trigger: "manual" | "startup" | "alarm";
  results: ConceptVipCheckinOutcome[];
  systemNotified: boolean;
  allowHiddenFallback: boolean;
};

const logArchive = new FileLogArchive(getAppDataPath("concept-vip", "logs"));
const autoConfigStore = createAutoConfigStore(getAppDataPath("concept-vip"));

let running = false;
let runSource: ConceptVipRunState["source"] = "idle";
let startedAt = 0;
let lastDurationMs = 0;
let activeController: AbortController | undefined;

let timer: ReturnType<typeof setInterval> | undefined;
let started = false;
let stopping = false;
let startupPending = false;
let startupUntil = 0;

function snapshotRunState(): ConceptVipRunState {
  return { running, source: runSource, startedAt, lastDurationMs };
}

function broadcast(channel: string, payload: unknown) {
  for (const win of BrowserWindow.getAllWindows()) {
    if (!win.isDestroyed()) {
      win.webContents.send(channel, payload);
    }
  }
}

function emitLog(event: ConceptVipLogEvent) {
  logArchive.append(event);
  broadcast("concept-vip:log-event", event);
}

function setRunState(nextRunning: boolean, source: ConceptVipRunState["source"]) {
  if (nextRunning) {
    running = true;
    runSource = source;
    startedAt = Date.now();
  } else {
    if (startedAt > 0) {
      lastDurationMs = Date.now() - startedAt;
      startedAt = 0;
    }
    running = false;
    runSource = "idle";
  }
  broadcast("concept-vip:run-state", snapshotRunState());
}

function notifyResult(results: ConceptVipCheckinOutcome[]): boolean {
  if (!results.length || !Notification.isSupported()) return false;
  const ok = results.filter((r) => r.success).length;
  const fail = results.length - ok;
  const title =
    fail === 0
      ? `KLAUTO 领取：全部成功（${results.length} 个账号）`
      : ok === 0
        ? `KLAUTO 领取：全部失败（${results.length} 个账号）`
        : `KLAUTO 领取完成：成功 ${ok} 个，失败 ${fail} 个`;
  const body = results
    .map((r) => {
      const mark = r.success ? "✓" : "✗";
      const tail = r.error || (r.vipEndTime ? `VIP 至 ${r.vipEndTime}` : "详见 KLAUTO 页");
      return `${mark} ${r.nickname}：广告 ${r.adClaimCount}/${r.adClaimTotal}，${tail}`;
    })
    .join("\n");
  try {
    const notification = new Notification({ title, body });
    notification.on("click", () => {
      const win = BrowserWindow.getAllWindows().find((w) => !w.isDestroyed());
      if (win) {
        if (win.isMinimized()) win.restore();
        win.show();
        win.focus();
      }
      broadcast("concept-vip:open-page", null);
    });
    notification.show();
    return true;
  } catch {
    return false;
  }
}

function notifySkipped(message: string) {
  if (!Notification.isSupported()) return;
  new Notification({ title: "KLAUTO 定时领取", body: message, silent: true }).show();
}

function notifyReloginNeeded(nickname: string) {
  if (!Notification.isSupported()) return;
  new Notification({
    title: "KLAUTO 凭据已失效",
    body: `账号「${nickname}」登录凭据已失效，自动续票与领取已暂停，请前往 KLAUTO 页面重新登录。`,
  }).show();
}

export function getConceptVipRunState(): ConceptVipRunState {
  return snapshotRunState();
}

export function getTodayConceptVipLogs(): ConceptVipLogEvent[] {
  return logArchive.loadDay();
}

export function clearTodayConceptVipLogs(): void {
  logArchive.clearDay();
  lastDurationMs = 0;
  broadcast("concept-vip:logs-cleared", null);
}

export function getAutoCheckinSettings(): ConceptVipAutoSettings {
  return autoConfigStore.read();
}

export function ensureArmedDesktopPlan(allowToday: boolean): ConceptVipAutoSettings {
  const settings = autoConfigStore.read();
  if (!settings.autoEnabled || !settings.accounts.length) {
    if (settings.nextPickEpochMillis !== 0) {
      return autoConfigStore.updateNextPick(0);
    }
    return settings;
  }
  const now = Date.now();
  if (settings.nextPickEpochMillis > now) return settings;
  const picked = computeNextPick(
    settings.mode,
    settings.startMinute,
    settings.endMinute,
    allowToday,
    now,
  );
  return autoConfigStore.updateNextPick(picked);
}

export function saveAutoCheckinSettings(raw: unknown): ConceptVipAutoSettings {
  const prev = autoConfigStore.read();
  const validIds = new Set(conceptVipService.list().map((a) => a.userid));
  const candidate = autoConfigStore.save(raw as ConceptVipAutoSettings);
  if (candidate.accounts.some((u) => !validIds.has(u))) {
    autoConfigStore.save(prev);
    throw new Error("请选择有效的本地账号");
  }
  const windowChanged =
    prev.mode !== candidate.mode ||
    prev.startMinute !== candidate.startMinute ||
    prev.endMinute !== candidate.endMinute;
  if (windowChanged || !candidate.autoEnabled) {
    autoConfigStore.updateNextPick(0);
  }
  conceptVipService.syncAutoFlags(candidate.accounts);
  if (candidate.autoEnabled) {
    return ensureArmedDesktopPlan(true);
  }
  if (!candidate.openToCheckin) startupPending = false;
  return autoConfigStore.read();
}

export function removeAutoCheckinAccount(userid: string): void {
  const next = autoConfigStore.removeAccount(userid);
  if (!next.openToCheckin) startupPending = false;
}

export function cancelActiveConceptVipCheckin(): boolean {
  if (!running || !activeController) return false;
  activeController.abort();
  return true;
}

/** 仅当服务端明确返回 kl_auto === false 时调用：中止任务、清空 auto 作用域账号与调度配置。 */
export function purgeConceptVipAutoState(): void {
  activeController?.abort();
  startupPending = false;
  try {
    autoConfigStore.save(defaultAutoSettings());
  } catch {}
  try {
    logArchive.clearDay();
  } catch {}
  try {
    conceptVipService.purgeAutoAccounts();
  } catch {}
  broadcast("concept-vip:logs-cleared", null);
}

registerKlAutoRevokedHandler(() => {
  purgeConceptVipAutoState();
});

export async function runManualTokenRefresh(uid: string): Promise<RefreshFlowResult> {
  if (running) throw new Error("已有任务正在执行中，请稍候");
  const controller = new AbortController();
  activeController = controller;
  setRunState(true, "manual");
  try {
    return await conceptVipService.refreshToken(uid, emitLog, controller.signal);
  } finally {
    if (activeController === controller) activeController = undefined;
    setRunState(false, "idle");
  }
}

export async function runManualConceptVipCheckin(uids: string[]): Promise<ConceptVipCheckinOutcome[]> {
  const targets = [...new Set(uids.filter((u) => typeof u === "string" && /^[1-9]\d{0,29}$/.test(u)))];
  if (!targets.length) throw new Error("请先添加账号");
  if (running) throw new Error("已有领取任务正在执行中");

  const controller = new AbortController();
  activeController = controller;
  setRunState(true, "manual");
  const results: ConceptVipCheckinOutcome[] = [];
  try {
    emitLog(makeLogEvent("INFO", `==== 开始手动领取（共 ${targets.length} 个账号）====`));
    for (const uid of targets) {
      if (controller.signal.aborted || stopping) break;
      const outcome = await conceptVipService.runCheckinForAccount(uid, emitLog, controller.signal);
      results.push(outcome);
    }
    if (controller.signal.aborted) {
      emitLog(makeLogEvent("WARN", "已手动取消本次领取"));
    } else {
      emitLog(makeLogEvent("INFO", "==== 手动领取结束 ===="));
      if (results.length) {
        const systemNotified = notifyResult(results);
        broadcast("concept-vip:checkin-completed", {
          trigger: "manual",
          results,
          systemNotified,
          allowHiddenFallback: !systemNotified,
        } satisfies ConceptVipCheckinCompletedPayload);
      }
    }
    return results;
  } catch (err) {
    if (controller.signal.aborted) return results;
    throw err;
  } finally {
    if (activeController === controller) activeController = undefined;
    setRunState(false, "idle");
  }
}

async function runScheduled(trigger: "startup" | "alarm"): Promise<boolean> {
  if (stopping || !net.isOnline()) return false;
  const permStatus = await verifyKlAutoLivePermission();
  if (permStatus !== "allowed") {
    return permStatus === "denied";
  }
  const label = trigger === "startup" ? "启动补领" : "定时领取";
  const settings = autoConfigStore.read();
  const checkinEnabled = trigger === "startup" ? settings.openToCheckin : settings.autoEnabled;
  if (!checkinEnabled && !settings.autoRefreshWeekly) return true;

  if (running) {
    if (trigger === "alarm" && settings.notify) {
      notifySkipped("应用内正在执行领取，本次定时领取自动避让");
    }
    return true;
  }

  const allAccounts = conceptVipService.list();
  const targets = allAccounts.filter((a) => settings.accounts.includes(a.userid));
  if (!targets.length) {
    if (checkinEnabled) {
      emitLog(makeLogEvent("WARN", `暂无已启用的 KLAUTO 账号，跳过本次${label}`));
      if (trigger === "alarm" && settings.notify) {
        notifySkipped(`暂无已启用的 KLAUTO 账号，本次${label}已跳过`);
      }
    }
    return true;
  }

  const controller = new AbortController();
  activeController = controller;
  setRunState(true, trigger);
  const results: ConceptVipCheckinOutcome[] = [];
  let weeklyRefreshed = false;
  try {
    const now = Date.now();
    if (settings.autoRefreshWeekly) {
      for (const acc of targets) {
        if (controller.signal.aborted || stopping || !net.isOnline()) break;
        if (conceptVipService.shouldAutoRefresh(acc.userid, now)) {
          weeklyRefreshed = true;
          try {
            const res = await conceptVipService.refreshToken(acc.userid, emitLog, controller.signal);
            if (res.status === "auth_expired" && settings.notify) {
              notifyReloginNeeded(acc.nickname || acc.userid);
            }
          } catch (err) {
            if (controller.signal.aborted) break;
          }
        }
      }
    }

    if (!checkinEnabled) {
      return true;
    }

    const refreshMap = conceptVipService.refreshStates();
    const today = businessDay(Date.now());
    const pending = targets.filter(
      (a) =>
        conceptVipService.findDayRecord(a.userid, today)?.success !== true &&
        refreshMap[a.userid]?.needsRelogin !== true,
    );
    if (!pending.length) {
      if (trigger === "alarm" || weeklyRefreshed) {
        const msg = weeklyRefreshed
          ? "本周 Token 保活检查完成，今日会员已全部领取"
          : `今日已全部领取成功，本次${label}自动跳过`;
        emitLog(makeLogEvent("INFO", msg));
        if (settings.notify && trigger === "alarm") notifySkipped(msg);
      }
      return true;
    }

    emitLog(makeLogEvent("INFO", `==== ${label}开始（共 ${pending.length} 个账号）====`));
    for (const acc of pending) {
      if (controller.signal.aborted || stopping || !net.isOnline()) break;
      try {
        const outcome = await conceptVipService.runCheckinForAccount(acc.userid, emitLog, controller.signal);
        results.push(outcome);
      } catch (err) {
        if (controller.signal.aborted) break;
        const msg = err instanceof Error ? err.message : "未知错误";
        emitLog(makeLogEvent("ERROR", `账号 ${acc.nickname || acc.userid} 执行异常：${msg}`));
      }
    }
    emitLog(makeLogEvent("INFO", `==== ${label}结束 ====`));
    if (!controller.signal.aborted && results.length) {
      const notifyEnabled = autoConfigStore.read().notify;
      const systemNotified = notifyEnabled ? notifyResult(results) : false;
      broadcast("concept-vip:checkin-completed", {
        trigger,
        results,
        systemNotified,
        allowHiddenFallback: notifyEnabled && !systemNotified,
      } satisfies ConceptVipCheckinCompletedPayload);
    }
    return true;
  } finally {
    if (activeController === controller) activeController = undefined;
    setRunState(false, "idle");
  }
}

async function tick() {
  if (stopping || running) return;
  try {
    if (startupPending) {
      if (Date.now() >= startupUntil) {
        startupPending = false;
      } else if (await runScheduled("startup")) {
        startupPending = false;
      }
    }
    const settings = autoConfigStore.read();
    if (!settings.autoEnabled || !settings.accounts.length) return;
    const now = Date.now();
    if (settings.nextPickEpochMillis <= 0) {
      ensureArmedDesktopPlan(true);
      return;
    }
    if (now >= settings.nextPickEpochMillis) {
      autoConfigStore.updateNextPick(0);
      try {
        await runScheduled("alarm");
      } finally {
        if (!stopping) ensureArmedDesktopPlan(false);
      }
    }
  } catch {
    // 调度轮询异常静默兜底，防止未捕获 Rejection
  }
}

const onTick = () => {
  void tick();
};

export function startConceptAutoScheduler(): void {
  if (started) return;
  started = true;
  stopping = false;
  logArchive.cleanup();
  ensureArmedDesktopPlan(true);
  startupPending = true;
  startupUntil = Date.now() + 60 * 60_000;
  onTick();
  timer = setInterval(onTick, 60_000);
  timer.unref?.();
  powerMonitor.on("resume", onTick);
  app.once("before-quit", () => {
    stopping = true;
    activeController?.abort();
    if (timer) clearInterval(timer);
    powerMonitor.removeListener("resume", onTick);
  });
}
