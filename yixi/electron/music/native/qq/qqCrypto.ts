import { constants, createCipheriv, createHash, publicEncrypt, randomBytes, randomInt } from "node:crypto";
import { inflateSync } from "node:zlib";

export const QIMEI_APP_KEY = "0AND0HD6FE4HY80F";
export const QIMEI_SECRET = "ZdJqM15EeO2zWc08";
export const QIMEI_EXTRA = '{"appKey":"0AND0HD6FE4HY80F"}';
export const QIMEI_SIGN_KEY = "qimei_qq_androidpzAuCmaFAaFaHrdakPjLIEqKrGnSOOvH";
const QIMEI_RSA_PUBLIC_KEY =
  "-----BEGIN PUBLIC KEY-----\n" +
  "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDEIxgwoutfwoJxcGQeedgP7FG9\n" +
  "qaIuS0qzfR8gWkrkTZKM2iWHn2ajQpBRZjMSoSf6+KJGvar2ORhBfpDXyVtZCKp\n" +
  "qLQ+FLkpncClKVIrBwv6PHyUvuCb0rIarmgDnzkfQAqVufEtR64iazGDKatvJ9y6\n" +
  "B9NMbHddGSAUmRTCrHQIDAQAB\n" +
  "-----END PUBLIC KEY-----";
const DEVICE_TOKEN_KEY = Buffer.from("lvcwmSYVr2Axv1gn", "utf8");
const DEVICE_TOKEN_IV = Buffer.from("Zs0ntDqG2jyhKN0c", "utf8");

const PART_1_INDEXES = [23, 14, 6, 36, 16, 7, 19];
const PART_2_INDEXES = [16, 1, 32, 12, 19, 27, 8, 5];
const SCRAMBLE_VALUES = [89, 39, 179, 150, 218, 82, 58, 252, 177, 52, 186, 123, 120, 64, 242, 133, 143, 161, 121, 179];

const QRC_3DES_KEY = Buffer.from("!@#)(*$%123ZXC!@!@#)(NHL", "ascii");
const SBOX = [
  [14,4,13,1,2,15,11,8,3,10,6,12,5,9,0,7,0,15,7,4,14,2,13,1,10,6,12,11,9,5,3,8,4,1,14,8,13,6,2,11,15,12,9,7,3,10,5,0,15,12,8,2,4,9,1,7,5,11,3,14,10,0,6,13],
  [15,1,8,14,6,11,3,4,9,7,2,13,12,0,5,10,3,13,4,7,15,2,8,15,12,0,1,10,6,9,11,5,0,14,7,11,10,4,13,1,5,8,12,6,9,3,2,15,13,8,10,1,3,15,4,2,11,6,7,12,0,5,14,9],
  [10,0,9,14,6,3,15,5,1,13,12,7,11,4,2,8,13,7,0,9,3,4,6,10,2,8,5,14,12,11,15,1,13,6,4,9,8,15,3,0,11,1,2,12,5,10,14,7,1,10,13,0,6,9,8,7,4,15,14,3,11,5,2,12],
  [7,13,14,3,0,6,9,10,1,2,8,5,11,12,4,15,13,8,11,5,6,15,0,3,4,7,2,12,1,10,14,9,10,6,9,0,12,11,7,13,15,1,3,14,5,2,8,4,3,15,0,6,10,10,13,8,9,4,5,11,12,7,2,14],
  [2,12,4,1,7,10,11,6,8,5,3,15,13,0,14,9,14,11,2,12,4,7,13,1,5,0,15,10,3,9,8,6,4,2,1,11,10,13,7,8,15,9,12,5,6,3,0,14,11,8,12,7,1,14,2,13,6,15,0,9,10,4,5,3],
  [12,1,10,15,9,2,6,8,0,13,3,4,14,7,5,11,10,15,4,2,7,12,9,5,6,1,13,14,0,11,3,8,9,14,15,5,2,8,12,3,7,0,4,10,1,13,11,6,4,3,2,12,9,5,15,10,11,14,1,7,6,0,8,13],
  [4,11,2,14,15,0,8,13,3,12,9,7,5,10,6,1,13,0,11,7,4,9,1,10,14,3,5,12,2,15,8,6,1,4,11,13,12,3,7,14,10,15,6,8,0,5,9,2,6,11,13,8,1,4,10,7,9,5,0,15,14,2,3,12],
  [13,2,8,4,6,15,11,1,10,9,3,14,5,0,12,7,1,15,13,8,10,3,7,4,12,5,6,11,0,14,9,2,7,11,4,1,9,12,14,2,0,6,10,13,15,3,5,8,2,1,14,7,4,10,8,13,15,12,9,0,3,5,6,11],
];
const KEY_RND_SHIFT = [1,1,2,2,2,2,2,2,1,2,2,2,2,2,2,1];
const KEY_PERM_C = [56,48,40,32,24,16,8,0,57,49,41,33,25,17,9,1,58,50,42,34,26,18,10,2,59,51,43,35];
const KEY_PERM_D = [62,54,46,38,30,22,14,6,61,53,45,37,29,21,13,5,60,52,44,36,28,20,12,4,27,19,11,3];
const KEY_COMP = [13,16,10,23,0,4,2,27,14,5,20,9,22,18,11,3,25,7,15,6,26,19,12,1,40,51,30,36,46,54,29,39,50,44,32,47,43,48,38,55,33,52,45,41,49,35,28,31];
const sboxBit = (a: number) => (a & 32) | ((a & 31) >>> 1) | ((a & 1) << 4);

