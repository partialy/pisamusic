import { constants, createCipheriv, createDecipheriv, createHash, publicEncrypt, randomBytes } from "node:crypto";

export const LITE_APPID = "3116";
export const LITE_CLIENT_VERSION = "11440";
export const LITE_ANDROID_SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA";

export const LITE_TOKEN_KEY = "c24f74ca2820225badc01946dba4fdf7";
export const LITE_TOKEN_IV = "adc01946dba4fdf7";
export const LITE_T1_KEY = "5e4ef500e9597fe004bd09a46d8add98";
export const LITE_T1_IV = "04bd09a46d8add98";
export const LITE_T2_KEY = "fd14b35e3f81af3817a20ae7adae7020";
export const LITE_T2_IV = "17a20ae7adae7020";

const PUBLIC_LITE_RSA_PEM =
  "-----BEGIN PUBLIC KEY-----\n" +
  "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO0\n" +
  "1rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRT\n" +
  "XLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHc\n" +
  "Q08/q6ifSioBszvb3QiwIDAQAB\n" +
  "-----END PUBLIC KEY-----";

const KEY_CHARS = "0123456789abcdefghijklmnopqrstuvwxyz";

export function md5Hex(value: string): string {
  return createHash("md5").update(value, "utf8").digest("hex");
}

export function randomTempKey(length = 16): string {
  const bytes = randomBytes(length);
  let out = "";
  for (let i = 0; i < length; i++) {
    out += KEY_CHARS[bytes[i] % KEY_CHARS.length];
  }
  return out;
}

export function signParamsKey(dateTimeMs: number, profile = {appid: LITE_APPID as string|number, salt: LITE_ANDROID_SALT, clientver: LITE_CLIENT_VERSION as string|number}): string {
  return md5Hex(`${profile.appid}${profile.salt}${profile.clientver}${dateTimeMs}`);
}

export function aesEncryptFixed(plain: string, keyUtf8: string, ivUtf8: string): string {
  const cipher = createCipheriv(
    "aes-256-cbc",
    Buffer.from(keyUtf8, "utf8"),
    Buffer.from(ivUtf8, "utf8"),
  );
  return Buffer.concat([cipher.update(plain, "utf8"), cipher.final()]).toString("hex");
}

export function aesEncryptWithTempKey(plain: string, tempKey: string): string {
  const keyHex = md5Hex(tempKey);
  const ivHex = keyHex.slice(-16);
  return aesEncryptFixed(plain, keyHex, ivHex);
}

export function aesDecryptWithTempKey(hexCiphertext: string, tempKey: string): unknown {
  const clean = hexCiphertext.trim();
  if (!clean || clean.length % 2 !== 0) return undefined;
  const keyHex = md5Hex(tempKey);
  const ivHex = keyHex.slice(-16);
  const decipher = createDecipheriv(
    "aes-256-cbc",
    Buffer.from(keyHex, "utf8"),
    Buffer.from(ivHex, "utf8"),
  );
  const plain = Buffer.concat([
    decipher.update(Buffer.from(clean, "hex")),
    decipher.final(),
  ]).toString("utf8").trim();
  try {
    return JSON.parse(plain);
  } catch {
    return plain;
  }
}

export function mergeSecuParams(data: Record<string, unknown>, tempKey: string): Record<string, unknown> {
  const secu = typeof data.secu_params === "string" ? data.secu_params.trim() : "";
  if (!secu) return data;
  try {
    const decrypted = aesDecryptWithTempKey(secu, tempKey);
    if (decrypted && typeof decrypted === "object" && !Array.isArray(decrypted)) {
      return { ...data, ...(decrypted as Record<string, unknown>) };
    }
    if (typeof decrypted === "string" && decrypted.trim()) {
      return { ...data, token: decrypted.trim() };
    }
  } catch {
    // 解密失败时保留原响应，交由后续必填字段校验拦截
  }
  return data;
}

export function rsaEncryptNoPadding(plain: string, source: "kg" | "kg-lite" = "kg-lite"): string {
  const input = Buffer.from(plain, "utf8");
  if (input.byteLength > 128) throw new Error("RSA 明文超长");
  const padded = Buffer.alloc(128);
  input.copy(padded, 0);
  return publicEncrypt(
    { key: source === "kg-lite" ? PUBLIC_LITE_RSA_PEM : "-----BEGIN PUBLIC KEY-----\nMIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDIAG7QOELSYoIJvTFJhMpe1s/gbjDJX51HBNnEl5HXqTW6lQ7LC8jr9fWZTwusknp+sVGzwd40MwP6U5yDE27M/X1+UR4tvOGOqp94TJtQ1EPnWGWXngpeIW5GxoQGao1rmYWAu6oi1z9XkChrsUdC6DJE5E221wf/4WLFxwAtRQIDAQAB\n-----END PUBLIC KEY-----", padding: constants.RSA_NO_PADDING },
    padded,
  ).toString("hex");
}
