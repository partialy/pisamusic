import assert from "node:assert/strict";
import test from "node:test";
import dns from "node:dns";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "../../db/core/sqliteClient";
import { MUSIC_LINK_LOGS_SQL } from "../../db/schema/musicLinkLogsSchema";
import { insertMusicLinkLog,finishMusicLinkLog,listMusicLinkLogs,getMusicLinkLog,deleteMusicLinkLogBatch,markStaleMusicLinkLogs,summarizeMusicLinkLogs } from "../../db/musicLinkLogStore";
import { MusicLinkTrace,LinkOperationTrace,sanitizeLinkResponse,sanitizeStoredResponseJson } from "./trace";
import { combineMusicLinkRequests } from "./cache";
import { probeMusicMediaWithPolicy,trustedMusicMediaUrl,type ProbeDiagnostic } from "./mediaProbe";
import { beijingToday,cleanupCutoff,parseLinkLogQuery } from "./logAdmin";
import { defaultMusicLinkCache,migrateMusicSources,restoreMusicSourceDefaults,normalizeMusicSources } from "../../config/musicSources";

test("探测默认开启，兼容旧配置，关闭状态可保存",()=>{
  assert.equal(defaultMusicLinkCache().probeEnabled,true);
  const config=migrateMusicSources({msBaseUrl:"https://gateway.partialy.cn/music-service/"},{enabledSources:[]});
  Reflect.deleteProperty(config.linkCache!,"probeEnabled");
  restoreMusicSourceDefaults(config);
  assert.equal(config.linkCache?.probeEnabled,true);
  config.linkCache!.probeEnabled=false;
  const normalized=normalizeMusicSources(config,config,["https://gateway.partialy.cn"]);
  assert.equal(normalized.linkCache?.probeEnabled,false);
  assert.throws(()=>normalizeMusicSources({...config,linkCache:{...config.linkCache,probeEnabled:"false"}},config,["https://gateway.partialy.cn"]));
});

test("关闭探测不解析 DNS，仅拒绝非 HTTP(S) 链接；开启时保留 DNS 诊断记录",async t=>{
  let calls=0;
  t.mock.method(dns,"lookup",(_host:string,_options:unknown,callback:(err:null,addresses:{address:string;family:number}[])=>void)=>{
    calls++;callback(null,[{address:"198.18.0.13",family:4}]);
  });
  const diagnostics:ProbeDiagnostic[]=[];
  const observe=(data:ProbeDiagnostic)=>diagnostics.push(data);
  const url="https://music.kugou.com/test.mp3";
  assert.equal(await probeMusicMediaWithPolicy(url,"kg",false,[],observe),"skipped");
  assert.equal(calls,0);
  assert.equal(diagnostics.at(-1)?.reason,"disabled");
  assert.equal(await probeMusicMediaWithPolicy("ftp://evil.example/test.mp3","kg",false,[],observe),"host");
  assert.equal(calls,0);
  assert.equal(await probeMusicMediaWithPolicy("https://any.example/test.mp3","kg",false,[],observe),"skipped");
});

test("并发取链共享诊断任务但不覆盖调用者身份",async()=>{
  const first=new LinkOperationTrace();
  const second=new LinkOperationTrace();
  const a=new MusicLinkTrace("kg","play","192.0.2.1");
  const b=new MusicLinkTrace("kg","play","192.0.2.2");
  a.identify("user-a","device-a","desktop");b.identify("user-b","device-b","android");
  let release!:()=>void;
  const wait=new Promise<void>(resolve=>{release=resolve;});
  const one=combineMusicLinkRequests("test-key",async()=>{
    first.add("media_probe",{status:"network"});await wait;throw Error("test failure");
  },first,(op,joined)=>a.operation(op,"test-key",joined));
  const two=combineMusicLinkRequests("test-key",async()=>{throw Error("must not execute");},second,(op,joined)=>b.operation(op,"test-key",joined));
  release();
  await Promise.allSettled([one,two]);
  assert.equal(a.row.user_id,"user-a");assert.equal(b.row.user_id,"user-b");
  assert.equal(a.row.operation_id,b.row.operation_id);assert.equal(b.row.cache_status,"coalesced");
});

test("SQLite 日志存储、分页、清理与迟到更新",async()=>{
  const raw=new DatabaseSync(":memory:");
  raw.exec(MUSIC_LINK_LOGS_SQL);
  raw.exec("CREATE TABLE users(id TEXT PRIMARY KEY,username TEXT); INSERT INTO users VALUES('user-a','示例')");
  const db=new SqliteClient(raw);
  try {
    const a=new MusicLinkTrace("kg","play","192.0.2.1");
    const b=new MusicLinkTrace("wy","download","192.0.2.2");
    a.row.created_at=1000;b.row.created_at=1100;
    await insertMusicLinkLog(a.row,db);await insertMusicLinkLog(b.row,db);
    a.identify("user-a","device-a","desktop");a.song("song-a","kg:128");
    a.row.status="failed";a.row.media_url="https://music.kugou.com/a.mp3";a.row.cache_hit=0;
    a.row.trace_json='{"events":[]}';a.row.response_json='{"code":0}';
    await finishMusicLinkLog(a.row,db);
    const page=await listMusicLinkLogs({from:0,to:2000,keyword:"device-a"},db);
    assert.equal(page.total,1);assert.equal(page.list[0]?.user_name,"示例");
    assert.equal("media_url" in page.list[0],false);assert.equal("trace_json" in page.list[0],false);
    assert.equal((await getMusicLinkLog(a.id,db))?.media_url,a.row.media_url);
    assert.equal((await summarizeMusicLinkLogs({from:0,to:2000},db)).length,2);
    assert.equal(await markStaleMusicLinkLogs(2000,db,new Set([b.id])),0);
    assert.equal(await deleteMusicLinkLogBatch(2000,500,db),1);
    assert.equal((await getMusicLinkLog(b.id,db))?.status,"processing");
    assert.equal((await finishMusicLinkLog(a.row,db)).affectedRows,0);
    assert.equal(await markStaleMusicLinkLogs(2000,db),1);
    assert.equal((await getMusicLinkLog(b.id,db))?.status,"interrupted");
    assert.equal(await deleteMusicLinkLogBatch(2000,500,db),1);
  } finally {await db.close();}
});

