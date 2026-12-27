import fs from "node:fs";
import { copyFile } from "node:fs/promises";
import path from "node:path";
import winston from "winston";
import "winston-daily-rotate-file";
import { getLogPath } from "../core/appPaths";
import type { AppFileLogEntry } from "../../src/types/clientLogs";

export type AppLogFileReadResult = {
  error: string | null;
  filePath: string | null;
  fileName: string | null;
  updatedAt: string | null;
  lines: string[];
};

export type AppLogFileExportResult = {
  exported: boolean;
  filePath: string | null;
};

let fileLogger: winston.Logger | null = null;
let overrideLogDir: string | null = null;
let disableFileWriteForTest = false;

export function setAppLogFileOptionsForTest(options: { dir?: string | null; disabled?: boolean }) {
  if (fileLogger) {
    try {
      fileLogger.close();
    } catch {}
    fileLogger = null;
  }
  if (options.dir !== undefined) overrideLogDir = options.dir;
  if (options.disabled !== undefined) disableFileWriteForTest = options.disabled;
}

export function resolveAppLogDir(): string {
  if (overrideLogDir) {
    fs.mkdirSync(overrideLogDir, { recursive: true });
    return overrideLogDir;
  }
  return getLogPath();
}

function getFileLogger(): winston.Logger | null {
  if (disableFileWriteForTest) return null;
  if (fileLogger) return fileLogger;

  const isDev = process.env.NODE_ENV === "development";
  const lineFormat = winston.format.printf((info) => {
    const rawLine = typeof info.rawJsonLine === "string" ? info.rawJsonLine : JSON.stringify(info);
    return rawLine;
  });

  const consoleFormat = winston.format.printf((info) => {
    const entry = info.entry as AppFileLogEntry | undefined;
    if (!entry) return String(info.message ?? "");
    const header = `[${entry.ts}] [${entry.level}] [${entry.process}:${entry.event}] ${entry.message}`;
    const extras: string[] = [];
    if (entry.ipcMethod) extras.push(`ipcMethod=${entry.ipcMethod}`);
    if (entry.ipcChannel) extras.push(`ipcChannel=${entry.ipcChannel}`);
    if (entry.uncloneableArgs?.length) {
      extras.push(`uncloneableArgs=${JSON.stringify(entry.uncloneableArgs)}`);
    }
    const metaLine = extras.length ? `\n  ${extras.join(" | ")}` : "";
    const stackLine = entry.error?.stack ? `\n${entry.error.stack}` : "";
    return `${header}${metaLine}${stackLine}`;
  });

  const transports: winston.transport[] = [
    new winston.transports.DailyRotateFile({
      dirname: resolveAppLogDir(),
      filename: "application-%DATE%.log",
      datePattern: "YYYY-MM-DD",
      maxSize: "20m",
      maxFiles: "14d",
      format: lineFormat,
    }),
  ];

  if (isDev || process.env.VITEST !== "true") {
    transports.push(
      new winston.transports.Console({
        level: isDev ? "info" : "warn",
        format: consoleFormat,
      }),
    );
  }

  fileLogger = winston.createLogger({
    level: "info",
    exitOnError: false,
    transports,
  });

  return fileLogger;
}

function toWinstonLevel(level: AppFileLogEntry["level"]): "info" | "warn" | "error" {
  if (level === "ERROR" || level === "FATAL") return "error";
  if (level === "WARN") return "warn";
  return "info";
}

/**
 * 写入单行 NDJSON 程序日志（仅限程序日志与程序报错，不包含业务网络请求日志）。
 */
export function writeAppLogFileEntry(entry: AppFileLogEntry): void {
  try {
    const logger = getFileLogger();
    if (!logger) return;
    const rawJsonLine = JSON.stringify(entry);
    logger.log({
      level: toWinstonLevel(entry.level),
      message: entry.message,
      rawJsonLine,
      entry,
    });
  } catch {
    // 写盘失败不影响主流程
  }
}

export function flushAndCloseAppLogFile(): void {
  if (!fileLogger) return;
  try {
    fileLogger.close();
  } catch {}
  fileLogger = null;
}

function normalizeLimit(limit: number): number {
  if (!Number.isFinite(limit)) return 500;
  return Math.min(Math.max(Math.floor(limit), 1), 2000);
}

export function getRecentAppLogFilePath(): string | null {
  const logDir = resolveAppLogDir();
  if (!fs.existsSync(logDir)) return null;
  const files = fs
    .readdirSync(logDir)
    .filter((name) => /^application-\d{4}-\d{2}-\d{2}\.log$/.test(name))
    .map((name) => {
      const filePath = path.join(logDir, name);
      return { filePath, mtimeMs: fs.statSync(filePath).mtimeMs };
    })
    .sort((a, b) => b.mtimeMs - a.mtimeMs);
  return files[0]?.filePath ?? null;
}

function readLogFile(filePath: string): AppLogFileReadResult {
  const stat = fs.statSync(filePath);
  const lines = fs
    .readFileSync(filePath, "utf-8")
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean);

  return {
    error: null,
    filePath,
    fileName: path.basename(filePath),
    updatedAt: stat.mtime.toISOString(),
    lines,
  };
}

export function readAppLogFileByDate(dateInput?: string | Date): AppLogFileReadResult {
  try {
    const date = dateInput ? new Date(dateInput) : new Date();
    const dateStr = date.toISOString().split("T")[0];
    const filePath = path.join(resolveAppLogDir(), `application-${dateStr}.log`);
    if (!fs.existsSync(filePath)) {
      return {
        error: `No logs found for ${dateStr}`,
        filePath: null,
        fileName: null,
        updatedAt: null,
        lines: [],
      };
    }
    return readLogFile(filePath);
  } catch (error) {
    return {
      error: error instanceof Error ? error.message : String(error),
      filePath: null,
      fileName: null,
      updatedAt: null,
      lines: [],
    };
  }
}

export function readRecentAppLogFile(limit = 500): AppLogFileReadResult {
  const filePath = getRecentAppLogFilePath();
  if (!filePath) {
    return {
      error: "暂无程序日志文件",
      filePath: null,
      fileName: null,
      updatedAt: null,
      lines: [],
    };
  }
  try {
    const result = readLogFile(filePath);
    const normalizedLimit = normalizeLimit(limit);
    return {
      ...result,
      lines: result.lines.slice(-normalizedLimit),
    };
  } catch (error) {
    return {
      error: error instanceof Error ? error.message : String(error),
      filePath: null,
      fileName: null,
      updatedAt: null,
      lines: [],
    };
  }
}

export async function exportRecentAppLogFile(): Promise<AppLogFileExportResult> {
  const sourcePath = getRecentAppLogFilePath();
  if (!sourcePath) return { exported: false, filePath: null };

  const { dialog } = await import("electron");
  const result = await dialog.showSaveDialog({
    title: "导出程序日志文件",
    defaultPath: path.basename(sourcePath),
    filters: [{ name: "Log", extensions: ["log"] }],
  });
  if (result.canceled || !result.filePath) {
    return { exported: false, filePath: null };
  }

  await copyFile(sourcePath, result.filePath);
  return { exported: true, filePath: result.filePath };
}
