import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "./core/sqliteClient";
import { SCHEDULED_TASK_SQL } from "./schema/scheduledTaskSchema";
import { ScheduledTaskStore, TASK_LEASE_MS } from "./scheduledTaskStore";

test("定时任务租约、过期恢复、旧执行 fencing 和暂停恢复", async () => {
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  try {
    raw.exec(SCHEDULED_TASK_SQL); raw.exec(SCHEDULED_TASK_SQL);
    const store = new ScheduledTaskStore(db), now = Date.now();
    await store.create({ id: "a", type: "COOKIE_REFRESH", name: "测试", config: {}, resourceKey: "credential:1", scheduleType: "fixed", intervalMs: 1000, enabled: true, nextRunAt: now });
    await assert.rejects(store.create({ id: "b", type: "COOKIE_REFRESH", name: "重复", config: {}, resourceKey: "credential:1", scheduleType: "fixed", intervalMs: 1000, enabled: true }));
    const a = (await store.claim(now))!;
    assert.equal(a.id, "a");
    assert.equal(await store.claim(now), null);
    const next = (await store.claim(now + TASK_LEASE_MS + 1))!;
    assert.notEqual(a.lease_owner, next.lease_owner);
    let wrote = false;
    assert.equal(await store.finish(a, { success: true, detail: {}, commit: async () => { wrote = true; } }, now + TASK_LEASE_MS + 2), false);
    assert.equal(wrote, false);
    assert.equal(await store.finish(next, { success: true, detail: {} }, now + TASK_LEASE_MS + 3), true);
    const waiting = (await store.read("a"))!;
    assert.equal(waiting.status, "waiting");
    assert.equal(await store.control("a", waiting.revision, "pause"), true);
    assert.equal(await store.claim(now + 100000), null);
    assert.equal(await store.control("a", waiting.revision + 1, "resume"), true);
    const running = (await store.claim(now + 100001))!;
    await store.release(running, now + 100002);
    assert.equal((await store.read("a"))?.status, "waiting");
    assert.equal((await store.runs("a", 0, 20)).total, 3);
  } finally { await db.close(); }
});

test("任务筛选、修改版本保护、删除关联历史及系统任务保护", async()=>{
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  try{
    raw.exec(SCHEDULED_TASK_SQL);
    const store=new ScheduledTaskStore(db);
    const make=(id:string,type:"COOKIE_REFRESH"|"LINK_HEALTH_CHECK"|"CREDENTIAL_VIP_CHECK"|"CREDENTIAL_REWARD_SETTLEMENT",enabled:boolean)=>store.create({id,type,name:id,config:{},scheduleType:"fixed",intervalMs:3600000,enabled,nextRunAt:Date.now()-1000});
    const a=await make("a","COOKIE_REFRESH",true);
    const b=await make("b","LINK_HEALTH_CHECK",false);
    const system=await make("credential-contribution-check","CREDENTIAL_VIP_CHECK",false);
    const legacy=await make("legacy","CREDENTIAL_REWARD_SETTLEMENT",false);
    assert.equal((await store.page(0,1,{status:"paused"})).total,3);
    assert.equal((await store.page(0,20,{status:"paused",type:"LINK_HEALTH_CHECK"})).rows[0].id,"b");
    assert.equal((await store.page(0,20,{status:"running"})).total,0);
    const draft={name:"新名称",scheduleType:"fixed" as const,intervalMs:60000,minIntervalMs:null,maxIntervalMs:null};
    assert.equal(await store.updateSchedule(b.id,b.revision,draft),true);
    assert.equal(await store.updateSchedule(b.id,b.revision,draft),false);
    assert.equal((await store.read(b.id))?.name,"新名称");
    assert.equal((await store.read(b.id))?.next_run_at,null);
    assert.equal(await store.updateSchedule(system.id,system.revision,draft),false);
    assert.equal(await store.delete(system.id,system.revision),false);
    assert.equal(await store.delete(legacy.id,legacy.revision),true);
    const running=(await store.claim())!;
    assert.equal(running.id,a.id);
    assert.equal(await store.delete(a.id,a.revision),false);
    assert.equal(await store.updateSchedule(a.id,a.revision,draft),false);
    assert.equal(await store.finish(running,{success:true,detail:{}}),true);
    assert.equal((await store.runs(a.id,0,20)).total,1);
    assert.equal(await store.delete(a.id,a.revision),true);
    assert.equal((await store.runs(a.id,0,20)).total,0);
    assert.equal(await store.read(a.id),null);
    await db.execute("INSERT INTO link_probe_sessions(id,task_id,source,url_encrypted,success_count,failure_count,consecutive_failures,gaps_json) VALUES(?,?,?,?,?,?,?,?)",["probe",b.id,"kg","encrypted",0,0,0,"[]"]);
    assert.equal(await store.delete(b.id,b.revision),false);
    assert.equal(await store.delete(b.id,b.revision+1),true);
    assert.equal(await db.queryOne("SELECT id FROM link_probe_sessions WHERE task_id=?",[b.id]),null);
    assert.equal((await store.page(0,20)).total,1);
  }finally{await db.close();}
});