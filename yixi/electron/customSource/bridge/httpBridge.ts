import http from "node:http";
import https from "node:https";
import type {LookupFunction} from "node:net";
import {parseNetworkUrl,resolvePublicTarget} from "../security/networkPolicy.ts";
export type HttpOptions={method?:string;headers?:Record<string,string>;body?:string;timeout?:number};
export type HttpResponse={statusCode:number;headers:Record<string,string|string[]|undefined>;body:unknown};
const allowedMethods=new Set(["GET","POST","HEAD","PUT","DELETE","PATCH","OPTIONS"]);
const blockedHeaders=/^(host|cookie|authorization|proxy-.*|connection|transfer-encoding|content-length|upgrade|te|trailer|expect|x-pm-.*)$/i;
const maxResponse=4*1024*1024;
function headersOf(raw:unknown):Record<string,string>{
 if(raw===undefined)return {"Accept-Encoding":"identity"};
 if(!raw||typeof raw!=="object"||Array.isArray(raw))throw Error("INVALID_HEADERS");
 const entries=Object.entries(raw);
 if(entries.length>32)throw Error("INVALID_HEADERS");
 const out:Record<string,string>={};
 for(const [key,value] of entries){
  if(key.toLowerCase()==="accept-encoding")continue;
  if(blockedHeaders.test(key)||typeof value!=="string"||value.length>4096)throw Error("INVALID_HEADERS");
  http.validateHeaderName(key);http.validateHeaderValue(key,value);out[key]=value;
 }
 out["Accept-Encoding"]="identity";
 return out;
}
async function one(url:URL,method:string,headers:Record<string,string>,body:string|undefined,signal:AbortSignal):Promise<{statusCode:number;headers:http.IncomingHttpHeaders;body:Buffer}>{
 // 解析、验证并固定实际 TCP 地址，不再交由底层重新解析 DNS。
 const target=await resolvePublicTarget(url);
 signal.throwIfAborted();
 const pinned:LookupFunction=(_host,options,callback)=>{
  if(typeof options==="object"&&options.all){(callback as unknown as (err:null,addresses:{address:string;family:number}[])=>void)(null,[target]);}
  else callback(null,target.address,target.family);
 };
 return new Promise((resolve,reject)=>{
  const transport=url.protocol==="https:"?https:http;
  const requestOptions:http.RequestOptions & {autoSelectFamily:boolean}={method,headers,lookup:pinned,agent:false,signal,autoSelectFamily:false};
  const req=transport.request(url,requestOptions,res=>{
   const statusCode=res.statusCode??0;
   if(statusCode>=300&&statusCode<400){res.destroy();resolve({statusCode,headers:res.headers,body:Buffer.alloc(0)});return;}
   const chunks:Buffer[]=[];let count=0;
   res.on("data",(chunk:Buffer)=>{count+=chunk.length;if(count>maxResponse){res.destroy(Error("RESPONSE_TOO_LARGE"));return;}chunks.push(chunk);});
   res.once("error",reject);res.once("aborted",()=>reject(Error("HTTP_NETWORK_ERROR")));
   res.once("end",()=>resolve({statusCode,headers:res.headers,body:Buffer.concat(chunks)}));
  });
  req.once("error",reject);
  req.end(body);
 });
}
/** 网络原语。未接入脚本 Runtime；调用方负责统一并发、授权及取消。 */
export async function requestPublic(raw:string,options:HttpOptions={},signal?:AbortSignal,httpsOnly=false):Promise<HttpResponse>{
 const method=(options.method??"GET").toUpperCase();
 if(!allowedMethods.has(method))throw Error("INVALID_METHOD");
 if(options.body!==undefined&&(typeof options.body!=="string"||Buffer.byteLength(options.body)>1024*1024||method==="GET"||method==="HEAD"))throw Error("INVALID_BODY");
 const headers=headersOf(options.headers);
 const timeout=typeof options.timeout==="number"&&Number.isFinite(options.timeout)?Math.max(1,Math.min(10000,options.timeout)):10000;
 const deadline=AbortSignal.timeout(timeout);
 const combined=signal?AbortSignal.any([signal,deadline]):deadline;
 let url=parseNetworkUrl(raw,httpsOnly);
 for(let n=0;n<=5;n++){
  combined.throwIfAborted();
  const result=await one(url,method,headers,options.body,combined);
  if([301,302,303,307,308].includes(result.statusCode)&&typeof result.headers.location==="string"){
   if(n===5||!["GET","HEAD"].includes(method))throw Error("REDIRECT_BLOCKED");
   const next=parseNetworkUrl(new URL(result.headers.location,url).href,httpsOnly);
   if(url.protocol==="https:"&&next.protocol!=="https:")throw Error("REDIRECT_BLOCKED");
   // 跨域跳转不转发脚本自定义请求头。
   if(next.origin!==url.origin)for(const key of Object.keys(headers))if(key!=="Accept-Encoding")delete headers[key];
   url=next;continue;
  }
  if(result.headers["content-encoding"]&&result.headers["content-encoding"]!=="identity")throw Error("UNSUPPORTED_ENCODING");
  const text=result.body.toString("utf8");let body:unknown=text;
  if(!httpsOnly){try{body=JSON.parse(text);}catch{/* 普通文本 */}}
  const safeHeaders={...result.headers};delete safeHeaders["set-cookie"];
  return {statusCode:result.statusCode,headers:safeHeaders,body};
 }
 throw Error("REDIRECT_BLOCKED");
}
