import { app, dialog, ipcMain } from "electron";
import { writeFile } from "node:fs/promises";
import path from "node:path";
import { getAppDatabase } from "../database";

let registered = false;

export function setupDebugIpc() {
  if (registered) return;
  registered = true;

  ipcMain.handle("debug:is-development-runtime", () => !app.isPackaged);

  ipcMain.handle("debug:process-metrics", () => {
    const raw = app.getAppMetrics();
    const processes = raw.map((item) => ({
      pid: item.pid,
      type: item.type,
      name: item.name || item.serviceName || item.type,
      cpuPercent: Number((item.cpu?.percentCPUUsage ?? 0).toFixed(1)),
      memoryMB: Number((((item.memory?.workingSetSize ?? 0) / 1024)).toFixed(1)),
    }));
    const totalCpuPercent = Number(
      processes.reduce((sum, p) => sum + p.cpuPercent, 0).toFixed(1)
    );
    const totalMemoryMB = Number(
      processes.reduce((sum, p) => sum + p.memoryMB, 0).toFixed(1)
    );
    const sumByType = (match: (t: string) => boolean) =>
      Number(
        processes
          .filter((p) => match(p.type))
          .reduce((sum, p) => sum + p.cpuPercent, 0)
          .toFixed(1)
      );

    return {
      sampledAt: Date.now(),
      totalCpuPercent,
      totalMemoryMB,
      rendererCpuPercent: sumByType((t) => t === "Tab" || t === "Renderer"),
      gpuCpuPercent: sumByType((t) => t === "GPU"),
      browserCpuPercent: sumByType((t) => t === "Browser"),
      utilityCpuPercent: sumByType(
        (t) => t !== "Tab" && t !== "Renderer" && t !== "GPU" && t !== "Browser"
      ),
      processes: processes.sort((a, b) => b.cpuPercent - a.cpuPercent),
    };
  });

  ipcMain.handle(
    "debug:network-errors:list",
    (_event, payload?: { page?: number; pageSize?: number }) => {
      assertDevelopmentRuntime();
      return getAppDatabase().listNetworkErrorRecords(payload?.page, payload?.pageSize);
    }
  );

  ipcMain.handle("debug:network-errors:detail", (_event, id: number) => {
    assertDevelopmentRuntime();
    return getAppDatabase().getNetworkErrorRecord(id);
  });

  ipcMain.handle("debug:network-errors:export", async (_event, limit: number) => {
    assertDevelopmentRuntime();
    const safeLimit = limit === 100 ? 100 : 10;
    const timestamp = formatExportTimestamp(new Date());
    const fileName = `pisa-network-errors-${safeLimit}-${timestamp}.json`;
    const result = await dialog.showSaveDialog({
      title: "导出网络错误记录",
      defaultPath: path.join(app.getPath("documents"), fileName),
      filters: [{ name: "JSON", extensions: ["json"] }],
    });
    if (result.canceled || !result.filePath) {
      return { exported: false, filePath: null, count: 0 };
    }

    const records = getAppDatabase().exportNetworkErrorRecords(safeLimit);
    await writeFile(
      result.filePath,
      JSON.stringify(
        {
          exportedAt: new Date().toISOString(),
          count: records.length,
          records,
        },
        null,
        2
      ),
      "utf-8"
    );
    return { exported: true, filePath: result.filePath, count: records.length };
  });
}

function assertDevelopmentRuntime() {
  if (app.isPackaged) throw new Error("该调试功能仅开发环境可用");
}

function formatExportTimestamp(date: Date) {
  const pad = (value: number) => String(value).padStart(2, "0");
  return [
    date.getFullYear(),
    pad(date.getMonth() + 1),
    pad(date.getDate()),
    "-",
    pad(date.getHours()),
    pad(date.getMinutes()),
    pad(date.getSeconds()),
  ].join("");
}
