import { createHash } from "node:crypto";
import type { DbClient, DbTransaction } from "../../db/core/types";
import type { GatewaySignConfig } from "../gatewaySigner";
import { buildProxyTarget, requestProxyJson } from "../musicProxy/request";
import { combineMusicLinkRequests, withMusicLinkRefreshLock, assertMusicLinkRefreshLease } from "../musicLinks/cache";
import { MusicLinkError } from "../musicLinks/types";
import { parseCookie } from "./cookie";
import { encryptCredential, decryptCredential } from "./secret";

export type KgDeviceSource = "kg" | "kg-lite";
export const isKgDeviceSource = (source: string): source is KgDeviceSource => source === "kg" || source === "kg-lite";
export type DeviceCredential = { row: {id:string;source:string;revision:number};cookie:string };
type DeviceRow = {id:string;source:KgDeviceSource;account_hash:string;dfid_hash:string;context_encrypted:string;registered_at:number;last_used_at:number;revision:number};
const hash=(s:string)=>createHash("sha256").update(s).digest("hex");
const context=(id:string,source:string)=>"kg-credential-device:"+source+":"+id;
export const validDfid=(v:unknown):v is string=>typeof v==="string" && /^[a-zA-Z0-9_-]{8,64}$/.test(v) && v!=="undefined";
const unavailable=()=>new MusicLinkError(503,"账号设备注册暂不可用");
export function normalizeKgDeviceCookie(cookie:string):string {
  const seen=new Map<string,{name:string;value:string}>();
  for(const pair of parseCookie(cookie)){
    const key=pair.name.toLowerCase(),previous=seen.get(key);
    if(previous&&previous.value!==pair.value)throw new Error("Cookie 存在冲突的重复字段");
    if(!previous)seen.set(key,{name:["userid","token","dfid","mid","uuid","vip_type","vip_token"].includes(key)?key:key.startsWith("kugou_api_")?key.toUpperCase():pair.name,value:pair.value});
  }
  const dfid=seen.get("dfid")?.value;
  if(dfid!==undefined&&!validDfid(dfid))throw new Error("DFID 格式无效");
  return [...seen.values()].map(p=>p.name+"="+p.value).join("; ");
}
export function suppliedKgDfid(cookie:string):string|undefined {
  return parseCookie(normalizeKgDeviceCookie(cookie)).find(p=>p.name.toLowerCase()==="dfid")?.value;
}
function identity(source:KgDeviceSource,cookie:string){
  const pairs=parseCookie(cookie);
  const ids=[...new Set(pairs.filter(p=>p.name.toLowerCase()==="userid").map(p=>p.value.trim()))];
  const tokens=[...new Set(pairs.filter(p=>p.name.toLowerCase()==="token").map(p=>p.value.trim()))];
  if(ids.length!==1||!/^\d{1,30}$/.test(ids[0]!)||/^0+$/.test(ids[0]!)||tokens.length!==1||!tokens[0]||["undefined","null"].includes(tokens[0]))throw unavailable();
  return {uid:ids[0]!,accountHash:hash(source+":"+ids[0]!.replace(/^0+(?=\d)/,""))};
}
export function validateKgDeviceCookieIdentity(source: KgDeviceSource, cookie: string): void {
  identity(source, cookie);
}
export function withKgDfid(cookie:string,dfid:string):string{
  if(!validDfid(dfid))throw unavailable();
  return [...parseCookie(cookie).filter(p=>p.name.toLowerCase()!=="dfid").map(p=>p.name+"="+p.value),"dfid="+dfid].join("; ");
}
function withoutDfid(cookie:string){
  return parseCookie(cookie).filter(p=>p.name.toLowerCase()!=="dfid").map(p=>p.name+"="+p.value).join("; ");
}
async function read(db:DbTransaction,id:string){
  return db.queryOne<DeviceRow>("SELECT * FROM music_credential_devices WHERE id=?",[id]);
}
function decode(row:DeviceRow){
  const dfid=decryptCredential(row.context_encrypted,context(row.id,row.source));
  if(!validDfid(dfid)||hash(dfid)!==row.dfid_hash)throw unavailable();
  return dfid;
}
/** 使用已授权账号的真实 Cookie 注册。禁止生成模拟设备标识或在失败时轮换设备。 */
export async function registerKgCredentialDevice(source:KgDeviceSource,cookie:string,base:URL,signing:GatewaySignConfig,fetcher?:typeof fetch,signal?:AbortSignal){
  const {uid}=identity(source,cookie);
  const target=buildProxyTarget(source,base,"register",new URLSearchParams({userid:uid,timestamp:String(Date.now())}));
  const reply=await requestProxyJson(target,signing,{cookie:withoutDfid(cookie),fetcher,signal,bypassCache:true});
  const body=reply.body as {status?:unknown;error_code?:unknown;data?:{dfid?:unknown}}|null;
  const dfid=body?.data?.dfid;
  if(reply.status!==200||Number(body?.status)!==1||Number(body?.error_code??0)!==0||!validDfid(dfid))throw unavailable();
  return dfid;
}
export async function persistKgCredentialDevice(tx:DbTransaction,id:string,source:KgDeviceSource,cookie:string,dfid:string){
  const {accountHash}=identity(source,cookie);
  const existing=await read(tx,id);
  if(existing){
    if(existing.source!==source||existing.account_hash!==accountHash||decode(existing)!==dfid)throw unavailable();
    return;
  }
  if(!validDfid(dfid))throw unavailable();
  const now=Date.now();
  await tx.execute("INSERT INTO music_credential_devices(id,source,account_hash,dfid_hash,context_encrypted,registered_at,last_used_at,revision) VALUES(?,?,?,?,?,?,?,?)",
    [id,source,accountHash,hash(dfid),encryptCredential(dfid,context(id,source)),now,now,1]);
}
/** DB 作为唯一真源；重启、刷新和各节点共用同一绑定，不以 token 或签名密钥变更重置。 */
export async function ensureKgCredentialDevice(db:DbClient,credential:DeviceCredential,base:URL,signing:GatewaySignConfig,fetcher?:typeof fetch,signal?:AbortSignal){
  const {row,cookie}=credential,source=row.source;
  if(!isKgDeviceSource(source))throw unavailable();
  const {accountHash}=identity(source,cookie);
  const key="kg-credential-device:"+source+":"+row.id;
  const load=async()=>{
    const binding=await read(db,row.id);
    if(!binding)return undefined;
    if(binding.source!==source||binding.account_hash!==accountHash)throw unavailable();
    return decode(binding);
  };
  const dfid=await load()??await combineMusicLinkRequests(key,()=>withMusicLinkRefreshLock(key,async()=>{
    const current=await load();
    if(current)return current;
    const registered=await registerKgCredentialDevice(source,cookie,base,signing,fetcher,signal);
    await assertMusicLinkRefreshLease();
    try{
      await db.transaction(async tx=>{
        const active=await tx.queryOne<{revision:number;source:string}>("SELECT revision,source FROM music_source_credentials WHERE id=?"+(tx.dialect==="mysql"?" FOR UPDATE":""),[row.id]);
        if(!active||active.source!==source||Number(active.revision)!==Number(row.revision))throw unavailable();
        await persistKgCredentialDevice(tx,row.id,source,cookie,registered);
      });
    }catch{
      // 同一凭据并发写入时读取胜者；跨凭据重复 DFID 则拒绝，绝不共享。
      const winner=await load();
      if(winner)return winner;
      throw unavailable();
    }
    return registered;
  }));
  // 防止相同凭据 ID 的旧请求在账号更换后继续沿用旧设备。
  const current=await db.queryOne<{revision:number;source:string}>("SELECT revision,source FROM music_source_credentials WHERE id=?",[row.id]);
  if(!current||current.source!==source||Number(current.revision)!==Number(row.revision))throw unavailable();
  const bound=await load();
  if(bound!==dfid)throw unavailable();
  await db.execute("UPDATE music_credential_devices SET last_used_at=? WHERE id=? AND account_hash=?",[Date.now(),row.id,accountHash]);
  return {dfid,cookie:withKgDfid(cookie,dfid)};
}
export async function readKgCredentialDeviceSummary(db:DbTransaction,id:string){
  const row=await read(db,id);
  if(!row)return null;
  const dfid=decode(row);
  return {source:row.source,maskedDfid:dfid.slice(0,4)+"****"+dfid.slice(-4),registeredAt:Number(row.registered_at),lastUsedAt:Number(row.last_used_at),revision:Number(row.revision)};
}