export const md5Hex = (value: string | Buffer): string => createHash("md5").update(value).digest("hex");
export const randomHex = (bytes: number): string => randomBytes(bytes).toString("hex");

export function zzcSign(payload: string | Buffer): string {
  const hashHex = createHash("sha1").update(payload).digest("hex").toUpperCase();
  const part1 = PART_1_INDEXES.map((i) => hashHex[i]).join("");
  const part2 = PART_2_INDEXES.map((i) => hashHex[i]).join("");
  const part3 = Buffer.alloc(20);
  for (let i = 0; i < 20; i++) {
    part3[i] = SCRAMBLE_VALUES[i] ^ parseInt(hashHex.slice(i * 2, i * 2 + 2), 16);
  }
  const b64Part = part3.toString("base64").replace(/[\\/+=]/g, "");
  return `zzc${part1}${b64Part}${part2}`.toLowerCase();
}

export function hash33(s: string, h = 5381): number {
  for (let i = 0; i < s.length; i++) {
    h = (h << 5) + h + s.charCodeAt(i);
  }
  return h & 0x7fffffff;
}

export function getSearchId(): string {
  const e = BigInt(randomInt(1, 21));
  const t = e * 18014398509481984n;
  const n = BigInt(randomInt(0, 4194305)) * 4294967296n;
  const r = BigInt(Math.round(Date.now()) % 86400000);
  return (t + n + r).toString();
}

export function rsaEncryptQimei(plain: Buffer): string {
  return publicEncrypt({ key: QIMEI_RSA_PUBLIC_KEY, padding: constants.RSA_PKCS1_PADDING }, plain).toString("base64");
}

export function aesCbcBase64(plain: string | Buffer, key: Buffer, iv: Buffer = key): string {
  const cipher = createCipheriv("aes-128-cbc", key, iv);
  return Buffer.concat([cipher.update(plain), cipher.final()]).toString("base64");
}

export function calcDeviceToken(value: string): string {
  return aesCbcBase64(Buffer.from(value, "utf8"), DEVICE_TOKEN_KEY, DEVICE_TOKEN_IV);
}

