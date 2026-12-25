import assert from "node:assert/strict";
import test from "node:test";
import { NODE_PROTOCOL_VERSION, defaults } from "../nodes/config";
import { register } from "../nodes/registry";
import * as controlState from "../nodes/controlState";
import { configManager } from "../../config/configManager";
import * as installation from "../../db/installationStore";
import { finalizeCredentialAttempt, mergeOriginTrace } from "./origin";
import { LinkOperationTrace } from "./trace";
import { clearLocalMusicLinks, configureLocalMusicLinks, localMusicLinkRuntime, populateLocalMusicLink, readHotMusicLink, stopMusicLinkCache } from "./cache";
import { defaultMusicLinkCache } from "../../config/musicSources";
import type { MusicLinkEntry } from "./types";
import * as appDb from "../../db/appDb";
import { MusicCredentialStore } from "../../db/musicCredentialStore";

test("NODE_PROTOCOL_VERSION 为 2 且拒绝旧版 protocol=1 从机注册", async (t) => {
  assert.equal(NODE_PROTOCOL_VERSION, 2);
  const prevRole = process.env.SERVER_ROLE;
  process.env.SERVER_ROLE = "master";
  try {
    t.mock.method(configManager, "isInitialized", () => true);
    t.mock.method(configManager, "get", () => defaults());
    t.mock.method(controlState, "readControl", async () => ({ epoch: "e1", paused: false }));
    t.mock.method(installation, "readInstallation", async () => ({ initialized_at: 1, installation_id: "inst-1" }));
    await assert.rejects(
      register({ id: "w1", name: "w1", ip: "10.0.0.2", port: 53380, modules: ["music-link"], epoch: "e1", protocol: 1, installationId: "inst-1" }, "10.0.0.2"),
      /协议不匹配/,
    );
  } finally {
    if (prevRole === undefined) delete process.env.SERVER_ROLE;
    else process.env.SERVER_ROLE = prevRole;
  }
});

test("finalizeCredentialAttempt 支持闭包与可序列化 deferredCredentialAttempt 收口", async (t) => {
  let closureCalled: boolean | undefined;
  await finalizeCredentialAttempt({
    status: 200,
    body: {},
    completeCredentialAttempt: async (ok) => { closureCalled = ok; },
  }, true);
  assert.equal(closureCalled, true);

  let recorded: { id: string; revision: number; outcome: string } | undefined;
  t.mock.method(appDb, "getAppDb", () => ({}) as ReturnType<typeof appDb.getAppDb>);
  t.mock.method(MusicCredentialStore.prototype, "recordAttempt", async (id: string, revision: number, outcome: string) => {
    recorded = { id, revision, outcome };
  });
  await finalizeCredentialAttempt({
    status: 200,
    body: {},
    deferredCredentialAttempt: { credentialId: "cred-1", revision: 3 },
  }, false);
  assert.deepEqual(recorded, { id: "cred-1", revision: 3, outcome: "failure" });
});

test("mergeOriginTrace 正确合并凭据与上游事件", () => {
  const op = new LinkOperationTrace();
  mergeOriginTrace(op, [{ type: "upstream", at: Date.now(), data: { status: 200, host: "example.test" } }], ["cred-a", "cred-a", "cred-b"]);
  assert.deepEqual(op.credentialIds, ["cred-a", "cred-b"]);
  assert.equal(op.events.length, 1);
  assert.equal(op.events[0]?.type, "upstream");
});

test("master 模式在 Redis 未连接时拒绝返回 L1 旧缓存并抛 503", async () => {
  const prevRole = process.env.SERVER_ROLE;
  const policy = defaultMusicLinkCache();
  try {
    process.env.SERVER_ROLE = "master";
    configureLocalMusicLinks(policy);
    const entry: MusicLinkEntry = { status: 200, body: {}, mediaUrl: "https://example.test/a.mp3", fetchedAt: Date.now(), version: "v1" };
    populateLocalMusicLink("k1", entry, 60_000, "epoch-1");
    assert.equal(localMusicLinkRuntime().size, 1);
    await assert.rejects(readHotMusicLink("k1", undefined, { epoch: "epoch-1" }), /Redis/);
  } finally {
    clearLocalMusicLinks();
    configureLocalMusicLinks(policy);
    stopMusicLinkCache();
    if (prevRole === undefined) delete process.env.SERVER_ROLE;
    else process.env.SERVER_ROLE = prevRole;
  }
});
