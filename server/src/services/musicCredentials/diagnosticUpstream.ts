import type { BootstrapConfig } from "../../db/configStore";
import { buildMusicCredentialBase, objectValue } from "../musicLinks/adapter";
import { requestProxyJson, type ProxyReply } from "../musicProxy/request";
import { getAppDb } from "../../db/appDb";
import { ensureKgCredentialDevice, isKgDeviceSource, type DeviceCredential } from "./kgCredentialDevice";
import { parseCookie } from "./cookie";
import { validateKgLiteCookie } from "./fingerprint";
import { normalizedQqCookie, qqExpired, readQqIdentity } from "./qqCredential";
import type { CredentialDiagnosticMode, CredentialDiagnosticProfile, CredentialDiagnosticResult, CredentialDiagnosticStep, VipDetailItem } from "./diagnosticTypes";
import { buildKgVipDetails, buildQqVipDetails, buildWyVipDetails, parseBeijingDateTime } from "./vipDetails";
import type { RefreshResponse } from "./refreshResponse";

export type DiagnosticSource = "kg" | "kg-lite" | "wy" | "qq";
type Result = Omit<CredentialDiagnosticResult, "mode" | "checkedAt">;
type Read = (path: string, query?: Record<string, string>, service?: "music-service") => Promise<ProxyReply>;
type Appearance = Pick<CredentialDiagnosticProfile, "nickname" | "avatarUrl">;
type DiagnosticOptions = { fetcher?: typeof fetch; onStep?: (step: CredentialDiagnosticStep) => void; signal?: AbortSignal; credential?: DeviceCredential };
const diagnosticBodyLimit = 64 * 1024;

function storedResponse(response: RefreshResponse): RefreshResponse {
  const body = Buffer.from(response.body, "utf8");
  if (body.length <= diagnosticBodyLimit) return response;
  return { ...response, body: body.subarray(0, diagnosticBodyLimit).toString("utf8"), truncated: true };
}

const appearanceHosts: Record<DiagnosticSource, string[]> = {
  kg: ["kugou.com", "kgimg.com"],
  "kg-lite": ["kugou.com", "kgimg.com"],
  wy: ["music.163.com", "music.126.net"],
  qq: ["qq.com", "qlogo.cn", "qpic.cn", "gtimg.cn"],
};

export function isDiagnosticSource(source: string): source is DiagnosticSource {
  return source === "kg" || source === "kg-lite" || source === "wy" || source === "qq";
}

function numericId(value: unknown): string | null {
  if (typeof value !== "string" && !(typeof value === "number" && Number.isSafeInteger(value))) return null;
  const id = String(value).trim().replace(/^o?0*/i, "");
  return /^\d{1,30}$/.test(id) ? id : null;
}

function flag(value: unknown): boolean | null {
  if (value === true || value === 1 || value === "1") return true;
  if (value === false || value === 0 || value === "0") return false;
  return null;
}

function safeAppearance(source: DiagnosticSource, name: unknown, picture: unknown): Appearance {
  const nickname = typeof name === "string" ? [...name.replace(/[\p{Cc}\u202a-\u202e\u2066-\u2069]/gu, "").trim()].slice(0, 100).join("") : "";
  let avatarUrl: string | null = null;
  if (typeof picture === "string" && picture.length <= 1024) {
    const value = picture.startsWith("//") ? "https:" + picture : picture;
    if (URL.canParse(value)) {
      const url = new URL(value);
      const knownHost = appearanceHosts[source].some(host => url.hostname === host || url.hostname.endsWith("." + host));
      if (knownHost && !url.username && !url.password && !url.port && (url.protocol === "http:" || url.protocol === "https:")) {
        url.protocol = "https:";
        avatarUrl = url.href;
      }
    }
  }
  return { nickname: nickname || null, avatarUrl };
}

function available(response: ProxyReply) {
  return response.status >= 200 && response.status < 300;
}

function unavailable(response?: ProxyReply): Result {
  return { status: "unavailable", message: "上游查询失败或响应无法确认登录状态", ...(response ? { httpStatus: response.status } : {}) };
}

const valid: Result = { status: "valid", message: "账号登录有效" };
const expired: Result = { status: "expired", message: "账号登录已过期，请更换凭据" };
const missing: Result = { status: "invalid", message: "凭据缺少有效的账号或登录字段" };
const mismatched: Result = { status: "invalid", message: "上游返回的账号与当前凭据不匹配" };

