import {fetchWithAuth,parseJson,uploadStorageFile,type UploadTokenResponse} from "./client";
import type {FaqSummary,FaqDetail,FaqPage,FaqFilters,FaqBatchDraft,FaqBatchResult,QaFaqDetail,QaFaqDraft,QaStatus,QaQuestion,QaQuestionStatus,QaQuestionDetail,QaComment} from "../types/faq";
export class FaqApiError extends Error {constructor(message:string,readonly status:number){super(message);}}
async function request<T>(path:string,options?:RequestInit):Promise<T>{
  const response=await fetchWithAuth("/api/admin/faqs"+path,options);
  if(response.status===413)throw new FaqApiError("请求体超过服务器限制",413);
  if(response.status===401)throw new FaqApiError("登录已失效，请重新登录",401);
  const body=await parseJson<T>(response);
  if(!response.ok||!body.success||body.data==null)throw new FaqApiError(body.msg||"常见问题操作失败",response.status);
  return body.data;
}
const json=(method:string,body:unknown):RequestInit=>({method,body:JSON.stringify(body)});
export function listFaqs(filters:FaqFilters){const query=new URLSearchParams(Object.entries(filters).map(([k,v])=>[k,String(v)]));return request<FaqPage<FaqSummary>>("?"+query);}
export const getFaq=(id:string)=>request<FaqDetail>("/"+encodeURIComponent(id)+"?format=legacy");
export const getFaqV2 = (id: string) => request<QaFaqDetail>("/" + encodeURIComponent(id));
export const saveFaqV2 = (draft: QaFaqDraft) => request<QaFaqDetail>(
  draft.expectedUpdatedAt === undefined ? "" : "/" + encodeURIComponent(draft.id),
  json(draft.expectedUpdatedAt === undefined ? "POST" : "PUT", draft),
);
export const setFaqStatus = (id: string, status: QaStatus, expectedUpdatedAt: number) =>
  request<{id:string;status:QaStatus;updatedAt:number}>("/" + encodeURIComponent(id) + "/status", json("PATCH", { status, expectedUpdatedAt }));
export function listFaqQuestions(filters: { offset: number; limit: number; keyword: string; status: QaQuestionStatus | "all" }) {
  const query = new URLSearchParams(Object.entries(filters).map(([key, value]) => [key, String(value)]));
  return request<FaqPage<QaQuestion>>("/questions?" + query);
}
const questionPath = (id: string) => "/questions/" + encodeURIComponent(id);
export const getFaqQuestion = (id: string) => request<QaQuestionDetail>(questionPath(id));
export const replyFaqQuestion = (id: string, privateReply: string, expectedUpdatedAt: number) =>
  request<QaQuestionDetail>(questionPath(id) + "/reply", json("POST", { privateReply, expectedUpdatedAt }));
export const publishFaqQuestion = (id: string, publicFaq: QaFaqDraft, privateReply: string | undefined, expectedUpdatedAt: number) =>
  request<QaQuestionDetail>(questionPath(id) + "/publish", json("POST", { publicFaq, privateReply, expectedUpdatedAt }));
export const unpublishFaqQuestion = (id: string, expectedUpdatedAt: number, expectedFaqUpdatedAt: number) =>
  request<QaQuestionDetail>(questionPath(id) + "/unpublish", json("POST", { expectedUpdatedAt, expectedFaqUpdatedAt }));
export function listFaqComments(id: string, offset: number, limit: number, rootCommentId?: string) {
  const query = new URLSearchParams({ offset: String(offset), limit: String(limit) });
  if (rootCommentId) query.set("rootCommentId", rootCommentId);
  return request<FaqPage<QaComment>>("/" + encodeURIComponent(id) + "/comments?" + query);
}
export const moderateFaqComment = (id: string, status: "visible" | "hidden") =>
  request<QaComment>("/comments/" + encodeURIComponent(id) + "/status", json("PATCH", { status }));
export const batchCreateFaqs=(items:FaqBatchDraft[],verifyOnlyIds:string[]=[])=>request<FaqBatchResult>("/batch",{...json("POST",{items,verifyOnlyIds}),signal:AbortSignal.timeout(45000)});
export const setFaqVisible=(id:string,visible:boolean,expectedUpdatedAt:number)=>request<{id:string;visible:boolean;updatedAt:number}>("/"+encodeURIComponent(id)+"/visible",json("PATCH",{visible,expectedUpdatedAt}));
export const removeFaq=(id:string,expectedUpdatedAt:number)=>request<{id:string}>("/"+encodeURIComponent(id),json("DELETE",{expectedUpdatedAt}));
export const discardFaqImages=(faqId:string,fileIds:string[])=>request<{accepted:boolean}>("/images/discard",json("POST",{faqId,fileIds}));
export async function uploadFaqImage(faqId:string,file:File,onReserved:(id:string)=>void,onProgress?:(n:number)=>void){
  const token=await request<UploadTokenResponse&{fileId:string}>("/images/upload-token",json("POST",{faqId,fileName:file.name,mimeType:file.type,fileSize:file.size}));
  onReserved(token.fileId);
  const uploaded=await uploadStorageFile(file,token,onProgress);
  return request<{fileId:string;url:string}>("/images/complete",json("POST",{faqId,fileId:token.fileId,bucket:uploaded.bucket||token.bucket,key:uploaded.key||token.key,hash:uploaded.hash||""}));
}
