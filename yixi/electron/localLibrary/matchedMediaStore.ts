import {createHash} from "node:crypto";
import {statSync} from "node:fs";
import {getAppDatabase} from "../database";
import type {MusicLyricResult} from "../music/types";
import type {MediaMatchStorageStats} from "../../src/types/localMediaMatch";
export type MatchedMedia={cover?:string;lyrics?:MusicLyricResult;coverMethod?:"AUTO"|"MANUAL";lyricMethod?:"AUTO"|"MANUAL"};
const PREFIX="main:matched-media:";
export function mediaFingerprint(filePath:string){
 const info=statSync(filePath);if(!info.isFile())throw new Error("不是音频文件");
 return createHash("sha256").update(JSON.stringify([filePath,info.size,Math.floor(info.mtimeMs)])).digest("hex");
}
export function readMatchedMedia(filePath:string):MatchedMedia{
 try{return getAppDatabase().getSetting<MatchedMedia>(PREFIX+mediaFingerprint(filePath))?.value??{};}catch{return {};}
}
export function saveMatchedMedia(filePath:string,fingerprint:string,media:MatchedMedia){
 if(mediaFingerprint(filePath)!==fingerprint)throw new Error("音频文件已变化");
 const latest=readMatchedMedia(filePath);
 const next={...latest,...media};
 // Manual resources are immutable to automatic work, including late results.
 if(latest.coverMethod==="MANUAL"&&media.coverMethod!=="MANUAL"){next.cover=latest.cover;next.coverMethod=latest.coverMethod;}
 if(latest.lyricMethod==="MANUAL"&&media.lyricMethod!=="MANUAL"){next.lyrics=latest.lyrics;next.lyricMethod=latest.lyricMethod;}
 getAppDatabase().setSetting(PREFIX+fingerprint,next);
}
export function splitAutoMedia(media:MatchedMedia){
 const keep:MatchedMedia={};
 if(media.coverMethod==="MANUAL"){keep.cover=media.cover;keep.coverMethod="MANUAL";}
 if(media.lyricMethod==="MANUAL"){keep.lyrics=media.lyrics;keep.lyricMethod="MANUAL";}
 return keep;
}
export function matchedMediaStats():MediaMatchStorageStats{
 const db=getAppDatabase(),stats={autoLyrics:0,autoCovers:0,manualLyrics:db.localLyricMatches.listKeys().songKeys.length,manualCovers:0,autoBytes:0};
 for(const row of db.listMainSettings<MatchedMedia>(PREFIX)){
  const m=row.value;if(!m)continue;
  if(m.lyrics){if(m.lyricMethod==="MANUAL")stats.manualLyrics++;else{stats.autoLyrics++;stats.autoBytes+=Buffer.byteLength(JSON.stringify(m.lyrics),"utf8");}}
  if(m.cover){if(m.coverMethod==="MANUAL")stats.manualCovers++;else{stats.autoCovers++;stats.autoBytes+=Buffer.byteLength(m.cover,"utf8");}}
 }
 return stats;
}
export function clearAutoMatchedMedia(){
 const db=getAppDatabase();
 for(const row of db.listMainSettings<MatchedMedia>(PREFIX)){
  if(!row.value)continue;
  const keep=splitAutoMedia(row.value);
  if(!keep.cover&&!keep.lyrics)db.deleteSetting(row.key);else db.setSetting(row.key,keep);
 }
 return matchedMediaStats();
}
