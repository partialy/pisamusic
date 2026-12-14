import { publicRequestCache } from "../../requestCache/cacheManager";
import { projectPublicGatewayPayload } from "../../requestCache/publicGatewayPayload";
import { KG_PROFILE, KL_PROFILE } from "./protocol";
import { nativeSearchRaw,nativeSearchKlRaw,mapNativeSearchTracks,nativeLyrics,nativeWyDetail,nativeKgSuggest,nativeKgHotSearch,nativeKgDownloadQualities,nativeWyDownloadQualities,nativePlaylistSearch,nativePlaylistCategories,type KgHotSearchResponse, type NativeSearchTrack } from "./client";
import { nativeSearchQq, nativeQqLyrics, nativeQqDownloadQualities, nativeQqDetail } from "./qq/qqClient";
import { parseKgLiteSearchResponse } from "../kgLiteClient";
import { prepareNativeDevice } from "./identity";

export async function hotSearchDirect(suffix = "fixed", guard = () => {}): Promise<KgHotSearchResponse> {
 prepareNativeDevice();
 return publicRequestCache.load("hotSearch","kg|native-v1|hot-search|"+suffix,[],
  (r:KgHotSearchResponse)=>r.data.list.some(group=>group.keywords.length>0),
  async()=>{const result=await nativeKgHotSearch();guard();return result;});
}

export async function searchSuggestDirect(keyword: string, suffix = "fixed", guard = () => {}): Promise<string[]> {
 prepareNativeDevice();
 return publicRequestCache.load("suggest","kg|native-v1|suggest|"+suffix,[keyword],(labels: string[])=>labels.length>0,async()=>{const labels=await nativeKgSuggest(keyword);guard();return labels;});
}

