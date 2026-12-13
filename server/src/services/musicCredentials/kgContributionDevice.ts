import { getAppDb } from "../../db/appDb";
import { readAppConfig } from "../../db/configStore";
import { resolveContributionTarget, type SubmissionRow } from "../../db/musicContributionStore";
import { combineMusicLinkRequests, withMusicLinkRefreshLock, assertMusicLinkRefreshLease } from "../musicLinks/cache";
import { buildMusicCredentialBase } from "../musicLinks/adapter";
import { resolveCredentialFingerprint } from "./fingerprint";
import { CredentialContributeError } from "./contributeService";
import { ensureKgCredentialDevice, isKgDeviceSource, readKgDeviceForCookie, registerKgCredentialDevice, withKgDfid, persistKgCredentialDevice, suppliedKgDfid } from "./kgCredentialDevice";
import type { CredentialSource } from "./pool";

export async function prepareKgSubmissionDevice(
  source:CredentialSource,
  cookie:string,
  userId:string,
  updateId?:string,
  options?:{requireClientDfid?:boolean},
){
  if(!isKgDeviceSource(source))return {cookie,dfid:undefined,priorPending:undefined,existingId:undefined,existingRevision:undefined,replaceBinding:false,dfidOrigin:"unknown" as const};
  const db=getAppDb();
  const fp=resolveCredentialFingerprint(source,cookie);
  if(!fp)throw new CredentialContributeError("账号身份无效",422);
  const targets=await resolveContributionTarget(db,source,[fp],updateId);
  if(targets.length>1||targets.some(t=>t.submitted_by_user_id!==userId||t.account_fingerprint!==fp))throw new CredentialContributeError("该三方账号已在号池中或与原投稿不一致",409);
  const target=targets[0];
  const supplied=suppliedKgDfid(cookie);
  if(options?.requireClientDfid&&!supplied)throw new CredentialContributeError("缺少有效设备标识，请先在客户端完成设备注册",422);
  const {bootstrap}=await readAppConfig();
  if(!bootstrap.gatewaySign?.secret)throw new CredentialContributeError("音源网关签名未配置",503);
  const base=buildMusicCredentialBase(source,bootstrap);
  if(target){
    const saved=await readKgDeviceForCookie(db,target.id,source,cookie);
    if(supplied&&saved!==supplied)return {cookie:withKgDfid(cookie,supplied),dfid:supplied,priorPending:undefined,existingId:target.id,existingRevision:Number(target.revision),replaceBinding:true,dfidOrigin:"provided" as const};
    if(saved)return {cookie:withKgDfid(cookie,saved),dfid:saved,priorPending:undefined,existingId:target.id,existingRevision:Number(target.revision),replaceBinding:false,dfidOrigin:"existing" as const};
    // 历史账号尚未绑定：候选设备在审核成功前不得写入正式账号。
    const registered=await registerKgCredentialDevice(source,cookie,base,bootstrap.gatewaySign);
    return {cookie:withKgDfid(cookie,registered),dfid:registered,priorPending:undefined,existingId:target.id,existingRevision:Number(target.revision),replaceBinding:true,dfidOrigin:"server_registered" as const};
  }
  const prior=await db.queryOne<{id:string}>("SELECT id FROM music_credential_submissions WHERE user_id=? AND source=? AND fingerprint=? AND decision='pending' ORDER BY created_at DESC LIMIT 1",[userId,source,fp]);
  const saved=prior&&await readKgDeviceForCookie(db,prior.id,source,cookie);
  const dfid=supplied??saved??await registerKgCredentialDevice(source,cookie,base,bootstrap.gatewaySign);
  return {cookie:withKgDfid(cookie,dfid),dfid,priorPending:saved===dfid?prior?.id:undefined,existingId:undefined,existingRevision:undefined,replaceBinding:false,dfidOrigin:supplied?"provided" as const:saved?"existing" as const:"server_registered" as const};
}

export async function preparePendingKgDevice(row:SubmissionRow,cookie:string){
  if(!isKgDeviceSource(row.source))return cookie;
  const source=row.source,db=getAppDb();
  const {bootstrap}=await readAppConfig();
  if(!bootstrap.gatewaySign?.secret)throw new CredentialContributeError("音源网关签名未配置",503);
  const base=buildMusicCredentialBase(source,bootstrap);
  if(row.credential_id){
    const active=await db.queryOne<{revision:number;account_fingerprint:string|null}>("SELECT revision,account_fingerprint FROM music_source_credentials WHERE id=? AND submitted_by_user_id=?",[row.credential_id,row.user_id]);
    if(!active||Number(active.revision)!==Number(row.base_revision)||active.account_fingerprint!==resolveCredentialFingerprint(source,cookie))throw new CredentialContributeError("原投稿账号或版本已变更",409);
    const candidate=await readKgDeviceForCookie(db,row.id,source,cookie);
    if(candidate)return withKgDfid(cookie,candidate);
    return (await ensureKgCredentialDevice(db,{row:{id:row.credential_id,source,revision:active.revision},cookie},base,bootstrap.gatewaySign)).cookie;
  }
  const signing=bootstrap.gatewaySign;
  const key="kg-pending-device:"+row.id;
  return combineMusicLinkRequests(key,()=>withMusicLinkRefreshLock(key,async()=>{
    const existing=await readKgDeviceForCookie(db,row.id,source,cookie);
    if(existing)return withKgDfid(cookie,existing);
    // 兼容旧待审记录；注册失败不作凭据失效处理。
    const dfid=suppliedKgDfid(cookie)??await registerKgCredentialDevice(source,cookie,base,signing);
  await assertMusicLinkRefreshLease();
  await db.transaction(async tx=>{
    const current=await tx.queryOne<{candidate_encrypted:string;decision:string}>("SELECT candidate_encrypted,decision FROM music_credential_submissions WHERE id=?"+(tx.dialect==="mysql"?" FOR UPDATE":""),[row.id]);
    if(current?.decision!=="pending"||current.candidate_encrypted!==row.candidate_encrypted)throw new CredentialContributeError("投稿已更新",409);
    await persistKgCredentialDevice(tx,row.id,source,cookie,dfid);
  });
  return withKgDfid(cookie,dfid);
  }));
}
