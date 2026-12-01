import { getAppDb } from "../db/appDb";
import { listFaqs,mapFaq,readFaq,writeFaq,type FaqRow } from "../db/faqStore";
import type { DbTransaction } from "../db/core/types";
import { readFaqImageForDisplay,reconcileFaqImages } from "../db/files/faqImageStore";
import { faqImageUrl } from "./faqImageService";
import { FaqError,expectedVersion,faqId,faqObject,imageIds,normalizeFaq,sizeOf,type FaqContent } from "./faqContent";
import { parseFaqQuery } from "./faqQuery";
import { ok } from "../types/response";

function publicListItem(row:FaqRow){
  return {id:row.id,title:row.title,type:row.type,answerHtml:row.type==="text"?row.answer_html:"",sortOrder:Number(row.sort_order),updatedAt:Number(row.updated_at)};
}
function requireBudget(value:unknown,limit=1024*1024){if(sizeOf(ok(value))>limit)throw new FaqError("常见问题内容超过允许的响应大小",413);}
async function hydrate(content:FaqContent|null,owner:string,db:DbTransaction):Promise<FaqContent|null>{
  if(!content)return null;
  const urls=new Map<string,string>();
  for(const id of imageIds(content)){const row=await readFaqImageForDisplay(id,owner,db);urls.set(id,faqImageUrl(row.object_key));}
  return {schemaVersion:1,blocks:content.blocks.map(block=>block.type==="image"?{type:"image",fileId:block.fileId,alt:block.alt,url:urls.get(block.fileId)!}:block)};
}
async function publicDetail(row:FaqRow,tx:DbTransaction){
  const mapped=mapFaq(row);
  const result={id:mapped.id,title:mapped.title,type:mapped.type,answerHtml:mapped.answerHtml,content:await hydrate(mapped.content,mapped.id,tx),updatedAt:mapped.updatedAt};
  requireBudget(result,768*1024);return result;
}
export async function publicFaqList(raw:unknown){
  const query=parseFaqQuery(raw);
  const result=await getAppDb().transaction(async tx=>{
    const page=await listFaqs(query,tx);
    return {...page,list:page.list.map(publicListItem)};
  });
  requireBudget(result);return result;
}
export async function adminFaqList(raw:unknown){
  const q=parseFaqQuery(raw,true);
  return getAppDb().transaction(async tx=>{
    const page=await listFaqs(q,tx);
    return {...page,list:page.list.map(row=>({id:row.id,title:row.title,type:row.type,summary:row.plain_text.slice(0,200),visible:Number(row.visible)===1,sortOrder:Number(row.sort_order),createdAt:Number(row.created_at),updatedAt:Number(row.updated_at)}))};
  });
}
export async function getPublicFaq(raw:unknown){
  const q=faqObject(raw);if(Object.keys(q).length!==1||!Object.hasOwn(q,"id"))throw new FaqError("详情参数不合法");
  const id=faqId(q.id);
  return getAppDb().transaction(async tx=>{const row=await readFaq(id,tx);if(!row||Number(row.visible)!==1)throw new FaqError("常见问题不存在或已隐藏",404);return publicDetail(row,tx);});
}
export async function getAdminFaq(rawId:unknown){
  const id=faqId(rawId);
  return getAppDb().transaction(async tx=>{const row=await readFaq(id,tx);if(!row)throw new FaqError("常见问题不存在",404);const item=mapFaq(row);return {...item,content:await hydrate(item.content,id,tx)};});
}
function checkVersion(row:FaqRow|null,version:unknown):FaqRow{
  if(!row)throw new FaqError("常见问题不存在",404);
  if(Number(row.updated_at)!==expectedVersion(version))throw new FaqError("问题已被更新，请重新加载后操作",409);
  return row;
}
export async function saveFaq(raw:unknown,rawId?:unknown){
  const body=faqObject(raw),creating=rawId===undefined,id=faqId(creating?body.id:rawId);
  const input=normalizeFaq(id,body);
  return getAppDb().transaction(async tx=>{
    const current=await readFaq(id,tx,true);
    if(creating&&current)throw new FaqError("问题标识已存在",409);
    if(!creating)checkVersion(current,body.expectedUpdatedAt);
    await reconcileFaqImages(tx,id,current?imageIds(mapFaq(current).content):[],imageIds(input.content));
    const updatedAt=await writeFaq(tx,input,current);
    const saved=await readFaq(id,tx);
    if(!saved)throw new FaqError("保存常见问题失败",500);
    const detail=await publicDetail(saved,tx); // 保存时验证水合后的真实响应预算。
    return {...mapFaq(saved),content:detail.content,updatedAt};
  });
}
export async function setFaqVisible(rawId:unknown,raw:unknown){
  const id=faqId(rawId),body=faqObject(raw);
  if(typeof body.visible!=="boolean")throw new FaqError("显示状态不合法");
  return getAppDb().transaction(async tx=>{
    const row=checkVersion(await readFaq(id,tx,true),body.expectedUpdatedAt);
    const updatedAt=Math.max(Date.now(),Number(row.updated_at)+1);
    await tx.execute("UPDATE faq_items SET visible=?,updated_at=? WHERE id=?",[body.visible?1:0,updatedAt,id]);
    return {id,visible:body.visible,updatedAt};
  });
}
export async function removeFaq(rawId:unknown,raw:unknown){
  const id=faqId(rawId),body=faqObject(raw);
  return getAppDb().transaction(async tx=>{
    const row=checkVersion(await readFaq(id,tx,true),body.expectedUpdatedAt);
    await reconcileFaqImages(tx,id,imageIds(mapFaq(row).content),[]);
    await tx.execute("DELETE FROM faq_items WHERE id=?",[id]);return {id};
  });
}
