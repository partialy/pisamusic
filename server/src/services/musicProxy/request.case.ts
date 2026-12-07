import { test } from "node:test";
import assert from "node:assert/strict";
import { buildProxyTarget, requestProxyJson, publicProxyBody } from "./request";

test("受控取链路径映射和 Cookie 请求头", async () => {
  const target = buildProxyTarget("wy", new URL("https://example.test/wy-service"), "link-v1", new URLSearchParams({ id: "123", level: "lossless" }));
  assert.equal(target.href, "https://example.test/wy-service/song/url/v1?id=123&level=lossless");
  assert.throws(() => buildProxyTarget("kg", new URL("https://example.test/kg-service"), "link-v1"));
  assert.throws(() => buildProxyTarget("wy", new URL("http://example.test"), "link"));
  const reply = await requestProxyJson(target, { secret: "test", as: "test" }, {
    cookie: "MUSIC_U=a=b",
    fetcher: async (url, init) => {
      assert.equal(new URL(String(url)).searchParams.get("res-dec"), null);
      const headers = new Headers(init?.headers);
      assert.equal(headers.get("res-dec"), "1");
      assert.equal(headers.get("Cookie"), "MUSIC_U=a=b");
      assert.equal(init?.redirect, "manual");
      return new Response(JSON.stringify({ code: 200, data: [{ url: "https://music.test/audio", token: "hidden" }] }),
        { headers: { "content-type": "application/json", "set-cookie": "MUSIC_U=new; Path=/" } });
    },
  });
  assert.equal(reply.setCookies.length, 1);
  assert.deepEqual(publicProxyBody(reply.body), { code: 200, data: [{ url: "https://music.test/audio" }] });
});

test("拒绝重定向及 HTML 验证页", async () => {
  const url = new URL("https://example.test");
  const signing = { secret: "test", as: "test" };
  await assert.rejects(requestProxyJson(url, signing, { fetcher: async () => new Response(null, { status: 302, headers: { location: "https://evil.test" } }) }));
  await assert.rejects(requestProxyJson(url, signing, { fetcher: async () => new Response("<html/>", { headers: { "content-type": "text/html" } }) }));
});
