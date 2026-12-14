import {createHash,randomUUID} from "node:crypto";
import {createReadStream} from "node:fs";
import {ScriptStore} from "./scriptStore.ts";
import {parseMetadata} from "./protocol.ts";
import {limits} from "./types.ts";
import type {Capability,ProviderMode,ScriptMetadata,Registry} from "./types.ts";
import {requestPublic} from "./bridge/httpBridge.ts";
import {parseNetworkUrl} from "./security/networkPolicy.ts";

type Preview={token:string;metadata:ScriptMetadata;sha256:string;bytes:number};
type Pending={script:string;expires:number;revision:number;updateId?:string;importUrl?:string};
export type ScriptValidator=(script:string)=>Promise<Capability[]>;
type FetchScript=(url:string,signal?:AbortSignal)=>Promise<string>;
const fetchScript:FetchScript=async(url,signal)=>{
 const response=await requestPublic(url,{},signal,true);
 if(response.statusCode!==200||typeof response.body!=="string")throw Error("IMPORT_HTTP_ERROR");
 return response.body;
};

/** 管理接口仅供可信宿主调用；文件路径必须由宿主选择器提供。 */
export class CustomSourceManager{
 private readonly pending=new Map<string,Pending>();
 private readonly store:ScriptStore;
 private readonly validate:ScriptValidator;
 private readonly download:FetchScript;
 private importing=false;
 private readonly onChanged:(previous:Registry,next:Registry)=>void;
 constructor(store:ScriptStore,validate:ScriptValidator,download:FetchScript=fetchScript,onChanged:(previous:Registry,next:Registry)=>void=()=>{}){this.store=store;this.validate=validate;this.download=download;this.onChanged=onChanged;}
 snapshot(){return this.store.snapshot();}
 private mutate<T>(action:()=>T):T{const previous=this.store.snapshot();const result=action();this.onChanged(previous,this.store.snapshot());return result;}
 configure(enabled:boolean,mode:ProviderMode){this.mutate(()=>this.store.configure(enabled,mode));}
 configureDownload(mode:ProviderMode){this.mutate(()=>this.store.configureDownload(mode));}
 setEnabled(id:string,enabled:boolean){this.mutate(()=>this.store.setEnabled(id,enabled));}
 reorder(ids:string[]){this.mutate(()=>this.store.reorder(ids));}
 delete(id:string){this.mutate(()=>this.store.remove(id));}
 readCode(id:string){return this.store.readCode(id);}
 preview(script:string,updateId?:string):Preview{return this.previewWithOrigin(script,updateId);}
 private previewWithOrigin(script:string,updateId?:string,importUrl?:string):Preview{
  const bytes=Buffer.byteLength(script,"utf8");
  if(bytes>limits.scriptBytes)throw Error("SCRIPT_TOO_LARGE");
  const now=Date.now();for(const [key,p] of this.pending)if(p.expires<=now)this.pending.delete(key);
  if(this.pending.size>=3)throw Error("IMPORT_BUSY");
  const metadata=parseMetadata(script);
  const sha256=createHash("sha256").update(script,"utf8").digest("hex");
  const snapshot=this.store.snapshot();
  if(updateId&&!snapshot.scripts.some(s=>s.id===updateId))throw Error("SCRIPT_NOT_FOUND");
  if(snapshot.scripts.some(s=>s.sha256===sha256))throw Error("DUPLICATE_SCRIPT");
  const token=randomUUID();this.pending.set(token,{script,expires:now+120000,revision:snapshot.revision,updateId,importUrl});
  return {token,metadata,sha256,bytes};
 }
 private async readPreview(fn:()=>Promise<Preview>):Promise<Preview>{
  if(this.importing)throw Error("IMPORT_BUSY");
  this.importing=true;try{return await fn();}finally{this.importing=false;}
 }
 async previewFile(trustedPath:string,updateId?:string,signal?:AbortSignal):Promise<Preview>{
  return this.readPreview(async()=>{
   signal?.throwIfAborted();
   const chunks:Buffer[]=[];let size=0;
   for await(const chunk of createReadStream(trustedPath,{start:0,end:limits.scriptBytes,signal})){
    const bytes=Buffer.isBuffer(chunk)?chunk:Buffer.from(chunk);size+=bytes.length;
    if(size>limits.scriptBytes)throw Error("SCRIPT_TOO_LARGE");
    chunks.push(bytes);
   }
   const script=new TextDecoder("utf-8",{fatal:true,ignoreBOM:true}).decode(Buffer.concat(chunks));
   return this.previewWithOrigin(script,updateId);
  });
 }
 async previewUrl(raw:string,updateId?:string,signal?:AbortSignal):Promise<Preview>{
  return this.readPreview(async()=>{
   const url=parseNetworkUrl(raw,true).href;
   const script=await this.download(url,signal);signal?.throwIfAborted();
   return this.previewWithOrigin(script,updateId,url);
  });
 }
 async checkUpdate(id:string,signal?:AbortSignal):Promise<Preview>{
  const row=this.store.snapshot().scripts.find(s=>s.id===id);
  if(!row?.importUrl)throw Error("NO_UPDATE_URL");
  return this.previewUrl(row.importUrl,id,signal);
 }
 previewRollback(id:string){return this.preview(this.store.readPreviousCode(id),id);}
 cancel(token:string){this.pending.delete(token);}
 async confirmImport(token:string){
  const pending=this.pending.get(token);this.pending.delete(token);
  if(!pending||pending.expires<=Date.now())throw Error("IMPORT_EXPIRED");
  if(pending.revision!==this.store.snapshot().revision)throw Error("IMPORT_STALE");
  const caps=await this.validate(pending.script);
  if(pending.revision!==this.store.snapshot().revision)throw Error("IMPORT_STALE");
  return this.mutate(()=>pending.updateId?this.store.updateValidated(pending.updateId,pending.script,caps,pending.revision,pending.importUrl):this.store.importValidated(pending.script,caps,pending.importUrl,pending.revision));
 }
}
