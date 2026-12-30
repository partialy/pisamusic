import assert from "node:assert/strict";
import { test } from "node:test";
import type { BootstrapConfig } from "../../db/configStore";
import { evaluateContributionDiagnostic } from "./contributionValidation";
import { diagnoseCredential } from "./diagnosticUpstream";
import type { CredentialDiagnosticStep } from "./diagnosticTypes";
import { publicSubmissionDiagnosticStep } from "./submissionDiagnostic";

const bootstrap: BootstrapConfig = {
  version: "test", updatedAt: 0, musicService: { enabledSources: ["qq"] },
  endpoints: { msBaseUrl: "https://example.test/music-service/", kgBaseUrl: "https://example.test/kg-service/", wyBaseUrl: "https://example.test/wy-service/" },
  gatewaySign: { secret: "test", as: "test" },
};

test("QQ 个人检测走签名 Python 直连，资料兜底只读取本人歌单", async () => {
  const cookie = "uin=123; qm_keyst=example-key";
  const paths: string[] = [];
  const result = await diagnoseCredential("qq", "profile", cookie, bootstrap, { fetcher: async (target, init) => {
    const path = new URL(String(target)).pathname;
    paths.push(path);
    assert.match(new Headers(init?.headers).get("X-Music-Credential") ?? "", /musicid=123.*musickey=example-key/);
    assert.ok(new Headers(init?.headers).get("s"));
    assert.equal(init?.redirect, "manual");
    if (path.endsWith("/login/check_expired")) return Response.json({ code: 0, data: { expired: false } });
    if (path.endsWith("/get_vip_info")) return Response.json({ code: 0, data: { svip: 1, token: "private" } });
    return Response.json({ code: 0, data: { playlists: [
      { uin: "888", nick: "另一个用户", avatar: "https://q1.qlogo.cn/other" },
      { uin: "123", nick: "测试账号", avatar: "https://q1.qlogo.cn/own" },
    ] } });
  } });
  assert.deepEqual(paths, ["/music-service/qq/login/check_expired", "/music-service/qq/user/get_vip_info", "/music-service/qq/user/123/created_songlists"]);
  assert.equal(result.status, "valid");
  assert.deepEqual(result.profile, {
    accountId: "123", nickname: "测试账号", avatarUrl: "https://q1.qlogo.cn/own", isVip: true,
    vipDetails: [{ label: "绿钻 SVIP", status: "active", expiresAt: null, note: "上游未提供到期时间" }],
    detail: { svip: true, vip: null, hugeVip: null, hugeVipEnd: null },
  });
  assert.ok(!JSON.stringify(result).includes("private"));
});

test("已知 QQ 布尔信封、酷狗会员详情 502 与网易账号 301 正确判定登录态", async () => {
  const legacy = await diagnoseCredential("qq", "login", "uin=123; qm_keyst=example", bootstrap,
    { fetcher: async () => Response.json({ code: -1, data: null }) });
  assert.equal(legacy.status, "unavailable");
  const failed = await diagnoseCredential("kg", "login", "userid=123; token=example", bootstrap, { fetcher: async (target, init) => {
    assert.equal(new URL(String(target)).pathname, "/kg-service/user/vip/detail");
    assert.equal(new Headers(init?.headers).get("x-apicache-bypass"), "1");
    return Response.json({ data: { errmsg: "params invalid" }, status: 0, error_code: 20017 }, { status: 502 });
  } });
  assert.equal(failed.status, "expired");
  assert.equal(failed.httpStatus, 502);
  const raw502 = await diagnoseCredential("kg", "membership", "userid=123; token=example", bootstrap, {fetcher:async()=>new Response("Bad Gateway",{status:502})});
  assert.equal(raw502.status,"expired");
  const unavailable = await diagnoseCredential("kg", "login", "userid=123; token=example", bootstrap,
    { fetcher: async () => { throw Error("transport"); } });
  assert.equal(unavailable.status, "unavailable");
  const wy = await diagnoseCredential("wy", "login", "MUSIC_U=example", bootstrap,
    { fetcher: async () => Response.json({ code: 301 }) });
  assert.equal(wy.status, "expired");
});

test("网易云资料检查使用已核对的本人 UID 查询会员期限", async () => {
  const now = Date.now();
  const result = await diagnoseCredential("wy", "profile", "MUSIC_U=example", bootstrap, { fetcher: async target => {
    const url = new URL(String(target));
    if (url.pathname.endsWith("/user/account")) return Response.json({ code: 200, account: { id: 123 },
      profile: { userId: 123, nickname: "测试账号", avatarUrl: "http://p1.music.126.net/avatar" } });
    assert.equal(url.pathname, "/wy-service/vip/info/v2");
    assert.equal(url.searchParams.get("uid"), "123");
    return Response.json({ code: 200, data: { now, musicPackage: { expireTime: now + 86400000 } } });
  } });
  assert.equal(result.status, "valid");
  assert.deepEqual(result.profile, {
    accountId: "123", nickname: "测试账号", avatarUrl: "https://p1.music.126.net/avatar", isVip: true,
    vipExpiresAt: now + 86400000,
    vipDetails: [{ label: "音乐包", status: "active", expiresAt: now + 86400000, rawExpire: now + 86400000 }],
    detail: { sourceEndpoint: "v2", vipEnd: now + 86400000 },
  });
});

