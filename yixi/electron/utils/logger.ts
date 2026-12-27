/**
 * 统一程序日志门面：所有主进程模块通过此处写入归一化日志中心
 * （单行 NDJSON 写入本地 application-YYYY-MM-DD.log；WARN/ERROR/FATAL 同步进入 SQLite 诊断日志中心）。
 */
import { logMainError, logMainInfo, logMainWarn } from "../clientLogs/appLog";

function toContext(meta?: unknown): Record<string, unknown> | undefined {
  if (meta === undefined || meta === null) return undefined;
  if (typeof meta === "object" && !Array.isArray(meta) && !(meta instanceof Error)) {
    return meta as Record<string, unknown>;
  }
  return { detail: meta };
}

export const logger = {
  debug(message: string, meta?: unknown) {
    if (process.env.NODE_ENV === "development") {
      logMainInfo(message, toContext(meta));
    }
  },
  info(message: string, meta?: unknown) {
    logMainInfo(message, toContext(meta));
  },
  warn(message: string, errorOrMeta?: unknown, extraContext?: Record<string, unknown>) {
    logMainWarn(message, errorOrMeta, extraContext);
  },
  error(message: string, errorOrMeta?: unknown, extraContext?: Record<string, unknown>) {
    logMainError(message, errorOrMeta, extraContext);
  },
};
