import {resolveDownloadGroup,DeviceDownloadReviewError,lockDeviceFamily} from "./deviceInstanceStore";

import { configManager } from "../config/configManager";
import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import type { DeviceMessageIdentity } from "../middleware/deviceMessageToken";
import { getBeijingPeriodKeys } from "../utils/beijingTime";
import { getDailyDownloadHardLimit,type QuotaLimits,type QuotaDimensionSnapshot,type SongDownloadQuotaSnapshot } from "./songDownloadStore";

export type DeviceDownloadIdentity=Pick<DeviceMessageIdentity,"kind"|"fingerprint"|"deviceId"|"installationId"|"instanceId"|"instanceVersion">;
export type DeviceDownloadQuota=Record<keyof QuotaLimits,QuotaDimensionSnapshot> & {dailyHardLimit:QuotaDimensionSnapshot};
export function getDeviceQuotaOverride():QuotaLimits|null {
  const raw=configManager.get<Record<string,unknown>>("songDownload.deviceQuotaLimits",{});
  const keys=["daily","weekly","monthly","total"] as const;
  if(!raw||!keys.every(k=>raw[k]===null||typeof raw[k]==="number"&&Number.isInteger(raw[k])&&Number(raw[k])>=0&&Number(raw[k])<=100000000))return null;
  return Object.fromEntries(keys.map(k=>[k,raw[k]])) as QuotaLimits;
}
type SubjectDimensions=Pick<SongDownloadQuotaSnapshot,keyof QuotaLimits>;
/** 动态继承当前认证主体实际生效的上限，而不是设备曾登录的最高档位。 */
export function getDeviceQuotaLimits(subject:SubjectDimensions):QuotaLimits {
  return getDeviceQuotaOverride()??{daily:subject.daily.limit,weekly:subject.weekly.limit,monthly:subject.monthly.limit,total:subject.total.limit};
}
export async function lockDeviceDownload(tx:DbTransaction,identity:DeviceDownloadIdentity){
  await lockDeviceFamily(tx,identity);
}
export async function rememberDeviceDownloadIdentity(tx:DbTransaction,identity:DeviceDownloadIdentity){
  const suffix=tx.dialect==="mysql"?" ON DUPLICATE KEY UPDATE device_id=device_id":" ON CONFLICT(device_kind,device_id) DO NOTHING";
  await tx.execute("INSERT INTO device_download_identities(device_kind,device_id,fingerprint) VALUES(?,?,?)"+suffix,[identity.kind,identity.deviceId,identity.fingerprint]);
}
function start(day:string){return Date.parse(day+"T00:00:00+08:00");}
function dimension(limit:number|null,used:unknown):QuotaDimensionSnapshot{
  const count=Number(used??0);
  return {limit,used:count,remaining:limit===null?null:Math.max(0,limit-count)};
}
/** 普通周期只统计常规扣次；每日硬上限统计全部成功下载。已有批次是唯一事实源。 */
export async function getDeviceDownloadQuota(identity:DeviceDownloadIdentity,subject:SubjectDimensions,db:DbTransaction=getAppDb(),nowMs=Date.now()):Promise<DeviceDownloadQuota>{
  const group=await resolveDownloadGroup(identity,db);
  if(!group.allowed)throw new DeviceDownloadReviewError("设备身份存在冲突，请更新客户端并联系管理员核实设备");
  const periods=getBeijingPeriodKeys(nowMs);
  const day=start(periods.dayKey),week=start(periods.weekKey),month=start(periods.monthKey+"-01");
  const row=await db.queryOne<{d:number;w:number;m:number;t:number;hard:number}>(`SELECT
    COALESCE(SUM(CASE WHEN b.created_at>=? AND b.created_at<? THEN b.regular_charged_count ELSE 0 END),0) AS d,
    COALESCE(SUM(CASE WHEN b.created_at>=? AND b.created_at<=? THEN b.regular_charged_count ELSE 0 END),0) AS w,
    COALESCE(SUM(CASE WHEN b.created_at>=? AND b.created_at<=? THEN b.regular_charged_count ELSE 0 END),0) AS m,
    COALESCE(SUM(b.regular_charged_count),0) AS t,
    COALESCE(SUM(CASE WHEN b.created_at>=? AND b.created_at<? THEN b.item_count ELSE 0 END),0) AS hard
    FROM (
      SELECT b.created_at,b.regular_charged_count,b.item_count FROM device_verified_instances vi
        JOIN device_instance_batches ib ON ib.instance_id=vi.id JOIN song_download_batches b ON b.id=ib.batch_id
        WHERE vi.device_kind=? AND vi.fingerprint=? AND vi.group_id=?
      UNION ALL
      SELECT b.created_at,b.regular_charged_count,b.item_count FROM device_verified_instances vi
        JOIN device_legacy_batch_assignments la ON la.instance_id=vi.id JOIN song_download_batches b ON b.id=la.batch_id
        WHERE vi.device_kind=? AND vi.fingerprint=? AND vi.group_id=?
        AND NOT EXISTS (SELECT 1 FROM device_instance_batches ib WHERE ib.batch_id=b.id)
      UNION ALL
      SELECT b.created_at,b.regular_charged_count,b.item_count FROM song_download_batches b
        WHERE ?='legacy' AND b.device_kind=? AND b.device_id IN (
          SELECT device_id FROM device_download_identities WHERE device_kind=? AND fingerprint=?
          UNION SELECT device_id FROM user_device_relations WHERE device_kind=? AND fingerprint=?
          UNION SELECT device_id FROM device_registration_history WHERE device_kind=? AND fingerprint=?
          UNION SELECT ?
        ) AND NOT EXISTS (SELECT 1 FROM device_instance_batches ib WHERE ib.batch_id=b.id)
          AND NOT EXISTS (SELECT 1 FROM device_legacy_batch_assignments la WHERE la.batch_id=b.id)
    ) b`,[day,day+86400000,week,nowMs,month,nowMs,day,day+86400000,identity.kind,identity.fingerprint,group.groupId,identity.kind,identity.fingerprint,group.groupId,group.groupId,identity.kind,identity.kind,identity.fingerprint,identity.kind,identity.fingerprint,identity.kind,identity.fingerprint,identity.deviceId]);
  const l=getDeviceQuotaLimits(subject);
  return {daily:dimension(l.daily,row?.d),weekly:dimension(l.weekly,row?.w),monthly:dimension(l.monthly,row?.m),total:dimension(l.total,row?.t),dailyHardLimit:dimension(getDailyDownloadHardLimit(),row?.hard)};
}
export function deviceRegularRemaining(quota:DeviceDownloadQuota|undefined):number{
  return quota?Math.min(...[quota.daily,quota.weekly,quota.monthly,quota.total].map(d=>d.remaining??Infinity)):Infinity;
}
export function deviceQuotaAfter(quota:DeviceDownloadQuota,regular:number,total:number):DeviceDownloadQuota{
  return Object.fromEntries(Object.entries(quota).map(([k,d])=>[k,dimension(d.limit,d.used+(k==="dailyHardLimit"?total:regular))])) as DeviceDownloadQuota;
}
