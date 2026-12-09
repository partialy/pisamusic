const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const test = require("node:test");
const { analyzeConfigUsage } = require("./verify-config-usage.cjs");

function fixture(t, files) {
  const srcRoot = fs.mkdtempSync(path.join(os.tmpdir(), "pisa-config-guard-"));
  t.after(() => fs.rmSync(srcRoot, { recursive: true, force: true }));
  for (const [file, text] of Object.entries({
    "config/configManager.ts": "export class RuntimeConfigManager { get<T>(key: string, fallback: T): T { return fallback; } }\nexport const configManager = new RuntimeConfigManager();",
    ...files,
  })) {
    const destination = path.join(srcRoot, file);
    fs.mkdirSync(path.dirname(destination), { recursive: true });
    fs.writeFileSync(destination, text);
  }
  return analyzeConfigUsage({ srcRoot, compilerOptions: { types: [] } });
}

test("展开跨文件定义，识别真实管理器别名、类型化工厂和有限动态键", t => {
  const result = fixture(t, {
    "config/cache.ts": [
      'export const prefix = "clientRequestCache.";',
      'export const KEYS = { search: 10, lyric: 20 } as const;',
      'const def = <K extends keyof typeof KEYS>(key: K) => ({ key: `clientRequestCache.ttl.${key}` as const });',
      'export const cache = [{ key: prefix + "enabled" }, def("search"), def("lyric")];',
    ].join("\n"),
    "config/configDefinitions.ts": [
      'import { cache as extra } from "./cache";',
      'export const CONFIG_DEFINITIONS = [...extra, {key:"songPlayback.policy"}, {key:"clientLogging.policyHistory"}, {key:"musicLinkLogs.retentionDays"}];',
    ].join("\n"),
    "read.ts": [
      'import { RuntimeConfigManager, configManager as singleton } from "./config/configManager";',
      'import { prefix, KEYS } from "./config/cache";',
      'const fallbackKey = "songPlayback.policy";',
      'export function read(manager: RuntimeConfigManager = singleton) {',
      ' const alias = manager;',
      ' alias.get(fallbackKey, false);',
      ' manager.get("clientLogging.policyHistory", []);',
      ' singleton["get"]("musicLinkLogs.retentionDays", 7);',
      ' manager.get(prefix + "enabled", true);',
      ' for (const key of Object.keys(KEYS) as (keyof typeof KEYS)[]) manager.get(`${prefix}ttl.${key}` as const, KEYS[key]);',
      ' const configManager = new Map<string, string>();',
      ' configManager.get("not.a.config");',
      '}',
    ].join("\n"),
  });
  assert.deepEqual(result.errors, []);
  assert.equal(result.definitions.length, 6);
  assert.equal(result.readSiteCount, 5);
  assert.equal(result.reads.size, 6);
});

test("拒绝重复、未知域、死配置、未定义键、无限动态键和模块初始化读取", t => {
  const result = fixture(t, {
    "config/configDefinitions.ts": [
      'const extra = [{ key: "sync.used" }, { key: "invalid.domain" }];',
      'export const CONFIG_DEFINITIONS = [...extra, { key: "sync.used" }, { key: "sync.dead" }, { key: "sync.testOnly" }];',
    ].join("\n"),
    "read.ts": [
      'import { configManager as cfg } from "./config/configManager";',
      'const atLoad = cfg.get("sync.used", 0);',
      'const immediately = (() => cfg.get("sync.used", 0))();',
      'export function read(key: string, which: "used" | "missing") {',
      ' cfg.get(key, 0);',
      ' cfg.get("sync." + which, 0);',
      '}',
    ].join("\n"),
    "read.case.ts": 'import { configManager } from "./config/configManager"; export function onlyTest() { configManager.get("sync.testOnly", 0); }',
  });
  const errors = result.errors.join("\n");
  assert.match(errors, /重复的配置定义 key: sync\.used/);
  assert.match(errors, /invalid\.domain.*缺少合法域前缀/);
  assert.match(errors, /无真实读取点的死配置: sync\.dead/);
  assert.match(errors, /无真实读取点的死配置: sync\.testOnly/);
  assert.match(errors, /未在 CONFIG_DEFINITIONS 中定义的配置 key "sync\.missing"/);
  assert.match(errors, /无法静态确定配置读取 key \(key\)/);
  assert.equal(result.errors.filter(error => error.includes("模块顶层同步调用")).length, 2);
});

test("无法展开的定义和宽泛定义工厂必须报错，不能静默漏扫", t => {
  const result = fixture(t, {
    "config/configDefinitions.ts": [
      'const dynamic = (): {key:string}[] => [{key:"sync.hidden"}];',
      'const unknownDef = (key:string) => ({ key });',
      'export const CONFIG_DEFINITIONS = [{key:"sync.visible"}, ...dynamic(), unknownDef("sync.hidden")];',
    ].join("\n"),
    "read.ts": 'import { configManager } from "./config/configManager"; export function read() { configManager.get("sync.visible",0); }',
  });
  assert.match(result.errors.join("\n"), /无法静态展开配置定义数组/);
  assert.match(result.errors.join("\n"), /无法确定唯一配置定义 key/);
  assert.equal(result.definitions.length, 1);
});
