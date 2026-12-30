import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "../../db/core/sqliteClient";
import { MUSIC_CREDENTIAL_SQL } from "../../db/schema/musicCredentialSchema";
import { CONTRIBUTION_SQL } from "../../db/schema/contributionSchema";
import { SCHEDULED_TASK_SQL } from "../../db/schema/scheduledTaskSchema";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { writeCredentialSettings } from "../../db/system/musicCredentialSettingsStore";
import { fetchManagedMusicLink } from "./managedLink";

test("托管取链轮询、Cookie 参数覆盖、权限拒绝不切换及匿名回退", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "c".repeat(64);
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  const signing = { secret: "test", as: "test" };
  const url = new URL("https://example.test/wy-service/song/url");
  const calls: string[] = [];
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL);
    raw.exec(CONTRIBUTION_SQL);
    raw.exec(SCHEDULED_TASK_SQL);
    raw.exec("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,name TEXT,value_json TEXT,updated_at INTEGER)");
    const store = new MusicCredentialStore(db);
    const a = await store.create({ source: "wy", name: "主账号", cookie: "MUSIC_U=a=b; os=pc; other=", priority: 1 });
    const b = await store.create({ source: "wy", name: "备用", cookie: "MUSIC_U=b", priority: 2 });
    await writeCredentialSettings(db, {
      kgMode: "round-robin",
      wyMode: "round-robin",
      qqMode: "round-robin",
      miguMode: "round-robin",
      fivesingMode: "round-robin",
      qianqianMode: "round-robin",
      wyOs: "android",
      wyAppver: "9.6.22",
    });
    const fetcher: typeof fetch = async (_url, init) => {
      calls.push(new Headers(init?.headers).get("Cookie") ?? "");
      return new Response(JSON.stringify({ code: 200, data: [{ url: "https://music.126.net/audio" }] }), { headers: { "content-type": "application/json" } });
    };
    assert.equal((await fetchManagedMusicLink(db, "wy", url, signing, fetcher)).credentialId, a);
    assert.equal((await fetchManagedMusicLink(db, "wy", url, signing, fetcher)).credentialId, b);
    assert.equal(calls[0], "MUSIC_U=a=b; os=android; other=; appver=9.6.22");
    assert.equal((await store.read(a))?.success_count, 1);
    let attempts = 0;
    const denied = await fetchManagedMusicLink(db, "wy", url, signing, async () => {
      attempts++;
      return new Response(JSON.stringify({ code: 403 }), { status: 403, headers: { "content-type": "application/json" } });
    });
    assert.equal(denied.status, 403);
    assert.equal(attempts, 1);
    assert.equal(await store.updateAccount(a, 1, { name: "主账号", enabled: false, priority: 1 }), true);
    assert.equal(await store.updateAccount(b, 1, { name: "备用", enabled: false, priority: 2 }), true);
    assert.equal((await fetchManagedMusicLink(db, "wy", url, signing, fetcher)).credentialId, undefined);
    assert.equal(calls[calls.length - 1], "os=android; appver=9.6.22");
  } finally {
    await db.close();
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});