function finishProfile(accountId: string, appearance: Appearance, isVip: boolean | null,
  extra?: { vipExpiresAt?: number; vipDetails?: VipDetailItem[]; detail?: Record<string, unknown> }): Result {
  const profile: CredentialDiagnosticProfile = { accountId, ...appearance, isVip };
  if (extra?.vipExpiresAt !== undefined) profile.vipExpiresAt = extra.vipExpiresAt;
  if (extra?.vipDetails !== undefined) profile.vipDetails = extra.vipDetails;
  if (extra?.detail !== undefined) profile.detail = extra.detail;
  return profile.nickname && profile.avatarUrl && isVip !== null
    ? { status: "valid", message: "已获取用户信息", profile }
    : { status: "partial", message: "账号登录有效，部分用户信息暂未获取", profile };
}

function decodeQqEuin(value: unknown): string | null {
  if (typeof value !== "string") return null;
  try {
    const decoded = decodeURIComponent(value);
    return /^[a-zA-Z0-9_+*/=\-]{1,128}$/.test(decoded) ? decoded : null;
  } catch { return null; }
}

function qqData(response: ProxyReply | null) {
  const body = objectValue(response?.body);
  return response && available(response) && body.code === 0 ? objectValue(body.data) : {};
}

async function optional(read: Promise<ProxyReply>): Promise<ProxyReply | null> {
  try { return await read; } catch { return null; }
}

async function checkQq(read: Read, cookies: Map<string, string>, mode: CredentialDiagnosticMode): Promise<Result> {
  const loginType = cookies.get("login_type");
  const webId = loginType === "2" ? cookies.get("wxuin") : cookies.get("uin") || (!loginType ? cookies.get("wxuin") : undefined);
  const accountId = numericId(cookies.get("musicid") || webId);
  if (!accountId || !(cookies.get("musickey") || cookies.get("qm_keyst") || cookies.get("qqmusic_key"))) return missing;
  if (webId && numericId(webId) !== accountId) return mismatched;
  const response = await read("qq/login/check_expired");
  const expiredFlag = qqExpired(response.status, response.body);
  if (typeof expiredFlag !== "boolean") return unavailable(response);
  if (expiredFlag) return expired;
  if (mode === "login") return valid;
  if (mode === "membership") {
    const member = qqData(await optional(read("qq/user/get_vip_info")));
    const identity = objectValue(member.identity);
    const svip = flag(member.svip), vip = flag(identity.vip), hugeVip = flag(identity.huge_vip);
    const hugeVipEnd = parseBeijingDateTime(identity.huge_vip_end);
    const now = Date.now();
    const hugeRawEnd = identity.huge_vip_end;
    const malformedHugeEnd = hugeRawEnd != null && hugeRawEnd !== "" && hugeRawEnd !== 0 && hugeRawEnd !== "0" && hugeVipEnd === undefined;
    const hugeConflict = malformedHugeEnd || (hugeVip === true && hugeVipEnd !== undefined && hugeVipEnd <= now) || (hugeVip === false && hugeVipEnd !== undefined && hugeVipEnd > now);
    const hasFields = Object.keys(member).length > 0 && (svip !== null || vip !== null || hugeVip !== null);
    let isVip: boolean | null = null;
    if (hugeConflict && svip !== true && vip !== true) {
      isVip = null;
    } else if (svip === true || vip === true || (hugeVip === true && !hugeConflict)) {
      isVip = true;
    } else if (hasFields && svip === false && vip === false && hugeVip === false && !hugeConflict) {
      isVip = false;
    }
    const vipExpiresAt = hugeVip === true && hugeVipEnd !== undefined && hugeVipEnd > now ? hugeVipEnd : undefined;
    return finishProfile(accountId, { nickname: null, avatarUrl: null }, isVip, {
      vipExpiresAt,
      vipDetails: buildQqVipDetails(member, now),
      detail: { svip, vip, hugeVip, hugeVipEnd: hugeVipEnd ?? null },
    });
  }

  const euin = ["euin", "encuin", "encryptUin", "encrypt_uin"].map(key => decodeQqEuin(cookies.get(key))).find(Boolean);
  const [memberResponse, homepageResponse] = await Promise.all([
    optional(read("qq/user/get_vip_info")),
    euin ? optional(read("qq/user/" + encodeURIComponent(euin) + "/homepage")) : null,
  ]);
  const member = qqData(memberResponse), identity = objectValue(member.identity);
  const now = Date.now();
  const svip = flag(member.svip), vip = flag(identity.vip), huge = flag(identity.huge_vip);
  const end = parseBeijingDateTime(identity.huge_vip_end);
  const rawEnd = identity.huge_vip_end;
  const hugeKnown = huge !== null && ((end === undefined && (rawEnd == null || rawEnd === "" || rawEnd === 0 || rawEnd === "0")) || (end !== undefined && huge === (end > now)));
  const flags = [svip, vip, hugeKnown ? huge : null];
  const isVip = flags.includes(true) ? true : flags.every(value => value === false) ? false : null;
  const vipExpiresAt = huge === true && end !== undefined && end > now ? end : undefined;
  const home = objectValue(qqData(homepageResponse).base_info);
  let appearance = safeAppearance("qq", undefined, undefined);
  if (euin && decodeQqEuin(home.encrypted_uin) === euin) appearance = safeAppearance("qq", home.name, home.avatar);
  if (!appearance.nickname || !appearance.avatarUrl) {
    const lists = qqData(await optional(read("qq/user/" + accountId + "/created_songlists"))).playlists;
    for (const item of Array.isArray(lists) ? lists : []) {
      const owner = objectValue(item);
      if (numericId(owner.uin) !== accountId) continue;
      const fallback = safeAppearance("qq", owner.nick, owner.avatar);
      appearance = { nickname: appearance.nickname ?? fallback.nickname, avatarUrl: appearance.avatarUrl ?? fallback.avatarUrl };
      if (appearance.nickname && appearance.avatarUrl) break;
    }
  }
  return finishProfile(accountId, appearance, isVip, {
    vipExpiresAt,
    vipDetails: buildQqVipDetails(member, now),
    detail: { svip, vip, hugeVip: huge, hugeVipEnd: end ?? null },
  });
}

