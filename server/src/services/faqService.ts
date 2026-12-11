import { getAppDb } from "../db/appDb";
import { changeFaqStatus, faqHasComments, legacyPublicFaq, listFaqs, mapFaq, readFaq, writeFaq, type FaqRow } from "../db/faqStore";
import type { DbClient, DbTransaction } from "../db/core/types";
import { readFaqImageForDisplay,reconcileFaqImages } from "../db/files/faqImageStore";
import { readStorageProvider } from "./storage/types";
import { faqImageUrl } from "./faqImageService";
import { FaqError,faqId,faqObject,imageIds,normalizeFaq,sizeOf,type FaqContent,type FaqInput } from "./faqContent";
import { parseFaqQuery } from "./faqQuery";
import { ok } from "../types/response";
import { checkFaqVersion, normalizeStatus } from "./qaContentService";

function publicListItem(row:FaqRow){
  return {id:row.id,title:row.title,type:row.type,answerHtml:row.type==="text"?row.answer_html:"",sortOrder:Number(row.sort_order),updatedAt:Number(row.updated_at)};
}
function requireBudget(value:unknown,limit=1024*1024){if(sizeOf(ok(value))>limit)throw new FaqError("常见问题内容超过允许的响应大小",413);}
async function hydrate(content:FaqContent|null,owner:string,db:DbTransaction):Promise<FaqContent|null>{
  if(!content)return null;
  const urls=new Map<string,string>();
  for(const id of imageIds(content)){const row=await readFaqImageForDisplay(id,owner,db);urls.set(id,faqImageUrl({provider:readStorageProvider(row.provider),bucket:row.bucket,objectKey:row.object_key}));}
  return {schemaVersion:1,blocks:content.blocks.map(block=>block.type==="image"?{type:"image",fileId:block.fileId,alt:block.alt,url:urls.get(block.fileId)!}:block)};
}
async function publicDetail(row:FaqRow,tx:DbTransaction){
  const mapped=mapFaq(row);
  const result={id:mapped.id,title:mapped.title,type:mapped.type,answerHtml:mapped.answerHtml,content:await hydrate(mapped.content,mapped.id,tx),updatedAt:mapped.updatedAt};
  requireBudget(result,768*1024);return result;
}
export async function publicFaqList(raw:unknown,db:DbClient=getAppDb()){
  const query=parseFaqQuery(raw);
  const result=await db.transaction(async tx=>{
    const page=await listFaqs(query,tx);
    return {...page,list:page.list.map(publicListItem)};
  });
  requireBudget(result);return result;
}
export async function adminFaqList(raw:unknown){
  const q=parseFaqQuery(raw,true);
  return getAppDb().transaction(async tx=>{
    const page=await listFaqs({...q, summaryOnly:true},tx);
    return {...page,list:page.list.map(row=>({
      id:row.id,title:row.title,type:row.type,summary:row.answer_summary,visible:Number(row.visible)===1,
      sortOrder:Number(row.sort_order),createdAt:Number(row.created_at),updatedAt:Number(row.updated_at),
      status:row.status, permission:row.permission, askerName:row.asker_name, isOfficial:row.asker_user_id===null,
      scope:row.scope, sourceQuestionId:row.source_question_id, askedAt:row.asked_at===null ? null : Number(row.asked_at),
      answeredAt:Number(row.answered_at),
    }))};
  });
}
export async function getPublicFaq(raw:unknown,db:DbClient=getAppDb()){
  const q=faqObject(raw);if(Object.keys(q).length!==1||!Object.hasOwn(q,"id"))throw new FaqError("详情参数不合法");
  const id=faqId(q.id);
  return db.transaction(async tx=>{const row=await readFaq(id,tx);if(!row||!legacyPublicFaq(row))throw new FaqError("常见问题不存在或已隐藏",404);return publicDetail(row,tx);});
}
export async function getAdminFaq(rawId:unknown){
  const id=faqId(rawId);
  return getAppDb().transaction(async tx=>{const row=await readFaq(id,tx);if(!row)throw new FaqError("常见问题不存在",404);const item=mapFaq(row);return {...item,content:await hydrate(item.content,id,tx)};});
}
async function persistFaq(tx:DbTransaction,input:FaqInput,current:FaqRow|null){
  const id=input.id;
  await reconcileFaqImages(tx,id,current?imageIds(mapFaq(current).content):[],imageIds(input.content));
  const updatedAt=await writeFaq(tx,input,current);
  const saved=await readFaq(id,tx);
  if(!saved)throw new FaqError("保存常见问题失败",500);
  const detail=await publicDetail(saved,tx);
  return {...mapFaq(saved),content:detail.content,updatedAt};
}

