import fs from "node:fs";
import path from "node:path";
import { builtinModules } from "node:module";
import { fileURLToPath } from "node:url";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const projectRoot = path.resolve(__dirname, "..");

const BUILTIN_SET = new Set([
  "electron",
  ...builtinModules,
  ...builtinModules.map((m) => (m.startsWith("node:") ? m : `node:${m}`)),
]);

const VALID_PKG_RE = /^(?:@[a-z0-9-~][a-z0-9-._~]*\/)?[a-z0-9-~][a-z0-9-._~]*$/;

/**
 * 解析打包产物 app.asar 的头部索引
 */
function readAsarArchive(asarPath) {
  const fd = fs.openSync(asarPath, "r");
  const prefix = Buffer.alloc(16);
  fs.readSync(fd, prefix, 0, 16, 0);
  const headerBufSize = prefix.readUInt32LE(4);
  const headerStrLen = prefix.readUInt32LE(12);
  const baseOffset = 8 + headerBufSize;
  const headerBuf = Buffer.alloc(headerStrLen);
  fs.readSync(fd, headerBuf, 0, headerStrLen, 16);
  const header = JSON.parse(headerBuf.toString("utf8"));

  function getEntry(parts) {
    let node = header;
    for (const part of parts) {
      if (!node || !node.files || !Object.prototype.hasOwnProperty.call(node.files, part)) {
        return null;
      }
      node = node.files[part];
    }
    return node;
  }

  function readFile(parts) {
    const entry = getEntry(parts);
    if (!entry || entry.files) {
      return null;
    }
    if (entry.unpacked === true) {
      const unpackedPath = path.join(`${asarPath}.unpacked`, ...parts);
      if (!fs.existsSync(unpackedPath)) {
        return null;
      }
      return fs.readFileSync(unpackedPath, "utf8");
    }
    const size = Number(entry.size ?? 0);
    const offset = Number(entry.offset ?? 0);
    const buf = Buffer.alloc(size);
    fs.readSync(fd, buf, 0, size, baseOffset + offset);
    return buf.toString("utf8");
  }

  return {
    getEntry,
    readFile,
    close: () => fs.closeSync(fd),
  };
}

/**
 * 递归收集指定目录下的 JS/MJS/CJS 文件
 */
function collectScriptFiles(dirPath) {
  const results = [];
  if (!fs.existsSync(dirPath)) {
    return results;
  }
  const entries = fs.readdirSync(dirPath, { withFileTypes: true });
  for (const entry of entries) {
    const fullPath = path.join(dirPath, entry.name);
    if (entry.isDirectory()) {
      results.push(...collectScriptFiles(fullPath));
    } else if (entry.isFile() && /\.(?:js|mjs|cjs)$/i.test(entry.name)) {
      results.push(fullPath);
    }
  }
  return results;
}

/**
 * 将模块引用归约为 npm 包名，忽略内置模块与相对路径
 */
function toExternalPackageName(specifier) {
  if (!specifier || specifier.startsWith(".") || specifier.startsWith("/") || specifier.includes(":")) {
    return null;
  }
  if (BUILTIN_SET.has(specifier) || specifier.startsWith("electron/")) {
    return null;
  }
  const parts = specifier.split("/");
  const pkgName = specifier.startsWith("@") ? parts.slice(0, 2).join("/") : parts[0];
  if (!VALID_PKG_RE.test(pkgName)) {
    return null;
  }
  if (BUILTIN_SET.has(pkgName)) {
    return null;
  }
  return pkgName;
}

/**
 * 从编译后的主进程/preload 脚本中提取外部包引用
 */
