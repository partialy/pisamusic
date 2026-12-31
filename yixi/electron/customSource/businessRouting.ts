import {createHash} from "node:crypto";
import {identityRevision} from "../account/accountIdentity";
import {
  getCachedBootstrapSync,
  getStartupServiceState,
  isDownloadPermissionEnabled,
  isModulePermissionEnabled,
  isPlayPermissionEnabled,
  SystemPayloadError,
} from "../system/systemClient";
import {canMusicSource} from "../../src/musicQuality/musicSourceRuntime";
import {isQualitySource,isQualityKeyAllowed} from "../../src/musicQuality/musicQualityPolicy";
import {getCurrentQualityAccessLevel} from "../music/qualityAccess";
import {toLxPlatform} from "./protocol.ts";
import {modeFor} from "./types.ts";
import type {LxQuality,ResourcePurpose,ProviderMode} from "./types.ts";
import {planCandidates} from "./routingPolicy.ts";
import {getCustomSourceService} from "./serviceRegistry";
import {prepareLxPlaybackMetadata} from "./playbackMetadataProvider";
import {getGuestPlaybackQuota} from "../music/guestPlaybackQuota";
import {isExplicitNoSourceError,NoAvailableSourceError} from "../music/sourceFallback/types";

export type BusinessTrack={source:string;id?:string;urlParam?:string;qualityKey?:string;name?:string;singer?:string;album?:string;durationMs?:number;duration?:number;cover?:string;musicServiceExtra?:Record<string,string>;kgMixSongId?:string;availableForPlayback?:boolean};
export type LocalResource={url:string;identity:string;allowed:()=>boolean};
export function qualityForKey(key?:string):LxQuality|undefined{
 switch(key){
 case "kg:128":case "wy-br:128000":case "wy-level:standard":case "kw:standard":case "qq:standard":case "migu:standard":return "128k";
 case "kg:320":case "wy-br:320000":case "wy-level:exhigh":case "kw:exhigh":case "qq:high":case "migu:high":return "320k";
 case "kg:flac":case "wy-level:lossless":case "kw:lossless":case "qq:lossless":case "migu:lossless":return "flac";
 case "kg:high":case "wy-level:hires":case "kw:hires":case "qq:hires":case "migu:hires":return "flac24bit";
 default:return undefined;
 }
}
const trackId=(track:BusinessTrack)=>String(track.urlParam||track.id||"");
export function customMode(track:BusinessTrack,purpose:ResourcePurpose):ProviderMode{
 if(!isModulePermissionEnabled("custom_source"))return "builtin";
 const state=getCustomSourceService()?.manager.snapshot();
 if(!state?.enabled||!toLxPlatform(track.source)||/^pc:/.test(trackId(track)))return "builtin";
 return modeFor(state,purpose);
}
export function isLocalIdentity(identity?:string){return /^custom:[a-f0-9]{64}$/.test(identity??"");}
export function canFallbackFromServer(error:unknown){
 if(getGuestPlaybackQuota(error)?.reason==="GUEST_PLAYBACK_QUOTA_EXCEEDED")return true;
  if(error instanceof SystemPayloadError&&error.status===409){
  const data=error.data as {reason?:string;subjectType?:string;daily?:unknown;extraRemaining?:number}|undefined;
  if(data?.reason==="DAILY_DOWNLOAD_LIMIT_EXCEEDED"||data?.reason==="DOWNLOAD_QUOTA_EXCEEDED"||data?.subjectType&&data.daily&&typeof data.extraRemaining==="number")return true;
 }
 if(error instanceof SystemPayloadError&&error.status===502&&["所选及可用的较低音质暂无完整音频","候选音源暂不可下载"].includes(error.message))return true;
 if(NoAvailableSourceError.isNoAvailableSourceError(error))return Array.isArray(error.attempts)&&!error.attempts.some(a=>["timeout","error","quality_changed_rejected"].includes(a.outcome));
 return isExplicitNoSourceError(error);
}
export async function resolveLocalResource(track:BusinessTrack,purpose:ResourcePurpose,signal:AbortSignal,lockedIdentity?:string):Promise<LocalResource|undefined>{
 const service=getCustomSourceService(),source=toLxPlatform(track.source),quality=qualityForKey(track.qualityKey),id=trackId(track);
 if(!service||!source||!quality||!id||/^pc:/.test(id)){if(lockedIdentity)throw Error("ROUTE_CHANGED");return;}
 const revision=identityRevision();
 const allowed=()=>{
  const bootstrap=getCachedBootstrapSync();
  return revision===identityRevision()&&track.availableForPlayback!==false&&!!bootstrap&&
   isModulePermissionEnabled("custom_source")&&
   canMusicSource(track.source,purpose,bootstrap,!!getStartupServiceState().localMode)&&
   (purpose!=="play"||isPlayPermissionEnabled())&&
   (purpose!=="download"||isDownloadPermissionEnabled())&&isQualitySource(track.source)&&
   isQualityKeyAllowed(track.source,track.qualityKey,getCurrentQualityAccessLevel(),bootstrap,purpose==="download");
 };
 if(!allowed())throw Error("ACCESS_DENIED");
 const snapshot=service.manager.snapshot();
 const candidates=planCandidates(snapshot,source,quality,true,purpose).filter(c=>c.kind==="custom");
 const resourceId=(idOfProvider:string,sha:string)=>"custom:"+createHash("sha256").update(JSON.stringify([idOfProvider,sha,track.source,id,track.qualityKey])).digest("hex");
 const eligible=candidates.filter(c=>!lockedIdentity||resourceId(c.id,c.sha256)===lockedIdentity);
 if(!eligible.length){if(lockedIdentity)throw Error("ROUTE_CHANGED");return;}
 const totalSignal=AbortSignal.any([signal,AbortSignal.timeout(20000)]);
 let request:Awaited<ReturnType<typeof prepareLxPlaybackMetadata>>;
 try{request=await prepareLxPlaybackMetadata({source:track.source,id,name:track.name??"",singer:track.singer??"",album:track.album,durationMs:track.durationMs??(track.duration?Math.round(track.duration*1000):undefined),coverUrl:track.cover,extra:track.musicServiceExtra,kgMixSongId:track.kgMixSongId,playable:track.availableForPlayback},quality,totalSignal);}
 catch(error){signal.throwIfAborted();if(!allowed())throw Error("ACCESS_DENIED");if(lockedIdentity)throw Error("METADATA_INCOMPLETE");return;}
 for(const candidate of eligible){
  signal.throwIfAborted();if(totalSignal.aborted)break;
  const current=()=>allowed()&&service.manager.snapshot().enabled&&modeFor(service.manager.snapshot(),purpose)!=="builtin"&&service.manager.snapshot().scripts.some(s=>s.id===candidate.id&&s.sha256===candidate.sha256&&s.enabled);
  try{
   const url=await service.resolveAuthorized(candidate.id,candidate.sha256,request,totalSignal,8000,async()=>current(),purpose);
   signal.throwIfAborted();if(!current())throw Error("ROUTE_CHANGED");
   return {url,identity:resourceId(candidate.id,candidate.sha256),allowed:current};
  }catch(error){
   signal.throwIfAborted();if(!allowed()||error instanceof Error&&["ACCESS_DENIED","AUTHORIZATION_REQUIRED"].includes(error.message))throw Error("ACCESS_DENIED");
  }
 }
 if(lockedIdentity)throw Error("NO_RESOURCE");
 return undefined;
}
