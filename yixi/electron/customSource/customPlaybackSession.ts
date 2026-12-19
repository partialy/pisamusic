import {randomUUID} from "node:crypto";
import {Readable} from "node:stream";
import {openCustomMedia} from "./security/customMediaTransport.ts";
import type {LocalResource} from "./businessRouting";
import {parseByteRange} from "../mediaCache/range.ts";

/** Active-session-only media handle. No disk cache or raw URL in the renderer. */
export class CustomPlaybackSession{
 private session?:{token:string;resource:LocalResource;signal:AbortSignal;controller:AbortController;total?:number;etag?:string};
 private readonly openMedia:typeof openCustomMedia;
 constructor(openMedia:typeof openCustomMedia=openCustomMedia){this.openMedia=openMedia;}
 clear(){const previous=this.session;this.session=undefined;previous?.controller.abort();}
 register(resource:LocalResource,signal:AbortSignal){
  signal.throwIfAborted();if(!resource.allowed())throw Error("ACCESS_DENIED");
  this.clear();const token=randomUUID(),controller=new AbortController();this.session={token,resource,controller,signal:AbortSignal.any([signal,controller.signal])};
  return "pisacache://custom/"+token;
 }
 async handle(request:Request):Promise<Response>{
  const session=this.session;
  const url=new URL(request.url);
  if(!session||url.host!=="custom"||url.pathname!=="/"+session.token||url.search||url.hash)return new Response(null,{status:410});
  if(!["GET","HEAD"].includes(request.method))return new Response(null,{status:405});
  const allowed=()=>this.session===session&&!session.signal.aborted&&session.resource.allowed();
  if(!allowed())return new Response(null,{status:410});
  const rangeHeader=request.headers.get("range");
  const range=parseByteRange(rangeHeader,session.total??0);
  if(rangeHeader&&!range)return new Response(null,{status:416,headers:session.total?{"content-range":"bytes */"+session.total}:undefined});
  const signal=AbortSignal.any([request.signal,session.signal]);
  try{
   const opened=await this.openMedia(session.resource.url,range?{start:range.start,endInclusive:range.end??undefined}:undefined,signal);
   const rep=opened.representation;
   if(!allowed()||session.total!==undefined&&session.total!==rep.total||session.etag!==undefined&&session.etag!==opened.etag){
    opened.close();return new Response(null,{status:410});
   }
   session.total=rep.total;session.etag=opened.etag;
   const headers=new Headers({"content-type":opened.contentType,"content-length":String(rep.length),"accept-ranges":"bytes","cache-control":"no-store"});
   if(range)headers.set("content-range",`bytes ${rep.start}-${rep.start+rep.length-1}/${rep.total}`);
   if(request.method==="HEAD"){opened.close();return new Response(null,{status:range?206:200,headers});}
   const reader=(Readable.toWeb(opened.stream) as ReadableStream<Uint8Array>).getReader();
   const body=new ReadableStream<Uint8Array>({
    async pull(controller){try{
     if(!allowed())throw Error("ACCESS_DENIED");
     const next=await reader.read();if(!allowed())throw Error("ACCESS_DENIED");
     if(next.done){controller.close();opened.close();}else controller.enqueue(next.value);
    }catch{opened.close();controller.error(Error("MEDIA_UNAVAILABLE"));}},
    async cancel(){try{await reader.cancel();}finally{opened.close();}}
   });
   return new Response(body,{status:range?206:200,headers});
  }catch{return new Response(null,{status:502});}
 }
}
