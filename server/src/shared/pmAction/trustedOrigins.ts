// Generated from shared/pm-action/trusted-origins.ts.template.
export const TRUSTED_ACTION_ORIGINS_ID = "trusted_action_origins";
export const BUILTIN_ACTION_ORIGINS = ["https://pisamusic.partialy.cn", "https://pm.hs.partialy.cn"] as const;

/** Only exact HTTPS origins; no paths, queries, fragments, credentials or wildcard. */
export function normalizeActionOrigin(raw: unknown): string {
  if(typeof raw!=="string"||raw!==raw.trim()||raw.length>512||!/^https:\/\/(?:[a-z0-9-]+\.)+[a-z0-9-]+(?::[0-9]{1,5})?\/?$/i.test(raw))throw new Error("请输入精确的 HTTPS 来源");
  const u=new URL(raw);
  if(u.protocol!=="https:"||u.username||u.password||u.pathname!=="/"||u.search||u.hash||u.port==="0"||!u.hostname.includes("."))throw new Error("HTTPS 来源格式无效");
  // Reject numeric/alternate IP spellings and host names with invalid DNS labels.
  const inputHost=raw.slice(8).split(/[/:]/)[0].toLowerCase();
  if(u.hostname!==inputHost||!u.hostname.split(".").every(label=>/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(label))||/^\d+\.\d+\.\d+\.\d+$/.test(u.hostname))throw new Error("域名格式无效");
  return u.origin;
}
export function normalizeTrustedActionOrigins(raw:unknown):string[]{
  if(!Array.isArray(raw)||raw.length>32)throw new Error("最多可配置 32 个 HTTPS 来源");
  return [...new Set(raw.map(normalizeActionOrigin))].sort();
}
/** A supplied URL never adds to the allowlist. Dynamic policy must be retrieved by the native host. */
export function isTrustedActionDocument(url:unknown,dynamic:unknown=[]):boolean{
  if(typeof url!=="string"||/[\\\u0000-\u0020\u007f]/.test(url))return false;
  try{
    const u=new URL(url);
    if(u.protocol!=="https:"||u.username||u.password||!/^https:\/\/[^/?#]+/i.test(url)||/^https:\/\/[^/?#]*@/i.test(url))return false;
    if((BUILTIN_ACTION_ORIGINS as readonly string[]).includes(u.origin))return true;
    return normalizeTrustedActionOrigins(dynamic).includes(u.origin);
  }catch{return false;}
}
