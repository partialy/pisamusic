import test from "node:test";
import assert from "node:assert/strict";
import { defaultH5ApiProxyPolicy, normalizeH5ApiOrigin, normalizeH5ApiPath, normalizeH5ApiProxyPolicy, parseStoredH5ApiProxyPolicy } from "./h5ApiProxyPolicy";

test("默认权限关闭，保留已知业务规则", () => {
  const policy = defaultH5ApiProxyPolicy();
  assert.equal(policy.enabled, false);
  assert.equal(policy.version, 0);
  assert.deepEqual(parseStoredH5ApiProxyPolicy(policy).rules[0].endpoints.find(r => r.path === "/api/config/get")?.query?.id, ["gain_method", "redeem_rule"]);
});

test("仅允许精确 HTTPS 来源", () => {
  assert.equal(normalizeH5ApiOrigin("https://H5.example.com:443/"), "https://h5.example.com");
  for (const source of ["http://h5.example.com", "https://*.example.com", "https://h5.example.com/path", "https://u@h5.example.com", "https://h5.example.com?x=1"]) {
    assert.throws(() => normalizeH5ApiOrigin(source));
  }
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
