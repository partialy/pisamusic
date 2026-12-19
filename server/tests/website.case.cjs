const assert = require("node:assert/strict");
const { randomUUID } = require("node:crypto");
const { readFileSync } = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const { runInNewContext } = require("node:vm");

const host = "https://pisamusic.partialy.cn";
const site = path.resolve(__dirname, "../frontend-html");
const entries = ["", "listen/", "scan/", "download/", "app-share/", "agreement/"];
const read = file => readFileSync(path.join(site, file), "utf8");

test("官网六个入口的采集加载顺序和搜索索引规则", () => {
  const sitemap = read("sitemap.xml");
  for (const entry of entries) {
    const html = read(entry + "index.html");
    const base = html.search(/<script[^>]*\bsrc=["']\/js\/api-base\.js["']/i);
    const analytics = html.search(/<script[^>]*\bsrc=["']\/js\/site-analytics\.js["']/i);
    assert.ok(base >= 0 && analytics > base, entry || "/");
    if (entry === "" || entry === "listen/") {
      assert.ok(html.includes('rel="canonical" href="' + host + "/" + entry + '"'));
      assert.match(html, /property="og:title"/);
      assert.match(html, /name="twitter:card"/);
      assert.match(html, /type="application\/ld\+json"/);
      assert.ok(sitemap.includes("<loc>" + host + "/" + entry + "</loc>"));
    }
    if (entry === "scan/" || entry === "download/") {
      assert.match(html, /name="robots" content="noindex,\s*follow"/);
      assert.ok(!sitemap.includes("<loc>" + host + "/" + entry + "</loc>"));
    }
  }
});

test("统计重试复用事件 ID，BFCache 导航保留访客并生成新事件", async () => {
  const listeners = new Map();
  const payloads = [];
  const context = {
    URL,
    crypto: { randomUUID },
    localStorage: {
      getItem() { throw new Error("禁用本地存储"); },
      setItem() { throw new Error("禁用本地存储"); },
    },
    navigator: { language: "zh-CN" },
    document: { referrer: host + "/app-share/private?code=excluded#fragment" },
    window: {
      location: new URL(host + "/scan/private?roomId=excluded#fragment"),
      __pmApiUrl: target => "https://api.example.test" + target,
      addEventListener: (type, listener) => listeners.set(type, listener),
      setTimeout: callback => callback(),
    },
    fetch: async (url, request) => {
      assert.equal(url, "https://api.example.test/api/analytics/page-view");
      assert.equal(request.method, "POST");
      payloads.push(request.body);
      return payloads.length === 1 ? { ok: false, status: 503 } : { ok: true, status: 204 };
    },
  };
  const source = read("js/site-analytics.js");
  runInNewContext(source, context);
  await new Promise(setImmediate);
  assert.equal(payloads.length, 2);
  assert.equal(payloads[0], payloads[1]);
  const initial = JSON.parse(payloads[0]);
  assert.equal(initial.path, "/scan/");
  assert.equal(initial.referrer, host + "/app-share/");
  assert.ok(!payloads[0].includes("excluded"));

  runInNewContext(source, context);
  listeners.get("pageshow")({ persisted: false });
  assert.equal(payloads.length, 2);

  listeners.get("pageshow")({ persisted: true });
  assert.equal(payloads.length, 3);
  const restored = JSON.parse(payloads[2]);
  assert.equal(restored.visitorId, initial.visitorId);
  assert.notEqual(restored.eventId, initial.eventId);
  assert.equal(restored.referrer, "");
});
