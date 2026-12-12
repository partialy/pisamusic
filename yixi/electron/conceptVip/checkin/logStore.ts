import { appendFileSync, existsSync, mkdirSync, readdirSync, readFileSync, unlinkSync } from "node:fs";
import { join } from "node:path";
import { businessDay } from "../schedule/policy";

export type ConceptVipLogLevel = "INFO" | "ACCOUNT" | "STEP" | "SUCCESS" | "DATETIME" | "WARN" | "ERROR";

export type ConceptVipLogEvent = {
  timeText: string;
  level: ConceptVipLogLevel;
  message: string;
};

const VALID_LEVELS = new Set<ConceptVipLogLevel>([
  "INFO",
  "ACCOUNT",
  "STEP",
  "SUCCESS",
  "DATETIME",
  "WARN",
  "ERROR",
]);

function shanghaiTimeText(nowMillis: number): string {
  const parts = new Intl.DateTimeFormat("en-GB", {
    timeZone: "Asia/Shanghai",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hour12: false,
  }).formatToParts(new Date(nowMillis));
  const part = (type: string) => parts.find((p) => p.type === type)?.value ?? "00";
  return `${part("hour")}:${part("minute")}:${part("second")}`;
}

export function makeLogEvent(
  level: ConceptVipLogLevel,
  message: string,
  nowMillis: number = Date.now(),
): ConceptVipLogEvent {
  return { timeText: shanghaiTimeText(nowMillis), level, message };
}

/**
 * 按北京时间业务日持久化领取执行日志（保留 30 天，不含 token/cookie）。
 */
export class FileLogArchive {
  private readonly dir: string;

  constructor(dir: string) {
    this.dir = dir;
  }

  private fileFor(day: string): string {
    return join(this.dir, `${day}.log`);
  }

  append(event: ConceptVipLogEvent, nowMillis: number = Date.now()): void {
    try {
      mkdirSync(this.dir, { recursive: true });
      const day = businessDay(nowMillis);
      const safeMsg = event.message.replace(/\r/g, "").replace(/\n/g, " ⏎ ");
      appendFileSync(this.fileFor(day), `${event.timeText}|${event.level}|${safeMsg}\n`, "utf8");
    } catch {
      // 日志落盘失败不阻断主领取流程
    }
  }

  loadDay(day: string = businessDay(Date.now())): ConceptVipLogEvent[] {
    const file = this.fileFor(day);
    if (!existsSync(file)) return [];
    try {
      return readFileSync(file, "utf8")
        .split(/\r?\n/)
        .filter((line) => line.length > 0)
        .map((line) => {
          const i1 = line.indexOf("|");
          if (i1 < 0) return null;
          const i2 = line.indexOf("|", i1 + 1);
          if (i2 < 0) return null;
          const timeText = line.slice(0, i1);
          const rawLevel = line.slice(i1 + 1, i2) as ConceptVipLogLevel;
          const level: ConceptVipLogLevel = VALID_LEVELS.has(rawLevel) ? rawLevel : "INFO";
          const message = line.slice(i2 + 1);
          return { timeText, level, message };
        })
        .filter((item): item is ConceptVipLogEvent => item !== null);
    } catch {
      return [];
    }
  }

  clearDay(day: string = businessDay(Date.now())): void {
    try {
      const file = this.fileFor(day);
      if (existsSync(file)) unlinkSync(file);
    } catch {}
  }

  cleanup(nowMillis: number = Date.now()): void {
    try {
      if (!existsSync(this.dir)) return;
      const cutoffMs = Date.parse(`${businessDay(nowMillis)}T00:00:00Z`) - 30 * 86_400_000;
      for (const name of readdirSync(this.dir)) {
        if (!/^\d{4}-\d{2}-\d{2}\.log$/.test(name)) continue;
        const dayMs = Date.parse(`${name.slice(0, 10)}T00:00:00Z`);
        if (Number.isFinite(dayMs) && dayMs < cutoffMs) {
          unlinkSync(join(this.dir, name));
        }
      }
    } catch {}
  }
}
