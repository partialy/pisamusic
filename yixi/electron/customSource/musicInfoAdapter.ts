import {qualities} from "./types.ts";
import type {LxQuality} from "./types.ts";
import {toLxPlatform} from "./protocol.ts";
import {parseNetworkUrl} from "./security/networkPolicy.ts";

export type LxQualityFact={type:LxQuality;size?:string|null;hash?:string};
/** 只接受已知真实元数据；qualityFacts 由精确元数据层提供，不用脚本能力冒充歌曲可用音质。 */
export type LxTrackFacts={source:string;id:string;name:string;singer:string;album?:string;durationMs?:number;coverUrl?:string;extra?:Record<string,string>;qualityFacts:LxQualityFact[]};
const numeric=(value:unknown)=>typeof value==="string"&&/^[1-9]\d{0,19}$/.test(value)?value:undefined;
const mid=(value:unknown)=>typeof value==="string"&&/^[a-zA-Z0-9]{1,32}$/.test(value)?value:undefined;
const hash=(value:unknown)=>typeof value==="string"&&/^[0-9a-f]{32}$/i.test(value)&&!/^0+$/.test(value)?value:undefined;
const miguId=(value:unknown)=>typeof value==="string"&&/^[a-zA-Z0-9_-]{1,191}$/.test(value)?value:undefined;
function publicImage(value:string|undefined):string|undefined{
 if(!value)return undefined;
 try{const url=parseNetworkUrl(value);return url.search?undefined:url.href;}catch{return undefined;}
}
function required(value:string|undefined):string{if(!value)throw Error("METADATA_INCOMPLETE");return value;}
export function buildLxMusicInfo(input:LxTrackFacts,requested:LxQuality):Record<string,unknown>{
 const source=toLxPlatform(input.source);
 if(!source)throw Error("SOURCE_UNSUPPORTED");
 if(!input.name?.trim()||!input.singer?.trim())throw Error("METADATA_INCOMPLETE");
 const extra=input.extra??{};
 const types:Array<{type:LxQuality;size:string|null;hash?:string}>=[];
 const seen=new Set<LxQuality>();
 for(const q of input.qualityFacts){
  if(!qualities.includes(q.type)||seen.has(q.type))continue;
  const h=source==="kg"?hash(q.hash):undefined;
  if(source==="kg"&&!h)continue;
  seen.add(q.type);
  types.push({type:q.type,size:typeof q.size==="string"&&q.size.length<=64?q.size:null,...(h?{hash:h}:{})});
 }
 if(!seen.has(requested))throw Error("METADATA_INCOMPLETE");
 const byType=Object.fromEntries(types.map(({type,...rest})=>[type,rest]));
 const result:Record<string,unknown>={source,name:input.name,singer:input.singer,albumName:input.album??"",types,_types:byType};
 const duration=input.durationMs;
 if(typeof duration==="number"&&Number.isSafeInteger(duration)&&duration>0){
  const seconds=Math.floor(duration/1000);result.interval=String(Math.floor(seconds/60)).padStart(2,"0")+":"+String(seconds%60).padStart(2,"0");
 }
 const img=publicImage(input.coverUrl);if(img)result.img=img;
 const albumId=numeric(extra.album_id);if(albumId)result.albumId=albumId;
 switch(source){
 case "kg":
  // LX KG songmid = Audioid，albumAudioId = MixSongID，hash = FileHash。
  result.songmid=required(numeric(extra.audio_id));
  result.hash=required(hash(input.id));
  if(numeric(extra.album_audio_id))result.albumAudioId=extra.album_audio_id;
  break;
 case "tx":
  result.songmid=required(mid(input.id));
  if(/^\d+$/.test(String(result.songmid))||(extra.songmid&&extra.songmid!==input.id))throw Error("METADATA_INCOMPLETE");
  result.strMediaMid=required(mid(extra.media_mid));
  if(numeric(extra.song_id))result.songId=extra.song_id;
  if(mid(extra.album_mid))result.albumMid=extra.album_mid;
  break;
 case "mg":
  // MG 的播放 ID 不等价于两个上游字段；缺失时等待精确元数据。
  result.songmid=required(miguId(extra.song_id));
  result.copyrightId=required(miguId(extra.copyright_id));
  break;
 case "wy":case "kw":result.songmid=required(numeric(input.id));break;
 }
 return result;
}
