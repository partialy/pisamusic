import {getCachedBootstrapSync,getStartupServiceState,requestSystem} from "../system/systemClient";
import {currentAuthAttempt} from "../account/accountIdentity";
import {canMusicSource} from "../../src/musicQuality/musicSourceRuntime";
import {DefaultPlaybackSourceMetadataGateway} from "../music/sourceFallback/metadataGateway";
import {getDownloadSongQualities} from "../music/songDownloadQualities";
import {nativeQqDetail} from "../music/native/qq/qqClient";
import {mapQqSearchTrack} from "../music/qqSearchAdapter";


import {buildLxMusicInfo} from "./musicInfoAdapter.ts";
import type {LxTrackFacts} from "./musicInfoAdapter.ts";
import {kgMetadataFacts,dynamicMetadataFacts,kwMetadataFacts} from "./metadataFacts.ts";
import {toLxPlatform} from "./protocol.ts";
import type {LxQuality} from "./types.ts";
import type {LxRequest} from "./runtime/quickjsRuntime.ts";

export type PlaybackTrackFacts=Omit<LxTrackFacts,"qualityFacts">&{kgMixSongId?:string;playable?:boolean};
const gateway=new DefaultPlaybackSourceMetadataGateway();
/** Read-only production adapter. No playback URL, no generic cookie forwarding and no grant. */
export async function prepareLxPlaybackMetadata(track:PlaybackTrackFacts,quality:LxQuality,signal?:AbortSignal):Promise<LxRequest>{
 const source=toLxPlatform(track.source);if(!source)throw Error("SOURCE_UNSUPPORTED");
 const generation=currentAuthAttempt();
 const check=(capability:"play"|"search"|"quality"="play")=>{
  if(signal?.aborted)throw Error("CANCELLED");
  if(currentAuthAttempt()!==generation||track.playable===false||!canMusicSource(track.source,"play",getCachedBootstrapSync(),getStartupServiceState().localMode)||
     !canMusicSource(track.source,capability,getCachedBootstrapSync(),getStartupServiceState().localMode))throw Error("ACCESS_DENIED");
 };
 check();
 let evidence:LxTrackFacts={...track,qualityFacts:[]};
 try{
  switch(track.source){
   case "kg":{
    check("search");if(!track.name.trim())throw Error("METADATA_INCOMPLETE");
    const rows=await gateway.searchKgForHash(track.name,20);check("search");
    evidence=kgMetadataFacts(evidence,rows.filter(row=>!track.kgMixSongId||String(row?.MixSongID??"")===track.kgMixSongId));break;
   }
   case "qq":{
    check("quality");
    if(!track.extra?.media_mid){
     const raw=await nativeQqDetail(track.id);check("play");
     const detail=raw?mapQqSearchTrack(raw):null;
     if(!detail||detail.id!==track.id)throw Error("METADATA_INCOMPLETE");
     evidence={...evidence,extra:detail.musicServiceExtra};
    }
    const result=await getDownloadSongQualities({source:"qq",id:track.id});check("quality");
    evidence=dynamicMetadataFacts(evidence,result.qualities);break;
   }
   case "wy":{
    check("quality");
    const result=await getDownloadSongQualities({source:"wy",id:track.id});check("quality");
    evidence=dynamicMetadataFacts(evidence,result.qualities);break;
   }
   case "kw":{
    check("search");
    if(getCachedBootstrapSync()?.musicSources?.kuwo?.legacySearch===false)throw Error("ACCESS_DENIED");
    const query=new URLSearchParams({keywords:track.name,offset:"0",limit:"20"});
    const response=await requestSystem<{list:unknown[]}>("/api/music/v2/kw/song/search?"+query.toString(),{signal});check("search");
    if(!response.success||!Array.isArray(response.data?.list))throw Error("METADATA_INCOMPLETE");
    evidence=kwMetadataFacts(evidence,response.data.list);break;
   }
   default:throw Error("METADATA_INCOMPLETE");
  }
 }catch(error){
  if(signal?.aborted)throw Error("CANCELLED");
  if(error instanceof Error&&["ACCESS_DENIED","CANCELLED"].includes(error.message))throw error;
  throw Error("METADATA_INCOMPLETE");
 }
 check();
 return {source,action:"musicUrl",info:{type:quality,musicInfo:buildLxMusicInfo(evidence,quality)}};
}
