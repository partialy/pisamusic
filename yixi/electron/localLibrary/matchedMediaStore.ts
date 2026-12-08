import {createHash} from "node:crypto";
import {statSync} from "node:fs";
import {getAppDatabase} from "../database";
import type {MusicLyricResult} from "../music/types";
export type MatchedMedia={cover?:string;lyrics?:MusicLyricResult};
export function mediaFingerprint(filePath:string){
 const info=statSync(filePath);if(!info.isFile())throw new Error("不是音频文件");
 return createHash("sha256").update(JSON.stringify([filePath,info.size,Math.floor(info.mtimeMs)])).digest("hex");
}
export function readMatchedMedia(filePath:string):MatchedMedia{
 try{return getAppDatabase().getSetting<MatchedMedia>("main:matched-media:"+mediaFingerprint(filePath))?.value??{};}catch{return {};}
}
export function saveMatchedMedia(filePath:string,fingerprint:string,media:MatchedMedia){
 if(mediaFingerprint(filePath)!==fingerprint)throw new Error("音频文件已变化");
 getAppDatabase().setSetting("main:matched-media:"+fingerprint,media);
}
