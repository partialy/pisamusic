/**
 * 运行时配置守卫：用 TypeScript 符号及有限字符串类型解析配置定义与实际读取。
 * 不执行业务模块、不读取数据库、不按文件/行号放行未知动态键。
 */
const fs = require("node:fs");
const path = require("node:path");
const ts = require("typescript");

const ALLOWED_DOMAIN_PREFIXES = new Set([
  "nodes",
  "system", "security", "auth", "http", "sync", "storage", "songDownload",
  "songPlayback", "musicLinkLogs", "clientLogging", "clientRequestCache",
  "userPermission", "analytics", "listening", "listenTogether", "announcement",
  "faultReports", "feedback", "shares", "content", "businessPages", "checkin",
  "email", "updater", "internal", "bootstrap", "interfaceManagement",
]);
const MAX_FINITE_KEYS = 512;

function walkTsFiles(dir) {
  return fs.readdirSync(dir, { withFileTypes: true }).flatMap(entry => {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) return walkTsFiles(full);
    return entry.isFile() && /\.ts$/i.test(entry.name) && !/(\.d|\.spec|\.test|\.case)\.ts$/i.test(entry.name) ? [full] : [];
  });
}

function unwrap(node) {
  while (node && (ts.isParenthesizedExpression(node) || ts.isAsExpression(node) ||
    ts.isSatisfiesExpression(node) || ts.isNonNullExpression(node))) node = node.expression;
  return node;
}

function finiteType(type) {
  if (type.isStringLiteral()) return [type.value];
  if (!type.isUnion() || type.types.length > MAX_FINITE_KEYS) return null;
  const values = type.types.map(part => part.isStringLiteral() ? part.value : null);
  return values.includes(null) ? null : [...new Set(values)];
}

function combine(left, right) {
  if (!left || !right || left.length * right.length > MAX_FINITE_KEYS) return null;
  return [...new Set(left.flatMap(a => right.map(b => a + b)))];
}

function finiteKeys(node, checker) {
  if (!node) return null;
  // 保留 as const 的模板字面量类型；普通 string 仍须结构化解析。
  const typed = finiteType(checker.getTypeAtLocation(node));
  if (typed) return typed;
  const expr = unwrap(node);
  if (ts.isStringLiteral(expr) || ts.isNoSubstitutionTemplateLiteral(expr)) return [expr.text];
  if (ts.isBinaryExpression(expr) && expr.operatorToken.kind === ts.SyntaxKind.PlusToken) {
    return combine(finiteKeys(expr.left, checker), finiteKeys(expr.right, checker));
  }
  if (ts.isTemplateExpression(expr)) {
    let result = [expr.head.text];
    for (const span of expr.templateSpans) {
      result = combine(combine(result, finiteKeys(span.expression, checker)), [span.literal.text]);
    }
    return result;
  }
  return null;
}

function resolveConstInitializer(node, checker) {
  const expr = unwrap(node);
  if (!ts.isIdentifier(expr)) return null;
  let symbol = checker.getSymbolAtLocation(expr);
  if (symbol && symbol.flags & ts.SymbolFlags.Alias) symbol = checker.getAliasedSymbol(symbol);
  const declaration = symbol?.valueDeclaration;
  return declaration && ts.isVariableDeclaration(declaration) &&
    ts.isVariableDeclarationList(declaration.parent) && declaration.parent.flags & ts.NodeFlags.Const
    ? declaration.initializer : null;
}

function collectDefinitions(source, checker, location, errors) {
  const root = source.statements.filter(ts.isVariableStatement)
    .flatMap(statement => [...statement.declarationList.declarations])
    .find(decl => ts.isIdentifier(decl.name) && decl.name.text === "CONFIG_DEFINITIONS");
  const definitions = [];
  const seenArrays = new Set();

  function collect(node) {
    const expr = unwrap(node);
    if (!expr) return;
    if (seenArrays.has(expr)) {
      errors.push("配置定义数组存在循环引用: " + location(expr));
      return;
    }
    seenArrays.add(expr);
    try {
      if (!ts.isArrayLiteralExpression(expr)) {
        const init = resolveConstInitializer(expr, checker);
        if (init) collect(init);
        else errors.push("无法静态展开配置定义数组: " + location(expr));
        return;
      }
      for (const element of expr.elements) {
        if (ts.isSpreadElement(element)) {
          collect(element.expression);
          continue;
        }
        const item = unwrap(element);
        let keys;
        if (ts.isObjectLiteralExpression(item)) {
          // 定义中的 key 必须明确；对象展开不得静默覆盖 key。
          const prop = [...item.properties].reverse().find(p => ts.isSpreadAssignment(p) ||
            (p.name && (ts.isIdentifier(p.name) || ts.isStringLiteral(p.name)) && p.name.text === "key"));
          if (prop && ts.isPropertyAssignment(prop)) keys = finiteKeys(prop.initializer, checker);
        } else {
          // 支持返回单一字面量 key 的类型化定义工厂，不运行工厂函数。
          const property = checker.getTypeAtLocation(item).getProperty("key");
          if (property) keys = finiteType(checker.getTypeOfSymbolAtLocation(property, item));
        }
        if (!keys || keys.length !== 1) {
          errors.push("无法确定唯一配置定义 key: " + location(item));
          continue;
        }
        definitions.push({ key: keys[0], loc: location(item) });
      }
    } finally {
      seenArrays.delete(expr);
    }
  }

  if (root?.initializer) collect(root.initializer);
  if (!definitions.length) errors.push("未能从 CONFIG_DEFINITIONS 解析出任何配置项");
  return definitions;
}

