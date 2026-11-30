import { test } from "node:test";
import assert from "node:assert/strict";
import { refreshCookieFromReply } from "./refresh";

test("酷狗刷新合并字段并保留原始未知字段", () => {
  const old = "token=old; userid=12; unknown=x=y; KUGOU_API_PLATFORM=android";
  assert.equal(refreshCookieFromReply("kg", old, { status: 200, body: { status: 1, error_code: 0, data: { token: "new", userid: 12, vip_type: 1 } }, setCookies: [] }),
    "token=new; userid=12; unknown=x=y; KUGOU_API_PLATFORM=android; vip_type=1");
  assert.throws(() => refreshCookieFromReply("kg", old, { status: 200, body: { status: 0, data: { token: "x" } }, setCookies: [] }));
});

test("网易刷新只合并有效 Cookie 字段，业务失败不覆盖", () => {
  const old = "MUSIC_U=old; unknown=x=y";
  assert.equal(refreshCookieFromReply("wy", old, { status: 200, body: { code: 200, cookie: "MUSIC_U=new=token; Path=/; HttpOnly" },
    setCookies: ["MUSIC_U=newer; Path=/; Secure", "__csrf=abc; Path=/"] }), "MUSIC_U=newer; unknown=x=y; __csrf=abc");
  assert.throws(() => refreshCookieFromReply("wy", old, { status: 200, body: { code: 400, cookie: "MUSIC_U=bad" }, setCookies: [] }));
  assert.throws(() => refreshCookieFromReply("wy", old, { status: 200, body: { code: 200 }, setCookies: ["MUSIC_U=; Max-Age=0"] }));
});
