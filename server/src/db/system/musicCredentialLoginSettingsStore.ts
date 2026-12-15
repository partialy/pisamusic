import type { DbTransaction } from "../core/types";
import type { LoginSource } from "../../services/musicCredentials/loginUpstream";

export type ContributionLoginMode = "server_login" | "client_login";
export type GlobalContributionLoginMode = "both" | "client_login" | "server_login" | "disabled";
export type LoginSettings = { baseUrl: string; sms: boolean; clientContributionEnabled?: boolean; loginMode?: ContributionLoginMode | "both"; defaultLoginMode?: ContributionLoginMode };
export const GLOBAL_CONTRIBUTION_LOGIN_MODE_KEY = "musicCredentials.contribution.loginMode";
export const globalContributionLoginModes = ["both", "client_login", "server_login", "disabled"] as const;
export function supportsServerContribution(c: LoginSettings, globalMode: GlobalContributionLoginMode = "both") {
  return (globalMode === "both" || globalMode === "server_login") && Boolean(c.baseUrl && c.clientContributionEnabled);
}
export function supportsClientContribution(globalMode: GlobalContributionLoginMode, source: string) {
  return (contributionLoginSources as readonly string[]).includes(source) && (globalMode === "both" || globalMode === "client_login");
}
export function validateGlobalContributionLoginMode(input: unknown): GlobalContributionLoginMode {
  const raw = typeof input === "string" ? input : (input as { loginMode?: unknown } | null)?.loginMode;
  if (typeof raw !== "string" || !(globalContributionLoginModes as readonly string[]).includes(raw)) {
    throw new Error("萤火登录模式无效");
  }
  return raw as GlobalContributionLoginMode;
}
export async function readGlobalContributionLoginMode(db: DbTransaction): Promise<{ loginMode: GlobalContributionLoginMode; explicit: boolean }> {
  const row = await db.queryOne<{ value_json: string }>("SELECT value_json FROM runtime_configs WHERE `key`=?", [GLOBAL_CONTRIBUTION_LOGIN_MODE_KEY]);
  if (row) {
    return { loginMode: validateGlobalContributionLoginMode(JSON.parse(row.value_json)), explicit: true };
  }
  const kgLite = await readLoginSettings(db, "kg-lite");
  if (kgLite.loginMode === "both") return { loginMode: "both", explicit: false };
  if (kgLite.loginMode === "client_login") return { loginMode: "client_login", explicit: false };
  return { loginMode: "server_login", explicit: false };
}
export async function writeGlobalContributionLoginMode(db: DbTransaction, input: unknown): Promise<{ loginMode: GlobalContributionLoginMode; explicit: true }> {
  const loginMode = validateGlobalContributionLoginMode(input);
  await db.execute(db.dialect === "mysql"
    ? "INSERT INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE value_json=VALUES(value_json),updated_at=VALUES(updated_at)"
    : "INSERT INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?) ON CONFLICT(`key`) DO UPDATE SET value_json=excluded.value_json,updated_at=excluded.updated_at",
    [GLOBAL_CONTRIBUTION_LOGIN_MODE_KEY, "萤火计划全局登录模式", JSON.stringify({ loginMode }), Date.now()]);
  return { loginMode, explicit: true };
}
export const loginSources = ["kg", "wy", "qq"] as const;
export const contributionLoginSources = [...loginSources, "kg-lite"] as const;
type LoginSettingsSource = LoginSource | "kg-lite";
const key = (source: LoginSettingsSource) => "musicCredentials.login." + source;
export function validateLoginSettings(input: unknown): LoginSettings {
  const value = input as Partial<LoginSettings> | null;
  if (!value || typeof value.baseUrl !== "string" || typeof value.sms !== "boolean" || value.baseUrl.length > 2048)
    throw new Error("登录服务配置无效");
  if (value.clientContributionEnabled !== undefined && typeof value.clientContributionEnabled !== "boolean")
    throw new Error("客户端投稿开关无效");
  if(value.loginMode!==undefined&&!["server_login","client_login","both"].includes(value.loginMode))throw new Error("投稿登录模式无效");
  if(value.defaultLoginMode!==undefined&&value.defaultLoginMode!=="server_login"&&value.defaultLoginMode!=="client_login")throw new Error("默认登录模式无效");
  if(value.loginMode&&value.loginMode!=="both"&&value.defaultLoginMode&&value.defaultLoginMode!==value.loginMode)throw new Error("默认登录模式未开放");
  const modes={...(value.loginMode?{loginMode:value.loginMode}:{}),...(value.defaultLoginMode?{defaultLoginMode:value.defaultLoginMode}:{})};
  const raw = value.baseUrl.trim();
  if (!raw) {
    if (value.sms || value.clientContributionEnabled) throw new Error("请先配置登录服务地址");
    return { baseUrl: "", sms: false, ...modes };
  }
  let url: URL;
  try { url = new URL(raw); } catch { throw new Error("登录服务地址格式无效"); }
  if (url.username || url.password || url.search || url.hash ||
      (url.protocol !== "https:" && !(url.protocol === "http:" && ["localhost", "127.0.0.1", "[::1]"].includes(url.hostname))))
    throw new Error("仅支持 HTTPS 或本机 HTTP 地址，不允许账号、查询参数或片段");
  if (!url.pathname.endsWith("/")) url.pathname += "/";
  return { baseUrl: url.href, sms: value.sms, ...modes, ...(value.clientContributionEnabled !== undefined ? { clientContributionEnabled: value.clientContributionEnabled } : {}) };
}
export async function readLoginSettings(db: DbTransaction, source: LoginSettingsSource): Promise<LoginSettings> {
  const row = await db.queryOne<{ value_json: string }>("SELECT value_json FROM runtime_configs WHERE `key`=?", [key(source)]);
  return row ? validateLoginSettings(JSON.parse(row.value_json)) : { baseUrl: "", sms: false };
}
export async function writeLoginSettings(db: DbTransaction, source: LoginSettingsSource, input: unknown): Promise<LoginSettings> {
  const settings = validateLoginSettings(input);
  const previous=await readLoginSettings(db,source);
  if(settings.loginMode===undefined&&previous.loginMode!==undefined)settings.loginMode=previous.loginMode;
  if(settings.defaultLoginMode===undefined&&previous.defaultLoginMode!==undefined)settings.defaultLoginMode=previous.defaultLoginMode;
  if(settings.loginMode&&settings.loginMode!=="both")settings.defaultLoginMode=settings.loginMode;
  if (settings.baseUrl && settings.clientContributionEnabled === undefined) {
    if ((await readLoginSettings(db,source)).clientContributionEnabled === true) settings.clientContributionEnabled = true;
  }
  await db.execute(db.dialect === "mysql"
    ? "INSERT INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE value_json=VALUES(value_json),updated_at=VALUES(updated_at)"
    : "INSERT INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?) ON CONFLICT(`key`) DO UPDATE SET value_json=excluded.value_json,updated_at=excluded.updated_at",
    [key(source), "音源登录服务配置 " + source, JSON.stringify(settings), Date.now()]);
  return settings;
}
