import {dialog} from "electron";
import {parseFile} from "music-metadata";
import {getAppDatabase} from "../database";
import {captureAccountLibrary,isCurrentLibrary} from "../account/accountLibraryContext";
import {matchSearchDirect,matchLyricsDirect,matchCoverDirect} from "../music/native/operations";
import {fetchLyrics} from "../music/musicService";
import {selectExactMediaMatch} from "./matchPolicy";
import {mediaFingerprint,readMatchedMedia,saveMatchedMedia} from "./matchedMediaStore";
import {firstHttpUrl} from "../personalCloud/adapter";
import {canMusicSource} from "../../src/musicQuality/musicSourceRuntime";
import {getCachedBootstrapSync,getStartupServiceState} from "../system/systemClient";
import { releaseFeatures } from "../core/releaseFeatures";
export const localMediaMatchEnabled=()=>releaseFeatures().batchLocalMediaMatch;
let busy=false;
export async function batchMatchLocalMedia(ids:unknown){
 if(!localMediaMatchEnabled())throw new Error("批量词图匹配暂未开放");
 if(busy)throw new Error("已有匹配任务");
 if(!Array.isArray(ids)||ids.some(id=>typeof id!=="string")||ids.length>100)throw new Error("单次最多匹配100首本地歌曲");
 const lookup=new Map(getAppDatabase().listLocalSongs().map(s=>[s.id,s]));
 const songs=[...new Set(ids as string[])].flatMap(id=>lookup.has(id)?[lookup.get(id)!]:[]);
 if(!songs.length)return {matched:0,skipped:0,failed:0,cancelled:false};
 busy=true;const ctx=captureAccountLibrary();
 try{
 const confirm=await dialog.showMessageBox({type:"question",title:"批量匹配词图",message:"匹配 "+songs.length+" 首本地歌曲？",detail:"将向已启用的 酷狗音乐和网易云接口发送歌曲名称及歌手用于搜索；仅匹配高置信度结果，不修改原音频、不覆盖已有词图。",buttons:["取消","开始匹配"],defaultId:0,cancelId:0});
 if(confirm.response!==1)return {matched:0,skipped:0,failed:0,cancelled:true};
 let matched=0,skipped=0,failed=0;
 for(const song of songs){
 if(!isCurrentLibrary(ctx))throw new Error("账号已变化，匹配已停止");
 try{
 const fingerprint=mediaFingerprint(song.filePath),saved=readMatchedMedia(song.filePath);
 const metadata=await parseFile(song.filePath,{duration:false});
 const existing=await fetchLyrics({source:"local",id:song.id});
 const needLyrics=!existing.lrc?.trim()&&!existing.krc?.trim(),needCover=!saved.cover&&!metadata.common.picture?.some(p=>p.data.length);
 if(!needLyrics&&!needCover){skipped++;continue;}
 const local={name:song.title,singer:song.artist,album:song.album,durationMs:song.duration*1000};
 let next={...saved};
 for(const source of ["kg","wy"] as const){
 if(!canMusicSource(source,"search",getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode)))continue;
 if(!isCurrentLibrary(ctx))throw new Error("账号已变化");
 const candidates=await matchSearchDirect(source,local.name+" "+local.singer,1,10).catch(()=>[]);
 const candidate=selectExactMediaMatch(local,candidates);
 if(!candidate)continue;
 if(needLyrics&&!next.lyrics){const lyrics=await matchLyricsDirect(source,candidate.id).catch(()=>null);if(lyrics&&(lyrics.krc?.trim()||lyrics.lrc?.trim())&&JSON.stringify(lyrics).length<=256*1024)next.lyrics=lyrics;}
 if(needCover&&!next.cover){const cover=firstHttpUrl(candidate.cover.replace(/^http:/,"https:")||(source==="wy"?await matchCoverDirect(candidate.id).catch(()=>""):""));if(cover.startsWith("https://"))next.cover=cover;}
 if((!needLyrics||next.lyrics)&&(!needCover||next.cover))break;
 }
 if(!isCurrentLibrary(ctx))throw new Error("账号已变化");
 if(next.cover!==saved.cover||next.lyrics!==saved.lyrics){saveMatchedMedia(song.filePath,fingerprint,next);matched++;}else skipped++;
 }catch{if(!isCurrentLibrary(ctx))throw new Error("账号已变化，匹配已停止");failed++;}
 }
 return {matched,skipped,failed,cancelled:false};
 }finally{busy=false;}
}
