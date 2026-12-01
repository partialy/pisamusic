import { createHash, randomInt } from "node:crypto";
import { captureRefreshResponse, type RefreshResponse } from "./refreshResponse";
import { mergeCookie, parseCookie } from "./cookie";

const QQ_LOGIN_URL = "https://u6.y.qq.com/cgi-bin/musics.fcg";
const alphabet = "abcdefghijklmnopqrstuvwxyz0123456789";
const valid = (value: string | undefined): value is string => !!value && value !== "null" && value !== "undefined";

// QQMusicApi util/sign.js 协议：随机前缀加 MD5；使用 Node crypto 重新实现，不引入混淆脚本。
export function qqLoginSign(json: string): string {
  const nonce = Array.from({ length: 12 }, () => alphabet[randomInt(alphabet.length)]).join("");
  return "zza" + nonce + createHash("md5").update("CJBPACrRuNy7" + json, "utf8").digest("hex");
}

/** 对齐 QQMusicApi app.js 的 cookie-parser 与 util/request.js 的逐项 encodeURI。 */
function qqRefreshPairs(raw: string): Map<string, string> {
  const pairs = new Map<string, string>();
  for (const { name, value } of parseCookie(raw)) {
    if (pairs.has(name)) continue;
    const text = value.startsWith('"') && value.endsWith('"') ? value.slice(1, -1) : value;
    let decoded = text;
    try { decoded = decodeURIComponent(text); } catch { /* cookie-parser 在解码失败时保留原值 */ }
    pairs.set(name, decoded);
  }
  if (pairs.has("uin")) pairs.set("uin", pairs.get("uin")!.replace(/\D/g, ""));
  return pairs;
}

export function buildQqRefreshCookie(raw: string): string {
  return Array.from(qqRefreshPairs(raw), ([name, value]) => name + "=" + encodeURI(value)).join("; ");
}

export function buildQqRefreshRequest(cookie: string): URL {
  const pairs = qqRefreshPairs(cookie);
  if (pairs.get("login_type") === "2") throw new Error("暂不支持微信登录凭据刷新");
  const uin = pairs.get("uin") ?? "";
  const key = pairs.get("qm_keyst") || pairs.get("qqmusic_key");
  if (!uin || !valid(key)) throw new Error("QQ 登录凭据缺少 uin 或音乐密钥");
  const json = JSON.stringify({ req1: { module: "QQConnectLogin.LoginServer", method: "QQLogin", param: {
    expired_in: 7776000, musicid: uin, musickey: key,
  } } });
  const url = new URL(QQ_LOGIN_URL);
  url.search = "sign=" + qqLoginSign(json) + "&format=json&inCharset=utf8&outCharset=utf-8&data=" + encodeURIComponent(json);
  return url;
}

export function mergeQqRefreshReply(original: string, value: unknown): string {
  const obj = value as { code?: number; req1?: { code?: number; data?: { musickey?: unknown; musicid?: unknown } } } | null;
  const req = obj?.req1, key = req?.data?.musickey;
  if ((obj?.code != null && Number(obj.code) !== 0) || (req?.code != null && Number(req.code) !== 0) ||
    typeof key !== "string" || !valid(key.trim())) throw new Error("QQ 刷新未返回有效密钥");
  if (req?.data?.musicid != null) {
    const uin = qqRefreshPairs(original).get("uin");
    if (String(req.data.musicid).replace(/^0+(?=\d)/, "") !== uin?.replace(/^0+(?=\d)/, "")) throw new Error("QQ 刷新账号不一致");
  }
  return mergeCookie(original, [{ name: "qm_keyst", value: key.trim() }, { name: "qqmusic_key", value: key.trim() }]);
}

export async function refreshQqCookie(original: string, options: { signal?: AbortSignal; fetcher?: typeof fetch; onResponse?: (response: RefreshResponse) => void } = {}): Promise<string> {
  const target = buildQqRefreshRequest(original);
  const signal = options.signal ? AbortSignal.any([options.signal, AbortSignal.timeout(5500)]) : AbortSignal.timeout(5500);
  const response = await (options.fetcher ?? fetch)(target, { method: "GET", headers: { Cookie: buildQqRefreshCookie(original) }, redirect: "manual", signal });
  if (options.onResponse) {
    const captured = await captureRefreshResponse(response);
    options.onResponse(captured);
    if (!response.ok || captured.truncated) throw new Error("QQ 刷新请求失败");
    return mergeQqRefreshReply(original, JSON.parse(captured.body));
  }
  if (!response.ok) { await response.body?.cancel().catch(() => {}); throw new Error("QQ 刷新请求失败"); }
  return mergeQqRefreshReply(original, await response.json());
}
