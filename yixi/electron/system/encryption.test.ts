import { createCipheriv, createDecipheriv, createHmac, randomBytes } from "node:crypto";
import { describe, expect, it } from "vitest";
import {
  canonicalizeEncodedQuery,
  decryptLegacyGateway,
  decryptV2Response,
  EMPTY_SHA256_HEX,
  encryptV2Request,
  extractRawPathAndQuery,
  randomFullKey,
  randomNonce,
  sha256Hex,
  signV2Request,
} from "./encryption";
import { signGatewayUrl } from "./gatewaySigner";
import { loadNativeDesktopCrypto } from "./nativeCryptoBridge";

const EXPECTED_DEV_DESKTOP_PEPPER =
  "a7bdf544f7a2095579ebe6146a4cef28f5014fbe3f287dcc540f6f04a7a56b57";
const DESKTOP_APP_ID = "cn.partialy.yixi";

function deriveMasterKey(): Buffer {
  return createHmac("sha256", Buffer.from(EXPECTED_DEV_DESKTOP_PEPPER, "hex"))
    .update(`${DESKTOP_APP_ID}|desktop|v2`)
    .digest();
}

function deriveSubKey(masterKey: Buffer, label: string, randomHex: string): Buffer {
  return createHmac("sha256", masterKey).update(`${label}|${randomHex}`).digest();
}

