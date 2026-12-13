import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { rmSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import { migrateMusicSources, MUSIC_LINK_CACHE_MAX_MINUTES } from "../../config/musicSources";
import { initializeDatabase } from "../../db/appDb";
import { writePersistentMusicLink } from "../../db/musicLinkCacheStore";
import { migrateMusicLinkEnvironment, readStoredMusicSources, writeMusicSources } from "../../db/system/musicSourcesStore";
import { getPreparedDownloadLink, prepareMusicDownloads, MusicDownloadQuotaError } from "./downloads";
import { snapshotLocalMusicLinks } from "./cache";
import { fullMusicMediaUrl } from "./fullMedia";
import { trustedMusicMediaUrl } from "./mediaProbe";
import { invalidateAppConfigCache } from "../appConfigCache";
import type * as LinkService from "./service";
import { createUser,toPublicUser } from "../../db/userStore";
import { configManager } from "../../config/configManager";
import { adjustExtraQuotaInTx,getDownloadQuotaSnapshot } from "../../db/songDownloadStore";
import { getDeviceDownloadQuota } from "../../db/deviceDownloadQuotaStore";
import { queryCurrentSongDownloadQuota } from "../songDownloadService";
import { getAdminTierPolicies,saveAdminTierPolicies } from "../songDownloadAdminService";

test("迁移配置、每次成功取链独立扣次、失败不扣次", async t => {
  const filename = path.resolve("data", `music-link-final-${randomUUID()}.db`);
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = filename;
  const db = await initializeDatabase();
  try {
    const sources = migrateMusicSources({}, { enabledSources: [] });
    const raw = JSON.parse(JSON.stringify(sources));
    delete raw.linkCache.kgRefreshMinutes;
    raw.linkCache.kgRefreshDays = 2;
    delete raw.linkCache.kgDfid;
    await db.transaction(tx => writeMusicSources(tx, raw));
    process.env.MUSIC_LINK_KG_DFID = "test-dfid";
    await db.transaction(tx => migrateMusicLinkEnvironment(tx, sources));
    let policy = (await readStoredMusicSources(db))!.linkCache!;
    assert.equal(policy.kgRefreshMinutes, 2880);
    assert.equal(policy.kgDfid, "test-dfid");
    process.env.MUSIC_LINK_KG_DFID = "should-not-overwrite";
    await db.transaction(tx => migrateMusicLinkEnvironment(tx, sources));
    policy = (await readStoredMusicSources(db))!.linkCache!;
    assert.equal(policy.kgDfid, "test-dfid");

    const config = (await readStoredMusicSources(db))!;
    config.linkCache = { ...policy, sourceMinutes: { ...policy.sourceMinutes, migu: MUSIC_LINK_CACHE_MAX_MINUTES } };
    await db.transaction(tx => writeMusicSources(tx, config));
    assert.equal((await readStoredMusicSources(db))!.linkCache!.sourceMinutes.migu, 43200);

    const caller = {
      deviceIdentity: { kind: "android" as const, deviceId: "finalization-test", fingerprint: "test" },
      user: null, clientIp: "",
    };
    const batch = "batch-test-123";
    const task = "task-test-123";
    const request = {
      clientBatchId: batch, platform: "android",
      items: [{ taskId: task, source: "kg", songId: "a".repeat(32), name: "test", singer: "", album: "", cover: "", qualityKey: "kg:128" }],
    };
    const linkRequest = { clientBatchId: batch, taskId: task };
    const service = require("./service") as typeof LinkService;
    const entry = {
      status: 200,
      body: {},
      mediaUrl: "https://cdn.example.com/test.mp3",
      fetchedAt: Date.now() - 18 * 60 * 60_000,
      version: "test",
    };
    await writePersistentMusicLink("legacy-kg", entry);
    await writePersistentMusicLink("expired-soda", { ...entry, source: "soda" });
    await writePersistentMusicLink("valid-migu", { ...entry, source: "migu", fetchedAt: Date.now() - 8 * 24 * 60 * 60_000 });
    await writePersistentMusicLink("expired-migu", { ...entry, source: "migu", fetchedAt: Date.now() - 30 * 24 * 60 * 60_000 });
    await service.warmPersistentMusicLinks();
    assert.deepEqual(snapshotLocalMusicLinks().map(item => item.key).sort(), ["legacy-kg", "valid-migu"]);
    const stub = t.mock.method(service, "resolveMusicLink", async () => ({
      status: 200, body: { data: { url: ["https://music.kugou.com/test.mp3"] } }, probed: true,
    }));
    const prepared = await prepareMusicDownloads(caller, request);
    assert.equal(prepared.allowed, true);
    assert.equal(prepared.chargedCount, 0);
    assert.equal((await db.query("SELECT id FROM song_download_batches", [])).length, 0);
    const results = await Promise.all([
      getPreparedDownloadLink(caller, "kg", linkRequest),
      getPreparedDownloadLink(caller, "kg", linkRequest),
    ]);
    assert.equal(results.length, 2);
    assert.equal((await db.query("SELECT id FROM song_download_batches", [])).length, 2);
    await assert.rejects(getPreparedDownloadLink(caller, "kg", linkRequest), MusicDownloadQuotaError);
    assert.equal((await db.query("SELECT id FROM song_download_batches", [])).length, 2);

    const other = { ...caller, deviceIdentity: { ...caller.deviceIdentity, deviceId: "finalization-failure", fingerprint:"finalization-failure" } };
    assert.equal((await prepareMusicDownloads(other, request)).allowed, true);
    stub.mock.mockImplementation(async () => ({ status: 502, body: {}, probed: false }));
    await assert.rejects(getPreparedDownloadLink(other, "kg", linkRequest));
    assert.equal((await db.query("SELECT id FROM song_download_batches", [])).length, 2);

    await t.test("V3 预检不扣费，首次授权及续传锁定同一资源，V2/V3 批次隔离", async () => {
      const v3Caller = { ...caller, deviceIdentity: { ...caller.deviceIdentity, deviceId: "v3-test-device", fingerprint:"v3-test-fingerprint" } };
      stub.mock.mockImplementation(async () => ({ status:200,body:{ data:{url:["https://music.kugou.com/test.mp3"]} },probed:true }));
      const before = await queryCurrentSongDownloadQuota(v3Caller);
      const prepared = await prepareMusicDownloads(v3Caller,request,3);
      assert.equal(prepared.allowed,true);
      assert.equal(prepared.chargedCount,0);
      await assert.rejects(getPreparedDownloadLink(v3Caller,"kg",linkRequest),/下载批次不存在/);
      const first = await getPreparedDownloadLink(v3Caller,null,linkRequest,()=>false,undefined,3);
      assert.equal(first.download?.originSource,"kg");
      assert.equal(first.download?.actualSource,"kg");
      assert.equal(first.download?.requestedQualityKey,"kg:128");
      assert.match(first.download!.resourceIdentity,/^[a-f0-9]{64}$/);
      const second = await getPreparedDownloadLink(v3Caller,null,linkRequest,()=>false,undefined,3);
      assert.equal(second.download?.resourceIdentity,first.download?.resourceIdentity);
      assert.equal((await queryCurrentSongDownloadQuota(v3Caller)).daily.used,before.daily.used+2);
    });

    await t.test("启用独立换源时成功发放 WY 音质，原始 KG 身份不变，续传不重新匹配", async () => {
      const plan = require("./downloadFallback/plan") as typeof import("./downloadFallback/plan");
      const { getDownloadSourcePolicy, saveDownloadSourcePolicy } = await import("../../config/downloadSourcePolicy.js");
      const current = getDownloadSourcePolicy();
      const enabled = { ...current.rules.kg, enabled:true };
      await saveDownloadSourcePolicy({ rules:{kg:enabled} });
      const sources = migrateMusicSources({}, { enabledSources: [] });
      sources.sources.wy.enabled = true;
      await db.transaction(tx=>writeMusicSources(tx,sources));
      invalidateAppConfigCache();
      const matcher = t.mock.method(plan,"resolveFallbackCandidates",async()=>[
        { key:"wy-level:standard",rank:0,band:"standard",downgraded:false,matchScore:1,
          request:{source:"wy",id:"123456",variant:"level",value:"standard"} },
      ]);
      const switchedCaller={...caller,deviceIdentity:{...caller.deviceIdentity,deviceId:"v3-switched-device",fingerprint:"v3-switched-fingerprint"}};
      const before=(await queryCurrentSongDownloadQuota(switchedCaller)).daily.used;
      stub.mock.mockImplementation(async()=>({status:200,body:{code:200,data:[{url:"https://m801.music.126.net/test.mp3",code:200,level:"standard",br:128000}]},probed:true}));
      try {
        assert.equal((await prepareMusicDownloads(switchedCaller,request,3)).allowed,true);
        assert.equal(matcher.mock.callCount(),0);
        const first=await getPreparedDownloadLink(switchedCaller,null,linkRequest,()=>false,undefined,3);
        assert.equal(first.download?.originSource,"kg");
        assert.equal(first.download?.actualSource,"wy");
        assert.equal(first.download?.actualSongId,"123456");
        assert.equal(first.download?.actualQualityKey,"wy-level:standard");
        assert.equal(first.download?.switched,true);
        assert.equal(first.download?.downgraded,false);
        const second=await getPreparedDownloadLink(switchedCaller,null,linkRequest,()=>false,undefined,3);
        assert.equal(second.download?.resourceIdentity,first.download?.resourceIdentity);
        assert.equal(matcher.mock.callCount(),1);
        assert.equal((await queryCurrentSongDownloadQuota(switchedCaller)).daily.used,before+2);
      } finally {
        matcher.mock.restore();
        await saveDownloadSourcePolicy({rules:current.rules});
      }
    });

    await t.test("V3 仅为声明支持的客户端发放 KL 换源，续传锁定 KL 资源", async (sub) => {
      const plan = require("./downloadFallback/plan") as typeof import("./downloadFallback/plan");
      const { getDownloadSourcePolicy, saveDownloadSourcePolicy } = await import("../../config/downloadSourcePolicy.js");
      const current = getDownloadSourcePolicy();
      const originalSources = (await readStoredMusicSources(db))!;
      const sources = migrateMusicSources({}, { enabledSources: [] });
      sources.sources["kg-lite"] = { enabled: true, trial: false, disabledCapabilities: [], serviceBaseUrl: "https://kl.example.test/" };
      await db.transaction(tx => writeMusicSources(tx, sources));
      invalidateAppConfigCache();
      await saveDownloadSourcePolicy({ rules: { kg: { ...current.rules.kg, enabled: true, sources: ["kg-lite", "kg"] } } });
      const hash = "b".repeat(32);
      const simulatedMatches: typeof plan.resolveFallbackCandidates = async (_bootstrap, item, snapshot) =>
        snapshot.qualities.map(quality => ({
          key: quality.qualityKey, rank: quality.rank, band: quality.band, downgraded: quality.downgraded,
          request: { source: quality.source, id: quality.source === "kg-lite" ? hash : item.songId, variant: "quality" as const, value: quality.value },
        }));
      const match = sub.mock.method(plan, "resolveFallbackCandidates", simulatedMatches);
      stub.mock.mockImplementation(async input => input.source === "kg-lite"
        ? { status: 200, probed: true, effectiveQuality: "kg-lite:128", body: {
          status: 1, priv_status: 1, timeLength: 198, url: ["https://music.kugou.com/kl.mp3"], bitRate: 128000,
        } }
        : { status: 200, probed: true, body: { data: { url: ["https://music.kugou.com/kg.mp3"] } } });

      const guest = (name: string) => ({ ...caller, deviceIdentity: { ...caller.deviceIdentity, deviceId: name, fingerprint: name } });
      const kl = guest("v3-kl-client");
      const legacy = guest("v3-old-client");
      try {
        assert.equal((await prepareMusicDownloads(legacy, request, 3)).allowed, true);
        assert.equal((await getPreparedDownloadLink(legacy, null, linkRequest, () => false, undefined, 3)).download?.actualSource, "kg");
        assert.equal((await prepareMusicDownloads(kl, { ...request, supportsKgLiteFallback: true }, 3)).allowed, true);
        const first = await getPreparedDownloadLink(kl, null, linkRequest, () => false, undefined, 3);
        assert.equal(first.download?.originSource, "kg");
        assert.equal(first.download?.actualSource, "kg-lite");
        assert.equal(first.download?.actualSongId, hash);
        assert.equal(first.download?.actualQualityKey, "kg-lite:128");
        const retry = await getPreparedDownloadLink(kl, null, linkRequest, () => false, undefined, 3);
        assert.equal(retry.download?.resourceIdentity, first.download?.resourceIdentity);
        assert.equal(match.mock.callCount(), 2);
      } finally {
        await saveDownloadSourcePolicy({ rules: current.rules });
        await db.transaction(tx => writeMusicSources(tx, originalSources));
        invalidateAppConfigCache();
      }
    });

    await t.test("关闭探测时 WY 下载跳过完整音频与媒体探测并直接发放链接", async () => {
      const batchesBefore = (await db.query("SELECT id FROM song_download_batches", [])).length;
      const wySources = migrateMusicSources({}, { enabledSources: [] });
      wySources.sources.wy.enabled = true;
      wySources.linkCache!.probeEnabled = false;
      await db.transaction(tx => writeMusicSources(tx, wySources));
      invalidateAppConfigCache();

      const mp3Url = "https://m801.music.126.net/fallback.mp3";
      stub.mock.mockImplementation(async () => ({
        status: 200,
        body: {
          code: 200,
          data: [{ url: mp3Url, code: 200, level: "standard", br: 128000, time: 30_000, freeTrialInfo: { start: 0, end: 30 } }],
        },
        probed: false,
      }));

      const wyCaller = {
        deviceIdentity: { kind: "android" as const, deviceId: "wy-probe-off-device", fingerprint: "wy-probe-off" },
        user: null,
        clientIp: "127.0.0.1",
      };
      const wyBatchId = "wy-batch-probe-off";
      const wyTaskId = "wy-task-probe-off";
      const wyPrepared = await prepareMusicDownloads(wyCaller, {
        clientBatchId: wyBatchId,
        platform: "android",
        items: [{
          taskId: wyTaskId,
          source: "wy",
          songId: "534542079",
          name: "测试曲目",
          singer: "测试歌手",
          album: "",
          cover: "",
          durationMs: 240_000,
          qualityKey: "wy-level:jymaster",
        }],
      });
      assert.equal(wyPrepared.allowed, true);
      const dl = await getPreparedDownloadLink(wyCaller, "wy", { clientBatchId: wyBatchId, taskId: wyTaskId });
      assert.equal(dl.status, 200);
      assert.equal(dl.quality, "wy-level:standard");
      assert.equal((await db.query("SELECT id FROM song_download_batches", [])).length, batchesBefore + 1);
    });
    await t.test("设备与账号双配额、额外次数豁免及单日硬上限",async()=>{
      await configManager.set("songDownload.deviceQuotaLimits",{daily:2,weekly:10,monthly:20,total:null});
      await configManager.set("songDownload.standardDailyLimit",2);
      await configManager.set("songDownload.dailyHardLimit",4);
      const a=await createUser({email:"multi-a@example.test",username:"multi_a",passwordHash:"test"});
      const b=await createUser({email:"multi-b@example.test",username:"multi_b",passwordHash:"test"});
      const shared={kind:"android" as const,deviceId:"multi-device",fingerprint:"multi-fingerprint"};
      const first={deviceIdentity:shared,user:toPublicUser(a),clientIp:"192.0.2.1"};
      const second={...first,user:toPublicUser(b)};
      const clean={...first,deviceIdentity:{...shared,deviceId:"clean-device",fingerprint:"clean-fingerprint"}};
      stub.mock.mockImplementation(async()=>({status:200,body:{data:{url:["https://music.kugou.com/test.mp3"]}},probed:true}));
      assert.equal((await prepareMusicDownloads(first,request)).allowed,true);
      await Promise.all([getPreparedDownloadLink(first,"kg",linkRequest),getPreparedDownloadLink(first,"kg",linkRequest)]);
      assert.equal((await getDeviceDownloadQuota(shared,await getDownloadQuotaSnapshot("user",a.id))).daily.used,2);
      assert.equal((await prepareMusicDownloads(second,request)).allowed,false);
      assert.equal((await prepareMusicDownloads(clean,request)).allowed,false);
      assert.equal((await prepareMusicDownloads({...second,deviceIdentity:{...shared,deviceId:"recreated-device"}},request)).allowed,false);
      await db.transaction(tx=>adjustExtraQuotaInTx(tx,{subjectType:"user",subjectKey:b.id,delta:5,sourceType:"admin_adjust"}));
      assert.equal((await prepareMusicDownloads(second,request)).allowed,true);
      await Promise.all([getPreparedDownloadLink(second,"kg",linkRequest),getPreparedDownloadLink(second,"kg",linkRequest)]);
      const quota=await getDeviceDownloadQuota(shared,await getDownloadQuotaSnapshot("user",a.id));
      assert.equal(quota.daily.used,2);
      assert.equal(quota.dailyHardLimit.used,4);
      assert.equal((await getDownloadQuotaSnapshot("user",b.id)).extraRemaining,3);
      assert.equal((await prepareMusicDownloads(second,request)).reason,"DAILY_DOWNLOAD_LIMIT_EXCEEDED");
      await assert.rejects(getPreparedDownloadLink(second,"kg",linkRequest),MusicDownloadQuotaError);
      assert.equal((await getDeviceDownloadQuota(shared,await getDownloadQuotaSnapshot("user",a.id),db,Date.now()+86400000)).daily.used,0);
    });

    await t.test("设备动态跟随当前有效档位，VIP 升降级、独立覆盖、游客、跨账号并发与后台配置",async()=>{
      const policy=await getAdminTierPolicies();
      const next=await saveAdminTierPolicies({...policy,device:null,guest:{daily:2,weekly:20,monthly:40,total:100},standard:{daily:10,weekly:100,monthly:1000,total:null},dailyHardLimit:100,vipTiers:[{level:1,name:"VIP1",daily:30,weekly:300,monthly:3000,total:null,batchLimit:100}]});
      assert.equal(next.device,null);
      const a=await createUser({email:"vip-dynamic-a@example.test",username:"vip_dynamic_a",passwordHash:"test"});
      const b=await createUser({email:"vip-dynamic-b@example.test",username:"vip_dynamic_b",passwordHash:"test"});
      const c=await createUser({email:"vip-dynamic-c@example.test",username:"vip_dynamic_c",passwordHash:"test"});
      const shared={kind:"android" as const,deviceId:"vip-dynamic-device",fingerprint:"vip-dynamic-fingerprint"};
      const first={deviceIdentity:shared,user:toPublicUser(a),clientIp:"192.0.2.1"};
      const second={...first,user:toPublicUser(b)};
      const third={...first,user:toPublicUser(c)};
      const guest={...first,user:null};
      stub.mock.mockImplementation(async()=>({status:200,body:{data:{url:["https://music.kugou.com/test.mp3"]}},probed:true}));
      assert.equal((await queryCurrentSongDownloadQuota(guest)).deviceQuota?.daily.limit,2);
      assert.equal((await queryCurrentSongDownloadQuota(first)).deviceQuota?.daily.limit,10);
      assert.equal((await prepareMusicDownloads(first,request)).allowed,true);
      for(let i=0;i<10;i++) await getPreparedDownloadLink(first,"kg",linkRequest);
      assert.equal((await prepareMusicDownloads(second,request)).allowed,false);
      await db.execute("UPDATE users SET vip_enabled=1,vip_expires_at=?,vip_level=1 WHERE id=?",[Date.now()+86400000,a.id]);
      const upgraded=await queryCurrentSongDownloadQuota(first); // 故意复用升级前的 caller，实际权益必须从 DB 读取
      assert.equal(upgraded.deviceQuota?.daily.limit,30);
      assert.equal(upgraded.deviceQuota?.daily.used,10);
      assert.equal(upgraded.deviceQuota?.daily.remaining,20);
      assert.equal(upgraded.daily.remaining,20);
      assert.equal(upgraded.deviceQuota?.weekly.limit,300);
      assert.equal(upgraded.deviceQuota?.monthly.limit,3000);
      for(let i=0;i<19;i++) await getPreparedDownloadLink(first,"kg",linkRequest);
      await db.execute("UPDATE users SET vip_enabled=1,vip_expires_at=?,vip_level=1 WHERE id=?",[Date.now()+86400000,b.id]);
      assert.equal((await prepareMusicDownloads(second,request)).allowed,true);
      const parallel=await Promise.allSettled([getPreparedDownloadLink(first,"kg",linkRequest),getPreparedDownloadLink(second,"kg",linkRequest)]);
      assert.equal(parallel.filter(r=>r.status==="fulfilled").length,1);
      assert.equal((await queryCurrentSongDownloadQuota(second)).deviceQuota?.daily.used,30);
      assert.equal((await prepareMusicDownloads(second,request)).allowed,false);
      const ordinary=await queryCurrentSongDownloadQuota(third);
      assert.equal(ordinary.deviceQuota?.daily.limit,10);
      assert.equal(ordinary.deviceQuota?.daily.used,30);
      assert.equal(ordinary.deviceQuota?.daily.remaining,0);
      assert.equal((await prepareMusicDownloads(third,request)).allowed,false);
      assert.equal((await prepareMusicDownloads(guest,request)).allowed,false);
      await db.execute("UPDATE users SET vip_expires_at=? WHERE id=?",[Date.now()-1,b.id]);
      assert.equal((await queryCurrentSongDownloadQuota(second)).deviceQuota?.daily.limit,10);
      await db.transaction(tx=>adjustExtraQuotaInTx(tx,{subjectType:"user",subjectKey:c.id,delta:2,sourceType:"admin_adjust"}));
      assert.equal((await prepareMusicDownloads(third,request)).allowed,true);
      await getPreparedDownloadLink(third,"kg",linkRequest);
      assert.equal((await queryCurrentSongDownloadQuota(third)).deviceQuota?.daily.used,30);
      assert.equal((await queryCurrentSongDownloadQuota(third)).deviceQuota?.dailyHardLimit.used,31);
      // 账号独立配置优先于普通/VIP；固定设备模式优先于账号上限，但不改变设备历史用量。
      await db.execute("UPDATE song_download_quota_states SET override_enabled=1,daily_limit=40,weekly_limit=400,monthly_limit=4000,total_limit=NULL WHERE subject_type='user' AND subject_key=?",[c.id]);
      assert.equal((await queryCurrentSongDownloadQuota(third)).deviceQuota?.daily.limit,40);
      assert.equal((await queryCurrentSongDownloadQuota(third)).deviceQuota?.daily.remaining,10);
      const fixed=await saveAdminTierPolicies({...next,device:{daily:12,weekly:120,monthly:1200,total:null}});
      assert.equal(fixed.device?.daily,12);
      assert.equal((await queryCurrentSongDownloadQuota(third)).deviceQuota?.daily.limit,12);
      assert.equal((await queryCurrentSongDownloadQuota(third)).deviceQuota?.daily.used,30);
      assert.equal((await saveAdminTierPolicies({...fixed,device:null})).device,null);
      assert.equal((await queryCurrentSongDownloadQuota(third)).deviceQuota?.daily.limit,40);
    });
  } finally {
    invalidateAppConfigCache();
    await db.close();
    for (const suffix of ["", "-wal", "-shm"]) rmSync(filename + suffix, { force: true });
  }
});

test("媒体链接协议校验放开域名与端口限制", () => {
  assert.ok(trustedMusicMediaUrl("https://cdn.example.com/a", "kg"));
  assert.ok(trustedMusicMediaUrl("http://127.0.0.1:8080/a", "kg"));
  assert.equal(trustedMusicMediaUrl("ftp://cdn.example.com/a", "kg"), undefined);
  assert.equal(trustedMusicMediaUrl("not-a-url", "kg"), undefined);
});

test("WY 完整音频判断不被 resConsumable 误杀，仍拒绝试听与短音频", () => {
  const url = "https://m801.music.126.net/full.mp3";
  assert.equal(
    fullMusicMediaUrl("wy", {
      code: 200,
      data: [{ url, code: 200, time: 240_000, freeTrialPrivilege: { resConsumable: true } }],
    }, url, 240_000),
    url,
  );
  assert.equal(
    fullMusicMediaUrl("wy", {
      code: 200,
      data: [{ url, code: 200, time: 240_000, freeTrialInfo: { start: 0, end: 30 } }],
    }, url, 240_000),
    undefined,
  );
  assert.equal(
    fullMusicMediaUrl("wy", {
      code: 200,
      data: [{ url, code: 200, time: 30_000, freeTrialPrivilege: { resConsumable: false } }],
    }, url, 240_000),
    undefined,
  );
});
