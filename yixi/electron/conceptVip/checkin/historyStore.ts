import { randomUUID } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, renameSync, unlinkSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";

export type ConceptVipDailyRecord = {
  userid: string;
  day: string;
  success: boolean;
  summary: string;
  updatedAt: number;
};

export interface ConceptVipHistoryRepository {
  findDay(userid: string, day: string): ConceptVipDailyRecord | undefined;
  queryMonth(userid: string, month: string): ConceptVipDailyRecord[];
  upsert(record: ConceptVipDailyRecord): void;
  insertIfMissing(record: ConceptVipDailyRecord): boolean;
  deleteFuture(today: string): void;
  deleteByUser(userid: string): void;
  firstDay(userid: string): string | undefined;
}

const UID_RE = /^[1-9]\d{0,29}$/;
const DAY_RE = /^\d{4}-\d{2}-\d{2}$/;
const MONTH_RE = /^\d{4}-\d{2}$/;

function assertUid(userid: string) {
  if (!UID_RE.test(userid)) throw new Error("账号标识无效");
}

function assertDay(day: string) {
  if (!DAY_RE.test(day)) throw new Error("日期格式无效");
}

function validRecord(v: unknown): v is ConceptVipDailyRecord {
  if (!v || typeof v !== "object") return false;
  const r = v as ConceptVipDailyRecord;
  return (
    typeof r.userid === "string" &&
    UID_RE.test(r.userid) &&
    typeof r.day === "string" &&
    DAY_RE.test(r.day) &&
    typeof r.success === "boolean" &&
    typeof r.summary === "string" &&
    typeof r.updatedAt === "number" &&
    Number.isSafeInteger(r.updatedAt) &&
    r.updatedAt > 0
  );
}

/**
 * 桌面端概念会员每日领取历史持久化（原子写入 JSON，不含任何认证凭据）。
 */
export class FileHistoryStore implements ConceptVipHistoryRepository {
  private readonly filePath: string;

  constructor(filePath: string) {
    this.filePath = filePath;
  }

  private readAll(): ConceptVipDailyRecord[] {
    if (!existsSync(this.filePath)) return [];
    try {
      const parsed: unknown = JSON.parse(readFileSync(this.filePath, "utf8"));
      if (!Array.isArray(parsed)) return [];
      return parsed.filter(validRecord);
    } catch {
      return [];
    }
  }

  private writeAll(records: ConceptVipDailyRecord[]) {
    mkdirSync(dirname(this.filePath), { recursive: true });
    const tmp = `${this.filePath}.${randomUUID()}.tmp`;
    try {
      writeFileSync(tmp, JSON.stringify(records), { mode: 0o600, flag: "wx" });
      renameSync(tmp, this.filePath);
    } finally {
      if (existsSync(tmp)) unlinkSync(tmp);
    }
  }

  findDay(userid: string, day: string): ConceptVipDailyRecord | undefined {
    assertUid(userid);
    assertDay(day);
    return this.readAll().find((r) => r.userid === userid && r.day === day);
  }

  queryMonth(userid: string, month: string): ConceptVipDailyRecord[] {
    assertUid(userid);
    if (!MONTH_RE.test(month)) throw new Error("月份格式无效");
    return this.readAll()
      .filter((r) => r.userid === userid && r.day.startsWith(`${month}-`))
      .sort((a, b) => a.day.localeCompare(b.day));
  }

  upsert(record: ConceptVipDailyRecord): void {
    assertUid(record.userid);
    assertDay(record.day);
    const list = this.readAll().filter((r) => !(r.userid === record.userid && r.day === record.day));
    list.push({
      userid: record.userid,
      day: record.day,
      success: record.success,
      summary: record.summary,
      updatedAt: record.updatedAt,
    });
    this.writeAll(list);
  }

  insertIfMissing(record: ConceptVipDailyRecord): boolean {
    assertUid(record.userid);
    assertDay(record.day);
    const list = this.readAll();
    if (list.some((r) => r.userid === record.userid && r.day === record.day)) return false;
    list.push({
      userid: record.userid,
      day: record.day,
      success: record.success,
      summary: record.summary,
      updatedAt: record.updatedAt,
    });
    this.writeAll(list);
    return true;
  }

  deleteFuture(today: string): void {
    assertDay(today);
    const list = this.readAll();
    const filtered = list.filter((r) => r.day <= today);
    if (filtered.length !== list.length) this.writeAll(filtered);
  }

  deleteByUser(userid: string): void {
    assertUid(userid);
    const list = this.readAll();
    const filtered = list.filter((r) => r.userid !== userid);
    if (filtered.length !== list.length) this.writeAll(filtered);
  }

  firstDay(userid: string): string | undefined {
    assertUid(userid);
    const days = this.readAll()
      .filter((r) => r.userid === userid)
      .map((r) => r.day)
      .sort();
    return days[0];
  }
}

export function createFileHistoryStore(baseDir: string): FileHistoryStore {
  return new FileHistoryStore(join(baseDir, "checkin-records.json"));
}