async function checkKg(read: Read, cookies: Map<string, string>, mode: CredentialDiagnosticMode, lite = false): Promise<Result> {
  const accountId = numericId(cookies.get("userid"));
  if (!accountId || !cookies.get("token")) return missing;
  const reply = await read("user/vip/detail");
  const body = objectValue(reply.body), data = objectValue(body.data);
  // KG/KL 会员检测接口约定：实际 HTTP 502 即凭证失效，与请求未收到响应不同。
  if (reply.status === 502 || Number(body.error_code) === 20017) return { ...expired, httpStatus: reply.status };
  if (!available(reply) || Number(body.status) !== 1 || Number(body.error_code ?? 0) !== 0) return unavailable(reply);
  const vipId = numericId(data.userid);
  if (vipId && vipId !== accountId) return mismatched;
  if (mode === "login" && vipId) return valid;
  function profileData(reply: ProxyReply | null) {
    const body = objectValue(reply?.body);
    return reply && available(reply) && Number(body.status) === 1 && Number(body.error_code ?? 0) === 0
      && body.data && typeof body.data === "object" && !Array.isArray(body.data) ? objectValue(body.data) : null;
  }
  const currentProfile = lite ? null : await optional(read("kg/user/info", undefined, "music-service"));
  const legacyProfile = profileData(currentProfile) ? null : await optional(read("user/info"));
  const profile = profileData(currentProfile) ?? profileData(legacyProfile) ?? {};
  const profileId = numericId(profile.userid);
  if (profileId && profileId !== accountId) return mismatched;
  if (!profileId && !vipId) return unavailable(legacyProfile ?? currentProfile ?? reply);
  if (mode === "login") return valid;
  if (mode === "membership" || mode === "profile") {
    if (lite) {
      const now = Date.now();
      const rows = Array.isArray(data.busi_vip) ? data.busi_vip : null;
      const products = rows?.map(objectValue).filter(row =>
        row.busi_type === "concept" && (row.product_type === "svip" || row.product_type === "tvip")
      ).map(row => {
        const value = flag(row.is_vip);
        const end = parseBeijingDateTime(row.vip_end_time);
        const rawEnd = row.vip_end_time;
        const noEnd = rawEnd == null || rawEnd === "" || rawEnd === 0 || rawEnd === "0";
        const state = value === true && end !== undefined && end > now ? true
          : value === false && (noEnd || (end !== undefined && end <= now)) ? false : null;
        return { type: row.product_type, isVip: value, end: end ?? null, state };
      }) ?? [];
      const active = products.filter(p => p.state === true);
      const knownInactive = ["svip", "tvip"].every(type => {
        const matches = products.filter(p => p.type === type);
        return matches.length > 0 && matches.every(p => p.state === false);
      });
      const isVip = active.length ? true : knownInactive ? false : null;
      const appearance = mode === "profile" ? safeAppearance("kg-lite", profile.nickname ?? profile.username, profile.pic ?? profile.avatar) : { nickname: null, avatarUrl: null };
      return finishProfile(accountId, appearance, isVip, {
        vipExpiresAt: active.length ? Math.max(...active.map(p => p.end!)) : undefined,
        vipDetails: buildKgVipDetails(data, now),
        detail: { products, sourceEndpoint: "user/vip/detail", membershipType: "concept" },
      });
    }
    const isVipFlag = flag(data.is_vip);
    const rawEnd = data.vip_end_time ?? data.vip_expire_time;
    const vipEnd = parseBeijingDateTime(rawEnd);
    const now = Date.now();
    let isVip: boolean | null = isVipFlag;
    if (rawEnd != null && rawEnd !== "" && rawEnd !== 0 && rawEnd !== "0" && vipEnd === undefined) isVip = null;
    if (isVipFlag === true && vipEnd !== undefined && vipEnd <= now) isVip = null;
    else if (isVipFlag === false && vipEnd !== undefined && vipEnd > now) isVip = null;
    return finishProfile(accountId, mode === "profile" ? safeAppearance("kg", profile.nickname ?? profile.username ?? data.nickname, profile.pic ?? profile.avatar ?? data.pic) : { nickname: null, avatarUrl: null }, isVip, {
      vipExpiresAt: isVip === true ? vipEnd : undefined,
      vipDetails: buildKgVipDetails(data, now),
      detail: { isVip: isVipFlag, vipType: data.vip_type ?? null, vipEnd: vipEnd ?? null },
    });
  }
  return valid;
}

