import type { Song } from "../../src/types/song";
import type { PersonalCloudSource } from "../../src/types/personalCloud";
export type CloudDescriptor={key:string;params:Record<string,string>;song:Omit<Song,"id"|"urlParam">;matchType?:string};
const str=(v:unknown)=>typeof v==="string"?v.trim():typeof v==="number"&&Number.isFinite(v)?String(v):"";
const num=(v:unknown)=>Math.max(0,Number(v)||0);
const obj=(v:unknown):Record<string,any>=>v&&typeof v==="object"&&!Array.isArray(v)?v as Record<string,any>:{};
export function firstHttpUrl(value:unknown):string{
 for(const candidate of Array.isArray(value)?value:[value]){try{const u=new URL(str(candidate));if(["http:","https:"].includes(u.protocol)&&!u.username&&!u.password)return u.toString();}catch{}}
 return "";
}
export function parsePersonalCloudPage(source:PersonalCloudSource,raw:unknown,page:number,limit:number){
 const root=obj(raw),kg=source==="kg";
 if(kg?(Number(root.status)!==1||Number(root.error_code)!==0):Number(root.code)!==200)throw new Error("云盘账号失效或请求失败，请重新登录后重试");
 const data=kg?obj(root.data):root;
 const items=kg?data.list:root.data;
 if(!Array.isArray(items)&&!(kg&&items===""))throw new Error("云盘返回格式异常");
 const rows:CloudDescriptor[]=[];
 for(const value of Array.isArray(items)?items:[]){
  const item=obj(value);
  if(kg){
   const hash=str(item.hash).toLowerCase(),kv=str(item.kv_id),name=str(item.name),artist=str(item.author_name)||"未知歌手";
   if(!hash)continue;
   const album=obj(item.album_info),authors=Array.isArray(item.authors)?item.authors:[];
   const cover=firstHttpUrl([str(album.sizable_cover).replaceAll("{size}","480"),...authors.map(a=>str(obj(a).sizable_avatar).replaceAll("{size}","480"))]);
   const title=name.replace(/\.[a-z0-9]{2,5}$/i,"").replace(/^.*?\s+-\s+/,"")||name||"未知歌曲";
   const duration=num(item.timelen);
   rows.push({key:kv||hash,params:{hash,name,kv_id:kv,audio_id:str(item.audio_id)||"0",album_audio_id:str(item.album_audio_id)||"0"},song:{source,name:title,singer:artist,album:str(album.album_name),cover,duration:duration>0&&duration<10000?duration*1000:duration,playable:true}});
  }else{
   const p=obj(item.privateCloud),s=obj(item.simpleSong),al=obj(s.al);
   const id=str(p.songId)||str(item.songId)||str(s.id);
   if(!/^\d+$/.test(id)||id==="0")continue;
   const singer=str(p.artist)||str(item.artist)||(Array.isArray(s.ar)?s.ar.map(a=>str(obj(a).name)).filter(Boolean).join(" / "):"")||"未知歌手";
   rows.push({key:str(p.id)||str(item.pcId)||id,params:{id},matchType:str(item.matchType),song:{source,name:str(p.song)||str(item.songName)||str(s.name)||str(p.fileName||item.fileName)||"未知歌曲",singer,album:str(p.album)||str(item.album)||str(al.name),cover:firstHttpUrl(al.picUrl),duration:num(s.dt),playable:true}});
  }
 }
 const total=num(kg?data.list_count:root.count);
 return {rows,total,usedBytes:num(kg?data.used_size:root.size),maxBytes:num(kg?data.max_size:root.maxSize),hasMore:Array.isArray(items)&&items.length>0&&(kg?page*limit<total:root.hasMore===true),listVer:str(data.list_ver)};
}
