import { mergeCookie, parseCookie, type CookiePair } from "./cookie";

const aliases = {
  musicid: ["uin", "wxuin", "userid"],
  musickey: ["qm_keyst", "qqmusic_key", "music_key"],
  openid: ["psrf_qqopenid"],
  refresh_token: ["psrf_qqrefresh_token"],
  access_token: ["psrf_qqaccess_token"],
  unionid: ["psrf_qqunionid"],
  expired_at: ["psrf_access_token_expiresAt"],
  str_musicid: [],
  refresh_key: [],
} as const;
const metadata = {
  musickey_create_time: ["musickeyCreateTime", "psrf_musickey_createtime"],
  key_expires_in: ["keyExpiresIn"],
  first_login: [],
  bind_account_type: ["bindAccountType"],
  need_refresh_key_in: ["needRefreshKeyIn"],
  encrypt_uin: ["encryptUin", "euin"],
  login_type: ["loginType"],
} as const;

export const qqAccountId = (value: string) => /^o?\d{1,30}$/i.test(value) ? value.replace(/^o?0*/i, "") : "";

function text(value: unknown): string | undefined {
  if (typeof value === "number" && Number.isSafeInteger(value)) return String(value);
  return typeof value === "string" && !/[;\x00-\x20\x7f-\uffff]/.test(value) ? value : undefined;
}

function field(value: string | undefined): string | undefined {
  return value === "undefined" || value === "null" ? undefined : value;
}

function decode(value: string) {
  const input = value.startsWith('"') && value.endsWith('"') ? value.slice(1, -1) : value;
  try { return decodeURIComponent(input); } catch { return input; }
}

function readPairs(raw: string) {
  const pairs = new Map<string, string>();
  for (const { name, value } of parseCookie(raw)) {
    const decoded = text(decode(value));
    if (decoded === undefined && (name in aliases || name === "uin" || name === "wxuin" ||
        Object.values(aliases).some(keys => (keys as readonly string[]).includes(name)))) {
      throw new Error("QQ 凭据字段格式无效");
    }
    if (!pairs.has(name) && decoded !== undefined) pairs.set(name, decoded);
  }
  return pairs;
}

export function readQqIdentity(raw: string) {
  const pairs = readPairs(raw);
  const key = field(pairs.get("musickey")) || field(pairs.get("qm_keyst")) || field(pairs.get("qqmusic_key")) || field(pairs.get("music_key"));
  const wx = Boolean(key?.startsWith("W_X"));
  const ids = [pairs.get("musicid"), pairs.get("str_musicid"), pairs.get(wx ? "wxuin" : "uin")].filter(Boolean);
  if (!ids.length && pairs.has("userid")) ids.push(pairs.get("userid"));
  const id = qqAccountId(ids[0] ?? "");
  if (!id || !key || ids.some(value => qqAccountId(value!) !== id)) throw new Error("QQ 凭据缺少登录字段或账号不一致");
  return { id, key, wx, pairs };
}

export function normalizedQqCookie(raw: string, keepOriginal = false): string {
  const { id, key, wx, pairs } = readQqIdentity(raw);
  const standard: CookiePair[] = [{ name: "musicid", value: id }, { name: "str_musicid", value: id }, { name: "musickey", value: key }];
  for (const [name, old] of Object.entries(aliases)) {
    if (standard.some(pair => pair.name === name)) continue;
    const value = field(pairs.get(name)) ?? old.map(k => field(pairs.get(k))).find(v => v !== undefined);
    if (value !== undefined) standard.push({ name, value });
  }
  if (keepOriginal) {
    const normalized = [...standard, { name: wx ? "wxuin" : "uin", value: id }];
    return mergeCookie(raw, normalized);
  }
  return standard.map(({ name, value }) => name + "=" + value).join("; ");
}

export function serializeQqCredential(value: unknown, original?: string) {
  if (!value || typeof value !== "object" || Array.isArray(value)) throw new Error("QQ 刷新响应缺少凭据");
  const data = value as Record<string, unknown>;
  const id = qqAccountId(text(data.str_musicid) ?? text(data.musicid) ?? "");
  const key = field(text(data.musickey));
  if (!id || !key || (data.musicid != null && qqAccountId(text(data.musicid) ?? "") !== id) ||
      (data.str_musicid != null && qqAccountId(text(data.str_musicid) ?? "") !== id)) {
    throw new Error("QQ 刷新未返回有效密钥或账号");
  }
  const wx = key.startsWith("W_X");
  const old = original ? readQqIdentity(original) : undefined;
  if (old && (old.id !== id || old.wx !== wx || Number(data.login_type ?? data.loginType ?? 2) !== 2)) throw new Error("QQ 刷新账号或登录类型不一致");
  const updates: CookiePair[] = [
    { name: "musicid", value: id }, { name: "str_musicid", value: id },
    ...["musickey", "qm_keyst", "qqmusic_key"].map(name => ({ name, value: key })),
    { name: wx ? "wxuin" : "uin", value: id },
    { name: "login_type", value: wx ? "2" : "1" },
    { name: "loginType", value: text(data.login_type ?? data.loginType) ?? (wx ? "1" : "2") },
  ];
  for (const [name, oldNames] of Object.entries({ ...aliases, ...metadata })) {
    if (updates.some(pair => pair.name === name)) continue;
    // SDK 登录类型存入 loginType，网页 login_type 仅用于兼容旧调用方。
    if (name === "login_type") continue;
    const raw = data[name] ?? oldNames.map(alias => data[alias]).find(v => v != null);
    if (raw == null) continue;
    const v = text(raw);
    if (v === undefined) throw new Error("QQ 刷新凭据字段格式无效");
    updates.push({ name, value: v });
    for (const alias of oldNames) {
      const sdkAlias = name in metadata && !alias.startsWith("psrf_") && alias !== "euin";
      if (sdkAlias || old?.pairs.has(alias)) updates.push({ name: alias, value: v });
    }
  }
  return original ? mergeCookie(original, updates) : updates.map(({ name, value: v }) => name + "=" + v).join("; ");
}

export function qqKeyTimes(raw: string) {
  const pairs = new Map(parseCookie(raw).map(({ name, value }) => [name, value]));
  const created = Number(pairs.get("musickey_create_time") ?? pairs.get("musickeyCreateTime"));
  const seconds = Number(pairs.get("key_expires_in") ?? pairs.get("keyExpiresIn"));
  const start = created * 1000, end = start + seconds * 1000;
  return Number.isSafeInteger(end) && created > 0 && seconds > 0 ? { start, end } : undefined;
}

export function qqExpired(httpStatus: number, payload: unknown): boolean | undefined {
  if (httpStatus < 200 || httpStatus >= 300 || !payload || typeof payload !== "object") return undefined;
  const { code, data, msg } = payload as { code?: unknown; data?: unknown; msg?: unknown };
  if (code === 0 && typeof data === "boolean") return data;
  if (code === 0 && data && typeof data === "object" && "expired" in data && typeof data.expired === "boolean") return data.expired;
  // QQMusicApi-py 0.9.0 的旧 Web bool 信封。
  if (httpStatus === 200 && data === null) {
    if (code === 0 && msg === "ok") return true;
    if (code === -1 && msg === "操作失败") return false;
  }
  return undefined;
}
