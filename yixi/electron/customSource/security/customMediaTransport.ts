import http from "node:http";
import https from "node:https";
import type {LookupFunction} from "node:net";
import {Transform} from "node:stream";
import {parseNetworkUrl,resolvePublicTarget} from "./networkPolicy.ts";

const maxBytes=1024*1024*1024;
export type MediaRange={start:number;endInclusive?:number};
export type Representation={start:number;length:number;total:number};
const invalid=()=>Error("INVALID_MEDIA_RESPONSE");
function validRange(range:MediaRange){
 if(!Number.isSafeInteger(range.start)||range.start<0||range.start>=maxBytes||(range.endInclusive!==undefined&&(!Number.isSafeInteger(range.endInclusive)||range.endInclusive<range.start||range.endInclusive>=maxBytes)))throw invalid();
}
export function validateMediaResponse(status:number,headers:http.IncomingHttpHeaders,range?:MediaRange):Representation {
 if(range)validRange(range);
 const encoding=headers["content-encoding"];
 if(encoding&&encoding!=="identity")throw invalid();
 const type=headers["content-type"]?.split(";")[0]?.trim().toLowerCase();
 if(!type||!(type.startsWith("audio/")||["application/octet-stream","application/ogg","video/mp4"].includes(type)))throw invalid();
 const raw=headers["content-length"],size=typeof raw==="string"&&/^\d+$/.test(raw)?Number(raw):NaN;
 if(!Number.isSafeInteger(size)||size<1||size>maxBytes)throw invalid();
 const contentRange=headers["content-range"];
 if(!range){if(status!==200||contentRange!==undefined)throw invalid();return {start:0,length:size,total:size};}
 const match=typeof contentRange==="string"?/^bytes (\d+)-(\d+)\/(\d+)$/.exec(contentRange):null;
 if(status!==206||!match)throw invalid();
 const [start,end,total]=match.slice(1).map(Number);
 if(![start,end,total].every(Number.isSafeInteger)||total<1||total>maxBytes||start!==range.start||end<start||end>=total||end-start+1!==size||end!==(range.endInclusive===undefined?total-1:Math.min(range.endInclusive,total-1)))throw invalid();
 return {start,length:size,total};
}
/** Actual TCP destination is pinned after checking every DNS answer. No cookies or business headers. */
export async function openCustomMedia(raw:string,range:MediaRange|undefined,signal:AbortSignal){
 if(range)validRange(range);
 let url=parseNetworkUrl(raw);
 for(let hop=0;hop<=5;hop++){
  signal.throwIfAborted();
  const target=await resolvePublicTarget(url);
  signal.throwIfAborted();
  const pinned:LookupFunction=(_host,options,callback)=>{
   if(typeof options==="object"&&options.all)(callback as unknown as (err:null,addresses:{address:string;family:number}[])=>void)(null,[target]);
   else callback(null,target.address,target.family);
  };
  const headers:Record<string,string>={"Accept-Encoding":"identity"};
  if(range)headers.Range="bytes="+range.start+"-"+(range.endInclusive??"");
  const res=await new Promise<http.IncomingMessage>((resolve,reject)=>{
   const options:http.RequestOptions & {autoSelectFamily:boolean}={method:"GET",headers,lookup:pinned,agent:false,signal,autoSelectFamily:false};
   const req=(url.protocol==="https:"?https:http).request(url,options,resolve);
   req.setTimeout(20000,()=>req.destroy(Error("HTTP_NETWORK_ERROR")));
   req.once("error",reject);req.end();
  });
  try{
   const status=res.statusCode??0;
   if([301,302,303,307,308].includes(status)){
    if(hop===5||!res.headers.location)throw Error("REDIRECT_BLOCKED");
    const next=parseNetworkUrl(new URL(res.headers.location,url).href);
    if(url.protocol==="https:"&&next.protocol!=="https:")throw Error("REDIRECT_BLOCKED");
    res.destroy();url=next;continue;
   }
   const representation=validateMediaResponse(status,res.headers,range);
   let remaining=representation.length;
   const stream=new Transform({
    transform(chunk:Buffer,_encoding,callback){remaining-=chunk.length;callback(remaining<0?invalid():null,chunk);},
    flush(callback){callback(remaining===0?null:Error("PREMATURE_EOF"));}
   });
   // The response can fail before the consumer attaches a reader. Keep errors on the stream, not the process.
   stream.on("error",()=>{});
   res.on("error",error=>stream.destroy(error));res.on("aborted",()=>stream.destroy(Error("PREMATURE_EOF")));
   stream.once("close",()=>res.destroy());
   res.pipe(stream);
   return {representation,contentType:res.headers["content-type"]??"application/octet-stream",etag:res.headers.etag,stream,close:()=>{stream.destroy();res.destroy();}};
  }catch(error){res.destroy();throw error;}
 }
 throw Error("REDIRECT_BLOCKED");
}
