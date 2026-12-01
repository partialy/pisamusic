import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "../../db/core/sqliteClient";
import { MUSIC_CREDENTIAL_SQL } from "../../db/schema/musicCredentialSchema";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { qqLoginSign, buildQqRefreshRequest, buildQqRefreshCookie, mergeQqRefreshReply, refreshQqCookie } from "./qqRefresh";
import { refreshMusicCredential } from "./refresh";

test("QQ 刷新签名与最新版 QQMusicApi 一致，固定请求路径及参数", () => {
  assert.match(qqLoginSign("hello"), /^zza[a-z0-9]{12}c78fa868c162a551d11f041f62938b8c$/);
  const url = buildQqRefreshRequest("uin=o12345; qm_keyst=example-key; qqmusic_key=backup; unknown=x=y");
  assert.equal(url.origin + url.pathname, "https://u6.y.qq.com/cgi-bin/musics.fcg");
  const json = url.searchParams.get("data")!;
  assert.deepEqual(JSON.parse(json), { req1: { module: "QQConnectLogin.LoginServer", method: "QQLogin",
    param: { expired_in: 7776000, musicid: "12345", musickey: "example-key" } } });
  assert.equal(url.searchParams.get("sign")?.slice(-32), qqLoginSign(json).slice(-32));
  assert.equal(JSON.parse(buildQqRefreshRequest("uin=12345; qqmusic_key=backup").searchParams.get("data")!).req1.param.musickey, "backup");
  assert.throws(() => buildQqRefreshRequest("login_type=2; wxuin=12345; qm_keyst=example-key"));
  assert.throws(() => buildQqRefreshRequest("uin=12345; unknown=value"));
});

test("QQ 仅更新两个音乐密钥，保留其他字段并拒绝无效/错账号响应", async () => {
  const old = "uin=12345; qm_keyst=old; other=a=b; empty=";
  const payload = { code: 0, req1: { code: 0, data: { musicid: 12345, musickey: "new=key" } } };
  assert.equal(mergeQqRefreshReply(old, payload), "uin=12345; qm_keyst=new=key; other=a=b; empty=; qqmusic_key=new=key");
  for (const value of [null, { req1: { data: { musickey: "null" } } }, { req1: { code: 1, data: { musickey: "key" } } },
    { req1: { data: { musicid: "99999", musickey: "key" } } }]) assert.throws(() => mergeQqRefreshReply(old, value));
  const next = await refreshQqCookie(old, { fetcher: async (url, init) => {
    assert.equal(new URL(String(url)).hostname, "u6.y.qq.com");
    assert.equal(init?.method, "GET");
    assert.equal(init?.redirect, "manual");
    const headers = new Headers(init?.headers);
    assert.equal(headers.get("Cookie"), old);
    assert.equal(headers.has("x-key"), false);
    return new Response(JSON.stringify(payload), { headers: { "Set-Cookie": "qm_keyst=ignored" } });
  } });
  assert.equal(next, "uin=12345; qm_keyst=new=key; other=a=b; empty=; qqmusic_key=new=key");
  await assert.rejects(refreshQqCookie(old, { fetcher: async () => new Response(null, { status: 302, headers: { location: "https://example.test" } }) }));
});

test("QQ 后台刷新无需网关签名，成功持久化，失败保留凭据，旧刷新不能覆盖新编辑", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "d".repeat(64);
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL);
    const store = new MusicCredentialStore(db);
    const id = await store.create({ source: "qq", name: "测试账号", cookie: "uin=12345; qm_keyst=old; unknown=a=b" });
    const targetFor = () => { throw new Error("QQ 不应请求 KG/WY 网关"); };
    const fetcher: typeof fetch = async () => new Response(JSON.stringify({ req1: { data: { musickey: "new=key" } } }));
    assert.equal((await refreshMusicCredential(db, id, targetFor, undefined, { fetcher })).success, true);
    const saved = await store.readSecret(id);
    assert.equal(saved?.cookie, "uin=12345; qm_keyst=new=key; unknown=a=b; qqmusic_key=new=key");
    assert.equal(saved?.row.status, "healthy");
    assert.equal((await refreshMusicCredential(db, id, targetFor, undefined, { fetcher: async () => new Response("{}") })).success, false);
    assert.equal((await store.readSecret(id))?.cookie, saved?.cookie);
    const raced = await refreshMusicCredential(db, id, targetFor, undefined, { fetcher: async () => {
      assert.equal(await store.replaceCookie(id, saved!.row.revision, "uin=12345; qm_keyst=manual"), true);
      return fetcher("https://u6.y.qq.com");
    } });
    assert.equal(raced.success, false);
    assert.equal((await store.readSecret(id))?.cookie, "uin=12345; qm_keyst=manual");
  } finally {
    await db.close();
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});


test("QQ 刷新对齐原版 Cookie 解码、uin 标准化及逐项编码，保留原库 Cookie", () => {
  const raw = "uin=o0012345; qm_keyst=abc%3Ddef%2Bghi; unknown=hello%20world; duplicate=first; duplicate=second";
  const url = buildQqRefreshRequest(raw);
  const payload = JSON.parse(url.searchParams.get("data")!);
  assert.equal(payload.req1.param.musicid, "0012345");
  assert.equal(payload.req1.param.musickey, "abc=def+ghi");
  assert.equal(buildQqRefreshCookie(raw), "uin=0012345; qm_keyst=abc=def+ghi; unknown=hello%20world; duplicate=first");
  assert.equal(buildQqRefreshCookie("uin=12345; qm_keyst=abc%ZZ"), "uin=12345; qm_keyst=abc%25ZZ");
});
