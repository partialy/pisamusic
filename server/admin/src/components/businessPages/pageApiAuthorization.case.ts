import test from "node:test";
import assert from "node:assert/strict";
import { applyPageApiAuthorization, inspectPageApiAuthorization } from "./pageApiAuthorization";
import type { ProxyPolicy, BusinessApiManifestItem } from "../../api/h5ApiProxy";

const origin = "https://h5.example.com";
const catalog: BusinessApiManifestItem[] = [
  { kind: "legacy", name: "动态配置", description: "动态配置", method: "GET", path: "/api/config/get", auth: "none", query: { id: ["gain_method", "redeem_rule"] } },
  { kind: "legacy", name: "签到", description: "签到", method: "POST", path: "/api/checkin", auth: "user" },
];
const call = { method: "GET", path: "/api/config/get", query: { id: ["redeem_rule"] } } as const;
const calls = () => [{ ...call, query: { id: ["redeem_rule"] } }];
const empty = (): ProxyPolicy => ({ version: 5, updatedAt: 0, enabled: false, rules: [] });

test("新域名只添加当前页面固定参数，不开启全局代理", () => {
  const policy = empty();
  const rows = inspectPageApiAuthorization(calls(), catalog, policy, origin);
  assert.equal(rows[0].status, "missing");
  const next = applyPageApiAuthorization(policy, origin, rows);
  assert.equal(next.version, 5);
  assert.equal(next.enabled, false);
  assert.deepEqual(next.rules[0].endpoints[0].query, { id: ["redeem_rule"] });
  assert.deepEqual(policy.rules, []);
});

test("扩充已有同路径查询值，保留域名开关和其他授权", () => {
  const policy = empty();
  policy.rules = [
    { origin, enabled: false, endpoints: [
      { method: "GET", path: call.path, enabled: false, auth: "none", query: { id: ["gain_method"] }, description: "原备注" },
      { method: "POST", path: "/api/checkin", auth: "user", enabled: true },
    ] },
    { origin: "https://other.example.com", enabled: true, endpoints: [] },
  ];
  const next = applyPageApiAuthorization(policy, origin, inspectPageApiAuthorization(calls(), catalog, policy, origin));
  assert.equal(next.rules[0].enabled, false);
  assert.deepEqual(next.rules[0].endpoints[0], { ...policy.rules[0].endpoints[0], enabled: true, query: { id: ["gain_method", "redeem_rule"] } });
  assert.deepEqual(next.rules[0].endpoints[1], policy.rules[0].endpoints[1]);
  assert.deepEqual(next.rules[1], policy.rules[1]);
  assert.equal(inspectPageApiAuthorization(calls(), catalog, next, origin)[0].status, "granted");
});
test("未知接口、超出推荐参数和鉴权冲突均不自动授权", () => {
  const policy = empty();
  policy.rules = [{ origin, enabled: true, endpoints: [{ method: "GET", path: call.path, enabled: true, auth: "device" }] }];
  const rows = inspectPageApiAuthorization([
    ...calls(), { method: "GET", path: "/api/v1/biss/unknown" },
    { method: "GET", path: call.path, query: { id: ["secret"] } },
  ], catalog, policy, origin);
  assert.ok(rows.every(row => row.status === "manual" && !row.next));
  assert.equal(applyPageApiAuthorization(policy, origin, rows), policy);
});
