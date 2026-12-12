import type { DbTransaction } from "../core/types";
import type { LoginSource } from "../../services/musicCredentials/loginUpstream";

export type ContributionLoginMode = "server_login" | "client_login";
export type LoginSettings = { baseUrl: string; sms: boolean; clientContributionEnabled?: boolean; loginMode?: ContributionLoginMode | "both"; defaultLoginMode?: ContributionLoginMode };
export function supportsServerContribution(c:LoginSettings){return Boolean(c.baseUrl&&c.clientContributionEnabled&&c.loginMode!=="client_login");}
export function supportsClientContribution(c:LoginSettings,source:string){return source==="kg-lite"&&(c.loginMode==="client_login"||c.loginMode==="both");}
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
