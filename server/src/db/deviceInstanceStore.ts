
import { createHash, createPublicKey, randomBytes, randomUUID, verify, type KeyObject } from "node:crypto";
import jwt from "jsonwebtoken";
import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import { authScopeKey, lockAuthScopes } from "./authGuardLockStore";
import type { DeviceMessageIdentity } from "../middleware/deviceMessageToken";

type Family = Pick<DeviceMessageIdentity,"kind"|"fingerprint"|"deviceId">;
type Instance = {id:string;device_kind:string;fingerprint:string;installation_id:string;legacy_device_id:string;public_key:string;group_id:string;reviewed:number;token_version:number;first_seen_at:number;last_seen_at:number;last_ip:string};
export type VerifiedDeviceIdentity=DeviceMessageIdentity & {instanceId?:string;instanceVersion?:number};
export class DeviceProofError extends Error {}
export class DeviceDownloadReviewError extends Error {}
const SHARED="legacy";
const hash=(s:string|Buffer)=>createHash("sha256").update(s).digest("hex");
const safeInstallation=(v:unknown):v is string=>typeof v==="string"&&/^[a-zA-Z0-9_-]{1,64}$/.test(v);
export async function lockDeviceFamily(tx:DbTransaction,identity:Pick<Family,"kind"|"fingerprint">) {
  await lockAuthScopes(tx,[authScopeKey("device-download",identity.kind+":"+identity.fingerprint)]);
}
export async function familyRequiresReview(identity:Pick<Family,"kind"|"fingerprint">,db:DbTransaction=getAppDb()){
  const row=await db.queryOne<{requires_review:number}>("SELECT requires_review FROM device_group_reviews WHERE device_kind=? AND fingerprint=?",[identity.kind,identity.fingerprint]);
  return Number(row?.requires_review??0)!==0;
}
export async function readVerifiedInstance(id:string,db:DbTransaction=getAppDb()){
  return db.queryOne<Instance>("SELECT * FROM device_verified_instances WHERE id=?",[id]);
}
export async function validInstanceIdentity(identity:VerifiedDeviceIdentity,db:DbTransaction=getAppDb()){
  if(!identity.instanceId) return true;
  return matchesInstance(identity,await readVerifiedInstance(identity.instanceId,db));
}
function matchesInstance(identity:VerifiedDeviceIdentity,row:Instance|null){
  return Boolean(row&&row.device_kind===identity.kind&&row.fingerprint===identity.fingerprint&&row.legacy_device_id===identity.deviceId&&row.installation_id===identity.installationId&&Number(row.token_version)===identity.instanceVersion);
}
/** 必须在同一设备族锁下调用，且不从客户端接收 groupId。 */
export async function resolveDownloadGroup(identity:VerifiedDeviceIdentity,db:DbTransaction=getAppDb()){
  const review=await familyRequiresReview(identity,db);
  const instance=identity.instanceId?await readVerifiedInstance(identity.instanceId,db):null;
  if(identity.instanceId&&!matchesInstance(identity,instance)) throw new DeviceProofError("设备凭证已失效，请重新连接服务");
  return {groupId:instance?.group_id??SHARED,allowed:!review||Boolean(instance&&Number(instance.reviewed)===1)};
}
type ProofClaims={purpose:"device-instance-proof";nonce:string;kind:string;fingerprint:string;deviceId:string;installationId:string;keyId:string;exp:number};
export type ValidatedDevicePublicKey = { key: KeyObject; encoded: string; id: string };
export function validateInstallationId(raw: unknown): string {
  if (!safeInstallation(raw)) throw new DeviceProofError("安装实例标识无效");
  return raw;
}
export function validateDevicePublicKey(raw: unknown): ValidatedDevicePublicKey {
  if(typeof raw!=="string"||raw.length>512||!/^[A-Za-z0-9+/]+={0,2}$/.test(raw))throw new DeviceProofError("设备公钥无效");
  try{
    const key=createPublicKey({key:Buffer.from(raw,"base64"),format:"der",type:"spki"});
    if(key.asymmetricKeyType!=="ec"||key.asymmetricKeyDetails?.namedCurve!=="prime256v1")throw Error();
    const der=key.export({format:"der",type:"spki"});
    return {key,encoded:der.toString("base64"),id:hash(der)};
  }catch{throw new DeviceProofError("设备公钥无效");}
}
export function issueDeviceInstanceChallenge(
  claimsInput: { kind: string; fingerprint: string; deviceId: string; installationId: string; keyId: string },
  secret: string,
): string {
  return jwt.sign(
    { purpose: "device-instance-proof", nonce: randomBytes(32).toString("hex"), ...claimsInput },
    secret,
    { algorithm: "HS256", expiresIn: 120 },
  );
}
export async function consumeDeviceInstanceChallenge(
  tx: DbTransaction,
  expected: { kind: string; fingerprint: string; deviceId: string; installationId: string; key: ValidatedDevicePublicKey },
  body: Record<string, unknown>,
  secret: string,
): Promise<void> {
  if(typeof body.identityChallenge!=="string"||body.identityChallenge.length>4096||typeof body.identitySignature!=="string"||body.identitySignature.length>256||!/^[A-Za-z0-9+/]+={0,2}$/.test(body.identitySignature))throw new DeviceProofError("设备签名无效");
  let claims:ProofClaims;
  try{claims=jwt.verify(body.identityChallenge,secret,{algorithms:["HS256"]}) as ProofClaims;}catch{throw new DeviceProofError("设备挑战已过期，请重新上报");}
  if(claims.purpose!=="device-instance-proof"||claims.kind!==expected.kind||claims.fingerprint!==expected.fingerprint||claims.deviceId!==expected.deviceId||claims.installationId!==expected.installationId||claims.keyId!==expected.key.id||!/^[a-f0-9]{64}$/.test(claims.nonce))throw new DeviceProofError("设备挑战不匹配");
  if(!verify("sha256",Buffer.from("pisa-device-proof-v1\n"+body.identityChallenge),expected.key.key,Buffer.from(body.identitySignature,"base64")))throw new DeviceProofError("设备签名验证失败");
  const insert=tx.dialect==="mysql"?"INSERT IGNORE":"INSERT OR IGNORE";
  const consumed=await tx.execute(insert+" INTO device_proof_consumed(nonce,expires_at) VALUES(?,?)",[claims.nonce,claims.exp*1000]);
  if(consumed.affectedRows!==1)throw new DeviceProofError("设备挑战已使用，请重新上报");
}
/** 首次仅下发短时挑战；第二次验证 P-256 签名并原子消费。挑战不产生新配额组。 */
export async function proveDeviceInstance(tx:DbTransaction,identity:Family,body:Record<string,unknown>,secret:string,ip:string){
  const publicKey=body.identityPublicKey;
  if(publicKey===undefined||publicKey===null)return {};
  const installationId=validateInstallationId(body.installationId);
  const key=validateDevicePublicKey(publicKey);
  if(!body.identityChallenge&&!body.identitySignature){
    return {identityChallenge:issueDeviceInstanceChallenge({kind:identity.kind,fingerprint:identity.fingerprint,deviceId:identity.deviceId,installationId,keyId:key.id},secret)};
  }
  await consumeDeviceInstanceChallenge(tx,{kind:identity.kind,fingerprint:identity.fingerprint,deviceId:identity.deviceId,installationId,key},body,secret);
  const now=Date.now();
  // 同一公钥只能绑定同一个安装实例与设备族；不依据客户端自报新身份拆分配额。
  const previous=await readVerifiedInstance(key.id,tx);
  if(previous&&(previous.device_kind!==identity.kind||previous.fingerprint!==identity.fingerprint||previous.installation_id!==installationId))throw new DeviceProofError("设备密钥与原安装实例不匹配，请联系管理员");
  if(previous){
    await tx.execute("UPDATE device_verified_instances SET legacy_device_id=?,last_seen_at=?,last_ip=? WHERE id=?",[identity.deviceId,now,ip.slice(0,64),key.id]);
  }else{
    await tx.execute("INSERT INTO device_verified_instances(id,device_kind,fingerprint,installation_id,legacy_device_id,public_key,group_id,reviewed,token_version,first_seen_at,last_seen_at,last_ip) VALUES(?,?,?,?,?,?,?,0,1,?,?,?)",[key.id,identity.kind,identity.fingerprint,installationId,identity.deviceId,key.encoded,SHARED,now,now,ip.slice(0,64)]);
  }
  return {instanceId:key.id,instanceVersion:Number(previous?.token_version??1)};
}
export async function recordInstanceAccount(tx:DbTransaction,identity:VerifiedDeviceIdentity,userId:string){
  if(!identity.instanceId)return;
  const now=Date.now();
  const suffix=tx.dialect==="mysql"?" ON DUPLICATE KEY UPDATE last_seen_at=GREATEST(last_seen_at,VALUES(last_seen_at))":" ON CONFLICT(instance_id,user_id) DO UPDATE SET last_seen_at=MAX(last_seen_at,excluded.last_seen_at)";
  await tx.execute("INSERT INTO device_instance_accounts(instance_id,user_id,first_seen_at,last_seen_at) VALUES(?,?,?,?)"+suffix,[identity.instanceId,userId,now,now]);
}
export async function recordInstanceBatch(tx:DbTransaction,identity:VerifiedDeviceIdentity,batchId:string){
  if(identity.instanceId)await tx.execute("INSERT INTO device_instance_batches(batch_id,instance_id) VALUES(?,?)",[batchId,identity.instanceId]);
}
export async function reviewInstance(input:{kind:"android"|"desktop";deviceId:string;instanceId:string;target:"split"|"shared"|string;actor:string;reason:string}){
  if(!/^[a-f0-9]{64}$/.test(input.instanceId)||!input.reason.trim()||input.reason.length>512)throw new DeviceProofError("必须提供有效实例及核实原因");
  const table=input.kind==="android"?"device_info":"desktop_device_info";
  const device=await getAppDb().queryOne<{fingerprint:string}>("SELECT fingerprint FROM "+table+" WHERE id=?",[input.deviceId]);
  if(!device)throw new DeviceProofError("设备不存在");
  return getAppDb().transaction(async tx=>{
    // 设备族串行化；锁后的当前读避免 MySQL RR 快照早于并发拆分。
    await lockDeviceFamily(tx,{kind:input.kind,fingerprint:device.fingerprint});
    const row=await tx.queryOne<Instance>("SELECT * FROM device_verified_instances WHERE id=?"+(tx.dialect==="mysql"?" FOR UPDATE":""),[input.instanceId]);
    if(!row||row.device_kind!==input.kind||row.fingerprint!==device.fingerprint)throw new DeviceProofError("实例不属于该设备");
    let target=input.target==="split"?randomUUID():input.target==="shared"?SHARED:input.target;
    if(input.target!=="split"&&target!==SHARED){
      const found=await tx.queryOne("SELECT id FROM device_verified_instances WHERE device_kind=? AND fingerprint=? AND group_id=?"+(tx.dialect==="mysql"?" FOR UPDATE":""),[input.kind,row.fingerprint,target]);
      if(!found)throw new DeviceProofError("目标配额组不存在");
    }
    if(input.target==="split"){
      const suffix=tx.dialect==="mysql"?" ON DUPLICATE KEY UPDATE requires_review=1":" ON CONFLICT(device_kind,fingerprint) DO UPDATE SET requires_review=1";
      await tx.execute("INSERT INTO device_group_reviews(device_kind,fingerprint,requires_review) VALUES(?,?,1)"+suffix,[input.kind,row.fingerprint]);
    }
    await tx.execute("UPDATE device_verified_instances SET group_id=?,reviewed=1,token_version=token_version+1 WHERE id=?",[target,row.id]);
    await tx.execute("INSERT INTO device_group_operations(id,device_kind,fingerprint,instance_id,from_group,to_group,actor,reason,created_at) VALUES(?,?,?,?,?,?,?,?,?)",[randomUUID(),input.kind,row.fingerprint,row.id,row.group_id,target,input.actor.slice(0,191),input.reason.trim(),Date.now()]);
    return {groupId:target};
  });
}
export async function listDeviceInstances(kind:"android"|"desktop",deviceId:string,offset:number,limit:number){
  const db=getAppDb(),table=kind==="android"?"device_info":"desktop_device_info";
  const device=await db.queryOne<{fingerprint:string}>("SELECT fingerprint FROM "+table+" WHERE id=?",[deviceId]);
  if(!device)throw new DeviceProofError("设备不存在");
  const args=[kind,device.fingerprint];
  const count=await db.queryOne<{n:number}>("SELECT COUNT(*) AS n FROM device_verified_instances WHERE device_kind=? AND fingerprint=?",args);
  const rows=await db.query<Omit<Instance,"public_key">>("SELECT id,device_kind,fingerprint,installation_id,legacy_device_id,group_id,reviewed,token_version,first_seen_at,last_seen_at,last_ip FROM device_verified_instances WHERE device_kind=? AND fingerprint=? ORDER BY first_seen_at,id LIMIT ? OFFSET ?",[...args,limit,offset]);
  const result=await Promise.all(rows.map(async row=>{
    const users=await db.query<{user_id:string}>("SELECT user_id FROM device_instance_accounts WHERE instance_id=? ORDER BY last_seen_at DESC LIMIT 20",[row.id]);
    return {id:row.id,installationId:row.installation_id,groupId:row.group_id,reviewed:Boolean(Number(row.reviewed)),firstSeenAt:Number(row.first_seen_at),lastSeenAt:Number(row.last_seen_at),lastIp:row.last_ip,userIds:users.map(u=>u.user_id)};
  }));
  const groups=await db.query<{group_id:string}>("SELECT DISTINCT group_id FROM device_verified_instances WHERE device_kind=? AND fingerprint=?",args);
  return {groups:groups.map(g=>g.group_id),list:result,total:Number(count?.n??0),offset,limit,hasMore:offset+result.length<Number(count?.n??0),requiresReview:await familyRequiresReview({kind,fingerprint:device.fingerprint},db)};
}

export async function listDeviceGroupOperations(kind:"android"|"desktop",deviceId:string,offset:number,limit:number){
  const db=getAppDb(),table=kind==="android"?"device_info":"desktop_device_info";
  const device=await db.queryOne<{fingerprint:string}>("SELECT fingerprint FROM "+table+" WHERE id=?",[deviceId]);
  if(!device)throw new DeviceProofError("设备不存在");
  const args=[kind,device.fingerprint];
  const count=await db.queryOne<{n:number}>("SELECT COUNT(*) AS n FROM device_group_operations WHERE device_kind=? AND fingerprint=?",args);
  const list=await db.query("SELECT id,instance_id AS instanceId,from_group AS fromGroup,to_group AS toGroup,actor,reason,created_at AS createdAt FROM device_group_operations WHERE device_kind=? AND fingerprint=? ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",[...args,limit,offset]);
  const total=Number(count?.n??0);
  return {list,total,offset,limit,hasMore:offset+list.length<total};
}
