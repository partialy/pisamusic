import test from "node:test";
import assert from "node:assert/strict";
import express from "express";
import { once } from "node:events";
import { createBusinessApiRegistry, BUSINESS_API_PREFIX } from "./businessApiRegistry";
import { getBusinessApiManifest } from "./businessApi";

const example = { method: "GET", path: "/sample/list", name: "示例列表", description: "测试用接口", auth: "user" } as const;

test("注册路由与清单使用同一份定义", async () => {
  const registry = createBusinessApiRegistry();
  registry.register(example, (_req, res) => { res.json({ ok: true }); });
  assert.deepEqual(registry.manifest(), [{ ...example, path: BUSINESS_API_PREFIX + example.path }]);
  const app = express();
  app.use(BUSINESS_API_PREFIX, registry.router);
  const server = app.listen(0, "127.0.0.1");
  try {
    await once(server, "listening");
    const address = server.address();
    assert.ok(address && typeof address !== "string");
    const url = "http://127.0.0.1:" + address.port + BUSINESS_API_PREFIX;
    assert.equal((await fetch(url + example.path)).status, 200);
    assert.equal((await fetch(url + example.path, { method: "POST" })).status, 404);
    assert.equal((await fetch(url + example.path + "/")).status, 404);
  } finally { await new Promise<void>((resolve, reject) => server.close(err => err ? reject(err) : resolve())); }
});
test("拒绝非法路径、重复路由及空处理器", () => {
  const registry = createBusinessApiRegistry();
  const handler = () => {};
  for (const path of ["sample/list", "/sample/:id", "/sample/*", "/sample/../list", "/sample/%61", "/api/v1/biss/sample", "/Sample"]) {
    assert.throws(() => registry.register({ ...example, path }, handler));
  }
  assert.throws(() => registry.register(example));
  registry.register(example, handler);
  assert.throws(() => registry.register(example, handler));
  registry.register({ ...example, method: "POST" }, handler);
  assert.equal(registry.manifest().length, 2);
});
test("已存在接口提供快捷选择但不创建占位业务", () => {
  const catalog = getBusinessApiManifest();
  assert.ok(catalog.some(item => item.kind === "legacy" && item.path === "/api/config/announcements"));
  assert.deepEqual(catalog.find(item => item.path === "/api/config/get")?.query?.id, ["gain_method", "redeem_rule"]);
  assert.ok(catalog.every(item => item.kind === "legacy" || item.path.startsWith(BUSINESS_API_PREFIX + "/")));
  assert.equal(new Set(catalog.map(item => item.method + " " + item.path)).size, catalog.length);
});
