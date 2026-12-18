const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const ts = require("typescript");

const sourceRoot = path.resolve(__dirname, "../src");
const sources = new Map();
const dynamic = "__dynamic_value__";

function source(file) {
  if (!sources.has(file)) {
    const text = fs.readFileSync(path.join(sourceRoot, file), "utf8");
    sources.set(file, ts.createSourceFile(file, text, ts.ScriptTarget.ES2022, true));
  }
  return sources.get(file);
}

function load(file, imports = {}) {
  const { outputText } = ts.transpileModule(source(file).text, {
    fileName: file,
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
  });
  const exports = {};
  new Function("exports", "require", outputText)(exports, (name) => {
    assert.ok(Object.hasOwn(imports, name), "测试需声明模块依赖 " + name);
    return imports[name];
  });
  return exports;
}

function visit(node, check) {
  check(node);
  ts.forEachChild(node, (child) => visit(child, check));
}

function staticText(node) {
  if (node && ts.isStringLiteralLike(node)) return node.text;
  if (node && ts.isTemplateExpression(node)) {
    return node.head.text + node.templateSpans.map(({ expression, literal }) => staticText(expression) + literal.text).join("");
  }
  if (node && ts.isBinaryExpression(node) && node.operatorToken.kind === ts.SyntaxKind.PlusToken) {
    return staticText(node.left) + staticText(node.right);
  }
  return dynamic;
}

function sourcePath(file, specifier) {
  const base = path.posix.normalize(path.posix.join(path.posix.dirname(file), specifier));
  return [base, base + ".ts", base + ".tsx"].find((item) =>
    /\.tsx?$/.test(item) && fs.existsSync(path.join(sourceRoot, item)));
}

function importsIn(file) {
  return source(file).statements.flatMap((node) => {
    if (!ts.isImportDeclaration(node) || node.importClause?.isTypeOnly) return [];
    const clause = node.importClause;
    const specifier = node.moduleSpecifier.text;
    const importedFile = specifier.startsWith(".") ? sourcePath(file, specifier) : undefined;
    const imports = clause?.name ? [[clause.name.text, "default"]] : [];
    if (clause?.namedBindings && ts.isNamedImports(clause.namedBindings)) {
      for (const item of clause.namedBindings.elements) {
        if (!item.isTypeOnly) imports.push([item.name.text, item.propertyName?.text ?? item.name.text]);
      }
    }
    return imports.map(([name, original]) => ({ name, original, importedFile }));
  });
}

function routeEntries(file) {
  const imports = new Map(importsIn(file).map((item) => [item.name, item.importedFile]));
  const routes = [];
  visit(source(file), (node) => {
    if (!(ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) || node.tagName.getText() !== "Route") return;
    const attrs = node.attributes.properties.filter(ts.isJsxAttribute);
    const routePath = attrs.find((attr) => attr.name.getText() === "path")?.initializer;
    if (routePath) assert.ok(ts.isStringLiteralLike(routePath), file + " 的 Route path 必须能静态校验");
    const value = attrs.find((attr) => attr.name.getText() === "element")?.initializer;
    const element = value && ts.isJsxExpression(value) ? value.expression : undefined;
    if (!element || !(ts.isJsxSelfClosingElement(element) || ts.isJsxElement(element))) return;
    const tag = ts.isJsxElement(element) ? element.openingElement.tagName : element.tagName;
    const component = imports.get(tag.getText());
    assert.ok(component, file + " 的 Route 未找到对应页面组件 " + tag.getText());
    routes.push({ path: routePath?.text, component });
  });
  return routes.filter((route) => route.path !== "*");
}

function callTokens({ method, path: pathname, query }) {
  const pairs = Object.entries(query ?? {}).flatMap(([key, values]) => values.map((value) => [key, value]));
  return pairs.length ? pairs.map(([key, value]) => method + " " + pathname + "?" + new URLSearchParams([[key, value]])) : [method + " " + pathname];
}

function parseCall(method, rawPath, location) {
  const [pathname, rawQuery = ""] = rawPath.split("?");
  assert.ok(method === "GET" || method === "POST", location + " 的请求方法必须为 GET 或 POST");
  assert.ok(pathname.startsWith("/api/") && !pathname.includes(dynamic), location + " 的接口路径必须可静态校验");
  const query = {};
  for (const [key, value] of new URLSearchParams(rawQuery)) {
    // 业务数据和分页值不属于后台授权声明。
    if (["offset", "limit"].includes(key)) continue;
    if (!key.includes(dynamic) && !value.includes(dynamic)) (query[key] ??= []).push(value);
  }
  return { method, path: pathname, query };
}

const bridge = "utils/hostBridge.ts";
const config = "utils/dynamicConfig.ts";

function systemCall(options, location) {
  assert.ok(options && ts.isObjectLiteralExpression(options), location + " 应使用显式请求选项");
  const fields = new Map(options.properties.filter(ts.isPropertyAssignment).map((item) => [item.name.getText(), item.initializer]));
  return parseCall(staticText(fields.get("method")), staticText(fields.get("path")), location);
}

