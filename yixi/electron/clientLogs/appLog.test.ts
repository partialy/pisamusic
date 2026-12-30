import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import path from "node:path";
import { redactSensitiveText, sanitizeStructuredValue, serializeError } from "./sanitizer";
import { classifyIpcError, installIpcErrorGuard } from "./ipcGuard";
import {
  logMainError,
  logRendererErrorPayload,
  recordAppLog,
  resetAppLogThrottleForTest,
} from "./appLog";
import {
  flushAndCloseAppLogFile,
  getRecentAppLogFilePath,
  setAppLogFileOptionsForTest,
} from "./appLogFile";
import { beginDiagnostic, setDiagnosticSink } from "./capture";
import { parseAppFileLogLine, toPublicClientLogRow } from "../../src/utils/clientLogDisplay";
import type { ClientLogEvent } from "../../src/types/clientLogs";

describe("unified app logging, sanitization & IPC error guard", () => {
  let tmpDir = "";

  beforeEach(async () => {
    tmpDir = await mkdtemp(path.join(process.cwd(), ".yixi-applog-test-"));
    setAppLogFileOptionsForTest({ dir: tmpDir, disabled: false });
    resetAppLogThrottleForTest();
  });

  afterEach(async () => {
    setDiagnosticSink(undefined);
    flushAndCloseAppLogFile();
    setAppLogFileOptionsForTest({ dir: null, disabled: false });
    await rm(tmpDir, { recursive: true, force: true, maxRetries: 5, retryDelay: 80 });
  });

  it("redacts credentials while keeping field names and preserving diagnostic error text", () => {
    const rawText =
      "SyntaxError: Unexpected token '<' at C:\\Users\\Alice\\Projects\\yixi\\src\\main.ts:42:9\n" +
      "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.secret\n" +
      "url=https://api.example.test/song/123456789?hash=F0D8EC3DE29C2F047172B1A4AAD626CA&token=tk_999&cookie=MUSIC_U=abc";

    const safe = redactSensitiveText(rawText);
    expect(safe).toContain("Unexpected token '<'");
    expect(safe).toContain("C:\\Users\\<USER>\\Projects\\yixi\\src\\main.ts:42:9");
    expect(safe).toContain("123456789");
    expect(safe).toContain("F0D8EC3DE29C2F047172B1A4AAD626CA");
    expect(safe).toContain("Bearer [REDACTED]");
    expect(safe).toContain("token=[REDACTED]");
    expect(safe).toContain("cookie=[REDACTED]");
    expect(safe).not.toContain("Alice");
    expect(safe).not.toContain("eyJhbGci");
    expect(safe).not.toContain("tk_999");

    const structured = sanitizeStructuredValue({
      token: "my-secret-token",
      cookie: "MUSIC_U=xyz",
      password: "pw",
      businessCode: 20017,
      songId: "123456789",
      hash: "F0D8EC3DE29C2F047172B1A4AAD626CA",
    }) as Record<string, unknown>;

    expect(structured).toEqual({
      token: "[REDACTED]",
      cookie: "[REDACTED]",
      password: "[REDACTED]",
      businessCode: 20017,
      songId: "123456789",
      hash: "F0D8EC3DE29C2F047172B1A4AAD626CA",
    });
  });

  it("serializes Error stacks and nested causes without losing frames", () => {
    const root = new TypeError("Cannot read properties of undefined (reading 'id')");
    const outer = new Error("播放初始化失败", { cause: root });
    const serialized = serializeError(outer);

    expect(serialized.name).toBe("Error");
    expect(serialized.message).toBe("播放初始化失败");
    expect(serialized.stack).toContain("播放初始化失败");
    expect(serialized.frames && serialized.frames.length).toBeGreaterThan(0);
    expect(serialized.cause?.name).toBe("TypeError");
    expect(serialized.cause?.message).toContain("Cannot read properties of undefined");
    expect(serialized.cause?.stack).toContain("TypeError");
  });

  it("classifies IPC business errors as WARN and code errors as ERROR, preserving main stack", async () => {
    const biz = Object.assign(new Error("需要登录"), { httpStatus: 401 });
    expect(classifyIpcError(biz)).toEqual({ level: "WARN", event: "main_ipc_warn" });
    expect(classifyIpcError(new Error("请先登录账号"))).toEqual({ level: "WARN", event: "main_ipc_warn" });
    expect(classifyIpcError(new TypeError("x is not a function"))).toEqual({ level: "ERROR", event: "main_ipc_error" });
    expect(classifyIpcError(new Error("An object could not be cloned."))).toEqual({
      level: "ERROR",
      event: "main_ipc_error",
    });

    const recorded: ClientLogEvent[] = [];
    setDiagnosticSink({ scope: () => "guest", write: (_s, ev) => recorded.push(ev) });

    const handlers = new Map<string, (...args: any[]) => any>();
    const fakeIpc = {
      handle(channel: string, listener: (...args: any[]) => any) {
        handlers.set(channel, listener);
      },
    };
    installIpcErrorGuard(fakeIpc);

    fakeIpc.handle("music:dynamic-cover", async () => {
      throw new Error("需要登录");
    });
    fakeIpc.handle("library:broken", async () => {
      throw new TypeError("Cannot read properties of null (reading 'tracks')");
    });

    await expect(handlers.get("music:dynamic-cover")!({})).rejects.toThrow("需要登录");
    await expect(handlers.get("library:broken")!({})).rejects.toThrow("Cannot read properties of null");

    expect(recorded).toHaveLength(2);
    expect(recorded[0]).toMatchObject({ category: "system", level: "WARN", eventName: "main_ipc_warn" });
    expect(recorded[1]).toMatchObject({ category: "crash", level: "ERROR", eventName: "main_ipc_error" });
    const crashPayload = JSON.parse(recorded[1].payloadJson);
    expect(crashPayload.ipcChannel).toBe("library:broken");
    expect(crashPayload.stack).toContain("appLog.test.ts");
  });

  it("writes only app logs as single-line NDJSON to .log file and excludes business network logs", async () => {
    const recorded: ClientLogEvent[] = [];
    setDiagnosticSink({ scope: () => "guest", write: (_s, ev) => recorded.push(ev) });

    // 业务网络报错：只入库，不写本地 .log
    beginDiagnostic("network_gateway")("failed", {
      status: 502,
      httpFailure: { url: "https://gateway.example.test/api/search", method: "GET" },
    });

    // 主进程报错 + 渲染进程 IPC 克隆报错：双写入库与单行 NDJSON .log
    logMainError("测试主进程异常", new RangeError("Invalid array length"));
    logRendererErrorPayload({
      process: "renderer",
      event: "renderer_ipc_clone_error",
      name: "DataCloneError",
      message: "An object could not be cloned.",
      stack: "Error: IPC clone error\n    at saveQueue (http://localhost:30000/src/store/audio.ts:120:5)",
      ipcMethod: "saveQueueSnapshot",
      uncloneableArgs: [{ path: "args[0].audioEl", type: "HTMLAudioElement", reason: "DOM 节点不可结构化克隆" }],
      route: "/fm",
    });

    // 等待 winston stream 落盘
    await new Promise((r) => setTimeout(r, 80));
    flushAndCloseAppLogFile();

    const logFile = getRecentAppLogFilePath();
    expect(logFile).toBeTruthy();
    const content = await readFile(logFile!, "utf-8");
    const lines = content
      .split(/\r?\n/)
      .map((l) => l.trim())
      .filter(Boolean);

    expect(lines).toHaveLength(2);
    expect(content).not.toContain("gateway.example.test");

    const parsedFirst = parseAppFileLogLine(lines[0], 0);
    expect(parsedFirst.parsed).toBe(true);
    expect(parsedFirst.process).toBe("main");
    expect(parsedFirst.stack).toContain("RangeError");

    const parsedSecond = parseAppFileLogLine(lines[1], 1);
    expect(parsedSecond.parsed).toBe(true);
    expect(parsedSecond.process).toBe("renderer");
    expect(parsedSecond.ipcMethod).toBe("saveQueueSnapshot");
    expect(parsedSecond.uncloneableArgs?.[0]?.path).toBe("args[0].audioEl");
    expect(parsedSecond.stack).toContain("audio.ts:120:5");

    // 验证方案 A 可见性：程序报错本地可见完整堆栈与 IPC 信息，网络请求仍隐藏域名
    const netPublic = toPublicClientLogRow({ ...recorded[0], uploaded: false });
    expect(netPublic.payloadJson).toBe("{}");
    expect(JSON.stringify(netPublic)).not.toContain("gateway.example.test");

    const clonePublic = toPublicClientLogRow({ ...recorded[2], uploaded: false });
    const clonePayload = JSON.parse(clonePublic.payloadJson);
    expect(clonePayload.ipcMethod).toBe("saveQueueSnapshot");
    expect(clonePayload.stack).toContain("audio.ts:120:5");
    expect(clonePayload.uncloneableArgs?.[0]?.type).toBe("HTMLAudioElement");
  });

  it("supports desktop-lyric error routing", () => {
    const recorded: ClientLogEvent[] = [];
    setDiagnosticSink({ scope: () => "guest", write: (_s, ev) => recorded.push(ev) });

    recordAppLog({
      level: "ERROR",
      process: "desktop-lyric",
      event: "desktop_lyric_error",
      message: "Canvas context lost",
      error: new Error("Canvas context lost"),
    });

    expect(recorded).toHaveLength(1);
    expect(recorded[0]).toMatchObject({ category: "crash", eventName: "desktop_lyric_error", level: "ERROR" });
    expect(JSON.parse(recorded[0].payloadJson).process).toBe("desktop-lyric");
  });
});
