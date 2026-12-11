import { parseCookie, validateCookie } from "../musicCredentials/cookie";

const HEADER_NAMES = ["accept", "authorization", "content-type", "x-goog-authuser", "x-origin", "cookie"] as const;

export function normalizeYoutubeBrowserCredential(raw: string): string {
  const error = () => new Error("browser.json 请求头格式无效");
  if (Buffer.byteLength(raw, "utf8") > 32768) throw error();
  let parsed: unknown;
  try { parsed = JSON.parse(raw.replace(/^\uFEFF/, "")); } catch { throw error(); }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) throw error();
  const headers = new Map<string, string>();
  for (const [name, value] of Object.entries(parsed)) {
    const key = name.toLowerCase();
    if (typeof value !== "string" || headers.has(key)) throw error();
    if ((HEADER_NAMES as readonly string[]).includes(key) && /[\x00-\x1f\x7f]/.test(value)) throw error();
    headers.set(key, value);
  }
  const origin = headers.get("x-origin") ?? headers.get("origin");
  if (origin !== "https://music.youtube.com" ||
      (headers.has("origin") && headers.get("origin") !== origin) ||
      !/\bSAPISIDHASH [^ ]+/.test(headers.get("authorization") ?? "") ||
      !/^\d{1,2}$/.test(headers.get("x-goog-authuser") ?? "")) throw error();

  let cookie: string;
  try { cookie = validateCookie(headers.get("cookie") ?? ""); } catch { throw error(); }
  if (!parseCookie(cookie).some(entry => entry.name === "SAPISID" && entry.value)) {
    throw new Error("browser.json 缺少 YouTube.js 所需的 SAPISID");
  }
  return JSON.stringify({
    accept: "*/*", authorization: headers.get("authorization"), "content-type": "application/json",
    "x-goog-authuser": headers.get("x-goog-authuser"), "x-origin": origin, cookie,
  });
}

export function youtubeCredentialForWorker(raw: string) {
  const parsed = JSON.parse(raw) as { cookie: string; "x-goog-authuser": string };
  return { cookie: parsed.cookie, accountIndex: Number(parsed["x-goog-authuser"]) };
}