test("网易云投稿按已返回的音乐会员状态判定省略产品的 v2 响应", async t => {
  const now = Date.now();
  const expired = { expireTime: now - 1 };
  const cases = [
    { name: "黑胶与音乐包均已过期且省略 redplus", data: { associator: expired, musicPackage: expired, redVipLevel: 2 }, status: "unknown" },
    { name: "明确没有音乐包且省略其他产品", data: { musicPackage: null }, status: "unknown" },
    { name: "全部产品明确无效", data: { associator: expired, musicPackage: null, redplus: expired }, status: "no_vip" },
    { name: "部分返回的音乐包仍有效", data: { musicPackage: { expireTime: now + 86_400_000 } }, status: "passed" },
    { name: "响应仅含有声书权益", data: { voiceBookVip: expired }, status: "unknown" },
    { name: "实际返回的音乐会员有效期格式错误", data: { associator: expired, redplus: {} }, status: "unknown" },
  ];
  for (const { name, data, status } of cases) {
    await t.test(name, async () => {
      const result = await diagnoseCredential("wy", "membership", "MUSIC_U=example", bootstrap, { fetcher: async target => {
        const url = new URL(String(target));
        if (url.pathname.endsWith("/user/account")) return Response.json({ code: 200, account: { id: 123 }, profile: { userId: 123 } });
        assert.equal(url.pathname, "/wy-service/vip/info/v2");
        assert.equal(url.searchParams.get("uid"), "123");
        return Response.json({ code: 200, data: { userId: 123, now, ...data } });
      } });
      const check = evaluateContributionDiagnostic(result, 0);
      assert.equal(check.status, status);
      assert.equal(check.accountId, "123");
    });
  }
});

test("待审酷狗响应完整保留上游响应头与正文供管理员排查", async () => {
  const cookie = "userid=123; token=candidate-secret";
  const steps: CredentialDiagnosticStep[] = [];
  const result = await diagnoseCredential("kg", "membership", cookie, bootstrap, {
    onStep: step => steps.push(step),
    fetcher: async (_target, reqOpts) => {
      assert.equal(new Headers(reqOpts?.headers).get("Cookie"), cookie);
      return Response.json({ status: 0, error_code: 20017,
        data: { errmsg: "params invalid", token: "candidate-secret", msg: cookie }, cookie },
        { status: 502, headers: { "Set-Cookie": "token=reply-secret", "X-Upstream-Info": cookie } });
    },
  });
  assert.equal(result.status, "expired");
  assert.equal(steps.length, 1);
  const step = publicSubmissionDiagnosticStep(steps[0]);
  assert.equal(step.path, "/kg-service/user/vip/detail");
  assert.equal(step.httpStatus, 502);
  assert.equal(step.headers["x-upstream-info"], cookie);
  assert.deepEqual(step.setCookies, ["token=reply-secret"]);
  assert.deepEqual(step.body, { status: 0, error_code: 20017, data: { errmsg: "params invalid", token: "candidate-secret", msg: cookie }, cookie });
  assert.equal(step.truncated, false);
  assert.equal(step.error, undefined);
});

test("酷狗缺少会员接口 UID 时核对本人资料，拒绝其他账号的资料", async () => {
  const result = await diagnoseCredential("kg", "profile", "userid=123; token=example", bootstrap, { fetcher: async target => {
    const path = new URL(String(target)).pathname;
    if (path.endsWith("/user/vip/detail")) return Response.json({ status: 1, error_code: 0, data: { is_vip: 1 } });
    assert.equal(path, "/music-service/kg/user/info");
    return Response.json({ status: 1, error_code: 0, data: { userid: 456, nickname: "其他账号" } });
  } });
  assert.equal(result.status, "invalid");
  assert.equal(result.profile, undefined);
});

test("酷狗从 music-service 读取昵称头像和独立原始响应", async () => {
  const steps: CredentialDiagnosticStep[] = [];
  const result = await diagnoseCredential("kg", "profile", "userid=123; token=example", bootstrap, {
    onStep: step => steps.push(step),
    fetcher: async target => {
      const path = new URL(String(target)).pathname;
      if (path.endsWith("/user/vip/detail")) return Response.json({ status: 1, error_code: 0, data: { userid: 123, is_vip: 1 } });
      assert.equal(path, "/music-service/kg/user/info");
      return Response.json({ status: 1, error_code: 0, data: { userid: 123, nickname: "测试账号", pic: "https://imge.kugou.com/avatar", login_mobile: "test-private-value" } });
    },
  });
  assert.equal(result.status, "valid");
  assert.deepEqual(result.profile, {
    accountId: "123", nickname: "测试账号", avatarUrl: "https://imge.kugou.com/avatar", isVip: true,
    vipDetails: [{ label: "基础会员", status: "active", expiresAt: null, note: "上游未提供到期时间" }],
    detail: { isVip: true, vipType: null, vipEnd: null },
  });
  assert.ok(!JSON.stringify(result).includes("test-private-value"));
  assert.ok(steps[1]?.response?.body.includes("test-private-value"));
});

test("将资料接口的非 JSON 404 响应原样保留", async () => {
  const steps: CredentialDiagnosticStep[] = [];
  const raw = "<pre>Cannot GET /user/info</pre>";
  const result = await diagnoseCredential("kg", "profile", "userid=123; token=example", bootstrap, {
    onStep: step => steps.push(step),
    fetcher: async target => new URL(String(target)).pathname.endsWith("/user/vip/detail")
      ? Response.json({ status: 1, error_code: 0, data: { userid: 123, is_vip: 1 } })
      : new Response(raw, { status: 404, headers: { "content-type": "text/html" } }),
  });
  assert.equal(result.status, "partial");
  assert.equal(steps[1]?.response?.status, 404);
  assert.equal(steps[1]?.response?.body, raw);
  assert.equal(steps[2]?.path, "/kg-service/user/info");
});
