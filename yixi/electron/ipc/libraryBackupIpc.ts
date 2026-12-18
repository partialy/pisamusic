import {BrowserWindow,dialog,ipcMain} from "electron";
import {open,writeFile} from "node:fs/promises";
import {randomUUID} from "node:crypto";
import {captureAccountLibrary,isCurrentLibrary,type AccountLibraryContext} from "../account/accountLibraryContext";
import {getAppDatabase} from "../database";
import {createLocalTrackResolver} from "../localLibrary/localTrackAccess";
import {clearSyncState,scheduleLibrarySync} from "../sync/syncService";
import {BACKUP_MAX_BYTES,backupCounts,mergeLibraryBackup,parseLibraryBackup,snapshotLibrary,type LibraryBackup} from "../settings/libraryBackup";
const previews=new Map<number,{id:string;context:AccountLibraryContext;expires:number;backup:LibraryBackup}>();
function assertCurrent(context:AccountLibraryContext){if(!isCurrentLibrary(context))throw new Error("账号已切换，请重新操作");}
function notify(){for(const win of BrowserWindow.getAllWindows()){if(!win.isDestroyed()){win.webContents.send("favorites:changed");win.webContents.send("mine-library:changed");}}}
function counts(context:AccountLibraryContext){const repo=context.repo,playlists=repo.listUserPlaylists("local");return {songs:repo.listFavoriteSongs().length,favoritePlaylists:repo.listFavoritePlaylists().length,playlists:playlists.length,tracks:playlists.reduce((n,p)=>n+repo.listUserPlaylistTracks(p.playlistId).length,0),identityRevision:context.revision};}
async function readBackup(filename:string){
 const handle=await open(filename,"r");
 try{const info=await handle.stat();if(!info.isFile()||info.size>BACKUP_MAX_BYTES)throw new Error("备份文件无效或超过32MiB");
 const buf=Buffer.alloc(info.size+1);let total=0;while(total<buf.length){const read=await handle.read(buf,total,buf.length-total,total);if(!read.bytesRead)break;total+=read.bytesRead;}
 if(total!==info.size)throw new Error("备份文件读取期间发生变化");try{return JSON.parse(buf.subarray(0,total).toString("utf8").replace(/^\uFEFF/,""));}catch{throw new Error("备份文件不是有效 JSON");}
 }finally{await handle.close();}
}
export function setupLibraryBackupIpc(){
 ipcMain.handle("library-backup:counts",()=>counts(captureAccountLibrary()));
 ipcMain.handle("library-backup:export",async()=>{
  const context=captureAccountLibrary(),backup=snapshotLibrary(context.repo,context.scope.accountId);
  const body=JSON.stringify(backup,null,2);if(Buffer.byteLength(body)>BACKUP_MAX_BYTES)throw new Error("备份超过32MiB限制");
  const selected=await dialog.showSaveDialog({title:"导出本地音乐库备份",defaultPath:"yixi-library-"+new Date().toISOString().slice(0,10)+".json",filters:[{name:"JSON 备份",extensions:["json"]}]});
  assertCurrent(context);if(selected.canceled||!selected.filePath)return null;
  await writeFile(selected.filePath,body,"utf8");return backupCounts(backup);
 });
 ipcMain.handle("library-backup:preview",async(event)=>{
  const context=captureAccountLibrary(),sender=event.sender;previews.delete(sender.id);
  const selected=await dialog.showOpenDialog({title:"选择本地音乐库备份",properties:["openFile"],filters:[{name:"JSON 备份",extensions:["json"]}]});
  assertCurrent(context);if(selected.canceled||!selected.filePaths[0])return null;
  const backup=parseLibraryBackup(await readBackup(selected.filePaths[0]),context.scope.accountId);
  assertCurrent(context);if(sender.isDestroyed())return null;
  const id=randomUUID();previews.set(sender.id,{id,context,expires:Date.now()+300000,backup});
  setTimeout(()=>{if(previews.get(sender.id)?.id===id)previews.delete(sender.id);},300000).unref();
  return {...backupCounts(backup),confirmationId:id,identityRevision:context.revision,createdAt:backup.createdAt};
 });
 ipcMain.handle("library-backup:restore",(event,id:unknown)=>{
  const preview=previews.get(event.sender.id);previews.delete(event.sender.id);
  if(!preview||preview.id!==id||preview.expires<Date.now())throw new Error("恢复确认已过期，请重新选择文件");
  assertCurrent(preview.context);const {repo}=preview.context;
  const resolve=createLocalTrackResolver(repo);
  const result=getAppDatabase().applySyncTransaction(()=>mergeLibraryBackup(repo,preview.backup,resolve));
  notify();scheduleLibrarySync();return result;
 });
 ipcMain.handle("library-backup:clear",async(_event,revision:unknown)=>{
  const context=captureAccountLibrary();if(revision!==context.revision)throw new Error("账号已切换，请重新操作");
  if(context.repo.listSyncOutbox(1).length)throw new Error("存在未同步数据，请先同步或导出备份");
  const c=counts(context);
  const confirmed=await dialog.showMessageBox({type:"warning",title:"再次确认清空本机音乐库",message:"确定清空当前范围的收藏与自建歌单？",detail:"将移除 "+c.songs+" 首收藏歌曲、"+c.favoritePlaylists+" 个收藏歌单、"+c.playlists+" 个自建歌单。本机独有数据可能无法恢复；不删除云端、下载文件或账号。已同步的数据之后可能重新拉取。",buttons:["取消","清空本机库"],defaultId:0,cancelId:0,noLink:true});
  if(confirmed.response!==1)return false;
  assertCurrent(context);if(context.repo.listSyncOutbox(1).length)throw new Error("存在未同步数据，请先同步");
  // 终止旧同步代际并重置拉取游标，避免产生云端删除墓碑。
  await clearSyncState();assertCurrent(context);
  if(context.repo.listSyncOutbox(1).length)throw new Error("存在未同步数据，请先同步");
  const latest=counts(context);if(JSON.stringify(latest)!==JSON.stringify(c))throw new Error("确认期间音乐库已变化，请重新操作");
  getAppDatabase().applySyncTransaction(()=>{const repo=context.repo;
   repo.sorts.remove("favorites");
   for(const s of repo.listFavoriteSongs())repo.removeFavoriteSong(s.source,s.trackId,{fromSync:true});
   for(const p of repo.listFavoritePlaylists())repo.removeFavoritePlaylist(p.source,p.playlistId,{fromSync:true});
   for(const p of repo.listUserPlaylists("local"))repo.removeUserPlaylist("local",p.playlistId,{fromSync:true});
  });notify();return true;
 });
}
