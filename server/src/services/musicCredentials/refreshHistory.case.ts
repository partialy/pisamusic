import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "../../db/core/sqliteClient";
import { ScheduledTaskStore } from "../../db/scheduledTaskStore";
import { SCHEDULED_TASK_SQL } from "../../db/schema/scheduledTaskSchema";
import { RefreshHistoryStore } from "./refreshHistory";
import { captureRefreshResponse } from "./refreshResponse";
import { encryptCredential } from "./secret";
import { requestProxyJson } from "../musicProxy/request";
import { refreshQqCookie } from "./qqRefresh";

test("刷新历史隔离账号、保留原响应且普通任务日志不返回密文", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "f".repeat(64);
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  try {
    raw.exec(SCHEDULED_TASK_SQL);
    const store = new ScheduledTaskStore(db), history = new RefreshHistoryStore(db);
    const now = Date.now();
    await store.create({id:"task",type:"COOKIE_REFRESH",name:"test",config:{credentialId:"account"},scheduleType:"fixed",intervalMs:3600000,enabled:true,nextRunAt:now});
    assert.equal((await history.status("account","task",1))?.status,"waiting");
    const first = (await store.claim(now))!;
    assert.equal((await history.status("account","task",1))?.status,"running");
    const response = {status:200,headers:{"content-type":"application/json"},setCookies:["test=example"],body:'{"token":"example"}',truncated:false};
    const cipher = encryptCredential(JSON.stringify(response),"refresh-response:account:"+first.lease_owner);
    assert.equal(await store.finish(first,{success:true,detail:{reason:"刷新成功",responseEncrypted:cipher}},now+10),true);
    assert.equal((await history.status("account","task",1))?.status,"success");
    assert.equal((await history.page("account",0,20)).list[0]?.hasResponse,true);
    assert.equal((await history.page("other",0,20)).total,0);
    assert.equal(await history.response("other",first.lease_owner!),null);
    assert.deepEqual(await history.response("account",first.lease_owner!),response);
    assert.equal(JSON.stringify(await store.runs("task",0,20)).includes(cipher),false);
    assert.equal(JSON.stringify(await history.page("account",0,20)).includes("example"),false);
    assert.equal(await store.control("task",1,"run"),true);
    assert.equal((await history.status("account","task",2))?.status,"waiting");
    const second = (await store.claim(Date.now()+100))!;
    assert.equal((await history.status("account","task",2,second.lease_owner!))?.status,"running");
    await store.finish(second,{success:false,detail:{reason:"上游失败"}},Date.now()+110);
    assert.equal((await history.status("account","task",2))?.status,"failure");
    assert.equal((await history.page("account",0,20)).total,2);
  } finally {
    await db.close();
    if(previous===undefined)delete process.env.MUSIC_CREDENTIALS_KEY;else process.env.MUSIC_CREDENTIALS_KEY=previous;
  }
});

test("失败响应也可保存，包括非 JSON 响应及 QQ 失败", async () => {
  const received: Awaited<ReturnType<typeof captureRefreshResponse>>[] = [];
  await assert.rejects(requestProxyJson(new URL("https://example.test"),{secret:"test",as:"test"},{
    onResponse:r=>received.push(r),fetcher:async()=>new Response("<html>error</html>",{status:200,headers:{"content-type":"text/html"}})
  }));
  assert.equal(received[0]?.body,"<html>error</html>");
  await assert.rejects(refreshQqCookie("uin=12345; qm_keyst=example",new URL("https://example.test/qq/"),undefined,{onResponse:r=>received.push(r),fetcher:async()=>new Response("denied",{status:403})}));
  assert.equal(received[1]?.status,403);
  assert.equal(received[1]?.body,"denied");
  const oversized = await captureRefreshResponse(new Response("x".repeat(2*1024*1024+1)));
  assert.equal(oversized.truncated,true);
  assert.equal(oversized.body.length,2*1024*1024);
});