function isRuntimeGet(call, checker, managerFile) {
  const declaration = checker.getResolvedSignature(call)?.declaration;
  return Boolean(declaration && ts.isMethodDeclaration(declaration) &&
    declaration.name.getText() === "get" && ts.isClassDeclaration(declaration.parent) &&
    declaration.parent.name?.text === "RuntimeConfigManager" &&
    path.resolve(declaration.getSourceFile().fileName) === managerFile);
}

function isDeferredFunction(node) {
  if (!ts.isFunctionLike(node)) return false;
  // IIFE 在模块初始化时同步执行，不能当作延迟读取。
  let expression = node;
  while (expression.parent && ts.isParenthesizedExpression(expression.parent)) expression = expression.parent;
  return !(expression.parent && ts.isCallExpression(expression.parent) && expression.parent.expression === expression);
}

function analyzeConfigUsage({ srcRoot, compilerOptions = {} }) {
  srcRoot = path.resolve(srcRoot);
  const files = walkTsFiles(srcRoot);
  const program = ts.createProgram(files, {
    target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.Node16,
    moduleResolution: ts.ModuleResolutionKind.Node16, strict: true,
    skipLibCheck: true, noEmit: true, ...compilerOptions,
  });
  const checker = program.getTypeChecker();
  const errors = [];
  const location = node => {
    const sf = node.getSourceFile();
    const { line } = sf.getLineAndCharacterOfPosition(node.getStart(sf));
    return path.relative(srcRoot, sf.fileName).split(path.sep).join("/") + ":" + (line + 1);
  };
  const definitionsFile = program.getSourceFile(path.join(srcRoot, "config", "configDefinitions.ts"));
  const managerFile = path.join(srcRoot, "config", "configManager.ts");
  if (!definitionsFile || !program.getSourceFile(managerFile)) {
    return { errors: ["缺少运行时配置定义或管理器源码"], definitions: [], reads: new Map(), readSiteCount: 0 };
  }
  const definitions = collectDefinitions(definitionsFile, checker, location, errors);
  const defined = new Set();
  for (const { key, loc } of definitions) {
    if (defined.has(key)) errors.push("重复的配置定义 key: " + key + " (" + loc + ")");
    defined.add(key);
    const prefix = key.includes(".") ? key.split(".")[0] : "";
    if (!ALLOWED_DOMAIN_PREFIXES.has(prefix)) errors.push("配置 key \"" + key + "\" 缺少合法域前缀: " + loc);
  }

  const reads = new Map();
  let readSiteCount = 0;
  for (const filename of files) {
    if (filename === managerFile) continue;
    const source = program.getSourceFile(filename);
    function visit(node, deferred) {
      if (ts.isCallExpression(node) && isRuntimeGet(node, checker, managerFile)) {
        const loc = location(node);
        readSiteCount++;
        if (!deferred) errors.push("禁止在模块顶层同步调用 configManager.get(): " + loc);
        const keys = finiteKeys(node.arguments[0], checker);
        if (!keys || !keys.length) {
          errors.push("无法静态确定配置读取 key (" + (node.arguments[0]?.getText() ?? "<missing>") + "): " + loc);
        } else {
          for (const key of keys) {
            if (!reads.has(key)) reads.set(key, []);
            reads.get(key).push(loc);
            if (!defined.has(key)) errors.push("调用了未在 CONFIG_DEFINITIONS 中定义的配置 key \"" + key + "\": " + loc);
          }
        }
      }
      const next = deferred || isDeferredFunction(node);
      ts.forEachChild(node, child => visit(child, next));
    }
    visit(source, false);
  }
  for (const { key, loc } of definitions) {
    if (!reads.has(key)) errors.push("无真实读取点的死配置: " + key + " (" + loc + ")");
  }
  return { errors, definitions, reads, readSiteCount };
}

function main() {
  const serverRoot = path.resolve(__dirname, "..");
  const tsconfig = path.join(serverRoot, "tsconfig.json");
  const parsed = ts.readConfigFile(tsconfig, ts.sys.readFile);
  if (parsed.error) throw new Error(ts.flattenDiagnosticMessageText(parsed.error.messageText, "\n"));
  const { options } = ts.parseJsonConfigFileContent(parsed.config, ts.sys, serverRoot);
  const result = analyzeConfigUsage({ srcRoot: path.join(serverRoot, "src"), compilerOptions: options });
  if (result.errors.length) {
    console.error("[verify-config-usage] 校验失败:\n  ✗ " + result.errors.join("\n  ✗ "));
    process.exitCode = 1;
    return;
  }
  console.log("[verify-config-usage] 通过：共 " + result.definitions.length + " 条定义，覆盖 " +
    result.readSiteCount + " 处真实读取点，0 条死配置，0 处顶层同步读。");
}

module.exports = { analyzeConfigUsage };
if (require.main === module) main();
