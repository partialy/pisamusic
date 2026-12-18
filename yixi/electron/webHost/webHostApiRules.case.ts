import assert from "node:assert/strict";
import { test } from "vitest";
import { authorizeProxyRequest, documentOrigin, parseProxyPolicy } from "./webHostApiRules";

const policy = parseProxyPolicy({
  enabled: true, version: 1, updatedAt: 1,
  rules: [{ origin: "https://h5.example.com", enabled: true, endpoints: [
    { method: "GET", path: "/api/config/get", auth: "none", enabled: true, query: { id: ["gain_method"] } },
    { method: "GET", path: "/api/checkin/history", auth: "user", enabled: true },
  ] }],
});
const origin = "https://h5.example.com";
const authorize = (path: string, method = "GET", source = origin) => authorizeProxyRequest(policy, source, method, path);

test("路径、查询参数和鉴权模式精确匹配", () => {
  assert.deepEqual(authorize("/api/config/get?id=gain_method"), { method: "GET", path: "/api/config/get?id=gain_method", auth: "none" });
  assert.equal(authorize("/api/checkin/history?offset=0&limit=20").auth, "user");
});
test("拒绝跨域、未授权方法及路径", () => {
  for (const source of ["https://evil.example.com", "https://h5.example.com.evil.com", "http://h5.example.com"]) assert.throws(() => authorize("/api/config/get?id=gain_method", "GET", source));
  assert.throws(() => authorize("/api/config/get?id=gain_method", "POST"));
  for (const path of ["//evil.example.com/api/config/get", "/api/config/get/extra", "/api/config/%67et", "/api/config/../admin", "/api/config/get#x", "/api/config\\get", "/api/config/GET?id=gain_method"]) assert.throws(() => authorize(path));
});
test("拒绝重复、嵌套、缺失及越权查询参数", () => {
  for (const path of ["/api/config/get", "/api/config/get?id=secret", "/api/config/get?id=gain_method&id=secret", "/api/config/get?id%5B%5D=gain_method", "/api/config/get?id=gain_method&extra=1", "/api/config/get?id=gain_method%00"]) assert.throws(() => authorize(path));
});
test("禁用及敏感规则不能授权", () => {
  assert.throws(() => authorizeProxyRequest({ ...policy, enabled: false }, origin, "GET", "/api/config/get?id=gain_method"));
  assert.throws(() => parseProxyPolicy({ ...policy, rules: [{ origin, enabled: true, endpoints: [{ method: "GET", path: "/api/Auth/refresh", auth: "user", enabled: true }] }] }));
  assert.throws(() => parseProxyPolicy({ ...policy, rules: [{ origin, enabled: true, endpoints: [{ method: "GET", path: "/api/config/GET", auth: "none", enabled: true }] }] }));
  assert.equal(documentOrigin("https://h5.example.com/h5/#/"), origin);
  assert.equal(documentOrigin("https://user@h5.example.com/h5"), null);
});

test("开发 HTTP 来源含端口精确授权，正式策略不授权 HTTP", () => {
  const raw = { ...policy, rules: [...policy.rules, { ...policy.rules[0], origin: "http://localhost:5174" }] };
  assert.equal(documentOrigin("http://localhost:5174/h5/#/", true), "http://localhost:5174");
  assert.equal(documentOrigin("http://localhost:5174/h5/#/"), null);
  const dev = parseProxyPolicy(raw, true);
  assert.equal(authorizeProxyRequest(dev, "http://localhost:5174", "GET", "/api/config/get?id=gain_method").auth, "none");
  for (const source of ["http://localhost:5175", "http://localhost", "https://localhost:5174"]) {
    assert.throws(() => authorizeProxyRequest(dev, source, "GET", "/api/config/get?id=gain_method"));
  }
  const release = parseProxyPolicy(raw);
  assert.equal(release.rules.length, 1);
  assert.throws(() => authorizeProxyRequest(release, "http://localhost:5174", "GET", "/api/config/get?id=gain_method"));
});
