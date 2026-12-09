
import { randomUUID } from "node:crypto";
import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import { DeviceProofError,lockDeviceFamily,readVerifiedInstance } from "./deviceInstanceStore";

type Family={kind:"android"|"desktop";deviceId:string;fingerprint:string};
async function family(kind:Family["kind"],deviceId:string):Promise<Family>{
  const table=kind==="android"?"device_info":"desktop_device_info";
  const row=await getAppDb().queryOne<{fingerprint:string}>("SELECT fingerprint FROM "+table+" WHERE id=?",[deviceId]);
  if(!row)throw new DeviceProofError("设备不存在");
  return {kind,deviceId,fingerprint:row.fingerprint};
}
/** 只列出历史上无验签归属的批次；支持复核已人工分配的批次。 */
const familyWhere="b.device_kind=? AND b.device_id IN (SELECT device_id FROM device_download_identities WHERE device_kind=? AND fingerprint=? UNION SELECT device_id FROM user_device_relations WHERE device_kind=? AND fingerprint=? UNION SELECT device_id FROM device_registration_history WHERE device_kind=? AND fingerprint=? UNION SELECT ?)";
function familyArgs(f:Family){return [f.kind,f.kind,f.fingerprint,f.kind,f.fingerprint,f.kind,f.fingerprint,f.deviceId];}
const joins=" FROM song_download_batches b LEFT JOIN device_instance_batches ib ON ib.batch_id=b.id LEFT JOIN device_legacy_batch_assignments la ON la.batch_id=b.id ";
export async function listLegacyDeviceBatches(kind:Family["kind"],deviceId:string,offset:number,limit:number){
  const f=await family(kind,deviceId),db=getAppDb();
  const where=" WHERE ib.batch_id IS NULL AND "+familyWhere;
  const args=familyArgs(f);
  const count=await db.queryOne<{n:number}>("SELECT COUNT(*) AS n"+joins+where,args);
  const list=await db.query("SELECT b.id,b.user_id AS userId,b.created_at AS createdAt,b.client_ip AS clientIp,b.item_count AS itemCount,b.regular_charged_count AS regularCount,b.extra_charged_count AS extraCount,la.instance_id AS instanceId"+joins+where+" ORDER BY b.created_at DESC,b.id DESC LIMIT ? OFFSET ?",[...args,limit,offset]);
  const total=Number(count?.n??0);return {list,total,offset,limit,hasMore:offset+list.length<total};
}
export async function assignLegacyDeviceBatch(input:{kind:Family["kind"];deviceId:string;batchId:string;instanceId:string|null;actor:string;reason:string}){
  if(!input.batchId||input.batchId.length>191||!input.reason.trim()||input.reason.length>512||input.instanceId!==null&&!/^[a-f0-9]{64}$/.test(input.instanceId))throw new DeviceProofError("必须提供有效批次、实例和核实原因");
  const f=await family(input.kind,input.deviceId);
  return getAppDb().transaction(async tx=>{
    await lockDeviceFamily(tx,f);
    const batch=await tx.queryOne<{id:string;instanceId:string|null}>("SELECT b.id,la.instance_id AS instanceId"+joins+" WHERE ib.batch_id IS NULL AND b.id=? AND "+familyWhere,[input.batchId,...familyArgs(f)]);
    if(!batch)throw new DeviceProofError("历史批次不存在、不属于设备或已有验签归属");
    if(input.instanceId!==null){
      const instance=await readVerifiedInstance(input.instanceId,tx);
      if(!instance||instance.device_kind!==f.kind||instance.fingerprint!==f.fingerprint||Number(instance.reviewed)!==1)throw new DeviceProofError("目标必须是本设备已核实的实例");
    }
    if(batch.instanceId===input.instanceId)return {changed:false};
    if(input.instanceId===null)await tx.execute("DELETE FROM device_legacy_batch_assignments WHERE batch_id=?",[batch.id]);
    else{
      const suffix=tx.dialect==="mysql"?" ON DUPLICATE KEY UPDATE instance_id=VALUES(instance_id)":" ON CONFLICT(batch_id) DO UPDATE SET instance_id=excluded.instance_id";
      await tx.execute("INSERT INTO device_legacy_batch_assignments(batch_id,instance_id) VALUES(?,?)"+suffix,[batch.id,input.instanceId]);
    }
    await tx.execute("INSERT INTO device_legacy_batch_operations(id,device_kind,fingerprint,batch_id,from_instance,to_instance,actor,reason,created_at) VALUES(?,?,?,?,?,?,?,?,?)",[randomUUID(),f.kind,f.fingerprint,batch.id,batch.instanceId,input.instanceId,input.actor.slice(0,191),input.reason.trim(),Date.now()]);
    return {changed:true};
  });
}
export async function listLegacyBatchOperations(kind:Family["kind"],deviceId:string,offset:number,limit:number){
  const f=await family(kind,deviceId),db=getAppDb(),args=[kind,f.fingerprint];
  const count=await db.queryOne<{n:number}>("SELECT COUNT(*) AS n FROM device_legacy_batch_operations WHERE device_kind=? AND fingerprint=?",args);
  const list=await db.query("SELECT id,batch_id AS batchId,from_instance AS fromInstance,to_instance AS toInstance,actor,reason,created_at AS createdAt FROM device_legacy_batch_operations WHERE device_kind=? AND fingerprint=? ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",[...args,limit,offset]);
  const total=Number(count?.n??0);return {list,total,offset,limit,hasMore:offset+list.length<total};
}
