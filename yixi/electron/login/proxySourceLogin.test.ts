import { createHmac } from "node:crypto";
import http from "node:http";
import type { AddressInfo } from "node:net";
import { describe, expect, it } from "vitest";
import { SessionCookieJar, requestProxyLogin, type ProxyEndpointSnapshot } from "./proxyLoginTransport";
import { serializeQqCredential, startProxyQrLogin, pollProxyQrLogin, sendProxySms, verifyProxySms, type ProxySourceSession } from "./proxySourceLogin";

function verifyGatewaySignature(
  method: string,
  url: URL,
  headers: http.IncomingHttpHeaders,
  config: { secret: string; as: string },
): boolean {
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
      .map((char) => {
        const code = char.charCodeAt(0) & 0xff;
        if (code === 0x20) return "+";
        if (
          (code >= 0x41 && code <= 0x5a) ||
          (code >= 0x61 && code <= 0x7a) ||
          (code >= 0x30 && code <= 0x39) ||
          code === 0x2d ||
          code === 0x5f ||
          code === 0x2e ||
          code === 0x2a
        ) {
          return String.fromCharCode(code);
        }
        return `%${code.toString(16).toUpperCase().padStart(2, "0")}`;
      })
      .join("");
  const canonicalQuery = [...groups.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .flatMap(([key, values]) => values.sort().map((value) => `${javaUrlEncode(key)}=${javaUrlEncode(value)}`))
    .join("&");
  const canonical = [
    "v2",
    method.toUpperCase(),
    url.pathname,
    canonicalQuery,
    "",
    String(headers.t || ""),
    String(headers.n || ""),
    config.as,
  ].join("\n");
  const expected = createHmac("sha256", config.secret).update(canonical, "utf8").digest("base64");
  return headers.s === expected;
}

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

  it("sends QQ login requests via real HTTP with X-ApiCache-Bypass header, strict query validation, valid gateway signature, and isolated sessions", async () => {
    const gatewaySign = { secret: "fixture-qq-secret", as: "yixivip" };
    const captured: Array<{ method: string; url: string; headers: http.IncomingHttpHeaders }> = [];
    let pollCount = 0;

    const strictAllowed: Record<string, string[]> = {
      "/music-service/qq/login/qrcode/qq": [],
      "/music-service/qq/login/qrcode/qq/status": ["identifier"],
      "/music-service/qq/login/phone/authcode": ["phone", "country_code"],
      "/music-service/qq/login/phone/authorize": ["phone", "auth_code"],
      "/music-service/qq/login/check_expired": [],
      "/music-service/qq/login/refresh_credential": [],
      "/music-service/qq/search/search_by_type": ["keyword", "search_type", "page", "num", "highlight"],
    };

    const host = "localhost";
    const server = http.createServer((req, res) => {
      const port = (server.address() as AddressInfo).port;
      const fullUrl = new URL(req.url || "/", `http://${host}:${port}`);
      captured.push({ method: req.method || "GET", url: fullUrl.href, headers: req.headers });

      const allowed = strictAllowed[fullUrl.pathname];
      if (allowed) {
        const keys = [...fullUrl.searchParams.keys()];
        if (keys.some((k) => !allowed.includes(k))) {
          res.statusCode = 422;
          res.setHeader("Content-Type", "application/json");
          res.end(JSON.stringify({ detail: "unexpected query parameter", keys }));
          return;
        }
      }

      if (!verifyGatewaySignature(req.method || "GET", fullUrl, req.headers, gatewaySign)) {
        res.statusCode = 401;
        res.setHeader("Content-Type", "application/json");
        res.end(JSON.stringify({ error: "bad signature" }));
        return;
      }

      res.setHeader("Content-Type", "application/json");
      if (fullUrl.pathname === "/music-service/qq/login/qrcode/qq") {
        res.end(JSON.stringify({ code: 0, data: { identifier: "id+a/b=1", img: png } }));
        return;
      }
      if (fullUrl.pathname === "/music-service/qq/login/qrcode/qq/status") {
        pollCount += 1;
        if (pollCount === 1) {
          res.end(JSON.stringify({ code: 0, data: { event: 1, done: false } }));
        } else {
          res.end(
            JSON.stringify({
              code: 0,
              data: {
                event: 0,
                done: true,
                credential: { musicid: "10086", musickey: "Q_H_L_qr_key", loginType: 2 },
              },
            }),
          );
        }
        return;
      }
      if (fullUrl.pathname === "/music-service/qq/login/phone/authcode") {
        res.end(JSON.stringify({ code: 0, data: { event: 0 } }));
        return;
      }
      if (fullUrl.pathname === "/music-service/qq/login/phone/authorize") {
        res.end(
          JSON.stringify({
            code: 0,
            data: { musicid: "20088", musickey: "Q_H_L_sms_key", loginType: 2 },
          }),
        );
        return;
      }
      if (fullUrl.pathname === "/music-service/qq/login/check_expired") {
        res.end(JSON.stringify({ code: 0, data: { expired: false } }));
        return;
      }
      if (fullUrl.pathname === "/music-service/qq/login/refresh_credential") {
        res.end(
          JSON.stringify({
            code: 0,
            data: { musicid: "10086", str_musicid: "10086", musickey: "Q_H_L_refreshed", loginType: 2 },
          }),
        );
        return;
      }
      if (fullUrl.pathname === "/music-service/qq/search/search_by_type") {
        res.end(JSON.stringify({ code: 0, data: { song: [] } }));
        return;
      }
      res.statusCode = 404;
      res.end("{}");
    });

    await new Promise<void>((resolve) => server.listen(0, host, resolve));
    const port = (server.address() as AddressInfo).port;
    const baseUrl = `http://${host}:${port}/music-service/`;
    const qqEndpoint: ProxyEndpointSnapshot = { source: "qq", baseUrl, gatewaySign };

    try {
      const sessionA: ProxySourceSession = {
        source: "qq",
        method: "qr",
        endpoint: qqEndpoint,
        jar: new SessionCookieJar(),
        state: "READY",
        attempts: 0,
        expiresAt: Date.now() + 60_000,
      };
      await startProxyQrLogin(sessionA);
      expect(sessionA.state).toBe("WAIT_SCAN");
      await pollProxyQrLogin(sessionA);
      expect(sessionA.state).toBe("WAIT_SCAN");
      await pollProxyQrLogin(sessionA);
      expect(sessionA.state).toBe("AUTHORIZED");
      expect(sessionA.authorized?.accountId).toBe("10086");

      const sessionB: ProxySourceSession = {
        source: "qq",
        method: "sms",
        endpoint: qqEndpoint,
        jar: new SessionCookieJar(),
        state: "READY",
        attempts: 0,
        expiresAt: Date.now() + 60_000,
      };
      await sendProxySms(sessionB, "13800000000");
      expect(sessionB.state).toBe("SMS_SENT");
      await verifyProxySms(sessionB, "001234");
      expect(sessionB.state).toBe("AUTHORIZED");
      expect(sessionB.authorized?.accountId).toBe("20088");
      expect(sessionA.jar.size).toBe(0);
      expect(sessionB.jar.size).toBe(0);

      const refreshJar = new SessionCookieJar();
      refreshJar.set("musicid", "10086");
      refreshJar.set("musickey", "Q_H_L_qr_key");
      const refreshRes = await requestProxyLogin(qqEndpoint, refreshJar, "qq/login/refresh_credential", {
        method: "GET",
        credentialHeader: "X-Music-Credential",
      });
      expect(refreshRes.status).toBe(200);

      expect(captured.length).toBe(8);
      for (const item of captured) {
        const parsed = new URL(item.url);
        expect(item.headers["x-apicache-bypass"]).toBe("1");
        expect(String(item.headers["cache-control"])).toContain("no-store");
        expect(parsed.searchParams.has("timestamp")).toBe(false);
        expect(parsed.searchParams.has("pisa_login_nonce")).toBe(false);
        expect(parsed.searchParams.has("T")).toBe(false);
        expect(parsed.searchParams.has("t")).toBe(false);
      }

      const statusCalls = captured.filter((c) => new URL(c.url).pathname.endsWith("/login/qrcode/qq/status"));
      expect(statusCalls.length).toBe(2);
      expect(new URL(statusCalls[0].url).searchParams.get("identifier")).toBe("id+a/b=1");
      expect(new URL(statusCalls[1].url).searchParams.get("identifier")).toBe("id+a/b=1");

      const smsSend = captured.find((c) => new URL(c.url).pathname.endsWith("/login/phone/authcode"))!;
      expect(new URL(smsSend.url).searchParams.get("phone")).toBe("13800000000");
      expect(new URL(smsSend.url).searchParams.get("country_code")).toBe("86");

      const smsAuth = captured.find((c) => new URL(c.url).pathname.endsWith("/login/phone/authorize"))!;
      expect(new URL(smsAuth.url).searchParams.get("phone")).toBe("13800000000");
      expect(new URL(smsAuth.url).searchParams.get("auth_code")).toBe("001234");

      const checks = captured.filter((c) => new URL(c.url).pathname.endsWith("/login/check_expired"));
      expect(checks.length).toBe(2);
      expect(String(checks[0].headers["x-music-credential"])).toContain("musicid=10086");
      expect(String(checks[1].headers["x-music-credential"])).toContain("musicid=20088");
    } finally {
      await new Promise<void>((resolve) => server.close(() => resolve()));
    }
  });
});