export async function saveFaq(raw:unknown,rawId?:unknown){
  const body=faqObject(raw),creating=rawId===undefined,id=faqId(creating?body.id:rawId);
  const input=normalizeFaq(id,body);
  return getAppDb().transaction(async tx=>{
    const current=await readFaq(id,tx,true);
    if(creating&&current)throw new FaqError("问题标识已存在",409);
    if (!creating) {
      checkFaqVersion(current,body.expectedUpdatedAt);
      if (current?.source_question_id) throw new FaqError("请使用新版编辑器修改用户问答", 409);
    }
    return persistFaq(tx,input,current);
  });
}
export function setFaqStatus(rawId: unknown, raw: unknown, db: DbClient = getAppDb()) {
  const id = faqId(rawId), body = faqObject(raw);
  const status = normalizeStatus(body.status);
  return db.transaction(async tx => {
    const row = checkFaqVersion(await readFaq(id, tx, true), body.expectedUpdatedAt);
    const updatedAt = await changeFaqStatus(tx, row, status);
    return { id, visible: status === "published", status, updatedAt };
  });
}

export function setFaqVisible(rawId: unknown, raw: unknown) {
  const body = faqObject(raw);
  if (typeof body.visible !== "boolean") throw new FaqError("显示状态不合法");
  return setFaqStatus(rawId, { ...body, status: body.visible ? "published" : "hidden" });
}
export async function removeFaq(rawId:unknown,raw:unknown,db:DbClient=getAppDb()){
  const id=faqId(rawId),body=faqObject(raw);
  return db.transaction(async tx=>{
    const row=checkFaqVersion(await readFaq(id,tx,true),body.expectedUpdatedAt);
    if (row.source_question_id || await faqHasComments(tx,id)) throw new FaqError("该问题关联用户提问或评论，请改用撤下",409);
    await reconcileFaqImages(tx,id,imageIds(mapFaq(row).content),[]);
    await tx.execute("DELETE FROM faq_items WHERE id=?",[id]);return {id};
  });
}

export const FAQ_BATCH_MAX_ITEMS=5;
export const FAQ_BATCH_MAX_BYTES=512*1024;
type BatchSuccess={id:string;index:number;status:"created"|"already_saved";updatedAt:number};
type BatchFailure={id:string;index:number;status:"failed";code:number;message:string};
type BatchResult=BatchSuccess|BatchFailure;

function existingBatchFaq(row:FaqRow,input:FaqInput,index:number):BatchSuccess {
  if(row.type!=="text"||row.title!==input.title||row.answer_html!==input.answerHtml||
    Boolean(Number(row.visible))!==input.visible||Number(row.sort_order)!==input.sortOrder||row.blocks_json!==""){
    throw new FaqError("问题标识已存在，内容不一致，请核对已保存记录",409);
  }
  return {id:input.id,index,status:"already_saved",updatedAt:Number(row.updated_at)};
}

async function createBatchFaq(input:FaqInput,index:number,db:DbClient,verifyOnly:boolean):Promise<BatchSuccess>{
  try{
    return await db.transaction(async tx=>{
      const current=await readFaq(input.id,tx,true);
      if(current)return existingBatchFaq(current,input,index);
      if(verifyOnly)throw new FaqError("未查到此前保存的记录，请确认需要新建后再次保存",404);
      const saved=await persistFaq(tx,input,null);
      return {id:input.id,index,status:"created",updatedAt:saved.updatedAt};
    });
  }catch(error){
    if(error instanceof FaqError)throw error;
    // MySQL 同 UUID 并发插入、死锁或提交结果不确定时，回读已提交记录。
    const current=await readFaq(input.id,db);
    if(current)return existingBatchFaq(current,input,index);
    throw error;
  }
}

export async function createFaqBatch(raw:unknown,db:DbClient=getAppDb()){
  const body=faqObject(raw);
  if(!Array.isArray(body.items)||body.items.length<1||body.items.length>FAQ_BATCH_MAX_ITEMS)
    throw new FaqError("每批须包含1至5条问题");
  if(sizeOf(body)>FAQ_BATCH_MAX_BYTES)throw new FaqError("批量请求超过512 KiB",413);
  const items=body.items.map(faqObject);
  const ids=items.map(item=>faqId(item.id));
  if(new Set(ids).size!==ids.length)throw new FaqError("批量问题标识重复");
  const verifyOnlyIds=body.verifyOnlyIds??[];
  if(!Array.isArray(verifyOnlyIds)||verifyOnlyIds.length>ids.length||verifyOnlyIds.some(id=>typeof id!=="string"||!ids.includes(id))||new Set(verifyOnlyIds).size!==verifyOnlyIds.length)throw new FaqError("待确认问题标识不合法");
  const verifyOnly=new Set(verifyOnlyIds);
  const results:BatchResult[]=[];
  for(let index=0;index<items.length;index++){
    const item=items[index],id=ids[index];
    try{
      if(item.type!=="text"||item.content!==null||Object.hasOwn(item,"expectedUpdatedAt"))
        throw new FaqError("批量添加仅支持新建文字问题");
      const input=normalizeFaq(id,item);
      results.push(await createBatchFaq(input,index,db,verifyOnly.has(id)));
    }catch(error){
      if(error instanceof FaqError){
        results.push({id,index,status:"failed",code:error.status,message:error.message});
      }else{
        console.error("[faq-batch] 创建问题失败",id,error);
        results.push({id,index,status:"failed",code:500,message:"保存结果待确认，请使用原问题标识重试"});
      }
    }
  }
  const succeeded=results.filter(item=>item.status!=="failed").length;
  return {total:results.length,succeeded,failed:results.length-succeeded,results};
}
