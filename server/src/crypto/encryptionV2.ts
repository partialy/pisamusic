import { createCipheriv, createDecipheriv, createHash, createHmac, randomBytes, timingSafeEqual } from "node:crypto";

export type EncPlatform = "android" | "desktop" | "ios";

export const ENC_V2_VER = "2";
export const HEADER_RANDOM = "x-pm-random";
export const HEADER_VER = "x-pm-enc-ver";
export const HEADER_PLATFORM = "x-pm-enc-platform";
export const HEADER_TS = "x-pm-ts";
export const HEADER_NONCE = "x-pm-nonce";
export const HEADER_SIGN = "x-pm-sign";
export const HEADER_SERVER_TIME = "x-pm-server-time";

export const FULL_KEY_HEX_LENGTH = 128;
export const EMPTY_SHA256_HEX = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

const IV_LENGTH = 12;
const TAG_LENGTH = 16;
const HEX_64_RE = /^[0-9a-f]{64}$/;
const HEX_128_RE = /^[0-9a-f]{128}$/;

/**
 * 仅在非生产环境且未显式配置 ENC_V2_ANDROID_PEPPER 时用于本地联调的默认开发 Pepper。
 * 生产环境务必通过 .env 配置独立的 ENC_V2_ANDROID_PEPPER 与 ENC_V2_ANDROID_CERT_SHA256。
 */
export const DEFAULT_DEV_ANDROID_PEPPER_HEX =
  "49763541bbd1d5766342f04128933d05006232143399bc1c4464179d39ede501";
export const DEFAULT_LOCAL_DEBUG_CERT_SHA256 =
  "19e388001d6459d4e99ef9c3425bc1ce523fa7ae4a1f94f17340ee6e223e7168";
/**
 * 仅在非生产环境且未显式配置 ENC_V2_DESKTOP_PEPPER 时用于本地联调的默认开发 Pepper。
 * 生产环境务必通过 .env 配置独立的 ENC_V2_DESKTOP_PEPPER 与 YIXI_ENC_V2_PEPPER_HEX。
 */
export const DEFAULT_DEV_DESKTOP_PEPPER_HEX =
  "a7bdf544f7a2095579ebe6146a4cef28f5014fbe3f287dcc540f6f04a7a56b57";

export function isValidEncPlatform(value: unknown): value is EncPlatform {
  return value === "android" || value === "desktop" || value === "ios";
}

export function isValidRandomHex(value: string): boolean {
  return HEX_128_RE.test(value);
}

export function isValidSignHex(value: string): boolean {
  return HEX_64_RE.test(value);
}

export function normalizeHex64(raw: string | undefined | null): string {
  if (!raw) return "";
  const cleaned = raw.trim().replace(/:/g, "").toLowerCase();
  return HEX_64_RE.test(cleaned) ? cleaned : "";
}

function parseHex64List(raw: string | undefined | null): string[] {
  if (!raw) return [];
  const out: string[] = [];
  for (const part of raw.split(",")) {
    const hex = normalizeHex64(part);
    if (hex) out.push(hex);
  }
  return out;
}

export function deriveAndroidMasterKey(
  pepperHex: string,
  certSha256Hex: string,
  packageName: string,
): Buffer {
  const pepper = normalizeHex64(pepperHex);
  const cert = normalizeHex64(certSha256Hex);
  const pkg = packageName.trim();
  if (!pepper) throw new Error("invalid android pepper hex");
  if (!cert) throw new Error("invalid android cert sha256 hex");
  if (!pkg) throw new Error("invalid android package name");
  const mac = createHmac("sha256", Buffer.from(pepper, "hex"));
  mac.update(Buffer.from(`${cert}|${pkg}|android|v2`, "utf8"));
  return mac.digest();
}

export function deriveDesktopMasterKey(pepperHex: string, appId: string): Buffer {
  const pepper = normalizeHex64(pepperHex);
  const normalizedAppId = appId.trim();
  if (!pepper) throw new Error("invalid desktop pepper hex");
  if (!normalizedAppId) throw new Error("invalid desktop appId");
  const mac = createHmac("sha256", Buffer.from(pepper, "hex"));
  mac.update(Buffer.from(`${normalizedAppId}|desktop|v2`, "utf8"));
  return mac.digest();
}

// iOS 使用独立的构建身份，兼容 IPA 重新签名。
export function deriveIOSMasterKey(pepperHex: string, appId: string): Buffer {
  const pepper = normalizeHex64(pepperHex);
  const normalizedAppId = appId.trim();
  if (!pepper) throw new Error("invalid ios pepper hex");
  if (!normalizedAppId) throw new Error("invalid ios appId");
  return createHmac("sha256", Buffer.from(pepper, "hex"))
    .update(`${normalizedAppId}|ios|v2`, "utf8").digest();
}

