import {createHash} from "node:crypto";
import {isMusicServiceSource} from "../../src/musicQuality/musicSourceRuntime";
import type {LibraryBackupCounts,LibraryRestoreResult} from "../../src/settings/dataManagementTypes";
import type {AccountLibraryRepository} from "../database/accountLibraryRepository";
import {normalizeTrackSnapshot,normalizePlaylistSnapshot,isPlaylistSource} from "../database/normalizers";
import type {TrackSnapshot,PlaylistSnapshot} from "../database/types";
export const BACKUP_MAX_BYTES=32*1024*1024;
const MAX_ROWS=50000;
export type LibraryBackup={format:"yixi-library-backup";version:1;accountScope:string;createdAt:string;songs:TrackSnapshot[];favoritePlaylists:PlaylistSnapshot[];playlists:{playlist:PlaylistSnapshot;tracks:TrackSnapshot[]}[]};
export function backupScope(accountId:string){return accountId?createHash("sha256").update("yixi-library-v1:"+accountId).digest("hex"):"guest";}
function record(v:unknown):Record<string,unknown>{if(!v||typeof v!=="object"||Array.isArray(v))throw new Error("备份结构无效");return v as Record<string,unknown>;}
function array(v:unknown):unknown[]{if(!Array.isArray(v)||v.length>MAX_ROWS)throw new Error("备份列表无效或超出限制");return v;}
function identifier(v:unknown){if(typeof v!=="string"||!v.trim()||v.length>512||/[\u0000-\u001f]/.test(v))throw new Error("备份标识无效");return v.trim();}
function shortText(v:unknown,max=2048){return typeof v==="string"?v.slice(0,max):"";}
function safeCover(v:unknown){if(typeof v!=="string"||v.length>2048)return "";try{const u=new URL(v);if(!["http:","https:"].includes(u.protocol)||u.username||u.password)return "";u.search="";u.hash="";return u.href;}catch{return "";}}
function track(v:unknown):TrackSnapshot{
 const raw=record(v),id=identifier(raw.id),source=identifier(raw.source);
 if(source!=="local"&&source!=="cloud"&&source!=="kg"&&source!=="wy"&&!isMusicServiceSource(source))throw new Error("备份歌曲音源无效");
 if(/^pc:(kg|wy):/i.test(id))throw new Error("备份不能包含私人云盘歌曲");
 const normalized=normalizeTrackSnapshot({id,source,name:shortText(raw.name),singer:shortText(raw.singer),album:shortText(raw.album),cover:source==="local"?"":safeCover(raw.cover),duration:raw.duration,durationMs:raw.durationMs,favoritedAt:raw.favoritedAt,
  urlParam:source!=="local"&&typeof raw.urlParam==="string"&&raw.urlParam.length<=512&&!/[:/\\?#\s]/.test(raw.urlParam)?raw.urlParam:undefined,
  musicServiceExtra:raw.musicServiceExtra,artists:raw.artists,vip:raw.vip,playable:raw.playable,size:raw.size});
 // 本地文件路径、播放 URL、歌词正文、Cookie 等不得进入备份；恢复时从可信索引重新定位。
 return normalized;
}
function playlist(v:unknown,localOnly=false):PlaylistSnapshot{
 const raw=record(v),id=identifier(raw.id),source=identifier(raw.source);
 if(!isPlaylistSource(source)||(localOnly&&source!=="local"))throw new Error("备份歌单音源无效");
 return normalizePlaylistSnapshot({id,source,name:shortText(raw.name),desc:shortText(raw.desc,8192),cover:safeCover(raw.cover),tags:array(raw.tags??[]).slice(0,100).map(t=>{const x=record(t);return {name:shortText(x.name,256),id:shortText(x.id,256)}})});
}
export function backupCounts(v:LibraryBackup):LibraryBackupCounts{return {songs:v.songs.length,favoritePlaylists:v.favoritePlaylists.length,playlists:v.playlists.length,tracks:v.playlists.reduce((n,p)=>n+p.tracks.length,0)};}
export function parseLibraryBackup(value:unknown,accountId:string):LibraryBackup{
 const raw=record(value);
 if(raw.format!=="yixi-library-backup"||raw.version!==1)throw new Error("不支持的备份格式或版本");
 if(raw.accountScope!==backupScope(accountId))throw new Error("备份不属于当前账号或游客库");
 if(typeof raw.createdAt!=="string"||!Number.isFinite(Date.parse(raw.createdAt)))throw new Error("备份日期无效");
 const songs=array(raw.songs),favorites=array(raw.favoritePlaylists),playlists=array(raw.playlists);
 let count=songs.length+favorites.length+playlists.length;
 const seen=new Set<string>();
 const list=playlists.map(p=>{const item=record(p),meta=playlist(item.playlist,true),tracks=array(item.tracks);count+=tracks.length;if(count>MAX_ROWS)throw new Error("备份条目超出限制");
 if(seen.has(meta.id))throw new Error("备份存在重复自建歌单");seen.add(meta.id);return {playlist:meta,tracks:tracks.map(track)};});
 if(count>MAX_ROWS)throw new Error("备份条目超出限制");
 return {format:"yixi-library-backup",version:1,accountScope:backupScope(accountId),createdAt:raw.createdAt,songs:songs.map(track),favoritePlaylists:favorites.map(p=>playlist(p)),playlists:list};
}
export function snapshotLibrary(repo:AccountLibraryRepository,accountId:string):LibraryBackup{
 return parseLibraryBackup({format:"yixi-library-backup",version:1,accountScope:backupScope(accountId),createdAt:new Date().toISOString(),songs:repo.listFavoriteSongs().map(x=>x.payload),favoritePlaylists:repo.listFavoritePlaylists().map(x=>x.payload),playlists:repo.listUserPlaylists("local").map(x=>({playlist:x.payload,tracks:repo.listUserPlaylistTracks(x.playlistId).map(t=>t.payload)}))},accountId);
}
export function mergeLibraryBackup(repo:AccountLibraryRepository,backup:LibraryBackup,resolve:(track:TrackSnapshot)=>TrackSnapshot):LibraryRestoreResult{
 const result={songs:0,favoritePlaylists:0,playlists:0,tracks:0};
 for(const song of backup.songs)if(repo.ensureFavoriteSong(resolve(song)))result.songs++;
 for(const p of backup.favoritePlaylists)if(!repo.containsFavoritePlaylist(p.source,p.id)){repo.addFavoritePlaylist(p);result.favoritePlaylists++;}
 const existing=new Map(repo.listUserPlaylists("local").map(p=>[p.playlistId,p.payload]));
 for(const item of backup.playlists){
  const meta=existing.get(item.playlist.id);
  if(!meta){const created=repo.createUserPlaylist(item.playlist,item.tracks.map(resolve));result.playlists++;result.tracks+=created.added.length;repo.updateUserPlaylist(item.playlist.id,{cover:item.playlist.cover});}
  else{const added=repo.addUserPlaylistTracks(item.playlist.id,item.tracks.map(resolve));result.tracks+=added.added.length;if(added.added.length)repo.updateUserPlaylist(item.playlist.id,{cover:meta.cover,coverResource:meta.coverResource??null,coverPreset:meta.coverPreset??null});}
 }
 return result;
}
