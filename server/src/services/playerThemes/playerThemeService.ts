import { randomUUID } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import type { DbTransaction } from "../../db/core/types";
import { addFileReference,createFileRecord,readFileRecordById } from "../../db/files/fileRecordStore";
import { insertStorageUpload } from "../../db/storageUploadStore";
import * as store from "../../db/playerThemeStore";
import { createStorageUpload,verifyStorageUpload } from "../storage/storageUploads";
import { storageProvider,storageTarget,storageReadUrl,putStorageBuffer,isPublicStorageObject } from "../storage/objectStorage";
import type { StorageObject,StorageStat } from "../storage/types";
import { MAX_THEME_ZIP_BYTES,safeThemeId,validateThemePackage } from "./themePackageValidation";

export class ThemeServiceError extends Error{constructor(message:string,readonly status=400){super(message);}}
function assert(ok:unknown,message:string,status=400):asserts ok{if(!ok)throw new ThemeServiceError(message,status);}
function id(raw:unknown):string{assert(safeThemeId(raw),"主题或分类 ID 非法");return raw;}
function int(raw:unknown,min=0,max=2147483647):number{assert(typeof raw==="number"&&Number.isSafeInteger(raw)&&raw>=min&&raw<=max,"数值非法");return raw;}
function input(raw:unknown):Record<string,unknown>{assert(raw&&typeof raw==="object"&&!Array.isArray(raw),"请求格式非法");return raw as Record<string,unknown>;}
async function validCategory(tx:DbTransaction,categoryId:string){if(categoryId!=="all")assert(await store.categoryRow(categoryId,tx,true),"分类不存在",404);}
export async function saveCategory(raw:unknown){
  const b=input(raw),categoryId=id(b.id);assert(categoryId!=="all","all 为系统保留分类");
  assert(typeof b.label==="string"&&b.label.trim().length>0&&b.label.length<=100,"分类名称非法");
  assert(typeof b.enabled==="boolean","启用状态非法");
  const label=b.label.trim(),enabled=b.enabled,sortOrder=int(b.sortOrder,0,1000000);
  return getAppDb().transaction(tx=>store.saveCategory(tx,{id:categoryId,label,enabled,sortOrder}));
}
export async function deleteCategory(raw:unknown){const categoryId=id(raw);assert(categoryId!=="all","系统分类不可删除");assert(await getAppDb().transaction(tx=>store.deleteCategory(tx,categoryId)),"分类不存在或仍被主题引用",409);return {deleted:true};}
export async function prepareThemeUpload(raw:unknown,owner:string){
  const b=input(raw),size=int(b.fileSize,1,MAX_THEME_ZIP_BYTES);
  assert(typeof b.fileName==="string"&&/\.zip$/i.test(b.fileName)&&b.fileName.length<=255,"请选择 ZIP 主题包");
  return createStorageUpload({owner,context:"player-theme-staging",object:{...storageTarget(storageProvider("small"),"private"),objectKey:"pisamusic/player-themes/staging/"+randomUUID()+".zip"},fileSize:size,mimeType:"application/zip",multipart:false});
}
async function readExact(object:StorageObject,expected:number):Promise<Buffer>{
  assert(expected>0&&expected<=MAX_THEME_ZIP_BYTES,"主题包大小超限");
  const url=await storageReadUrl(object,120,true);
  const response=await fetch(url,{redirect:"error",signal:AbortSignal.timeout(30000),headers:{"Accept-Encoding":"identity"}});
  assert(response.ok&&response.body,"无法读取上传的主题包",502);
  const result=Buffer.alloc(expected);let n=0;const reader=response.body.getReader();
  try{for(;;){const {done,value}=await reader.read();if(done)break;assert(n+value.length<=expected,"对象实际大小不一致");result.set(value,n);n+=value.length;}}
  finally{await reader.cancel().catch(()=>undefined);}
  assert(n===expected,"对象实际大小不一致");return result;
}
/** 服务端最终对象使用不可预测新 key，从未向浏览器签发写凭证；崩溃后由上传会话回收未引用对象。 */
async function persistObject(object:StorageObject,owner:string,mimeType:string,data:Buffer){
  const now=Date.now();
  await insertStorageUpload({id:randomUUID(),owner:"server:"+owner,context_key:"player-theme-final",provider:object.provider,bucket:object.bucket,object_key:object.objectKey,mime_type:mimeType,file_size:data.length,upload_id:null,part_size:0,state:"open",expires_at:now+86400000,ticket_expires_at:0,lease_until:0,hash:null,object_mime:null});
  const stat=await putStorageBuffer(object,mimeType,data);
  assert(stat.fileSize===data.length,"最终对象实际大小不一致",502);
  return {object,stat};
}
async function register(tx:DbTransaction,p:{object:StorageObject;stat:StorageStat},themeId:string,version:number,assetType:"package"|"thumbnail",mime:string){
  const file=await createFileRecord({id:randomUUID(),usageType:"player-theme",platform:"android",version:String(version),assetType:"theme-"+assetType,...p.object,hash:p.stat.hash,fileName:themeId+"-"+version+(assetType==="package"?".zip":"."+mime.split("/")[1]),mimeType:mime,fileSize:p.stat.fileSize},tx);
  await addFileReference(tx,file.id,{type:"player-theme",id:themeId+"@"+version});return file.id;
}
export async function completeThemeUpload(raw:unknown,owner:string){
  const b=input(raw);assert(typeof b.sessionId==="string"&&b.sessionId.length<=64,"上传会话非法");
  const {object,stat}=await verifyStorageUpload(b.sessionId,owner,"player-theme-staging");
  assert(!isPublicStorageObject(object),"主题包必须上传到私有桶");
  const bytes=await readExact(object,stat.fileSize),pkg=await validateThemePackage(bytes);
  const categoryId=id(b.categoryId??pkg.manifest.categoryId??"all");
  const existing=await store.versionRow(pkg.id,pkg.version);
  if(existing){assert(existing.sha256===pkg.sha256,"版本已存在且文件不同",409);return existing;}
  const latest=await store.latestVersion(pkg.id);assert(!latest||pkg.version>Number(latest.version),"新版本必须高于历史最高版本",409);
  if(categoryId!=="all")assert(await store.categoryRow(categoryId),"分类不存在",404);
  const prefix="pisamusic/player-themes/final/"+pkg.id+"/"+pkg.version+"/"+randomUUID();
  const packageObj=await persistObject({...storageTarget(object.provider,"private"),objectKey:prefix+".zip"},owner,"application/zip",bytes);
  const thumb=pkg.thumbnail?await persistObject({...storageTarget(storageProvider("small"),"public"),objectKey:prefix+"."+pkg.thumbnail.mimeType.split("/")[1]},owner,pkg.thumbnail.mimeType,pkg.thumbnail.data):null;
  return getAppDb().transaction(async tx=>{
    await validCategory(tx,categoryId);
    await store.themeRow(pkg.id,tx,true);
    const latest=await store.latestVersion(pkg.id,tx);
    if(latest&&pkg.version<=Number(latest.version)){const same=await store.versionRow(pkg.id,pkg.version,tx);assert(same&&same.sha256===pkg.sha256,"新版本必须高于历史最高版本",409);return same;}
    const packageId=await register(tx,packageObj,pkg.id,pkg.version,"package","application/zip");
    const thumbnailId=thumb&&pkg.thumbnail?await register(tx,thumb,pkg.id,pkg.version,"thumbnail",pkg.thumbnail.mimeType):"";
    return store.insertVersion(tx,pkg,categoryId,packageId,thumbnailId);
  });
}
export async function publishTheme(rawId:unknown,raw:unknown){
  const themeId=id(rawId),b=input(raw);assert(typeof b.enabled==="boolean","启用状态非法");
  const enabled=b.enabled;
  return getAppDb().transaction(async tx=>{
    const row=await store.themeRow(themeId,tx,true);assert(row,"主题不存在",404);
    const version=enabled?int(b.version,1):Number(row.published_version);
    if(enabled){assert(await store.versionRow(themeId,version,tx),"版本不存在",404);}
    return store.setPublished(tx,themeId,version,enabled);
  });
}
export async function updateTheme(rawId:unknown,raw:unknown){
  const themeId=id(rawId),b=input(raw),categoryId=id(b.categoryId),sortOrder=int(b.sortOrder,0,1000000);
  return getAppDb().transaction(async tx=>{await validCategory(tx,categoryId);assert(await store.themeRow(themeId,tx,true),"主题不存在",404);return store.editTheme(tx,themeId,categoryId,sortOrder);});
}
function compatibility(query:Record<string,unknown>){
  const engine=Number(query.engineVersion),app=Number(query.appVersionCode);
  if(query.catalogProtocol!=="2"||!Number.isSafeInteger(engine)||engine<1||!Number.isSafeInteger(app)||app<1)return null;
  return {engine,app,suffix:"?catalogProtocol=2&engineVersion="+engine+"&appVersionCode="+app};
}
export async function publicCatalog(query:Record<string,unknown>){
  const compat=compatibility(query);if(!compat)return {schemaVersion:1,categories:[],items:[]};
  const categories=(await store.categoryList(true)).map(r=>({id:r.id,label:r.label}));
  const rows=await store.publishedThemes(compat.engine,compat.app);
  const items=[];
  for(const row of rows){
    const manifest=JSON.parse(row.manifest_json) as Record<string,unknown>;
    const file=await readFileRecordById(row.package_file_id);if(!file||file.status!=="uploaded")continue;
    const thumb=row.thumbnail_file_id?await readFileRecordById(row.thumbnail_file_id):null;
    const thumbnailUrl=thumb?.status==="uploaded"&&isPublicStorageObject(thumb)?await storageReadUrl(thumb,60):null;
    items.push({id:row.theme_id,name:manifest.name,description:manifest.description??"",categoryId:row.category_id,badgeText:"在线",metaNote:manifest.metaNote??"",version:Number(row.version),minEngineVersion:Number(row.min_engine_version),minAppVersionCode:Number(row.min_app_version_code),packageUrl:"/api/client/player-themes/"+row.theme_id+"/versions/"+row.version+"/download"+compat.suffix,sha256:row.sha256,sizeBytes:Number(row.size_bytes),previewConfig:manifest.config,thumbnailUrl});
  }
  return {schemaVersion:1,categories,items};
}
export async function themeDownload(rawId:unknown,rawVersion:unknown,query:Record<string,unknown>){
  const compat=compatibility(query);assert(compat,"客户端版本不兼容",404);
  const row=await store.downloadableVersion(id(rawId),int(Number(rawVersion),1),compat.engine,compat.app);assert(row,"主题已下架或版本不可用",404);
  const file=await readFileRecordById(row.package_file_id);assert(file&&file.status==="uploaded"&&!isPublicStorageObject(file),"主题包不可用",404);
  const url=await storageReadUrl(file,60);assert(new URL(url).protocol==="https:","下载地址配置非法",502);return url;
}
