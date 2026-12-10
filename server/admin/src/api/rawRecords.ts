import {fetchWithAuth,parseJson} from "./client";
import type {RawRecord,RawTarget} from "../types/rawRecord";
export async function fetchRawRecord(target:RawTarget,signal:AbortSignal):Promise<RawRecord>{
 const res=await fetchWithAuth(`/api/admin/raw-records/${encodeURIComponent(target.entity)}/${encodeURIComponent(target.id)}`,{signal,cache:"no-store"});
 const body=await parseJson<RawRecord>(res);
 if(!res.ok||!body.success||!body.data)throw new Error(body.msg||"原始数据查询失败");
 return body.data;
}
