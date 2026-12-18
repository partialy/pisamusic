import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import ts from "typescript";
import { ok } from "../types/response";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";

const server = path.resolve(__dirname, "../..");
const read = (file: string) => readFileSync(path.join(server, file), "utf8");

function readRouterMethods(file: string, router: string) {
  const source = ts.createSourceFile(file, read("src/routes/" + file), ts.ScriptTarget.Latest, true);
  const methods = new Set(["get", "post", "put", "patch", "delete", "head", "options", "all", "route"]);
  const routes: { method: string; path: string; line: number }[] = [];
  for (const statement of source.statements) {
    if (!ts.isExpressionStatement(statement) || !ts.isCallExpression(statement.expression)) continue;
    const { expression, arguments: args } = statement.expression;
    if (!ts.isPropertyAccessExpression(expression) || expression.expression.getText(source) !== router) continue;
    const method = expression.name.text;
    if (!methods.has(method)) continue;
    const route = args[0];
    assert.ok(route && ts.isStringLiteralLike(route), file + " 业务路由应声明可查阅的路径");
    routes.push({ method, path: route.text, line: source.getLineAndCharacterOfPosition(statement.getStart()).line + 1 });
  }
  return routes;
}

test("分页归一化和统一响应覆盖空页、尾页和越界页", () => {
  assert.deepEqual(normalizePagination("-3", ""), { offset: 0, limit: 20 });
  assert.deepEqual(normalizePagination("3.8", "201"), { offset: 3, limit: 100 });
  assert.deepEqual(normalizePagination("Infinity", "-1", { defaultLimit: 10, maxLimit: 30 }), { offset: 0, limit: 10 });
  assert.deepEqual(ok(buildPaginatedList(["a", "b"], "3", 0, 2)), {
    code: 0, msg: "ok", success: true,
    data: { list: ["a", "b"], total: 3, offset: 0, limit: 2, hasMore: true },
  });
  assert.equal(buildPaginatedList(["c"], 3, 2, 2).hasMore, false);
  assert.equal(buildPaginatedList([], 3, 4, 2).hasMore, false);
  assert.deepEqual(buildPaginatedList([], -1, 0, 20), { list: [], total: 0, offset: 0, limit: 20, hasMore: false });
});

test("管理路由入口通过子路由装配业务", () => {
  assert.deepEqual(readRouterMethods("admin.ts", "adminRouter"), []);
});

test("站内通知与 IM 的公开路由均进入 API 文档与索引", () => {
  const index = read("apidoc/index.md");
  for (const domain of ["notifications", "im"]) {
    const docPath = domain + "/overview.md";
    assert.ok(index.includes("./" + docPath), "接口索引缺少 " + docPath);
    const document = read("apidoc/" + docPath);
    const capitalized = domain[0].toUpperCase() + domain.slice(1);
    for (const [file, router] of [[domain + ".ts", domain + "Router"], ["admin" + capitalized + ".ts", "admin" + capitalized + "Router"]]) {
      const routes = readRouterMethods(file, router);
      assert.ok(routes.length > 0, file + " 未解析到路由");
      for (const route of routes) {
        assert.ok(document.includes("\x60" + route.path + "\x60"), file + ":" + route.line + " 缺少接口说明 " + route.path);
      }
    }
  }
});
