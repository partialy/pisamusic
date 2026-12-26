import assert from "node:assert/strict";
import test from "node:test";
import { defaultMusicLinkCache, migrateMusicSources, normalizeMusicSources, restoreMusicSourceDefaults } from "../../config/musicSources";
import {
  clearLocalMusicLinks, configureLocalMusicLinks, deleteLocalMusicLinks, getLocalMusicLinkRevision,
  localMusicLinkRuntime, populateLocalMusicLink, purgeExpiredLocalMusicLinks, readHotMusicLink,
  snapshotLocalMusicLinks, stopMusicLinkCache,
} from "./cache";
import type { MusicLinkEntry } from "./types";

const entry: MusicLinkEntry = { status: 200, body: {}, mediaUrl: "https://example.com/audio", fetchedAt: Date.now(), version: "v1" };
test("本地缓存 LRU、缩容、过期清理、关闭和字节记账", async () => {
  const policy = defaultMusicLinkCache();
  clearLocalMusicLinks();
  try {
    configureLocalMusicLinks({ ...policy, memoryMaxEntries: 2 });
    populateLocalMusicLink("a", entry, 60_000);
    populateLocalMusicLink("b", entry, 60_000);
    assert.ok(await readHotMusicLink("a"));
    populateLocalMusicLink("c", entry, 60_000);
    assert.deepEqual(snapshotLocalMusicLinks().map(item => item.key), ["a", "c"]);
    configureLocalMusicLinks({ ...policy, memoryMaxEntries: 1 });
    assert.deepEqual(snapshotLocalMusicLinks().map(item => item.key), ["c"]);
    assert.ok(localMusicLinkRuntime().estimatedBytes > 0);
    assert.equal(deleteLocalMusicLinks(["c"]), 1);
    assert.equal(localMusicLinkRuntime().estimatedBytes, 0);
    populateLocalMusicLink("expired", entry, 1);
    assert.equal(purgeExpiredLocalMusicLinks(Date.now() + 5), 1);
    assert.equal(localMusicLinkRuntime().size, 0);
    configureLocalMusicLinks({ ...policy, memoryMaxSizeMB: 1 });
    populateLocalMusicLink("oversize", { ...entry, body: { text: "x".repeat(1048576) } }, 60_000);
    assert.equal(localMusicLinkRuntime().size, 0);
    populateLocalMusicLink("a", entry, 60_000);
    configureLocalMusicLinks({ ...policy, memoryEnabled: false });
    populateLocalMusicLink("b", entry, 60_000);
    assert.equal(localMusicLinkRuntime().size, 0);
    assert.equal(localMusicLinkRuntime().estimatedBytes, 0);
    assert.equal(localMusicLinkRuntime().disabledReason, "policy_disabled");
  } finally { clearLocalMusicLinks(); configureLocalMusicLinks(policy); stopMusicLinkCache(); }
});

test("角色门控与失效代次：master 启用 L1，worker 禁用 L1，clear 拦截旧修订回填", () => {
  const policy = defaultMusicLinkCache();
  const prevRole = process.env.SERVER_ROLE;
  try {
    process.env.SERVER_ROLE = "master";
    configureLocalMusicLinks({ ...policy, memoryEnabled: true });
    assert.equal(localMusicLinkRuntime().enabled, true);
    assert.equal(localMusicLinkRuntime().role, "master");
    assert.equal(localMusicLinkRuntime().disabledReason, null);
    const revBefore = getLocalMusicLinkRevision();
    populateLocalMusicLink("m1", entry, 60_000, "epoch-1", revBefore);
    assert.equal(localMusicLinkRuntime().size, 1);
    clearLocalMusicLinks();
    assert.equal(localMusicLinkRuntime().size, 0);
    assert.ok(getLocalMusicLinkRevision() > revBefore);
    // 清理前开始的旧任务不得把旧结果写回 L1。
    populateLocalMusicLink("stale", entry, 60_000, "epoch-1", revBefore);
    assert.equal(localMusicLinkRuntime().size, 0);

    process.env.SERVER_ROLE = "worker";
    configureLocalMusicLinks({ ...policy, memoryEnabled: true });
    assert.equal(localMusicLinkRuntime().enabled, false);
    assert.equal(localMusicLinkRuntime().role, "worker");
    assert.equal(localMusicLinkRuntime().disabledReason, "worker_role");
    populateLocalMusicLink("w1", entry, 60_000, "epoch-1");
    assert.equal(localMusicLinkRuntime().size, 0);
  } finally {
    if (prevRole === undefined) delete process.env.SERVER_ROLE;
    else process.env.SERVER_ROLE = prevRole;
    clearLocalMusicLinks();
    configureLocalMusicLinks(policy);
    stopMusicLinkCache();
  }
});

test("旧配置兼容、软上限及容量边界验证", () => {
  const config = migrateMusicSources({}, { enabledSources: [] });
  const policy = defaultMusicLinkCache();
  const next = normalizeMusicSources({ ...config, linkCache: { ...policy, memoryMaxEntries: 6000, redisSoftMaxEntries: 5000 } }, config);
  assert.equal(next.linkCache?.memoryMaxEntries, 6000);
  assert.equal(next.linkCache?.redisSoftMaxEntries, 5000);
  for (const patch of [{ memoryMaxEntries: 0 }, { memoryMaxSizeMB: 513 }, { memoryCleanupIntervalSeconds: 3601 }, { redisSoftMaxEntries: -1 }, { redisSoftMaxEntries: 50001 }]) {
    assert.throws(() => normalizeMusicSources({ ...config, linkCache: { ...policy, ...patch } }, config));
  }
  const stored = structuredClone(config);
  delete stored.linkCache?.memoryMaxEntries;
  delete stored.linkCache?.redisSoftMaxEntries;
  assert.equal(restoreMusicSourceDefaults(stored).linkCache?.memoryMaxEntries, 3000);
  assert.equal(stored.linkCache?.redisSoftMaxEntries, 0);
});
