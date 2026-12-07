import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { rmSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import { migrateMusicSources } from "../../config/musicSources";
import { initializeDatabase } from "../../db/appDb";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { writeMusicSources } from "../../db/system/musicSourcesStore";
import { saveAppConfigSections } from "../../db/system/systemConfigStore";
import { parseLinkRequest } from "./adapter";
import { getPreparedDownloadLink, prepareMusicDownloads } from "./downloads";
import {
  clearQqDetailCacheForTests,
  enrichQqRequest,
  parseQqLinkResponse,
  QQ_QUALITY_PRESETS,
  QQ_STREAM_CDN_BASE,
  scrubQqBody,
  scrubQqMediaUrl,
} from "./qq";
import type * as LinkService from "./service";

test("QQ 17 档预设、请求校验、响应解析与脱敏", () => {
  assert.equal(QQ_QUALITY_PRESETS.length, 17);
  assert.equal(QQ_QUALITY_PRESETS.find(p => p.value === "standard")?.fileType, 13);
  assert.equal(QQ_QUALITY_PRESETS.find(p => p.value === "dolby")?.rank, -1);
  assert.equal(QQ_QUALITY_PRESETS.find(p => p.value === "master")?.rank, 10);

  const parsedReq = parseLinkRequest("qq", "001yS0N33yPm1B", "standard", "quality", {
    extra: {
      songmid: "001yS0N33yPm1B",
      media_mid: "002MX8Ea4e5RDS",
      song_type: "1",
      song_id: "4835784",
      album_mid: "002qcJuX3lO3EZ",
      cookie: "should-strip",
    },
  });
  assert.deepEqual(parsedReq.extra, {
    songmid: "001yS0N33yPm1B",
    media_mid: "002MX8Ea4e5RDS",
    song_type: "1",
    song_id: "4835784",
    album_mid: "002qcJuX3lO3EZ",
  });
  assert.equal(parseLinkRequest("qq", "4835784", undefined, "quality").id, "4835784");
  assert.throws(() => parseLinkRequest("qq", "001yS0N33yPm1B", "unknown_tier", "quality"));
  assert.throws(() => parseLinkRequest("qq", "../bad", "standard", "quality"));

  const now = 1_800_000_000_000;
  const okParsed = parseQqLinkResponse(200, {
    code: 0,
    msg: "ok",
    data: {
      expiration: 7200,
      data: [{
        mid: "001yS0N33yPm1B",
        filename: "M500002MX8Ea4e5RDS.mp3",
        purl: "M500002MX8Ea4e5RDS.mp3?guid=1&vkey=SECRET_VKEY&uin=0&fromtag=66",
        vkey: "SECRET_VKEY",
        ekey: "",
        result: 0,
      }],
    },
  }, "001yS0N33yPm1B", "standard", now);
  assert.equal(okParsed.ok, true);
  if (okParsed.ok) {
    assert.equal(okParsed.link.url, `${QQ_STREAM_CDN_BASE}M500002MX8Ea4e5RDS.mp3?guid=1&vkey=SECRET_VKEY&uin=0&fromtag=66`);
    assert.equal(okParsed.link.expiresAt, now + 7_200_000);
    assert.equal(scrubQqMediaUrl(okParsed.link.url), `${QQ_STREAM_CDN_BASE}M500002MX8Ea4e5RDS.mp3?guid=1&uin=0&fromtag=66`);
  }

  // 内层 104003、mid 不匹配、加密 ekey、前缀不符、试听文件均应拒绝
  const unavail = parseQqLinkResponse(200, {
    code: 0,
    data: { expiration: 7200, data: [{ mid: "001yS0N33yPm1B", filename: "D004002MX8Ea4e5RDS.mp4", purl: "", vkey: "", ekey: "", result: 104003 }] },
  }, "001yS0N33yPm1B", "dolby");
  assert.equal(unavail.ok, false);
  if (!unavail.ok) assert.equal(unavail.upstreamResult, 104003);

  assert.equal(parseQqLinkResponse(200, {
    code: 0,
    data: { expiration: 7200, data: [{ mid: "OTHER_MID", filename: "M500.mp3", purl: "M500.mp3?vkey=k", vkey: "k", ekey: "", result: 0 }] },
  }, "001yS0N33yPm1B", "standard").ok, false);

  assert.equal(parseQqLinkResponse(200, {
    code: 0,
    data: { expiration: 7200, data: [{ mid: "001yS0N33yPm1B", filename: "F0M0.mflac", purl: "F0M0.mflac?vkey=k", vkey: "k", ekey: "ENCRYPTED", result: 0 }] },
  }, "001yS0N33yPm1B", "lossless").ok, false);

  assert.equal(parseQqLinkResponse(200, {
    code: 0,
    data: { expiration: 7200, data: [{ mid: "001yS0N33yPm1B", filename: "M500.mp3", purl: "M500.mp3?vkey=k", vkey: "k", ekey: "", result: 0 }] },
  }, "001yS0N33yPm1B", "high").ok, false);

  const scrubbed = JSON.stringify(scrubQqBody({
    code: 0,
    data: { data: [{ purl: "M500.mp3?vkey=TOPSECRET", vkey: "TOPSECRET", ekey: "ENCSECRET" }] },
  }));
  assert.equal(scrubbed.includes("TOPSECRET"), false);
  assert.equal(scrubbed.includes("ENCSECRET"), false);
});

test("QQ 详情兜底缓存仅在缓存未命中时触发，且跳过 CDN 媒体探测", async t => {
  clearQqDetailCacheForTests();
  const filename = path.resolve("data", `music-link-qq-${randomUUID()}.db`);
  const prevCredKey = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "f".repeat(64);
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = filename;
  const db = await initializeDatabase();
  try {
    const sources = migrateMusicSources({ msBaseUrl: "https://gateway.partialy.cn/music-service/" }, { enabledSources: ["qq"] });
    sources.serviceBaseUrl = "https://gateway.partialy.cn/music-service/";
    sources.sources.qq.enabled = true;
    await db.transaction(tx => writeMusicSources(tx, sources));
    await saveAppConfigSections({ bootstrap: { gatewaySign: { secret: "test-secret", as: "yixivip" } } });

    const credStore = new MusicCredentialStore(db);
    const credId = await credStore.create({ source: "qq", name: "QQ 测试号", cookie: "uin=123456; qm_keyst=test-key-123", priority: 1 });

    const cdnHost = new URL(QQ_STREAM_CDN_BASE).hostname;
    const calls: Array<{ url: string; method: string; cookie: string | null }> = [];
    t.mock.method(globalThis, "fetch", async (input: string | URL | Request, init?: RequestInit) => {
      const url = new URL(typeof input === "string" ? input : input instanceof URL ? input.href : input.url);
      // 严禁向 QQ CDN 发起 Range 探测请求
      assert.notEqual(url.hostname, cdnHost);
      assert.equal(url.searchParams.get("res-dec"), null);
      const headers = new Headers(init?.headers);
      assert.equal(headers.get("res-dec"), "1");
      calls.push({ url: url.pathname + url.search, method: init?.method ?? "GET", cookie: headers.get("Cookie") });
      if (url.pathname.endsWith("/qq/song/001yS0N33yPm1B/detail")) {
        return Response.json({
          code: 0,
          msg: "ok",
          data: { track: { id: 4835784, mid: "001yS0N33yPm1B", type: 0, file: { media_mid: "002MX8Ea4e5RDS" } } },
        });
      }
      if (url.pathname.endsWith("/qq/song/001yS0N33yPm1B/url")) {
        assert.equal(url.searchParams.get("file_type"), "13");
        assert.equal(url.searchParams.get("media_mid"), "002MX8Ea4e5RDS");
        assert.equal(url.searchParams.get("song_type"), "0");
        assert.equal(init?.body, undefined);
        return Response.json({
          code: 0,
          msg: "ok",
          data: {
            expiration: 7200,
            data: [{
              mid: "001yS0N33yPm1B",
              filename: "M500002MX8Ea4e5RDS.mp3",
              purl: "M500002MX8Ea4e5RDS.mp3?vkey=LIVE_VKEY",
              vkey: "LIVE_VKEY",
              ekey: "",
              result: 0,
            }],
          },
        });
      }
      throw new Error("Unexpected URL: " + url.href);
    });

    const service = require("./service") as typeof LinkService;
    // 1. 缺元数据首次请求：先查缓存未命中 -> 查 detail -> GET url -> 返回标准协议
    const first = await service.resolveMusicLink({ source: "qq", variant: "quality", id: "001yS0N33yPm1B", value: "standard" }, "play");
    assert.equal(first.status, 200);
    assert.equal(first.credentialId, credId);
    assert.deepEqual(first.body, {
      code: 0,
      msg: "OK",
      data: `${QQ_STREAM_CDN_BASE}M500002MX8Ea4e5RDS.mp3?vkey=LIVE_VKEY`,
      success: true,
    });
    assert.equal(calls.length, 2);
    assert.ok(calls[0]?.url.startsWith("/music-service/qq/song/001yS0N33yPm1B/detail"));
    assert.ok(calls[1]?.url.startsWith("/music-service/qq/song/001yS0N33yPm1B/url"));
    assert.equal(calls[1]?.cookie, "uin=123456; qm_keyst=test-key-123");

    // 2. 新版客户端带完整元数据再次请求同一曲目+音质：命中固定缓存键，0 次上游请求
    const second = await service.resolveMusicLink({
      source: "qq",
      variant: "quality",
      id: "001yS0N33yPm1B",
      value: "standard",
      extra: { songmid: "001yS0N33yPm1B", media_mid: "002MX8Ea4e5RDS", song_type: "0" },
    }, "play");
    assert.equal(second.status, 200);
    assert.equal(calls.length, 2);

    // 3. 下载预检与取链（跳过 CDN 探测，正常扣次）
    const caller = {
      deviceIdentity: { kind: "android" as const, deviceId: "qq-download-device", fingerprint: "fp-qq" },
      user: null,
      clientIp: "127.0.0.1",
    };
    const prep = await prepareMusicDownloads(caller, {
      clientBatchId: "qq-batch-001",
      platform: "android",
      items: [{
        taskId: "qq-task-001",
        source: "qq",
        songId: "001yS0N33yPm1B",
        name: "海阔天空",
        singer: "BEYOND",
        album: "乐与怒",
        cover: "",
        qualityKey: "qq:standard",
        extra: { songmid: "001yS0N33yPm1B", media_mid: "002MX8Ea4e5RDS", song_type: "0" },
      }],
    });
    assert.equal(prep.allowed, true);
    const dl = await getPreparedDownloadLink(caller, "qq", { clientBatchId: "qq-batch-001", taskId: "qq-task-001" });
    assert.equal(dl.status, 200);
    assert.equal(dl.quality, "qq:standard");
    assert.equal(calls.length, 2);

    // 4. enrichQqRequest 直接验证
    const enriched = await enrichQqRequest(
      { source: "qq", variant: "quality", id: "001yS0N33yPm1B", value: "standard" },
      { version: "1", updatedAt: 0, endpoints: { msBaseUrl: "https://gateway.partialy.cn/music-service/" }, musicService: { enabledSources: ["qq"] }, gatewaySign: { secret: "test-secret", as: "yixivip" } },
      { secret: "test-secret", as: "yixivip" },
    );
    assert.equal(enriched.extra?.media_mid, "002MX8Ea4e5RDS");
  } finally {
    await db.close();
    if (prevCredKey === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = prevCredKey;
    for (const suffix of ["", "-wal", "-shm"]) rmSync(filename + suffix, { force: true });
  }
});
