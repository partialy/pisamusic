export class FaqError extends Error {
  constructor(
    message: string,
    public readonly status = 400,
  ) {
    super(message);
    this.name = "FaqError";
  }
}

export type QaStatus = "published" | "hidden";
export type QaPermission = "commentable" | "readonly";

export const uuidPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function faqId(value: unknown): string {
  if (typeof value !== "string" || !uuidPattern.test(value)) {
    throw new FaqError("问题或图片标识不合法");
  }
  return value;
}

export function faqObject(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== "object" || Array.isArray(value)) {
    throw new FaqError("请求参数格式错误");
  }
  return value as Record<string, unknown>;
}

export function sizeOf(value: unknown): number {
  return Buffer.byteLength(JSON.stringify(value), "utf8");
}

export function safeHttps(value: string): boolean {
  try {
    const u = new URL(value);
    return (
      /^https:\/\//i.test(value) &&
      u.protocol === "https:" &&
      !u.username &&
      !u.password &&
      !/[\x00-\x20\x7f]/.test(value)
    );
  } catch {
    return false;
  }
}

export function qaText(value: unknown, label: string, max: number, optional = false): string {
  if (value === undefined && optional) return "";
  if (typeof value !== "string" || value.includes("\0")) {
    throw new FaqError(`${label}格式不合法`);
  }
  const text = value.trim();
  if ((!optional && !text) || [...text].length > max) {
    throw new FaqError(`${label}长度不合法，最多 ${max} 字`);
  }
  return text;
}

export function expectedVersion(raw: unknown): number {
  if (!Number.isSafeInteger(raw) || Number(raw) < 0) {
    throw new FaqError("缺少有效编辑版本");
  }
  return Number(raw);
}
