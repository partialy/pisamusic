import { describe, expect, it } from "vitest";
import { SessionCookieJar, requestProxyLogin, type ProxyEndpointSnapshot } from "./proxyLoginTransport";
import { serializeQqCredential, startProxyQrLogin, pollProxyQrLogin, type ProxySourceSession } from "./proxySourceLogin";

const png = "data:image/png;base64,AA==";

function mockEndpoint(source: "wy" | "qq"): ProxyEndpointSnapshot {
  return {
    source,
    baseUrl: "https://gateway.example.invalid/music-service/",
    gatewaySign: { secret: "fixture-secret", as: "yixivip" },
  };
}

describe("proxySourceLogin & transport", () => {
  it("attaches unique pisa_login_nonce and bypass headers on every request", async () => {
    const nonces = new Set<string>();
    const jar = new SessionCookieJar();
    const ep = mockEndpoint("wy");
    const fetcher: typeof fetch = async (input, init) => {
      const url = new URL(String(input));
      const nonce = url.searchParams.get("pisa_login_nonce");
      expect(nonce).toBeTruthy();
      expect(url.searchParams.get("timestamp")).toBeTruthy();
      nonces.add(nonce!);
      const h = new Headers(init?.headers);
      expect(h.get("x-apicache-bypass")).toBe("1");
      expect(h.get("cache-control")).toContain("no-store");
      return new Response(JSON.stringify({ code: 200 }), { status: 200 });
    };
    await requestProxyLogin(ep, jar, "login/qr/key", { fetcher });
    await requestProxyLogin(ep, jar, "login/qr/key", { fetcher });
    expect(nonces.size).toBe(2);
  });

  it("isolates WY concurrent sessions and validates terminal MUSIC_U", async () => {
    const sA: ProxySourceSession = {
      source: "wy",
      method: "qr",
      endpoint: mockEndpoint("wy"),
      jar: new SessionCookieJar(),
      state: "READY",
      attempts: 0,
      expiresAt: Date.now() + 60_000,
    };
    const sB: ProxySourceSession = {
      source: "wy",
      method: "qr",
      endpoint: mockEndpoint("wy"),
      jar: new SessionCookieJar(),
      state: "READY",
      attempts: 0,
      expiresAt: Date.now() + 60_000,
    };

    const fetcher: typeof fetch = async (input) => {
      const url = new URL(String(input));
      if (url.pathname.endsWith("/login/qr/key")) {
        return new Response(JSON.stringify({ code: 200, data: { unikey: "key-1" } }));
      }
      if (url.pathname.endsWith("/login/qr/create")) {
        return new Response(JSON.stringify({ code: 200, data: { qrimg: png } }));
      }
      if (url.pathname.endsWith("/login/qr/check")) {
        return new Response(JSON.stringify({ code: 803, cookie: "MUSIC_U=fresh-u-1" }));
      }
      if (url.pathname.endsWith("/user/account")) {
        return new Response(JSON.stringify({ code: 200, account: { id: 1001 }, profile: { userId: 1001, nickname: "A" } }));
      }
      return new Response("{}", { status: 404 });
    };

    await startProxyQrLogin(sA, undefined, fetcher);
    expect(sA.state).toBe("WAIT_SCAN");
    expect(sB.jar.size).toBe(0);
    await pollProxyQrLogin(sA, undefined, fetcher);
    expect(sA.state).toBe("AUTHORIZED");
    expect(sA.authorized?.accountId).toBe("1001");
    expect(sA.authorized?.cookie).toBe("MUSIC_U=fresh-u-1");
  });

  it("serializes QQ credential with string UID and distinct login_type/loginType", () => {
    const qq = serializeQqCredential({
      musicid: "9007199254740993123",
      musickey: "Q_H_L_12345",
      refresh_token: "rt",
      loginType: 2,
    });
    expect(qq.accountId).toBe("9007199254740993123");
    expect(qq.cookie).toContain("login_type=1");
    expect(qq.cookie).toContain("loginType=2");
    expect(qq.cookie).toContain("uin=9007199254740993123");

    const wx = serializeQqCredential({
      musicid: 123456,
      musickey: "W_X_999",
    });
    expect(wx.cookie).toContain("login_type=2");
    expect(wx.cookie).toContain("loginType=1");
    expect(wx.cookie).toContain("wxuin=123456");
  });
});
