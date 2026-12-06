import { test } from "node:test";
import assert from "node:assert/strict";
import { buildCredentialRefreshRequest, refreshCookieFromReply } from "./refresh";

const settings = { wyOs: "android", wyAppver: "9.6.22" };
test("酷狗刷新请求对齐 PM：签名前带 token、userid、x-key、res-dec 及合成 Cookie", () => {
  const previous = process.env.MUSIC_PROXY_UPSTREAM_KEY;
  delete process.env.MUSIC_PROXY_UPSTREAM_KEY;
  try {
    const req = buildCredentialRefreshRequest("kg", "token=old; userid=12; unknown=x=y; vip_type=3; vip_token=abc", new URL("https://example.test/kg-service"), settings, 123456);
    assert.equal(req.target.pathname, "/kg-service/login/token");
    assert.deepEqual(Object.fromEntries(req.target.searchParams), { token: "old", userid: "12", "x-key": "partialy", "res-dec": "1", timestamp: "123456" });
    assert.equal(req.cookie, "KUGOU_API_PLATFORM=undefined; token=old; userid=12; vip_type=3; vip_token=abc");
    process.env.MUSIC_PROXY_UPSTREAM_KEY = "configured-key";
    assert.equal(buildCredentialRefreshRequest("kg", "token=old; userid=12", new URL("https://example.test/kg-service"), settings).target.searchParams.get("x-key"), "configured-key");
  } finally {
    if (previous === undefined) delete process.env.MUSIC_PROXY_UPSTREAM_KEY;
    else process.env.MUSIC_PROXY_UPSTREAM_KEY = previous;
  }
});

test("酷狗只接受同账号的新 token，更新合成字段且保留原始未知字段", () => {
  const old = "token=old; userid=12; unknown=x=y; KUGOU_API_PLATFORM=android; vip_type=3; vip_token=old";
  assert.equal(refreshCookieFromReply("kg", old, { status: 200, body: { status: 1, data: { token: "new", userid: 12 } }, setCookies: ["token=ignored"] }),
    "token=new; userid=12; unknown=x=y; KUGOU_API_PLATFORM=undefined; vip_type=0; vip_token=");
  for (const data of [{ token: "new", userid: 13 }, { token: "undefined", userid: 12 }, { token: "new" }, { token: "null", userid: 12 }]) {
    assert.throws(() => refreshCookieFromReply("kg", old, { status: 200, body: { status: 1, data }, setCookies: [] }));
  }
  assert.throws(() => refreshCookieFromReply("kg", old, { status: 200, body: { status: 0, data: { token: "x", userid: 12 } }, setCookies: [] }));
});

test("网易云刷新请求对齐 PM timestamp，同时保持 Server 平台参数覆盖", () => {
  const req = buildCredentialRefreshRequest("wy", "MUSIC_U=old; unknown=x=y; os=pc", new URL("https://example.test/wy-service/"), settings, 123456);
  assert.equal(req.target.pathname, "/wy-service/login/refresh");
  assert.equal(req.target.searchParams.get("timestamp"), "123456");
  assert.equal(req.cookie, "MUSIC_U=old; unknown=x=y; os=android; appver=9.6.22");
});

test("网易只更新响应正文 MUSIC_U，不接受响应头或其他字段", () => {
  const old = "MUSIC_U=old; unknown=x=y; __csrf=old; os=pc";
  assert.equal(refreshCookieFromReply("wy", old, { status: 200, body: { code: 200, cookie: "MUSIC_U=new=token; __csrf=changed; Path=/; HttpOnly" },
    setCookies: ["MUSIC_U=ignored; Path=/", "__csrf=ignored"] }), "MUSIC_U=new=token; unknown=x=y; __csrf=old; os=pc");
  assert.throws(() => refreshCookieFromReply("wy", old, { status: 200, body: { code: 400, cookie: "MUSIC_U=bad" }, setCookies: [] }));
  assert.throws(() => refreshCookieFromReply("wy", old, { status: 200, body: { code: 200 }, setCookies: ["MUSIC_U=new"] }));
  for (const value of ["", "null", "undefined"]) {
    assert.throws(() => refreshCookieFromReply("wy", old, { status: 200, body: { code: 200, cookie: "MUSIC_U=" + value }, setCookies: [] }));
  }
});