async function checkWy(read: Read, cookies: Map<string, string>, mode: CredentialDiagnosticMode): Promise<Result> {
  if (!cookies.get("MUSIC_U")) return missing;
  const reply = await read("user/account");
  const body = objectValue(reply.body);
  if (Number(body.code) === 301) return expired;
  if (!available(reply) || Number(body.code) !== 200) return unavailable(reply);
  const account = objectValue(body.account), profile = objectValue(body.profile);
  const accountId = numericId(account.id), profileId = numericId(profile.userId);
  if (account.anonimousUser === true || account.anonymousUser === true || (!accountId && body.account === null)) return expired;
  if (accountId && profileId && accountId !== profileId) return mismatched;
  const id = accountId || profileId;
  if (!id) return unavailable(reply);
  if (mode === "login") return valid;
  const productKeys = ["associator", "musicPackage", "redplus"];
  const vipReply = await optional(read("vip/info/v2", { uid: id, ...(mode === "membership" ? { timestamp: String(Date.now()) } : {}) }));
  const vipBody = objectValue(vipReply?.body), data = objectValue(vipBody.data);
  const v2Confirmed = Boolean(vipReply && available(vipReply) && Number(vipBody.code) === 200);
  if (mode === "membership") {
    let activeData = data;
    let usedV1 = false;
    let confirmed = v2Confirmed;
    if (!v2Confirmed) {
      const v1Reply = await optional(read("vip/info", { uid: id, timestamp: String(Date.now()) }));
      const v1Body = objectValue(v1Reply?.body);
      if (v1Reply && available(v1Reply) && Number(v1Body.code) === 200) {
        activeData = objectValue(v1Body.data);
        usedV1 = true;
        confirmed = true;
      }
    }
    const vipAccountId = numericId(activeData.userId);
    if (vipAccountId && vipAccountId !== id) return mismatched;
    const products = productKeys.filter(key => Object.hasOwn(activeData, key)).map(key => activeData[key]);
    const expiry = products.map(product => objectValue(product).expireTime)
      .filter((value): value is number => typeof value === "number" && Number.isFinite(value));
    const now = typeof activeData.now === "number" && Number.isFinite(activeData.now) && activeData.now >= 1e12 ? activeData.now : Date.now();
    const end = Math.max(0, ...expiry);
    // 缺失产品不等于未开通；只有所有音乐产品明确无效才判非会员。
    const knownProductStatuses = productKeys.every(key => Object.hasOwn(activeData, key)) && products.every(product =>
      product === null || (typeof objectValue(product).expireTime === "number" && Number.isFinite(objectValue(product).expireTime) && Number(objectValue(product).expireTime) >= 0));
    const membership = confirmed && end > now ? true : confirmed && !usedV1 && knownProductStatuses ? false : null;
    return finishProfile(id, { nickname: null, avatarUrl: null }, membership, {
      vipExpiresAt: membership ? end : undefined,
      vipDetails: buildWyVipDetails(activeData, Date.now()),
      detail: { sourceEndpoint: usedV1 ? "v1" : "v2", vipEnd: end || null },
    });
  }
  const vipId = numericId(data.userId);
  if (vipId && vipId !== id) return mismatched;
  const expiry = productKeys.map(key => !Object.hasOwn(data,key) ? null : data[key] === null ? 0 : objectValue(data[key]).expireTime);
  const now = typeof data.now === "number" && Number.isFinite(data.now) && data.now >= 1e12 ? data.now : Date.now();
  const isVip = !v2Confirmed ? null : expiry.some(value => typeof value === "number" && Number.isFinite(value) && value > now) ? true : expiry.every(value => typeof value === "number" && Number.isFinite(value) && value >= 0) ? false : null;
  const validExpiries = expiry.filter((value): value is number => typeof value === "number" && Number.isFinite(value) && value > 0);
  const maxEnd = validExpiries.length ? Math.max(...validExpiries) : undefined;
  return finishProfile(id, safeAppearance("wy", profile.nickname, profile.avatarUrl), isVip, {
    vipExpiresAt: isVip === true ? maxEnd : undefined,
    vipDetails: buildWyVipDetails(data, Date.now()),
    detail: { sourceEndpoint: "v2", vipEnd: maxEnd ?? null },
  });
}

