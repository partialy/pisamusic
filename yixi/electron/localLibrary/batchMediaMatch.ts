import { createHash,randomUUID } from "node:crypto";
import { dialog } from "electron";
import { parseFile } from "music-metadata";
import { stat,readFile } from "node:fs/promises";
import path from "node:path";
import { getAppDatabase } from "../database";
import { captureAccountLibrary,isCurrentLibrary,type AccountLibraryContext } from "../account/accountLibraryContext";
import { matchSearchDirect,matchLyricsDirect,matchCoverDirect } from "../music/native/operations";
import { rankMediaMatches,autoMediaMatch,scoreMediaMatch } from "./matchPolicy";
import { mediaFingerprint,readMatchedMedia,saveMatchedMedia,matchedMediaStats,clearAutoMatchedMedia } from "./matchedMediaStore";
import { fetchMatchedCover,trustedMatchCover } from "./matchedCover";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import { getCachedBootstrapSync,getStartupServiceState } from "../system/systemClient";
import { releaseFeatures } from "../core/releaseFeatures";
import { resolveLocalTrack,createLocalTrackResolver } from "./localTrackAccess";
import { normalizeLyricPath } from "./localLyricMatchService";
import { lyricPreview } from "../../src/lyricMatch/lyricMatchPolicy";
import { recoverMediaTask,transitionMediaTask,summarizeMediaTask,pendingItem,canReplaceResource,retryDelay } from "./batchMediaTaskPolicy";
import type { TrackSnapshot } from "../database/types";
import type { MediaMatchTask,MediaMatchItem,MediaMatchAction,StartMediaMatchInput,MediaMatchCandidate,MediaMatchSource,MediaMatchCandidateRequest,MediaMatchHistory } from "../../src/types/localMediaMatch";

