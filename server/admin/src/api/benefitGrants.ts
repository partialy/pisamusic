import {fetchWithAuth,parseJson} from "./client";
import type {PaginatedListData} from "../types/config";
import type {GrantInput,GrantPreview,GrantBatch,GrantRecord,GrantFilter,GrantSummary,GrantType} from "../types/benefitGrants";
export class BenefitApiError extends Error{constructor(message:string,public status:number){super(message);}}
async function call<T>(path:string,params?:GrantFilter,body?:unknown):Promise<T>{
 const qs=new URLSearchParams();Object.entries(params??{}).forEach(([k,v])=>{if(v!==undefined&&v!=="")qs.set(k,String(v));});
 const res=await fetchWithAuth("/api/admin/users/benefits"+path+(qs.size?"?"+qs.toString():""),body===undefined?undefined:{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(body)});
 const data=await parseJson<T>(res);if(!res.ok||!data.success||data.data==null)throw new BenefitApiError(data.msg||"权益请求失败",res.status);return data.data;
}
export const fetchGrantTypes=()=>call<GrantType[]>("/types");
export const previewGrant=(body:GrantInput)=>call<GrantPreview>("/preview",undefined,body);
export const submitGrant=(body:GrantInput&{requestId:string;previewToken:string})=>call<GrantBatch>("/batches",undefined,body);
export const fetchGrantBatches=(f:GrantFilter)=>call<PaginatedListData<GrantBatch>>("/batches",f);
export const fetchGrantSummary=(f:GrantFilter)=>call<GrantSummary>("/summary",f);
export const fetchGrantBatch=(id:string)=>call<GrantBatch>("/batches/"+encodeURIComponent(id));
export const fetchGrantRecords=(id:string,f:GrantFilter)=>call<PaginatedListData<GrantRecord>>("/batches/"+encodeURIComponent(id)+"/records",f);
export const fetchGrantRecord=(id:string)=>call<GrantRecord>("/records/"+encodeURIComponent(id));
export const retryGrantBatch=(id:string)=>call<GrantBatch>("/batches/"+encodeURIComponent(id)+"/retry",undefined,{});
