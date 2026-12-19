import { createHmac } from "node:crypto";
import http from "node:http";
import type { AddressInfo } from "node:net";
import { test } from "node:test";
import assert from "node:assert/strict";
import { createQr, pollQr, sendSms, verifySms, captureSetCookies, cookieHeader, qqCredential, type UpstreamSession, type LoginSource } from "./loginUpstream";

function verifyGatewaySignature(method: string, url: URL, headers: http.IncomingHttpHeaders, config: { secret: string; as: string }): boolean {
  const reserved = new Set(["s", "t", "n", "enc"]);
  const groups = new Map<string, string[]>();
  url.searchParams.forEach((value, key) => {
    if (reserved.has(key)) return;
    const list = groups.get(key) ?? [];
    list.push(value);
    groups.set(key, list);
  });
  const javaUrlEncode = (value: string) =>
    Buffer.from(value, "utf8")
      .toString("binary")
      .split("")
      .map(char => {
        const code = char.charCodeAt(0) & 0xff;
        if (code === 0x20) return "+";
        if ((code >= 0x41 && code <= 0x5a) || (code >= 0x61 && code <= 0x7a) || (code >= 0x30 && code <= 0x39) || code === 0x2d || code === 0x5f || code === 0x2e || code === 0x2a) {
          return String.fromCharCode(code);
        }
        return `%${code.toString(16).toUpperCase().padStart(2, "0")}`;
      })
      .join("");
  const canonicalQuery = [...groups.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .flatMap(([key, values]) => values.sort().map(value => `${javaUrlEncode(key)}=${javaUrlEncode(value)}`))
    .join("&");
  const canonical = ["v2", method.toUpperCase(), url.pathname, canonicalQuery, "", String(headers.t || ""), String(headers.n || ""), config.as].join("\n");
  const expected = createHmac("sha256", config.secret).update(canonical, "utf8").digest("base64");
  return headers.s === expected;
}
const session=(source:LoginSource):UpstreamSession=>({source,base:new URL("https://example.invalid/"),jar:new Map(),state:"READY"});
const png="data:image/png;base64,AA==";
function reply(body:unknown,cookies:string[]=[]){const h=new Headers({"Content-Type":"application/json"});for(const c of cookies)h.append("Set-Cookie",c);return new Response(JSON.stringify(body),{headers:h})}
test("KG/WY QR 创建、轮询、隔离及状态映射",async()=>{
 for(const source of ["kg","wy"] as const){
  const a=session(source),b=session(source);
  const fake:typeof fetch=async(input,init)=>{
   const url=new URL(String(input));const path=url.pathname;
   assert.ok(url.searchParams.get("pisa_login_nonce"));
   assert.ok(url.searchParams.get("timestamp"));
   assert.equal(new Headers(init?.headers).get("x-apicache-bypass"), "1");
   if(path.endsWith("/key"))return reply(source==="kg"?{status:1,data:{qrcode:"fixture-key"}}:{code:200,data:{unikey:"fixture-key"}},["device=fixture; Path=/"]);
   assert.equal(new Headers(init?.headers).get("Cookie"),"device=fixture");
   assert.equal(url.searchParams.get("key"),"fixture-key");
   if(path.endsWith("/create"))return reply({code:200,data:source==="kg"?{base64:png}:{qrimg:png}});
   return reply(source==="kg"?{status:1,data:{status:2}}:{code:802,cookie:""});
  };
  await createQr(a,fake);assert.equal(a.state,"WAIT_SCAN");assert.equal(a.image,png);assert.equal(b.jar.size,0);
  await pollQr(a,fake);assert.equal(a.state,"WAIT_CONFIRM");
 }
});
test("QQ 结构化凭据只保留于服务端并完成状态校验",async()=>{
 const a=session("qq");const fake:typeof fetch=async(input,init)=>{
 const path=new URL(String(input)).pathname;
 if(path==="/login/qrcode/qq")return reply({code:0,data:{identifier:"fixture-key",img:png}});
 if(path.endsWith("/status"))return reply({code:0,data:{event:0,done:true,credential:{musicid:12345,musickey:"fixture-key-value",loginType:2}}});
 assert.match(new Headers(init?.headers).get("Cookie")||"",/musicid=12345/);return reply({code:0,data:false});
 };
 await createQr(a,fake);await pollQr(a,fake);assert.equal(a.state,"AUTHORIZED");assert.equal(a.key,undefined);assert.equal(a.image,undefined);assert.equal(a.account,"12345");assert.equal(a.jar.get("login_type"),"1");
 const wx=session("qq");qqCredential(wx,{musicid:12345,musickey:"W_Xfixture"});assert.equal(wx.jar.get("login_type"),"2");
});
test("Set-Cookie 更新不混入属性，过期删除",()=>{
 const a=session("kg");
 captureSetCookies(a,["token=fixture=a; Path=/; HttpOnly","device=abc; Path=/", "vip_token=; Path=/"]);
 assert.equal(cookieHeader(a),"token=fixture=a; device=abc; vip_token=");
 captureSetCookies(a,["token=; Max-Age=0","device=new; Max-Age=bad; Expires=Wed, 21 Oct 2015 07:28:00 GMT"]);
 assert.equal(cookieHeader(a),"vip_token=");
});

test("酷狗扫码和短信保留设备及未知 Cookie，登录响应头覆盖 JSON 中的同名值", async () => {
  for (const method of ["qr", "sms"] as const) {
    const target = session("kg");
    const fake: typeof fetch = async (input, init) => {
      const path = new URL(String(input)).pathname;
      if (path === "/login/qr/key" || path === "/captcha/sent") {
        return reply({ status: 1, data: { qrcode: "fixture-key" } }, [
          "KUGOU_API_GUID=device; Path=/", "old_challenge=obsolete; Path=/",
        ]);
      }
      if (path === "/login/qr/create") return reply({ code: 200, data: { base64: png } });
      if (path === "/login/qr/check" || path === "/login/cellphone") {
        return reply({
          status: 1, error_code: 0, cookie: "extra_body=x=y; Path=/; blank=",
          data: { status: 4, token: "body-token", userid: 12, t1: "known-body-field", nickname: "fixture" },
        }, [
          "token=header-token; Path=/; HttpOnly", "userid=12; Path=/", "extra_header=a=b; Path=/",
          "old_challenge=; Max-Age=0; Path=/",
        ]);
      }
      assert.equal(path, "/user/vip/detail");
      const cookie = new Headers(init?.headers).get("Cookie") ?? "";
      assert.match(cookie, /token=header-token(?:;|$)/);
      assert.match(cookie, /extra_body=x=y(?:;|$)/);
      return reply({ status: 1, data: { userid: 12 } }, ["checked=1; Path=/"]);
    };
    if (method === "qr") {
      await createQr(target, fake);
      await pollQr(target, fake);
    } else {
      await sendSms(target, "13800000000", fake);
      await verifySms(target, "0001", fake);
    }
    assert.equal(target.state, "AUTHORIZED");
    assert.deepEqual(Object.fromEntries(target.jar), {
      KUGOU_API_GUID: "device", token: "header-token", userid: "12", t1: "known-body-field",
      extra_body: "x=y", blank: "", extra_header: "a=b", checked: "1",
    });
  }
});

test("网关登录请求签名覆盖查询及 POST 正文，且每次请求重新签名", async () => {
  const a = session("kg");
  a.base = new URL("https://gateway.example.invalid/music-service/kg/");
  a.signing = { secret: "fixture-signing-key", as: "fixture" };
  const nonces = new Set<string>();
  const fake: typeof fetch = async (input, init) => {
    const url = new URL(String(input)), h = new Headers(init?.headers);
    assert.equal(url.searchParams.has("res-dec"), false);
    assert.equal(h.get("res-dec"), "1");
    assert.equal(h.get("x-apicache-bypass"), "1");
    assert.ok(h.get("s")); assert.ok(h.get("t")); assert.ok(h.get("n"));
    nonces.add(h.get("n")!);
    if (url.pathname.endsWith("/key")) return reply({status:1,data:{qrcode:"fixture-key"}});
    if (url.pathname.endsWith("/create")) {
      assert.equal(url.searchParams.get("key"), "fixture-key");
      return reply({code:200,data:{base64:png}});
    }
    if (url.pathname.endsWith("/captcha/sent")) {
      assert.equal(init?.method, "POST");
      assert.equal(init?.body, JSON.stringify({mobile:"13800000000"}));
      return reply({status:1});
    }
    return reply({status:1,data:{status:1}});
  };
  await createQr(a, fake); await pollQr(a, fake);

  await sendSms(a, "13800000000", fake);
  assert.equal(nonces.size, 4);
});
test("直连不发送网关签名，上游 401 仅返回安全的阶段与状态", async () => {
  const a = session("kg");
  await assert.rejects(createQr(a, async (_input, init) => {
    const h = new Headers(init?.headers);
    for (const key of ["s","t","n","res-dec"]) assert.equal(h.has(key), false);
    return new Response("fixture-private-upstream-body", {status:401});
  }), error => {
    assert.ok(error instanceof Error);
    assert.match(error.message, /login\/qr\/key.*HTTP 401/);
    assert.doesNotMatch(error.message, /fixture-private-upstream-body/);
    return true;
  });
});

test("KG 短信 34175 进入 SELECT_ACCOUNT，选定 userid 后完成授权并清零敏感字段", async () => {
  const s = session("kg");
  const fake: typeof fetch = async (input, init) => {
    const path = new URL(String(input)).pathname;
    const body = init?.body ? JSON.parse(String(init.body)) : {};
    if (path === "/captcha/sent") return reply({ status: 1, error_code: 0 });
    if (path === "/login/cellphone") {
      if (!body.userid) {
        return reply({
          status: 0,
          error_code: 34175,
          data: { userid_list: [{ userid: 201, nickname: "A号" }, { userid: "202", nickname: "B号" }, { userid: "bad" }] },
        });
      }
      assert.equal(body.userid, "202");
      return reply({ status: 1, error_code: 0, data: { userid: 202, token: "tok202", t1: "x" } });
    }
    return reply({ status: 1, error_code: 0, data: { userid: 202 } });
  };
  await sendSms(s, "13800000000", fake);
  await verifySms(s, "654321", fake);
  assert.equal(s.state, "SELECT_ACCOUNT");
  assert.deepEqual(s.candidates, [{ userid: "201", nickname: "A号" }, { userid: "202", nickname: "B号" }]);
  await verifySms(s, s.lastCode!, fake, "202");
  assert.equal(s.state, "AUTHORIZED");
  assert.equal(s.account, "202");
  assert.equal(s.lastCode, undefined);
  assert.equal(s.candidates, undefined);
  assert.equal(s.phone, undefined);
});

test("QQ 登录真实 HTTP 严格校验：仅携带 X-ApiCache-Bypass，不附加防缓存 Query，签名及前导零正确", async () => {
  const signing = { secret: "fixture-qq-secret", as: "fixture-as" };
  const captured: Array<{ method: string; url: string; headers: http.IncomingHttpHeaders }> = [];
  let pollCount = 0;

  const allowedQuery: Record<string, string[]> = {
    "/music-service/qq/login/qrcode/qq": [],
    "/music-service/qq/login/qrcode/qq/status": ["identifier"],
    "/music-service/qq/login/phone/authcode": ["phone", "country_code"],
    "/music-service/qq/login/phone/authorize": ["phone", "auth_code"],
    "/music-service/qq/login/check_expired": [],
  };

  const host = "localhost";
  const server = http.createServer((req, res) => {
    const port = (server.address() as AddressInfo).port;
    const fullUrl = new URL(req.url || "/", `http://${host}:${port}`);
    captured.push({ method: req.method || "GET", url: fullUrl.href, headers: req.headers });

    const allowed = allowedQuery[fullUrl.pathname];
    if (allowed) {
      const keys = [...fullUrl.searchParams.keys()];
      if (keys.some(k => !allowed.includes(k))) {
        res.statusCode = 422;
        res.setHeader("Content-Type", "application/json");
        res.end(JSON.stringify({ detail: "unexpected query parameter", keys }));
        return;
      }
    }

    if (!verifyGatewaySignature(req.method || "GET", fullUrl, req.headers, signing)) {
      res.statusCode = 401;
      res.setHeader("Content-Type", "application/json");
      res.end(JSON.stringify({ error: "signature mismatch" }));
      return;
    }

    res.setHeader("Content-Type", "application/json");
    if (fullUrl.pathname.endsWith("/login/qrcode/qq")) {
      res.end(JSON.stringify({ code: 0, data: { identifier: "id+special/key=1", img: png } }));
      return;
    }
    if (fullUrl.pathname.endsWith("/login/qrcode/qq/status")) {
      pollCount += 1;
      if (pollCount === 1) {
        res.end(JSON.stringify({ code: 0, data: { event: 1, done: false } }));
      } else {
        res.end(JSON.stringify({ code: 0, data: { event: 0, done: true, credential: { musicid: 10001, musickey: "Q_H_L_qr", loginType: 2 } } }));
      }
      return;
    }
    if (fullUrl.pathname.endsWith("/login/phone/authcode")) {
      res.end(JSON.stringify({ code: 0, data: { event: 0 } }));
      return;
    }
    if (fullUrl.pathname.endsWith("/login/phone/authorize")) {
      res.end(JSON.stringify({ code: 0, data: { musicid: 20002, musickey: "Q_H_L_sms", loginType: 2 } }));
      return;
    }
    if (fullUrl.pathname.endsWith("/login/check_expired")) {
      res.end(JSON.stringify({ code: 0, data: { expired: false } }));
      return;
    }
    res.statusCode = 404;
    res.end("{}");
  });

  await new Promise<void>(resolve => server.listen(0, host, resolve));
  const port = (server.address() as AddressInfo).port;
  const base = new URL(`http://${host}:${port}/music-service/qq/`);

  try {
    const sQr: UpstreamSession = { source: "qq", base, signing, jar: new Map(), state: "READY" };
    await createQr(sQr);
    assert.equal(sQr.state, "WAIT_SCAN");
    await pollQr(sQr);
    assert.equal(sQr.state, "WAIT_SCAN");
    await pollQr(sQr);
    assert.equal(sQr.state, "AUTHORIZED");
    assert.equal(sQr.account, "10001");

    const sSms: UpstreamSession = { source: "qq", base, signing, jar: new Map(), state: "READY" };
    await sendSms(sSms, "13800000000");
    assert.equal(sSms.state, "SMS_SENT");
    await verifySms(sSms, "001234");
    assert.equal(sSms.state, "AUTHORIZED");
    assert.equal(sSms.account, "20002");

    assert.equal(captured.length, 7);
    for (const item of captured) {
      const parsed = new URL(item.url);
      assert.equal(item.headers["x-apicache-bypass"], "1");
      assert.match(String(item.headers["cache-control"]), /no-store/);
      assert.equal(parsed.searchParams.has("timestamp"), false);
      assert.equal(parsed.searchParams.has("pisa_login_nonce"), false);
      assert.equal(parsed.searchParams.has("T"), false);
      assert.equal(parsed.searchParams.has("t"), false);
    }

    const statusCalls = captured.filter(c => new URL(c.url).pathname.endsWith("/login/qrcode/qq/status"));
    assert.equal(statusCalls.length, 2);
    assert.equal(new URL(statusCalls[0].url).searchParams.get("identifier"), "id+special/key=1");
    assert.equal(new URL(statusCalls[1].url).searchParams.get("identifier"), "id+special/key=1");

    const smsSend = captured.find(c => new URL(c.url).pathname.endsWith("/login/phone/authcode"))!;
    assert.equal(new URL(smsSend.url).searchParams.get("phone"), "13800000000");
    assert.equal(new URL(smsSend.url).searchParams.get("country_code"), "86");

    const smsAuth = captured.find(c => new URL(c.url).pathname.endsWith("/login/phone/authorize"))!;
    assert.equal(new URL(smsAuth.url).searchParams.get("phone"), "13800000000");
    assert.equal(new URL(smsAuth.url).searchParams.get("auth_code"), "001234");

    const checks = captured.filter(c => new URL(c.url).pathname.endsWith("/login/check_expired"));
    assert.equal(checks.length, 2);
    assert.match(String(checks[0].headers["x-music-credential"]), /musicid=10001/);
    assert.match(String(checks[1].headers["x-music-credential"]), /musicid=20002/);
  } finally {
    await new Promise<void>(resolve => server.close(() => resolve()));
  }
});
