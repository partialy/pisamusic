import type {Registry,LxPlatform,LxQuality,ResourcePurpose} from "./types.ts";
import {modeFor} from "./types.ts";
export type Candidate = {kind:"builtin"} | {kind:"custom";id:string;sha256:string};
export function planCandidates(registry:Registry,source:LxPlatform|undefined,quality:LxQuality|undefined,authorized:boolean,purpose:ResourcePurpose="play"):Candidate[]{
 const builtin:Candidate={kind:"builtin"};
 if(!registry.enabled||modeFor(registry,purpose)==="builtin"||!source)return [builtin];
 if(!authorized) return modeFor(registry,purpose)==="custom_only"?[]:[builtin];
 const custom:Candidate[]=quality?registry.scripts.filter(s=>s.enabled&&s.capabilities.some(c=>c.source===source&&c.qualities.includes(quality))).sort((a,b)=>a.priority-b.priority||a.id.localeCompare(b.id)).map(s=>({kind:"custom",id:s.id,sha256:s.sha256})):[];
 switch(modeFor(registry,purpose)){
 case "custom_first":return [...custom,builtin];
 case "builtin_first":return [builtin,...custom];
 case "custom_only":return custom;
 default:return [builtin];
 }
}
export const terminalErrors=new Set(["ACCESS_DENIED","AUTHORIZATION_REQUIRED","QUOTA_EXHAUSTED","CANCELLED"]);
