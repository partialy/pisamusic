import {ipcMain,session} from "electron";
import {statSync} from "node:fs";
import {getDatabasePath} from "../core/appPaths";
import {getMediaCacheStatus,clearMediaCache} from "../mediaCache";
import {getImageCacheSnapshot,clearImageCache} from "../imageCache";
import {publicRequestCache} from "../requestCache/cacheManager";
import {embeddedCoverCacheBytes,clearEmbeddedCoverCache} from "../localLibrary/localLibraryService";
import {matchedMediaStats} from "../localLibrary/matchedMediaStore";
import {clearMediaMatchStorageForSettings} from "../localLibrary/batchMediaMatch";
import {clearClientLogs} from "../clientLogs/service";
import {captureAccountLibrary,isCurrentLibrary} from "../account/accountLibraryContext";
import {partitionBytes,validBytes} from "../../src/settings/storageMath";
import type {StorageSnapshot} from "../../src/settings/dataManagementTypes";
function databaseBytes(name:string){const file=getDatabasePath(name);return ["","-wal","-shm"].reduce((sum,suffix)=>{try{return sum+statSync(file+suffix).size;}catch{return sum;}},0);}
async function stats():Promise<StorageSnapshot>{
 const context=captureAccountLibrary();
 const [media,http,imageCache]=await Promise.all([getMediaCacheStatus(),session.defaultSession.getCacheSize(),getImageCacheSnapshot()]);
 if(!isCurrentLibrary(context))throw new Error("账号已切换");
 const request=partitionBytes(publicRequestCache.status().bytes,publicRequestCache.operationBytes("lyrics"));
 const local=partitionBytes(databaseBytes("pisamusic.db"),matchedMediaStats().autoBytes);
 return {identityRevision:context.revision,items:[
  {id:"media",bytes:validBytes(media.usedBytes)+databaseBytes("media-cache-index.db"),clearable:true,estimated:true,description:"受管播放分片及索引；保留下载文件。"},
  {id:"request",bytes:request.rest,clearable:true,estimated:true,description:"公开搜索、歌单等缓存及数据库开销；不含已分配给网络歌词的部分。"},
  {id:"image",bytes:validBytes(imageCache.usedBytes)+validBytes(http)+embeddedCoverCacheBytes(),clearable:true,estimated:true,description:"通用图片与封面磁盘缓存（上限 512 MB）、内嵌封面及浏览器缓存；不清理背景图片、用户封面或登录凭据。"},
  {id:"lyric",bytes:request.part+local.part,clearable:true,estimated:true,description:"网络歌词及自动匹配词图的逻辑体积；保留手动匹配、音频标签及侧车文件。"},
  {id:"logs",bytes:databaseBytes("client-diagnostics.db"),clearable:true,estimated:false,description:"包含整个设备的诊断库及日志队列，清理会删除所有账号的本地诊断记录。"},
  {id:"database",bytes:local.rest+databaseBytes("playback_source_metadata.db"),clearable:false,estimated:true,description:"其他本地数据库文件及开销；含账号与收藏，不可直接清理，请使用数据管理。"}
 ]};
}
let clearing=false;
async function clearImageStorage(){
 await clearImageCache();
 await session.defaultSession.clearCache();
 clearEmbeddedCoverCache();
}
export function setupStorageIpc(){
 ipcMain.handle("settings-storage:stats",()=>stats());
 ipcMain.handle("settings-storage:clear",async(_event,category:unknown,revision:unknown)=>{
  const context=captureAccountLibrary();if(revision!==context.revision)throw new Error("账号已切换，请重新操作");
  if(clearing)throw new Error("正在清理，请稍后重试");clearing=true;
  try{
   switch(category){
    case "media":await clearMediaCache();break;
    case "request":publicRequestCache.clearNonLyric();break;
    case "image":await clearImageStorage();break;
    case "lyric":clearMediaMatchStorageForSettings();publicRequestCache.clear("lyrics");break;
    case "logs":clearClientLogs();break;
    default:throw new Error("此存储分类不可清理");
   }
   if(!isCurrentLibrary(context))throw new Error("账号已切换，请重新刷新");
   return await stats();
  }finally{clearing=false;}
 });
 ipcMain.handle("settings-storage:clear-all-caches",async(_event,revision:unknown)=>{
  const context=captureAccountLibrary();if(revision!==context.revision)throw new Error("账号已切换，请重新操作");
  if(clearing)throw new Error("正在清理，请稍后重试");clearing=true;
  try{
   await clearMediaCache();
   publicRequestCache.clearNonLyric();
   await clearImageStorage();
   clearMediaMatchStorageForSettings();
   publicRequestCache.clear("lyrics");
   if(!isCurrentLibrary(context))throw new Error("账号已切换，请重新刷新");
   return await stats();
  }finally{clearing=false;}
 });
}
