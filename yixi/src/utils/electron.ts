import { isRef, toRaw } from "vue";
import { reportStructuredError, serializeClientError } from "./errorReporter";
import { captureIpcCallerStack, diagnoseUncloneableArgs, isCloneError } from "./ipcCloneDiagnostics";

type WrappedEntry = { rawFn: (...args: unknown[]) => unknown; wrapped: (...args: unknown[]) => unknown };
const wrappedMethodCache = new WeakMap<object, Map<PropertyKey, WrappedEntry>>();

function cloneValue(value: unknown, seen: WeakMap<object, unknown>): unknown {
  let current = value;
  while (isRef(current)) {
    current = current.value;
  }

  if (current === null || current === undefined) return current;
  const valueType = typeof current;
  if (valueType === "symbol") return undefined;
  if (valueType !== "object") return current;

  const raw = toRaw(current) as object;

  // 保留结构化克隆安全且不能被 JSON 序列化的二进制与内建对象（零拷贝/语义保留）
  if (raw instanceof ArrayBuffer) return raw;
  if (ArrayBuffer.isView(raw)) return raw;
  if (typeof Blob !== "undefined" && raw instanceof Blob) return raw;
  if (raw instanceof Error) return raw;
  if (raw instanceof Date) return new Date(raw.getTime());
  if (raw instanceof RegExp) return new RegExp(raw.source, raw.flags);

  if (seen.has(raw)) return seen.get(raw);

  if (Array.isArray(raw)) {
    const out: unknown[] = [];
    seen.set(raw, out);
    for (let i = 0; i < raw.length; i++) {
      const item = cloneValue(raw[i], seen);
      out.push(typeof item === "function" || typeof item === "symbol" ? undefined : item);
    }
    return out;
  }

  if (raw instanceof Map) {
    const out = new Map<unknown, unknown>();
    seen.set(raw, out);
    raw.forEach((v, k) => {
      out.set(cloneValue(k, seen), cloneValue(v, seen));
    });
    return out;
  }

  if (raw instanceof Set) {
    const out = new Set<unknown>();
    seen.set(raw, out);
    raw.forEach((v) => {
      out.add(cloneValue(v, seen));
    });
    return out;
  }

  const out: Record<string, unknown> = {};
  seen.set(raw, out);
  const record = raw as Record<string, unknown>;
  for (const key of Object.keys(record)) {
    const rawProp = record[key];
    if (typeof rawProp === "function" || typeof rawProp === "symbol") continue;
    const cloned = cloneValue(rawProp, seen);
    if (typeof cloned === "function" || typeof cloned === "symbol") continue;
    out[key] = cloned;
  }
  return out;
}

/**
 * 在 renderer 侧深度去除 Vue 响应式 Proxy 与 RefImpl，避免跨 Electron contextBridge 触发 DataCloneError。
 * 保留 ArrayBuffer / TypedArray / Blob / File / Error / Date / RegExp 等结构化克隆安全对象，并防范循环引用。
 */
export function cloneForIpc<T>(value: T): T {
  return cloneValue(value, new WeakMap()) as T;
}

function sanitizeIpcArg(arg: unknown): unknown {
  // 顶层回调（如 on* 监听注册）原样透传
  if (typeof arg === "function") return arg;
  return cloneForIpc(arg);
}

function getRawElectronAPI(): ElectronIpc | undefined {
  if (typeof window === "undefined") return undefined;
  return (window as unknown as { electronAPI?: ElectronIpc }).electronAPI;
}

function reportIpcCloneFailure(
  methodName: string,
  error: unknown,
  rawArgs: unknown[],
  sanitizedArgs: unknown[] | undefined,
  callerStack: string,
) {
  // reportError 自身失败不递归上报
  if (methodName === "reportError") return;
  const serialized = serializeClientError(error);
  const uncloneableArgs = diagnoseUncloneableArgs(rawArgs, sanitizedArgs);
  const combinedStack =
    serialized.stack && serialized.stack.includes("\n    at ")
      ? `${serialized.stack}\n--- IPC Caller Stack (${methodName}) ---\n${callerStack}`
      : callerStack;

  void reportStructuredError({
    process: "renderer",
    event: "renderer_ipc_clone_error",
    level: "ERROR",
    name: serialized.name || "DataCloneError",
    message: serialized.message || "An object could not be cloned.",
    stack: combinedStack,
    ipcMethod: methodName,
    uncloneableArgs,
    context: {
      scope: "ipc",
      ipcMethod: methodName,
      argCount: rawArgs.length,
    },
  });
}

/**
 * 检测应用是否在Electron环境中运行
 */
export const isElectron = (): boolean => {
  return Boolean(getRawElectronAPI());
};

/**
 * 获取 Electron API 懒解析动态 Proxy：
 * - 每次调用时解析最新 window.electronAPI，兼容模块加载后才注入/替换 mock 的测试环境；
 * - 对所有非顶层函数参数自动执行 cloneForIpc 深度去代理，并保留二进制对象零拷贝与顶层回调透传；
 * - 拦截 contextBridge / ipcRenderer 抛出的 DataCloneError ("An object could not be cloned")，
 *   自动记录触发方法名、调用点堆栈和不可克隆参数路径后原样抛出。
 */
export const getElectronAPI = (): ElectronIpc => {
  const placeholder = {} as ElectronIpc;
  return new Proxy(placeholder, {
    get(_target, prop) {
      const rawApi = getRawElectronAPI();
      if (!rawApi) return undefined;
      const value = Reflect.get(rawApi as object, prop, rawApi);
      if (typeof value !== "function") return value;

      const apiObj = rawApi as unknown as object;
      let cache = wrappedMethodCache.get(apiObj);
      if (!cache) {
        cache = new Map();
        wrappedMethodCache.set(apiObj, cache);
      }
      const rawFn = value as (...args: unknown[]) => unknown;
      const existing = cache.get(prop);
      if (existing && existing.rawFn === rawFn) return existing.wrapped;

      const methodName = String(prop);
      const wrapped = (...args: unknown[]) => {
        let sanitizedArgs: unknown[] | undefined;
        try {
          sanitizedArgs = args.map(sanitizeIpcArg);
          const result = Reflect.apply(rawFn, rawApi, sanitizedArgs);
          if (result && typeof (result as Promise<unknown>).then === "function") {
            const callerStack = methodName === "reportError" ? "" : captureIpcCallerStack(methodName);
            return (result as Promise<unknown>).catch((error) => {
              if (isCloneError(error)) {
                reportIpcCloneFailure(methodName, error, args, sanitizedArgs, callerStack);
              }
              throw error;
            });
          }
          return result;
        } catch (error) {
          if (isCloneError(error)) {
            reportIpcCloneFailure(methodName, error, args, sanitizedArgs, captureIpcCallerStack(methodName));
          }
          throw error;
        }
      };
      cache.set(prop, { rawFn, wrapped });
      return wrapped;
    },
    has(target, prop) {
      const rawApi = getRawElectronAPI();
      return Reflect.has((rawApi ?? target) as object, prop);
    },
    ownKeys(target) {
      const rawApi = getRawElectronAPI();
      return Reflect.ownKeys((rawApi ?? target) as object);
    },
    getOwnPropertyDescriptor(target, prop) {
      const rawApi = getRawElectronAPI();
      const desc = Reflect.getOwnPropertyDescriptor((rawApi ?? target) as object, prop);
      if (desc && !desc.configurable) {
        return { ...desc, configurable: true };
      }
      return desc;
    },
  });
};

const electronAPI = getElectronAPI();
export { electronAPI };
export default electronAPI;