export async function diagnoseCredential(source: DiagnosticSource, mode: CredentialDiagnosticMode, cookie: string, bootstrap: BootstrapConfig,
  options: DiagnosticOptions = {}): Promise<Result> {
  const signing = bootstrap.gatewaySign;
  if (!signing?.secret) return { status: "unavailable", message: "音源网关签名未配置" };
  try {
    const trustedBase = (base: URL) => {
      if (base.protocol !== "https:" || base.username || base.password || base.search || base.hash) throw new Error("音源端点配置无效");
      if (!base.pathname.endsWith("/")) base.pathname += "/";
      return base;
    };
    const musicServiceBase = () => trustedBase(new URL(bootstrap.endpoints.msBaseUrl ?? ""));
    const qqServiceBase = () => trustedBase(new URL(
      bootstrap.musicSources?.sources.qq.serviceBaseUrl
        || bootstrap.endpoints.msBaseUrl
        || "",
    ));
    const base = source === "qq" ? qqServiceBase() : trustedBase(buildMusicCredentialBase(source, bootstrap));
    if (source === "kg-lite") {
      try { cookie = validateKgLiteCookie(cookie); } catch { return missing; }
    }
    if (isKgDeviceSource(source) && options.credential) {
      try { cookie=(await ensureKgCredentialDevice(getAppDb(),options.credential,base,signing,options.fetcher,options.signal)).cookie; }
      catch { return {status:"unavailable",message:"账号设备注册暂不可用"}; }
    }
    if (source === "qq") {
      try { readQqIdentity(cookie); cookie = normalizedQqCookie(cookie, true); }
      catch { return missing; }
    }
    const signal = options.signal ? AbortSignal.any([options.signal, AbortSignal.timeout(20_000)]) : AbortSignal.timeout(20_000);
    const read: Read = async (path, query, service) => {
      const url = new URL(path, service ? musicServiceBase() : base);
      if (source !== "qq") url.searchParams.set("timestamp", String(Date.now()));
      for (const [key, value] of Object.entries(query ?? {})) url.searchParams.set(key, value);
      const step: CredentialDiagnosticStep = { path: url.pathname, response: null };
      options.onStep?.(step);
      const kgVip = (source === "kg" || source === "kg-lite") && path === "user/vip/detail";
      let httpStatus: number | undefined;
      try {
        return await requestProxyJson(url, signing, { cookie, signal, fetcher: options.fetcher, bypassCache: true, sendUpstreamKey: source !== "qq" && !service,
          credentialHeader: source === "qq" ? "X-Music-Credential" : undefined,
          onResponse: options.onStep || kgVip ? response => {
            httpStatus = response.status;
            if (options.onStep) step.response = mode === "membership" ? response : storedResponse(response);
          } : undefined });
      } catch (error) {
        step.error = step.response ? "上游响应无法作为账号资料解析" : "未收到上游响应";
        if (kgVip && httpStatus === 502) return { status: httpStatus, body: null, setCookies: [] };
        throw error;
      }
    };
    const cookies = new Map(parseCookie(cookie).map(({ name, value }) => [name, value]));
    if (source === "qq") return await checkQq(read, cookies, mode);
    if (source === "kg" || source === "kg-lite") return await checkKg(read, cookies, mode, source === "kg-lite");
    return await checkWy(read, cookies, mode);
  } catch { return unavailable(); }
}
