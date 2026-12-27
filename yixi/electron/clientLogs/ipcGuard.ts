import { ipcMain, type IpcMainInvokeEvent } from "electron";
import { recordAppLog } from "./appLog";

const CODE_ERROR_NAMES = new Set([
  "TypeError",
  "ReferenceError",
  "SyntaxError",
  "RangeError",
  "URIError",
  "EvalError",
  "AggregateError",
  "DataCloneError",
  "AssertionError",
]);

const CODE_ERROR_CODE_PREFIXES = [
  "ERR_SQLITE",
  "ERR_IPC",
  "ERR_INVALID_ARG",
  "ERR_ASSERTION",
  "SQLITE_",
];

const CODE_ERROR_MESSAGE_RE =
  /could not be cloned|Cannot read propert|is not a function|is not iterable|is not defined|SQLITE_|Unexpected token|JSON at position|Maximum call stack/i;

const BUSINESS_ERROR_NAMES = new Set([
  "SystemServiceBlockedError",
  "DesktopDeviceLockedError",
  "AbortError",
  "TimeoutError",
  "ProtocolError",
  "ClientLogValidationError",
]);

const BUSINESS_MESSAGE_RE =
  /需要登录|请先登录|请登录|未登录|登录已过期|登录失败|账号|密码|验证码|暂不可用|已取消|取消|超时|网络|离线|连接失败|上游响应|请求失败|配额|限流|频繁|不支持|无效|不存在|无权限|禁止|已封禁|维护中|已达到|冲突|已过期|未开启|不可用|失败，请|请稍后/;

const SKIP_GUARD_CHANNELS = new Set(["app:log", "app:log-error"]);

export type IpcErrorClassification = {
  level: "WARN" | "ERROR";
  event: "main_ipc_warn" | "main_ipc_error";
};

/**
 * 区分主进程 IPC 抛出的异常：
 * - 代码/底层/克隆类异常 -> ERROR (crash / main_ipc_error)
 * - 业务校验、登录态、上游网络/配额/取消等可预期业务错误 -> WARN (system / main_ipc_warn)
 */
export function classifyIpcError(error: unknown): IpcErrorClassification {
  if (!(error instanceof Error)) {
    return { level: "ERROR", event: "main_ipc_error" };
  }

  const rec = error as Error & Record<string, unknown>;
  const name = error.name || "Error";
  const message = error.message || "";
  const code = typeof rec.code === "string" ? rec.code : "";

  if (
    CODE_ERROR_NAMES.has(name) ||
    CODE_ERROR_CODE_PREFIXES.some((prefix) => code.startsWith(prefix)) ||
    CODE_ERROR_MESSAGE_RE.test(message)
  ) {
    return { level: "ERROR", event: "main_ipc_error" };
  }

  const httpStatus = rec.httpStatus ?? rec.status;
  const hasHttpOrBusinessStatus =
    (typeof httpStatus === "number" && httpStatus >= 400 && httpStatus < 600) ||
    rec.businessCode !== undefined ||
    rec.isBusinessError === true;

  if (BUSINESS_ERROR_NAMES.has(name) || hasHttpOrBusinessStatus) {
    return { level: "WARN", event: "main_ipc_warn" };
  }

  if (name === "Error" && BUSINESS_MESSAGE_RE.test(message)) {
    return { level: "WARN", event: "main_ipc_warn" };
  }

  return { level: "ERROR", event: "main_ipc_error" };
}

let installed = false;

type IpcMainLike = {
  handle: (channel: string, listener: (event: IpcMainInvokeEvent, ...args: any[]) => any) => void;
};

/**
 * 在主进程注册任何 IPC 之前安装统一拦截：
 * Electron 跨 IPC 序列化异常时会剥离主进程调用堆栈，因此在抛出前于主进程留存完整堆栈。
 */
export function installIpcErrorGuard(target: IpcMainLike = ipcMain): void {
  if (target === ipcMain && installed) return;
  if (target === ipcMain) installed = true;

  const rawHandle = target.handle.bind(target);
  target.handle = (channel: string, listener: (event: IpcMainInvokeEvent, ...args: any[]) => any) => {
    if (SKIP_GUARD_CHANNELS.has(channel)) {
      return rawHandle(channel, listener);
    }
    return rawHandle(channel, async (event: IpcMainInvokeEvent, ...args: any[]) => {
      try {
        return await listener(event, ...args);
      } catch (error) {
        const { level, event: logEvent } = classifyIpcError(error);
        const errMsg = error instanceof Error ? `${error.name}: ${error.message}` : String(error);
        recordAppLog({
          level,
          process: "main",
          event: logEvent,
          message: `[IPC ${channel}] ${errMsg}`,
          error,
          ipcChannel: channel,
        });
        throw error;
      }
    });
  };
}
