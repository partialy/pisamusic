import { app, ipcMain, shell } from "electron";
import type { RendererErrorReportPayload } from "../../src/types/clientLogs";
import { logRendererErrorPayload, recordAppLog } from "../clientLogs/appLog";
import {
  exportRecentAppLogFile,
  readAppLogFileByDate,
  readRecentAppLogFile,
  resolveAppLogDir,
} from "../clientLogs/appLogFile";

let registered = false;

function assertDevelopmentRuntime() {
  if (app.isPackaged) {
    throw new Error("仅开发环境可查看本地程序日志");
  }
}

export function setupLogIpc() {
  if (registered) return;
  registered = true;

  ipcMain.handle("app:log", (_event, data: unknown) => {
    const message = typeof data === "string" ? data : "renderer log";
    const context = typeof data === "string" ? undefined : { data };
    recordAppLog({
      level: "INFO",
      process: "renderer",
      event: "app_runtime_info",
      message,
      context,
      skipDatabase: true,
    });
    return true;
  });

  // 单向通知通道：推荐渲染进程与子窗口使用，彻底避免日志上报自身产生未捕获 Promise 拒绝。
  ipcMain.on("app:log-error", (_event, payload: RendererErrorReportPayload) => {
    logRendererErrorPayload(payload);
  });

  // 兼容旧调用方 await electronAPI.reportError(...)
  ipcMain.handle("app:log-error", (_event, payload: RendererErrorReportPayload) => {
    logRendererErrorPayload(payload);
    return true;
  });

  // 仅开发环境允许读取、导出或打开本地 .log 目录
  ipcMain.handle("logs:list", (_event, dateInput?: string | Date) => {
    assertDevelopmentRuntime();
    return readAppLogFileByDate(dateInput);
  });

  ipcMain.handle("logs:recent", (_event, limit?: number) => {
    assertDevelopmentRuntime();
    return readRecentAppLogFile(limit);
  });

  ipcMain.handle("logs:export", async () => {
    assertDevelopmentRuntime();
    return exportRecentAppLogFile();
  });

  ipcMain.handle("logs:open-dir", async () => {
    assertDevelopmentRuntime();
    await shell.openPath(resolveAppLogDir());
    return true;
  });
}

export function logRendererError(payload: RendererErrorReportPayload) {
  return logRendererErrorPayload(payload);
}
