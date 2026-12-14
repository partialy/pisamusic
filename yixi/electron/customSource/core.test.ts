import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {ScriptStore} from "./scriptStore.ts";
import {CustomSourceManager} from "./manager.ts";
import {parseCapabilities,toLxPlatform} from "./protocol.ts";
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