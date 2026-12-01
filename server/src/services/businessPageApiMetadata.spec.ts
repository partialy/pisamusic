import test from "node:test";
import assert from "node:assert/strict";
import { parsePageApiCalls } from "./businessPageApiMetadata";

test("旧页面元数据与空接口列表严格区分", () => {
  assert.equal(parsePageApiCalls(undefined), undefined);
  assert.deepEqual(parsePageApiCalls([]), []);
});
test("保留精确路径及固定查询参数，不信任远端凭证模式", () => {
  const parsed = parsePageApiCalls([{ method: "GET", path: "/api/config/get", auth: "user", query: { id: ["redeem_rule"] } }]);
  assert.deepEqual(JSON.parse(JSON.stringify(parsed)), [{ method: "GET", path: "/api/config/get", query: { id: ["redeem_rule"] } }]);
});
test("拒绝无效或重复声明，禁止敏感接口和未限制的动态配置", () => {
  for (const raw of [
    [{ method: "GET", path: "/api/config/bootstrap" }],
    [{ method: "GET", path: "/api/config/get" }],
    [{ method: "GET", path: "/api/../config/get" }],
    [{ method: "DELETE", path: "/api/v1/biss/activity" }],
    [{ method: "GET", path: "/api/checkin/status" }, { method: "GET", path: "/api/checkin/status" }],
  ]) assert.equal(parsePageApiCalls(raw), undefined);
});
