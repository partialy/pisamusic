import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { rmSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import { MUSIC_QUALITY_CATALOG } from "../../config/musicQualityCatalog";
import { migrateMusicSources } from "../../config/musicSources";
import { initializeDatabase } from "../../db/appDb";
import { readKgRegistration } from "../../db/kgRegistrationStore";
import { writeMusicSources } from "../../db/system/musicSourcesStore";
import { saveAppConfigSections } from "../../db/system/systemConfigStore";
import { invalidateAppConfigCache } from "../appConfigCache";
import { parseLinkRequest } from "./adapter";
import { clearLocalMusicLinks, snapshotLocalMusicLinks } from "./cache";
import { getPreparedDownloadLink, prepareMusicDownloads } from "./downloads";
import { queryCurrentSongDownloadQuota } from "../songDownloadService";
import { fullMusicMediaUrl } from "./fullMedia";
import {
  bumpKgLiteRuntimeRevision,
  classifyKgLiteFailure,
  detectKgLiteActualQuality,
  extractKgLiteMediaUrl,
  isKgLiteFullMedia,
  planKgLiteCandidates,
  resolveKgLiteAllowedTiers,
  resolveKgLiteLink,
} from "./kgLite";
import { clearKgLitePrivilegeCacheForTests, mapKgLitePrivilegeResponse, queryKgLiteQualities } from "./kgLitePrivilege";
import { clearKgDfidMemoryCache, resolveKgDfid } from "./kgRegistration";
import { extractMediaUrl } from "./service";

const SAMPLE_HASH = "DD6CDE3EBB5F9EFF635F0CD431AE5A3A";
const FREE_HASH = "884F13CFF4F49C9D6327A1DFDF880573";
const VIP_HASH = "8909E1809908CD8E3BF6CF85D98B93F0";
const TEST_MEDIA_URL = "http://cdn.example.test/free-128.mp3";
const TEST_BACKUP_URL = "http://backup.example.test/free-128.mp3";

// 基于本地实测脱敏结构构造最小基准样本
const FIXTURE_FREE_128 = {
  status: 1,
  priv_status: 1,
  extName: "mp3",
  bitRate: 128000,
  fileSize: 3179554,
  timeLength: 198,
  q: 0,
  url: [TEST_MEDIA_URL, TEST_BACKUP_URL],
  backupUrl: [TEST_BACKUP_URL],
};

const FIXTURE_SILENT_DOWNGRADE_320 = {
  ...FIXTURE_FREE_128,
  is_hash_backup: 1,
};

const FIXTURE_STATUS_2_REJECT = {
  status: 2,
  priv_status: 0,
  fail_process: ["pkg", "buy"],
  hash_offset: { start_byte: 0, end_ms: 60000, end_byte: 960277, file_type: 0, start_ms: 0 },
  tracker_through: { musicpack_advance: 0 },
};

const FIXTURE_PAID_REJECT = {
  status: 2,
  priv_status: 0,
  fail_process: ["pkg", "buy"],
  hash_offset: { start_byte: 0, end_ms: 60000, end_byte: 960115, file_type: 0, start_ms: 0 },
  tracker_through: { musicpack_advance: 1 },
};

const FIXTURE_STATUS_3_NO_EXTRA = {
  status: 3,
  priv_status: 0,
  fail_process: [],
  tracker_through: { musicpack_advance: 0 },
};

const FIXTURE_VERIFY_20028 = {
  errcode: 20028,
  status: 0,
  error: "本次请求需要验证",
};

const FIXTURE_HASH_NOT_FOUND_35104 = {
  quality_degradable: 1,
  error_code: 35104,
  status: 0,
  error: "Hash not found",
};

const FIXTURE_PRIV_CONFLICT_VIP = {
  status: 1,
  error_code: 0,
  quality_vip: [{
    hash: VIP_HASH,
    qualities: [
      { quality: "128", exists: true, status: 0, fail_process: 12, need_vip: true, obtainable: true, free_listen: true, require_vip_type: "", bitrate: 128, extname: "ogg", size: 2532271 },
      { quality: "320", exists: true, status: 0, fail_process: 12, need_vip: true, obtainable: false, free_listen: false, require_vip_type: "concept", bitrate: 320, extname: "ogg", size: 8990532 },
      { quality: "flac", exists: false, status: 0, fail_process: 0, need_vip: false, obtainable: false, free_listen: false, require_vip_type: "" },
    ],
  }],
};

const FIXTURE_PRIV_MOZART = {
  status: 1,
  error_code: 0,
  quality_vip: [{
    hash: SAMPLE_HASH,
    qualities: [
      { quality: "128", exists: true, status: 1, fail_process: 0, need_vip: true, obtainable: true, free_listen: true, require_vip_type: "", bitrate: 128, extname: "ogg", size: 8861090 },
      { quality: "320", exists: true, status: 0, fail_process: 12, need_vip: true, obtainable: false, free_listen: false, require_vip_type: "concept", bitrate: 320, extname: "ogg", size: 32000000 },
      { quality: "flac", exists: true, status: 0, fail_process: 12, need_vip: true, obtainable: false, free_listen: false, require_vip_type: "concept", bitrate: 900, extname: "flac", size: 90000000 },
      { quality: "high", exists: false, status: 0, fail_process: 0, need_vip: false, obtainable: false, free_listen: false, require_vip_type: "" },
      { quality: "viper_atmos", exists: false, status: 0, fail_process: 0, need_vip: false, obtainable: false, free_listen: false, require_vip_type: "" },
      { quality: "viper_clear", exists: false, status: 0, fail_process: 0, need_vip: false, obtainable: false, free_listen: false, require_vip_type: "" },
    ],
  }],
};

test("kg-lite 请求解析、白名单音质、extra 与 durationMs 校验", () => {
  const req = parseLinkRequest("kg-lite", SAMPLE_HASH, "320", "quality", {
    allowFallback: false,
    durationMs: 198000,
    extra: { album_id: "13087085", album_audio_id: 123457420, cookie: "drop-me" },
  });
  assert.equal(req.id, SAMPLE_HASH.toLowerCase());
  assert.equal(req.value, "320");
  assert.equal(req.allowFallback, false);
  assert.equal(req.durationMs, 198000);
  assert.deepEqual(req.extra, { album_id: "13087085", album_audio_id: "123457420" });

  assert.equal(parseLinkRequest("kg-lite", SAMPLE_HASH, undefined, "quality").value, "");
  assert.throws(() => parseLinkRequest("kg-lite", SAMPLE_HASH, "invalid", "quality"));
  assert.throws(() => parseLinkRequest("kg-lite", SAMPLE_HASH, "unknown_tier", "quality"));
  for (const q of ["viper_tape", "viper_hifi", "dolby", "multichannel", "acappella", "super"]) {
    assert.equal(parseLinkRequest("kg-lite", SAMPLE_HASH, q, "quality").value, q);
  }
  assert.throws(() => parseLinkRequest("kg-lite", "not-a-hash", "128", "quality"));
  assert.throws(() => parseLinkRequest("kg-lite", SAMPLE_HASH, "128", "quality", { durationMs: -10 }));
  assert.throws(() => parseLinkRequest("kg-lite", SAMPLE_HASH, "128", "quality", { allowFallback: "yes" }));
});

test("kg-lite 成功体、拒绝体、静默降档与试听/截短判定", () => {
  assert.equal(extractMediaUrl("kg-lite", FIXTURE_FREE_128), TEST_MEDIA_URL);
  assert.equal(extractKgLiteMediaUrl(FIXTURE_STATUS_2_REJECT), undefined);
  assert.equal(extractKgLiteMediaUrl(FIXTURE_STATUS_3_NO_EXTRA), undefined);
  assert.equal(extractKgLiteMediaUrl(FIXTURE_VERIFY_20028), undefined);
  assert.equal(extractKgLiteMediaUrl({ ...FIXTURE_FREE_128, priv_status: 0 }), undefined);
  assert.equal(extractKgLiteMediaUrl({ ...FIXTURE_FREE_128, errcode: 20028 }), undefined);

  assert.equal(detectKgLiteActualQuality("320", FIXTURE_SILENT_DOWNGRADE_320), "128");
  assert.equal(detectKgLiteActualQuality("flac", FIXTURE_SILENT_DOWNGRADE_320), "128");
  assert.equal(detectKgLiteActualQuality("128", FIXTURE_FREE_128), "128");
  assert.equal(detectKgLiteActualQuality("320", { ...FIXTURE_FREE_128, bitRate: 320000 }), "320");
  assert.equal(detectKgLiteActualQuality("flac", { ...FIXTURE_FREE_128, bitRate: 930000, extName: "flac" }), "flac");

  assert.equal(isKgLiteFullMedia(FIXTURE_FREE_128, TEST_MEDIA_URL, 198_000), true);
  assert.equal(fullMusicMediaUrl("kg-lite", FIXTURE_FREE_128, TEST_MEDIA_URL, 400_000), undefined);
  assert.equal(isKgLiteFullMedia({ ...FIXTURE_FREE_128, is_preview: true }, TEST_MEDIA_URL, 198_000), false);
  assert.equal(isKgLiteFullMedia({ ...FIXTURE_FREE_128, hash_offset: { end_ms: 60000 } }, TEST_MEDIA_URL, 198_000), false);

  assert.equal(classifyKgLiteFailure(502, FIXTURE_VERIFY_20028).stopFallback, true);
  assert.equal(classifyKgLiteFailure(502, FIXTURE_HASH_NOT_FOUND_35104).stopFallback, true);
  assert.equal(classifyKgLiteFailure(200, FIXTURE_STATUS_3_NO_EXTRA).stopFallback, true);
  assert.equal(classifyKgLiteFailure(200, FIXTURE_PAID_REJECT).stopFallback, true);
  assert.equal(classifyKgLiteFailure(200, FIXTURE_STATUS_2_REJECT).stopFallback, false);
});

test("kg-lite /privilege/lite 原始与派生冲突修正为 locked，四态映射准确", () => {
  const catalog = MUSIC_QUALITY_CATALOG["kg-lite"];
  const allAllowed = new Set(catalog.map(t => t.value));

  const conflict = mapKgLitePrivilegeResponse(VIP_HASH, FIXTURE_PRIV_CONFLICT_VIP, catalog, allAllowed);
  const byValue = new Map(conflict.qualities.map(item => [item.value, item]));
  assert.equal(byValue.get("128")?.state, "locked");
  assert.equal(byValue.get("128")?.rawStatus, 0);
  assert.equal(byValue.get("128")?.failProcess, 12);
  assert.equal(byValue.get("320")?.state, "locked");
  assert.equal(byValue.get("flac")?.state, "missing");
  assert.equal(byValue.get("high")?.state, "unknown");

  const mozart = mapKgLitePrivilegeResponse(SAMPLE_HASH, FIXTURE_PRIV_MOZART, catalog, new Set(["128"]));
  const mMap = new Map(mozart.qualities.map(item => [item.value, item]));
  assert.equal(mMap.get("128")?.state, "available");
  assert.equal(mMap.get("320")?.state, "locked");
  assert.equal(mMap.get("high")?.state, "missing");

  const allowedLowest = resolveKgLiteAllowedTiers(false, { nonVipQualityCount: 5, lowestQualityRouteEnabled: true, wyRealIp: "" }, catalog);
  assert.deepEqual(allowedLowest.map(t => t.value), ["128"]);
  assert.deepEqual(planKgLiteCandidates("flac", true, catalog).candidates.map(t => t.value), ["flac", "320", "128"]);
  assert.deepEqual(planKgLiteCandidates("flac", false, catalog).candidates.map(t => t.value), ["flac"]);
});

test("kg-lite 独立取链、权限缓存及下载预检、降档和续传", async () => {
  const filename = path.resolve("data", `kg-lite-test-${randomUUID()}.db`);
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = filename;
  const db = await initializeDatabase();
  clearLocalMusicLinks();
  clearKgDfidMemoryCache();
  clearKgLitePrivilegeCacheForTests();
  try {
    const sources = migrateMusicSources({ msBaseUrl: "https://gateway.example.test/music-service/" }, { enabledSources: [] });
    sources.sources["kg-lite"].enabled = true;
    sources.sources["kg-lite"].serviceBaseUrl = "https://gateway.example.test/kg-lite-service/";
    sources.linkCache!.probeEnabled = false;
    await db.transaction(tx => writeMusicSources(tx, sources));
    await saveAppConfigSections({ bootstrap: { gatewaySign: { secret: "test-secret", as: "test-as" } } });
    invalidateAppConfigCache();

    // 1. 验证 kg 与 kg-lite 的 DFID 独立落库，互不覆盖
    const kgDfid = await resolveKgDfid(
      new URL("https://gateway.example.test/kg-service/register/dev"),
      { secret: "test-secret", as: "test-as" },
      async () => ({ status: 200, body: { status: 1, error_code: 0, data: { dfid: "kgStdDfid123456789012345" } } }),
      "kg",
    );
    const liteDfid = await resolveKgDfid(
      new URL("https://gateway.example.test/kg-lite-service/register/dev"),
      { secret: "test-secret", as: "test-as" },
      async () => ({ status: 200, body: { status: 1, error_code: 0, data: { dfid: "kgLiteDfid12345678901234" } } }),
      "kg-lite",
    );
    assert.equal(kgDfid, "kgStdDfid123456789012345");
    assert.equal(liteDfid, "kgLiteDfid12345678901234");
    assert.equal((await readKgRegistration("kg") as { dfid?: string })?.dfid, "kgStdDfid123456789012345");
    assert.equal((await readKgRegistration("kg-lite") as { dfid?: string })?.dfid, "kgLiteDfid12345678901234");

    // 2. 验证静默降档与 allowFallback 语义，以及 Cookie + x-apicache-bypass 传递
    const calls: Array<{ url: string; cookie: string | null; bypass: string | null }> = [];
    const fetcher: typeof fetch = async (input, init) => {
      const url = String(input);
      const headers = new Headers(init?.headers);
      calls.push({ url, cookie: headers.get("Cookie"), bypass: headers.get("x-apicache-bypass") });
      if (url.includes("/song/url")) {
        const parsed = new URL(url);
        const hash = parsed.searchParams.get("hash");
        const quality = parsed.searchParams.get("quality");
        if (hash === FREE_HASH.toLowerCase()) {
          const body = quality === "128" ? FIXTURE_FREE_128 : FIXTURE_SILENT_DOWNGRADE_320;
          return new Response(JSON.stringify(body), { status: 200, headers: { "content-type": "application/json" } });
        }
        if (hash === SAMPLE_HASH.toLowerCase()) {
          const body = quality === "128" ? FIXTURE_FREE_128 : FIXTURE_STATUS_2_REJECT;
          return new Response(JSON.stringify(body), { status: 200, headers: { "content-type": "application/json" } });
        }
        if (hash === VIP_HASH.toLowerCase()) {
          return new Response(JSON.stringify(FIXTURE_PAID_REJECT), { status: 200 });
        }
        return new Response(JSON.stringify(FIXTURE_HASH_NOT_FOUND_35104), { status: 502, headers: { "content-type": "application/json" } });
      }
      if (url.includes("/privilege/lite")) {
        return new Response(JSON.stringify(FIXTURE_PRIV_MOZART), { status: 200, headers: { "content-type": "application/json" } });
      }
      return new Response(JSON.stringify({ status: 1, error_code: 0, data: { dfid: "kgLiteDfid12345678901234" } }), { status: 200 });
    };

    // 2a. allowFallback=false 拒绝静默回落 128
    await assert.rejects(
      resolveKgLiteLink(
        { source: "kg-lite", variant: "quality", id: FREE_HASH.toLowerCase(), value: "320", allowFallback: false, extra: { album_audio_id: "615188888" } },
        true,
        undefined,
        { fetcher },
      ),
      /禁止自动降级/,
    );
    assert.equal(calls.at(-1)?.cookie, "dfid=kgLiteDfid12345678901234");
    assert.equal(calls.at(-1)?.bypass, "1");
    assert.equal(snapshotLocalMusicLinks().length, 0);

    // 2b. allowFallback=true 直接采纳静默回落 128 并按实际档位写缓存，不二次请求 128
    const beforeCalls = calls.length;
    const silentRes = await resolveKgLiteLink(
      { source: "kg-lite", variant: "quality", id: FREE_HASH.toLowerCase(), value: "320", allowFallback: true, durationMs: 198_000, extra: { album_audio_id: "615188888" } },
      true,
      undefined,
      { fetcher },
    );
    assert.equal(silentRes.status, 200);
    assert.equal(silentRes.effectiveQuality, "kg-lite:128");
    assert.equal(calls.length - beforeCalls, 1);
    assert.equal(snapshotLocalMusicLinks().length, 1);
    assert.equal(snapshotLocalMusicLinks()[0]?.entry.effectiveQuality, "kg-lite:128");

    // 2c. 随后请求 128 直接命中刚才按实际档位写入的热缓存
    const hitBefore = calls.length;
    const cached128 = await resolveKgLiteLink(
      { source: "kg-lite", variant: "quality", id: FREE_HASH.toLowerCase(), value: "128", allowFallback: false, extra: { album_audio_id: "615188888" } },
      true,
      undefined,
      { fetcher },
    );
    assert.equal(cached128.effectiveQuality, "kg-lite:128");
    assert.equal(calls.length, hitBefore);

    // 2d. 320 status=2 拒绝后自动降档到 128 成功
    const degradeBefore = calls.length;
    const degraded = await resolveKgLiteLink(
      { source: "kg-lite", variant: "quality", id: SAMPLE_HASH.toLowerCase(), value: "320", allowFallback: true, extra: { album_id: "13087085", album_audio_id: "123457420" } },
      true,
      undefined,
      { fetcher },
    );
    assert.equal(degraded.effectiveQuality, "kg-lite:128");
    assert.equal(calls.length - degradeBefore, 2);

    // 2e. 35104 (含 quality_degradable=1) 立即终止，不降档
    const notFoundBefore = calls.length;
    await assert.rejects(
      resolveKgLiteLink(
        { source: "kg-lite", variant: "quality", id: "0".repeat(32), value: "320", allowFallback: true },
        true,
        undefined,
        { fetcher },
      ),
      /歌曲资源不存在/,
    );
    assert.equal(calls.length - notFoundBefore, 1);

    // 3. 音质代理 60s 缓存与版本变更失效
    const privBefore = calls.length;
    const p1 = await queryKgLiteQualities({ hash: SAMPLE_HASH, album_id: "13087085", album_audio_id: "123457420" }, true, { fetcher, now: 1_000_000 });
    const p2 = await queryKgLiteQualities({ hash: SAMPLE_HASH, album_id: "13087085", album_audio_id: "123457420" }, true, { fetcher, now: 1_010_000 });
    assert.equal(calls.length - privBefore, 1);
    assert.equal(p1.qualities.find(q => q.value === "128")?.state, "available");
    assert.equal(p2.qualities.find(q => q.value === "320")?.state, "locked");

    // 变更版本后清理本地链接缓存与权限缓存
    bumpKgLiteRuntimeRevision();
    assert.equal(snapshotLocalMusicLinks().length, 0);
    await queryKgLiteQualities({ hash: SAMPLE_HASH, album_id: "13087085", album_audio_id: "123457420" }, true, { fetcher, now: 1_015_000 });
    assert.equal(calls.length - privBefore, 2);

    const originalFetch = globalThis.fetch;
    globalThis.fetch = fetcher;
    try {
      for (const protocol of [2, 3] as const) {
        const caller = {
          deviceIdentity: { kind: "android" as const, deviceId: `kg-lite-dev-${protocol}`, fingerprint: `kg-lite-fp-${protocol}` },
          user: null,
          clientIp: "127.0.0.1",
        };
        const request = { clientBatchId: "batch-kg-lite-1", taskId: "task-kg-lite-1" };
        const item = {
          taskId: request.taskId, source: "kg-lite", songId: FREE_HASH, name: "稻香", singer: "周杰伦",
          qualityKey: "kg-lite:320", durationMs: 198_000, extra: { album_audio_id: "615188888" },
        };
        const prepare = { clientBatchId: request.clientBatchId, platform: "android", items: [item] };
        const getLink = (body = request) => getPreparedDownloadLink(
          caller, protocol === 2 ? "kg-lite" : null, body, undefined, undefined, protocol,
        );
        const restricted = { ...request, clientBatchId: "batch-kg-lite-paid" };
        assert.equal((await prepareMusicDownloads(caller, {
          ...prepare, clientBatchId: restricted.clientBatchId, items: [{ ...item, songId: VIP_HASH }],
        }, protocol)).chargedCount, 0);
        await assert.rejects(getLink(restricted));
        assert.equal((await queryCurrentSongDownloadQuota(caller)).daily.used, 0);

        bumpKgLiteRuntimeRevision();
        assert.equal((await prepareMusicDownloads(caller, prepare, protocol)).chargedCount, 0);
        const first = await getLink();
        assert.equal(first.quality, "kg-lite:128");
        const originUrl = new URL(calls.at(-1)!.url);
        assert.equal(originUrl.searchParams.get("quality"), "320");
        assert.equal(originUrl.searchParams.get("album_audio_id"), "615188888");
        assert.equal(first.download?.downgraded, protocol === 3 ? true : undefined);

        bumpKgLiteRuntimeRevision();
        const second = await getLink();
        assert.equal(second.quality, "kg-lite:128");
        assert.equal(new URL(calls.at(-1)!.url).searchParams.get("quality"), "128");
        assert.equal(second.download?.resourceIdentity, first.download?.resourceIdentity);
        assert.equal((await queryCurrentSongDownloadQuota(caller)).daily.used, 2);
      }
    } finally {
      globalThis.fetch = originalFetch;
    }
  } finally {
    await db.close();
    rmSync(filename, { force: true });
    rmSync(`${filename}-wal`, { force: true });
    rmSync(`${filename}-shm`, { force: true });
  }
});
