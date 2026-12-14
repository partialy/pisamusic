import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {ScriptStore} from "./scriptStore.ts";
import {CustomSourceManager} from "./manager.ts";
import {parseMetadata,parseCapabilities,toLxPlatform} from "./protocol.ts";
import {planCandidates} from "./routingPolicy.ts";
const caps=parseCapabilities({sources:{wy:{type:"music",actions:["musicUrl"],qualitys:["128k","bad"]}}});
test("store, ordering, persistence, routing and integrity",()=>{
 const dir=fs.mkdtempSync(path.join(os.tmpdir(),"pisa-source-test-"));
 try{
 const store=new ScriptStore(dir);
 const a=store.importValidated("/**\n * @name A\n */\n",caps);
 const b=store.importValidated("/**\n * @name B\n */\n",caps);
 assert.throws(()=>store.importValidated(store.readCode(a.id),caps),/DUPLICATE/);
 assert.deepEqual(planCandidates(store.snapshot(),"wy","128k",true),[{kind:"builtin"}]);
 store.setEnabled(a.id,true);store.setEnabled(b.id,true);store.reorder([b.id,a.id]);
 store.configure(true,"custom_first");
 const restored=new ScriptStore(dir);
 assert.deepEqual(planCandidates(restored.snapshot(),"wy","128k",true).map(x=>x.kind==="custom"?x.id:x.kind),[b.id,a.id,"builtin"]);
 assert.deepEqual(planCandidates(restored.snapshot(),"wy","128k",false),[{kind:"builtin"}]);
 restored.configure(true,"custom_only");assert.deepEqual(planCandidates(restored.snapshot(),"wy","128k",false),[]);
 assert.deepEqual(planCandidates(restored.snapshot(),"wy","flac",true),[]);
 assert.deepEqual(planCandidates(restored.snapshot(),undefined,"128k",true),[{kind:"builtin"}]);
 assert.equal(toLxPlatform("qq"),"tx");assert.equal(toLxPlatform("kg-lite"),undefined);
 restored.remove(a.id);assert.equal(restored.snapshot().scripts.length,1);
 }finally{fs.rmSync(dir,{recursive:true,force:true})}
});

test("preview is inert; confirmation, update and rollback are versioned",async()=>{
 const dir=fs.mkdtempSync(path.join(os.tmpdir(),"pisa-source-test-"));
 try{
  const store=new ScriptStore(dir);let calls=0;
  const manager=new CustomSourceManager(store,async()=>{calls++;return caps});
  const a="/**\n * @name A\n * @version 1\n */";
  const b="/**\n * @name A\n * @version 2\n */";
  const p=manager.preview(a);assert.equal(calls,0);
  const record=await manager.confirmImport(p.token);assert.equal(calls,1);
  manager.setEnabled(record.id,true);
  const update=manager.preview(b,record.id);
  const updated=await manager.confirmImport(update.token);
  assert.equal(updated.id,record.id);assert.equal(updated.version,"2");assert.equal(updated.enabled,true);
  const rollback=manager.previewRollback(record.id);
  assert.equal((await manager.confirmImport(rollback.token)).version,"1");
  const stale=manager.preview(b,record.id);manager.configure(true,"custom_first");
  await assert.rejects(manager.confirmImport(stale.token),/IMPORT_STALE/);
  assert.equal(toLxPlatform("constructor"),undefined);
  manager.delete(record.id);assert.equal(manager.snapshot().scripts.length,0);
 }finally{fs.rmSync(dir,{recursive:true,force:true})}
});
test("file and HTTPS previews never execute until confirmation; remote origin persists",async()=>{
 const dir=fs.mkdtempSync(path.join(os.tmpdir(),"pisa-source-test-"));
 try{
  const store=new ScriptStore(path.join(dir,"store"));
  let validation=0,downloads=0,version=1;
  const make=()=>"/**\n * @name remote\n * @version "+version+"\n */";
  const manager=new CustomSourceManager(store,async()=>{validation++;return caps},async()=>{downloads++;return make()});
  const file=path.join(dir,"local.js");fs.writeFileSync(file,"/**\n * @name local\n */");
  const preview=await manager.previewFile(file);assert.equal(preview.metadata.name,"local");assert.equal(validation,0);
  manager.cancel(preview.token);
  await assert.rejects(manager.previewUrl("http://example.com/x.js"));assert.equal(downloads,0);
  const remote=await manager.previewUrl("https://example.com/x.js");assert.equal(downloads,1);assert.equal(validation,0);
  const record=await manager.confirmImport(remote.token);assert.equal(record.importUrl,"https://example.com/x.js");
  version=2;const update=await manager.checkUpdate(record.id);assert.equal(validation,1);
  const updated=await manager.confirmImport(update.token);assert.equal(updated.version,"2");assert.equal(updated.importUrl,record.importUrl);
  fs.writeFileSync(file,Buffer.from([0xff,0xfe]));await assert.rejects(manager.previewFile(file));
 }finally{fs.rmSync(dir,{recursive:true,force:true})}
});

test("LX metadata accepts leading license and documentation comments",()=>{
 for(const start of ["/*!","/**","/*"]){
  const metadata=parseMetadata("\uFEFF \r\n"+start+"\r\n * @name Test LX\r\n * @version 1.2.0\r\n * @author Fixture\r\n */\n");
  assert.equal(metadata.name,"Test LX");assert.equal(metadata.version,"1.2.0");assert.equal(metadata.author,"Fixture");
 }
 assert.throws(()=>parseMetadata("/*! no metadata */"),/INVALID_METADATA/);
 assert.throws(()=>parseMetadata("const x=1; /*! @name Later */"),/INVALID_METADATA/);
});