test("保留时间口径及完整上游响应透传",()=>{
  const now=Date.parse("2026-12-01T11:52:00+08:00");
  assert.equal(beijingToday(now),Date.parse("2026-12-01T00:00:00+08:00"));
  assert.equal(cleanupCutoff({mode:"today"},now),beijingToday(now));
  assert.equal(cleanupCutoff({mode:"days",days:1},now),now-86400000);
  assert.throws(()=>cleanupCutoff({mode:"days",days:0},now));
  assert.equal(parseLinkLogQuery({},now).from,beijingToday(now));
  const sanitized=JSON.stringify(sanitizeLinkResponse({code:0,data:{url:"https://music.kugou.com/a",br:128000},token:"test-value",cookie:"test-value",unknown:"test-value"}));
  assert.ok(sanitized.includes("128000"));assert.ok(sanitized.includes("test-value"));assert.ok(sanitized.includes("https://music.kugou.com/a"));
  const rawJson = JSON.stringify({ code: 0, data: "https://upos-sz-mirrorcos.bilivideo.com/a.m4s", secret: "keep-in" });
  assert.equal(sanitizeStoredResponseJson(rawJson), rawJson);
  const reqUrl = "https://gateway.partialy.cn/kg-service/song/url?hash=abc&quality=128&dfid=test";
  const body = { error_code: 0, url: "https://music.kugou.com/a.mp3", secret: "raw-secret", br: 128000 };
  const op = new LinkOperationTrace();
  op.captureResponse(body, reqUrl);
  assert.ok(op.response);
  assert.deepEqual(JSON.parse(op.response), { req: reqUrl, res: body });
  assert.equal(sanitizeStoredResponseJson(op.response), op.response);
  const hugeOp = new LinkOperationTrace();
  hugeOp.captureResponse({ data: "x".repeat(70 * 1024) }, reqUrl);
  assert.ok(hugeOp.response);
  assert.deepEqual(JSON.parse(hugeOp.response), { req: reqUrl, res: { truncated: true, reason: "超过日志存储上限" } });

  // 验证携带请求方法、上游参数、上游追踪 ID 与客户端入参的完整信封
  const richTrace = new MusicLinkTrace("kg-lite", "play", "192.0.2.9", "android", "11111111-2222-4333-8444-555555555555");
  assert.equal(richTrace.id, "11111111-2222-4333-8444-555555555555");
  richTrace.setClientInput({ method: "POST", query: { purpose: "play" }, body: { id: "hash1", quality: "high" } });
  const richOp = new LinkOperationTrace();
  richOp.captureResponse(
    { status: 3, msg: "missing meta" },
    "https://gateway.example.test/music-service/api/v1/song/url",
    {
      method: "POST",
      params: { id: "hash1", quality: "high" },
      upstreamStatus: 400,
      upstreamRequestId: "ms-req-998877",
    },
  );
  richTrace.operation(richOp, "k-1", false);
  const parsedRich = JSON.parse(richTrace.row.response_json!);
  assert.equal(parsedRich.method, "POST");
  assert.equal(parsedRich.upstreamRequestId, "ms-req-998877");
  assert.equal(parsedRich.upstreamStatus, 400);
  assert.deepEqual(parsedRich.params, { id: "hash1", quality: "high" });
});

test("任意合法 HTTP(S) 媒体链接（含域名与高位端口）均放行，非 HTTP(S) 协议拒绝",()=>{
  assert.ok(trustedMusicMediaUrl("https://upos-sz-mirrorcos.bilivideo.net/upgcxcode/a.m4s","bilibili"));
  assert.ok(trustedMusicMediaUrl("https://upos-hz-mirrorakam.akamaized.net/upgcxcode/a.m4s","bilibili"));
  assert.ok(trustedMusicMediaUrl("https://xy123x45x67x89xy.mcdn.bilivideo.cn:4480/v1/resource/a.m4s","bilibili"));
  assert.ok(trustedMusicMediaUrl("https://127.0.0.1:4480/a.m4s","bilibili"));
  assert.ok(trustedMusicMediaUrl("https://music.kugou.com:4480/a.mp3","kg"));
  assert.equal(trustedMusicMediaUrl("file:///etc/passwd","kg"),undefined);
});
