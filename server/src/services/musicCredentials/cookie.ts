/** 托管 Cookie 使用原始请求头格式，不裁切、不重排。 */
export type CookiePair = { name: string; value: string };
const TOKEN = /^[!#$%&'*+.^_\x60|~0-9A-Za-z-]+$/;

export function parseCookie(raw: string): CookiePair[] {
  if (typeof raw !== "string" || !raw.trim() || raw.length > 65536 || /[\x00-\x1f\x7f-\uffff]/.test(raw)) {
    throw new Error("Cookie 为空、过长或包含非法请求头字符");
  }
  return raw.split(";").map(part => {
    const text = part.trim();
    const index = text.indexOf("=");
    const name = text.slice(0, index);
    if (index < 1 || !TOKEN.test(name)) throw new Error("Cookie 键值对格式无效");
    return { name, value: text.slice(index + 1) };
  });
}

export function validateCookie(raw: string): string {
  parseCookie(raw);
  return raw;
}

/** 只覆盖指定键；未知字段、空值和含等号的值均保留。 */
export function mergeCookie(raw: string, updates: readonly CookiePair[]): string {
  const pairs = parseCookie(raw);
  const replacements = new Map<string, string>();
  for (const { name, value } of updates) {
    if (!TOKEN.test(name) || /[;\x00-\x1f\x7f-\uffff]/.test(value)) throw new Error("Cookie 更新字段无效");
    replacements.set(name, value);
  }
  const emitted = new Set<string>();
  const merged = pairs.flatMap(pair => {
    if (!replacements.has(pair.name)) return [pair];
    if (emitted.has(pair.name)) return [];
    emitted.add(pair.name);
    return [{ name: pair.name, value: replacements.get(pair.name)! }];
  });
  for (const [name, value] of replacements) {
    if (!emitted.has(name)) merged.push({ name, value });
  }
  return merged.map(({ name, value }) => name + "=" + value).join("; ");
}

export function neteaseRequestCookie(raw: string, os = "android", appver = "9.6.22"): string {
  return mergeCookie(raw, [{ name: "os", value: os }, { name: "appver", value: appver }]);
}
