import { createHash } from "node:crypto";
import { parseCookie, validateCookie } from "./cookie";
import type { CredentialSource } from "./pool";
import { readQqIdentity } from "./qqCredential";

function sha256(value: string): string {
  return createHash("sha256").update(value, "utf8").digest("hex");
}

function validValue(value: string | undefined): string {
  const trimmed = value?.trim() ?? "";
  return trimmed && trimmed !== "null" && trimmed !== "undefined" ? trimmed : "";
}

function cookieLookup(rawCookie: string) {
  const pairs = parseCookie(rawCookie);
  const exact = new Map<string, string>();
  const lower = new Map<string, string>();
  for (const { name, value } of pairs) {
    if (!exact.has(name)) exact.set(name, value);
    const key = name.toLowerCase();
    if (!lower.has(key)) lower.set(key, value);
  }
  const get = (...keys: string[]) => {
    for (const key of keys) {
      const hit = validValue(exact.get(key)) || validValue(lower.get(key.toLowerCase()));
      if (hit) return hit;
    }
    return "";
  };
  const canonical = [...pairs]
    .sort((a, b) => a.name.localeCompare(b.name) || a.value.localeCompare(b.value))
    .map(p => `${p.name}=${p.value}`)
    .join("; ");
  return { get, canonical };
}

export function normalizeAccountId(value: unknown): string | undefined {
  if (typeof value !== "string" && typeof value !== "number") return undefined;
  const trimmed = String(value).trim();
  if (!trimmed || trimmed.length > 64 || /[\x00-\x1f\x7f]/.test(trimmed)) return undefined;
  return trimmed;
}

export function validateKgLiteCookie(rawCookie: string): string {
  const cookie = validateCookie(rawCookie);
  const { get } = cookieLookup(cookie);
  if (!get("token") || !/^\d{1,30}$/.test(get("userid")) || /^0+$/.test(get("userid"))) {
    throw new Error("酷狗概念版 Cookie 缺少有效的 token 或 userid");
  }
  const platform = get("KUGOU_API_PLATFORM");
  if (platform && platform.toLowerCase() !== "lite") throw new Error("Cookie 来自其他酷狗版本");
  return cookie;
}

export function validateContributedCookie(source: CredentialSource, rawCookie: string): string {
  if (source === "kg-lite") return validateKgLiteCookie(rawCookie);
  const cookie = validateCookie(rawCookie.trim());
  const { get } = cookieLookup(cookie);
  if (source === "kg") {
    if (!get("token") || !get("userid")) throw new Error("酷狗 Cookie 缺少必要字段");
  } else if (source === "wy") {
    if (!get("MUSIC_U")) throw new Error("网易云 Cookie 缺少 MUSIC_U");
  } else if (source === "qq") {
    readQqIdentity(cookie);
  }
  return cookie;
}

export function resolveCredentialFingerprint(
  source: CredentialSource,
  rawCookie: string,
  accountId?: unknown,
): string | null {
  let lookup;
  try {
    lookup = cookieLookup(rawCookie);
  } catch {
    return null;
  }
  const { get, canonical } = lookup;
  const normalizedId = normalizeAccountId(accountId);

  switch (source) {
    case "kg":
    case "kg-lite": {
      const uid = get("userid");
      return uid ? sha256(`${source}:uid:${source === "kg-lite" ? uid.replace(/^0+(?=\d)/, "") : uid}`) : null;
    }
    case "qq": {
      try { return sha256("qq:uid:" + readQqIdentity(rawCookie).id); } catch { return null; }
    }
    case "wy": {
      if (normalizedId && /^\d{1,20}$/.test(normalizedId)) return sha256(`wy:uid:${normalizedId}`);
      const musicU = get("MUSIC_U");
      return musicU ? sha256(`wy:music_u:${musicU}`) : null;
    }
    case "migu": {
      const uid = get("migu_music_uid", "migu_uid", "userid", "uid") || normalizedId;
      if (uid) return sha256(`migu:uid:${uid}`);
      const sid = get("migu_music_sid", "SESSION");
      return sha256(sid ? `migu:sid:${sid}` : `migu:raw:${canonical}`);
    }
    case "fivesing": {
      const uid = get("userid", "5sing_uid", "uid") || normalizedId;
      if (uid) return sha256(`fivesing:uid:${uid}`);
      const auth = get("5sing_auth");
      return sha256(auth ? `fivesing:auth:${auth}` : `fivesing:raw:${canonical}`);
    }
    case "qianqian": {
      const uid = get("uid", "userid", "passport_uid") || normalizedId;
      if (uid) return sha256(`qianqian:uid:${uid}`);
      const token = get("access_token", "token");
      return sha256(token ? `qianqian:token:${token}` : `qianqian:raw:${canonical}`);
    }
  }
}
