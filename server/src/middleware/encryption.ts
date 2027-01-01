import type { NextFunction, Request, Response } from "express";
import { decrypt, encrypt, randomFullKey } from "../crypto/aesGcm";
import {
  buildV2RequestAad,
  buildV2ResponseAad,
  computeV2Signature,
  decryptV2,
  EMPTY_SHA256_HEX,
  ENC_V2_VER,
  encryptV2,
  extractRawPathAndQuery,
  FULL_KEY_HEX_LENGTH,
  HEADER_NONCE,
  HEADER_PLATFORM,
  HEADER_RANDOM,
  HEADER_SERVER_TIME,
  HEADER_SIGN,
  HEADER_TS,
  HEADER_VER,
  isAllowLegacyV1All,
  isValidEncPlatform,
  isValidRandomHex,
  isValidSignHex,
  resolvePlatformMasterKeys,
  sha256Hex,
  verifyV2SignatureConstantTime,
  type EncPlatform,
} from "../crypto/encryptionV2";
import { fail } from "../types/response";

const TS_WINDOW_MS = 5 * 60 * 1000;
const NONCE_TTL_MS = 10 * 60 * 1000; // 严格 >= 2 * TS_WINDOW_MS，防止时间窗边界重放
const NONCE_MAX = 50_000;
const TS_INT_RE = /^\d{10,16}$/;
const NONCE_RE = /^[A-Za-z0-9_-]{16,64}$/;

/**
 * 固定允许 V1 协议访问的更新检查必需路径（不受运营编辑明文白名单影响）。
 * 其中 /api/config/startup 与 /api/config/bootstrap 在 V1 通道下由路由层仅返回最小更新骨架，不泄露敏感配置。
 */
const LEGACY_V1_UPDATE_PATHS = new Set<string>([
  "/api/config/check-update",
  "/api/config/startup",
  "/api/config/bootstrap",
  "/api/config/desktop-startup",
]);

function isAdminPath(path: string): boolean {
  return path === "/api/admin" || path.startsWith("/api/admin/");
}

function isLegacyV1AllowedPath(path: string): boolean {
  return isAdminPath(path) || LEGACY_V1_UPDATE_PATHS.has(path) || isAllowLegacyV1All();
}

class TtlSet {
  private readonly map = new Map<string, number>();

  has(key: string): boolean {
    const expireAt = this.map.get(key);
    if (expireAt === undefined) return false;
    if (expireAt <= Date.now()) {
      this.map.delete(key);
      return false;
    }
    return true;
  }

  add(key: string, ttlMs: number): void {
    if (this.map.size >= NONCE_MAX) {
      this.evictExpired();
      if (this.map.size >= NONCE_MAX) {
        const firstKey = this.map.keys().next().value as string | undefined;
        if (firstKey !== undefined) this.map.delete(firstKey);
      }
    }
    this.map.set(key, Date.now() + ttlMs);
  }

  private evictExpired(): void {
    const now = Date.now();
    for (const [k, exp] of this.map.entries()) {
      if (exp <= now) this.map.delete(k);
    }
  }
}

export type PathMatcher = {
  match(path: string): boolean;
};

/**
 * 路径白名单匹配：
 * - 精确路径（不含 *）走全等匹配
 * - 以 /* 结尾视为前缀通配：匹配该前缀下所有子路径，并把"父路径自身"也视为命中
 *   (例 "/api/admin/*" 同时匹配 "/api/admin" 与 "/api/admin/login")
 * - 以 * 结尾（无 /）按字面前缀匹配
 * - 其余包含 * 的路径按单个路径片段通配（例如曲目封面路由）
 */
