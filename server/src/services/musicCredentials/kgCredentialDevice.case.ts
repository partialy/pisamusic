import {test} from "node:test";
import assert from "node:assert/strict";
import {DatabaseSync} from "node:sqlite";
import {SqliteClient} from "../../db/core/sqliteClient";
import {MusicCredentialStore} from "../../db/musicCredentialStore";
import {MUSIC_CREDENTIAL_SQL} from "../../db/schema/musicCredentialSchema";
import {CONTRIBUTION_SQL} from "../../db/schema/contributionSchema";
import {SCHEDULED_TASK_SQL} from "../../db/schema/scheduledTaskSchema";
import {ensureKgCredentialDevice, readKgCredentialDeviceSummary} from "./kgCredentialDevice";
import {fetchManagedMusicLink} from "./managedLink";
import {prepareCredentialRefresh} from "./refresh";
import {diagnoseCredential} from "./diagnosticUpstream";
import type {BootstrapConfig} from "../../db/configStore";

test("KG/KL 按凭据注册、并发复用、取链与换票保持 DFID，拒绝跨账号复用",async()=>{
  const previous=process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY="d".repeat(64);
  const raw=new DatabaseSync(":memory:"),db=new SqliteClient(raw);
  const signing={secret:"test",as:"test"};
  const baseFor=(source:string)=>new URL("https://gateway.example.test/"+source+"/");
  const registrationCalls=new Map<string,number>();
  const dfidFor=(source:string,uid:string)=>"dfid-"+source+"-"+uid+"-fixture";
  const fixture:typeof fetch=async(target,request)=>{
    const url=new URL(String(target)),headers=new Headers(request?.headers);
    const source=url.pathname.split("/")[1]!;
    const sent=headers.get("cookie")??"";
    const uid=sent.match(/(?:^|;\s*)userid=(\d+)/)?.[1];
    if(url.pathname.endsWith("/register/dev")){
      assert.ok(uid);
      assert.equal(url.searchParams.get("userid"),uid);
      assert.match(sent,/token=token-/);
      assert.doesNotMatch(sent,/(?:^|;\s*)dfid=/);
      assert.equal(headers.get("x-apicache-bypass"),"1");
      const key=source+":"+uid;
      registrationCalls.set(key,(registrationCalls.get(key)??0)+1);
      return Response.json({status:1,data:{dfid:dfidFor(source,uid)}});
    }
    assert.ok(uid);
    assert.match(sent,new RegExp("dfid="+dfidFor(source,uid)));
    if(url.pathname.endsWith("/login/token")){
      assert.match(sent,/KUGOU_API_GUID=real-device-/);
      return Response.json({status:1,data:{userid:Number(uid),token:"token-refreshed-"+uid}});
    }
    if(source==="kg")assert.equal(url.searchParams.get("dfid"),dfidFor(source,uid));
    return Response.json({status:1,url:["https://fs.kugou.com/a.mp3"]});
  };
  try{
    raw.exec(MUSIC_CREDENTIAL_SQL);
    raw.exec(CONTRIBUTION_SQL);
    raw.exec(SCHEDULED_TASK_SQL);
    raw.exec("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,name TEXT,value_json TEXT,updated_at INTEGER)");
    const store=new MusicCredentialStore(db);
    for(const source of ["kg","kg-lite"] as const){
      for(const uid of ["100","200"]){
        const id=await store.create({source,name:source+"-"+uid,cookie:"token=token-"+uid+"; userid="+uid+"; KUGOU_API_GUID=real-device-"+uid+"; dfid=old-shared-dfid"+(source==="kg-lite"?"; KUGOU_API_PLATFORM=lite":"")});
        const secret=await store.readSecret(id);
        assert.ok(secret);
        const results=await Promise.all(Array.from({length:4},()=>ensureKgCredentialDevice(db,secret,baseFor(source),signing,fixture)));
        assert.ok(results.every(x=>x.dfid===dfidFor(source,uid)));
        assert.equal(registrationCalls.get(source+":"+uid),1);
        const url=new URL("song/url?dfid=old-shared-dfid",baseFor(source));
        assert.equal((await fetchManagedMusicLink(db,source,url,signing,fixture,id)).credentialId,id);
        const refreshed=await prepareCredentialRefresh(db,secret,baseFor,signing,{fetcher:fixture});
        assert.match(refreshed,new RegExp("dfid="+dfidFor(source,uid)));
        assert.equal(await store.replaceCookie(id,secret.row.revision,refreshed,true),true);
        const next=await new MusicCredentialStore(db).readSecret(id);
        assert.ok(next);
        assert.equal((await ensureKgCredentialDevice(db,next,baseFor(source),signing,fixture)).dfid,dfidFor(source,uid));
        assert.equal(registrationCalls.get(source+":"+uid),1);
        await assert.rejects(ensureKgCredentialDevice(db,{row:next.row,cookie:next.cookie.replace("userid="+uid,"userid=999")},baseFor(source),signing,fixture));
        const summary=await readKgCredentialDeviceSummary(db,id);
        assert.ok(summary);
        assert.equal(summary.dfid,dfidFor(source,uid));
        assert.equal(summary.maskedDfid,dfidFor(source,uid));
        assert.doesNotMatch(JSON.stringify(await db.queryOne("SELECT * FROM music_credential_devices WHERE id=?",[id])),new RegExp(dfidFor(source,uid)));
      }
    }
    assert.equal(registrationCalls.size,4);
    assert.equal(Number((await db.queryOne<{total:number}>("SELECT COUNT(DISTINCT dfid_hash) AS total FROM music_credential_devices"))?.total),4);
    const first=(await store.list("kg"))[0]!;
    await store.deleteAccount(first.id);
    assert.equal(await readKgCredentialDeviceSummary(db,first.id),null);
  }finally{
    await db.close();
    if(previous===undefined)delete process.env.MUSIC_CREDENTIALS_KEY;else process.env.MUSIC_CREDENTIALS_KEY=previous;
  }
});

test("普通 KG HTTP 502 不等价于 Cookie 过期",async()=>{
  const bootstrap={version:"test",updatedAt:0,endpoints:{kgBaseUrl:"https://gateway.example.test/kg/"},musicService:{enabledSources:[]},gatewaySign:{secret:"test",as:"test"}} as BootstrapConfig;
  const result=await diagnoseCredential("kg","membership","userid=100; token=fixture",bootstrap,{fetcher:async()=>Response.json({message:"gateway unavailable"},{status:502})});
  assert.equal(result.status,"unavailable");
  assert.equal(result.httpStatus,502);
});
