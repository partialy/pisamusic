import { app, ipcMain } from "electron";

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
    const sumCpuByType = (match: (t: string) => boolean) =>
      Number(
        processes
          .filter((p) => match(p.type))
          .reduce((sum, p) => sum + p.cpuPercent, 0)
          .toFixed(1)
      );
    const sumMemByType = (match: (t: string) => boolean) =>
      Number(
        processes
          .filter((p) => match(p.type))
          .reduce((sum, p) => sum + p.memoryMB, 0)
          .toFixed(1)
      );
    const isRenderer = (t: string) => t === "Tab" || t === "Renderer";
    const isGpu = (t: string) => t === "GPU";
    const isBrowser = (t: string) => t === "Browser";
    const isUtility = (t: string) => !isRenderer(t) && !isGpu(t) && !isBrowser(t);

    return {
      sampledAt: Date.now(),
      totalCpuPercent,
      totalMemoryMB,
      rendererCpuPercent: sumCpuByType(isRenderer),
      gpuCpuPercent: sumCpuByType(isGpu),
      browserCpuPercent: sumCpuByType(isBrowser),
      utilityCpuPercent: sumCpuByType(isUtility),
      rendererMemoryMB: sumMemByType(isRenderer),
      gpuMemoryMB: sumMemByType(isGpu),
      browserMemoryMB: sumMemByType(isBrowser),
      utilityMemoryMB: sumMemByType(isUtility),
      processes: processes.sort((a, b) => b.memoryMB - a.memoryMB || b.cpuPercent - a.cpuPercent),
    };
  });
}
