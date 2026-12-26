import assert from "node:assert/strict";
import test from "node:test";
import { spawn } from "node:child_process";
import { createServer } from "node:net";
import { setTimeout as sleep } from "node:timers/promises";
import { defaultMusicLinkCache } from "../../config/musicSources";
import { clearLocalMusicLinks, clearSharedMusicLinks, configureLocalMusicLinks, localMusicLinkRuntime, readHotMusicLink, scanSharedMusicLinkKeys, sharedMusicCacheReady, sharedMusicLinkRuntime, startMusicLinkCache, stopMusicLinkCache, writeHotMusicLink, writeSharedCacheValue, readSharedCacheValue } from "./cache";
import type { MusicLinkEntry } from "./types";
import { classifyMusicLinkRedisError } from "./cache";

test("Redis 错误分类保留连接、认证及命令故障语义",()=>{
  assert.equal(classifyMusicLinkRedisError(new Error("ERR wrong number of arguments for 'auth' command"),"连接"),"认证失败");
  assert.equal(classifyMusicLinkRedisError(new Error("WRONGPASS invalid username-password pair"),"连接"),"认证失败");
  assert.equal(classifyMusicLinkRedisError(new Error("Connection timeout"),"连接"),"连接超时");
  assert.equal(classifyMusicLinkRedisError(new Error("命令超过 700 ms"),"命令超时"),"命令超时");
  assert.equal(classifyMusicLinkRedisError(Object.assign(new Error("connect ECONNREFUSED"),{code:"ECONNREFUSED"}),"连接"),"连接被拒绝");
  assert.equal(classifyMusicLinkRedisError(new Error("NOPERM this user has no permissions"),"执行命令"),"权限不足");
  assert.equal(classifyMusicLinkRedisError(new Error("OOM command not allowed"),"执行命令"),"Redis 内存不足");
  assert.equal(classifyMusicLinkRedisError(new Error("READONLY You can't write against a read only replica"),"执行命令"),"Redis 只读");
});

async function availablePort(): Promise<number> {
  const server = createServer();
  await new Promise<void>((resolve, reject) => server.once("error", reject).listen(0, "127.0.0.1", resolve));
  const address = server.address();
  if (!address || typeof address === "string") throw new Error("未取得测试端口");
  await new Promise<void>((resolve, reject) => server.close(error => error ? reject(error) : resolve()));
  return address.port;
}
async function until(check: () => boolean | Promise<boolean>) {
  for (let i = 0; i < 100; i++) { if (await check()) return; await sleep(50); }
  throw new Error("测试等待条件超时");
}
const bin = process.env.MUSIC_CACHE_TEST_REDIS_BIN;
test("隔离 Redis：业务内存统计、软上限、更新已有键、正常 miss 与断连兜底", { skip: !bin, timeout: 20000 }, async () => {
  const port = await availablePort();
  const child = spawn(bin!, ["--bind", "127.0.0.1", "--port", String(port), "--save", "", "--appendonly", "no"], { stdio: ["ignore", "pipe", "pipe"] });
  let output = "";
  child.stdout.on("data", chunk => { output += String(chunk); });
  child.stderr.on("data", chunk => { output += String(chunk); });
  child.on("error", error => { output += String(error); });
  const oldUrl = process.env.MUSIC_LINK_REDIS_URL;
  const policy = defaultMusicLinkCache();
  const a = "a".repeat(64), b = "b".repeat(64);
  const entry: MusicLinkEntry = { status: 200, body: {}, mediaUrl: "https://example.com/audio", fetchedAt: Date.now(), version: "v1" };
  try {
    await until(() => output.includes("Ready to accept connections") || output.toLowerCase().includes("ready to accept connections") || child.exitCode !== null);
    assert.equal(child.exitCode, null, output);
    process.env.MUSIC_LINK_REDIS_URL = "redis://127.0.0.1:" + port;
    configureLocalMusicLinks(policy);
    startMusicLinkCache();
    await until(sharedMusicCacheReady);
    await writeHotMusicLink(a, entry, 60000);
    await writeSharedCacheValue("test:unrelated", "keep", 60000);
    const scanned = await scanSharedMusicLinkKeys(100);
    assert.deepEqual(scanned.keys, [a]);
    const stats = await sharedMusicLinkRuntime(scanned.keys);
    assert.ok(stats.usedMemory && stats.usedMemory > 0);
    assert.equal(stats.sampledKeys, 1);
    assert.ok(stats.estimatedBytes && stats.estimatedBytes > 0);
    // 写入后优先命中 L1；清空本地后命中 Redis 并自动回填 L1。
    let hitTier = "";
    assert.equal((await readHotMusicLink(a, tier => { hitTier = tier; }))?.version, "v1");
    assert.equal(hitTier, "memory");
    clearLocalMusicLinks();
    hitTier = "";
    assert.equal((await readHotMusicLink(a, tier => { hitTier = tier; }, { populateTtl: () => 60000 }))?.version, "v1");
    assert.equal(hitTier, "redis");
    hitTier = "";
    assert.equal((await readHotMusicLink(a, tier => { hitTier = tier; }))?.version, "v1");
    assert.equal(hitTier, "memory");
    configureLocalMusicLinks({ ...policy, redisSoftMaxEntries: 1 });
    await until(async () => (await sharedMusicLinkRuntime([])).observedEntries === 1);
    await writeHotMusicLink(b, entry, 60000);
    assert.equal(await readHotMusicLink(b), undefined); // 软上限跳过写 Redis 时不写 L1
    assert.equal(localMusicLinkRuntime().counters.redisAdmissionSkipped, 1);
    await writeHotMusicLink(a, { ...entry, version: "v2" }, 60000);
    assert.equal((await readHotMusicLink(a))?.version, "v2");
    assert.equal((await scanSharedMusicLinkKeys(100)).keys.length, 1);
    assert.equal((await clearSharedMusicLinks()).deleted, 1);
    assert.equal(await readSharedCacheValue("test:unrelated"), "keep");
    stopMusicLinkCache();
    assert.equal((await readHotMusicLink(a))?.version, "v2"); // 断连后单机仍可读 L1
  } finally {
    stopMusicLinkCache();
    clearLocalMusicLinks();
    configureLocalMusicLinks(policy);
    stopMusicLinkCache();
    if (oldUrl === undefined) delete process.env.MUSIC_LINK_REDIS_URL; else process.env.MUSIC_LINK_REDIS_URL = oldUrl;
    if (child.exitCode === null) child.kill();
  }
});
