const fs = require("node:fs");
const path = require("node:path");
const ts = require("typescript");

const sourceRoot = path.resolve(__dirname, "../src");
const modules = new Map();

// 复用生产纯函数，以 CommonJS 转译运行 Node 定向测试。
function loadTypescript(relative) {
  const file = path.resolve(sourceRoot, relative);
  if (!file.startsWith(sourceRoot + path.sep) || path.extname(file) !== ".ts") {
    throw new Error("测试只能加载 src 下的 TypeScript 文件：" + relative);
  }
  if (modules.has(file)) return modules.get(file).exports;

  const source = fs.readFileSync(file, "utf8");
  const { outputText } = ts.transpileModule(source, {
    fileName: file,
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
  });
  const mod = { exports: {} };
  const load = (name) => {
    if (name.startsWith("node:")) return require(name);
    if (!name.startsWith("./") && !name.startsWith("../")) throw new Error("测试模块未声明依赖：" + name);
    const target = path.resolve(path.dirname(file), name.endsWith(".ts") ? name : name + ".ts");
    return loadTypescript(path.relative(sourceRoot, target));
  };
  modules.set(file, mod);
  new Function("module", "exports", "require", outputText)(mod, mod.exports, load);
  return mod.exports;
}

module.exports = { loadTypescript };