async function componentCalls(file, visited = new Set()) {
  if (visited.has(file) || file === bridge || file === config) return [];
  visited.add(file);
  const imports = importsIn(file).filter((item) => item.importedFile);
  const jobs = [];
  visit(source(file), (node) => {
    if (!ts.isCallExpression(node) || !ts.isIdentifier(node.expression)) return;
    const item = imports.find((entry) => entry.name === node.expression.text);
    if (item?.importedFile === bridge) {
      if (item.original === "requestHostSystemApi") jobs.push(systemCall(node.arguments[0], file));
      if (item.original === "requestHostPublicApi") jobs.push(parseCall("GET", staticText(node.arguments[0]), file));
      if (item.original === "fetchHostDownloadQuota") jobs.push(quotaCall());
    } else if (item?.importedFile === config && item.original === "fetchDynamicConfig") {
      jobs.push(configCall(staticText(node.arguments[0])));
    }
  });
  const local = await Promise.all(jobs);
  for (const dependency of new Set(imports.map((item) => item.importedFile))) {
    local.push(...await componentCalls(dependency, visited));
  }
  return local;
}

function quotaCall() {
  const declaration = source(bridge).statements.find((node) =>
    ts.isFunctionDeclaration(node) && node.name?.text === "fetchHostDownloadQuota");
  assert.ok(declaration);
  const calls = [];
  visit(declaration, (node) => {
    if (ts.isCallExpression(node) && node.expression.getText() === "requestHostSystemApi") {
      calls.push(systemCall(node.arguments[0], bridge));
    }
  });
  assert.equal(calls.length, 1, "配额桥应发出一条业务请求");
  return calls[0];
}

async function configCall(id) {
  assert.notEqual(id, dynamic, "业务配置 ID 应明确登记");
  const calls = [];
  const { fetchDynamicConfig } = load(config, {
    "./hostBridge": { requestHostPublicApi: async (url) => { calls.push(parseCall("GET", url, config)); } },
  });
  await fetchDynamicConfig(id, "html");
  assert.equal(calls.length, 1);
  return calls[0];
}

const manifest = load("pages/manifest.ts");
const pages = manifest.buildH5ManifestDocument().pages;

test("手机端与桌面端路由、页面清单及子页调用精确一致", async () => {
  assert.equal(new Set(pages.map((page) => page.key)).size, pages.length, "页面 key 重复");
  assert.equal(new Set(pages.map((page) => page.path)).size, pages.length, "页面路径重复");
  for (const entry of ["App.tsx", "desktop/DesktopRoutes.tsx"]) {
    const routes = routeEntries(entry);
    const paths = routes.flatMap((route) => route.path ?? []);
    assert.equal(new Set(paths).size, paths.length, entry + " 的路由重复");
    const expected = new Map(pages.map((page) => [page.path, new Set()]));
    const layoutCalls = (await Promise.all(routes.filter((route) => route.path === undefined)
      .map((route) => componentCalls(route.component)))).flat();
    for (const route of routes.filter((item) => item.path !== undefined)) {
      const owner = [...expected.keys()].filter((key) => route.path === key || route.path.startsWith(key + "/"))
        .sort((a, b) => b.length - a.length)[0];
      assert.ok(owner, entry + " 的路由未列入页面清单 " + route.path);
      const actual = [...layoutCalls, ...await componentCalls(route.component)];
      for (const token of actual.flatMap(callTokens)) expected.get(owner).add(token);
    }
    for (const page of pages) {
      assert.ok(paths.includes(page.path), entry + " 缺少清单页 " + page.path);
      const declared = page.apiCalls.flatMap(callTokens);
      assert.equal(new Set(declared).size, declared.length, page.path + " 的接口声明重复");
      assert.deepEqual([...declared].sort(), [...expected.get(page.path)].sort(), entry + " " + page.path);
    }
  }
});

test("导航总开关优先，页面显式开关覆盖默认 ready 状态", () => {
  const { resolveVisibleNavPages } = load("utils/h5NavConfig.ts", {
    "react": {},
    "../pages/manifest": manifest,
    "./previewBridge": {},
    "./hostBridge": {},
  });
  const ready = pages.filter((page) => page.status === "ready");
  const placeholder = pages.find((page) => page.status === "placeholder");
  assert.ok(ready.length > 0 && placeholder);
  assert.deepEqual(resolveVisibleNavPages(null), ready);
  assert.deepEqual(resolveVisibleNavPages({ enabled: false, pageSwitches: { [placeholder.key]: true } }), []);
  assert.deepEqual(resolveVisibleNavPages({
    enabled: true,
    pageSwitches: { [placeholder.key]: true, [ready[0].key]: false, unknown: true },
  }), pages.filter((page) => page.key !== ready[0].key && (page.status === "ready" || page.key === placeholder.key)));
});
