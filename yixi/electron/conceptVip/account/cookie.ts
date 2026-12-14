type CredentialFields = {
  userid: string; token: string; dfid?: string; mid?: string; uuid?: string;
  extraCookieFields?: Record<string, string>;
};
const deviceKeys = new Set(["kugou_api_mid","kugou_api_guid","kugou_api_dev","kugou_api_mac"]);
const reserved = new Set(["userid","token","dfid","mid","uuid","kugou_api_platform"]);
function canonical(name: string) { return /^kugou_api_/i.test(name) ? name.toUpperCase() : name.toLowerCase(); }

export function stableDeviceField(old?: string, incoming?: string): string | undefined {
  const existing = old?.trim() ? old : undefined, candidate = incoming?.trim() ? incoming : undefined;
  if (existing && candidate && existing !== candidate) throw new Error("设备绑定已存在，不允许自动替换");
  return existing ?? candidate;
}
export function mergeExtras(old?: Record<string,string>, incoming?: Record<string,string>): Record<string,string> {
  const result = new Map<string,string>();
  for (const [name,value] of Object.entries(old ?? {})) {
    const key = canonical(name);
    if (result.has(key) && result.get(key) !== value) throw new Error("Cookie 字段冲突");
    result.set(key,value);
  }
  const seen = new Map<string,string>();
  for (const [name,value] of Object.entries(incoming ?? {})) {
    const key = canonical(name);
    if (seen.has(key) && seen.get(key) !== value) throw new Error("Cookie 字段冲突");
    seen.set(key,value);
    result.set(key,deviceKeys.has(key.toLowerCase()) ? stableDeviceField(result.get(key),value) ?? "" : value);
  }
  return Object.fromEntries(result);
}
export function buildCookie(a: CredentialFields, source:"kg"|"kg-lite"="kg-lite"): string {
  if (typeof a.userid !== "string" || !/^[1-9]\d{0,29}$/.test(a.userid) ||
      typeof a.token !== "string" || !a.token.trim() || ["undefined","null"].includes(a.token)) throw new Error("账号凭据无效");
  const fields = new Map<string,string>([["userid",a.userid],["token",a.token],["KUGOU_API_PLATFORM",source==="kg-lite"?"lite":"undefined"]]);
  if (a.dfid) {
    if (!/^[a-zA-Z0-9_-]{8,64}$/.test(a.dfid) || a.dfid === "undefined") throw new Error("DFID 格式无效");
    fields.set("dfid",a.dfid);
  }
  if (a.mid) fields.set("mid",a.mid);
  if (a.uuid) fields.set("uuid",a.uuid);
  for (const [name,value] of Object.entries(mergeExtras({},a.extraCookieFields))) {
    if (reserved.has(name.toLowerCase())) {
      if (fields.get(name) !== value) throw new Error("Cookie 字段冲突");
    } else fields.set(name,value);
  }
  for (const [name,value] of fields) {
    if (!/^[!#$%&'*+.^_`|~0-9A-Za-z-]+$/.test(name) || typeof value !== "string" ||
        /[;\x00-\x1f\x7f-\uffff]/.test(value)) throw new Error("Cookie 格式无效");
  }
  const cookie = [...fields].map(([name,value]) => name + "=" + value).join("; ");
  if (Buffer.byteLength(cookie) > 16384) throw new Error("Cookie 过长");
  return cookie;
}
