import test from "node:test";
import assert from "node:assert/strict";
import { defaultH5ApiProxyPolicy, normalizeH5ApiOrigin, normalizeH5ApiPath, normalizeH5ApiProxyPolicy, parseStoredH5ApiProxyPolicy } from "./h5ApiProxyPolicy";

test("默认权限关闭，保留已知业务规则", () => {
  const policy = defaultH5ApiProxyPolicy();
  assert.equal(policy.enabled, false);
  assert.equal(policy.version, 0);
  assert.deepEqual(policy.rules[0].endpoints.find(r => r.path === "/api/redemption-codes/history"),
    { method: "GET", path: "/api/redemption-codes/history", auth: "user", enabled: true });
  assert.deepEqual(parseStoredH5ApiProxyPolicy(policy).rules[0].endpoints.find(r => r.path === "/api/config/get")?.query?.id, ["gain_method", "redeem_rule"]);
});

test("仅允许精确 HTTPS 来源", () => {
  assert.equal(normalizeH5ApiOrigin("https://H5.example.com:443/", false), "https://h5.example.com");
  for (const source of ["http://h5.example.com", "https://*.example.com", "https://h5.example.com/path", "https://u@h5.example.com", "https://h5.example.com?x=1"]) {
    assert.throws(() => normalizeH5ApiOrigin(source, false));
  }
});

test("开发模式允许 HTTP 及端口，正式模式过滤已保存 HTTP 规则", () => {
  assert.equal(normalizeH5ApiOrigin("http://LOCALHOST:5174/", true), "http://localhost:5174");
  assert.equal(normalizeH5ApiOrigin("http://192.168.9.10:5174", true), "http://192.168.9.10:5174");
  assert.equal(normalizeH5ApiOrigin("https://h5.example.com:8443", false), "https://h5.example.com:8443");
  for (const source of ["http://localhost:65536", "http://localhost:5174/h5", "http://u@localhost:5174", "http://*.example.com:5174", "http://localhost:5174?x=1", "http://localhost:5174#"]) {
    assert.throws(() => normalizeH5ApiOrigin(source, true));
  }
  const policy = defaultH5ApiProxyPolicy();
  policy.rules.push({ origin: "http://localhost:5174", enabled: true, endpoints: [] });
  assert.equal(normalizeH5ApiProxyPolicy(policy, true).rules.length, 2);
  assert.throws(() => normalizeH5ApiProxyPolicy(policy, false));
  assert.equal(parseStoredH5ApiProxyPolicy(policy, false).rules.length, 1);
  assert.equal(parseStoredH5ApiProxyPolicy(policy, true).rules.length, 2);
});

test("拒绝绕过路径和敏感系统接口", () => {
  assert.equal(normalizeH5ApiPath("/api/config/announcements"), "/api/config/announcements");
  for (const path of ["/api/admin/users", "/api/Auth/refresh", "/api/config/bootstrap", "/api/config/../admin", "/api/config/%2e%2e/admin", "/api/config/get?id=x", "/api/config/*", "//api/config/get", "/api/config\\get"]) {
    assert.throws(() => normalizeH5ApiPath(path));
  }
});

test("动态配置必须约束 ID，并拒绝重复规则", () => {
  const policy = defaultH5ApiProxyPolicy();
  const endpoint = policy.rules[0].endpoints.find(r => r.path === "/api/config/get")!;
  delete endpoint.query;
  assert.throws(() => normalizeH5ApiProxyPolicy(policy));
  endpoint.query = { id: ["gain_method"] };
  policy.rules[0].endpoints.push({ ...endpoint });
  assert.throws(() => normalizeH5ApiProxyPolicy(policy));
});
