import { beforeEach, expect, it, vi } from "vitest";
import type { UpdaterState } from "./updaterService";

const { events, ipc, getVersion, getStartupRelease, requestSystem } = vi.hoisted(() => ({
  events: new Map<string, (value: unknown) => void>(),
  ipc: new Map<string, () => UpdaterState>(),
  getVersion: vi.fn<() => string>(),
  getStartupRelease: vi.fn(),
  requestSystem: vi.fn(),
}));

vi.mock("electron", () => ({
  app: { getVersion },
  BrowserWindow: class {},
  ipcMain: { handle: (key: string, handler: () => UpdaterState) => ipc.set(key, handler) },
}));
vi.mock("electron-updater", () => ({
  default: {
    autoUpdater: { on: (event: string, handler: (value: unknown) => void) => events.set(event, handler) },
  },
}));
vi.mock("../system/serviceDiscovery", () => ({ getServiceDiscoverySnapshot: vi.fn() }));
vi.mock("../system/systemClient", () => ({
  getBootstrap: vi.fn(),
  getDesktopReleaseFromStartupSnapshot: getStartupRelease,
  getStartupServiceState: vi.fn(),
  refreshBootstrap: vi.fn(),
  requestSystem,
}));
vi.mock("../utils/logger", () => ({ logger: { warn: vi.fn() } }));

beforeEach(async () => {
  vi.resetModules();
  events.clear();
  ipc.clear();
  getVersion.mockReset();
  getStartupRelease.mockReset();
  requestSystem.mockReset();
  const { setupUpdaterIpc } = await import("./updaterService");
  setupUpdaterIpc(() => null);
});

function updateAvailable(version: string, forceUpdate: boolean) {
  events.get("update-available")?.({ version });
  return vi.waitFor(() => {
    expect(ipc.get("updater:get-state")?.()).toMatchObject({
      status: "available",
      updateInfo: { version },
      forceUpdate,
    });
  });
}

it.each([["3.8.0", true], ["3.9.0", false]])("提交本机版本 %s 后，按服务端结果展示同一个 3.9.1", async (version, forceUpdate) => {
  getVersion.mockReturnValue(version);
  requestSystem.mockResolvedValue({
    success: true,
    data: { desktop: { latestVersion: "3.9.1", minSupportedVersion: "3.9.0", forceUpdate } },
  });
  await updateAvailable("3.9.1", forceUpdate);
  expect(requestSystem).toHaveBeenCalledExactlyOnceWith(
    `/api/config/releases?currentVersion=${version}`, { encrypted: false },
  );
});

it("启动与 feed 版本不同时，只用 feed 目标版本的强更结果", async () => {
  getVersion.mockReturnValue("3.9.0");
  getStartupRelease.mockReturnValue({ latestVersion: "3.9.2", minSupportedVersion: "3.9.2", forceUpdate: true });
  requestSystem.mockResolvedValue({
    success: true, data: { version: "3.9.1", minSupportedVersion: "3.9.0", forceUpdate: false },
  });
  await updateAvailable("3.9.1", false);
  expect(requestSystem).toHaveBeenCalledExactlyOnceWith(
    "/api/config/releases/detail?platform=pc&version=3.9.1&currentVersion=3.9.0", { encrypted: false },
  );
});

it("找不到 feed 目标记录时，不继承另一版本的最低门槛", async () => {
  getVersion.mockReturnValue("3.9.0");
  getStartupRelease.mockReturnValue({ latestVersion: "3.9.2", minSupportedVersion: "3.9.2", forceUpdate: true });
  requestSystem.mockResolvedValue({ success: false });
  await updateAvailable("3.9.1", false);
});