export async function searchDirect(source:"kg"|"wy"|"qq"|"kg-lite",keyword:string,page:number,limit:number,suffix="fixed",guard=()=>{}){
 prepareNativeDevice();
 if (source === "kg-lite") {
  return publicRequestCache.load("songSearch", `kg-lite|native-v1|${suffix}`, [keyword, page, limit],
   r => r.items.length > 0,
   async () => {
    const raw = await nativeSearchKlRaw(keyword, page, limit);
    guard();
    return parseKgLiteSearchResponse(raw, page, limit);
   }, undefined, true, false, r => r.total === 0 && r.items.length === 0);
 }
 if (source === "qq") {
  return publicRequestCache.load("songSearch", `qq|native-v1|${suffix}`, [keyword, page, limit],
   r => r.items.length > 0,
   async () => {
    const result = await nativeSearchQq(keyword, page, limit);
    guard();
    return result;
   }, undefined, true, false, r => r.total === 0 && r.items.length === 0);
 }
 const rows=(r:any)=>source==="kg"?r?.data?.lists:r?.result?.songs;
 const count=(r:any)=>source==="kg"?r?.data?.total:r?.result?.songCount;
 return publicRequestCache.load<any>("songSearch",source+"|native-v1|"+suffix,[keyword,page,limit],
  r=>Array.isArray(rows(r))&&rows(r).length>0,async()=>{const result=await nativeSearchRaw(source,keyword,page,limit);guard();return result;},
  r=>projectPublicGatewayPayload(r,source,"songSearch"),true,false,
  r=>count(r)===0&&Array.isArray(rows(r))&&rows(r).length===0);
}
export async function playlistSearchDirect(source:"kg"|"wy",keyword:string,page:number,limit:number,suffix:string,guard:()=>void){
 prepareNativeDevice();
 const list=(r:any)=>source==="kg"?r?.data?.lists:r?.result?.playlists;
 const count=(r:any)=>source==="kg"?r?.data?.total:r?.result?.playlistCount;
 return publicRequestCache.load<any>("playlistSearch",source+"|native-v4|"+suffix,[keyword,page,limit],
  r=>Array.isArray(list(r))&&list(r).length>0,
  async()=>{const r=await nativePlaylistSearch(source,keyword,page,limit);guard();return r;},
  r=>projectPublicGatewayPayload(r,source,"playlistSearch"),true,false,r=>count(r)===0&&Array.isArray(list(r))&&list(r).length===0);
}
export async function playlistCategoriesDirect(source:"kg"|"wy",suffix:string,guard:()=>void){
 prepareNativeDevice();
 return publicRequestCache.load<any>("categories",source+"|native-v4|"+suffix,[],
  r=>Array.isArray(source==="kg"?r?.data:r?.sub)&&(source==="kg"?r.data:r.sub).length>0,
  async()=>{const r=await nativePlaylistCategories(source);guard();return r;},
  r=>projectPublicGatewayPayload(r,source,"categories"));
}
export async function matchSearchDirect(source:"kg"|"wy"|"qq",keyword:string,page:number,limit:number):Promise<NativeSearchTrack[]>{
 if(source==="qq"){
  const res=await searchDirect("qq",keyword,page,limit);
  const items=Array.isArray(res?.items)?res.items:[];
  return items.map((s:any)=>({
   id:String(s.id??""),
   name:String(s.name??""),
   singer:String(s.singer??""),
   album:String(s.album??""),
   durationMs:Number(s.durationMs||s.duration||0),
   cover:String(s.cover??""),
  })).filter((s:any)=>s.id&&s.name);
 }
 return mapNativeSearchTracks(source,await searchDirect(source,keyword,page,limit));
}
export async function matchLyricsDirect(source:"kg"|"kg-lite"|"wy"|"qq",id:string,suffix="fixed",guard=()=>{}){
 prepareNativeDevice();
 const protocolSource = source === "kg-lite" ? "kg" : source;
 return publicRequestCache.load("lyrics",`${source}|native-v1|lyrics|${suffix}`,[id],r=>Boolean(r.krc||r.lrc),
  async()=>{const result=await (protocolSource==="qq"?nativeQqLyrics(id):nativeLyrics(source as "kg"|"kg-lite"|"wy",id));guard();return result;});
}
export async function matchCoverDirect(id:string,source:"wy"|"qq"="wy"){
 prepareNativeDevice();
 if(source==="qq"){
  return publicRequestCache.load<string>("metadata","qq|native-v1|cover",[id],r=>typeof r==="string"&&r.startsWith("https://"),
   async()=>{
    const track=await nativeQqDetail(id);
    const albumMid=String(track?.album?.pmid||track?.album?.mid||"").trim();
    return albumMid?`https://y.gtimg.cn/music/photo_new/T002R500x500M000${albumMid}.jpg`:"";
   });
 }
 return publicRequestCache.load<string>("metadata","wy|native-v1|cover",[id],r=>typeof r==="string"&&r.startsWith("https://"),
  async()=>String((await nativeWyDetail(id))?.al?.picUrl||"").replace(/^http:/,"https:"));
}
export async function downloadQualitiesDirect(
 source:"kg"|"kg-lite"|"wy"|"qq",
 id:string,
 albumId?:string,
 albumAudioId?:string,
 suffix="fixed",
 guard=()=>{},
){
 prepareNativeDevice();
 const cleanId=id.trim();
 return publicRequestCache.load(
  "metadata",
  `${source}|native-v2|quality-info|${suffix}`,
  [cleanId,albumId??"",albumAudioId??""],
  r=>Array.isArray(r.qualities)&&r.qualities.length>0,
  async()=>{
   let qualities:any[]=[];
   if(source==="kg")qualities=await nativeKgDownloadQualities(cleanId,albumId,albumAudioId,KG_PROFILE);
   else if(source==="kg-lite")qualities=await nativeKgDownloadQualities(cleanId,albumId,albumAudioId,KL_PROFILE);
   else if(source==="wy")qualities=await nativeWyDownloadQualities(cleanId);
   else qualities=await nativeQqDownloadQualities(cleanId);
   guard();
   return {source,songId:cleanId,qualities};
  },
 );
}