describe("yixi Desktop V2 native Rust N-API encryption", () => {
  it("generates CSPRNG hex tokens and computes SHA-256 vectors via native addon", () => {
    expect(randomFullKey()).toMatch(/^[0-9a-f]{128}$/);
    expect(randomNonce()).toMatch(/^[0-9a-f]{32}$/);
    expect(sha256Hex("")).toBe(EMPTY_SHA256_HEX);
    expect(sha256Hex("abc")).toBe(
      "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
    );
    expect(canonicalizeEncodedQuery("z=1&a=%E4%B8%AD&&b=2")).toBe("a=%E4%B8%AD&b=2&z=1");
    expect(extractRawPathAndQuery("/api/search/v2?b=2&a=1#hash")).toEqual({
      encodedPath: "/api/search/v2",
      sortedEncodedQuery: "a=1&b=2",
    });
  });

  it("signs requests identically to Server HMAC-SHA256 canonical format", () => {
    const masterKey = deriveMasterKey();
    const randomHex = randomFullKey();
    const nonce = randomNonce();
    const ts = "1735300000000";
    const sign = signV2Request({
      method: "GET",
      encodedPath: "/api/test/echo",
      sortedEncodedQuery: "a=1&b=2",
      bodyHashHex: EMPTY_SHA256_HEX,
      ts,
      nonce,
      randomHex,
    });
    const signKey = deriveSubKey(masterKey, "sign", randomHex);
    const expected = createHmac("sha256", signKey)
      .update(`GET\n/api/test/echo\na=1&b=2\n${EMPTY_SHA256_HEX}\n${ts}\n${nonce}\ndesktop`)
      .digest("hex");
    expect(sign).toBe(expected);
  });

  it("encrypts requests with AAD and decrypts server responses including emoji", () => {
    const masterKey = deriveMasterKey();
    const reqRandom = randomFullKey();
    const nonce = randomNonce();
    const ts = "1735300000000";
    const plain = JSON.stringify({ ts: Number(ts), nonce, p: { title: "晴天🎵" } });
    const encData = encryptV2Request({
      randomHex: reqRandom,
      method: "POST",
      encodedPath: "/api/test/echo",
      ts,
      nonce,
      plainJson: plain,
    });

    const raw = Buffer.from(encData.replace(/-/g, "+").replace(/_/g, "/"), "base64");
    const iv = raw.subarray(0, 12);
    const tag = raw.subarray(raw.length - 16);
    const ct = raw.subarray(12, raw.length - 16);
    const aesKey = deriveSubKey(masterKey, "enc", reqRandom).subarray(0, 16);
    const wrongAad = Buffer.from(`req|POST|/api/other|${ts}|${nonce}|desktop`, "utf8");
    const goodAad = Buffer.from(`req|POST|/api/test/echo|${ts}|${nonce}|desktop`, "utf8");

    const dBad = createDecipheriv("aes-128-gcm", aesKey, iv);
    dBad.setAAD(wrongAad);
    dBad.setAuthTag(tag);
    expect(() => Buffer.concat([dBad.update(ct), dBad.final()])).toThrow();

    const dGood = createDecipheriv("aes-128-gcm", aesKey, iv);
    dGood.setAAD(goodAad);
    dGood.setAuthTag(tag);
    expect(Buffer.concat([dGood.update(ct), dGood.final()]).toString("utf8")).toBe(plain);

    const respRandom = randomFullKey();
    const respAesKey = deriveSubKey(masterKey, "enc", respRandom).subarray(0, 16);
    const respIv = randomBytes(12);
    const respPlain = JSON.stringify({ code: 0, data: { msg: "ok🎶" } });
    const cipher = createCipheriv("aes-128-gcm", respAesKey, respIv);
    cipher.setAAD(Buffer.from(`resp|${respRandom}|desktop`, "utf8"));
    const respCt = Buffer.concat([cipher.update(respPlain, "utf8"), cipher.final()]);
    const respTag = cipher.getAuthTag();
    const respEnc = Buffer.concat([respIv, respCt, respTag])
      .toString("base64")
      .replace(/\+/g, "-")
      .replace(/\//g, "_")
      .replace(/=+$/g, "");
    expect(decryptV2Response(respRandom, respEnc)).toBe(respPlain);

    // Tampered response must fail
    const badTag = Buffer.from(respTag);
    badTag[0] ^= 0xff;
    const badEnc = Buffer.concat([respIv, respCt, badTag])
      .toString("base64")
      .replace(/\+/g, "-")
      .replace(/\//g, "_")
      .replace(/=+$/g, "");
    expect(() => decryptV2Response(respRandom, badEnc)).toThrow();
  });

  it("signs gateway requests and decrypts legacy gateway responses natively", () => {
    const native = loadNativeDesktopCrypto();
    expect(native.nativeSha256Base64(Buffer.alloc(0))).toBe("");
    expect(native.nativeSha256Base64(Buffer.from('{"amount":100}', "utf8"))).toBe(
      "TUu+Wcaq0iRCzeGZpqil8DRAX814+1qBwk7ySd4cRfE=",
    );
    const sig = native.nativeSignGateway(
      "GET",
      "/kg-service/search",
      "keywords=a+b&res-dec=1&type=special",
      "",
      "1700000000000",
      "abcdef",
      "yixivip",
      "test-secret",
    );
    expect(sig).toBe("1JlpR/+p8WwArz+i+sMlXuYDWQ8U/N7py1keCyX4XzM=");

    // Empty config falls back to native embedded defaults matching explicit defaults
    const signedDefault = signGatewayUrl("GET", "https://gateway.partialy.cn/a?b=2&a=1", "", {
      secret: "",
      as: "",
    });
    const expectedDefault = native.nativeSignGateway(
      "GET",
      "/a",
      "a=1&b=2",
      "",
      signedDefault.headers.t,
      signedDefault.headers.n,
      "yixivip",
      "partialypartialypartialypartialy",
    );
    expect(signedDefault.headers.s).toBe(expectedDefault);

    // Legacy gateway decrypt roundtrip
    const fullKey = randomFullKey();
    const key = createHmac("sha256", Buffer.from("pisamusicpartial", "utf8"))
      .update(fullKey, "utf8")
      .digest()
      .subarray(0, 16);
    const iv = randomBytes(12);
    const cipher = createCipheriv("aes-128-gcm", key, iv);
    const ct = Buffer.concat([cipher.update("网关测试🎵", "utf8"), cipher.final()]);
    const tag = cipher.getAuthTag();
    const enc = Buffer.concat([iv, ct, tag])
      .toString("base64")
      .replace(/\+/g, "-")
      .replace(/\//g, "_")
      .replace(/=+$/g, "");
    expect(decryptLegacyGateway(fullKey, enc)).toBe("网关测试🎵");
  });
});
