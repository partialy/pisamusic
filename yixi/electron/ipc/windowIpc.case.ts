import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { buildAction } from "../../src/action/protocol";

const mocks = vi.hoisted(() => {
  const handlers = new Map<string, (...args: any[]) => unknown>();
  const frame = {};
  const send = vi.fn();
  const contents = { mainFrame: frame, send };
  const host = { webContents: contents, isDestroyed: () => false };
  const loadURL = vi.fn(async (_url: string) => {});
  const BrowserWindow = vi.fn(function () {
    return {
      webContents: {
        session: { setPermissionCheckHandler: vi.fn(), setPermissionRequestHandler: vi.fn() },
        setWindowOpenHandler: vi.fn(), on: vi.fn(),
      },
      loadURL, show: vi.fn(), isDestroyed: () => false, destroy: vi.fn(),
    };
  });
  return { handlers, frame, contents, host, send, BrowserWindow, loadURL, openExternal: vi.fn() };
});

vi.mock("electron", () => ({
  app: {}, BrowserWindow: mocks.BrowserWindow,
  ipcMain: { on: vi.fn(), handle: (name: string, fn: (...args: any[]) => unknown) => mocks.handlers.set(name, fn) },
  shell: { openExternal: mocks.openExternal },
}));
vi.mock("../webHost/webHostService", () => ({
  isTrustedPisaH5UrlString: (url: string) => new URL(url).origin === "https://pisamusic.partialy.cn" && new URL(url).pathname.startsWith("/h5/"),
  readTrustedActionOrigins: async () => [],
  registerStandaloneActionWindow: vi.fn(),
  resolveActionOnlyPreloadPath: () => "preload.cjs",
}));
vi.mock("../listenTogether/listenTogetherInviteCoordinator", () => ({ LISTEN_TOGETHER_INVITE_CHANNEL: "invite" }));

import { setupWindowIpc } from "./windowIpc";

beforeAll(() => setupWindowIpc(() => mocks.host as never));
beforeEach(() => vi.clearAllMocks());

const run = (mode: "header" | "no_header" | "browser", url: string) =>
  mocks.handlers.get("window:execute-action")!({ sender: mocks.contents, senderFrame: mocks.frame }, buildAction("open_url", { mode, url, title: "测试" }));

describe("业务 H5 窗口分流", () => {
  it.each(["redeem", "quality", "faq", "#/quota", "#/checkin", "#/boost", "#/docs"])("无顶栏业务页面 %s 使用主窗口", async route => {
    const url = "https://pisamusic.partialy.cn/h5/" + route;
    expect(await run("no_header", url)).toBe(true);
    expect(mocks.send).toHaveBeenCalledWith("webhost:open-in-app", { url, title: "测试" });
    expect(mocks.BrowserWindow).not.toHaveBeenCalled();
  });
  it("有顶栏业务页面仍使用主窗口", async () => {
    await run("header", "https://pisamusic.partialy.cn/h5/#/redeem");
    expect(mocks.send).toHaveBeenCalled();
    expect(mocks.BrowserWindow).not.toHaveBeenCalled();
  });
  it("显式外部浏览器模式不改变", async () => {
    const url = "https://pisamusic.partialy.cn/h5/#/redeem";
    await run("browser", url);
    expect(mocks.openExternal).toHaveBeenCalledWith(url);
    expect(mocks.send).not.toHaveBeenCalled();
  });
  it("非可信网页仍使用独立窗口", async () => {
    const url = "https://example.com/h5/redeem";
    await run("no_header", url);
    expect(mocks.BrowserWindow).toHaveBeenCalled();
    expect(mocks.loadURL).toHaveBeenCalledWith(url);
    expect(mocks.send).not.toHaveBeenCalled();
  });
});
