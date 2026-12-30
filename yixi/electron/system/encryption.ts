import { loadNativeDesktopCrypto } from "./nativeCryptoBridge";

export const ENC_V2_VER = "2";
export const PLATFORM_DESKTOP = "desktop";
export const HEADER_VER = "x-pm-enc-ver";
export const HEADER_PLATFORM = "x-pm-enc-platform";
export const HEADER_RANDOM = "x-pm-random";
export const HEADER_TS = "x-pm-ts";
export const HEADER_NONCE = "x-pm-nonce";
export const HEADER_SIGN = "x-pm-sign";
export const HEADER_SERVER_TIME = "x-pm-server-time";

export const EMPTY_SHA256_HEX = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

const FULL_KEY_LENGTH = 128;

export function randomFullKey(): string {
  return loadNativeDesktopCrypto().nativeRandomHex(FULL_KEY_LENGTH / 2);
}

export function randomNonce(): string {
  return loadNativeDesktopCrypto().nativeRandomHex(16);
}

export function sha256Hex(input: string): string {
  if (input.length === 0) return EMPTY_SHA256_HEX;
  return loadNativeDesktopCrypto().nativeSha256Hex(Buffer.from(input, "utf8"));
}

export function canonicalizeEncodedQuery(rawQuery: string): string {
  if (!rawQuery) return "";
  const parts = rawQuery.split("&").filter((part) => part.length > 0);
  if (parts.length === 0) return "";
  parts.sort((a, b) => (a < b ? -1 : a > b ? 1 : 0));
  return parts.join("&");
}

export function extractRawPathAndQuery(rawUrl: string): {
  encodedPath: string;
  sortedEncodedQuery: string;
} {
  const hashIdx = rawUrl.indexOf("#");
  const withoutFragment = hashIdx >= 0 ? rawUrl.slice(0, hashIdx) : rawUrl;
  const queryIdx = withoutFragment.indexOf("?");
  const rawPath = queryIdx >= 0 ? withoutFragment.slice(0, queryIdx) : withoutFragment;
  const rawQuery = queryIdx >= 0 ? withoutFragment.slice(queryIdx + 1) : "";
  return {
    encodedPath: rawPath.length > 0 ? rawPath : "/",
    sortedEncodedQuery: canonicalizeEncodedQuery(rawQuery),
  };
}

export type V2SignRequestParams = {
  method: string;
  encodedPath: string;
  sortedEncodedQuery: string;
  bodyHashHex: string;
  ts: string;
  nonce: string;
  randomHex: string;
};

export function signV2Request(params: V2SignRequestParams): string {
  return loadNativeDesktopCrypto().nativeSignRequest(
    params.method,
    params.encodedPath,
    params.sortedEncodedQuery,
    params.bodyHashHex,
    params.ts,
    params.nonce,
    params.randomHex,
  );
}

export type V2EncryptRequestParams = {
  randomHex: string;
  method: string;
  encodedPath: string;
  ts: string;
  nonce: string;
  plainJson: string;
};

export function encryptV2Request(params: V2EncryptRequestParams): string {
  return loadNativeDesktopCrypto().nativeEncryptRequest(
    params.randomHex,
    params.method,
    params.encodedPath,
    params.ts,
    params.nonce,
    Buffer.from(params.plainJson, "utf8"),
  );
}

export function decryptV2Response(respRandomHex: string, encData: string): string {
  return loadNativeDesktopCrypto()
    .nativeDecryptResponse(respRandomHex, encData)
    .toString("utf8");
}

/**
 * 第三方音源网关与代理登录响应旧格式解密（已下沉至 Rust N-API 原生层 pm_crypto_desktop.node）。
 */
export function decryptLegacyGateway(fullKeyHex: string, encData: string): string {
  return loadNativeDesktopCrypto()
    .nativeDecryptLegacyGateway(fullKeyHex, encData)
    .toString("utf8");
}
