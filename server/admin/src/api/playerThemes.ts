import { fetchWithAuth, parseJson, uploadStorageFile, type UploadTokenResponse } from "./client";
import type { PaginatedListData } from "../types/config";

export type ThemeCategory={id:string;label:string;sort_order:number;enabled:number};
export type ThemeVersion={theme_id:string;version:number;manifest_json:string;sha256:string;size_bytes:number;package_file_id:string;thumbnail_file_id:string;min_engine_version:number;min_app_version_code:number;created_at:number};
export type ThemeRow={id:string;category_id:string;sort_order:number;published_version:number;enabled:number;latest:ThemeVersion|null;published:ThemeVersion|null;updated_at:number};
const prefix="/api/admin/player-themes";
async function request<T>(path:string,method="GET",body?:unknown):Promise<T>{
  const response=await fetchWithAuth(prefix+path,{method,...(body===undefined?{}:{body:JSON.stringify(body)})});
  const json=await parseJson<T>(response);
  if(!response.ok||!json.success||json.data===null||json.data===undefined)throw new Error(json.msg||"播放器主题操作失败");
  return json.data;
}
export const listThemes=(offset=0,limit=20,keyword="")=>request<PaginatedListData<ThemeRow>>("?"+new URLSearchParams({offset:String(offset),limit:String(limit),keyword}));
export const listThemeCategories=()=>request<ThemeCategory[]>("/categories");
export const saveThemeCategory=(category:{id:string;label:string;sortOrder:number;enabled:boolean})=>request<ThemeCategory>("/categories","PUT",category);
export const deleteThemeCategory=(id:string)=>request<{deleted:boolean}>("/categories/"+encodeURIComponent(id),"DELETE");
export const listThemeVersions=(id:string,offset=0,limit=20)=>request<PaginatedListData<ThemeVersion>>("/"+encodeURIComponent(id)+"/versions?offset="+offset+"&limit="+limit);
export const publishTheme=(id:string,enabled:boolean,version?:number)=>request<ThemeRow>("/"+encodeURIComponent(id)+"/publish","PATCH",{enabled,version});
export const editTheme=(id:string,categoryId:string,sortOrder:number)=>request<ThemeRow>("/"+encodeURIComponent(id),"PATCH",{categoryId,sortOrder});
export async function uploadThemePackage(file:File,categoryId:string|undefined,onProgress:(progress:number)=>void){
  if(!file.name.toLowerCase().endsWith(".zip")||file.size>12*1024*1024||!file.size)throw new Error("请选择不超过 12 MiB 的 ZIP 文件");
  const normalized=new File([file],file.name,{type:"application/zip"});
  const ticket=await request<UploadTokenResponse>("/upload-token","POST",{fileName:normalized.name,fileSize:normalized.size});
  await uploadStorageFile(normalized,ticket,onProgress);
  return request<ThemeVersion>("/complete","POST",{sessionId:ticket.sessionId,categoryId});
}