export function deriveV2AesKey(masterKey: Buffer, fullKeyHex: string): Buffer {
  if (masterKey.length !== 32) throw new Error("invalid masterKey length");
  if (!isValidRandomHex(fullKeyHex)) throw new Error("invalid fullKey hex");
  const mac = createHmac("sha256", masterKey);
  mac.update(Buffer.from(`enc|${fullKeyHex}`, "utf8"));
  return mac.digest().subarray(0, 16);
}

export function deriveV2SignKey(masterKey: Buffer, fullKeyHex: string): Buffer {
  if (masterKey.length !== 32) throw new Error("invalid masterKey length");
  if (!isValidRandomHex(fullKeyHex)) throw new Error("invalid fullKey hex");
  const mac = createHmac("sha256", masterKey);
  mac.update(Buffer.from(`sign|${fullKeyHex}`, "utf8"));
  return mac.digest();
}

export function sha256Hex(input: string): string {
  if (input.length === 0) return EMPTY_SHA256_HEX;
  return createHash("sha256").update(Buffer.from(input, "utf8")).digest("hex");
}

export function canonicalizeEncodedQuery(rawQuery: string): string {
  if (!rawQuery) return "";
  const parts = rawQuery.split("&").filter((part) => part.length > 0);
  if (parts.length === 0) return "";
  parts.sort((a, b) => (a < b ? -1 : a > b ? 1 : 0));
  return parts.join("&");
}

export function extractRawPathAndQuery(originalUrl: string): {
  encodedPath: string;
  sortedEncodedQuery: string;
} {
  const hashIdx = originalUrl.indexOf("#");
  const withoutFragment = hashIdx >= 0 ? originalUrl.slice(0, hashIdx) : originalUrl;
  const queryIdx = withoutFragment.indexOf("?");
  const rawPath = queryIdx >= 0 ? withoutFragment.slice(0, queryIdx) : withoutFragment;
  const rawQuery = queryIdx >= 0 ? withoutFragment.slice(queryIdx + 1) : "";
  return {
    encodedPath: rawPath.length > 0 ? rawPath : "/",
    sortedEncodedQuery: canonicalizeEncodedQuery(rawQuery),
  };
}

export type V2RequestAadParams = {
  method: string;
  encodedPath: string;
  ts: string;
  nonce: string;
  platform: EncPlatform;
};

export function buildV2RequestAad(params: V2RequestAadParams): Buffer {
  return Buffer.from(
    `req|${params.method.toUpperCase()}|${params.encodedPath}|${params.ts}|${params.nonce}|${params.platform}`,
    "utf8",
  );
}

export function buildV2ResponseAad(respRandomHex: string, platform: EncPlatform): Buffer {
  return Buffer.from(`resp|${respRandomHex}|${platform}`, "utf8");
}

export type V2SignatureParams = {
  method: string;
  encodedPath: string;
  sortedEncodedQuery: string;
  bodyHashHex: string;
  ts: string;
  nonce: string;
  platform: EncPlatform;
  fullKeyHex: string;
};

export function computeV2Signature(masterKey: Buffer, params: V2SignatureParams): string {
  const signKey = deriveV2SignKey(masterKey, params.fullKeyHex);
  const canonical = [
    params.method.toUpperCase(),
    params.encodedPath,
    params.sortedEncodedQuery,
    params.bodyHashHex,
    params.ts,
    params.nonce,
    params.platform,
  ].join("\n");
  const mac = createHmac("sha256", signKey);
  mac.update(Buffer.from(canonical, "utf8"));
  return mac.digest("hex");
}

export function verifyV2SignatureConstantTime(expectedHex: string, actualHex: string): boolean {
  if (!HEX_64_RE.test(expectedHex) || !HEX_64_RE.test(actualHex)) return false;
  const a = Buffer.from(expectedHex, "hex");
  const b = Buffer.from(actualHex, "hex");
  return a.length === b.length && timingSafeEqual(a, b);
}

export function encryptV2(
  masterKey: Buffer,
  fullKeyHex: string,
  plain: string,
  aad: Buffer,
): string {
  const key = deriveV2AesKey(masterKey, fullKeyHex);
  const iv = randomBytes(IV_LENGTH);
  const cipher = createCipheriv("aes-128-gcm", key, iv);
  cipher.setAAD(aad);
  const ct = Buffer.concat([cipher.update(plain, "utf8"), cipher.final()]);
  const tag = cipher.getAuthTag();
  return base64UrlEncode(Buffer.concat([iv, ct, tag]));
}