/** 绑定后的凭据仅允许同一个账号换票；管理员换账号时创建独立凭据。 */
export async function assertKgDeviceIdentity(tx:DbTransaction,id:string,source:string,cookie:string){
  if(!isKgDeviceSource(source))return;
  const device=await read(tx,id);
  if(device&&(device.source!==source||identity(source,cookie).accountHash!==device.account_hash))throw new Error("LOGIN_ACCOUNT_MISMATCH");
}

/** 仅允许读取与当前账号一致的已登记设备；候选投稿也使用相同的加密绑定。 */
export async function readKgDeviceForCookie(tx:DbTransaction,id:string,source:KgDeviceSource,cookie:string){
  const row=await read(tx,id);
  if(!row)return undefined;
  if(row.source!==source||identity(source,cookie).accountHash!==row.account_hash)throw unavailable();
  return decode(row);
}

export async function hasKgDeviceBinding(tx: DbTransaction, source: KgDeviceSource, dfid: string, lock: boolean) {
  const suffix = lock && tx.dialect === "mysql" ? " FOR UPDATE" : "";
  return Boolean(await tx.queryOne("SELECT id FROM music_credential_devices WHERE source=? AND dfid_hash=?" + suffix,
    [source, hash(dfid)]));
}
export async function moveKgDevice(tx:DbTransaction,from:string,to:string,source:KgDeviceSource,cookie:string){
  if(from===to)return;
  const row=await read(tx,from);
  if(!row)return;
  const dfid=await readKgDeviceForCookie(tx,from,source,cookie);
  if(!dfid)return;
  const target=await read(tx,to);
  if(target){
    const previous=await readKgDeviceForCookie(tx,to,source,cookie);
    if(previous===dfid){await tx.execute("DELETE FROM music_credential_devices WHERE id=?",[from]);return;}
    // 调用方已完成凭据归属、上游校验和 revision CAS，候选绑定随审核原子替换。
    await tx.execute("DELETE FROM music_credential_devices WHERE id=?",[to]);
  }
  await tx.execute("UPDATE music_credential_devices SET id=?,context_encrypted=?,revision=revision+1 WHERE id=?",[to,encryptCredential(dfid,context(to,source)),from]);
}