test("QQ 取链使用独立账号池与签名 GET，104003 不误判账号失效", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "e".repeat(64);
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL);
    raw.exec(CONTRIBUTION_SQL);
    raw.exec(SCHEDULED_TASK_SQL);
    raw.exec("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,name TEXT,value_json TEXT,updated_at INTEGER)");
    raw.prepare("INSERT INTO runtime_configs VALUES (?,?,?,?)").run("bootstrap.musicCredentialSettings", "旧配置", JSON.stringify({kgMode:"round-robin",wyMode:"round-robin",wyOs:"android",wyAppver:"9.6.22"}), Date.now());
    const store = new MusicCredentialStore(db);
    const a = await store.create({source:"qq",name:"QQ 主账号",cookie:"uin=12345; qm_keyst=first-key; unknown=a=b",priority:1});
    const b = await store.create({source:"qq",name:"QQ 备用",cookie:"uin=67890; qm_keyst=second-key",priority:2});
    const url = new URL("https://example.test/music-service/qq/song/001yS0N33yPm1B/url?file_type=13&media_mid=002MX8Ea4e5RDS&song_type=0"), signing = {secret:"test",as:"test"};
    const calls: string[] = [];
    const fetcher: typeof fetch = async (target, init) => {
      assert.equal(new URL(String(target)).searchParams.get("res-dec"),null);
      assert.equal(init?.method,"GET");
      assert.equal(init?.body,undefined);
      const headers = new Headers(init?.headers);
      assert.equal(headers.get("res-dec"),"1");
      assert.equal(headers.get("content-type"),null);
      assert.equal(headers.get("x-key"),null);
      calls.push(headers.get("Cookie") ?? "");
      return new Response(JSON.stringify({
        code: 0,
        msg: "ok",
        data: {
          expiration: 7200,
          data: [{
            mid: "001yS0N33yPm1B",
            filename: "M500002MX8Ea4e5RDS.mp3",
            purl: "M500002MX8Ea4e5RDS.mp3?vkey=secret123",
            vkey: "secret123",
            ekey: "",
            result: 0,
          }],
        },
        qm_keyst: "private",
      }));
    };
    const request = (specific?: string) => fetchManagedMusicLink(db,"qq",url,signing,fetcher,specific,{method:"GET",expectedMid:"001yS0N33yPm1B",qualityValue:"standard"});
    const first = await request();
    assert.equal(first.credentialId,a);
    assert.equal((first.body as Record<string, unknown>).qm_keyst, undefined);
    assert.equal((await request()).credentialId,b);
    assert.equal(calls[0],"uin=12345; qm_keyst=first-key; unknown=a=b");
    assert.equal((await store.read(a))?.success_count,1);
    assert.equal((await request(a)).credentialId,a);
    let attempts = 0;
    const unavailable = await fetchManagedMusicLink(db,"qq",url,signing,async()=>{
      attempts++;
      return new Response(JSON.stringify({
        code: 0,
        msg: "ok",
        data: { expiration: 7200, data: [{ mid: "001yS0N33yPm1B", filename: "M500002MX8Ea4e5RDS.mp3", purl: "", vkey: "", ekey: "", result: 104003 }] },
      }));
    },undefined,{method:"GET",expectedMid:"001yS0N33yPm1B",qualityValue:"standard"});
    assert.equal(unavailable.status,200);
    assert.equal(attempts,1);
    assert.equal((await store.read(b))?.status,"healthy");
    await assert.rejects(fetchManagedMusicLink(db,"qq",url,signing,async()=>new Response(JSON.stringify({code:0,data:"https://example.test/audio?secret=first-key"})),a,{method:"GET",expectedMid:"001yS0N33yPm1B",qualityValue:"standard"}));
    assert.equal(await store.updateAccount(a,1,{name:"主",enabled:false,priority:1}),true);
    assert.equal(await store.updateAccount(b,1,{name:"备用",enabled:false,priority:2}),true);
    assert.equal((await request()).credentialId,undefined);
    assert.equal(calls[calls.length-1],"");
  } finally {
    await db.close();
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});

