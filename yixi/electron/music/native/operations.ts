import { publicRequestCache } from "../../requestCache/cacheManager";
import { projectPublicGatewayPayload } from "../../requestCache/publicGatewayPayload";
import { nativeSearchRaw,mapNativeSearchTracks,nativeLyrics,nativeWyDetail } from "./client";
import { prepareNativeDevice } from "./identity";

export async function searchDirect(source:"kg"|"wy",keyword:string,page:number,limit:number){
 prepareNativeDevice();
 const rows=(r:any)=>source==="kg"?r?.data?.lists:r?.result?.songs;
 const count=(r:any)=>source==="kg"?r?.data?.total:r?.result?.songCount;
 return publicRequestCache.load<any>("songSearch","native-v1|"+source,[keyword,page,limit],
  r=>Array.isArray(rows(r))&&rows(r).length>0,()=>nativeSearchRaw(source,keyword,page,limit),
  r=>projectPublicGatewayPayload(r,source,"songSearch"),true,false,
  r=>count(r)===0&&Array.isArray(rows(r))&&rows(r).length===0);
}
export async function matchSearchDirect(source:"kg"|"wy",keyword:string,page:number,limit:number){
 return mapNativeSearchTracks(source,await searchDirect(source,keyword,page,limit));
}
export async function matchLyricsDirect(source:"kg"|"wy",id:string){
 prepareNativeDevice();
 return publicRequestCache.load("lyrics","native-v1|"+source,[id],r=>Boolean(r.krc||r.lrc),()=>nativeLyrics(source,id));
}
export async function matchCoverDirect(id:string){
 prepareNativeDevice();
 return publicRequestCache.load<string>("metadata","native-v1|wy|cover",[id],r=>typeof r==="string"&&r.startsWith("https://"),
  async()=>String((await nativeWyDetail(id))?.al?.picUrl||"").replace(/^http:/,"https:"));
}
