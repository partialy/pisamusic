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

export function buildQqRefreshRequest(cookie: string): URL {
  const pairs = new Map(parseCookie(cookie).map(pair => [pair.name, pair.value]));
  if (pairs.get("login_type") === "2") throw new Error("暂不支持微信登录凭据刷新");
  const uin = (pairs.get("uin") ?? "").replace(/\D/g, "");
  const key = pairs.get("qm_keyst") || pairs.get("qqmusic_key");
  if (!uin || !valid(key)) throw new Error("QQ 登录凭据缺少 uin 或音乐密钥");
  const json = JSON.stringify({ req1: { module: "QQConnectLogin.LoginServer", method: "QQLogin", param: {
    expired_in: 7776000, musicid: uin, musickey: key,
  } } });
  const url = new URL(QQ_LOGIN_URL);
  url.search = new URLSearchParams({ sign: qqLoginSign(json), format: "json", inCharset: "utf8", outCharset: "utf-8", data: json }).toString();
  return url;
}

export function mergeQqRefreshReply(original: string, value: unknown): string {
  const obj = value as { code?: number; req1?: { code?: number; data?: { musickey?: unknown; musicid?: unknown } } } | null;
  const req = obj?.req1, key = req?.data?.musickey;
  if ((obj?.code != null && Number(obj.code) !== 0) || (req?.code != null && Number(req.code) !== 0) ||
    typeof key !== "string" || !valid(key.trim())) throw new Error("QQ 刷新未返回有效密钥");
  if (req?.data?.musicid != null) {
    const uin = new Map(parseCookie(original).map(item => [item.name, item.value])).get("uin")?.replace(/\D/g, "");
    if (String(req.data.musicid).replace(/^0+(?=\d)/, "") !== uin?.replace(/^0+(?=\d)/, "")) throw new Error("QQ 刷新账号不一致");
  }
  return mergeCookie(original, [{ name: "qm_keyst", value: key.trim() }, { name: "qqmusic_key", value: key.trim() }]);
}

export async function refreshQqCookie(original: string, options: { signal?: AbortSignal; fetcher?: typeof fetch; onResponse?: (response: RefreshResponse) => void } = {}): Promise<string> {
  const target = buildQqRefreshRequest(original);
  const signal = options.signal ? AbortSignal.any([options.signal, AbortSignal.timeout(5500)]) : AbortSignal.timeout(5500);
  const response = await (options.fetcher ?? fetch)(target, { method: "GET", headers: { Cookie: original }, redirect: "manual", signal });
  if (options.onResponse) {
    const captured = await captureRefreshResponse(response);
    options.onResponse(captured);
    if (!response.ok || captured.truncated) throw new Error("QQ 刷新请求失败");
    return mergeQqRefreshReply(original, JSON.parse(captured.body));
  }
  if (!response.ok) { await response.body?.cancel().catch(() => {}); throw new Error("QQ 刷新请求失败"); }
  return mergeQqRefreshReply(original, await response.json());
}