test("酷狗托管取链与匿名回退均带 timestamp 和 x-apicache-bypass", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "d".repeat(64);
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  const signing = { secret: "test", as: "test" };
  const url = new URL("https://example.test/kg-service/song/url?hash=abc&quality=high&dfid=anonymous-fixture");
  const seen: Array<{ timestamp: string | null; bypass: string | null }> = [];
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL);
    raw.exec(CONTRIBUTION_SQL);
    raw.exec(SCHEDULED_TASK_SQL);
    raw.exec("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,name TEXT,value_json TEXT,updated_at INTEGER)");
    const store = new MusicCredentialStore(db);
    const id = await store.create({ source: "kg", name: "酷狗账号", cookie: "token=t1; userid=100", priority: 1 });
    const fetcher: typeof fetch = async (target, init) => {
      const headers = new Headers(init?.headers);
      if(new URL(String(target)).pathname.endsWith("/register/dev")) {
        assert.equal(new URL(String(target)).searchParams.get("userid"),"100");
        assert.match(headers.get("cookie")??"",/token=t1/);
        return Response.json({status:1,data:{dfid:"credential-fixture"}});
      }
      assert.equal(new URL(String(target)).searchParams.get("dfid"),headers.get("cookie")?.match(/dfid=([^;]+)/)?.[1]);
      seen.push({
        timestamp: new URL(String(target)).searchParams.get("timestamp"),
        bypass: headers.get("x-apicache-bypass"),
      });
      return new Response(JSON.stringify({ status: 1, url: ["https://fs.kugou.com/a.mp3"] }), { headers: { "content-type": "application/json" } });
    };
    assert.equal((await fetchManagedMusicLink(db, "kg", url, signing, fetcher)).credentialId, id);
    assert.equal(await store.updateAccount(id, 1, { name: "酷狗账号", enabled: false, priority: 1 }), true);
    assert.equal((await fetchManagedMusicLink(db, "kg", url, signing, fetcher)).credentialId, undefined);
    assert.equal(seen.length, 2);
    for (const item of seen) {
      assert.ok(item.timestamp && /^\d+$/.test(item.timestamp));
      assert.equal(item.bypass, "1");
    }
    assert.equal(url.searchParams.has("timestamp"), false);
  } finally {
    await db.close();
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});

test("凭据调用只统计有效 HTTP 200，历史失败次数不再混入，延期确认防止探测失败计次", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "c".repeat(64);
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL);
    raw.exec(CONTRIBUTION_SQL);
    raw.exec(SCHEDULED_TASK_SQL);
    raw.exec("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,name TEXT,value_json TEXT,updated_at INTEGER)");
    const store = new MusicCredentialStore(db);
    const id = await store.create({source:"wy",name:"统计测试",cookie:"MUSIC_U=test"});
    // 旧版本的请求次数包含历史失败；以已有成功次数恢复展示口径。
    raw.prepare("UPDATE music_source_credentials SET request_count=10,success_count=3,failure_count=7 WHERE id=?").run(id);
    assert.equal((await store.list("wy"))[0]?.request_count,3);
    assert.equal((await store.readSecret(id))?.row.request_count,3);
    const url = new URL("https://example.test/song/url");
    const signing={secret:"test",as:"test"};
    const valid={code:200,data:[{code:200,url:"https://example.test/audio.mp3"}]};
    const call=(status:number,body:unknown, deferSuccess=false)=>fetchManagedMusicLink(db,"wy",url,signing,
      async()=>new Response(JSON.stringify(body),{status,headers:{"content-type":"application/json"}}),id,{deferSuccess});
    for(const status of [201,206,400,401,403,404,500,502,503,504]) await call(status,valid);
    await call(200,{code:403,data:valid.data});
    await call(200,{code:200,data:[{code:404,url:"https://example.test/audio.mp3"}]});
    await call(200,{code:200,data:[{url:""}]});
    await call(200,{code:200,data:[{url:"not-a-url"}]});
    await assert.rejects(fetchManagedMusicLink(db,"wy",url,signing,async()=>{throw new Error("offline");},id));
    assert.equal((await store.read(id))?.request_count,3);
    assert.equal((await store.read(id))?.failure_count,22);
    const failure=await call(200,valid,true);
    assert.equal((await store.read(id))?.request_count,3);
    await failure.completeCredentialAttempt?.(false);
    await failure.completeCredentialAttempt?.(true);
    assert.equal((await store.read(id))?.request_count,3);
    assert.equal((await store.read(id))?.failure_count,23);
    const success=await call(200,valid,true);
    await success.completeCredentialAttempt?.(true);
    await success.completeCredentialAttempt?.(true);
    await call(200,valid);
    const row=await store.read(id);
    assert.equal(row?.request_count,5);
    assert.equal(row?.success_count,5);
    assert.equal(row?.failure_count,23);
    assert.equal(Number(raw.prepare("SELECT request_count FROM music_source_credentials WHERE id=?").get(id)?.request_count),5);
    await call(429,valid);
    assert.equal((await store.read(id))?.request_count,5);
    assert.equal((await store.read(id))?.status,"cooldown");
  } finally {
    await db.close();
    if(previous===undefined)delete process.env.MUSIC_CREDENTIALS_KEY;else process.env.MUSIC_CREDENTIALS_KEY=previous;
  }
});

