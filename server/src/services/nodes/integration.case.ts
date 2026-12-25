import assert from "node:assert/strict";
import { randomBytes, randomUUID } from "node:crypto";
import { rmSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";
import { spawn } from "node:child_process";
import { createServer } from "node:net";
import { createServer as createHttpServer } from "node:http";
import { once } from "node:events";
import { setTimeout as delay } from "node:timers/promises";
import mysql from "mysql2/promise";
import * as dbModule from "../../db/appDb";
import * as sourceStore from "../../db/system/musicSourcesStore";
import { saveAppConfigSections } from "../../db/system/systemConfigStore";
import { migrateMusicSources } from "../../config/musicSources";
import { defaultMusicLinkCache } from "../../config/musicSources";
import { configManager } from "../../config/configManager";
import * as installation from "../../db/installationStore";
import { invalidateAppConfigCache } from "../appConfigCache";
import * as nodeConfig from "./config";
import { defaults, NODE_PROTOCOL_VERSION, type NodeSettings } from "./config";
import { register, saveSettings, chooseNode, probe } from "./registry";
import { publishControl, assertControl, readControl, localDispatchActive } from "./controlState";
import { withCacheMutation, takeoverMaster } from "./drain";
import { createWorkerHttp } from "../../bootstrap/workerHttp";
import { startWorker } from "../../bootstrap/workerServer";
import * as executor from "../musicLinks/executor";
import * as originModule from "../musicLinks/origin";
import * as mediaProbe from "../musicLinks/mediaProbe";
import { resolveMusicLink, resolveFreshMusicLink } from "../musicLinks/service";
import { clearMusicCache } from "../musicLinks/cacheAdmin";
import { MusicLinkTrace } from "../musicLinks/trace";
import {
  clearLocalMusicLinks,
  configureLocalMusicLinks,
  startMusicLinkCache,
  stopMusicLinkCache,
  sharedMusicCacheReady,
  withMusicLinkRefreshLock,
  readHotMusicLink,
  clearSharedMusicLinks,
  readSharedCacheValue,
  writeSharedCacheValue,
} from "../musicLinks/cache";
import type { MusicLinkRequest } from "../musicLinks/types";

const bin = process.env.MUSIC_CACHE_TEST_REDIS_BIN;

async function until(check: () => boolean | Promise<boolean>) {
  for (let i = 0; i < 200; i++) {
    if (await check()) return;
    await delay(25);
  }
  throw new Error("等待测试条件超时");
}

async function freePort() {
  const s = createServer();
  s.listen(0, "127.0.0.1");
  await once(s, "listening");
  const a = s.address();
  assert.ok(a && typeof a !== "string");
  const port = a.port;
  await new Promise<void>(resolve => s.close(() => resolve()));
  return port;
}

async function setupIsolatedDb() {
  const mysqlBase = process.env.PISA_MYSQL_TEST_URL;
  if (mysqlBase) {
    const dbName = `pisa_nodes_test_${randomBytes(4).toString("hex")}`;
    const parsed = new URL(mysqlBase);
    const adminUrl = new URL(mysqlBase);
    adminUrl.pathname = "/";
    const admin = await mysql.createConnection(adminUrl.toString());
    await admin.query(`CREATE DATABASE \`${dbName}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci`);
    parsed.pathname = `/${dbName}`;
    process.env.DB_TYPE = "MYSQL";
    process.env.MYSQL_URL = parsed.toString();
    const db = await dbModule.initializeDatabase();
    return {
      db,
      engine: "mysql" as const,
      async cleanup() {
        await db.close().catch(() => {});
        await admin.query(`DROP DATABASE IF EXISTS \`${dbName}\``).catch(() => {});
        await admin.end().catch(() => {});
      },
    };
  }
  const filename = path.resolve("data", `nodes-int-${randomUUID()}.db`);
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = filename;
  const db = await dbModule.initializeDatabase();
  return {
    db,
    engine: "sqlite" as const,
    async cleanup() {
      await db.close().catch(() => {});
      for (const suffix of ["", "-wal", "-shm"]) rmSync(filename + suffix, { force: true });
    },
  };
}

test("隔离 Redis 与真实 HTTP：注册、protocol 2、三层缓存命中免转发、worker 纯回源、暂停排空及接管", { skip: !bin, timeout: 60000 }, async t => {
  const port = await freePort();
  const child = spawn(bin!, ["--bind", "127.0.0.1", "--port", String(port), "--save", "", "--appendonly", "no"], { stdio: ["ignore", "pipe", "pipe"] });
  let output = "";
  child.stdout.on("data", v => output += String(v));
  child.stderr.on("data", v => output += String(v));
  const previous = { ...process.env };
  const isoDb = await setupIsolatedDb();
  let dbClosed = false;
  process.env.SERVER_ROLE = "master";
  process.env.SERVER_NODE_ID = "master";
  process.env.INTERNAL_API_TOKEN = "test-token-".repeat(4);
  process.env.MUSIC_LINK_REDIS_URL = "redis://127.0.0.1:" + port;

  const workers: Array<ReturnType<typeof createWorkerHttp>> = [];
  const servers: Array<ReturnType<ReturnType<typeof createWorkerHttp>["app"]["listen"]>> = [];
  const nativeFetch = globalThis.fetch;
  const addresses = new Map<string, string>();
  let unblock: (() => void) | undefined;
  let blocked = false, executions = 0, localCalls = 0;
  let receivedKgLite: MusicLinkRequest | undefined;
  const request: MusicLinkRequest = { source: "kg", id: "a".repeat(32), variant: "quality", value: "high" };
  const key = "b".repeat(64);
  let cfg: NodeSettings = defaults();
  const originalConfigGet = configManager.get.bind(configManager);
  const originalConfigSet = configManager.set.bind(configManager);
  const originalConfigInit = configManager.isInitialized.bind(configManager);

  try {
    // 写入最小业务配置（gatewaySign 与启用 kg / kg-lite 的音源目录）。
    await saveAppConfigSections({
      bootstrap: { gatewaySign: { secret: "test-secret", as: "test" } },
    });
    const sources = migrateMusicSources({}, { enabledSources: [] });
    sources.sources.kg = { ...sources.sources.kg, enabled: true, disabledCapabilities: [] };
    sources.sources["kg-lite"] = { enabled: true, trial: false, disabledCapabilities: [], serviceBaseUrl: "https://kl.example.test/" };
    sources.linkCache = { ...defaultMusicLinkCache(), probeEnabled: true };
    await isoDb.db.transaction(tx => sourceStore.writeMusicSources(tx, sources));
    invalidateAppConfigCache();

    t.mock.method(configManager, "get", (k: string, fallback?: unknown) => {
      if (k === "nodes.deployment") return cfg;
      return originalConfigGet(k as Parameters<typeof originalConfigGet>[0], fallback as never);
    });
    t.mock.method(configManager, "set", async (k: string, value: unknown) => {
      if (k === "nodes.deployment") {
        cfg = value as NodeSettings;
        return;
      }
      await originalConfigSet(k as Parameters<typeof originalConfigSet>[0], value as never);
    });
    t.mock.method(configManager, "isInitialized", () => true || originalConfigInit());
    t.mock.method(installation, "readInstallation", async () => ({ initialized_at: 1, installation_id: "test-installation" }));
    t.mock.method(mediaProbe, "probeMusicMediaWithPolicy", async () => 200);

    await until(() => output.toLowerCase().includes("ready to accept connections") || child.exitCode !== null);
    assert.equal(child.exitCode, null, output);
    configureLocalMusicLinks(sources.linkCache);
    startMusicLinkCache();
    await until(sharedMusicCacheReady);
    const gate = await publishControl(false);

    for (const [id, ip] of [["w1", "10.0.0.2"], ["w2", "10.0.0.3"]]) {
      const worker = createWorkerHttp({
        id,
        masterIp: "127.0.0.1",
        refreshConfig: async () => {},
        origin: async (req) => {
          executions++;
          if (blocked) await new Promise<void>(resolve => { unblock = resolve; });
          if (req.source === "kg-lite") {
            receivedKgLite = req;
            return {
              response: { status: 200, body: { status: 1, priv_status: 1, bitRate: 128000, timeLength: 182, url: ["https://music.kugou.com/" + id + ".mp3"] } },
              events: [{ type: "upstream", at: Date.now(), data: { status: 200, node: id } }],
            };
          }
          return {
            response: { status: 200, body: { data: { url: ["https://music.kugou.com/" + id + ".mp3"] } } },
            events: [{ type: "upstream", at: Date.now(), data: { status: 200, node: id } }],
          };
        },
        fresh: async () => ({ url: "https://example.test/" + id, credentialId: undefined }),
      });
      const server = worker.app.listen(0, "127.0.0.1");
      await once(server, "listening");
      const addr = server.address();
      assert.ok(addr && typeof addr !== "string");
      workers.push(worker);
      servers.push(server);
      addresses.set(ip, "http://127.0.0.1:" + addr.port);
      const registration = { id, name: id, ip, port: 53380, modules: ["music-link"], epoch: gate.epoch, protocol: NODE_PROTOCOL_VERSION, installationId: "test-installation" };
      await assert.rejects(register(registration, "10.0.0.99"));
      await assert.rejects(register({ ...registration, epoch: "wrong" }, ip));
      await assert.rejects(register({ ...registration, protocol: 1 }, ip));
      await assert.rejects(register({ ...registration, installationId: "wrong" }, ip));
      await register(registration, ip);
      worker.setReady(true);
      assert.equal(cfg.workers.find(n => n.id === id)?.enabled, false);
    }

    t.mock.method(globalThis, "fetch", (input: RequestInfo | URL, options?: RequestInit) => {
      const url = new URL(String(input));
      const target = addresses.get(url.hostname);
      return nativeFetch(target ? target + url.pathname : String(input), options);
    });

    const headers = { "X-Internal-Token": process.env.INTERNAL_API_TOKEN!, "Content-Type": "application/json" };
    const workerUrl = addresses.get("10.0.0.2")!;
    assert.equal((await nativeFetch(workerUrl + "/internal/health")).status, 403);
    assert.equal((await nativeFetch(workerUrl + "/api/admin/nodes", { headers })).status, 404);
    const invalid = await nativeFetch(workerUrl + "/internal/music/link", {
      method: "POST",
      headers,
      body: JSON.stringify({ request, purpose: "play", epoch: "old", deadline: Date.now() + 10000 }),
    });
    assert.equal(invalid.status, 503);
    assert.equal(executions, 0);

    await saveSettings({ ...cfg, localEnabled: false, workers: cfg.workers.map(n => ({ ...n, enabled: true })) });
    for (const node of cfg.workers) assert.equal((await probe(node))?.online, true);

    // 1. 首次未命中：派发 worker 纯回源，结果写回主节点 DB + Redis + L1。
    const firstTrace = new MusicLinkTrace("kg", "play", "");
    await resolveMusicLink(request, "play", firstTrace);
    assert.equal(executions, 1);
    assert.match(firstTrace.remoteSnapshot().trace_json || "", /node_dispatch/);
    assert.match(firstTrace.remoteSnapshot().trace_json || "", /upstream/);

    // 2. 二次命中主节点 L1：不转发 worker。
    const hitTrace = new MusicLinkTrace("kg", "play", "");
    await resolveMusicLink(request, "play", hitTrace);
    assert.equal(executions, 1);
    assert.doesNotMatch(hitTrace.remoteSnapshot().trace_json || "", /node_dispatch/);

    // 3. 清空 L1 后命中 Redis 并自动回填 L1：仍不转发 worker。
    clearLocalMusicLinks();
    const redisTrace = new MusicLinkTrace("kg", "play", "");
    await resolveMusicLink(request, "play", redisTrace);
    assert.equal(executions, 1);
    assert.doesNotMatch(redisTrace.remoteSnapshot().trace_json || "", /node_dispatch/);
    assert.match(redisTrace.remoteSnapshot().trace_json || "", /"tier":"redis"/);

    // 4. 清空 L1 + Redis（保留 DB）：命中数据库持久层并回填 Redis + L1。
    await withCacheMutation(async () => {
      clearLocalMusicLinks();
      return clearSharedMusicLinks();
    });
    const dbTrace = new MusicLinkTrace("kg", "play", "");
    await resolveMusicLink(request, "play", dbTrace);
    assert.equal(executions, 1);
    assert.doesNotMatch(dbTrace.remoteSnapshot().trace_json || "", /node_dispatch/);
    assert.match(dbTrace.remoteSnapshot().trace_json || "", /"tier":"db"/);

    // 5. 三层全清后再次请求：真正回源。
    await clearMusicCache();
    await resolveMusicLink(request, "play");
    assert.equal(executions, 2);

    // 6. kg-lite 独立路径：未命中仅单档位纯回源给 worker，二次命中主节点 L1。
    const kgLiteRequest: MusicLinkRequest = {
      source: "kg-lite",
      id: "b".repeat(32),
      variant: "quality",
      value: "128",
      allowFallback: false,
      durationMs: 182000,
      extra: { album_id: "123" },
      kgLiteVip: true,
    };
    const kgLite = await resolveMusicLink(kgLiteRequest);
    assert.equal(kgLite.status, 200);
    assert.equal(executions, 3);
    assert.equal(receivedKgLite?.kgLiteVip, true);
    assert.equal(receivedKgLite?.allowFallback, false);
    assert.equal(receivedKgLite?.durationMs, 182000);
    assert.deepEqual(receivedKgLite?.extra, kgLiteRequest.extra);
    const kgLiteHitTrace = new MusicLinkTrace("kg-lite", "play", "");
    await resolveMusicLink(kgLiteRequest, "play", kgLiteHitTrace);
    assert.equal(executions, 3);
    assert.doesNotMatch(kgLiteHitTrace.remoteSnapshot().trace_json || "", /node_dispatch/);

    assert.match((await resolveFreshMusicLink(request)).url, /example.test\/w[12]/);
    workers[1].setReady(false);
    assert.equal((await probe(cfg.workers[1]))?.online, false);
    assert.equal((chooseNode() as { id: string }).id, "w1");
    workers[1].setReady(true);
    assert.equal((await probe(cfg.workers[1]))?.online, true);

    await saveSettings({ ...cfg, heartbeatEnabled: false });
    await assert.rejects(saveSettings({ ...cfg, revision: cfg.revision - 1 }));
    await assert.rejects(saveSettings({ ...cfg, workers: [] }));

    // 7. 主机接管：本机执行 executeOriginMusicLink。
    t.mock.method(originModule, "executeOriginMusicLink", async () => {
      localCalls++;
      return { response: { status: 200, body: { data: { url: ["https://music.kugou.com/master.mp3"] } } } };
    });
    await takeoverMaster();
    assert.equal(cfg.localEnabled, true);
    assert.ok(cfg.workers.every(n => !n.enabled));
    await clearMusicCache();
    assert.equal((await resolveMusicLink(request)).status, 200);
    assert.equal(localCalls, 1);

    // 8. 无可用回源节点时，已缓存请求仍可命中，三层清空后的未缓存请求返回 503。
    await saveSettings({ ...cfg, localEnabled: false, workers: cfg.workers.map(n => ({ ...n, enabled: false })) });
    assert.equal((await resolveMusicLink(request)).status, 200);
    await clearMusicCache();
    await assert.rejects(resolveMusicLink(request), /暂无可用取链节点/);

    // 9. 暂停排空拦截延迟返回的 worker 结果。
    await saveSettings({ ...cfg, workers: cfg.workers.map(n => ({ ...n, enabled: n.id === "w1" })) });
    blocked = true;
    unblock = undefined;
    const pending = resolveMusicLink(request);
    await until(() => !!unblock);
    let cleared = false;
    const cleaning = withCacheMutation(async () => {
      cleared = true;
      clearLocalMusicLinks();
      return clearSharedMusicLinks();
    });
    await until(async () => (await readControl()).paused);
    await delay(100);
    assert.equal(cleared, false);
    await assert.rejects(resolveMusicLink(request), /维护/);
    const denied = await nativeFetch(workerUrl + "/internal/music/link", {
      method: "POST",
      headers,
      body: JSON.stringify({ request, purpose: "play", epoch: gate.epoch, deadline: Date.now() + 10000 }),
    });
    assert.equal(denied.status, 503);
    blocked = false;
    (unblock as (() => void) | undefined)?.();
    await pending.catch(() => {});
    await cleaning;
    assert.equal(cleared, true);
    assert.equal(localDispatchActive(), 0);
    assert.equal((await readControl()).paused, false);
    await assert.rejects(assertControl(gate.epoch));

    // 10. RPC 超时不能被解释为从机任务已结束。
    await saveSettings({ ...cfg, requestTimeoutMs: 1000 });
    blocked = true;
    unblock = undefined;
    const timeout = resolveMusicLink(request);
    await until(() => !!unblock);
    await assert.rejects(timeout, /执行结果未知/);
    assert.equal(workers[0].active(), 1);
    let drained = false;
    const afterTimeout = withCacheMutation(async () => { drained = true; });
    await until(async () => (await readControl()).paused);
    assert.equal(drained, false);
    blocked = false;
    (unblock as (() => void) | undefined)?.();
    await afterTimeout;
    assert.equal(drained, true);

    // 11. 主机接管后排空等待本机任务。
    await takeoverMaster();
    let finishLocal: (() => void) | undefined;
    t.mock.method(executor, "executeMusicLink", async () => {
      await new Promise<void>(resolve => { finishLocal = resolve; });
      return { status: 200, body: {} };
    });
    const localPending = resolveMusicLink(request);
    await until(() => !!finishLocal);
    assert.equal(localDispatchActive(), 1);
    let localDrained = false;
    const localCleaning = withCacheMutation(async () => { localDrained = true; });
    await until(async () => (await readControl()).paused);
    assert.equal(localDrained, false);
    (finishLocal as (() => void) | undefined)?.();
    await localPending;
    await localCleaning;
    assert.equal(localDrained, true);

    // 12. 跨进程刷新锁与锁失主拒绝覆盖缓存。
    const script = "const c=require(process.argv[1]); (async()=>{c.startMusicLinkCache();for(let i=0;i<100&&!c.sharedMusicCacheReady();i++)await new Promise(r=>setTimeout(r,25));await c.withMusicLinkRefreshLock(process.argv[2],async()=>{await c.writeHotMusicLink(process.argv[2],{status:200,body:{},mediaUrl:'https://example.test/a',fetchedAt:Date.now(),version:'remote'},30000)});c.stopMusicLinkCache()})().catch(e=>{console.error(e);process.exit(1)})";
    const subprocess = spawn(process.execPath, ["-e", script, require.resolve("../musicLinks/cache"), key], {
      env: { ...process.env, SERVER_ROLE: "worker" },
      stdio: ["ignore", "pipe", "pipe"],
    });
    let errors = "";
    subprocess.stderr.on("data", v => errors += String(v));
    const [exit] = await once(subprocess, "exit");
    assert.equal(exit, 0, errors);
    assert.equal((await readHotMusicLink(key))?.version, "remote");
    await assert.rejects(withMusicLinkRefreshLock(key, async () => {
      await writeSharedCacheValue("pisa:music-links:v1:lock:" + key, "new-owner", 30000);
      const cache = await import("../musicLinks/cache.js");
      await cache.writeHotMusicLink(key, { status: 200, body: {}, mediaUrl: "https://example.test/a", fetchedAt: Date.now(), version: "stale" }, 30000);
    }), /刷新锁/);
    clearLocalMusicLinks();
    assert.equal((await readHotMusicLink(key))?.version, "remote");
    await writeSharedCacheValue("test:unrelated", "keep", 30000);
    await withCacheMutation(() => { clearLocalMusicLinks(); return clearSharedMusicLinks(); });
    assert.equal(await readHotMusicLink(key), undefined);
    assert.equal(await readSharedCacheValue("test:unrelated"), "keep");

    // 13. 关闭隔离业务库后再测 startWorker 注册被拒时的资源回收。
    await isoDb.cleanup();
    dbClosed = true;
    let registered = false, closed = false;
    const rejectingMaster = createHttpServer((req, res) => {
      registered = req.url === "/internal/nodes/register" && req.headers["x-internal-token"] === process.env.INTERNAL_API_TOKEN;
      req.resume();
      res.writeHead(409, { "content-type": "application/json" });
      res.end(JSON.stringify({ success: false }));
    });
    rejectingMaster.listen(0, "127.0.0.1");
    await once(rejectingMaster, "listening");
    const masterAddress = rejectingMaster.address();
    assert.ok(masterAddress && typeof masterAddress !== "string");
    const workerPort = await freePort();
    try {
      Object.assign(process.env, {
        SERVER_ROLE: "worker",
        SERVER_NODE_ID: "rejected-worker",
        SERVER_NODE_IP: "10.0.0.2",
        SERVER_MASTER_IP: "10.0.0.1",
        SERVER_MASTER_PORT: String(masterAddress.port),
        PORT: String(workerPort),
        SERVER_MODULES: "music-link",
        DB_TYPE: "MYSQL",
        MUSIC_CREDENTIALS_KEY: "a".repeat(64),
      });
      t.mock.method(nodeConfig, "privateIp", () => "127.0.0.1");
      t.mock.method(nodeConfig, "origin", (_ip: string, p: number) => "http://127.0.0.1:" + p);
      t.mock.method(dbModule, "initializeDatabase", async () => ({ queryOne: async () => ({ ok: 1 }), close: async () => { closed = true; } }));
      t.mock.method(configManager, "initialize", async () => {});
      t.mock.method(sourceStore, "readStoredMusicSources", async () => undefined);
      await assert.rejects(startWorker(), /拒绝节点注册/);
      assert.equal(registered, true);
      assert.equal(closed, true);
      await assert.rejects(nativeFetch("http://127.0.0.1:" + workerPort + "/internal/health", { headers, signal: AbortSignal.timeout(1000) }));
    } finally {
      rejectingMaster.closeAllConnections();
      await new Promise<void>(resolve => rejectingMaster.close(() => resolve()));
    }

    stopMusicLinkCache();
    await assert.rejects(readHotMusicLink(key), /Redis/);
    await assert.rejects(withMusicLinkRefreshLock(key, async () => { throw new Error("不应回源"); }), /Redis/);
  } finally {
    unblock?.();
    for (const s of servers) {
      s.closeAllConnections();
      await new Promise<void>(resolve => s.close(() => resolve()));
    }
    stopMusicLinkCache();
    invalidateAppConfigCache();
    if (!dbClosed) await isoDb.cleanup();
    if (child.exitCode === null) child.kill();
    for (const k of [
      "SERVER_ROLE", "SERVER_NODE_ID", "INTERNAL_API_TOKEN", "MUSIC_LINK_REDIS_URL",
      "SERVER_NODE_IP", "SERVER_MASTER_IP", "SERVER_MASTER_PORT", "PORT", "SERVER_MODULES",
      "DB_TYPE", "MYSQL_URL", "PISA_APP_DB_PATH", "MUSIC_CREDENTIALS_KEY",
    ]) {
      if (previous[k] === undefined) delete process.env[k];
      else process.env[k] = previous[k];
    }
  }
});
