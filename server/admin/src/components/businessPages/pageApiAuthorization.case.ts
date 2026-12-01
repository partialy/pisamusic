import test from "node:test";
import assert from "node:assert/strict";
import {
  applyPageApiAuthorization,
  canAuthorizeBusinessOrigin,
  collectManifestApiCalls,
  inspectPageApiAuthorization,
} from "./pageApiAuthorization";
import type { ProxyPolicy, BusinessApiManifestItem } from "../../api/h5ApiProxy";
import type { H5PageManifestItem } from "../../types/businessPages";

const origin = "https://h5.example.com";
const catalog: BusinessApiManifestItem[] = [
  { kind: "legacy", name: "动态配置", description: "动态配置", method: "GET", path: "/api/config/get", auth: "none", query: { id: ["gain_method", "redeem_rule"] } },
  { kind: "legacy", name: "签到", description: "签到", method: "POST", path: "/api/checkin", auth: "user" },
  { kind: "legacy", name: "业务导航配置", description: "业务导航配置", method: "GET", path: "/api/config/h5-nav", auth: "none" },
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

test("统一聚合所有 H5 页面接口并合并同路径固定查询参数", () => {
  const makePage = (key: string, title: string, apiCalls: H5PageManifestItem["apiCalls"]): H5PageManifestItem => ({
    key,
    path: `/${key}`,
    title,
    subtitle: "",
    category: "quota",
    status: "ready",
    recommendedOpenMode: "fullscreen_web",
    recommendedShowHeaderBar: false,
    supportsMockUser: true,
    sortOrder: 1,
    apiCalls,
  });
  const aggregated = collectManifestApiCalls([
    makePage("boost", "提升配额", [
      { method: "GET", path: "/api/config/h5-nav" },
      { method: "GET", path: "/api/config/get", query: { id: ["gain_method"] } },
    ]),
    makePage("redeem", "兑换码中心", [
      { method: "GET", path: "/api/config/h5-nav" },
      { method: "GET", path: "/api/config/get", query: { id: ["redeem_rule"] } },
      { method: "POST", path: "/api/checkin" },
    ]),
  ]);
  assert.ok(aggregated);
  assert.equal(aggregated.length, 3);
  const nav = aggregated.find(item => item.path === "/api/config/h5-nav");
  assert.deepEqual(nav?.pageTitles, ["提升配额", "兑换码中心"]);
  const dyn = aggregated.find(item => item.path === "/api/config/get");
  assert.deepEqual(dyn?.query, { id: ["gain_method", "redeem_rule"] });
  assert.deepEqual(dyn?.pageTitles, ["提升配额", "兑换码中心"]);
});

test("开发模式允许 HTTP 业务域名一键放开，正式模式仅允许已保存 HTTPS 域名", () => {
  assert.equal(canAuthorizeBusinessOrigin("http://192.168.9.10:5174", "http://192.168.9.10:5174", false), false);
  assert.equal(canAuthorizeBusinessOrigin("http://192.168.9.10:5174", "http://192.168.9.10:5174", true), true);
  assert.equal(canAuthorizeBusinessOrigin("http://localhost:53380", "", true), true);
  assert.equal(canAuthorizeBusinessOrigin("http://localhost:53380", "", false), false);
  assert.equal(canAuthorizeBusinessOrigin("https://h5.example.com", "", false), false);
  assert.equal(canAuthorizeBusinessOrigin("https://h5.example.com", "https://h5.example.com", false), true);
  assert.equal(canAuthorizeBusinessOrigin("https://h5.example.com", "https://other.example.com", true), false);
});
