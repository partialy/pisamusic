import type { BootstrapConfig } from "../../db/configStore";
import { buildMusicCredentialBase, objectValue } from "../musicLinks/adapter";
import { requestProxyJson, type ProxyReply } from "../musicProxy/request";
import { parseCookie } from "./cookie";
import type { CredentialDiagnosticMode, CredentialDiagnosticProfile, CredentialDiagnosticResult, CredentialDiagnosticStep } from "./diagnosticTypes";
import type { RefreshResponse } from "./refreshResponse";

export type DiagnosticSource = "kg" | "wy" | "qq";
type Result = Omit<CredentialDiagnosticResult, "mode" | "checkedAt">;
type Read = (path: string, query?: Record<string, string>, service?: "music-service") => Promise<ProxyReply>;
type Appearance = Pick<CredentialDiagnosticProfile, "nickname" | "avatarUrl">;
type DiagnosticOptions = { fetcher?: typeof fetch; onStep?: (step: CredentialDiagnosticStep) => void };
const diagnosticBodyLimit = 64 * 1024;

function storedResponse(response: RefreshResponse): RefreshResponse {
  const body = Buffer.from(response.body, "utf8");
  if (body.length <= diagnosticBodyLimit) return response;
  return { ...response, body: body.subarray(0, diagnosticBodyLimit).toString("utf8"), truncated: true };
}

const appearanceHosts: Record<DiagnosticSource, string[]> = {
  kg: ["kugou.com", "kgimg.com"],
  wy: ["music.163.com", "music.126.net"],
  qq: ["qq.com", "qlogo.cn", "qpic.cn", "gtimg.cn"],
};

export function isDiagnosticSource(source: string): source is DiagnosticSource {
  return source === "kg" || source === "wy" || source === "qq";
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

function finishProfile(accountId: string, appearance: Appearance, isVip: boolean | null): Result {
  const profile = { accountId, ...appearance, isVip };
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
  const { expired: expiredFlag } = qqData(response);
  if (typeof expiredFlag !== "boolean") return unavailable(response);
  if (expiredFlag) return expired;
  if (mode === "login") return valid;

  const euin = ["euin", "encuin", "encryptUin", "encrypt_uin"].map(key => decodeQqEuin(cookies.get(key))).find(Boolean);
  const [memberResponse, homepageResponse] = await Promise.all([
    optional(read("qq/user/get_vip_info")),
    euin ? optional(read("qq/user/" + encodeURIComponent(euin) + "/homepage")) : null,
  ]);
  const member = qqData(memberResponse), identity = objectValue(member.identity);
  const flags = [flag(member.svip), flag(identity.vip), flag(identity.huge_vip)];
  const isVip = flags.includes(true) ? true : flags.every(value => value === false) ? false : null;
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
  return finishProfile(accountId, appearance, isVip);
}

async function checkKg(read: Read, cookies: Map<string, string>, mode: CredentialDiagnosticMode): Promise<Result> {
  const accountId = numericId(cookies.get("userid"));
  if (!accountId || !cookies.get("token")) return missing;
  const reply = await read("user/vip/detail");
  const body = objectValue(reply.body), data = objectValue(body.data);
  if (!available(reply) || Number(body.status) !== 1 || Number(body.error_code ?? 0) !== 0) return unavailable(reply);
  const vipId = numericId(data.userid);
  if (vipId && vipId !== accountId) return mismatched;
  if (mode === "login" && vipId) return valid;
  function profileData(reply: ProxyReply | null) {
    const body = objectValue(reply?.body);
    return reply && available(reply) && Number(body.status) === 1 && Number(body.error_code ?? 0) === 0
      && body.data && typeof body.data === "object" && !Array.isArray(body.data) ? objectValue(body.data) : null;
  }
  const currentProfile = await optional(read("kg/user/info", undefined, "music-service"));
  const legacyProfile = profileData(currentProfile) ? null : await optional(read("user/info"));
  const profile = profileData(currentProfile) ?? profileData(legacyProfile) ?? {};
  const profileId = numericId(profile.userid);
  if (profileId && profileId !== accountId) return mismatched;
  if (!profileId && !vipId) return unavailable(legacyProfile ?? currentProfile ?? reply);
  if (mode === "login") return valid;
  const appearance = safeAppearance("kg", profile.nickname ?? profile.username ?? data.nickname, profile.pic ?? profile.avatar ?? data.pic);
  return finishProfile(accountId, appearance, flag(data.is_vip) ?? flag(profile.is_vip));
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
  const vipReply = await optional(read("vip/info/v2", { uid: id }));
  const vipBody = objectValue(vipReply?.body), data = objectValue(vipBody.data);
  const expiry = ["associator", "musicPackage", "redplus"].map(key => objectValue(data[key]).expireTime)
    .filter((value): value is number => typeof value === "number" && Number.isFinite(value));
  const now = Number(data.now) > 0 ? Number(data.now) : Date.now();
  const isVip = vipReply && available(vipReply) && Number(vipBody.code) === 200 && expiry.length
    ? expiry.some(value => value > now) : null;
  return finishProfile(id, safeAppearance("wy", profile.nickname, profile.avatarUrl), isVip);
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
    const base = source === "qq" ? musicServiceBase() : trustedBase(buildMusicCredentialBase(source, bootstrap));
    const signal = AbortSignal.timeout(16_000);
    const read: Read = async (path, query, service) => {
      const url = new URL(path, service ? musicServiceBase() : base);
      if (source !== "qq") url.searchParams.set("timestamp", String(Date.now()));
      for (const [key, value] of Object.entries(query ?? {})) url.searchParams.set(key, value);
      const step: CredentialDiagnosticStep = { path: url.pathname, response: null };
      options.onStep?.(step);
      try {
        return await requestProxyJson(url, signing, { cookie, signal, fetcher: options.fetcher, bypassCache: source !== "qq", sendUpstreamKey: source !== "qq" && !service,
          onResponse: options.onStep ? response => { step.response = storedResponse(response); } : undefined });
      } catch (error) {
        step.error = step.response ? "上游响应无法作为账号资料解析" : "未收到上游响应";
        throw error;
      }
    };
    const cookies = new Map(parseCookie(cookie).map(({ name, value }) => [name, value]));
    if (source === "qq") return await checkQq(read, cookies, mode);
    if (source === "kg") return await checkKg(read, cookies, mode);
    return await checkWy(read, cookies, mode);
  } catch { return unavailable(); }
}