function extractExternalPackages(code) {
  const packages = new Set();
  const patterns = [
    /(?:^|[\s;{}()])(?:import|export)\s+(?:[^"'`]*?\s+from\s+)?["']([^"']+)["']/gm,
    /\bimport\s*\(\s*["']([^"']+)["']\s*\)/g,
    /\brequire\w*\s*\(\s*["']([^"']+)["']\s*\)/g,
  ];
  for (const regex of patterns) {
    let match;
    while ((match = regex.exec(code)) !== null) {
      const pkgName = toExternalPackageName(match[1]);
      if (pkgName) {
        packages.add(pkgName);
      }
    }
  }
  return [...packages];
}

/**
 * 在 ASAR 虚拟目录树内按 Node 模块查找规则向上查找包目录及 package.json
 */
function resolvePackageInAsar(archive, fromDirParts, pkgName) {
  const pkgParts = pkgName.startsWith("@") ? pkgName.split("/") : [pkgName];
  for (let depth = fromDirParts.length; depth >= 0; depth--) {
    const candidateDirParts = [...fromDirParts.slice(0, depth), "node_modules", ...pkgParts];
    const dirEntry = archive.getEntry(candidateDirParts);
    if (!dirEntry || !dirEntry.files) {
      continue;
    }
    const pkgJsonText = archive.readFile([...candidateDirParts, "package.json"]);
    if (pkgJsonText == null) {
      return {
        pkgDirParts: candidateDirParts,
        pkgJson: null,
        error: "缺少 package.json",
      };
    }
    try {
      return {
        pkgDirParts: candidateDirParts,
        pkgJson: JSON.parse(pkgJsonText),
        error: null,
      };
    } catch (err) {
      return {
        pkgDirParts: candidateDirParts,
        pkgJson: null,
        error: `package.json 解析失败: ${err.message}`,
      };
    }
  }
  return null;
}

function main() {
  const targetAsar = process.argv[2]
    ? path.resolve(process.cwd(), process.argv[2])
    : path.join(projectRoot, "app", "win-unpacked", "resources", "app.asar");

  const mainOutDir = path.join(projectRoot, "out", "main");
  const preloadOutDir = path.join(projectRoot, "out", "preload");

  if (!fs.existsSync(targetAsar)) {
    console.error(`[verify:asar] 未找到打包产物: ${targetAsar}`);
    process.exit(1);
  }
  if (!fs.existsSync(mainOutDir) || !fs.existsSync(preloadOutDir)) {
    console.error(`[verify:asar] 缺少构建输出目录: out/main 或 out/preload`);
    process.exit(1);
  }

  const scriptFiles = [...collectScriptFiles(mainOutDir), ...collectScriptFiles(preloadOutDir)];
  if (scriptFiles.length === 0) {
    console.error(`[verify:asar] 未在 out/main 与 out/preload 找到任何脚本文件`);
    process.exit(1);
  }

  const entryPackages = new Map();
  for (const filePath of scriptFiles) {
    const relPath = path.relative(projectRoot, filePath).replace(/\\/g, "/");
    const code = fs.readFileSync(filePath, "utf8");
    const pkgs = extractExternalPackages(code);
    for (const pkgName of pkgs) {
      if (!entryPackages.has(pkgName)) {
        entryPackages.set(pkgName, relPath);
      }
    }
  }

  const archive = readAsarArchive(targetAsar);
  try {
    const queue = [];
    for (const [pkgName, entryFile] of entryPackages.entries()) {
      queue.push({
        fromDirParts: [],
        pkgName,
        chain: [entryFile, pkgName],
      });
    }

    const visitedDirs = new Set();
    const missingChains = [];

    while (queue.length > 0) {
      const current = queue.shift();
      const resolved = resolvePackageInAsar(archive, current.fromDirParts, current.pkgName);
      if (!resolved) {
        missingChains.push(`${current.chain.join(" -> ")} (未打入 app.asar/node_modules)`);
        continue;
      }
      if (resolved.error || !resolved.pkgJson) {
        missingChains.push(`${current.chain.join(" -> ")} (${resolved.error || "无效包"})`);
        continue;
      }

      const dirKey = resolved.pkgDirParts.join("/");
      if (visitedDirs.has(dirKey)) {
        continue;
      }
      visitedDirs.add(dirKey);

      const deps = resolved.pkgJson.dependencies || {};
      for (const depName of Object.keys(deps)) {
        queue.push({
          fromDirParts: resolved.pkgDirParts,
          pkgName: depName,
          chain: [...current.chain, depName],
        });
      }
    }

    if (missingChains.length > 0) {
      console.error(`[verify:asar] 校验失败，发现 ${missingChains.length} 条缺失依赖链:`);
      for (const line of missingChains) {
        console.error(`  - ${line}`);
      }
      process.exit(1);
    }

    const rootNames = [...entryPackages.keys()].sort();
    console.log(
      `[verify:asar] 校验通过: ${targetAsar}\n` +
        `  入口外部包 (${rootNames.length}): ${rootNames.join(", ")}\n` +
        `  闭环校验通过的包实例总数: ${visitedDirs.size}`
    );
  } finally {
    archive.close();
  }
}

main();
