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

test("官网主下载和加速下载保留站点与归因，只在加速线路附加 route", () => {
  const window = { location: new URL(`${host}/?code=ABC123`) };
  runInNewContext(read("js/api-base.js"), { window, URL, URLSearchParams });
  const main = new URL(window.__pmBuildDownloadUrl("android"));
  const backup = new URL(window.__pmBuildDownloadUrl("desktop", { backup: true }));
  assert.equal(main.pathname, "/api/config/download/android");
  assert.equal(backup.pathname, "/api/config/download/desktop");
  assert.equal(main.searchParams.has("route"), false);
  assert.equal(backup.searchParams.get("route"), "backup");
  for (const link of [main, backup]) {
    assert.equal(link.searchParams.get("code"), "ABC123");
    assert.equal(link.searchParams.get("site"), "pisamusic.partialy.cn");
  }
});

test("官网首页包含四平台下载卡片、首屏按钮与加速下载弹窗入口", () => {
  const html = read("index.html");
  for (const platform of ["android", "desktop", "ios", "mac"]) {
    assert.ok(html.includes(`data-download-card="${platform}"`), platform);
  }
  for (const id of ["heroAndroidBtn", "heroDesktopBtn", "heroIosBtn", "heroMacBtn"]) {
    assert.ok(html.includes(`id="${id}"`), id);
  }
  assert.ok(html.includes("下载速度太慢？"));
  assert.ok(html.includes("试试加速下载"));
  assert.ok(html.includes("data-open-download-acceleration"));
  assert.ok(html.includes('src="/js/download-acceleration.js"'));
  const listenHtml = read("listen/index.html");
  assert.ok(listenHtml.includes('data-apple-download="ios"'));
  assert.ok(listenHtml.includes('data-apple-download="mac"'));
  assert.ok(listenHtml.includes("下载速度太慢？"));
  assert.ok(listenHtml.includes("试试加速下载"));
});