function keySchedule(key: Buffer, encrypt: boolean): number[][] {
  const schedule = Array.from({ length: 16 }, () => [0, 0, 0, 0, 0, 0]);
  const v0 = (key[0] | (key[1] << 8) | (key[2] << 16) | (key[3] << 24)) >>> 0;
  const v1 = (key[4] | (key[5] << 8) | (key[6] << 16) | (key[7] << 24)) >>> 0;
  let c = 0, d = 0;
  for (let i = 0; i < KEY_PERM_C.length; i++) {
    const b = KEY_PERM_C[i];
    const bit = b < 32 ? (v0 >>> (31 - b)) & 1 : (v1 >>> (63 - b)) & 1;
    c = (c | (bit << (31 - i))) >>> 0;
  }
  for (let i = 0; i < KEY_PERM_D.length; i++) {
    const b = KEY_PERM_D[i];
    const bit = b < 32 ? (v0 >>> (31 - b)) & 1 : (v1 >>> (63 - b)) & 1;
    d = (d | (bit << (31 - i))) >>> 0;
  }
  for (let i = 0; i < 16; i++) {
    const sh = KEY_RND_SHIFT[i];
    c = (((c << sh) | (c >>> (28 - sh))) & 0xFFFFFFF0) >>> 0;
    d = (((d << sh) | (d >>> (28 - sh))) & 0xFFFFFFF0) >>> 0;
    const togen = encrypt ? i : 15 - i;
    for (let j = 0; j < 24; j++) {
      const bit = (c >>> (31 - KEY_COMP[j])) & 1;
      schedule[togen][j >> 3] |= bit << (7 - (j % 8));
    }
    for (let j = 24; j < 48; j++) {
      const bit = (d >>> (31 - (KEY_COMP[j] - 27))) & 1;
      schedule[togen][j >> 3] |= bit << (7 - (j % 8));
    }
  }
  return schedule;
}

function desF(state: number, rk: number[]): number {
  const s = state >>> 0;
  const t1 = (((s & 1) << 31) | ((s & 0xF8000000) >>> 1) | ((s & 0x1F800000) >>> 3) | ((s & 0x01F80000) >>> 5) | ((s & 0x001F8000) >>> 7)) >>> 0;
  const t2 = (((s & 0x0001F800) << 15) | ((s & 0x00001F80) << 13) | ((s & 0x000001F8) << 11) | ((s & 0x0000001F) << 9) | ((s & 0x80000000) >>> 23)) >>> 0;
  const k0 = ((t1 >>> 24) & 0xFF) ^ rk[0], k1 = ((t1 >>> 16) & 0xFF) ^ rk[1], k2 = ((t1 >>> 8) & 0xFF) ^ rk[2];
  const k3 = ((t2 >>> 24) & 0xFF) ^ rk[3], k4 = ((t2 >>> 16) & 0xFF) ^ rk[4], k5 = ((t2 >>> 8) & 0xFF) ^ rk[5];
  const out = (
    (SBOX[0][sboxBit(k0 >>> 2)] << 28) | (SBOX[1][sboxBit(((k0 & 3) << 4) | (k1 >>> 4))] << 24) |
    (SBOX[2][sboxBit(((k1 & 15) << 2) | (k2 >>> 6))] << 20) | (SBOX[3][sboxBit(k2 & 63)] << 16) |
    (SBOX[4][sboxBit(k3 >>> 2)] << 12) | (SBOX[5][sboxBit(((k3 & 3) << 4) | (k4 >>> 4))] << 8) |
    (SBOX[6][sboxBit(((k4 & 15) << 2) | (k5 >>> 6))] << 4) | SBOX[7][sboxBit(k5 & 63)]
  ) >>> 0;
  return (
    (((out >>> 16) & 1) << 31) | (((out >>> 25) & 1) << 30) | (((out >>> 12) & 1) << 29) | (((out >>> 11) & 1) << 28) |
    (((out >>> 3) & 1) << 27) | (((out >>> 20) & 1) << 26) | (((out >>> 4) & 1) << 25) | (((out >>> 15) & 1) << 24) |
    (((out >>> 31) & 1) << 23) | (((out >>> 17) & 1) << 22) | (((out >>> 9) & 1) << 21) | (((out >>> 6) & 1) << 20) |
    (((out >>> 27) & 1) << 19) | (((out >>> 14) & 1) << 18) | (((out >>> 1) & 1) << 17) | (((out >>> 22) & 1) << 16) |
    (((out >>> 30) & 1) << 15) | (((out >>> 24) & 1) << 14) | (((out >>> 8) & 1) << 13) | (((out >>> 18) & 1) << 12) |
    (((out >>> 0) & 1) << 11) | (((out >>> 5) & 1) << 10) | (((out >>> 29) & 1) << 9) | (((out >>> 23) & 1) << 8) |
    (((out >>> 13) & 1) << 7) | (((out >>> 19) & 1) << 6) | (((out >>> 2) & 1) << 5) | (((out >>> 26) & 1) << 4) |
    (((out >>> 10) & 1) << 3) | (((out >>> 21) & 1) << 2) | (((out >>> 28) & 1) << 1) | ((out >>> 7) & 1)
  ) >>> 0;
}

