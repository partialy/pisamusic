import { randomUUID } from "node:crypto";
import path from "node:path";
import { deleteStorageObject, publicStorageUrl } from "./storage/objectStorage";
import { preparePublicImageUpload, readPublicImageInfo, verifyPublicImageUpload } from "./storage/publicImages";
import { readStorageProvider, type StorageObject } from "./storage/types";
import { FaqError, faqId, faqObject, safeHttps } from "./faqCommon";
import { reserveFaqImage,readFaqUpload,confirmFaqImage,discardFaqImages,requestFaqImageDeletion,faqImageCandidates,claimFaqImageDeletion,finishFaqImageDeletion } from "../db/files/faqImageStore";
import { readFileRecordById } from "../db/files/fileRecordStore";
import { readOperationState,trackBusinessRequest } from "../operations/maintenance";
const MIME:Record<string,string>={".jpg":"image/jpeg",".jpeg":"image/jpeg",".png":"image/png",".webp":"image/webp"};
export function faqImageUrl(object:StorageObject){const url=publicStorageUrl(object);if(!safeHttps(url))throw new FaqError("请配置有效的 HTTPS 公共图片域名",409);return url;}
export async function prepareFaqImage(raw:unknown,uploader="admin:system"){
  const b=faqObject(raw),owner=faqId(b.faqId),fileName=typeof b.fileName==="string"?b.fileName.trim():"",mimeType=String(b.mimeType??"").toLowerCase(),fileSize=Number(b.fileSize);
  if(!fileName||fileName.length>255||/[\x00-\x1f]/.test(fileName)||MIME[path.extname(fileName).toLowerCase()]!==mimeType||typeof b.fileSize!=="number"||!Number.isSafeInteger(fileSize)||fileSize<1||fileSize>10*1024*1024)throw new FaqError("图片仅支持 JPG、PNG、WebP，且不超过10MB");
  const id = randomUUID();
  const key = "pisamusic/faqs/" + owner + "/" + randomUUID() + path.extname(fileName).toLowerCase();
  const token = await preparePublicImageUpload(uploader, "faq:" + owner, key, fileSize, mimeType);
  await reserveFaqImage({id,faqId:owner,provider:token.provider,bucket:token.bucket,key:token.key,expiresAt:token.expiresAt,fileName,mimeType,fileSize});
  return {...token,fileId:id};
}
export async function completeFaqImage(raw:unknown,uploader="admin:system"){
  const b=faqObject(raw),owner=faqId(b.faqId),id=faqId(b.fileId),{row,ready}=await readFaqUpload(id,owner);
  if(b.bucket!==row.bucket||b.key!==row.object_key)throw new FaqError("图片上传结果与预占记录不一致");
  const object = { provider:readStorageProvider(row.provider),bucket:row.bucket,objectKey:row.object_key };
  if(!ready){
    const { stat } = await verifyPublicImageUpload({ owner:uploader,context:"faq:"+owner,bucket:row.bucket,key:row.object_key,fileSize:Number(row.file_size) });
    if(stat.fileSize!==Number(row.file_size)||stat.mimeType!==row.mime_type||(object.provider==="qiniu"&&Boolean(b.hash)&&stat.hash!==b.hash))throw new FaqError("图片实际大小、类型或摘要不一致");
    const info = await readPublicImageInfo(object, stat.fileSize);
    const format=String(info.format??"").toLowerCase(),detected=format==="jpg"||format==="jpeg"?"image/jpeg":"image/"+format;
    if(detected!==row.mime_type||!["jpg","jpeg","png","webp"].includes(format)||!Number.isSafeInteger(info.width)||!Number.isSafeInteger(info.height)||Number(info.width)<1||Number(info.height)<1||Number(info.width)>8192||Number(info.height)>8192||Number(info.width)*Number(info.height)>32000000)throw new FaqError("图片真实格式或尺寸不合法");
    await confirmFaqImage(id,owner,stat.hash);
  }
  return {fileId:id,url:faqImageUrl(object)};
}
export async function discardFaqImageDraft(raw:unknown){
  const b=faqObject(raw),owner=faqId(b.faqId);
  if(!Array.isArray(b.fileIds)||b.fileIds.length>100)throw new FaqError("图片列表不合法");
  await discardFaqImages(owner,b.fileIds.map(faqId));
  return {accepted:true};
}
async function removeClaimed(id:string){
  const claim=await claimFaqImageDeletion(id);if(!claim)return;
  try{await deleteStorageObject(claim);await finishFaqImageDeletion(id,claim.leaseId);}
  catch(e){await finishFaqImageDeletion(id,claim.leaseId,e instanceof Error?e.message:"七牛删除失败");throw e;}
}
export async function deleteFaqImageFile(id:string){
  await requestFaqImageDeletion(faqId(id));await removeClaimed(id);
  const file=await readFileRecordById(id);if(!file)throw new FaqError("图片记录不存在",404);
  return file;
}
let timer:ReturnType<typeof setInterval>|undefined;
let active:Promise<void>|undefined;
async function cleanupBatch(){
  if(readOperationState().maintenance)return;
  const release=trackBusinessRequest();
  try{for(const id of await faqImageCandidates()){if(readOperationState().maintenance)break;try{await removeClaimed(id);}catch(e){console.error("[faq-image] 回收失败",id,e);}}}
  finally{release();}
}
function tick(){if(timer&&!active&&!readOperationState().maintenance)active=cleanupBatch().catch(e=>console.error("[faq-image] 清理失败",e)).finally(()=>{active=undefined;});}
export function startFaqImageCleanup(){if(timer)return;timer=setInterval(tick,30*60_000);timer.unref();setImmediate(tick);}
export async function stopFaqImageCleanup(){if(timer)clearInterval(timer);timer=undefined;await active;}
