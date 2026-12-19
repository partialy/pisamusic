import { configManager } from "../../config/configManager";
import { countMusicLinkLogsBefore, deleteMusicLinkLogBatch, markStaleMusicLinkLogs, summarizeMusicLinkLogs, type LinkLogQuery } from "../../db/musicLinkLogStore";
import { getBeijingPeriodKeys } from "../../utils/beijingTime";
import { isMaintenanceMode, trackBusinessRequest } from "../../operations/maintenance";
import { musicLinkLogWriteFailures, activeMusicLinkLogIds } from "./trace";

const DAY=86_400_000;
const KEY="musicLinkLogs.retentionDays";
let cleaning=false;
let timer: ReturnType<typeof setInterval> | undefined;
export class LinkLogValidationError extends Error {}
export class LinkLogBusyError extends Error {}
export const validRetentionDays=(value:unknown):value is number=>typeof value==="number" && Number.isInteger(value) && value>=1 && value<=90;
export function getMusicLinkLogPolicy() {
  const days=configManager.get(KEY,7);
  return {retentionDays:validRetentionDays(days)?days:7,writeFailures:musicLinkLogWriteFailures(),cleaning};
}
export async function setMusicLinkLogPolicy(value:unknown) {
  if (!validRetentionDays(value)) throw new LinkLogValidationError("保留天数必须为 1~90 的整数");
  await configManager.set(KEY,value);
  return getMusicLinkLogPolicy();
}
export function beijingToday(now=Date.now()) {
  return Date.parse(getBeijingPeriodKeys(now).dayKey+"T00:00:00+08:00");
}
function epoch(raw:unknown, fallback:number) {
  if(raw===undefined) return fallback;
  if(typeof raw!=="string" || !/^\d{1,15}$/.test(raw)) throw new LinkLogValidationError("时间范围无效");
  const value=Number(raw);
  if(!Number.isSafeInteger(value)) throw new LinkLogValidationError("时间范围无效");
  return value;
}
export function parseLinkLogQuery(raw:Record<string,unknown>, now=Date.now()):LinkLogQuery {
  const from=epoch(raw.from,beijingToday(now)), to=epoch(raw.to,now+1);
  if(to<=from || to-from>91*DAY) throw new LinkLogValidationError("查询时间范围须在 91 天以内");
  const query:LinkLogQuery={from,to,offset:raw.offset,limit:raw.limit};
  const limits={source:32,purpose:16,status:16,deviceKind:16,userId:32,deviceId:36,songId:255,id:36,cacheStatus:32,credentialId:64,keyword:255} as const;
  for(const key of Object.keys(limits) as (keyof typeof limits)[]) {
    const value=raw[key];
    if(value===undefined || value==="") continue;
    if(typeof value!=="string" || value.length>limits[key]) throw new LinkLogValidationError("筛选条件无效");
    query[key]=value;
  }
  return query;
}
export async function getMusicLinkLogOverview(query:LinkLogQuery) {
  const rows=await summarizeMusicLinkLogs(query);
  const total=rows.reduce((n,row)=>n+Number(row.total),0);
  const success=rows.filter(r=>r.status==="success").reduce((n,row)=>n+Number(row.total),0);
  const failed=rows.filter(r=>r.status==="failed").reduce((n,row)=>n+Number(row.total),0);
  const rejected=rows.filter(r=>r.status==="rejected").reduce((n,row)=>n+Number(row.total),0);
  const hits=rows.filter(r=>Number(r.cache_hit)===1).reduce((n,row)=>n+Number(row.total),0);
  const cacheRequests=rows.filter(r=>r.cache_hit!==null).reduce((n,row)=>n+Number(row.total),0);
  return {total,success,failed,rejected,hits,cacheRequests,successRate:total?success/total:null,cacheHitRate:cacheRequests?hits/cacheRequests:null,writeFailures:musicLinkLogWriteFailures()};
}
export function cleanupCutoff(raw:unknown,now=Date.now()) {
  const input=raw && typeof raw==="object" ? raw as Record<string,unknown> : {};
  if(input.mode==="today") return beijingToday(now);
  if(input.mode==="days" && validRetentionDays(input.days)) return now-input.days*DAY;
  throw new LinkLogValidationError("请选择有效的清理方式及天数（1~90）");
}
export async function previewMusicLinkLogCleanup(raw:unknown) {
  const cutoff=cleanupCutoff(raw);
  return {cutoff,count:await countMusicLinkLogsBefore(cutoff)};
}
export async function cleanupMusicLinkLogs(cutoff:number) {
  if(cleaning || isMaintenanceMode()) throw new LinkLogBusyError("日志清理正在执行或处于维护模式");
  cleaning=true;
  const release=trackBusinessRequest();
  let deleted=0;
  try {
    const deadline=Date.now()+8000;
    // 已开始但一小时未结束的记录只标记疑似中断，不推断失败原因。
    await markStaleMusicLinkLogs(Date.now()-3600_000,undefined,activeMusicLinkLogIds());
    for(let i=0;i<40 && Date.now()<deadline;i++) {
      const n=await deleteMusicLinkLogBatch(cutoff);
      deleted+=n;
      if(n===0) break;
      await new Promise(resolve=>setTimeout(resolve,10));
    }
    const remaining=await countMusicLinkLogsBefore(cutoff);
    return {cutoff,deleted,remaining,hasMore:remaining>0};
  } finally { cleaning=false; release(); }
}
export async function executeMusicLinkLogCleanup(raw:unknown) {
  const expected=cleanupCutoff(raw);
  const input=raw as Record<string,unknown>;
  const cutoff=input.cutoff;
  if(typeof cutoff!=="number" || !Number.isSafeInteger(cutoff) || cutoff>expected || expected-cutoff>600_000)
    throw new LinkLogValidationError("清理预览已过期，请重新预览");
  return cleanupMusicLinkLogs(cutoff);
}
export function startMusicLinkLogCleanup() {
  if(timer) return;
  const run=async()=>{
    if(cleaning || isMaintenanceMode() || !configManager.isInitialized()) return;
    try { await cleanupMusicLinkLogs(Date.now()-getMusicLinkLogPolicy().retentionDays*DAY); }
    catch { console.warn("[music-link-log] 自动清理失败"); }
  };
  timer=setInterval(()=>{void run();},3600_000);
  timer.unref();
}
export function stopMusicLinkLogCleanup() { if(timer) clearInterval(timer); timer=undefined; }
