import { isProxy, isRef, toRaw } from "vue";
import type { AppUncloneableArgInfo } from "@/types/clientLogs";

const CLONE_ERROR_RE = /could not be cloned|DataCloneError|structured clone/i;

export function isCloneError(error: unknown): boolean {
  if (!error) return false;
  if (typeof error === "object") {
    const rec = error as { name?: unknown; message?: unknown };
    if (rec.name === "DataCloneError") return true;
    if (typeof rec.message === "string" && CLONE_ERROR_RE.test(rec.message)) return true;
  }
  if (typeof error === "string") return CLONE_ERROR_RE.test(error);
  return false;
}

function isPlainObject(value: object): boolean {
  const proto = Object.getPrototypeOf(value);
  return proto === Object.prototype || proto === null;
}

function isStructuredCloneSafeBuiltin(value: object): boolean {
  if (
    value instanceof Date ||
    value instanceof RegExp ||
    value instanceof Error ||
    value instanceof ArrayBuffer ||
    ArrayBuffer.isView(value) ||
    value instanceof Map ||
    value instanceof Set
  ) {
    return true;
  }
  if (typeof Blob !== "undefined" && value instanceof Blob) return true;
  if (typeof File !== "undefined" && value instanceof File) return true;
  return false;
}

function describeObjectType(value: object): string {
  const tag = Object.prototype.toString.call(value);
  const ctorName = (value as { constructor?: { name?: string } }).constructor?.name;
  if (ctorName && ctorName !== "Object") return ctorName;
  return tag.slice(8, -1) || "Object";
}

function scanValue(
  value: unknown,
  path: string,
  depth: number,
  seen: WeakSet<object>,
  findings: AppUncloneableArgInfo[],
  maxFindings: number,
): void {
  if (findings.length >= maxFindings || depth > 6 || value === null || value === undefined) return;

  const t = typeof value;
  if (t === "function") {
    findings.push({ path, type: "Function", reason: "函数不可结构化克隆" });
    return;
  }
  if (t === "symbol") {
    findings.push({ path, type: "Symbol", reason: "Symbol 不可结构化克隆" });
    return;
  }
  if (t !== "object") return;

  const obj = value as object;
  if (seen.has(obj)) return;
  seen.add(obj);

  if (isRef(obj)) {
    findings.push({ path, type: "VueRef", reason: "Vue RefImpl 包装对象不可直接跨 IPC 克隆" });
    scanValue(obj.value, `${path}.value`, depth + 1, seen, findings, maxFindings);
    return;
  }

  if (isProxy(obj)) {
    findings.push({ path, type: "VueProxy", reason: "Vue 响应式 Proxy 不可直接跨 IPC 克隆" });
    scanValue(toRaw(obj), path, depth + 1, seen, findings, maxFindings);
    return;
  }

  if (typeof Node !== "undefined" && obj instanceof Node) {
    findings.push({ path, type: describeObjectType(obj), reason: "DOM 节点不可结构化克隆" });
    return;
  }
  if (typeof Window !== "undefined" && obj instanceof Window) {
    findings.push({ path, type: "Window", reason: "Window 对象不可结构化克隆" });
    return;
  }
  if (obj instanceof WeakMap || obj instanceof WeakSet || obj instanceof Promise) {
    findings.push({ path, type: describeObjectType(obj), reason: `${describeObjectType(obj)} 不可结构化克隆` });
    return;
  }

  if (Array.isArray(obj)) {
    const limit = Math.min(obj.length, 32);
    for (let i = 0; i < limit && findings.length < maxFindings; i++) {
      scanValue(obj[i], `${path}[${i}]`, depth + 1, seen, findings, maxFindings);
    }
    return;
  }

  if (obj instanceof Map) {
    let idx = 0;
    for (const [k, v] of obj.entries()) {
      if (idx >= 24 || findings.length >= maxFindings) break;
      scanValue(k, `${path}.<key:${idx}>`, depth + 1, seen, findings, maxFindings);
      scanValue(v, `${path}.get(${String(k).slice(0, 32)})`, depth + 1, seen, findings, maxFindings);
      idx++;
    }
    return;
  }

  if (obj instanceof Set) {
    let idx = 0;
    for (const item of obj.values()) {
      if (idx >= 24 || findings.length >= maxFindings) break;
      scanValue(item, `${path}.<item:${idx}>`, depth + 1, seen, findings, maxFindings);
      idx++;
    }
    return;
  }

  if (isStructuredCloneSafeBuiltin(obj)) return;

  if (!isPlainObject(obj)) {
    const typeName = describeObjectType(obj);
    findings.push({ path, type: typeName, reason: `非普通对象 (${typeName}) 可能包含不可克隆的内部状态或原型方法` });
  }

  const keys = Object.keys(obj as Record<string, unknown>);
  for (const key of keys.slice(0, 48)) {
    if (findings.length >= maxFindings) break;
    let propVal: unknown;
    try {
      propVal = (obj as Record<string, unknown>)[key];
    } catch {
      findings.push({ path: `${path}.${key}`, type: "GetterError", reason: "属性 getter 访问抛错" });
      continue;
    }
    scanValue(propVal, `${path}.${key}`, depth + 1, seen, findings, maxFindings);
  }
}

/**
 * 扫描 IPC 调用的原始参数与去代理后的参数，仅输出不可克隆字段路径与类型，不记录任何字段值。
 */
export function diagnoseUncloneableArgs(
  rawArgs: unknown[],
  sanitizedArgs?: unknown[],
  maxFindings = 10,
): AppUncloneableArgInfo[] {
  const findings: AppUncloneableArgInfo[] = [];

  if (sanitizedArgs) {
    for (let i = 0; i < sanitizedArgs.length && findings.length < maxFindings; i++) {
      // 顶层监听回调允许函数透传，不算非法参数
      if (typeof sanitizedArgs[i] === "function") continue;
      scanValue(sanitizedArgs[i], `sanitizedArgs[${i}]`, 0, new WeakSet(), findings, maxFindings);
    }
  }

  if (findings.length === 0) {
    for (let i = 0; i < rawArgs.length && findings.length < maxFindings; i++) {
      if (typeof rawArgs[i] === "function") continue;
      scanValue(rawArgs[i], `args[${i}]`, 0, new WeakSet(), findings, maxFindings);
    }
  }

  if (findings.length === 0 && rawArgs.length > 0) {
    for (let i = 0; i < Math.min(rawArgs.length, 4); i++) {
      const arg = rawArgs[i];
      const type =
        arg === null
          ? "null"
          : typeof arg === "object"
            ? describeObjectType(arg as object)
            : typeof arg;
      findings.push({
        path: `args[${i}]`,
        type,
        reason: "结构化克隆失败（未能定位更深层属性，请检查该参数结构）",
      });
    }
  }

  return findings;
}

/**
 * 在 IPC Proxy 调用点补采业务调用栈，剔除 Proxy 包装自身帧，直接指向触发该 IPC 的业务文件与行号。
 */
export function captureIpcCallerStack(methodName: string): string {
  const stack = new Error(`IPC clone error in ${methodName}`).stack ?? "";
  const lines = stack.split(/\r?\n/);
  const filtered = lines.filter((line, index) => {
    if (index === 0) return true;
    return !/captureIpcCallerStack|ipcCloneDiagnostics|utils[\\/]electron\.(?:ts|js)/i.test(line);
  });
  return filtered.join("\n");
}