export function decryptV2(
  masterKey: Buffer,
  fullKeyHex: string,
  encDataB64Url: string,
  aad: Buffer,
): string {
  const key = deriveV2AesKey(masterKey, fullKeyHex);
  const raw = base64UrlDecode(encDataB64Url);
  if (raw.length < IV_LENGTH + TAG_LENGTH) {
    throw new Error("encData too short");
  }
  const iv = raw.subarray(0, IV_LENGTH);
  const tag = raw.subarray(raw.length - TAG_LENGTH);
  const ct = raw.subarray(IV_LENGTH, raw.length - TAG_LENGTH);
  const decipher = createDecipheriv("aes-128-gcm", key, iv);
  decipher.setAAD(aad);
  decipher.setAuthTag(tag);
  const plain = Buffer.concat([decipher.update(ct), decipher.final()]);
  return plain.toString("utf8");
}

export function resolvePlatformMasterKeys(platform: EncPlatform): Buffer[] {
  const isProd = process.env.NODE_ENV === "production";
  const dedupe = new Set<string>();
  const keys: Buffer[] = [];
  const pushKey = (key: Buffer) => {
    const id = key.toString("hex");
    if (dedupe.has(id)) return;
    dedupe.add(id);
    keys.push(key);
  };

  if (platform === "android") {
    const rawReleasePepper = process.env.ENC_V2_ANDROID_PEPPER?.trim() ?? "";
    const rawReleaseCerts = process.env.ENC_V2_ANDROID_CERT_SHA256?.trim() ?? "";
    const hasExplicitReleaseConfig = rawReleasePepper.length > 0 || rawReleaseCerts.length > 0;
    const releasePepper = normalizeHex64(rawReleasePepper);
    const releaseCerts = parseHex64List(rawReleaseCerts);
    const releasePkg = process.env.ENC_V2_ANDROID_PACKAGE?.trim() || "cn.partialy.pm";
    if (releasePepper && releaseCerts.length > 0) {
      for (const cert of releaseCerts) {
        pushKey(deriveAndroidMasterKey(releasePepper, cert, releasePkg));
      }
    }

    const configuredDebugCerts = parseHex64List(process.env.ENC_V2_ANDROID_DEBUG_CERT_SHA256);
    const allowDefaultDevAndroid = !isProd && !hasExplicitReleaseConfig;
    const debugPepper =
      normalizeHex64(process.env.ENC_V2_ANDROID_DEBUG_PEPPER) ||
      releasePepper ||
      (allowDefaultDevAndroid ? DEFAULT_DEV_ANDROID_PEPPER_HEX : "");
    const debugCerts =
      configuredDebugCerts.length > 0
        ? configuredDebugCerts
        : allowDefaultDevAndroid
          ? [DEFAULT_LOCAL_DEBUG_CERT_SHA256]
          : [];
    const debugPkg = process.env.ENC_V2_ANDROID_DEBUG_PACKAGE?.trim() || "cn.partialy.pm.debug";
    if (debugPepper && debugCerts.length > 0) {
      for (const cert of debugCerts) {
        pushKey(deriveAndroidMasterKey(debugPepper, cert, debugPkg));
      }
    }
    return keys;
  }

  if (platform === "ios") {
    const releasePepper = normalizeHex64(process.env.ENC_V2_IOS_PEPPER);
    const debugPepper = normalizeHex64(process.env.ENC_V2_IOS_DEBUG_PEPPER);
    if (releasePepper) {
      pushKey(deriveIOSMasterKey(releasePepper, process.env.ENC_V2_IOS_APP_ID?.trim() || "cn.partialy.PisaMusic"));
    }
    if (debugPepper) {
      pushKey(deriveIOSMasterKey(debugPepper, process.env.ENC_V2_IOS_DEBUG_APP_ID?.trim() || "cn.partialy.PisaMusic.debug"));
    }
    return keys;
  }

  // desktop 平台：一旦显式配置 ENC_V2_DESKTOP_PEPPER，立即屏蔽默认开发密钥（不依赖 NODE_ENV）。
  const rawDesktopPepper = process.env.ENC_V2_DESKTOP_PEPPER?.trim() ?? "";
  const desktopPepper =
    normalizeHex64(rawDesktopPepper) ||
    (!isProd && rawDesktopPepper.length === 0 ? DEFAULT_DEV_DESKTOP_PEPPER_HEX : "");
  const desktopAppId = process.env.ENC_V2_DESKTOP_APP_ID?.trim() || "cn.partialy.yixi";
  if (desktopPepper && desktopAppId) {
    pushKey(deriveDesktopMasterKey(desktopPepper, desktopAppId));
  }
  return keys;
}

export function isAllowLegacyV1All(): boolean {
  return process.env.ENC_ALLOW_LEGACY_V1_ALL?.trim().toLowerCase() === "true";
}

function base64UrlEncode(buf: Buffer): string {
  return buf
    .toString("base64")
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/g, "");
}

function base64UrlDecode(s: string): Buffer {
  const std = s.replace(/-/g, "+").replace(/_/g, "/");
  const padLen = (4 - (std.length % 4)) % 4;
  return Buffer.from(std + "=".repeat(padLen), "base64");
}