function desCryptBlock(block: Buffer, rk: number[][]): Buffer {
  const v0 = (block[0] | (block[1] << 8) | (block[2] << 16) | (block[3] << 24)) >>> 0;
  const v1 = (block[4] | (block[5] << 8) | (block[6] << 16) | (block[7] << 24)) >>> 0;
  let s0 = ((((v1>>>6)&1)<<31)|(((v1>>>14)&1)<<30)|(((v1>>>22)&1)<<29)|(((v1>>>30)&1)<<28)|(((v0>>>6)&1)<<27)|(((v0>>>14)&1)<<26)|(((v0>>>22)&1)<<25)|(((v0>>>30)&1)<<24)|(((v1>>>4)&1)<<23)|(((v1>>>12)&1)<<22)|(((v1>>>20)&1)<<21)|(((v1>>>28)&1)<<20)|(((v0>>>4)&1)<<19)|(((v0>>>12)&1)<<18)|(((v0>>>20)&1)<<17)|(((v0>>>28)&1)<<16)|(((v1>>>2)&1)<<15)|(((v1>>>10)&1)<<14)|(((v1>>>18)&1)<<13)|(((v1>>>26)&1)<<12)|(((v0>>>2)&1)<<11)|(((v0>>>10)&1)<<10)|(((v0>>>18)&1)<<9)|(((v0>>>26)&1)<<8)|(((v1>>>0)&1)<<7)|(((v1>>>8)&1)<<6)|(((v1>>>16)&1)<<5)|(((v1>>>24)&1)<<4)|(((v0>>>0)&1)<<3)|(((v0>>>8)&1)<<2)|(((v0>>>16)&1)<<1)|((v0>>>24)&1)) >>> 0;
  let s1 = ((((v1>>>7)&1)<<31)|(((v1>>>15)&1)<<30)|(((v1>>>23)&1)<<29)|(((v1>>>31)&1)<<28)|(((v0>>>7)&1)<<27)|(((v0>>>15)&1)<<26)|(((v0>>>23)&1)<<25)|(((v0>>>31)&1)<<24)|(((v1>>>5)&1)<<23)|(((v1>>>13)&1)<<22)|(((v1>>>21)&1)<<21)|(((v1>>>29)&1)<<20)|(((v0>>>5)&1)<<19)|(((v0>>>13)&1)<<18)|(((v0>>>21)&1)<<17)|(((v0>>>29)&1)<<16)|(((v1>>>3)&1)<<15)|(((v1>>>11)&1)<<14)|(((v1>>>19)&1)<<13)|(((v1>>>27)&1)<<12)|(((v0>>>3)&1)<<11)|(((v0>>>11)&1)<<10)|(((v0>>>19)&1)<<9)|(((v0>>>27)&1)<<8)|(((v1>>>1)&1)<<7)|(((v1>>>9)&1)<<6)|(((v1>>>17)&1)<<5)|(((v1>>>25)&1)<<4)|(((v0>>>1)&1)<<3)|(((v0>>>9)&1)<<2)|(((v0>>>17)&1)<<1)|((v0>>>25)&1)) >>> 0;
  for (let i = 0; i < 15; i++) {
    const prev = s1;
    s1 = (desF(s1, rk[i]) ^ s0) >>> 0;
    s0 = prev;
  }
  s0 = (desF(s1, rk[15]) ^ s0) >>> 0;
  const out = Buffer.alloc(8);
  out[3] = (((s1>>>24)&1)<<7)|(((s0>>>24)&1)<<6)|(((s1>>>16)&1)<<5)|(((s0>>>16)&1)<<4)|(((s1>>>8)&1)<<3)|(((s0>>>8)&1)<<2)|(((s1>>>0)&1)<<1)|((s0>>>0)&1);
  out[2] = (((s1>>>25)&1)<<7)|(((s0>>>25)&1)<<6)|(((s1>>>17)&1)<<5)|(((s0>>>17)&1)<<4)|(((s1>>>9)&1)<<3)|(((s0>>>9)&1)<<2)|(((s1>>>1)&1)<<1)|((s0>>>1)&1);
  out[1] = (((s1>>>26)&1)<<7)|(((s0>>>26)&1)<<6)|(((s1>>>18)&1)<<5)|(((s0>>>18)&1)<<4)|(((s1>>>10)&1)<<3)|(((s0>>>10)&1)<<2)|(((s1>>>2)&1)<<1)|((s0>>>2)&1);
  out[0] = (((s1>>>27)&1)<<7)|(((s0>>>27)&1)<<6)|(((s1>>>19)&1)<<5)|(((s0>>>19)&1)<<4)|(((s1>>>11)&1)<<3)|(((s0>>>11)&1)<<2)|(((s1>>>3)&1)<<1)|((s0>>>3)&1);
  out[7] = (((s1>>>28)&1)<<7)|(((s0>>>28)&1)<<6)|(((s1>>>20)&1)<<5)|(((s0>>>20)&1)<<4)|(((s1>>>12)&1)<<3)|(((s0>>>12)&1)<<2)|(((s1>>>4)&1)<<1)|((s0>>>4)&1);
  out[6] = (((s1>>>29)&1)<<7)|(((s0>>>29)&1)<<6)|(((s1>>>21)&1)<<5)|(((s0>>>21)&1)<<4)|(((s1>>>13)&1)<<3)|(((s0>>>13)&1)<<2)|(((s1>>>5)&1)<<1)|((s0>>>5)&1);
  out[5] = (((s1>>>30)&1)<<7)|(((s0>>>30)&1)<<6)|(((s1>>>22)&1)<<5)|(((s0>>>22)&1)<<4)|(((s1>>>14)&1)<<3)|(((s0>>>14)&1)<<2)|(((s1>>>6)&1)<<1)|((s0>>>6)&1);
  out[4] = (((s1>>>31)&1)<<7)|(((s0>>>31)&1)<<6)|(((s1>>>23)&1)<<5)|(((s0>>>23)&1)<<4)|(((s1>>>15)&1)<<3)|(((s0>>>15)&1)<<2)|(((s1>>>7)&1)<<1)|((s0>>>7)&1);
  return out;
}

/** 解密 QQ QRC 十六进制密文（自定义非标准 3DES-ECB + Zlib Inflate）。 */
export function decryptQrcHex(hex: string): string {
  const clean = hex.trim();
  if (!clean) return "";
  if (clean.length % 16 !== 0) throw new Error("无效 QRC 密文长度");
  const raw = Buffer.from(clean, "hex");
  const sched = [
    keySchedule(QRC_3DES_KEY.subarray(16, 24), false),
    keySchedule(QRC_3DES_KEY.subarray(8, 16), true),
    keySchedule(QRC_3DES_KEY.subarray(0, 8), false),
  ];
  const dec = Buffer.alloc(raw.length);
  for (let off = 0; off < raw.length; off += 8) {
    let b = raw.subarray(off, off + 8);
    b = desCryptBlock(b, sched[0]);
    b = desCryptBlock(b, sched[1]);
    b = desCryptBlock(b, sched[2]);
    b.copy(dec, off);
  }
  return inflateSync(dec, { maxOutputLength: 4 * 1024 * 1024 }).toString("utf8");
}
