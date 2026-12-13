import { randomUUID } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, renameSync, unlinkSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { businessDay } from "../schedule/policy";

export type ConceptVipRefreshRecord = {
  userid: string;
  lastRefreshAt: number;
  lastRefreshWeekKey: string;
  lastResult: "refreshed" | "unchanged" | "auth_expired" | "transient_error" | "";
  consecutiveFailures: number;
  needsRelogin: boolean;
  lastAutoHealDay: string;
};

export interface RefreshStateRepository {
  readAll(): ConceptVipRefreshRecord[];
  read(userid: string): ConceptVipRefreshRecord | undefined;
  recordSuccess(userid: string, unchanged: boolean, nowMillis: number): void;
  recordAuthExpired(userid: string, nowMillis: number): void;
  recordTransientError(userid: string, nowMillis: number): void;
  clearRelogin(userid: string): void;
  canAutoHealToday(userid: string, nowMillis: number): boolean;
  markAutoHealAttempted(userid: string, nowMillis: number): void;
  remove(userid: string): void;
}

const UID_RE = /^[1-9]\d{0,29}$/;
const SIX_DAYS_MS = 6 * 86_400_000;

function shanghaiDateParts(nowMillis: number) {
  const shifted = new Date(nowMillis + 8 * 3_600_000);
  return {
    year: shifted.getUTCFullYear(),
    month: shifted.getUTCMonth() + 1,
    day: shifted.getUTCDate(),
    dayOfWeek: shifted.getUTCDay(), // 0 = Sunday
  };
}

export function isSundayShanghai(nowMillis: number): boolean {
  return shanghaiDateParts(nowMillis).dayOfWeek === 0;
}

export function isoWeekKeyShanghai(nowMillis: number): string {
  const { year, month, day } = shanghaiDateParts(nowMillis);
  const d = new Date(Date.UTC(year, month - 1, day));
  const dayNum = d.getUTCDay() || 7;
  d.setUTCDate(d.getUTCDate() + 4 - dayNum);
  const isoYear = d.getUTCFullYear();
  const yearStart = new Date(Date.UTC(isoYear, 0, 1));
  const weekNo = Math.ceil(((d.getTime() - yearStart.getTime()) / 86_400_000 + 1) / 7);
  return `${String(isoYear).padStart(4, "0")}-W${String(weekNo).padStart(2, "0")}`;
}

export function shouldAutoRefresh(record: ConceptVipRefreshRecord | undefined, nowMillis: number): boolean {
  if (record?.needsRelogin) return false;
  const weekKey = isoWeekKeyShanghai(nowMillis);
  if (isSundayShanghai(nowMillis) && record?.lastRefreshWeekKey !== weekKey) {
    return true;
  }
  const lastAt = record?.lastRefreshAt ?? 0;
  return lastAt > 0 && nowMillis - lastAt > SIX_DAYS_MS;
}

export class FileRefreshStore implements RefreshStateRepository {
  private readonly filePath: string;

  constructor(filePath: string) {
    this.filePath = filePath;
  }

  readAll(): ConceptVipRefreshRecord[] {
    if (!existsSync(this.filePath)) return [];
    try {
      const raw = JSON.parse(readFileSync(this.filePath, "utf8")) as unknown;
      if (!Array.isArray(raw)) return [];
      return raw.filter(
        (item): item is ConceptVipRefreshRecord =>
          !!item && typeof item === "object" && typeof (item as ConceptVipRefreshRecord).userid === "string" &&
          UID_RE.test((item as ConceptVipRefreshRecord).userid),
      );
    } catch {
      return [];
    }
  }

  read(userid: string): ConceptVipRefreshRecord | undefined {
    return this.readAll().find((r) => r.userid === userid);
  }

  private saveAll(records: ConceptVipRefreshRecord[]): void {
    mkdirSync(dirname(this.filePath), { recursive: true });
    const tmp = `${this.filePath}.${randomUUID()}.tmp`;
    try {
      writeFileSync(tmp, JSON.stringify(records), { mode: 0o600, flag: "wx" });
      renameSync(tmp, this.filePath);
    } finally {
      if (existsSync(tmp)) unlinkSync(tmp);
    }
  }

  private updateRecord(
    userid: string,
    transform: (prev?: ConceptVipRefreshRecord) => ConceptVipRefreshRecord | undefined,
  ): void {
    const all = this.readAll();
    const prev = all.find((r) => r.userid === userid);
    const next = transform(prev);
    const filtered = all.filter((r) => r.userid !== userid);
    this.saveAll(next ? [...filtered, next] : filtered);
  }

  recordSuccess(userid: string, unchanged: boolean, nowMillis: number): void {
    const weekKey = isoWeekKeyShanghai(nowMillis);
    this.updateRecord(userid, (prev) => ({
      userid,
      lastRefreshAt: nowMillis,
      lastRefreshWeekKey: weekKey,
      lastResult: unchanged ? "unchanged" : "refreshed",
      consecutiveFailures: 0,
      needsRelogin: false,
      lastAutoHealDay: prev?.lastAutoHealDay ?? "",
    }));
  }

  recordAuthExpired(userid: string, _nowMillis: number): void {
    this.updateRecord(userid, (prev) => ({
      userid,
      lastRefreshAt: prev?.lastRefreshAt ?? 0,
      lastRefreshWeekKey: prev?.lastRefreshWeekKey ?? "",
      lastResult: "auth_expired",
      consecutiveFailures: (prev?.consecutiveFailures ?? 0) + 1,
      needsRelogin: true,
      lastAutoHealDay: prev?.lastAutoHealDay ?? "",
    }));
  }

  recordTransientError(userid: string, _nowMillis: number): void {
    this.updateRecord(userid, (prev) => ({
      userid,
      lastRefreshAt: prev?.lastRefreshAt ?? 0,
      lastRefreshWeekKey: prev?.lastRefreshWeekKey ?? "",
      lastResult: "transient_error",
      consecutiveFailures: (prev?.consecutiveFailures ?? 0) + 1,
      needsRelogin: prev?.needsRelogin ?? false,
      lastAutoHealDay: prev?.lastAutoHealDay ?? "",
    }));
  }

  clearRelogin(userid: string): void {
    this.updateRecord(userid, (prev) =>
      prev ? { ...prev, consecutiveFailures: 0, needsRelogin: false } : undefined,
    );
  }

  canAutoHealToday(userid: string, nowMillis: number): boolean {
    const today = businessDay(nowMillis);
    return this.read(userid)?.lastAutoHealDay !== today;
  }

  markAutoHealAttempted(userid: string, nowMillis: number): void {
    const today = businessDay(nowMillis);
    this.updateRecord(userid, (prev) => ({
      userid,
      lastRefreshAt: prev?.lastRefreshAt ?? 0,
      lastRefreshWeekKey: prev?.lastRefreshWeekKey ?? "",
      lastResult: prev?.lastResult ?? "",
      consecutiveFailures: prev?.consecutiveFailures ?? 0,
      needsRelogin: prev?.needsRelogin ?? false,
      lastAutoHealDay: today,
    }));
  }

  remove(userid: string): void {
    this.updateRecord(userid, () => undefined);
  }
}

export function createRefreshStore(baseDir: string): FileRefreshStore {
  return new FileRefreshStore(join(baseDir, "refresh-state.json"));
}