export const localMediaMatchEnabled=()=>releaseFeatures().batchLocalMediaMatch;
const assertEnabled=()=>{if(!localMediaMatchEnabled())throw new Error("批量词图匹配暂未开放");};
const keyFor=(ctx:AccountLibraryContext)=>"main:local-media-task:"+createHash("sha256").update(JSON.stringify(ctx.scope)).digest("hex");
let runner:{key:string;task:MediaMatchTask;ctx:AccountLibraryContext;active:Promise<void>}|null=null;
let reviewing=false,starting=false;
function checkpointPrefix(key:string,task:MediaMatchTask){return key+":item:"+task.id+":";}
function persist(key:string,task:MediaMatchTask){
 const db=getAppDatabase();task.updatedAt=Date.now();
 db.runLocalMediaTransaction(()=>{db.setSetting(key,task);
  for(const row of db.listMainSettings(checkpointPrefix(key,task)))db.deleteSetting(row.key);
 });
}
function persistItem(key:string,task:MediaMatchTask,item:MediaMatchItem){
 task.updatedAt=Date.now();
 getAppDatabase().setSetting(checkpointPrefix(key,task)+createHash("sha256").update(item.id).digest("hex"),item);
}
function load(key:string){
 if(runner?.key===key)return runner.task;
 const saved=getAppDatabase().getSetting<MediaMatchTask>(key)?.value;
 if(!saved)return null;
 const checkpoints=new Map(getAppDatabase().listMainSettings<MediaMatchItem>(checkpointPrefix(key,saved)).map(row=>[row.value?.id,row.value]));
 saved.items=saved.items.map(item=>checkpoints.get(item.id)||item);
 if(saved.state==="running"){const recovered=recoverMediaTask(saved);persist(key,recovered);return recovered;}
 return saved;
}
function current(ctx:AccountLibraryContext,task:MediaMatchTask){
 if(!isCurrentLibrary(ctx)||task.state!=="running")throw new Error("任务已暂停或账号已变化");
}
function allowed(source:MediaMatchSource,capability:"search"|"lyrics"){
 return canMusicSource(source,capability,getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode));
}
function resolveTrack(ctx:AccountLibraryContext,item:MediaMatchItem){
 if(!isCurrentLibrary(ctx))throw new Error("账号已变化");
 const track=resolveLocalTrack({source:"local",id:item.id} as TrackSnapshot,ctx.repo);
 if(!track.playable||!track.filePath||mediaFingerprint(track.filePath)!==item.fingerprint)throw new Error("本地音频已变化或不可用");
 return {track,filePath:track.filePath,key:"local:"+track.id,norm:normalizeLyricPath(track.filePath)};
}
async function hasSidecar(file:string){
 const p=path.parse(file);
 for(const ext of ["krc","yrc","lrc","txt"]){
  try{const candidate=path.join(p.dir,p.name+"."+ext),s=await stat(candidate);if(s.isFile()&&s.size>0&&s.size<=2*1024*1024&&(await readFile(candidate,"utf8")).trim())return true;}catch{}
 }
 return false;
}
let backoffUntil=0;
async function waitUntil(until:number,check:()=>void){while(Date.now()<until){check();await new Promise(r=>setTimeout(r,Math.min(250,until-Date.now())));}}
async function retry<T>(work:()=>Promise<T>,check:()=>void){
 for(let attempt=0;;attempt++){
  check();await waitUntil(backoffUntil,check);check();
  try{return await work();}
  catch(e){const delay=retryDelay(e,attempt);if(Number((e as {status?:number})?.status)===429)backoffUntil=Math.max(backoffUntil,Date.now()+delay);
   if(attempt>=2||!delay)throw e;await waitUntil(Date.now()+delay,check);
  }
 }
}
async function candidatesFor(item:MediaMatchItem,keyword:string,check:()=>void,manual=false){
 const result:MediaMatchCandidate[]=[];let success=false,lastError:unknown;
 for(const source of ["kg","wy","qq"] as const){
  if(!allowed(source,"search"))continue;
  try{
   const rows=await retry(()=>matchSearchDirect(source,keyword,1,20),check);check();
   const local={name:item.name,singer:item.singer,durationMs:item.durationMs,album:item.album};
   const ranked=manual?rows.map(row=>({...row,score:scoreMediaMatch(local,row)})):rankMediaMatches(local,rows);
   result.push(...ranked.map(row=>({...row,source,cover:trustedMatchCover(row.cover)})));
   success=true;
  }catch(e){check();lastError=e;}
 }
 if(!success&&lastError)throw lastError;
 return [...new Map(result.sort((a,b)=>b.score-a.score).map(row=>[row.source+":"+row.id,row])).values()].slice(0,manual?10:5);
}
async function candidateCover(candidate:MediaMatchCandidate,check:()=>void){
 const url=candidate.cover||((candidate.source==="wy"||candidate.source==="qq")?await retry(()=>matchCoverDirect(candidate.id,candidate.source as "wy"|"qq"),check):"");check();
 return url?retry(()=>fetchMatchedCover(url),check):"";
}
async function processItem(ctx:AccountLibraryContext,key:string,task:MediaMatchTask,item:MediaMatchItem){
 const check=()=>current(ctx,task);
 const target=resolveTrack(ctx,item),{filePath}=target,existing=readMatchedMedia(filePath);
 const metadata=await parseFile(filePath,{duration:false});check();
 const sidecar=await hasSidecar(filePath)||Boolean(metadata.common.lyrics?.length);check();
 const manual=()=>Boolean(getAppDatabase().localLyricMatches.find(target.key,target.norm));
 item.needLyrics=task.lyrics&&canReplaceResource(existing.lyricMethod,manual(),sidecar,Boolean(existing.lyrics),task.replaceAuto);
 item.needCover=task.cover&&canReplaceResource(existing.coverMethod,false,Boolean(metadata.common.picture?.some(p=>p.data.length)),Boolean(existing.cover),task.replaceAuto);
 if(!item.needLyrics&&!item.needCover){item.state="skipped";item.message="已有原始或手动词图";return;}
 const tags=Object.values(metadata.native).flat().filter(tag=>/(^|:)pm-info$/i.test(tag.id));
 const rawTags=[...new Set(tags.map(tag=>typeof tag.value==="string"?tag.value.trim():"").filter(Boolean))];
 const tagged=rawTags.length===1?/^(kg|wy|qq):([^\x00-\x1f\x7f]{1,512})$/i.exec(rawTags[0]):null;
 if(tagged){
   const source=tagged[1].toLowerCase() as MediaMatchSource,id=tagged[2];
   const direct:import("./matchedMediaStore").MatchedMedia={};
   if(item.needLyrics&&allowed(source,"lyrics"))try{const result=await retry(()=>matchLyricsDirect(source,id),check);if(lyricPreview(result))direct.lyrics=result;}catch{check();}
   if(item.needCover&&(source==="wy"||source==="qq"))try{direct.cover=await candidateCover({source,id,name:item.name,singer:item.singer,album:item.album||"",durationMs:item.durationMs,cover:"",score:100},check);}catch{check();}
   check();resolveTrack(ctx,item);
   if(direct.lyrics&&!manual()){direct.lyricMethod="AUTO";item.needLyrics=false;}else delete direct.lyrics;
   if(direct.cover&&readMatchedMedia(filePath).coverMethod!=="MANUAL"){direct.coverMethod="AUTO";item.needCover=false;}else delete direct.cover;
   if(direct.lyrics||direct.cover){
     if(!item.needLyrics&&!item.needCover)item.state="matched";
     getAppDatabase().runLocalMediaTransaction(()=>{saveMatchedMedia(filePath,item.fingerprint,direct);persistItem(key,task,item);});
     if(item.state==="matched")return;
   }
 }
 const ranked=await candidatesFor(item,item.name+" "+item.singer,check);check();item.candidates=ranked;
 // Compare candidates across sources, but collapse the same exact recording across KG/WY.
 const best=ranked[0];
 const same=best&&ranked.filter(row=>row.source===best.source);
 const candidate=same&&autoMediaMatch({name:item.name,singer:item.singer,durationMs:item.durationMs,album:item.album},same);
 if(!candidate){item.state="review";item.message=ranked.length?"匹配置信度不足，请人工确认":"未找到可靠候选，可重新搜索";return;}
 let lyrics=null,cover="",resourceError=false;
 if(item.needLyrics&&allowed(candidate.source,"lyrics")){
  try{const result=await retry(()=>matchLyricsDirect(candidate.source,candidate.id),check);if(lyricPreview(result))lyrics=result;}
  catch{check();resourceError=true;}
 }
 if(item.needCover){try{cover=await candidateCover(candidate,check);}catch{check();resourceError=true;}}
 check();resolveTrack(ctx,item);
 const latest=readMatchedMedia(filePath);
 const next:import("./matchedMediaStore").MatchedMedia={};
 // Check again immediately before commit so manual selection wins over a late auto result.
 if(lyrics&&!manual()&&latest.lyricMethod!=="MANUAL"){next.lyrics=lyrics;next.lyricMethod="AUTO";item.needLyrics=false;}
 else if(manual()||latest.lyricMethod==="MANUAL")item.needLyrics=false;
 if(cover&&latest.coverMethod!=="MANUAL"){next.cover=cover;next.coverMethod="AUTO";item.needCover=false;}
 else if(latest.coverMethod==="MANUAL")item.needCover=false;
 if(!item.needLyrics&&!item.needCover){item.state=next.lyrics||next.cover?"matched":"skipped";item.message=undefined;}
 else{item.state=resourceError?"failed":"review";item.message=resourceError?"部分或全部词图请求失败":"候选暂无所需资源";}
 if(next.lyrics||next.cover)getAppDatabase().runLocalMediaTransaction(()=>{saveMatchedMedia(filePath,item.fingerprint,next);persistItem(key,task,item);});
}
function begin(ctx:AccountLibraryContext,key:string,task:MediaMatchTask){
 if(runner||reviewing)throw new Error("已有词图操作正在执行");
 persist(key,task);
 const active=Promise.resolve().then(async()=>{
  const work=async()=>{
   while(task.state==="running"&&isCurrentLibrary(ctx)){
    const item=task.items.find(i=>i.state==="pending");if(!item)return;
    item.state="running";persistItem(key,task,item);
    try{await processItem(ctx,key,task,item);}
    catch{if(task.state==="running"&&isCurrentLibrary(ctx)){item.state="failed";item.message="词图匹配失败，请重试";}else if(item.state==="running")item.state="pending";}
    if(task.state==="cancelled" as MediaMatchTask["state"]){if(pendingItem(item))item.state="cancelled";}
    if(item.state==="running")item.state="pending";
    if((task.state as MediaMatchTask["state"])!=="cancelled")persistItem(key,task,item);
   }
  };
  const outcomes=await Promise.allSettled(Array.from({length:task.concurrency},()=>work()));
  if(outcomes.some(outcome=>outcome.status==="rejected")&&task.state==="running")task.state="paused";
  if(task.state==="running"){
   task.state=isCurrentLibrary(ctx)&&!task.items.some(pendingItem)?"completed":"paused";
  }
  for(const item of task.items){if(item.state==="running")item.state=task.state==="cancelled"?"cancelled":"pending";}
  persist(key,task);
 }).catch(()=>{if(task.state==="running")task.state="paused";for(const item of task.items)if(item.state==="running")item.state="pending";try{persist(key,task);}catch{}}).finally(()=>{if(runner?.active===active)runner=null;});
 runner={key,task,ctx,active};
}
export function getMediaMatchTask(){
 assertEnabled();const key=keyFor(captureAccountLibrary());return {task:load(key),draining:Boolean(runner&&runner.key===key&&runner.task.state!=="running"),busy:Boolean(runner&&runner.key!==key)||reviewing||starting,history:getAppDatabase().getSetting<MediaMatchHistory[]>(key+":history")?.value??[]};
}
export async function startMediaMatchTask(input:StartMediaMatchInput){
 assertEnabled();if(starting||runner||reviewing)throw new Error("已有词图操作正在执行");starting=true;
 try{
  if(!input||!Array.isArray(input.ids)||!input.ids.length||input.ids.length>20000||input.ids.some(id=>typeof id!=="string"||!id||id.length>32768)||!["all","search","selected"].includes(input.scope)||!Number.isInteger(input.concurrency)||input.concurrency<1||input.concurrency>3||typeof input.lyrics!=="boolean"||typeof input.cover!=="boolean"||(!input.lyrics&&!input.cover))throw new Error("任务参数无效（最多20000首，并发1–3）");
  const ctx=captureAccountLibrary(),key=keyFor(ctx),old=load(key);
  if(old?.state==="paused")throw new Error("请先继续或取消已暂停的任务");
  if(getStartupServiceState().localMode)throw new Error("请联网后匹配词图");
  const resolver=createLocalTrackResolver(ctx.repo),seen=new Set<string>(),items:MediaMatchItem[]=[];
  for(const id of [...new Set(input.ids)]){
   const track=resolver({source:"local",id} as TrackSnapshot);
   if(!track.playable||!track.filePath)continue;
   try{const fingerprint=mediaFingerprint(track.filePath);if(seen.has(fingerprint))continue;seen.add(fingerprint);items.push({id,name:String(track.name||path.basename(track.filePath)),singer:String(track.singer||""),album:String(track.album||""),durationMs:Number(track.durationMs||track.duration||0),fingerprint,state:"pending"});}catch{}
  }
  if(!items.length)throw new Error("没有可用本地歌曲");
  const consent=await dialog.showMessageBox({type:"question",title:"批量匹配词图",message:"匹配 "+items.length+" 首本地歌曲？",detail:"将向已启用的酷狗、网易云、QQ 接口发送歌名及歌手。只写本机匹配资源，不修改原音频与侧车文件。",buttons:["取消","开始匹配"],defaultId:0,cancelId:0});
  if(consent.response!==1)return getMediaMatchTask();
  if(!isCurrentLibrary(ctx))throw new Error("账号已变化");
  if(old){const history=getAppDatabase().getSetting<MediaMatchHistory[]>(key+":history")?.value??[];getAppDatabase().setSetting(key+":history",[summarizeMediaTask(old),...history].slice(0,20));}
  const now=Date.now(),task:MediaMatchTask={id:randomUUID(),state:"running",createdAt:now,updatedAt:now,scope:input.scope,concurrency:input.concurrency,lyrics:input.lyrics,cover:input.cover,replaceAuto:input.replaceAuto===true,items};
  begin(ctx,key,task);return getMediaMatchTask();
 }finally{starting=false;}
}
export function controlMediaMatchTask(taskId:string,action:MediaMatchAction){
 assertEnabled();const ctx=captureAccountLibrary(),key=keyFor(ctx),task=load(key);
 if(!task||task.id!==taskId)throw new Error("任务已变化");
 if(reviewing||starting)throw new Error("已有操作正在执行");
 if((action==="resume"||action==="retry")&&runner)throw new Error("正在结束上一轮请求，请稍后");
 const next=transitionMediaTask(task,action);
 if(runner?.task===task){Object.assign(task,next);persist(key,task);}
 else if(next.state==="running")begin(ctx,key,next);
 else persist(key,next);
 return getMediaMatchTask();
}
function reviewContext(taskId:string,itemId:string){
 assertEnabled();if(runner||reviewing||starting)throw new Error("请先暂停并等待当前请求结束");
 const ctx=captureAccountLibrary(),key=keyFor(ctx),task=load(key),item=task?.items.find(i=>i.id===itemId);
 if(!task||task.id!==taskId||!item||item.state!=="review")throw new Error("待确认歌曲已变化");
 const target=resolveTrack(ctx,item);
 const check=()=>{if(!isCurrentLibrary(ctx)||load(key)?.id!==taskId)throw new Error("任务或账号已变化");resolveTrack(ctx,item);};
 return {ctx,key,task,item,target,check};
}
export async function searchMediaMatchReview(taskId:string,itemId:string,keyword:string){
 if(typeof keyword!=="string"||!keyword.trim()||keyword.length>250)throw new Error("搜索词无效");
 const c=reviewContext(taskId,itemId);reviewing=true;
 try{const rows=await candidatesFor(c.item,keyword.trim(),c.check,true);c.check();c.item.candidates=rows;persist(c.key,c.task);return rows;}finally{reviewing=false;}
}
function reviewCandidate(input:MediaMatchCandidateRequest){
 const c=reviewContext(input.taskId,input.itemId),candidate=c.item.candidates?.find(row=>row.source===input.source&&row.id===input.candidateId);
 if(!candidate)throw new Error("候选已变化，请重新搜索");
 return {...c,candidate};
}
export async function previewMediaMatchCandidate(input:MediaMatchCandidateRequest){
 const c=reviewCandidate(input);reviewing=true;
 try{const lyrics=c.item.needLyrics&&allowed(c.candidate.source,"lyrics")?await retry(()=>matchLyricsDirect(c.candidate.source,c.candidate.id),c.check).catch(()=>null):null;
 const cover=c.item.needCover?await candidateCover(c.candidate,c.check).catch(()=>""):"";c.check();return {lyrics:lyrics&&lyricPreview(lyrics)?lyrics:null,cover};}
 finally{reviewing=false;}
}
export async function confirmMediaMatchCandidate(input:MediaMatchCandidateRequest&{lyrics:boolean;cover:boolean}){
 const c=reviewCandidate(input);reviewing=true;
 try{
  const wantLyric=input.lyrics===true&&c.item.needLyrics,wantCover=input.cover===true&&c.item.needCover;
  const lyrics=wantLyric&&allowed(c.candidate.source,"lyrics")?await retry(()=>matchLyricsDirect(c.candidate.source,c.candidate.id),c.check):null;
  const cover=wantCover?await candidateCover(c.candidate,c.check):"";c.check();
  const saved=readMatchedMedia(c.target.filePath);
  let updated=false;
  const meta=await parseFile(c.target.filePath,{duration:false});c.check();
  if(lyrics&&lyricPreview(lyrics)&&!getAppDatabase().localLyricMatches.find(c.target.key,c.target.norm)&&saved.lyricMethod!=="MANUAL"&&!meta.common.lyrics?.length&&!(await hasSidecar(c.target.filePath))){
   c.check();if(!getAppDatabase().localLyricMatches.find(c.target.key,c.target.norm)){
    getAppDatabase().localLyricMatches.save(c.target.key,c.target.norm,{id:c.item.id,sourceType:c.candidate.source,sourceSongId:c.candidate.id,sourceSongName:c.candidate.name,sourceArtist:c.candidate.singer,sourceDurationMs:c.candidate.durationMs,lyrics});updated=true;c.item.needLyrics=false;
   }
  }
  if(cover&&saved.coverMethod!=="MANUAL"){
   c.check();if(!meta.common.picture?.some(p=>p.data.length)){
    saveMatchedMedia(c.target.filePath,c.item.fingerprint,{cover,coverMethod:"MANUAL"});updated=true;c.item.needCover=false;
   }
  }
  if(!updated)throw new Error("资源不可用或已存在原始、手动词图");
  c.item.state=c.item.needLyrics||c.item.needCover?"review":"matched";c.item.message=c.item.state==="matched"?"人工确认":"已保存部分资源，可继续确认";persist(c.key,c.task);return getMediaMatchTask();
 }finally{reviewing=false;}
}
export function getMediaMatchStorage(){assertEnabled();return matchedMediaStats();}
export function clearMediaMatchStorage(){assertEnabled();return clearMediaMatchStorageForSettings();}
export function clearMediaMatchStorageForSettings(){if(runner||reviewing||starting||load(keyFor(captureAccountLibrary()))?.state==="paused")throw new Error("活动任务期间不可清理");return getAppDatabase().runLocalMediaTransaction(()=>clearAutoMatchedMedia());}
