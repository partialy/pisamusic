import { createHash } from "node:crypto";
import type { SongDownloadAcquireItemInput } from "../../../db/songDownloadStore";
import { objectValue } from "../adapter";
import { QQ_QUALITY_PRESET_MAP } from "../qq";
import type { LinkSource } from "../types";
import type { PreparedDownloadCandidate } from "./plan";

export type IssuedDownloadV3 = { schemaVersion:2; candidate:PreparedDownloadCandidate; actualQualityKey:string; resourceIdentity:string };
export type DownloadProtocolV3Result = {
  originSource:LinkSource; originSongId:string; requestedQualityKey:string; actualSource:LinkSource; actualSongId:string;
  actualQualityKey:string; resourceIdentity:string; extension:string; switched:boolean; downgraded:boolean;
  matchScore?:number; policyRevision?:number; mappingRevision?:number; url:string;
};
export function issueV3(candidate:PreparedDownloadCandidate,quality:string,assetVersion?:string):IssuedDownloadV3{
  const req=candidate.request;
  const resourceIdentity=createHash("sha256").update(JSON.stringify([req.source,req.id,req.variant,req.value,req.extra??null,quality,assetVersion??null])).digest("hex");
  return {schemaVersion:2,candidate,actualQualityKey:quality,resourceIdentity};
}
export function sameV3Issue(previous:IssuedDownloadV3,next:IssuedDownloadV3){
  return previous.schemaVersion===2 && previous.resourceIdentity===next.resourceIdentity &&
    previous.candidate.key===next.candidate.key && previous.actualQualityKey===next.actualQualityKey;
}

const EXTENSIONS=new Set(["mp3","flac","ogg","m4a","aac","wav","ape","wma","aiff","opus","nac","dsf","dff"]);
function extension(raw:unknown){
  if(typeof raw!=="string")return;
  const ext=raw.trim().toLowerCase().replace(/^\./,"");
  const normalized=ext==="mp4"||ext==="m4s"?"m4a":ext==="aif"?"aiff":ext;
  return EXTENSIONS.has(normalized)?normalized:undefined;
}
export function inferDownloadExtension(candidate:PreparedDownloadCandidate,quality:string,url:string,body:unknown):string {
  const raw=objectValue(body);
  const nested=objectValue(raw.data);
  const wy=Array.isArray(raw.data)?raw.data.map(objectValue).find(x=>x.url===url):undefined;
  const reported=extension(wy?.type)||extension(nested.extName)||extension(raw.extName)||extension(raw.format);
  if(reported)return reported;
  if(candidate.request.source==="qq"){
    const ext=extension(QQ_QUALITY_PRESET_MAP.get(candidate.request.value)?.ext);
    if(ext)return ext;
  }
  const urlExt=extension(new URL(url).pathname.split(".").at(-1));
  if(urlExt)return urlExt;
  if(candidate.request.source==="bilibili")return "m4a";
  return /lossless|flac|hires|master|kg(?:-lite)?:high/.test(quality)?"flac":"mp3";
}
export function normalizedV3Download(
  item:SongDownloadAcquireItemInput,issued:IssuedDownloadV3,url:string,body:unknown,policyRevision?:number,mappingRevision?:number,
):DownloadProtocolV3Result{
  const {candidate,actualQualityKey,resourceIdentity}=issued;
  return {originSource:item.source as LinkSource,originSongId:item.songId,requestedQualityKey:item.qualityKey,
    actualSource:candidate.request.source,actualSongId:candidate.request.id,actualQualityKey,resourceIdentity,
    extension:inferDownloadExtension(candidate,actualQualityKey,url,body),switched:item.source!==candidate.request.source,
    downgraded:candidate.downgraded??(item.source===candidate.request.source && item.qualityKey!==actualQualityKey),
    matchScore:candidate.matchScore,policyRevision,mappingRevision,url};
}
