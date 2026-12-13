import { randomUUID } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, renameSync, unlinkSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";

export type ConceptVipAutoMode = "window" | "fixed";

export type ConceptVipAutoSettings = {
  autoEnabled: boolean;
  openToCheckin: boolean;
  autoRefreshWeekly: boolean;
  mode: ConceptVipAutoMode;
  startMinute: number;
  endMinute: number;
  nextPickEpochMillis: number;
  notify: boolean;
  accounts: string[];
};

const MAX_ACCOUNTS = 20;
const UID_RE = /^[1-9]\d{0,29}$/;

export function defaultAutoSettings(): ConceptVipAutoSettings {
  return {
    autoEnabled: false,
    openToCheckin: false,
    autoRefreshWeekly: false,
    mode: "window",
    startMinute: 9 * 60,
    endMinute: 10 * 60,
    nextPickEpochMillis: 0,
    notify: true,
    accounts: [],
  };
}

export function validateAutoSettings(raw: unknown): ConceptVipAutoSettings {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
    throw new Error("自动领取设置无效");
  }
  const s = raw as Partial<ConceptVipAutoSettings>;
  const autoRefreshWeekly = s.autoRefreshWeekly === undefined ? false : s.autoRefreshWeekly;
  const mode = s.mode;
  if (
    typeof s.autoEnabled !== "boolean" ||
    typeof s.openToCheckin !== "boolean" ||
    typeof autoRefreshWeekly !== "boolean" ||
    typeof s.notify !== "boolean" ||
    (mode !== "window" && mode !== "fixed") ||
    !Number.isInteger(s.startMinute) ||
    !Number.isInteger(s.endMinute) ||
    (s.startMinute as number) < 0 ||
    (s.startMinute as number) > 1439 ||
    (s.endMinute as number) < 0 ||
    (s.endMinute as number) > 1439 ||
    (mode === "window" && (s.endMinute as number) <= (s.startMinute as number)) ||
    typeof s.nextPickEpochMillis !== "number" ||
    !Number.isSafeInteger(s.nextPickEpochMillis) ||
    s.nextPickEpochMillis < 0 ||
    !Array.isArray(s.accounts) ||
    s.accounts.length > MAX_ACCOUNTS ||
    s.accounts.some((u) => typeof u !== "string" || !UID_RE.test(u)) ||
    new Set(s.accounts).size !== s.accounts.length
  ) {
    throw new Error("自动领取设置无效");
  }
  if ((s.autoEnabled || s.openToCheckin || autoRefreshWeekly) && s.accounts.length === 0) {
    throw new Error("请至少选择一个参与自动领取的账号");
  }
  return {
    autoEnabled: s.autoEnabled,
    openToCheckin: s.openToCheckin,
    autoRefreshWeekly,
    mode,
    startMinute: s.startMinute as number,
    endMinute: s.endMinute as number,
    nextPickEpochMillis: s.nextPickEpochMillis,
    notify: s.notify,
    accounts: [...s.accounts],
  };
}

/**
 * 与 PM 端 ConceptVipAlarmScheduler.computeNextPick 保持一致的纯函数计算：
 * - window 模式：
 *   - allowToday=true：今天窗口还有剩余则在 [max(start, nowMin+1), end) 内随机，否则抽明天 [start, end)
 *   - allowToday=false：start > nowMin 抽今天 [start, end)，否则抽明天 [start, end)
 * - fixed 模式（或非法窗口兜底）：按 startMinute 整分执行，今天未过则今天，否则明天
 */
export function computeNextPick(
  mode: ConceptVipAutoMode,
  startMinute: number,
  endMinute: number,
  allowToday: boolean,
  nowMillis: number,
  random: () => number = Math.random,
): number {
  const now = new Date(nowMillis);
  const nowMinuteOfDay = now.getHours() * 60 + now.getMinutes();
  const start = Math.max(0, Math.min(1439, Math.trunc(startMinute)));
  const end = Math.max(0, Math.min(1439, Math.trunc(endMinute)));

  const toEpoch = (dayOffset: number, minuteOfDay: number) =>
    new Date(
      now.getFullYear(),
      now.getMonth(),
      now.getDate() + dayOffset,
      Math.floor(minuteOfDay / 60),
      minuteOfDay % 60,
      0,
      0,
    ).getTime();

  const pickInRange = (lo: number, hi: number): number => {
    const span = Math.max(1, hi - lo);
    return lo + Math.min(span - 1, Math.max(0, Math.floor(random() * span)));
  };

  if (mode !== "window" || end <= start) {
    const offset = start > nowMinuteOfDay ? 0 : 1;
    return toEpoch(offset, start);
  }

  if (allowToday) {
    const lo = Math.max(start, nowMinuteOfDay + 1);
    if (lo < end) return toEpoch(0, pickInRange(lo, end));
    return toEpoch(1, pickInRange(start, end));
  }

  const dayOffset = start > nowMinuteOfDay ? 0 : 1;
  return toEpoch(dayOffset, pickInRange(start, end));
}

export class FileAutoConfigStore {
  private readonly filePath: string;

  constructor(filePath: string) {
    this.filePath = filePath;
  }

  read(): ConceptVipAutoSettings {
    if (!existsSync(this.filePath)) return defaultAutoSettings();
    try {
      return validateAutoSettings(JSON.parse(readFileSync(this.filePath, "utf8")));
    } catch {
      return defaultAutoSettings();
    }
  }

  save(settings: ConceptVipAutoSettings): ConceptVipAutoSettings {
    const validated = validateAutoSettings(settings);
    mkdirSync(dirname(this.filePath), { recursive: true });
    const tmp = `${this.filePath}.${randomUUID()}.tmp`;
    try {
      writeFileSync(tmp, JSON.stringify(validated), { mode: 0o600, flag: "wx" });
      renameSync(tmp, this.filePath);
    } finally {
      if (existsSync(tmp)) unlinkSync(tmp);
    }
    return validated;
  }

  updateNextPick(epochMillis: number): ConceptVipAutoSettings {
    const current = this.read();
    return this.save({
      ...current,
      nextPickEpochMillis: Math.max(0, Math.trunc(epochMillis)),
    });
  }

  removeAccount(userid: string): ConceptVipAutoSettings {
    const current = this.read();
    const remaining = current.accounts.filter((u) => u !== userid);
    return this.save({
      ...current,
      accounts: remaining,
      autoEnabled: current.autoEnabled && remaining.length > 0,
      openToCheckin: current.openToCheckin && remaining.length > 0,
      autoRefreshWeekly: current.autoRefreshWeekly && remaining.length > 0,
      nextPickEpochMillis: remaining.length > 0 ? current.nextPickEpochMillis : 0,
    });
  }
}

export function createAutoConfigStore(baseDir: string): FileAutoConfigStore {
  return new FileAutoConfigStore(join(baseDir, "auto-checkin.json"));
}
