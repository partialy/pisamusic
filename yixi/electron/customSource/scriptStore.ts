import fs from "node:fs";
import path from "node:path";
import {createHash,randomUUID} from "node:crypto";
import {initialRegistry,isMode,limits,platforms,qualities} from "./types.ts";
import type {Registry,ScriptRecord,Capability,ProviderMode} from "./types.ts";
import {parseMetadata} from "./protocol.ts";
const hash=(s:string)=>createHash("sha256").update(s,"utf8").digest("hex");
const uuid=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const digest=/^[a-f0-9]{64}$/;
function checkCapabilities(value:Capability[]):Capability[]{
 if(!Array.isArray(value)||!value.length||value.some(c=>!platforms.includes(c.source)||!Array.isArray(c.qualities)||!c.qualities.length||c.qualities.some(q=>!qualities.includes(q))))throw Error("INVALID_CAPABILITY");
 return structuredClone(value);
}
export class ScriptStore {
 private readonly root:string;
 private state:Registry;
 constructor(root:string){
  this.root=root;
  fs.mkdirSync(root,{recursive:true});
  const file=path.join(root,"registry.json");
  this.state=fs.existsSync(file)?JSON.parse(fs.readFileSync(file,"utf8")):initialRegistry();
  const s=this.state;
  if(s.schemaVersion!==1||!isMode(s.playbackMode)||typeof s.enabled!=="boolean"||!Number.isSafeInteger(s.revision)||!Array.isArray(s.scripts)||s.scripts.length>limits.scripts||new Set(s.scripts.map(r=>r.id)).size!==s.scripts.length||s.scripts.some(r=>!uuid.test(r.id)||!digest.test(r.sha256)||!Number.isSafeInteger(r.priority)||typeof r.enabled!=="boolean"))throw Error("INVALID_REGISTRY");
  for(const r of s.scripts)checkCapabilities(r.capabilities);
 }
 snapshot():Registry{return structuredClone(this.state)}
 private commit(next:Registry){
  next.revision=this.state.revision+1;
  const temp=path.join(this.root,"registry."+randomUUID()+".tmp");
  try{fs.writeFileSync(temp,JSON.stringify(next),{encoding:"utf8",flag:"wx",mode:0o600});fs.renameSync(temp,path.join(this.root,"registry.json"));this.state=next;}
  finally{fs.rmSync(temp,{force:true});}
 }
 private mutate(fn:(s:Registry)=>void){const next=this.snapshot();fn(next);this.commit(next);}
 private record(s:Registry,id:string){const row=s.scripts.find(r=>r.id===id);if(!row)throw Error("SCRIPT_NOT_FOUND");return row;}
 private writeVersion(id:string,sha:string,script:string){
  const dir=path.join(this.root,"scripts",id);fs.mkdirSync(dir,{recursive:true});
  const file=path.join(dir,sha+".js");
  if(!fs.existsSync(file))fs.writeFileSync(file,script,{encoding:"utf8",flag:"wx",mode:0o600});
  if(hash(fs.readFileSync(file,"utf8"))!==sha)throw Error("SCRIPT_INTEGRITY");
 }
 // 只接受宿主隔离初始化后验证过的能力；不得由 Renderer 直接调用。
 importValidated(script:string,capabilities:Capability[],importUrl?:string):ScriptRecord{
  if(Buffer.byteLength(script,"utf8")>limits.scriptBytes)throw Error("SCRIPT_TOO_LARGE");
  if(this.state.scripts.length>=limits.scripts)throw Error("SCRIPT_LIMIT");
  if(importUrl){const u=new URL(importUrl);if(u.protocol!=="https:"||u.username||u.password)throw Error("INVALID_IMPORT_URL");}
  const sha256=hash(script);if(this.state.scripts.some(r=>r.sha256===sha256))throw Error("DUPLICATE_SCRIPT");
  const row:ScriptRecord={...parseMetadata(script),id:randomUUID(),sha256,enabled:false,priority:this.state.scripts.length,capabilities:checkCapabilities(capabilities),importUrl,importedAt:Date.now(),updatedAt:Date.now()};
  this.writeVersion(row.id,sha256,script);this.mutate(s=>s.scripts.push(row));return structuredClone(row);
 }
 setEnabled(id:string,enabled:boolean){this.mutate(s=>{this.record(s,id).enabled=enabled;});}
 configure(enabled:boolean,playbackMode:ProviderMode){if(typeof enabled!=="boolean"||!isMode(playbackMode))throw Error("INVALID_SETTINGS");this.mutate(s=>{s.enabled=enabled;s.playbackMode=playbackMode;});}
 reorder(ids:string[]){if(ids.length!==this.state.scripts.length||new Set(ids).size!==ids.length)throw Error("INVALID_ORDER");this.mutate(s=>{ids.forEach((id,i)=>{this.record(s,id).priority=i;});s.scripts.sort((a,b)=>a.priority-b.priority);});}
 readCode(id:string):string{const row=this.record(this.state,id);const file=path.join(this.root,"scripts",row.id,row.sha256+".js");const code=fs.readFileSync(file,"utf8");if(hash(code)!==row.sha256)throw Error("SCRIPT_INTEGRITY");return code;}
 remove(id:string){this.mutate(s=>{this.record(s,id);s.scripts=s.scripts.filter(r=>r.id!==id);s.scripts.forEach((r,i)=>r.priority=i);});}
}