test("加速弹窗与 Apple 占位按钮按接口状态自动启用", async () => {
  const makeClassList = (initial = []) => {
    const set = new Set(initial);
    return {
      toggle: (name, force) => {
        if (force === undefined) set.has(name) ? set.delete(name) : set.add(name);
        else if (force) set.add(name);
        else set.delete(name);
      },
      contains: (name) => set.has(name),
    };
  };
  const makeEl = (attrs = {}, initialClasses = []) => {
    const listeners = new Map();
    const span = { textContent: "" };
    const attrMap = new Map(Object.entries(attrs));
    return {
      dataset: { appleDownload: attrs["data-apple-download"] || "" },
      attrs: attrMap,
      classList: makeClassList(initialClasses),
      disabled: true,
      hidden: false,
      open: false,
      href: "",
      textContent: "",
      innerHTML: "",
      span,
      setAttribute(name, value) { attrMap.set(name, String(value)); },
      getAttribute(name) { return attrMap.get(name); },
      removeAttribute(name) { attrMap.delete(name); if (name === "href") this.href = ""; },
      querySelector(sel) { return sel === "span" || sel === "small" ? span : null; },
      addEventListener(type, fn) { listeners.set(type, fn); },
      trigger(type, event = {}) { listeners.get(type)?.({ target: this, ...event }); },
      showModal() { this.open = true; },
      close() { this.open = false; listeners.get("close")?.({}); },
    };
  };

  const iosLink = makeEl({ "data-apple-download": "ios", "aria-disabled": "true" }, ["pill-cta-disabled"]);
  const macLink = makeEl({ "data-apple-download": "mac", "aria-disabled": "true" }, ["pill-cta-disabled"]);
  const openBtn = makeEl();
  const statusEl = makeEl();
  const optionButtons = new Map(["android", "desktop", "ios", "mac"].map((key) => [key, makeEl()]));
  const dialog = makeEl();
  dialog.querySelector = (sel) => {
    if (sel === "[role='status']") return statusEl;
    const match = /\[data-acceleration-platform="([^"]+)"\]/.exec(sel);
    return match ? optionButtons.get(match[1]) : null;
  };
  const assigned = [];
  const window = {
    location: { assign: (url) => assigned.push(url) },
    __pmApiUrl: (p) => `https://api.example.test${p}`,
    __pmBuildDownloadUrl: (platform, { backup = false } = {}) =>
      `https://api.example.test/api/config/download/${platform}${backup ? "?route=backup" : ""}`,
  };
  const document = {
    body: { append() {} },
    createElement: () => dialog,
    querySelectorAll: (sel) => {
      if (sel === "[data-apple-download]") return [iosLink, macLink];
      if (sel === "[data-open-download-acceleration]") return [openBtn];
      return [];
    },
  };
  let mockReleases = {
    android: { available: true, downloadUrl: "https://api.example.test/a.apk", latestVersion: "2.0.0", backupDownloadAvailable: true },
    desktop: { available: true, downloadUrl: "https://api.example.test/w.exe", latestVersion: "1.5.0", backupDownloadAvailable: false },
    ios: { available: false, downloadUrl: "", latestVersion: "", backupDownloadAvailable: false },
    mac: { available: false, downloadUrl: "", latestVersion: "", backupDownloadAvailable: false },
  };
  runInNewContext(read("js/download-acceleration.js"), {
    window,
    document,
    AbortController,
    fetch: async () => ({ ok: true, json: async () => ({ success: true, data: mockReleases }) }),
  });

  openBtn.trigger("click");
  await new Promise(setImmediate);
  assert.equal(optionButtons.get("android").disabled, false);
  assert.equal(optionButtons.get("android").span.textContent, "2.0.0 · 加速下载");
  assert.equal(optionButtons.get("desktop").disabled, true);
  assert.equal(optionButtons.get("desktop").span.textContent, "暂无加速线路");
  assert.equal(optionButtons.get("ios").disabled, true);
  assert.equal(optionButtons.get("ios").span.textContent, "即将开放");
  assert.equal(optionButtons.get("mac").disabled, true);
  assert.equal(optionButtons.get("mac").span.textContent, "即将开放");
  assert.equal(iosLink.classList.contains("pill-cta-disabled"), true);
  assert.equal(iosLink.span.textContent, "iOS 即将开放");
  assert.equal(macLink.classList.contains("pill-cta-disabled"), true);
  assert.equal(macLink.span.textContent, "Mac 即将开放");

  dialog.close();
  mockReleases = {
    ...mockReleases,
    ios: { available: true, downloadUrl: "https://api.example.test/p.ipa", latestVersion: "1.0.0", backupDownloadAvailable: false },
    mac: { available: true, downloadUrl: "https://api.example.test/p.dmg", latestVersion: "1.0.0", backupDownloadAvailable: true },
  };
  openBtn.trigger("click");
  await new Promise(setImmediate);
  assert.equal(iosLink.classList.contains("pill-cta-disabled"), false);
  assert.equal(iosLink.span.textContent, "下载 iOS");
  assert.equal(iosLink.href, "https://api.example.test/api/config/download/ios");
  assert.equal(macLink.classList.contains("pill-cta-disabled"), false);
  assert.equal(macLink.span.textContent, "下载 Mac");
  assert.equal(macLink.href, "https://api.example.test/api/config/download/mac");
  assert.equal(optionButtons.get("ios").disabled, true);
  assert.equal(optionButtons.get("ios").span.textContent, "暂无加速线路");
  assert.equal(optionButtons.get("mac").disabled, false);
  assert.equal(optionButtons.get("mac").span.textContent, "1.0.0 · 加速下载");

  optionButtons.get("mac").trigger("click");
  assert.equal(dialog.open, false);
  assert.deepEqual(assigned, ["https://api.example.test/api/config/download/mac?route=backup"]);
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
