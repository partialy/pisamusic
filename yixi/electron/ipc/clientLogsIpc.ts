import { app, dialog, ipcMain } from "electron";
import { writeFile } from "node:fs/promises";
import type { ClientLogQuery } from "../../src/types/clientLogs";
import {
  clearClientLogs,
  collectClientLogExport,
  getClientLogDetail,
  getClientLogStats,
  getClientLogTrace,
  listClientLogs,
  uploadClientLogs,
  uploadClientLogTrace,
} from "../clientLogs/service";
import { createDiagnosticZip } from "../clientLogs/exportZip";

let registered = false;

function assertDevelopmentRuntime() {
  if (app.isPackaged) {
    throw new Error("仅开发环境可查看诊断日志明细");
  }
}

export function setupClientLogsIpc() {
  if (registered) return;
  registered = true;

  // 发行版与开发环境均允许：统计、手动上报、全量清理
  ipcMain.handle("client-logs:stats", (_event, legacy?: boolean) =>
    getClientLogStats(app.isPackaged ? false : legacy),
  );
  ipcMain.handle("client-logs:upload", () => uploadClientLogs("manual"));
  ipcMain.handle("client-logs:clear", () => clearClientLogs());

  // 仅开发环境允许：列表、详情、链路、单链路上报与导出
  ipcMain.handle("client-logs:list", (_event, query: ClientLogQuery) => {
    assertDevelopmentRuntime();
    return listClientLogs(query);
  });
  ipcMain.handle("client-logs:detail", (_event, id: string, legacy?: boolean) => {
    assertDevelopmentRuntime();
    return getClientLogDetail(id, legacy);
  });
  ipcMain.handle("client-logs:trace", (_event, id: string, legacy?: boolean) => {
    assertDevelopmentRuntime();
    return getClientLogTrace(id, legacy);
  });
  ipcMain.handle("client-logs:upload-trace", (_event, id: string) => {
    assertDevelopmentRuntime();
    return uploadClientLogTrace(id);
  });
  ipcMain.handle("client-logs:export", async (_event, format: "json" | "zip" = "json", query: ClientLogQuery = {}) => {
    assertDevelopmentRuntime();
    if (format !== "json" && format !== "zip") throw new Error("不支持的导出格式");
    const snapshot = collectClientLogExport(query);
    const result = await dialog.showSaveDialog({
      title: "导出脱敏诊断日志（最多10000条）",
      defaultPath: "pisa-client-logs." + format,
      filters: [{ name: format.toUpperCase(), extensions: [format] }],
    });
    if (result.canceled || !result.filePath) return false;
    if (!snapshot.isCurrent()) throw new Error("账号状态已变化");
    const json = JSON.stringify(snapshot.rows, null, 2);
    await writeFile(result.filePath, format === "zip" ? createDiagnosticZip(json) : Buffer.from(json, "utf8"));
    return true;
  });
}
