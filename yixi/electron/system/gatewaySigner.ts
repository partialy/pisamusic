import { randomNonce } from "./encryption";
import { loadNativeDesktopCrypto } from "./nativeCryptoBridge";
import type { GatewaySignConfig } from "./types";

const RESERVED_QUERY_KEYS = new Set(["s", "t", "n", "enc"]);

export function signGatewayUrl(method: string, rawUrl: string, body: string | Buffer, config: GatewaySignConfig) {
  const url = new URL(rawUrl);
  url.searchParams.delete("res-dec");

  const timestamp = Date.now().toString();
  const nonce = randomNonce();
  const bodyBytes = typeof body === "string" ? Buffer.from(body, "utf8") : body;
  const native = loadNativeDesktopCrypto();
  const bodyHashB64 = bodyBytes.length === 0 ? "" : native.nativeSha256Base64(bodyBytes);
  const signature = native.nativeSignGateway(
    method.toUpperCase(),
    url.pathname,
    canonicalQuery(url),
    bodyHashB64,
    timestamp,
    nonce,
    config.as ?? "",
    config.secret ?? "",
  );

  return {
    url: url.toString(),
    headers: {
      "res-dec": "1",
      t: timestamp,
      n: nonce,
      s: signature,
    },
  };
}

function canonicalQuery(url: URL) {
  const groups = new Map<string, string[]>();
  url.searchParams.forEach((value, key) => {
    if (RESERVED_QUERY_KEYS.has(key)) return;
    const list = groups.get(key) ?? [];
    list.push(value);
    groups.set(key, list);
  });
  return [...groups.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .flatMap(([key, values]) =>
      values.sort().map((value) => `${javaUrlEncode(key)}=${javaUrlEncode(value)}`)
    )
    .join("&");
}

function javaUrlEncode(value: string) {
  return Buffer.from(value, "utf8")
    .toString("binary")
    .split("")
    .map((char) => {
      const code = char.charCodeAt(0) & 0xff;
      if (code === 0x20) return "+";
      if (isJavaUrlEncodeSafe(code)) return String.fromCharCode(code);
      return `%${code.toString(16).toUpperCase().padStart(2, "0")}`;
    })
    .join("");
}

function isJavaUrlEncodeSafe(code: number) {
  return (
    (code >= 0x41 && code <= 0x5a) ||
    (code >= 0x61 && code <= 0x7a) ||
    (code >= 0x30 && code <= 0x39) ||
    code === 0x2d ||
    code === 0x5f ||
    code === 0x2e ||
    code === 0x2a
  );
}