test("QQ 投稿凭据 valid_until 为 NULL 时仍参与轮询，已过期的仍被排除", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "d".repeat(64);
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL);
    raw.exec(CONTRIBUTION_SQL);
    raw.exec(SCHEDULED_TASK_SQL);
    raw.exec("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,name TEXT,value_json TEXT,updated_at INTEGER)");
    const store = new MusicCredentialStore(db);
    const idNull = await store.create({ source: "qq", name: "QQ无到期时间", cookie: "uin=1001; qm_keyst=k1", submittedByUserId: "u1" });
    const idFuture = await store.create({ source: "qq", name: "QQ有效到期", cookie: "uin=1002; qm_keyst=k2", submittedByUserId: "u2" });
    const idExpired = await store.create({ source: "qq", name: "QQ已过期", cookie: "uin=1003; qm_keyst=k3", submittedByUserId: "u3" });
    const now = Date.now();
    raw.prepare("INSERT INTO music_credential_contributions(credential_id,user_id,source,review_status,review_mode,check_status,valid_until,next_check_at,checked_at,check_failures,manual_disabled,withdrawn_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)")
      .run(idNull, "u1", "qq", "approved", "auto", "passed", null, now + 3600_000, now, 0, 0, null, now);
    raw.prepare("INSERT INTO music_credential_contributions(credential_id,user_id,source,review_status,review_mode,check_status,valid_until,next_check_at,checked_at,check_failures,manual_disabled,withdrawn_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)")
      .run(idFuture, "u2", "qq", "approved", "auto", "passed", now + 86_400_000, now + 3600_000, now, 0, 0, null, now);
    raw.prepare("INSERT INTO music_credential_contributions(credential_id,user_id,source,review_status,review_mode,check_status,valid_until,next_check_at,checked_at,check_failures,manual_disabled,withdrawn_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)")
      .run(idExpired, "u3", "qq", "approved", "auto", "passed", now - 1000, now + 3600_000, now, 0, 0, null, now);

    const url = new URL("https://example.test/qq/song/url?mid=001&file_type=13");
    const signing = { secret: "test", as: "test" };
    const okBody = { code: 0, data: { expiration: 3600, data: [{ mid: "001", result: 0, purl: "M500001.mp3?vkey=abc", vkey: "abc", filename: "M500001.mp3" }] } };
    const fetcher = async () => new Response(JSON.stringify(okBody), { status: 200, headers: { "content-type": "application/json" } });
    const picked: string[] = [];
    for (let i = 0; i < 4; i++) {
      const reply = await fetchManagedMusicLink(db, "qq", url, signing, fetcher, undefined, { method: "GET", expectedMid: "001", qualityValue: "standard" });
      if (reply.credentialId) picked.push(reply.credentialId);
    }
    assert.equal(picked.includes(idNull), true);
    assert.equal(picked.includes(idFuture), true);
    assert.equal(picked.includes(idExpired), false);
    assert.equal(new Set(picked).size, 2);
  } finally {
    await db.close();
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});
