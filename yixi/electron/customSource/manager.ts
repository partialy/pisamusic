import {createHash,randomUUID} from "node:crypto";
import {ScriptStore} from "./scriptStore.ts";
import {parseMetadata} from "./protocol.ts";
import {limits} from "./types.ts";
import type {Capability,ProviderMode,ScriptMetadata} from "./types.ts";

type Preview = {token:string;metadata:ScriptMetadata;sha256:string;bytes:number};
type Pending = {script:string;expires:number;revision:number;updateId?:string};
export type ScriptValidator = (script:string)=>Promise<Capability[]>;

/** 供后续受控管理 IPC 使用；不绑定 UI，不持有账号或播放凭据。 */
export class CustomSourceManager {
 private readonly pending=new Map<string,Pending>();
 private readonly store:ScriptStore;
 private readonly validate:ScriptValidator;
 constructor(store:ScriptStore,validate:ScriptValidator){this.store=store;this.validate=validate;}
 snapshot(){return this.store.snapshot();}
 configure(enabled:boolean,mode:ProviderMode){this.store.configure(enabled,mode);}
 setEnabled(id:string,enabled:boolean){this.store.setEnabled(id,enabled);}
 reorder(ids:string[]){this.store.reorder(ids);}
 delete(id:string){this.store.remove(id);}
 readCode(id:string){return this.store.readCode(id);}
 preview(script:string,updateId?:string):Preview{
   const bytes=Buffer.byteLength(script,"utf8");
   if(bytes>limits.scriptBytes)throw Error("SCRIPT_TOO_LARGE");
   const now=Date.now();for(const [key,p] of this.pending)if(p.expires<=now)this.pending.delete(key);
   if(this.pending.size>=3)throw Error("IMPORT_BUSY");
   const metadata=parseMetadata(script);
   const sha256=createHash("sha256").update(script,"utf8").digest("hex");
   if(updateId&&!this.store.snapshot().scripts.some(s=>s.id===updateId))throw Error("SCRIPT_NOT_FOUND");
   if(this.store.snapshot().scripts.some(s=>s.sha256===sha256))throw Error("DUPLICATE_SCRIPT");
   const token=randomUUID();this.pending.set(token,{script,expires:now+120000,revision:this.store.snapshot().revision,updateId});
   return {token,metadata,sha256,bytes};
 }
 previewRollback(id:string){return this.preview(this.store.readPreviousCode(id),id);}
 cancel(token:string){this.pending.delete(token);}
 async confirmImport(token:string){
   const pending=this.pending.get(token);this.pending.delete(token);
   if(!pending||pending.expires<=Date.now())throw Error("IMPORT_EXPIRED");
   if(pending.revision!==this.store.snapshot().revision)throw Error("IMPORT_STALE");
   const caps=await this.validate(pending.script);
   if(pending.revision!==this.store.snapshot().revision)throw Error("IMPORT_STALE");
   return pending.updateId?this.store.updateValidated(pending.updateId,pending.script,caps,pending.revision):this.store.importValidated(pending.script,caps,undefined,pending.revision);
 }
}
