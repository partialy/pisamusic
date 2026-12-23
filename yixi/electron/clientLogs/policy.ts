import { CLIENT_LOG_CATEGORIES, type ClientLogCategory, type ClientLogLevel } from "../../src/types/clientLogs";
type Level = ClientLogLevel | "DEBUG";
export const levelRank:Record<Level,number>={DEBUG:10,INFO:20,WARN:30,ERROR:40,FATAL:50};
type ModulePolicy={enabled:boolean;captureMinLevel:Level;manualUploadEnabled:boolean;autoUploadEnabled:boolean;autoUploadMinLevel:Level;localRetentionDays:number;sampleRate:number;trigger:"error_and_periodic"|"periodic"|"next_launch_and_periodic"};
export type DiagnosticPolicy={revision:number;expiresAt:number;enabled:boolean;manualUploadEnabled:boolean;autoUploadEnabled:boolean;localStorage:{softLimitMiB:number;errorRetentionDays:number};upload:{mode:"error_and_periodic"|"error_only"|"periodic";intervalMinutes:number;network:"wifi_only"|"any";requireBatteryNotLow:boolean;batchMaxEvents:number;batchMaxBytes:number;dailyMaxEvents:number;dailyMaxBytes:number};modules:Record<ClientLogCategory,ModulePolicy>};
const obj=(v:unknown):Record<string,unknown>=>v && typeof v==="object" && !Array.isArray(v) ? v as Record<string,unknown> : {};
const num=(v:unknown,lo:number,hi:number,fallback:number)=>typeof v==="number" && Number.isFinite(v)?Math.max(lo,Math.min(hi,Math.floor(v))):fallback;
const level=(v:unknown,fallback:Level):Level=>typeof v==="string"&&Object.hasOwn(levelRank,v)?v as Level:fallback;
export function normalizeDiagnosticPolicy(raw:unknown):DiagnosticPolicy {
 const p=obj(raw), u=obj(p.upload), storage=obj(p.localStorage), modules=obj(p.modules);
 const known=p.schemaVersion===1 && typeof p.expiresAt==="number" && Number.isFinite(p.expiresAt) && typeof p.revision==="number" && Number.isSafeInteger(p.revision);
 return {
 revision:known?Number(p.revision):0,expiresAt:known?Number(p.expiresAt):0,enabled:p.enabled!==false,
 manualUploadEnabled:known&&p.manualUploadEnabled===true,autoUploadEnabled:known&&p.autoUploadEnabled===true,
 localStorage:{softLimitMiB:num(storage.softLimitMiB,1,50,50),errorRetentionDays:num(storage.errorRetentionDays,1,30,30)},
 upload:{mode:u.mode==="error_only"||u.mode==="periodic"?u.mode:"error_and_periodic",intervalMinutes:num(u.intervalMinutes,15,1440,60),network:u.network==="any"?"any":"wifi_only",requireBatteryNotLow:u.requireBatteryNotLow!==false,batchMaxEvents:num(u.batchMaxEvents,1,100,100),batchMaxBytes:num(u.batchMaxBytes,1024,524288,524288),dailyMaxEvents:num(u.dailyMaxEvents,1,5000,500),dailyMaxBytes:num(u.dailyMaxBytes,1024,10485760,2097152)},
 modules:Object.fromEntries(CLIENT_LOG_CATEGORIES.map(category=>{const m=obj(modules[category]);return [category,{enabled:m.enabled!==false,captureMinLevel:level(m.captureMinLevel,category==="system"||category==="webview"?"WARN":"ERROR"),manualUploadEnabled:known&&m.manualUploadEnabled===true,autoUploadEnabled:known&&m.autoUploadEnabled===true,autoUploadMinLevel:level(m.autoUploadMinLevel,"ERROR"),localRetentionDays:num(m.localRetentionDays,1,30,7),sampleRate:typeof m.sampleRate==="number"&&Number.isFinite(m.sampleRate)?Math.max(0,Math.min(1,m.sampleRate)):1,trigger:m.trigger==="periodic"||m.trigger==="next_launch_and_periodic"?m.trigger:"error_and_periodic"}];})) as Record<ClientLogCategory,ModulePolicy>
 };
}
export function canCapture(p:DiagnosticPolicy,category:ClientLogCategory,level:ClientLogLevel,random=Math.random) {
 const m=p.modules[category];return p.enabled&&m.enabled&&levelRank[level]>=levelRank[m.captureMinLevel]&&(category==="network"||levelRank[level]>=40||random()<m.sampleRate);
}
export function canUpload(p:DiagnosticPolicy,category:ClientLogCategory,level:ClientLogLevel,mode:"manual"|"auto",now=Date.now()) {
 if(!p.enabled||p.expiresAt<=now)return false;
 const m=p.modules[category];if(!m.enabled)return false;
 if(mode==="manual")return p.manualUploadEnabled&&m.manualUploadEnabled;
 return p.autoUploadEnabled&&m.autoUploadEnabled&&levelRank[level]>=levelRank[m.autoUploadMinLevel]&&(p.upload.mode!=="error_only"||levelRank[level]>=40);
}