export function buildPathMatcher(plaintextPaths: string[]): PathMatcher {
  const exact = new Set<string>();
  const prefixes: string[] = [];
  const segmentPatterns: RegExp[] = [];
  for (const raw of plaintextPaths) {
    const p = raw.trim();
    if (!p) continue;
    if (p.endsWith("/*")) {
      const pre = p.slice(0, -2);
      if (pre.length > 0) {
        exact.add(pre);
        prefixes.push(`${pre}/`);
      }
    } else if (p.endsWith("*")) {
      prefixes.push(p.slice(0, -1));
    } else if (p.includes("*")) {
      const pattern = p
        .split("*")
        .map((part) => part.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"))
        .join("[^/]*");
      segmentPatterns.push(new RegExp(`^${pattern}$`));
    } else {
      exact.add(p);
    }
  }
  return {
    match(path: string): boolean {
      if (exact.has(path)) return true;
      for (const pre of prefixes) {
        if (path.startsWith(pre)) return true;
      }
      for (const pattern of segmentPatterns) {
        if (pattern.test(path)) return true;
      }
      return false;
    },
  };
}

type EnvelopeBody = {
  isEnc?: unknown;
  encData?: unknown;
};

type RequestPayload = {
  ts?: unknown;
  nonce?: unknown;
  p?: unknown;
};

function isEnvelope(v: unknown): v is { isEnc: boolean; encData: string } {
  if (!v || typeof v !== "object") return false;
  const o = v as EnvelopeBody;
  return o.isEnc === true && typeof o.encData === "string" && o.encData.length > 0;
}

function hasNonEmptyPlainBody(req: Request): boolean {
  if (req.method === "GET" || req.method === "HEAD") return false;
  if (req.body === undefined || req.body === null) return false;
  return (
    (typeof req.body === "object" && Object.keys(req.body as object).length > 0) ||
    typeof req.body === "string"
  );
}

/**
 * 当前生效的白名单匹配器（默认空白名单 = 全部走加密；启动时由 index.ts 装入）。
 * 暴露 setter 供管理端在运行时热替换：admin 修改后调用 setPlaintextPaths 立即生效，
 * 不需要重启服务。
 */
let currentMatcher: PathMatcher = buildPathMatcher([]);
let currentPaths: string[] = [];

export function setPlaintextPaths(paths: string[]): void {
  const cleaned = paths.filter((s): s is string => typeof s === "string" && s.trim().length > 0).map((s) => s.trim());
  currentPaths = cleaned;
  currentMatcher = buildPathMatcher(cleaned);
}

export function getPlaintextPaths(): string[] {
  return [...currentPaths];
}

function rejectUpgradeRequired(res: Response): void {
  res.status(401).json({
    ...fail("客户端安全协议版本过低，请更新到最新版本", 401),
    errorKey: "ENCRYPTION_UPGRADE_REQUIRED",
  });
}

/**
 * V1 解密请求体中的 `{ isEnc, encData }` 信封并校验 ts / nonce 防重放。
 * 校验失败时直接写入 401 响应并返回 false。
 */
function decryptV1EnvelopeBody(
  req: Request,
  res: Response,
  fullKey: string,
  nonceCache: TtlSet,
): boolean {
  let plain: string;
  try {
    plain = decrypt(fullKey, (req.body as { encData: string }).encData);
  } catch {
    res.status(401).json(fail("decrypt failed", 401));
    return false;
  }

  let payload: RequestPayload;
  try {
    payload = JSON.parse(plain) as RequestPayload;
  } catch {
    res.status(401).json(fail("invalid plaintext", 401));
    return false;
  }

  const ts = typeof payload.ts === "number" ? payload.ts : Number(payload.ts);
  const nonce = typeof payload.nonce === "string" ? payload.nonce : "";
  if (!Number.isFinite(ts) || Math.abs(Date.now() - ts) > TS_WINDOW_MS) {
    res.status(401).json(fail("ts expired", 401));
    return false;
  }
  if (!nonce) {
    res.status(401).json(fail("missing nonce", 401));
    return false;
  }
  const nonceKey = `v1:${nonce}`;
  if (nonceCache.has(nonceKey)) {
    res.status(401).json(fail("replay detected", 401));
    return false;
  }
  nonceCache.add(nonceKey, NONCE_TTL_MS);
  req.body = payload.p ?? {};
  return true;
}

type V2AuthResult = {
  platform: EncPlatform;
  masterKey: Buffer;
};

/**
 * V2 全请求验签与可选信封解密：
 * 顺序：基础头格式 & 时间窗 → 验签（恒定时间，绝不提前写 nonce） → 解密并核对 ts/nonce → 原子查写 nonce。
 */
function verifyAndDecryptV2Request(
  req: Request,
  res: Response,
  hasEncBody: boolean,
  nonceCache: TtlSet,
): V2AuthResult | null {
  const rawPlatform = (req.header(HEADER_PLATFORM) ?? "").trim().toLowerCase();
  if (!isValidEncPlatform(rawPlatform)) {
    res.status(401).json(fail("invalid request signature", 401));
    return null;
  }
  const platform: EncPlatform = rawPlatform;

  const masterKeys = resolvePlatformMasterKeys(platform);
  if (masterKeys.length === 0) {
    res.status(401).json(fail("invalid request signature", 401));
    return null;
  }

  const fullKey = (req.header(HEADER_RANDOM) ?? "").trim().toLowerCase();
  const tsStr = (req.header(HEADER_TS) ?? "").trim();
  const nonce = (req.header(HEADER_NONCE) ?? "").trim();
  const signHex = (req.header(HEADER_SIGN) ?? "").trim().toLowerCase();

  if (!isValidRandomHex(fullKey) || !TS_INT_RE.test(tsStr) || !NONCE_RE.test(nonce) || !isValidSignHex(signHex)) {
    res.status(401).json(fail("invalid request signature", 401));
    return null;
  }

  const ts = Number(tsStr);
  if (!Number.isSafeInteger(ts) || Math.abs(Date.now() - ts) > TS_WINDOW_MS) {
    res.status(401).json(fail("ts expired", 401));
    return null;
  }

  if (!hasEncBody && hasNonEmptyPlainBody(req)) {
    res.status(401).json(fail("encrypted body required", 401));
    return null;
  }

  const { encodedPath, sortedEncodedQuery } = extractRawPathAndQuery(req.originalUrl || req.path || "/");
  const encData = hasEncBody ? (req.body as { encData: string }).encData : "";
  const bodyHashHex = hasEncBody ? sha256Hex(encData) : EMPTY_SHA256_HEX;

  let matchedMasterKey: Buffer | null = null;
  for (const candidate of masterKeys) {
    const expected = computeV2Signature(candidate, {
      method: req.method,
      encodedPath,
      sortedEncodedQuery,
      bodyHashHex,
      ts: tsStr,
      nonce,
      platform,
      fullKeyHex: fullKey,
    });
    if (verifyV2SignatureConstantTime(expected, signHex)) {
      matchedMasterKey = candidate;
      break;
    }
  }
  if (!matchedMasterKey) {
    res.status(401).json(fail("invalid request signature", 401));
    return null;
  }

  let decryptedBody: unknown;
  if (hasEncBody) {
    let plain: string;
    try {
      const aad = buildV2RequestAad({
        method: req.method,
        encodedPath,
        ts: tsStr,
        nonce,
        platform,
      });
      plain = decryptV2(matchedMasterKey, fullKey, encData, aad);
    } catch {
      res.status(401).json(fail("decrypt failed", 401));
      return null;
    }

    let payload: RequestPayload;
    try {
      payload = JSON.parse(plain) as RequestPayload;
    } catch {
      res.status(401).json(fail("invalid plaintext", 401));
      return null;
    }

    const bodyTs = typeof payload.ts === "number" ? payload.ts : Number(payload.ts);
    const bodyNonce = typeof payload.nonce === "string" ? payload.nonce : "";
    if (!Number.isSafeInteger(bodyTs) || bodyTs !== ts || bodyNonce !== nonce) {
      res.status(401).json(fail("invalid request signature", 401));
      return null;
    }
    decryptedBody = payload.p ?? {};
  }

  // 所有密码学校验通过后再原子检查并写入 Nonce，防止假签名 DoS 污染缓存。
  const nonceKey = `v2:${platform}:${nonce}`;
  if (nonceCache.has(nonceKey)) {
    res.status(401).json(fail("replay detected", 401));
    return null;
  }
  nonceCache.add(nonceKey, NONCE_TTL_MS);

  if (hasEncBody) {
    req.body = decryptedBody;
  }
  return { platform, masterKey: matchedMasterKey };
}

/**
 * 端到端加密与全请求签名中间件。挂在 express.json() 之后、业务路由之前。
 * - 命中明文白名单：若请求体携带 `isEnc: true` 信封，按请求版本自动解密；响应保持明文直通。
 * - 非白名单路径：
 *   - `x-pm-enc-ver: 2`：按 `x-pm-enc-platform`（android / desktop / ios）走 V2 验签与 AES-128-GCM（含 AAD）加解密。
 *   - 缺省或 `x-pm-enc-ver: 1`：仅放行 `/api/admin/*`、固定更新检测路径或 `ENC_ALLOW_LEGACY_V1_ALL=true`，
 *     其余一律返回 401 `ENCRYPTION_UPGRADE_REQUIRED`。
 */
export function encryptionMiddleware() {
  const nonceCache = new TtlSet();

  return (req: Request, res: Response, next: NextFunction): void => {
    const isPlaintextPath = currentMatcher.match(req.path);
    const rawVer = (req.header(HEADER_VER) ?? "").trim();
    const encVer = rawVer === "" ? "1" : rawVer;
    const fullKey = (req.header(HEADER_RANDOM) ?? "").trim();
    const hasEncBody = req.method !== "GET" && req.method !== "HEAD" && isEnvelope(req.body);

    if (encVer !== "1" && encVer !== ENC_V2_VER) {
      res.status(401).json(fail("unsupported encryption version", 401));
      return;
    }

    if (isPlaintextPath) {
      if (hasEncBody) {
        if (encVer === ENC_V2_VER) {
          const auth = verifyAndDecryptV2Request(req, res, true, nonceCache);
          if (!auth) return;
          res.locals.encVersion = 2;
          res.locals.encPlatform = auth.platform;
          res.setHeader(HEADER_SERVER_TIME, String(Date.now()));
        } else {
          if (!fullKey || fullKey.length !== FULL_KEY_HEX_LENGTH) {
            res.status(401).json(fail("missing encryption header", 401));
            return;
          }
          if (!decryptV1EnvelopeBody(req, res, fullKey, nonceCache)) return;
          res.locals.encVersion = 1;
        }
      }
      next();
      return;
    }

    if (encVer === ENC_V2_VER) {
      const auth = verifyAndDecryptV2Request(req, res, hasEncBody, nonceCache);
      if (!auth) return;
      res.locals.encVersion = 2;
      res.locals.encPlatform = auth.platform;

      const respKey = randomFullKey();
      const origJson = res.json.bind(res);
      res.json = (payload: unknown) => {
        try {
          res.setHeader(HEADER_RANDOM, respKey);
          res.setHeader(HEADER_VER, ENC_V2_VER);
          res.setHeader(HEADER_PLATFORM, auth.platform);
          res.setHeader(HEADER_SERVER_TIME, String(Date.now()));
          const aad = buildV2ResponseAad(respKey, auth.platform);
          const enc = encryptV2(auth.masterKey, respKey, JSON.stringify(payload), aad);
          return origJson({ isEnc: true, encData: enc });
        } catch (e) {
          console.error(e);
          return origJson(fail("encrypt response failed", 500));
        }
      };

      next();
      return;
    }

    // V1 通道：仅保留 Admin 管理后台与检查更新必需接口，其余强制要求客户端升级。
    if (!isLegacyV1AllowedPath(req.path)) {
      rejectUpgradeRequired(res);
      return;
    }

    if (!fullKey || fullKey.length !== FULL_KEY_HEX_LENGTH) {
      res.status(401).json(fail("missing encryption header", 401));
      return;
    }

    if (hasEncBody) {
      if (!decryptV1EnvelopeBody(req, res, fullKey, nonceCache)) return;
    } else if (hasNonEmptyPlainBody(req)) {
      res.status(401).json(fail("encrypted body required", 401));
      return;
    }

    res.locals.encVersion = 1;
    const respKey = randomFullKey();
    const origJson = res.json.bind(res);
    res.json = (payload: unknown) => {
      try {
        res.setHeader(HEADER_RANDOM, respKey);
        res.setHeader(HEADER_VER, "1");
        const enc = encrypt(respKey, JSON.stringify(payload));
        return origJson({ isEnc: true, encData: enc });
      } catch (e) {
        console.error(e);
        return origJson(payload);
      }
    };

    next();
  };
}
