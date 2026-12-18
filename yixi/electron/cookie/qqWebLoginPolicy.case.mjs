import assert from "node:assert/strict";
import { test } from "vitest";
import { pickQqMusicSession, isQqLoginNavigation } from "./qqWebLoginPolicy.ts";
test("QQ official HTTPS navigation only", () => {
 for (const url of ["https://y.qq.com/","https://xui.ptlogin2.qq.com/","https://open.weixin.qq.com/connect/qrconnect"]) assert.equal(isQqLoginNavigation(url), true);
 for (const url of ["http://y.qq.com/","https://y.qq.com.evil.test/","https://fake@y.qq.com/","https://y.qq.com:8443/","file:///tmp/a","javascript:alert(1)"]) assert.equal(isQqLoginNavigation(url), false);
});
test("music-specific candidate requires identity and music key; generic cookies ignored", () => {
 const items = [{name:"uin",value:"o000123"},{name:"qm_keyst",value:"synthetic-key"},{name:"p_skey",value:"not-music"},{name:"other",value:"ignored"}];
 assert.deepEqual(pickQqMusicSession(items), {cookie:"uin=o000123; qm_keyst=synthetic-key",userId:"123"});
 assert.equal(pickQqMusicSession([{name:"uin",value:"123"},{name:"p_skey",value:"x"}]),null);
 assert.equal(pickQqMusicSession([{name:"uin",value:"123"},{name:"qm_keyst",value:"invalid;injection"}]),null);
 assert.equal(pickQqMusicSession([{name:"qm_keyst",value:"x"}]),null);
});
